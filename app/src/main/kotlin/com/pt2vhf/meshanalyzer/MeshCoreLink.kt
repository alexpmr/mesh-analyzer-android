package com.pt2vhf.meshanalyzer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.util.Log
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.juul.kable.Peripheral
import com.juul.kable.State
import com.juul.kable.WriteType
import com.juul.kable.characteristicOf
import com.juul.kable.toIdentifier
import com.pt2vhf.meshanalyzer.core.CableFrames
import com.pt2vhf.meshanalyzer.core.CoreCommand
import com.pt2vhf.meshanalyzer.core.CoreFrame
import com.pt2vhf.meshanalyzer.core.onCable
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import org.meshtastic.sdk.transport.serial.AndroidUsbSerialPorts

private const val TAG = "MeshCoreLink"

/** What a MeshCore radio offers over Bluetooth: a serial port as Nordic made it, which other devices have too. */
val CORE_SERVICE_UUID = Uuid.parse("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
private val toRadio = characteristicOf(CORE_SERVICE_UUID, Uuid.parse("6e400002-b5a3-f393-e0a9-e50e24dcca9e"))
private val fromRadio = characteristicOf(CORE_SERVICE_UUID, Uuid.parse("6e400003-b5a3-f393-e0a9-e50e24dcca9e"))

// A frame goes in one piece and has up to 176 bytes, much more than what Bluetooth takes at first.
private const val MTU = 517
private const val MAX_FIRST_TRIES = 3
private const val RETRY_DELAY_MS = 5_000L
private const val SUBSCRIBE_TIMEOUT_MS = 20_000L

/** For the person to type the PIN. */
private const val BOND_TIMEOUT_MS = 90_000L
private const val BOND_START_MS = 5_000L

private const val BAUD = 115_200
private const val WRITE_TIMEOUT_MS = 2_000
private const val PROBES = 6
private const val PROBE_MS = 1_200L

/** Android and the radio do not know each other, and nobody typed the PIN or it was wrong. */
class NotPairedException : IOException("Not paired")

/**
 * Keeps the MeshCore radio at [address] connected over Bluetooth, and gives each connection to [use], which ends when it is
 * lost. Ends only by an exception: when the radio cannot be reached the first time.
 */
suspend fun Context.followMeshCore(address: String, onPhase: (Phase) -> Unit, use: suspend (MeshCoreSession, (Phase) -> Unit) -> Unit): Nothing {
    var waiting = false
    var worked = false
    var tries = 0
    val onUsePhase = { phase: Phase ->
        if (phase == Phase.CONNECTED) worked = true
        onPhase(phase)
    }
    // After the first try, Android waits for the radio to come back into range.
    val peripheral = Peripheral(address.toIdentifier()) {
        autoConnectIf { waiting }
        mtu = MTU
    }
    try {
        while (true) {
            try {
                peripheral.connect()
                pair(address)
                peripheral.serve { use(it, onUsePhase) }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.i(TAG, "Lost the radio", e)
                // The first connection often fails for no reason, but a wrong PIN is not worth asking for again.
                if (!worked && (e is NotPairedException || ++tries >= MAX_FIRST_TRIES)) throw e
            }
            waiting = worked
            onPhase(if (worked) Phase.RECONNECTING else Phase.CONNECTING)
            peripheral.disconnect()
            delay(RETRY_DELAY_MS)
        }
    } finally {
        withContext(NonCancellable) { peripheral.disconnect() }
        peripheral.close()
    }
}

/** The radio shows nothing to a phone that has not given its PIN, which Android asks for. */
@SuppressLint("MissingPermission") // The service starts only once Bluetooth is granted.
private suspend fun Context.pair(address: String) {
    val device = getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address)
    if (device.bondState == BluetoothDevice.BOND_BONDED) return
    device.createBond()
    val began = withTimeoutOrNull(BOND_START_MS) { while (device.bondState == BluetoothDevice.BOND_NONE) delay(100) } != null
    if (began) withTimeoutOrNull(BOND_TIMEOUT_MS) { while (device.bondState == BluetoothDevice.BOND_BONDING) delay(250) }
    if (device.bondState != BluetoothDevice.BOND_BONDED) throw NotPairedException()
}

private suspend fun Peripheral.serve(use: suspend (MeshCoreSession) -> Unit) = coroutineScope {
    val session = MeshCoreSession { write(toRadio, it.toByteArray(), WriteType.WithResponse) }
    val subscribed = CompletableDeferred<Unit>()
    launch { observe(fromRadio) { subscribed.complete(Unit) }.collect { session.onFrame(it.toByteString()) } }
    launch {
        state.first { it is State.Disconnected }
        throw IOException("Disconnected")
    }
    withTimeoutOrNull(SUBSCRIBE_TIMEOUT_MS) { subscribed.await() } ?: throw IOException("The radio does not send")
    use(session)
    coroutineContext.cancelChildren()
}

/** Opens the cable to [device] for [use], and returns what that does. Fails when the cable is taken out. */
suspend fun <T> Context.useCable(device: UsbDevice, use: suspend (MeshCoreSession) -> T): T = coroutineScope {
    val driver = AndroidUsbSerialPorts.prober.probeDevice(device) ?: throw IOException("Not a serial port")
    val connection = getSystemService(UsbManager::class.java).openDevice(device) ?: throw IOException("Android did not open it")
    val port = driver.ports.first()
    val lost = CompletableDeferred<Unit>()
    val session = MeshCoreSession { frame -> withContext(Dispatchers.IO) { port.write(onCable(frame), WRITE_TIMEOUT_MS) } }
    val frames = CableFrames()
    try {
        withContext(Dispatchers.IO) {
            port.open(connection)
            port.setParameters(BAUD, UsbSerialPort.DATABITS_8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            try {
                // In this order, as the other one restarts many a board.
                port.dtr = true
                port.rts = true
            } catch (e: UnsupportedOperationException) {
                Log.i(TAG, "No control lines", e)
            }
        }
        // Reading waits for as long as nothing comes, and closing the port is what ends it.
        thread(name = "cable") {
            val buffer = ByteArray(port.readEndpoint.maxPacketSize)
            try {
                while (true) frames.add(buffer.copyOf(port.read(buffer, 0))).forEach(session::onFrame)
            } catch (e: Exception) {
                lost.completeExceptionally(IOException("Lost the cable", e))
            }
        }
        launch { lost.await() }
        use(session).also { coroutineContext.cancelChildren() }
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                port.close()
            } catch (e: IOException) {
                Log.i(TAG, "It was closed already", e)
            }
        }
    }
}

/** Whether a MeshCore radio is at the other end. One that has just been plugged in takes a moment to answer. */
suspend fun MeshCoreSession.isMeshCore(): Boolean {
    repeat(PROBES) {
        try {
            ask(CoreCommand.device, PROBE_MS, isProbe = true) { it as? CoreFrame.Device }
            return true
        } catch (_: CoreRefusedException) {
            return true
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            Log.d(TAG, "Not yet", e)
        }
    }
    return false
}
