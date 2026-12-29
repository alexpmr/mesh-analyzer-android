package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.CoreAccess
import com.pt2vhf.meshanalyzer.core.CoreCommand
import com.pt2vhf.meshanalyzer.core.CoreContact
import com.pt2vhf.meshanalyzer.core.CoreKind
import com.pt2vhf.meshanalyzer.core.CorePath
import com.pt2vhf.meshanalyzer.core.Neighbour
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Outcome
import com.pt2vhf.meshanalyzer.core.SettingGroup
import com.pt2vhf.meshanalyzer.core.Translated
import com.pt2vhf.meshanalyzer.core.changesIn
import com.pt2vhf.meshanalyzer.core.channelPayload
import com.pt2vhf.meshanalyzer.core.coreHash
import com.pt2vhf.meshanalyzer.core.coreNumber
import com.pt2vhf.meshanalyzer.core.groupsIn
import com.pt2vhf.meshanalyzer.core.roomHash
import com.pt2vhf.meshanalyzer.core.with
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.meshtastic.proto.MeshPacket
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val NOW = 1_800_000_000_000L

private fun key(start: String) = (start + "ee".repeat(32 - start.length / 2)).decodeHex()
private fun bytes(write: Buffer.() -> Unit) = Buffer().apply(write).readByteString()

/** A radio that answers like the firmware does, and keeps what it was told. */
private class FakeRadio {
    val session = MeshCoreSession(::take)
    val contacts = mutableMapOf<ByteString, ByteString>()
    val messages = ArrayDeque<ByteString>()
    val secret = ByteArray(16) { 7 }.toByteString()
    val heard = mutableListOf<ByteString>()

    /** Which try of a private message gets there; none when it is 0. */
    var arrivesAt = 1
    var isDeaf = false

    /** What lets one into the nodes, and what they say to an order. */
    var password = "segredo"
    var access = 3
    var answer: (String) -> String? = { "ok" }
    var name = "Eu"
    val channels = mutableMapOf(0 to bytes { writeUtf8("Public").write(ByteArray(26)).write(secret) })

    fun put(contact: CoreContact) = CoreCommand.put(contact).let { contacts[contact.key] = it.substring(1) }
    fun say(frame: ByteString) = session.onFrame(frame)
    private fun say(code: Int, rest: Buffer.() -> Unit = {}) = say(bytes { writeByte(code).rest() })
    fun told(code: Int) = heard.filter { it[0].toInt() == code }

    private fun take(frame: ByteString) {
        heard += frame
        if (isDeaf) return
        val body = Buffer().write(frame).apply { skip(1) }
        when (frame[0].toInt()) {
            22 -> say(13) { writeByte(11).writeByte(50).writeByte(4).writeIntLe(0).write(ByteArray(12)).writeUtf8("Placa").write(ByteArray(35)).writeUtf8("v1").write(ByteArray(18)) }
            1 -> say(5) {
                writeByte(1).writeByte(20).writeByte(22).write(key("01020304")).writeIntLe(0).writeIntLe(0).writeIntLe(0)
                writeIntLe(915_000).writeIntLe(250_000).writeByte(10).writeByte(5).writeUtf8(name)
            }
            6 -> say(1) { writeByte(6) }
            4 -> {
                say(2) { writeIntLe(contacts.size) }
                for (contact in contacts.values) say(3) { write(contact) }
                say(4) { writeIntLe(0) }
            }
            30 -> contacts[body.readByteString()]?.let { found -> say(3) { write(found) } } ?: say(1) { writeByte(2) }
            9 -> {
                contacts[frame.substring(1, 33)] = frame.substring(1)
                say(0)
            }
            13 -> say(0)
            15 -> if (contacts.remove(body.readByteString()) != null) say(0) else say(1) { writeByte(2) }
            31 -> when (val index = body.readByte().toInt()) {
                in 0..3 -> say(18) { writeByte(index).write(channels[index] ?: ByteArray(48).toByteString()) }
                else -> say(1) { writeByte(2) }
            }
            10 -> messages.removeFirstOrNull()?.let(::say) ?: say(10)
            5 -> say(9) { writeIntLe((NOW / 1000).toInt() + 50) }
            8 -> {
                name = body.readUtf8()
                say(0)
            }
            32 -> {
                channels[body.readByte().toInt()] = body.readByteString()
                say(0)
            }
            26 -> {
                say(6) { writeByte(0).writeIntLe(1).writeIntLe(100) }
                val given = frame.substring(33).utf8()
                if (given == password || given.isEmpty()) say(0x85) { writeByte(0).write(frame, 1, 6).writeIntLe(5).writeByte(access).writeByte(1) }
            }
            27 -> {
                say(6) { writeByte(0).writeIntLe(1).writeIntLe(100) }
                say(0x87) { writeByte(0).write(frame, 1, 6).writeShortLe(4000).write(ByteArray(54)) }
            }
            29 -> say(0)
            2 -> if (frame[1].toInt() == 1) {
                say(6) { writeByte(0).writeIntLe(0).writeIntLe(100) }
                val (mark, order) = frame.substring(13).utf8().split('|', limit = 2)
                answer(order)?.let { said ->
                    messages += bytes { writeByte(16).writeByte(20).writeShort(0).write(frame, 7, 6).writeByte(0).writeByte(1).writeIntLe(5).writeUtf8("$mark|$said") }
                    say(0x83)
                }
                Unit
            } else {
                val attempt = frame[2].toInt()
                say(6) { writeByte(0).writeIntLe(500 + attempt).writeIntLe(100) }
                if (attempt + 1 == arrivesAt) say(0x82) { writeIntLe(500 + attempt).writeIntLe(900) }
            }
            3 -> say(0)
            55 -> {
                say(0)
                say(0x8E) { writeByte(20).writeByte(-90).writeByte(0).writeByte(0x92).writeByte(8).write(frame, 3, 4).write(key("aa01")) }
            }
            36 -> {
                say(6) { writeByte(0).write(frame, 1, 4).writeIntLe(1000) }
                say(0x89) { writeByte(0).writeByte(1).writeByte(0).write(frame, 1, 8).write(frame, 10, 1).writeByte(20).writeByte(-8) }
            }
            52 -> {
                say(6) { writeByte(0).writeIntLe(1).writeIntLe(1000) }
                say(0x8D) { writeByte(0).write(frame, 2, 6).writeByte(0).writeByte(0) }
            }
            39 -> {
                say(6) { writeByte(0).writeIntLe(1).writeIntLe(1000) }
                say(0x8B) { writeByte(0).write(frame, 4, 6).write("0174019500".decodeHex()) }
            }
            else -> say(1) { writeByte(1) }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class MeshCoreRadioTest {
    private val store = MeshStore(ApplicationProvider.getApplicationContext<TestApp>(), name = "core.db")
    private val questions = Questions { 0 }
    private val fake = FakeRadio()
    private val friend = CoreContact(key("cc030405"), CoreKind.COMPANION, "João", path = CorePath(1, emptyList()), changedAt = 1_799_000_000)
    private val repeater = CoreContact(key("aa01"), CoreKind.REPEATER, "Morro", path = CorePath(1, emptyList()), changedAt = 1_799_000_000)
    private val own = coreNumber(key("01020304"))
    private val receptions = mutableListOf<Translated>()

    private val found = mutableListOf<Pair<Int, Neighbour>>()

    private val listener = object : CoreListener {
        override suspend fun onFound(id: Int, neighbour: Neighbour, answer: MeshPacket) {
            found += id to neighbour
        }

        override suspend fun onTold(told: Translated) {
            // Stored first, because whoever asked goes on as soon as there is an answer.
            store.add(told.packet, told.contents, own, NOW)
            questions.onPacket(told.packet)
        }

        override suspend fun onNodes(nodes: List<NodeFacts>) = store.addNodes(nodes)
        override suspend fun onChannels(channels: Map<Int, ChannelFacts>) = store.setChannels(own, channels)
        override suspend fun onHeard(heard: Translated) {
            receptions += heard
        }
    }

    /** Runs [test] with a radio that has [contacts], and then leaves. */
    private fun with(vararg contacts: CoreContact, coverageOnly: Boolean = false, test: suspend CoroutineScope.(MeshCoreRadio) -> Unit) = runBlocking(Dispatchers.Default) {
        contacts.forEach(fake::put)
        val radio = MeshCoreRadio.open(fake.session, listener) { NOW }
        launch { radio.follow(coverageOnly) }
        test(radio)
        coroutineContext.cancelChildren()
    }

    private suspend fun awaitDelivery(talk: Talk, wanted: Delivery) = withTimeout(20_000) {
        store.version.map { store.messages(own, talk, 1).lastOrNull()?.delivery }.first { it == wanted }
    }

    @Test
    fun `a search finds the repeaters that hear the radio`() = with(repeater) { radio ->
        assertTrue(radio.search(77))
        withTimeout(5_000) { while (found.isEmpty()) delay(10) }
        assertEquals(listOf(77 to Neighbour(repeater.num, 2f, 5f)), found)
    }

    @Test
    fun `an erased node leaves the radio`() = with(friend, repeater) { radio ->
        radio.readNodes()
        assertTrue(radio.forget(friend.num))
        assertEquals(setOf(repeater.key), fake.contacts.keys)
        // Not kept any more, so there is nothing to do.
        assertTrue(radio.forget(friend.num))
        fake.contacts.clear()
        assertTrue(radio.forget(repeater.num))
        assertEquals(2, fake.told(15).size)
    }

    @Test
    fun `the radio gives its nodes, channels and waiting messages`() = with(friend, repeater) { radio ->
        assertEquals("MESHCORE_SF10_BW250", radio.lora.preset)
        assertEquals("Placa", radio.device!!.model)
        radio.readNodes()
        assertEquals(setOf("Eu", "João", "Morro"), store.nodes().map { it.longName }.toSet())
        assertEquals(mapOf(0 to "Public"), radio.readChannels().mapValues { it.value.name })
        store.setChannels(own, radio.readChannels())
        fake.messages += bytes { writeByte(16).writeByte(20).writeShort(0).write(friend.key, 0, 6).writeByte(0).writeByte(0).writeIntLe(1_799_999_000).writeUtf8("oi") }
        fake.messages += bytes { writeByte(17).writeByte(20).writeShort(0).writeByte(0).writeByte(1).writeByte(0).writeIntLe(1_799_999_100).writeUtf8("Ana: bom dia") }
        radio.readMessages(areLive = false)
        assertEquals(listOf("oi"), store.messages(own, Talk.Private(friend.num), 9).map { it.text })
        val inChannel = store.messages(own, Talk.Channel(0), 9).single()
        assertEquals("bom dia" to 1_799_999_100_000, inChannel.text to inChannel.time)
        // Who can be written to: not the repeater, nor who is only a name in a channel.
        assertEquals(listOf(Talk.Channel(0), Talk.Private(friend.num)), store.inbox(own).everyone.map { it.first }.sortedBy { it is Talk.Private })
        assertEquals(158 - 2, radio.maxTextBytes(Talk.Channel(0)))
    }

    @Test
    fun `a private message is delivered at the second try`() = with(friend) { radio ->
        radio.readNodes()
        fake.arrivesAt = 2
        radio.sendText(store, Talk.Private(friend.num), "oi")
        awaitDelivery(Talk.Private(friend.num), Delivery.DELIVERED)
        val sent = fake.told(2)
        assertEquals(listOf(0, 1), sent.map { it[2].toInt() })
        assertEquals("the same time in both", 1, sent.map { it.substring(3, 7) }.toSet().size)
        assertEquals("oi", sent.first().substring(13).utf8())
        assertEquals(emptyList<ByteString>(), fake.told(13))
    }

    @Test
    fun `one that nobody confirms waits to go again`() = with(friend) { radio ->
        radio.readNodes()
        fake.arrivesAt = 0
        radio.sendText(store, Talk.Private(friend.num), "oi")
        awaitDelivery(Talk.Private(friend.num), Delivery.WAITING)
        assertEquals(3, fake.told(2).size)
        assertEquals("the last one goes without the known path", 1, fake.told(13).size)
        // The confirmation came after all.
        fake.say(bytes { writeByte(0x82).writeIntLe(501).writeIntLe(9000) })
        awaitDelivery(Talk.Private(friend.num), Delivery.DELIVERED)
        Unit
    }

    @Test
    fun `a node only heard is put in the radio before writing to it`() = with { radio ->
        val advert = bytes { writeByte(0x11).writeByte(0).write(friend.key).writeIntLe(5).write(ByteArray(64)).writeByte(0x81).writeUtf8("João") }
        fake.say(bytes { writeByte(0x88).writeByte(20).writeByte(-90).write(advert) })
        withTimeout(5_000) { store.version.first { store.nodes().any { it.num == friend.num } } }
        assertEquals(-90, receptions.single().packet.rx_rssi)
        radio.sendText(store, Talk.Private(friend.num), "oi")
        awaitDelivery(Talk.Private(friend.num), Delivery.DELIVERED)
        assertEquals(1, fake.told(9).size)
        assertTrue(friend.key in fake.contacts)
        // Of this one nobody told the key.
        radio.sendText(store, Talk.Private(0x55), "oi")
        assertEquals(Delivery.WAITING, store.messages(own, Talk.Private(0x55), 1).single().delivery)
    }

    @Test
    fun `a channel message counts as repeated once it is heard again`() = with { radio ->
        radio.readChannels()
        radio.sendText(store, Talk.Channel(0), "olá")
        assertEquals(Delivery.SENT, store.messages(own, Talk.Channel(0), 1).single().delivery)
        val payload = channelPayload(fake.secret, "Eu", "olá", NOW / 1000)
        fake.say(bytes { writeByte(0x88).writeByte(20).writeByte(-90).writeByte(0x15).writeByte(1).writeByte(0xAA).write(payload) })
        awaitDelivery(Talk.Channel(0), Delivery.REPEATED)
        // Sent again, it must look like another one, or the repeaters would drop it.
        radio.sendAgain(store, store.messages(own, Talk.Channel(0), 1).single(), Again.BY_HAND)
        assertEquals(2, fake.told(3).map { it.substring(3, 7) }.toSet().size)
    }

    @Test
    fun `nodes answer what they are asked`() = with(friend, repeater) { radio ->
        radio.readNodes()
        val route = radio.ask(questions, repeater.num, Ask.ROUTE) as Outcome.Answered
        assertEquals(repeater.num, route.packet.from)
        val found = questions.asked.value.getValue(repeater.num to Ask.ROUTE).route!!.route
        assertEquals(listOf(5f, -2f), (found.there + found.back).map { it.snr })
        assertTrue(radio.ask(questions, friend.num, Ask.TELEMETRY) is Outcome.Answered)
        assertEquals(4.05f, store.nodes().first { it.num == friend.num }.voltage)
        assertEquals(Outcome.NotSent, radio.ask(questions, friend.num, Ask.POSITION))
        // The way to a repeater is traced, and any other node tells its own.
        for (node in listOf(repeater, friend)) {
            assertTrue(radio.ask(questions, node.num, Ask.PING) is Outcome.Answered)
            assertEquals(0L, questions.asked.value.getValue(node.num to Ask.PING).tookMs)
        }
    }

    private val room = CoreContact(key("dd010203"), CoreKind.ROOM, "Sala", path = CorePath(1, emptyList()), changedAt = 1_799_000_000)

    private fun post(text: String, time: Int = 1_799_999_000) {
        fake.messages += bytes { writeByte(16).writeByte(20).writeShort(0).write(room.key, 0, 6).writeByte(0).writeByte(2).writeIntLe(time).write(friend.key, 0, 4).writeUtf8(text) }
        fake.say(bytes { writeByte(0x83) })
    }

    @Test
    fun `a room is entered, read and written to`() = with(friend, room) { radio ->
        val talk = Talk.Private(room.num)
        radio.readNodes()
        assertTrue(talk in store.inbox(own).everyone.map { it.first })
        fake.access = 2
        radio.enterRoom(store, room.num, "segredo")
        assertEquals(RoomState.IN, radio.rooms.value[room.num])
        assertEquals(mapOf(room.num to CoreAccess.READ_WRITE), store.rooms(own))
        assertEquals("segredo", fake.told(26).single().substring(33).utf8())
        assertEquals("so that the room tells what it had given up on", 1, fake.told(27).size)
        post("bom dia")
        withTimeout(5_000) { store.version.first { store.messages(own, talk, 1).isNotEmpty() } }
        val got = store.messages(own, talk, 1).single()
        assertEquals(friend.num to "bom dia", got.from to got.text)
        assertEquals(room.num, store.packetOf(got)!!.packet.from)
        assertEquals(151, radio.maxTextBytes(talk))
        radio.sendText(store, talk, "olá")
        awaitDelivery(talk, Delivery.DELIVERED)
        val time = Buffer().write(fake.told(2).last(), 3, 4).readIntLe()
        assertTrue("not before the clock of the radio", time >= NOW / 1000 + 50)
        radio.react(store, got, "👍")
        assertEquals("@[CC030405]👍\n" + roomHash("bom dia"), fake.told(2).last().substring(13).utf8())
        radio.returnToRooms(store)
        assertEquals("", fake.told(26).last().substring(33).utf8())
        radio.leaveRoom(store, room.num)
        assertEquals(emptyMap<Int, CoreAccess>(), store.rooms(own))
        assertNull(radio.rooms.value[room.num])
    }

    @Test
    fun `reactions go and come as in the other apps`() = with(friend) { radio ->
        val talk = Talk.Private(friend.num)
        radio.readNodes()
        radio.readChannels()
        radio.sendText(store, talk, "oi")
        val mine = store.messages(own, talk, 1).single()
        fun hear(text: String, time: Int) {
            fake.messages += bytes { writeByte(16).writeByte(20).writeShort(0).write(friend.key, 0, 6).writeByte(0).writeByte(0).writeIntLe(time).writeUtf8(text) }
        }
        hear("❤️\n" + coreHash("oi", mine.stamp!!), 1_799_999_500)
        hear("❤️\n" + coreHash("oi", mine.stamp), 1_799_999_501)
        hear("🎉\nparabens", 1_799_999_502)
        radio.readMessages(areLive = true)
        assertEquals(listOf("❤️"), store.reactions(own, talk).getValue(mine.id).map { it.text })
        assertEquals("one that names nothing is a text", listOf("oi", "🎉\nparabens"), store.messages(own, talk, 9).map { it.text })
        val theirs = store.messages(own, talk, 1).single()
        assertTrue(radio.canReact(theirs))
        repeat(2) { radio.react(store, theirs, "😂") }
        assertEquals(1, store.reactions(own, talk).getValue(theirs.id).size)
        assertEquals("😂\n" + coreHash("🎉\nparabens", 1_799_999_502), fake.told(2).last().substring(13).utf8())
        // In a channel it says whose message it is.
        fake.messages += bytes { writeByte(17).writeByte(20).writeShort(0).writeByte(0).writeByte(1).writeByte(0).writeIntLe(1_799_999_100).writeUtf8("Ana: bom dia") }
        radio.readMessages(areLive = true)
        radio.react(store, store.messages(own, Talk.Channel(0), 1).single(), "👍")
        assertEquals("@[Ana]👍\n" + coreHash("bom dia", 1_799_999_100), fake.told(3).last().substring(7).utf8())
    }

    @Test
    fun `the settings are read, and only what changed is written`() = with { radio ->
        val setup = radio.readSetup(null, SettingGroup.entries.toSet())
        assertEquals("Eu", setup.core!!.self.name)
        assertEquals(4, setup.core!!.channels.size)
        val changes = changesIn(setup, mapOf("core.name" to "Casa", "core.channel1.name" to "#praia"))
        assertTrue(radio.writeSetup(setup.with(changes), groupsIn(changes)))
        assertEquals(1 to 1, fake.told(8).size to fake.told(32).size)
        assertEquals(emptyList<ByteString>(), fake.told(11) + fake.told(14) + fake.told(38))
        val then = radio.readSetup(setup, groupsIn(changes)).core!!
        assertEquals("Casa" to "#praia", then.self.name to then.channels[1].name)
        assertEquals("Casa", radio.self.name)
        assertEquals(mapOf(0 to "Public", 1 to "#praia"), store.channels(own).mapValues { it.value.name })
        assertFalse("whoever knows the name has the key", store.channels(own).getValue(1).hasOwnKey)
        // The fake one refuses this, as one with other limits would.
        val power = changesIn(radio.readSetup(null, emptySet()), mapOf("core.power" to "10"))
        assertFalse(radio.writeSetup(setup.with(power), groupsIn(power)))
    }

    private suspend fun RemoteControl.rest() = withTimeout(20_000) { state.first { it.work == null } }

    @Test
    fun `a repeater is set by who has its password`() = with(repeater) { radio ->
        radio.readNodes()
        val kept = mutableMapOf("name" to "Morro", "repeat" to "on", "tx" to "20")
        fake.answer = { order ->
            val words = order.split(' ', limit = 3)
            when {
                order == "neighbors" -> "CC030405:75:-10"
                order == "reboot" -> null
                order.startsWith("password ") -> "password now: ${words[1]}"
                words[0] == "get" -> kept[words[1]]?.let { "> $it" } ?: "??: ${words[1]}"
                words[1] == "tx" -> "Error, no"
                else -> "OK".also { kept[words[1]] = words[2] }
            }
        }
        val remote = radio.remote(repeater.num)
        remote.enter("segredo")
        assertEquals(CoreAccess.ADMIN, remote.rest().access)
        assertEquals(4000, remote.state.value.stats!!.millivolts)
        remote.readSettings()
        assertEquals(mapOf("name" to "Morro", "repeat" to "true", "tx" to "20"), remote.rest().values)
        remote.type("name", "Serra")
        remote.type("repeat", "false")
        remote.type("tx", "22")
        remote.type("password", "outra")
        remote.save()
        val saved = remote.rest()
        assertEquals(mapOf("name" to true, "password" to true, "tx" to false, "repeat" to true), saved.results.associate { it.setting.key to it.isWritten })
        assertEquals("Error, no", saved.results.single { !it.isWritten }.reply)
        assertEquals("Serra" to "off", kept["name"] to kept["repeat"])
        assertEquals("what was not taken stays typed", mapOf("tx" to "22"), saved.draft)
        remote.tell("neighbors")
        assertEquals(friend.num, remote.rest().lines.first().neighbors!!.single().node)
        remote.tell("reboot")
        assertEquals(RemoteLine("reboot", null, isAwaited = false), remote.rest().lines.first())
        assertEquals("none of it is a message", emptyList<Conversation>(), store.conversations(own))
    }

    @Test
    fun `a wrong password gets no answer`() = with(room) { radio ->
        radio.readNodes()
        radio.enterRoom(store, room.num, "errada")
        assertEquals(RoomState.SILENT, radio.rooms.value[room.num])
        assertEquals(emptyMap<Int, CoreAccess>(), store.rooms(own))
        assertEquals("the second time without the known path", 2 to 1, fake.told(26).size to fake.told(13).size)
    }

    @Test
    fun `a favorite goes to the radio with the rest of the node untouched`() = with(friend) { radio ->
        radio.readNodes()
        assertTrue(radio.setFavorite(friend.num, true))
        assertEquals(CoreCommand.put(friend.copy(flags = 1)).substring(1), fake.contacts.getValue(friend.key))
        assertFalse(radio.setFavorite(0x55, true))
    }

    @Test
    fun `for the coverage alone the messages stay in the radio`() = with(coverageOnly = true) {
        fake.say(bytes { writeByte(0x83) })
        fake.say(bytes { writeByte(0x88).writeByte(20).writeByte(-90).writeByte(0x15).writeByte(0).writeByte(1) })
        withTimeout(5_000) { while (receptions.isEmpty()) delay(10) }
        assertEquals(emptyList<ByteString>(), fake.told(10))
        assertEquals(emptyList<HeardPacket>(), store.packets(9))
    }

    @Test
    fun `a radio that stops answering ends the connection`() = runBlocking {
        fake.isDeaf = true
        // Asking whether it is one at all does not.
        try {
            fake.session.ask(CoreCommand.device, 50, isProbe = true) { it }
            fail("Nobody answered")
        } catch (_: IOException) {
        }
        assertNull(fake.session.pushes.tryReceive().getOrNull())
        assertFalse(fake.session.pushes.isClosedForReceive)
        try {
            fake.session.ask(CoreCommand.device, 50) { it }
            fail("Nobody answered")
        } catch (_: IOException) {
        }
        assertTrue(fake.session.pushes.isClosedForReceive)
    }

    @Test
    fun `the pieces of a long text go in their order, and all are kept if the radio goes away`() = runBlocking {
        fake.put(friend)
        val radio = MeshCoreRadio.open(fake.session, listener) { NOW }
        radio.readNodes()
        radio.readChannels()
        radio.sendPieces(store, Talk.Channel(0), listOf("1/2 a", "2/2 b"), restMs = 1)
        assertEquals(listOf("1/2 a", "2/2 b"), fake.told(3).map { it.substring(7).utf8() })
        fake.session.close(IOException("Gone"))
        radio.sendPieces(store, Talk.Private(friend.num), listOf("1/2 c", "2/2 d"), restMs = 1)
        assertEquals(listOf("1/2 c", "2/2 d").map { it to Delivery.WAITING }, store.messages(own, Talk.Private(friend.num), 2).map { it.text to it.delivery })
    }
}
