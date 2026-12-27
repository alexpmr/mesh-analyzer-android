package com.pt2vhf.meshanalyzer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.util.Log
import com.juul.kable.ObsoleteKableApi
import com.juul.kable.Scanner
import com.pt2vhf.meshanalyzer.core.isRadioName
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.sdk.transport.ble.BleConstants
import org.meshtastic.sdk.transport.ble.BleScanner

/** How long the preferred radio has to show up before another one is taken. */
private val PREFERRED_WAIT = 10.seconds

/** A radio for the person to choose. [link] says how this phone knows it when it is not simply advertising nearby. */
data class FoundRadio(val radio: Radio, val link: Link) {
    val isMeshCore get() = radio.isMeshCore
}

/** Whether it is known by its name to be a MeshCore radio, which speaks another language. On the cable the name does not tell. */
val Radio.isMeshCore get() = !isUsb && isMeshCoreName(name)

// The names that the firmware gives. What it offers over Bluetooth is no sign, as other devices offer the same.
private fun isMeshCoreName(name: String?) = listOf("MeshCore-", "Whisper-", "WisCore-").any { name?.startsWith(it) == true }

/** What a device that advertises nearby is: a radio, or null for anything else, which only shows that the scan works. */
class Heard(val address: String, val radio: Radio?)

/**
 * Everything that advertises nearby, for a list that the person is looking at: it searches all the time instead of now
 * and then. A radio is what says it is one, whatever its name.
 */
@OptIn(ObsoleteKableApi::class)
fun scanAround(): Flow<Heard> = flow {
    val scanner = Scanner { scanSettings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build() }
    emitAll(
        scanner.advertisements.map { ad ->
            val address = ad.identifier
            val name = ad.name?.ifBlank { null } ?: ad.peripheralName?.ifBlank { null }
            Heard(address, if (BleConstants.MESH_SERVICE_UUID in ad.uuids || isMeshCoreName(name)) Radio(address, name) else null)
        },
    )
}

/** In the order they are listed: what can be used right now comes before what this phone only remembers. */
enum class Link { CABLE, NEARBY, IN_USE, PAIRED }

/** A radio not heard for this long is taken for gone. They say who they are every second or two. */
private const val GONE_MS = 30_000L

/** A radio that was advertising at [at], by the clock that never goes back. */
class Sighting(val radio: Radio, val at: Long)

/** The radios [ofPhone] and those [heard] lately, each once. One in use does not advertise, and one advertising is more than a memory. */
fun radiosAtHand(ofPhone: List<FoundRadio>, heard: Collection<Sighting>, now: Long): List<FoundRadio> {
    val names = ofPhone.associate { it.radio.address to it.radio.name }
    // Some advertisements leave the name out.
    val near = heard.filter { now - it.at < GONE_MS }.map { FoundRadio(it.radio.copy(name = it.radio.name ?: names[it.radio.address]), Link.NEARBY) }
    val (remembered, present) = ofPhone.partition { it.link == Link.PAIRED }
    return (present + near + remembered).distinctBy { it.radio.address }.inOrder()
}

/** The new radio is what the person looks for, so the many that a phone may have paired with do not push it down. */
fun Collection<FoundRadio>.inOrder() = sortedWith(compareBy({ it.link }, { it.radio.name ?: "~" }, { it.radio.address }))

/**
 * The radios on the USB cable, and those that this phone is connected to, through any app, or has paired with. A connected radio stops advertising,
 * so a scan never shows the one that the official app is using.
 */
@SuppressLint("MissingPermission") // The list opens only once Bluetooth is granted.
fun Context.radiosOfThisPhone(known: Set<String>): List<FoundRadio> {
    val cabled = usbRadios().map { FoundRadio(it, Link.CABLE) }
    val manager = getSystemService(BluetoothManager::class.java)
    val connected = manager.getConnectedDevices(BluetoothProfile.GATT).map { it to Link.IN_USE }
    val paired = manager.adapter?.bondedDevices.orEmpty().map { it to Link.PAIRED }
    return cabled + (connected + paired).distinctBy { (device, _) -> device.address }
        .filter { (device, link) ->
            // One in use does not advertise and may not have told Android what it is, so there the name is enough.
            device.address in known || isMeshRadio(device) || isMeshCoreName(device.name) || link == Link.IN_USE && isRadioName(device.name)
        }
        .map { (device, link) -> FoundRadio(Radio(device.address, device.name), link) }
}

/** Whether Android remembers that the device offers what every Meshtastic radio does. */
@SuppressLint("MissingPermission") // Called only once Bluetooth is granted.
private fun isMeshRadio(device: BluetoothDevice) = device.uuids.orEmpty().any { it.uuid.toString() == BleConstants.MESH_SERVICE_UUID.toString() }

/** Radios this phone has paired with and the app never used. The name is enough here, as one is used only once it is heard saying what it is. */
@SuppressLint("MissingPermission") // The service starts only once Bluetooth is granted.
private fun Context.pairedRadios(): List<Radio> = try {
    getSystemService(BluetoothManager::class.java).adapter?.bondedDevices.orEmpty()
        .filter { isMeshRadio(it) || isRadioName(it.name) }.map { Radio(it.address, it.name) }
} catch (e: SecurityException) {
    Log.i("Radios", "Bluetooth is not allowed", e)
    emptyList()
}

/** The radios to connect to, the best first: those that have worked, then the paired ones. One just chosen for the first time is tried alone. */
fun Context.radiosToUse(settings: Settings): List<Radio> {
    val known = settings.radiosToTry()
    val isNew = settings.radio.value?.let { chosen -> settings.knownRadios.value.none { it.address == chosen.address } } == true
    return if (isNew) known else (known + pairedRadios()).distinctBy { it.address }
}

/**
 * The first of [radios] that is in range, waiting until one is. A radio that the official app holds counts as in
 * range, because it stops advertising while connected, but only if it is among the [known]: this app takes from the
 * official one no radio that it has never used.
 */
suspend fun Context.findRadio(radios: List<Radio>, known: Set<String>): Radio {
    val preferred = radios.first()
    if (radios.size == 1) return preferred
    val seen = radios.map { it.address }.filterTo(mutableSetOf()) { it in known && isRadioInUse(it) }
    usbRadios().mapTo(seen) { it.address }
    val sightings = sightings(withCable = radios.any { it.isUsb }, withCore = radios.any { it.isMeshCore })
    if (preferred.address !in seen) {
        withTimeoutOrNull(PREFERRED_WAIT) {
            sightings.first {
                seen += it
                it == preferred.address
            }
        }
    }
    radios.firstOrNull { it.address in seen }?.let { return it }
    val found = sightings.first { heard -> radios.any { it.address == heard } }
    return radios.first { it.address == found }
}

/** The address of each radio as it shows up. Without Bluetooth, the cable still works. */
private fun Context.sightings(withCable: Boolean, withCore: Boolean): Flow<String> {
    val meshtastic = BleScanner.scan().map { it.address }
    val nearby = if (!withCore) meshtastic else {
        val scanner = Scanner { filters { match { services = listOf(CORE_SERVICE_UUID) } } }
        merge(meshtastic, scanner.advertisements.map { it.identifier })
    }
    if (!withCable) return nearby
    val cabled = flow {
        while (true) {
            usbRadios().forEach { emit(it.address) }
            delay(1_000)
        }
    }
    return merge(cabled, nearby.catch { Log.i("Radios", "Only the cable is left", it) })
}
