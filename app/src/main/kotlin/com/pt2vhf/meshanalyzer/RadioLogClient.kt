package com.pt2vhf.meshanalyzer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import com.pt2vhf.meshanalyzer.core.LoraSettings
import org.meshtastic.proto.ToRadio
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ConfigBundle
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.setSecurityConfig
import org.meshtastic.sdk.transport.ble.BleResilience
import org.meshtastic.sdk.transport.ble.BleTransport

/** Hands a message to the radio, or throws when it cannot. */
typealias Sender = suspend (ToRadio) -> Unit

/** What the log alone does not say about a radio. */
data class LogSetup(val ownNode: Int, val lora: LoraSettings)

fun radioClient(address: String): RadioClient = RadioClient.Builder()
    .transport(BleTransport(address, BleResilience(bondFirst = true, autoConnectFallback = true)))
    .storage(InMemoryStorageProvider())
    .autoSyncTimeOnConnect(true)
    .build()

/** Whether any app on this phone holds a connection to the radio. */
@SuppressLint("MissingPermission") // The activity starts the service only once Bluetooth is granted.
fun Context.isRadioInUse(address: String): Boolean =
    getSystemService(BluetoothManager::class.java).getConnectedDevices(BluetoothProfile.GATT).any { it.address == address }

/**
 * Turns on the radio's debug log, which also tells of packets on channels the radio cannot read. That restarts the radio
 * unless it was already on. False when the radio refuses, as a managed one may.
 */
suspend fun RadioClient.turnOnLog(config: ConfigBundle): Boolean {
    if (config.configs.firstNotNullOfOrNull { it.security }?.debug_log_api_enabled == true) return true
    val result = admin.setSecurityConfig { newBuilder().debug_log_api_enabled(true).build() }
    if (result !is AdminResult.Success) Log.w("RadioLog", "The radio did not accept the log setting: $result")
    return result is AdminResult.Success
}
