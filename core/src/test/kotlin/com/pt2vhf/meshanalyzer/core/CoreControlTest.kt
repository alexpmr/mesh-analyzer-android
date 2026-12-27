package com.pt2vhf.meshanalyzer.core

import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What this app changes in MeshCore radios and nodes, and how it reacts to messages. */
class CoreControlTest {
    private val none = ByteArray(16).toByteString()
    private val key = "01020304".padEnd(64, 'e').decodeHex()
    private val self = CoreFrame.Self(key, "PT2VHF", 20, 915.8, 62.5, 8, 5, null, null)
    private val device = CoreFrame.Device(11, 4, "Heltec V3", "v1", pin = 123456, repeats = false, pathHash = 0)
    private val core = CoreSetup(self, device, listOf(CoreFrame.Channel(0, "Public", key.substring(0, 16))) + (1..3).map { CoreFrame.Channel(it, "", none) })
    private val setup = core.asSetup()

    private fun bytes(write: Buffer.() -> Unit) = Buffer().apply(write).readByteString()
    private fun after(vararg typed: Pair<String, String>) = setup.with(changesIn(setup, typed.toMap())).core!!

    @Test
    fun `a message is named as in the other apps`() {
        assertEquals("5t8gmqr5", coreHash("olá: tudo?", 1_799_999_000))
        assertEquals("3ka67p9h", roomHash("bom dia"))
        assertEquals("👍\n5t8gmqr5", coreReactionText("👍", null, "5t8gmqr5"))
        assertEquals("@[Ana [2]]👍\n5t8gmqr5", coreReactionText("👍", "Ana [2]", "5t8gmqr5"))
        assertEquals("CC030405", roomAuthor("cc030405".toLong(16).toInt()))
    }

    @Test
    fun `reactions are told from other texts`() {
        assertEquals(CoreReaction("👍", null, "5t8gmqr5"), coreReactionIn("👍\n5t8gmqr5"))
        assertEquals("the older order", CoreReaction("❤️", "Ana", "5t8gmqr5"), coreReactionIn("❤️@[Ana]\n5T8GMQR5"))
        assertEquals(CoreReaction("👍🏽", "Ana [2]", "01110000"), coreReactionIn("@[Ana [2]]👍🏽\nOiL1OOOO"))
        for (text in listOf("bom dia", "ok\n5t8gmqr5", "👍", "👍\n5t8gmqr", "👍\n5t8gmqrú", "@[Ana] oi\n5t8gmqr5")) assertNull(text, coreReactionIn(text))
        // This one could be a reaction, and only the message it names tells.
        assertNotNull(coreReactionIn("🎉\nparabens"))
    }

    @Test
    fun `only a MeshCore radio has its settings`() {
        val mine = deviceSettings.filter { it.of(setup) != null }
        assertTrue(mine.all { it.id.startsWith("core.") })
        assertEquals(deviceSettings.size, deviceSettings.map { it.id }.toSet().size)
        for (setting in mine) {
            val value = setting.of(setup)!!
            if (value.isNotEmpty()) assertEquals(setting.id, setup, setting.set(setup, value).also { assertTrue(setting.id, setting.accepts(value) || setting.slot != null) })
        }
        val old = core.copy(device = null).asSetup()
        assertEquals(emptyList<String>(), deviceSettings.filter { it.of(old) != null }.map { it.id }.filter { it in listOf("core.repeat", "core.pin", "core.path_hash") })
        assertTrue("nothing typed is nothing to write", changesIn(setup, mapOf("core.frequency" to "915,8", "core.name" to "PT2VHF ")).isEmpty())
    }

    @Test
    fun `what is typed becomes what the radio keeps`() {
        val new = after(
            "core.frequency" to "916,5754", "core.bandwidth" to "125", "core.lat" to "-22,9", "core.lon" to "-43.2", "core.auto_add" to "false",
            "core.telemetry_place" to "2", "core.telemetry_battery" to "1", "core.repeat" to "true", "core.pin" to "654321",
        )
        assertEquals(self.copy(frequencyMHz = 916.575, bandwidthKHz = 125.0, lat = -22.9, lon = -43.2, manualAdd = 1, telemetry = 9), new.self)
        assertEquals(device.copy(repeats = true, pin = 654321), new.device)
        assertNull(obstacleTo(setup, changesIn(setup, mapOf("core.power" to "22"))))
        assertNotNull(obstacleTo(setup, changesIn(setup, mapOf("core.power" to "27"))))
        assertNotNull(obstacleTo(setup, changesIn(setup, mapOf("core.pin" to "12345"))))
        assertEquals("0b58f90d0024f400000805", CoreCommand.setRadio(self, null).hex())
        assertEquals("left out, it would stop repeating", "0b58f90d0024f40000080501", CoreCommand.setRadio(self, true).hex())
    }

    @Test
    fun `a channel needs a key, unless its name gives it`() {
        assertEquals(setOf(0, 1), slotsToShow(core, emptyMap()))
        assertEquals(setOf(0, 1, 2), slotsToShow(core, mapOf("core.channel1.name" to "Praia")))
        val open = after("core.channel1.name" to "#praia").channels[1]
        assertEquals(CoreFrame.Channel(1, "#praia", openChannelKey("#praia")), open)
        assertNotNull(obstacleTo(setup, changesIn(setup, mapOf("core.channel1.name" to "Praia"))))
        assertNotNull(obstacleTo(setup, changesIn(setup, mapOf("core.channel1.key" to "00112233445566778899aabbccddeeff"))))
        val typed = mapOf("core.channel1.name" to "Praia", "core.channel1.key" to "00112233445566778899AABBCCDDEEFF")
        assertNull(obstacleTo(setup, changesIn(setup, typed)))
        assertEquals("00112233445566778899aabbccddeeff", after(*typed.toList().toTypedArray()).channels[1].secret.hex())
        assertEquals("no name takes it off", CoreFrame.Channel(0, "", none), after("core.channel0.name" to "").channels[0])
        assertEquals(1 + 1 + 32 + 16, CoreCommand.setChannel(open).size)
        assertFalse("${open.secret}" in "$open" || open.secret.hex() in "$open")
    }

    @Test
    fun `being let in and the counts are read`() {
        val sender = key.substring(0, 6)
        assertEquals(CoreFrame.LoggedIn(sender, CoreAccess.READ_WRITE), coreFrameOf(bytes { writeByte(0x85).writeByte(0).write(sender).writeIntLe(5).writeByte(2).writeByte(1) }))
        assertEquals("an old server", CoreFrame.LoggedIn(sender, CoreAccess.ADMIN), coreFrameOf(bytes { writeByte(0x85).writeByte(1).write(sender) }))
        assertEquals(CoreFrame.LoginFailed(sender), coreFrameOf(bytes { writeByte(0x86).writeByte(0).write(sender) }))
        val counts: Buffer.() -> Unit = {
            writeShortLe(4050).writeShortLe(1).writeShortLe(-110).writeShortLe(-90)
            for (each in listOf(1000, 200, 60, 90_000, 1, 2, 3, 4)) writeIntLe(each)
            writeShortLe(0).writeShortLe(-10).writeShortLe(5).writeShortLe(6)
        }
        val told = coreFrameOf(bytes { writeByte(0x87).writeByte(0).write(sender).apply(counts).writeIntLe(700).writeIntLe(0) }) as CoreFrame.Status
        val stats = CoreStats(4050, 1, -110, -90, -2.5f, 1000, 200, 60, 90_000, receivingTime = 700)
        assertEquals(stats, coreStatsOf(told.counts, isRoom = false))
        assertEquals(stats.copy(receivingTime = null, posts = 7, passedOn = 30), coreStatsOf(bytes { counts(); writeShortLe(7).writeShortLe(30) }, isRoom = true))
        assertNull(coreStatsOf(ByteString.of(1, 2), isRoom = false))
    }

    @Test
    fun `settings of a node go and come in its words`() {
        fun setting(key: String) = remoteSettings.first { it.key == key }
        assertEquals("true", setting("repeat").valueIn("> on"))
        assertEquals("set repeat off", setting("repeat").order("false"))
        assertNull("an older firmware", setting("loop.detect").valueIn("??: loop.detect"))
        assertEquals("-22.9", setting("lat").valueIn("> -22.9000000"))
        assertEquals("set lat -22.95", setting("lat").order("-22,95"))
        assertTrue(setting("lat").isSame("-22.949999", "-22,95"))
        val radio = setting("radio")
        assertTrue(radio.kind.accepts("915.8, 62.5, 8, 5"))
        assertFalse(radio.kind.accepts("915.8,62.5,8"))
        assertFalse(radio.kind.accepts("915.8,62.5,13,5"))
        assertEquals("set radio 915.8,62.5,8,5", radio.order("915.8, 62.5, 8, 5"))
        assertTrue(radio.isSame("915.7999878,62.500,8,5", "915.8,62.5,8,5"))
        assertEquals("Ana|Rio", setting("owner.info").valueIn("> Ana\nRio"))
        assertEquals("password nova", setting("password").order("nova"))
        assertTrue(remoteSettingsOf(CoreKind.ROOM).none { it.key == "loop.detect" })
    }

    @Test
    fun `passwords stay off the screen, and orders that may cut the node off are known`() {
        assertEquals("password ••••" to "••••", withoutSecrets("password nova", "password now: nova"))
        assertEquals("set guest.password ••••" to "Error, x", withoutSecrets("set guest.password nova", "Error, x"))
        assertEquals("ver" to "v1", withoutSecrets("ver", "v1"))
        assertTrue(isDrastic("Reboot") && isSilent("reboot") && isDrastic("set radio 1,2,3,4"))
        assertFalse(isDrastic("get radio") || isSilent("ver"))
        assertEquals(listOf(RemoteNeighbor(0xAABBCCDD.toInt(), 75, -2.5f)), neighborsIn("AABBCCDD:75:-10"))
        assertNull(neighborsIn("-none-"))
    }
}
