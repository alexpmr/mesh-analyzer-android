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
    fun `the precision of the position is told as a distance`() {
        val precision = setting("channel0.precision")
        assertEquals("Não enviar", precision.tell("0"))
        assertEquals("Aproximada, cerca de 729 m", precision.tell("15"))
        assertEquals("Aproximada, cerca de 2,9 km", precision.tell("13"))
        assertEquals("Exata", precision.tell("32"))
        // Set by another app.
        assertEquals("Aproximada, cerca de 22 m", precision.tell("20"))
        assertEquals(listOf("Nenhum canal envia a posição."), positionNotes(setup))
        val open = positionNotes(setup.with(changes("channel0.precision" to "32")))
        assertTrue(open[0].endsWith("Principal.") && "729 m" in open[1])
        assertEquals(1, positionNotes(setup.with(changes("channel0.precision" to "32", "channel0.psk" to key.base64()))).size)
    }

    @Test
    fun `a ready setup keeps the net that the radio was on`() {
        val base = draftOf(ReadySetup.HOME_BASE, setup, "<-03>3")
        assertEquals("CLIENT_BASE", base["device.role"])
        assertFalse("lora.region" in base)
        assertTrue("BR_902" in leftBy(setup).single())
        val new = setup.copy(config = setup.config.newBuilder().lora(LoRaConfig.Builder().build()).position(Config.PositionConfig.Builder().gps_mode(Config.PositionConfig.GpsMode.NOT_PRESENT).build()).build())
        val mine = draftOf(ReadySetup.WITH_ME, new, null)
        assertEquals("ANZ", mine["lora.region"])
        assertFalse("position.gps_mode" in mine)
        assertEquals(emptyList<String>(), leftBy(new))
        // All of it is something that the radio has and takes.
        for (ready in ReadySetup.entries.filter { !it.isCore }) for ((id, value) in draftOf(ready, new, "<-03>3")) assertTrue(id, setting(id).accepts(value))
        assertNull(obstacleTo(new, changesIn(new, mine)))
        for ((id, value) in draftOf(ReadySetup.CORE_BRAZIL, new, null)) assertTrue(id, setting(id).accepts(value))
    }

    @Test
    fun `the time zone goes the way the radio takes it`() {
        val now = java.time.Instant.parse("2026-12-28T00:00:00Z")
        fun of(zone: String) = posixOf(java.time.ZoneId.of(zone), now)
        assertEquals("<-03>3", of("America/Sao_Paulo"))
        assertEquals("<+0530>-5:30", of("Asia/Kolkata"))
        assertEquals("<+00>0", of("UTC"))
        assertNull(of("America/New_York"))
    }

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
