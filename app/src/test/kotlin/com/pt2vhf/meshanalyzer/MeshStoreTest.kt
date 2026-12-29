package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshanalyzer.core.Check
import com.pt2vhf.meshanalyzer.core.CoreAccess
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.KEEP_AWAY_MS
import com.pt2vhf.meshanalyzer.core.KEEP_CHANNEL_MS
import com.pt2vhf.meshanalyzer.core.KEEP_MS
import com.pt2vhf.meshanalyzer.core.Link
import com.pt2vhf.meshanalyzer.core.LinkKind
import com.pt2vhf.meshanalyzer.core.MAX_TRIES
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Vital
import com.pt2vhf.meshanalyzer.core.contentsOf
import com.pt2vhf.meshanalyzer.core.resendAfter
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.meshtastic.proto.Waypoint
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val OWN = 0x10
private const val ANA = 0x21
private const val BOB = -0x5e4d3c2c
private const val NOW = 1_800_000_000_000

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class MeshStoreTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val store = MeshStore(app, keptPackets = 3)

    private fun hear(id: Int, from: Int = ANA, to: Int = EVERYONE, port: PortNum = PortNum.TEXT_MESSAGE_APP, payload: ByteString = "Olá".encodeUtf8(), request: Int = 0, reactsTo: Int = 0): Message? {
        val packet = MeshPacket.Builder().apply {
            this.from = from
            this.to = to
            this.id = id
            rx_rssi = -90
            rx_snr = 5f
            hop_start = 3
            hop_limit = 3
            transport_mechanism = MeshPacket.TransportMechanism.TRANSPORT_LORA
            decoded = Data.Builder().portnum(port).payload(payload).request_id(request).reply_id(reactsTo).emoji(if (reactsTo == 0) 0 else 1).build()
        }.build()
        return store.add(packet, contentsOf(packet, OWN, NOW), OWN, NOW)
    }

    private fun answer(from: Int, about: Int, error: Routing.Error, id: Int = 900 + from) =
        hear(id, from, OWN, PortNum.ROUTING_APP, Routing.ADAPTER.encode(Routing.Builder().error_reason(error).build()).toByteString(), about)

    @Test
    fun `messages go to their conversations and count until seen`() {
        assertEquals(Talk.Channel(0), hear(1)!!.talk)
        assertEquals(Talk.Private(BOB), hear(2, from = BOB, to = OWN)!!.talk)
        // Between others, it is traffic and no message of ours.
        assertNull(hear(3, from = BOB, to = ANA))
        assertEquals(listOf(Talk.Private(BOB) to 1, Talk.Channel(0) to 1), store.conversations(OWN).map { it.latest.talk to it.unread })
        store.setSeen(OWN, Talk.Private(BOB))
        assertEquals(listOf(0, 1), store.conversations(OWN).map { it.unread })
        val version = store.version.value
        store.setSeen(OWN, Talk.Private(BOB))
        assertEquals(version, store.version.value)
        assertEquals(emptyList<Conversation>(), store.conversations(ANA))
    }

    @Test
    fun `a packet handed over again changes nothing`() {
        hear(1)
        assertNull(hear(1))
        assertEquals(1, store.messages(OWN, Talk.Channel(0), 10).size)
        assertEquals(1, store.links(0).single().times)
    }

    @Test
    fun `only the latest packets are kept, and messages stay`() {
        for (id in 1..5) hear(id)
        assertEquals(listOf(5, 4, 3), store.packets(10).map { it.packet.id })
        assertEquals(5, store.messages(OWN, Talk.Channel(0), 10).size)
    }

    private fun sent(id: Int, talk: Talk) = store.addOutgoing(OWN, talk, id, "Oi", NOW).also { store.setHanded(it, Delivery.SENT, NOW) }
    private fun delivery(talk: Talk) = store.messages(OWN, talk, 1).single().delivery

    @Test
    fun `only the one it was for confirms a private message`() {
        val talk = Talk.Private(BOB)
        sent(50, talk)
        assertEquals(Delivery.SENT, delivery(talk))
        answer(ANA, 50, Routing.Error.NONE)
        assertEquals(Delivery.SENT, delivery(talk))
        answer(OWN, 50, Routing.Error.NONE)
        assertEquals(Delivery.REPEATED, delivery(talk))
        answer(BOB, 50, Routing.Error.NONE)
        assertEquals(Delivery.DELIVERED, delivery(talk))
        answer(OWN, 50, Routing.Error.MAX_RETRANSMIT, id = 77)
        assertEquals(Delivery.DELIVERED, delivery(talk))
    }

    @Test
    fun `a message to the channel that nobody repeats was sent all the same`() {
        store.keepsUndelivered = false
        sent(51, Talk.Channel(0))
        answer(OWN, 51, Routing.Error.MAX_RETRANSMIT)
        assertEquals(Delivery.UNCONFIRMED, delivery(Talk.Channel(0)))
    }

    @Test
    fun `an answer that comes before the radio takes the message stands`() {
        val id = store.addOutgoing(OWN, Talk.Channel(0), 52, "Oi", NOW)
        answer(OWN, 52, Routing.Error.NONE)
        store.setHanded(id, Delivery.SENT, NOW)
        assertEquals(Delivery.REPEATED, delivery(Talk.Channel(0)))
    }

    @Test
    fun `without an answer a message ends up unconfirmed`() {
        store.keepsUndelivered = false
        sent(53, Talk.Channel(0))
        store.expire(NOW, NOW, OWN)
        assertEquals(Delivery.SENT, delivery(Talk.Channel(0)))
        store.expire(NOW + 1, NOW, OWN)
        assertEquals(Delivery.UNCONFIRMED, delivery(Talk.Channel(0)))
    }

    @Test
    fun `what is older only fills in what is missing`() {
        store.addNodes(listOf(NodeFacts(ANA, NOW, longName = "Ana", battery = 50, hops = 0)))
        store.addNodes(listOf(NodeFacts(ANA, NOW - 1000, longName = "Velha", role = "ROUTER", battery = 90, viaMqtt = true)))
        store.addNodes(listOf(NodeFacts(ANA, NOW + 1000, battery = 40), NodeFacts(BOB, null, shortName = "BOB")))
        assertEquals(
            listOf(
                NodeFacts(ANA, NOW + 1000, longName = "Ana", role = "ROUTER", battery = 40, hops = 0),
                NodeFacts(BOB, null, shortName = "BOB"),
            ),
            store.nodes(),
        )
    }

    @Test
    fun `the map leaves out what is old, and the internet links when not wanted`() {
        store.addNodes(listOf(NodeFacts(OWN, null), NodeFacts(BOB, NOW, viaMqtt = true), NodeFacts(0x55, NOW - 5000)))
        hear(1)
        val (nodes, links) = store.shown(OWN, NOW - 1000, links = true, mqtt = false)
        assertEquals(setOf(OWN, ANA, BOB), nodes.map { it.num }.toSet())
        assertEquals(listOf(Link.of(OWN, ANA, LinkKind.DIRECT, 5f)), links.map { it.link })
    }

    @Test
    fun `erasing leaves only the names of the channels`() {
        store.setChannels(OWN, mapOf(0 to ChannelFacts("LongFast")))
        hear(1)
        store.clear()
        assertEquals(emptyList<Any>(), store.nodes() + store.links(0) + store.packets(10) + store.conversations(OWN))
        assertEquals(mapOf(0 to ChannelFacts("LongFast")), store.channels(OWN))
    }

    @Test
    fun `a private message that does not arrive waits, goes again and stops when confirmed`() {
        val talk = Talk.Private(BOB)
        val id = sent(60, talk)
        answer(OWN, 60, Routing.Error.MAX_RETRANSMIT)
        assertEquals(Delivery.WAITING, delivery(talk))
        assertEquals(listOf(id), store.waiting(OWN, talk).map { it.id })
        store.setSentAgain(id, 61, Again.DUE, NOW)
        store.setHanded(id, Delivery.SENT, NOW)
        // News of the first try no longer count, except that it did arrive.
        answer(OWN, 60, Routing.Error.MAX_RETRANSMIT, id = 801)
        assertEquals(Delivery.SENT, delivery(talk))
        answer(BOB, 60, Routing.Error.NONE, id = 802)
        assertEquals(Delivery.DELIVERED, delivery(talk))
        assertEquals(802, store.packetOf(store.messages(OWN, talk, 1).single())!!.packet.id)
    }

    @Test
    fun `a message waits a day and a few tries at most, and only when wanted`() {
        val talk = Talk.Private(BOB)
        val id = sent(62, talk)
        answer(OWN, 62, Routing.Error.NONE)
        store.expire(NOW + 1, NOW + 1, OWN)
        assertEquals(Delivery.WAITING, delivery(talk))
        for (packet in 1..<MAX_TRIES) {
            assertEquals(Delivery.WAITING, delivery(talk))
            store.setSentAgain(id, 100 + packet, Again.DUE, NOW)
            store.setHanded(id, Delivery.FAILED, NOW)
        }
        assertEquals(Delivery.FAILED, delivery(talk))
        store.setSentAgain(id, 67, Again.BY_HAND, NOW)
        store.setHanded(id, Delivery.FAILED, NOW)
        assertEquals(Delivery.WAITING, delivery(talk))
        store.expire(NOW, NOW + KEEP_MS + 1, OWN)
        assertEquals(Delivery.UNCONFIRMED, delivery(talk))
        store.keepsUndelivered = false
        sent(68, talk)
        answer(OWN, 68, Routing.Error.NO_ROUTE, id = 803)
        assertEquals(Delivery.FAILED, delivery(talk))
    }

    @Test
    fun `what waits is due after a while, longer each time`() {
        val talk = Talk.Private(BOB)
        val id = sent(62, talk)
        answer(OWN, 62, Routing.Error.MAX_RETRANSMIT)
        assertNull(store.nextDue(OWN, NOW))
        assertEquals(talk, store.nextDue(OWN, NOW + resendAfter(1)))
        assertEquals(emptyList<Message>(), store.waiting(OWN, talk, dueBy = NOW))
        assertEquals(1, store.waiting(OWN, talk).size)
        store.setSentAgain(id, 63, Again.DUE, NOW)
        store.setHanded(id, Delivery.FAILED, NOW)
        assertEquals(NOW + resendAfter(2), store.waiting(OWN, talk).single().dueAt)
    }

    @Test
    fun `in a channel what nobody repeated goes again, for some hours`() {
        val talk = Talk.Channel(0)
        val id = sent(80, talk)
        answer(OWN, 80, Routing.Error.MAX_RETRANSMIT, id = 810)
        assertEquals(Delivery.WAITING, delivery(talk))
        assertEquals(listOf(talk), store.waitingChannels(OWN))
        assertEquals(talk, store.nextDue(OWN, NOW + resendAfter(1, inChannel = true)))
        // The same packet again, which someone now repeats.
        store.setSentAgain(id, 80, Again.DUE, NOW)
        store.setHanded(id, Delivery.SENT, NOW)
        answer(OWN, 80, Routing.Error.NONE, id = 811)
        assertEquals(Delivery.REPEATED, delivery(talk))
        store.expire(NOW + 1, NOW + 1, OWN)
        assertEquals(Delivery.REPEATED, delivery(talk))
        sent(82, talk)
        store.expire(NOW + 1, NOW + 1, OWN)
        assertEquals(Delivery.WAITING, delivery(talk))
        store.expire(NOW, NOW + KEEP_CHANNEL_MS + 1, OWN)
        assertEquals(Delivery.UNCONFIRMED, delivery(talk))
        store.addOutgoing(OWN, talk, 83, "Oi", NOW).let { store.setHanded(it, Delivery.FAILED, NOW) }
        store.expire(NOW, NOW + KEEP_CHANNEL_MS + 1, OWN)
        assertEquals(Delivery.FAILED, delivery(talk))
        store.addOutgoing(OWN, talk, 84, "Oi", NOW).let { store.setHanded(it, Delivery.FAILED, NOW, isFinal = true) }
        assertEquals(Delivery.FAILED, delivery(talk))
        store.addOutgoing(OWN, talk, 85, "Oi", NOW, once = true).let { store.setHanded(it, Delivery.FAILED, NOW) }
        assertEquals(Delivery.FAILED, delivery(talk))
    }

    @Test
    fun `the time without the radio does not count, up to some days`() {
        val talk = Talk.Channel(0)
        sent(80, talk)
        answer(OWN, 80, Routing.Error.MAX_RETRANSMIT, id = 810)
        val later = NOW + KEEP_CHANNEL_MS + 1
        store.expire(NOW, later, null)
        assertEquals(Delivery.WAITING, delivery(talk))
        store.waitLonger(OWN, KEEP_CHANNEL_MS, later)
        store.expire(NOW, later, OWN)
        assertEquals(Delivery.WAITING, delivery(talk))
        store.expire(NOW, NOW + KEEP_AWAY_MS + 1, null)
        assertEquals(Delivery.UNCONFIRMED, delivery(talk))
    }

    @Test
    fun `what was on its way when the app closed goes on when it opens again`() {
        for (hours in listOf(1, 7, 30)) for (talk in listOf(Talk.Channel(hours), Talk.Private(BOB + hours))) for (state in listOf(Delivery.SENDING, Delivery.SENT, Delivery.WAITING)) {
            val name = "closed$hours$state$talk.db"
            val context = ApplicationProvider.getApplicationContext<TestApp>()
            val id = MeshStore(context, name = name).use { before ->
                before.addOutgoing(OWN, talk, 80, "Oi", NOW).also {
                    if (state == Delivery.SENT) before.setHanded(it, Delivery.SENT, NOW)
                    if (state == Delivery.WAITING) before.setHanded(it, Delivery.FAILED, NOW)
                }
            }
            MeshStore(context, name = name).use { after ->
                val away = hours * 3_600_000L
                val now = NOW + away
                assertEquals("$name is kept", state, after.delivery(id))
                // The app opens before the radio connects.
                after.expire(now - 180_000, now, null)
                assertEquals(name, Delivery.WAITING, after.delivery(id))
                after.waitLonger(OWN, away, now)
                after.expire(now - 180_000, now, OWN)
                after.bringForward(OWN, now)
                assertEquals(name, talk, after.nextDue(OWN, now))
                assertEquals(name, 1, after.countWaiting(OWN))
                after.expire(now, NOW + KEEP_AWAY_MS + 1, null)
                assertEquals("$name does not wait for ever", 0, after.countWaiting(OWN))
            }
        }
    }

    @Test
    fun `what was written with no radio goes when there is one`() {
        val talk = Talk.Private(BOB)
        val id = store.addUnsent(OWN, talk, "Oi", NOW)
        assertEquals(0, store.message(id)!!.tries)
        assertEquals(talk, store.nextDue(OWN, NOW))
        store.setSentAgain(id, 90, Again.DUE, NOW)
        store.setHanded(id, Delivery.SENT, NOW)
        assertEquals(Delivery.SENT to 1, store.message(id)!!.run { delivery to tries })
        store.keepsUndelivered = false
        store.addUnsent(OWN, talk, "Oi", NOW)
        store.expire(NOW, NOW + 1, OWN)
        assertEquals(Delivery.WAITING, delivery(talk))
        store.expire(NOW, NOW + KEEP_AWAY_MS + 1, OWN)
        assertEquals(Delivery.FAILED, delivery(talk))
    }

    @Test
    fun `sends because the node was heard do not use up the others, and a key may still come`() {
        val talk = Talk.Private(BOB)
        val id = sent(62, talk)
        answer(OWN, 62, Routing.Error.PKI_UNKNOWN_PUBKEY)
        for (packet in 1..2 * MAX_TRIES) {
            assertEquals(Delivery.WAITING, delivery(talk))
            store.setSentAgain(id, 100 + packet, Again.CHANCE, NOW)
            store.setHanded(id, Delivery.FAILED, NOW)
        }
        assertEquals(Delivery.WAITING, delivery(talk))
        assertEquals(2 * MAX_TRIES + 1, store.message(id)!!.tries)
    }

    @Test
    fun `repeaters are seen by their packets, routes and neighbours`() {
        store.addNodes(listOf(NodeFacts(0x55, NOW, role = "ROUTER"), NodeFacts(ANA, NOW, role = "CLIENT")))
        hear(70, ANA, OWN, PortNum.TRACEROUTE_APP, RouteDiscovery.ADAPTER.encode(RouteDiscovery.Builder().route(listOf(0x55)).snr_towards(listOf(20, 6)).build()).toByteString(), 7)
        val health = store.repeaters(NOW - 1).single()
        assertEquals(listOf(0x55, 1, 1, 1), listOf(health.node.num, health.hours, health.listened, health.routes))
        store.forgetSigns(NOW + 60 * 60_000)
        assertEquals(0, store.repeaters(NOW - 1).single().listened)
    }

    @Test
    fun `the charts read what the kept packets told`() {
        hear(1)
        assertEquals(listOf(NOW to 5f), store.vitals(ANA, OWN, NOW)[Vital.SNR])
        assertEquals(emptyMap<Vital, Any>(), store.vitals(ANA, OWN, NOW + 1))
    }

    @Test
    fun `a message too large for the radio does not wait`() {
        sent(69, Talk.Private(BOB))
        answer(OWN, 69, Routing.Error.TOO_LARGE)
        assertEquals(Delivery.FAILED, delivery(Talk.Private(BOB)))
    }

    @Test
    fun `nicknames and stars outlive the nodes`() {
        store.addNodes(listOf(NodeFacts(ANA, NOW - 10), NodeFacts(BOB, NOW - 10)))
        store.setNickname(ANA, "Vizinha")
        store.setFavorite(ANA, true)
        store.clear(Kept.NODES, NOW)
        assertEquals(listOf(ANA), store.nodes().map { it.num })
        store.clear()
        store.addNodes(listOf(NodeFacts(ANA, NOW)))
        assertEquals("Vizinha" to true, store.nodes().single().run { nickname to isFavorite })
    }

    @Test
    fun `an erased node leaves only its name, until it is heard again`() {
        val bob = NodeFacts(BOB, NOW - 1_000, longName = "Bob", lat = -15.0, lon = -47.0, hasKey = true)
        store.addNodes(listOf(NodeFacts(OWN, NOW), NodeFacts(ANA, NOW, longName = "Ana"), bob))
        hear(1, from = BOB, to = OWN)
        hear(2)
        store.setFavorite(BOB, true)
        val waiting = store.addUnsent(OWN, Talk.Private(BOB), "Oi", NOW)
        store.erase(listOf(BOB), OWN, withTalks = false, NOW + 1)
        assertEquals(setOf(OWN, ANA), store.nodes().map { it.num }.toSet())
        assertEquals("Bob", store.nodes(withErased = true).single { it.num == BOB }.longName)
        assertEquals(listOf(ANA), store.links(0).map { if (it.link.a == OWN) it.link.b else it.link.a })
        assertEquals(Delivery.FAILED, store.delivery(waiting))
        assertEquals(2, store.messages(OWN, Talk.Private(BOB), 9).size)
        assertEquals("Bob", store.inbox(OWN).names[BOB]?.longName)
        assertEquals(listOf(BOB), store.toForget(OWN))
        // The radio still gives it, and with a star.
        store.addNodes(listOf(bob))
        assertEquals(emptyMap<Int, Boolean>(), store.joinFavorites(OWN, setOf(ANA, BOB), setOf(BOB)))
        assertFalse(BOB in store.nodes().map { it.num })
        store.addNodes(listOf(NodeFacts(BOB, NOW + 5_000)))
        val back = store.nodes().single { it.num == BOB }
        assertEquals(listOf("Bob", null, false), listOf(back.longName, back.lat, back.isFavorite))
        assertEquals(emptyList<Int>(), store.toForget(OWN))
        store.erase(listOf(BOB), radio = null, withTalks = true, NOW + 6_000)
        assertEquals(emptyList<Message>(), store.messages(OWN, Talk.Private(BOB), 9))
        assertEquals(emptyList<Int>(), store.toForget(OWN))
    }

    @Test
    fun `favorites go both ways between the app and the radio`() {
        store.setFavorite(ANA, true)
        assertEquals(mapOf(ANA to true), store.joinFavorites(OWN, setOf(OWN, ANA, BOB), setOf(BOB)))
        store.setRadioFavorite(OWN, ANA, true)
        // Then BOB was taken off on the radio, and ANA here.
        store.setFavorite(ANA, false)
        assertEquals(mapOf(ANA to false), store.joinFavorites(OWN, setOf(OWN, ANA, BOB), setOf(ANA)))
    }

    @Test
    fun `silences count until the node is heard again`() {
        store.addNodes(listOf(NodeFacts(ANA, NOW)))
        for (i in 1..2) {
            store.setAsked(ANA, Check.PRESENCE, NOW + i)
            store.setAnswered(ANA, Check.PRESENCE, false, NOW + i)
        }
        assertEquals(2, store.nodes().single().silences)
        assertEquals(2, store.asked().single().tries)
        store.addNodes(listOf(NodeFacts(ANA, NOW + 5)))
        assertEquals(0, store.nodes().single().silences)
        assertEquals(0, store.asked().single().tries)
    }

    @Test
    fun `routes and marked places are kept`() {
        val route = RouteDiscovery.Builder().route(listOf(0x55)).snr_towards(listOf(20, 6)).build()
        hear(70, ANA, OWN, PortNum.TRACEROUTE_APP, RouteDiscovery.ADAPTER.encode(route).toByteString(), 7)
        assertEquals(listOf(OWN to 0x55, ANA to 0x55), store.routes(0).single().hops)
        fun mark(expire: Int) = Waypoint.ADAPTER.encode(Waypoint.Builder().id(5).name("Base").latitude_i(-150000000).longitude_i(-470000000).expire(expire).build()).toByteString()
        hear(71, port = PortNum.WAYPOINT_APP, payload = mark(0))
        assertEquals("Base", store.marks(0, NOW).single().name)
        hear(72, port = PortNum.WAYPOINT_APP, payload = mark(1))
        assertEquals(emptyList<Any>(), store.marks(0, NOW))
    }

    @Test
    fun `the history opens at an old message and is searched`() {
        for (id in 1..5) hear(id, payload = "Mensagem $id".encodeUtf8())
        val first = store.messages(OWN, Talk.Channel(0), 9).first()
        assertEquals(2, store.messages(OWN, Talk.Channel(0), 2).size)
        assertEquals(5, store.messages(OWN, Talk.Channel(0), 2, from = first.id).size)
        assertEquals(listOf(first), store.search(OWN, 0, 10) { "gem 1" in it.text })
    }

    @Test
    fun `an old database is brought up to date`() {
        app.deleteDatabase("mesh.db")
        val old = app.openOrCreateDatabase("mesh.db", 0, null)
        old.execSQL("""CREATE TABLE node (num INTEGER PRIMARY KEY, heard INTEGER, long_name TEXT, short_name TEXT, hardware TEXT, role TEXT,
            lat REAL, lon REAL, altitude INTEGER, battery INTEGER, voltage REAL, snr REAL, hops INTEGER, mqtt INTEGER NOT NULL)""")
        old.execSQL("""CREATE TABLE message (id INTEGER PRIMARY KEY AUTOINCREMENT, radio INTEGER NOT NULL, time INTEGER NOT NULL, channel INTEGER NOT NULL,
            peer INTEGER, sender INTEGER NOT NULL, packet_id INTEGER NOT NULL, text TEXT NOT NULL, reaction INTEGER NOT NULL, delivery TEXT NOT NULL, unread INTEGER NOT NULL)""")
        old.execSQL("CREATE TABLE channel (radio INTEGER NOT NULL, idx INTEGER NOT NULL, name TEXT NOT NULL, PRIMARY KEY (radio, idx)) WITHOUT ROWID")
        old.execSQL("CREATE TABLE packet (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, sender INTEGER NOT NULL, packet_id INTEGER NOT NULL, raw BLOB NOT NULL)")
        old.execSQL("CREATE TABLE link (a INTEGER NOT NULL, b INTEGER NOT NULL, kind TEXT NOT NULL, snr REAL, seen INTEGER NOT NULL, times INTEGER NOT NULL, PRIMARY KEY (a, b, kind)) WITHOUT ROWID")
        old.execSQL("INSERT INTO node VALUES ($ANA, $NOW, 'Ana', 'ANA', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 0)")
        old.execSQL("INSERT INTO message VALUES (1, $OWN, $NOW, 0, $BOB, $OWN, 80, 'Oi', 0, 'SENT', 0)")
        old.execSQL("INSERT INTO packet VALUES (1, $NOW, $ANA, 5, x'')")
        old.version = 1
        old.close()
        assertEquals("Ana", store.nodes().single().longName)
        assertEquals("the hours come from the packets", NOW / (60 * 60_000), store.readableDatabase.rawQuery("SELECT hour FROM sign WHERE num = $ANA", null).use { it.moveToFirst(); it.getLong(0) })
        answer(BOB, 80, Routing.Error.NONE)
        assertEquals(Delivery.DELIVERED, delivery(Talk.Private(BOB)))
    }

    @Test
    fun `the version before this one is brought up to date`() {
        store.writableDatabase.run {
            execSQL("INSERT INTO message (id, radio, time, channel, sender, packet_id, text, reaction, delivery, unread) VALUES (1, $OWN, $NOW, 0, $ANA, 5, 'Oi', 0, 'RECEIVED', 1)")
            for (column in listOf("first", "began", "aired", "chances")) execSQL("ALTER TABLE message DROP COLUMN $column")
            execSQL("ALTER TABLE node DROP COLUMN gone")
            execSQL("DROP TABLE removal")
            execSQL("DROP TABLE blocked")
            execSQL("ALTER TABLE channel DROP COLUMN own_key")
            version = 4
        }
        store.close()
        assertEquals("Oi", store.messages(OWN, Talk.Channel(0), 9).single().text)
        assertEquals(1, store.conversations(OWN).single().unread)
    }

    @Test
    fun `the channels of the version before this one are not taken for ones with a key of their own`() {
        store.writableDatabase.run {
            execSQL("ALTER TABLE channel DROP COLUMN own_key")
            execSQL("INSERT INTO channel (radio, idx, name) VALUES ($OWN, 1, 'Vizinhos')")
            version = 6
        }
        store.close()
        assertEquals(listOf("Vizinhos" to 0), store.readableDatabase.rawQuery("SELECT name, own_key FROM channel", null).use { it.moveToFirst(); listOf(it.getString(0) to it.getInt(1)) })
    }

    @Test
    fun `the link tells what was heard of a node without repeaters`() {
        for (id in 1..3) hear(id, ANA)
        hear(4, BOB)
        val direct = store.heardLink(BOB, NOW)
        assertEquals(1, direct.count)
        assertEquals(5f, direct.snr)
        assertEquals(-90, direct.rssi)
        assertEquals("older than asked", 0, store.heardLink(BOB, NOW + 1).count)
        assertEquals("never heard", 0, store.heardLink(0x99, 0).count)
    }

    @Test
    fun `what a blocked node writes is hidden until it is unblocked`() {
        val talk = Talk.Channel(0)
        val mine = store.addOutgoing(OWN, talk, 50, "Oi", NOW)
        hear(1, from = BOB, payload = "Ruim".encodeUtf8())
        hear(2, from = BOB, payload = "👎".encodeUtf8(), reactsTo = 50)
        hear(3, from = BOB, to = OWN)
        val waiting = store.addUnsent(OWN, Talk.Private(BOB), "Olá", NOW)
        store.setBlocked(BOB, true)
        assertEquals(Delivery.FAILED, store.delivery(waiting))
        assertNull("nobody is told of it", hear(4, from = BOB, to = OWN))
        assertNull(hear(5, from = BOB))
        assertEquals(listOf(mine), store.messages(OWN, talk, 9).map { it.id })
        assertTrue(store.reactions(OWN, talk).isEmpty())
        assertTrue(store.search(OWN, 0, 9) { "Ruim" in it.text }.isEmpty())
        assertEquals(listOf(talk to 0), store.conversations(OWN).map { it.latest.talk to it.unread })
        assertTrue(store.packets(9).all { it.isBlocked })
        assertEquals("the others go on", ANA, hear(6)!!.from)
        assertFalse(store.packets(1).single().isBlocked)
        store.setBlocked(BOB, false)
        assertEquals(setOf(Talk.Private(BOB), talk), store.conversations(OWN).map { it.latest.talk }.toSet())
        assertEquals(1, store.reactions(OWN, talk).size)
        assertTrue(store.packets(9).none { it.isBlocked })
    }

    @Test
    fun `places marked by a blocked node are hidden, even once it is erased`() {
        val place = Waypoint.Builder().id(7).name("Ruim").latitude_i(-157000000).longitude_i(-478000000).build()
        hear(1, port = PortNum.WAYPOINT_APP, payload = Waypoint.ADAPTER.encode(place).toByteString())
        assertEquals(1, store.marks(0, NOW).size)
        store.setBlocked(ANA, true)
        store.erase(listOf(ANA), null, withTalks = false, NOW)
        store.clear(Kept.NODES, null)
        assertEquals(0, store.marks(0, NOW).size)
        assertEquals(setOf(ANA), store.hidden())
    }

    @Test
    fun `in MeshCore whoever has the name of someone blocked is blocked too`() {
        store.addNodes(listOf(NodeFacts(1, NOW, "Bia", hardware = "MeshCore (canal)"), NodeFacts(2, NOW, "Bia", hardware = "RAK4631")))
        store.setBlocked(1, true)
        assertEquals(mapOf(1 to "Bia"), store.blocked())
        store.addNodes(listOf(NodeFacts(3, NOW, "Bia", hardware = "MeshCore")))
        assertEquals(setOf(1, 3), store.hidden())
        store.setBlocked(3, false)
        assertTrue(store.hidden().isEmpty())
    }

    @Test
    fun `a report has what was written and by whom`() {
        val message = hear(1, from = BOB, payload = "Ruim".encodeUtf8())!!
        val text = app.reportOf(BOB, "Bob", message, Reason.SPAM, "")
        for (part in listOf("Bob (!a1b2c3d4)", "Spam", "Ruim")) assertTrue(part, part in text)
    }

    @Test
    fun `a reaction goes with its message, which may have been sent more than once`() {
        val talk = Talk.Channel(0)
        val mine = store.addOutgoing(OWN, talk, 50, "Oi", NOW)
        store.setSentAgain(mine, 51, Again.BY_HAND, NOW)
        assertEquals(mine, hear(1, payload = "👍".encodeUtf8(), reactsTo = 50)!!.target)
        assertNull("the same one again", hear(2, payload = "👍".encodeUtf8(), reactsTo = 51))
        hear(3, BOB, payload = "👍".encodeUtf8(), reactsTo = 51)
        assertEquals(listOf(ANA, BOB), store.reactions(OWN, talk).getValue(mine).map { it.from })
        assertEquals(listOf(mine), store.messages(OWN, talk, 9).map { it.id })
        assertEquals("it counts as something new", 2, store.conversations(OWN).single().unread)
        // To one that is not here, it shows up by itself.
        assertNull(hear(4, payload = "🎉".encodeUtf8(), reactsTo = 99)!!.target)
        assertEquals(listOf("Oi", "🎉"), store.messages(OWN, talk, 9).map { it.text })
        val reaction = store.addReaction(OWN, store.message(mine)!!, 60, "😂", NOW)!!
        assertNull(store.addReaction(OWN, store.message(mine)!!, 61, "😂", NOW))
        store.setHanded(reaction, Delivery.FAILED, NOW)
        assertEquals("a reaction does not go again by itself", Delivery.FAILED, store.delivery(reaction))
        assertEquals(listOf(1, 51), textPacket(9, talk, "👍", 51).decoded!!.run { listOf(emoji, reply_id) })
    }

    @Test
    fun `a channel without a name is called after the preset`() {
        fun channel(index: Int, role: Channel.Role, name: String) =
            Channel.Builder().index(index).role(role).settings(ChannelSettings.Builder().name(name).build()).build()
        val channels = listOf(channel(0, Channel.Role.PRIMARY, ""), channel(1, Channel.Role.SECONDARY, "Brasília"), channel(2, Channel.Role.DISABLED, ""))
        assertEquals(mapOf(0 to ChannelFacts("LongFast"), 1 to ChannelFacts("Brasília")), channelsIn(channels, "LONG_FAST"))
    }

    @Test
    fun `only a key that not everyone has is a key of its own`() {
        fun hasOwnKey(key: String) = channelsIn(
            listOf(Channel.Builder().index(1).role(Channel.Role.SECONDARY).settings(ChannelSettings.Builder().psk(key.decodeHex()).build()).build()), null,
        ).getValue(1).hasOwnKey
        assertEquals(listOf(false, false, false, true), listOf("", "01", "d4f1bb3a20290759f0bcffabcf4e6901", "00112233445566778899aabbccddeeff").map(::hasOwnKey))
    }

    @Test
    fun `a private message leaves the key to the radio`() {
        val packet = textPacket(9, Talk.Private(BOB), "Olá")
        assertEquals(listOf(9, BOB, 0, true, "Olá"), packet.run { listOf(id, to, channel, want_ack, decoded!!.payload.utf8()) })
        assertEquals(listOf(EVERYONE, 2), textPacket(9, Talk.Channel(2), "Olá").run { listOf(to, channel) })
    }

    @Test
    fun `the conversations are the channels of the radio and who has messages`() {
        store.setChannels(OWN, mapOf(0 to ChannelFacts("LongFast"), 1 to ChannelFacts("Outro", hasOwnKey = true)))
        store.addNodes(listOf(NodeFacts(ANA, NOW, "Ana"), NodeFacts(BOB, NOW, "Bob")))
        store.setFavorite(ANA, true)
        val channels = listOf(Talk.Channel(0), Talk.Channel(1))
        assertEquals(channels, store.inbox(OWN).talks.map { it.first })
        hear(1, from = BOB, to = OWN)
        val inbox = store.inbox(OWN)
        assertEquals(channels + Talk.Private(BOB), inbox.talks.map { it.first })
        assertEquals(listOf(false, true), inbox.channels.values.map { it.hasOwnKey })
        assertEquals(setOf(Talk.Channel(0), Talk.Channel(1), Talk.Private(ANA), Talk.Private(BOB)), inbox.everyone.map { it.first }.toSet())
        assertEquals(listOf(Talk.Channel(1)), inbox.find(inbox.everyone, "outro").map { it.first })
    }
}
