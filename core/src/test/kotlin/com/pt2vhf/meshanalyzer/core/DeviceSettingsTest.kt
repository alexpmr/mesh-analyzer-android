package com.pt2vhf.meshanalyzer.core

import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.User

class DeviceSettingsTest {
    private val key = ByteArray(32) { it.toByte() }.toByteString()

    private val setup = RadioSetup(
        User.Builder().long_name("Rádio").short_name("RD").build(),
        LocalConfig.Builder().apply {
            device = Config.DeviceConfig.Builder().build()
            position = Config.PositionConfig.Builder().position_flags(3).build()
            power = Config.PowerConfig.Builder().build()
            network = Config.NetworkConfig.Builder().wifi_psk("segredo-antigo").build()
            display = Config.DisplayConfig.Builder().build()
            lora = LoRaConfig.Builder().region(LoRaConfig.RegionCode.BR_902).use_preset(true).hop_limit(3).tx_enabled(true).build()
            bluetooth = Config.BluetoothConfig.Builder().enabled(true).build()
            security = Config.SecurityConfig.Builder().private_key(key).build()
        }.build(),
        LocalModuleConfig.Builder().apply {
            mqtt = ModuleConfig.MQTTConfig.Builder().build()
            serial = ModuleConfig.SerialConfig.Builder().build()
            external_notification = ModuleConfig.ExternalNotificationConfig.Builder().build()
            store_forward = ModuleConfig.StoreForwardConfig.Builder().build()
            range_test = ModuleConfig.RangeTestConfig.Builder().build()
            telemetry = ModuleConfig.TelemetryConfig.Builder().build()
            canned_message = ModuleConfig.CannedMessageConfig.Builder().build()
            audio = ModuleConfig.AudioConfig.Builder().build()
            remote_hardware = ModuleConfig.RemoteHardwareConfig.Builder().build()
            neighbor_info = ModuleConfig.NeighborInfoConfig.Builder().build()
            ambient_lighting = ModuleConfig.AmbientLightingConfig.Builder().build()
            detection_sensor = ModuleConfig.DetectionSensorConfig.Builder().build()
            paxcounter = ModuleConfig.PaxcounterConfig.Builder().build()
            statusmessage = ModuleConfig.StatusMessageConfig.Builder().build()
            traffic_management = ModuleConfig.TrafficManagementConfig.Builder().build()
            tak = ModuleConfig.TAKConfig.Builder().build()
        }.build(),
        List(8) { index ->
            if (index > 0) Channel.Builder().index(index).build()
            else Channel.Builder().role(Channel.Role.PRIMARY).settings(ChannelSettings.Builder().psk(byteArrayOf(1).toByteString()).build()).build()
        },
    )

    private fun setting(id: String) = deviceSettings.first { it.id == id }

    private fun changes(vararg typed: Pair<String, String>) = changesIn(setup, typed.toMap())

    @Test
    fun `every setting takes a new value and changes nothing else`() {
        assertEquals(deviceSettings.size, deviceSettings.map { it.id }.toSet().size)
        // Those of a MeshCore radio are no part of this one.
        val settings = deviceSettings.filter { !it.id.startsWith("core.") }
        assertEquals(settings, deviceSettings.filter { it.of(setup) != null })
        for (setting in settings) {
            val before = setting.of(setup)!!
            val after = when (val kind = setting.kind) {
                Kind.Switch -> (!before.toBoolean()).toString()
                is Kind.Whole -> listOf(kind.range.first, kind.range.last).first { it.toString() != before }.toString()
                is Kind.Decimal -> kind.to.toString()
                is Kind.Words -> "x".repeat(kind.maxBytes)
                Kind.Address -> "192.168.1.254"
                is Kind.Secret -> listOf("123456", "uma-senha", key.base64()).first(setting::accepts)
                is Kind.OneOf -> kind.options.first { it.first != before }.first
                is Kind.Written -> error("None of them is")
            }
            assertTrue(setting.id, setting.accepts(after))
            val then = setup.with(listOf(Change(setting, before, after)))
            assertEquals(setting.id, after, setting.of(then))
            for (other in settings - setting) assertEquals("${setting.id} and ${other.id}", other.of(setup), other.of(then))
        }
    }

    @Test
    fun `only what differs is a change`() {
        assertEquals(listOf("lora.hop_limit"), changes("lora.hop_limit" to "5", "owner.long_name" to "Rádio", "lora.frequency_offset" to "0,0").map { it.setting.id })
        assertEquals("5", setting("lora.hop_limit").of(setup.with(changes("lora.hop_limit" to "5"))))
        // The identity of the radio goes back as it came.
        assertEquals(key, setup.with(changes("security.serial_enabled" to "true")).config.security?.private_key)
    }

    @Test
    fun `what the radio does not have stays out`() {
        val without = setup.copy(modules = setup.modules.newBuilder().tak(null).build())
        assertNull(setting("tak.team").of(without))
        assertTrue(changesIn(without, mapOf("tak.team" to "Red")).isEmpty())
    }

    @Test
    fun `values out of range and mixes that break the radio are refused`() {
        assertFalse(setting("lora.hop_limit").accepts("8"))
        assertFalse(setting("owner.short_name").accepts("ação"))
        assertFalse(setting("network.wifi_psk").accepts("curta"))
        assertFalse(setting("network.ip").accepts("192.168.1"))
        assertNull(obstacleTo(setup, changes("lora.hop_limit" to "7")))
        assertNotNull(obstacleTo(setup, changes("lora.hop_limit" to "")))
        assertNotNull(obstacleTo(setup, changes("lora.region" to "UNSET")))
        assertNotNull(obstacleTo(setup, changes("lora.use_preset" to "false")))
        assertNotNull(obstacleTo(setup, changes("bluetooth.mode" to "FIXED_PIN")))
        assertNotNull("a gap", obstacleTo(setup, changes("channel2.used" to "true", "channel2.psk" to "AQ==")))
        assertNotNull("no key", obstacleTo(setup, changes("channel1.used" to "true")))
        assertNull(obstacleTo(setup, changes("channel1.used" to "true", "channel1.psk" to "AQ==")))
    }

    @Test
    fun `a secret is never told`() {
        for (change in changes("network.wifi_psk" to "senha-nova", "bluetooth.fixed_pin" to "654321", "channel0.psk" to key.base64())) {
            assertEquals("••••", change.setting.tell(change.after))
        }
    }
}
