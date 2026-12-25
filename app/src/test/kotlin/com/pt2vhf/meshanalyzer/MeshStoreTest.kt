package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.Link
import com.pt2vhf.meshanalyzer.core.LinkKind
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.contentsOf
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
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

    private fun hear(id: Int, from: Int = ANA, to: Int = EVERYONE, port: PortNum = PortNum.TEXT_MESSAGE_APP, payload: ByteString = "Olá".encodeUtf8(), request: Int = 0): Message? {
        val packet = MeshPacket.Builder().apply {
            this.from = from
            this.to = to
            this.id = id
            rx_rssi = -90
            rx_snr = 5f
            hop_start = 3
            hop_limit = 3
            transport_mechanism = MeshPacket.TransportMechanism.TRANSPORT_LORA
            decoded = Data.Builder().portnum(port).payload(payload).request_id(request).build()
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

    private fun sent(id: Int, talk: Talk) = store.addOutgoing(OWN, talk, id, "Oi", NOW).also { store.setHanded(it, Delivery.SENT) }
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
        sent(51, Talk.Channel(0))
        answer(OWN, 51, Routing.Error.MAX_RETRANSMIT)
        assertEquals(Delivery.UNCONFIRMED, delivery(Talk.Channel(0)))
    }

    @Test
    fun `an answer that comes before the radio takes the message stands`() {
        val id = store.addOutgoing(OWN, Talk.Channel(0), 52, "Oi", NOW)
        answer(OWN, 52, Routing.Error.NONE)
        store.setHanded(id, Delivery.SENT)
        assertEquals(Delivery.REPEATED, delivery(Talk.Channel(0)))
    }

    @Test
    fun `without an answer a message ends up unconfirmed`() {
        sent(53, Talk.Channel(0))
        store.expire(NOW)
        assertEquals(Delivery.SENT, delivery(Talk.Channel(0)))
        store.expire(NOW + 1)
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
    fun `the map leaves out what is old or came over the internet`() {
        store.addNodes(listOf(NodeFacts(OWN, null), NodeFacts(BOB, NOW, viaMqtt = true), NodeFacts(0x55, NOW - 5000)))
        hear(1)
        val (nodes, links) = store.shown(OWN, NOW - 1000, links = true, mqtt = false)
        assertEquals(setOf(OWN, ANA), nodes.map { it.num }.toSet())
        assertEquals(listOf(Link.of(OWN, ANA, LinkKind.DIRECT, 5f)), links.map { it.link })
        assertEquals(setOf(OWN, ANA, BOB), store.shown(OWN, NOW - 1000, links = true, mqtt = true).first.map { it.num }.toSet())
    }

    @Test
    fun `erasing leaves only the names of the channels`() {
        store.setChannels(OWN, mapOf(0 to "LongFast"))
        hear(1)
        store.clear()
        assertEquals(emptyList<Any>(), store.nodes() + store.links(0) + store.packets(10) + store.conversations(OWN))
        assertEquals(mapOf(0 to "LongFast"), store.channels(OWN))
    }

    @Test
    fun `a channel without a name is called after the preset`() {
        fun channel(index: Int, role: Channel.Role, name: String) =
            Channel.Builder().index(index).role(role).settings(ChannelSettings.Builder().name(name).build()).build()
        val channels = listOf(channel(0, Channel.Role.PRIMARY, ""), channel(1, Channel.Role.SECONDARY, "Brasília"), channel(2, Channel.Role.DISABLED, ""))
        assertEquals(mapOf(0 to "LongFast", 1 to "Brasília"), channelNames(channels, "LONG_FAST"))
    }

    @Test
    fun `a private message leaves the key to the radio`() {
        val packet = textPacket(9, Talk.Private(BOB), "Olá")
        assertEquals(listOf(9, BOB, 0, true, "Olá"), packet.run { listOf(id, to, channel, want_ack, decoded!!.payload.utf8()) })
        assertEquals(listOf(EVERYONE, 2), textPacket(9, Talk.Channel(2), "Olá").run { listOf(to, channel) })
    }
}
