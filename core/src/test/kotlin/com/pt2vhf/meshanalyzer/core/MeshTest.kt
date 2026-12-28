package com.pt2vhf.meshanalyzer.core

import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Neighbor
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User

private const val OWN = 0x10
private const val ANA = 0x21
private const val BOB = 0x32
private const val CAR = 0x43
private const val NOW = 1_800_000_000_000

class MeshTest {
    private fun packet(port: PortNum, payload: ByteString, change: MeshPacket.Builder.() -> Unit = {}, data: Data.Builder.() -> Unit = {}) =
        MeshPacket.Builder().apply {
            from = ANA
            to = EVERYONE
            id = 7
            rx_time = (NOW / 1000 - 5).toInt()
            rx_rssi = -90
            rx_snr = 4.5f
            hop_start = 3
            hop_limit = 3
            transport_mechanism = MeshPacket.TransportMechanism.TRANSPORT_LORA
            decoded = Data.Builder().portnum(port).payload(payload).apply(data).build()
            change()
        }.build()

    private fun read(packet: MeshPacket) = contentsOf(packet, OWN, NOW)

    @Test
    fun `a text heard directly makes a link with its signal`() {
        val contents = read(packet(PortNum.TEXT_MESSAGE_APP, "Olá".encodeUtf8()))
        assertEquals(Text("Olá", isReaction = false), contents.text)
        assertEquals(listOf(Link.of(OWN, ANA, LinkKind.DIRECT, 4.5f)), contents.links)
        assertEquals(NodeFacts(ANA, NOW - 5_000, snr = 4.5f, hops = 0), contents.node)
    }

    @Test
    fun `a repeated packet has the signal of whoever repeated it, not of its sender`() {
        val contents = read(packet(PortNum.TEXT_MESSAGE_APP, "Olá".encodeUtf8(), { hop_limit = 1 }))
        assertEquals(NodeFacts(ANA, NOW - 5_000, snr = null, hops = 2), contents.node)
        assertEquals(emptyList<Link>(), contents.links)
    }

    @Test
    fun `what comes over the internet is never a radio link`() {
        val contents = read(packet(PortNum.TEXT_MESSAGE_APP, "Olá".encodeUtf8(), { via_mqtt = true }))
        assertEquals(listOf(Link.of(OWN, ANA, LinkKind.MQTT, null)), contents.links)
        assertEquals(NodeFacts(ANA, NOW - 5_000, viaMqtt = true), contents.node)
    }

    @Test
    fun `node, position and telemetry packets describe their sender`() {
        val user = User.Builder().long_name("Ana Móvel").short_name("ANA").hw_model(HardwareModel.HELTEC_V3).build()
        val named = read(packet(PortNum.NODEINFO_APP, User.ADAPTER.encode(user).toByteString())).node!!
        assertEquals(listOf("Ana Móvel", "ANA", "HELTEC_V3", "CLIENT"), named.run { listOf(longName, shortName, hardware, role) })

        val position = Position.Builder().latitude_i(-157_900_000).longitude_i(-478_800_000).altitude(1100).build()
        val placed = read(packet(PortNum.POSITION_APP, Position.ADAPTER.encode(position).toByteString())).node!!
        assertEquals(listOf(-15.79, -47.88, 1100), placed.run { listOf(lat, lon, altitudeM) })

        val nowhere = Position.Builder().latitude_i(0).longitude_i(0).build()
        assertNull(read(packet(PortNum.POSITION_APP, Position.ADAPTER.encode(nowhere).toByteString())).node!!.lat)

        val metrics = Telemetry.Builder().device_metrics(DeviceMetrics.Builder().battery_level(80).voltage(3.9f).build()).build()
        val powered = read(packet(PortNum.TELEMETRY_APP, Telemetry.ADAPTER.encode(metrics).toByteString())).node!!
        assertEquals(listOf(80, 3.9f), powered.run { listOf(battery, voltage) })
    }

    @Test
    fun `broken contents still count as heard`() {
        val contents = read(packet(PortNum.POSITION_APP, byteArrayOf(0x0d, 1).toByteString()))
        assertEquals(NodeFacts(ANA, NOW - 5_000, snr = 4.5f, hops = 0), contents.node)
    }

    @Test
    fun `neighbours make links whoever tells them`() {
        val info = NeighborInfo.Builder().node_id(ANA).neighbors(
            listOf(Neighbor.Builder().node_id(BOB).snr(6f).build(), Neighbor.Builder().node_id(0).build()),
        ).build()
        val links = read(packet(PortNum.NEIGHBORINFO_APP, NeighborInfo.ADAPTER.encode(info).toByteString(), { hop_limit = 2 })).links
        assertEquals(listOf(Link.of(ANA, BOB, LinkKind.NEIGHBOR, 6f)), links)
    }

    private fun traceroute(found: RouteDiscovery.Builder, answer: Boolean, to: Int) = read(
        packet(PortNum.TRACEROUTE_APP, RouteDiscovery.ADAPTER.encode(found.build()).toByteString(), { hop_limit = 2; this.to = to }) {
            if (answer) request_id = 9
        },
    ).links

    @Test
    fun `a traceroute gives the way there and back`() {
        val found = RouteDiscovery.Builder().route(listOf(BOB)).snr_towards(listOf(20, -10)).route_back(listOf(CAR)).snr_back(listOf(8, -128))
        assertEquals(
            listOf(
                Link.of(OWN, BOB, LinkKind.ROUTE, 5f), Link.of(BOB, ANA, LinkKind.ROUTE, -2.5f),
                Link.of(ANA, CAR, LinkKind.ROUTE, 2f), Link.of(CAR, OWN, LinkKind.ROUTE, null),
            ),
            traceroute(found, answer = true, to = OWN),
        )
    }

    @Test
    fun `a traceroute on its way gives only the hops already made`() {
        val found = RouteDiscovery.Builder().route(listOf(BOB)).snr_towards(listOf(20))
        assertEquals(listOf(Link.of(ANA, BOB, LinkKind.ROUTE, 5f)), traceroute(found, answer = false, to = CAR))
        assertEquals(emptyList<Link>(), traceroute(RouteDiscovery.Builder(), answer = false, to = CAR))
    }

    @Test
    fun `an unknown radio on the way leaves a gap`() {
        val found = RouteDiscovery.Builder().route(listOf(EVERYONE, BOB)).snr_towards(listOf(20, 16, 12))
        assertEquals(listOf(Link.of(BOB, ANA, LinkKind.ROUTE, 3f)), traceroute(found, answer = true, to = OWN))
    }

    @Test
    fun `an answer tells which message it is about`() {
        val refused = Routing.Builder().error_reason(Routing.Error.MAX_RETRANSMIT).build()
        val contents = read(packet(PortNum.ROUTING_APP, Routing.ADAPTER.encode(refused).toByteString()) { request_id = 55 })
        assertEquals(Receipt(55, ANA, Routing.Error.MAX_RETRANSMIT), contents.receipt)
        val accepted = Routing.Builder().error_reason(Routing.Error.NONE).build()
        assertEquals(Routing.Error.NONE, read(packet(PortNum.ROUTING_APP, Routing.ADAPTER.encode(accepted).toByteString()) { request_id = 55 }).receipt!!.error)
    }

    @Test
    fun `the time comes from the radio only while it makes sense`() {
        assertEquals(NOW - 5_000, heardAt(packet(PortNum.TEXT_MESSAGE_APP, ByteString.EMPTY), NOW))
        assertEquals(NOW, heardAt(packet(PortNum.TEXT_MESSAGE_APP, ByteString.EMPTY, { rx_time = null }), NOW))
        assertEquals(NOW, heardAt(packet(PortNum.TEXT_MESSAGE_APP, ByteString.EMPTY, { rx_time = (NOW / 1000 + 9_000).toInt() }), NOW))
    }

    @Test
    fun `the radio's own list says who was never heard`() {
        val user = User.Builder().long_name("Bob").short_name("BOB").build()
        assertNull(factsOf(NodeInfo.Builder().num(BOB).user(user).build()).heardAt)
        val heard = factsOf(NodeInfo.Builder().num(BOB).last_heard(1_800_000_000).hops_away(2).snr(3f).build())
        assertEquals(NodeFacts(BOB, NOW, hops = 2), heard)
    }

    @Test
    fun `node numbers are written as in Meshtastic`() {
        assertEquals("!a1b2c3d4", nodeId(0xa1b2c3d4.toInt()))
        assertEquals("!00000010", nodeId(OWN))
    }

    @Test
    fun `the ways a packet went are only those that are known`() {
        fun trails(found: RouteDiscovery.Builder, answer: Boolean) = read(
            packet(PortNum.TRACEROUTE_APP, RouteDiscovery.ADAPTER.encode(found.build()).toByteString(), { hop_limit = 2; to = OWN }) { if (answer) request_id = 9 },
        ).trails
        assertEquals(listOf(listOf(ANA, OWN)), read(packet(PortNum.TEXT_MESSAGE_APP, "Olá".encodeUtf8())).trails)
        assertEquals(emptyList<List<Int>>(), read(packet(PortNum.TEXT_MESSAGE_APP, "Olá".encodeUtf8(), { hop_limit = 1 })).trails)
        val found = RouteDiscovery.Builder().route(listOf(BOB)).snr_towards(listOf(20, -10)).route_back(listOf(EVERYONE, CAR)).snr_back(listOf(8, 8, 8))
        assertEquals(listOf(listOf(OWN, BOB, ANA), listOf(CAR, OWN)), trails(found, answer = true))
        assertEquals(emptyList<List<Int>>(), trails(found, answer = false))
    }

    @Test
    fun `who repeated a packet is told by one byte, unless several have it`() {
        val repeated = packet(PortNum.TEXT_MESSAGE_APP, "Olá".encodeUtf8(), { hop_limit = 1; relay_node = BOB })
        assertEquals(BOB, relayerOf(repeated, listOf(ANA, BOB, CAR), OWN))
        assertNull(relayerOf(repeated, listOf(BOB, 0x100 + BOB), OWN))
        assertNull(relayerOf(repeated, listOf(ANA, CAR), OWN))
        assertNull(relayerOf(repeated.newBuilder().via_mqtt(true).build(), listOf(BOB), OWN))
        // Straight from its sender.
        assertNull(relayerOf(repeated.newBuilder().hop_limit(3).relay_node(ANA).build(), listOf(ANA, BOB), OWN))
        // A number that ends in zero comes as the byte 255.
        assertEquals(0x500, relayerOf(repeated.newBuilder().relay_node(0xff).build(), listOf(0x500, BOB), OWN))
    }
}
