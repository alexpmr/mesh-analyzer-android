package com.pt2vhf.meshanalyzer.core

import okio.ByteString
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User
import org.meshtastic.proto.Waypoint
import java.io.IOException
import kotlin.math.abs

/** The number that addresses everyone, and also stands for a radio nobody could name in a route. */
const val EVERYONE = -1

/** The longest text sent, in bytes, as in the version for computers. */
const val MAX_TEXT_BYTES = 220

private const val MAX_CLOCK_LEAD_MS = 60_000L

// The firmware writes the SNR of a route in quarters of a dB, and this when it does not know it.
internal const val UNKNOWN_ROUTE_SNR = -128

/** What is known of a node, or what one packet tells of it: null is what it leaves out. */
data class NodeFacts(
    val num: Int,
    /** When the radio last heard of it; null when it never did. */
    val heardAt: Long?,
    val longName: String? = null,
    val shortName: String? = null,
    val hardware: String? = null,
    val role: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val altitudeM: Int? = null,
    /** Above 100 for a node with external power. */
    val battery: Int? = null,
    val voltage: Float? = null,
    /** Of its own signal, so only when it was heard with nobody in between. */
    val snr: Float? = null,
    val hops: Int? = null,
    /** Whether it came over the internet. */
    val viaMqtt: Boolean = false,
    /** When it told where it was. */
    val placedAt: Long? = null,
    /** Whether it gave its public key, with which private messages are sealed. */
    val hasKey: Boolean = false,
    /** What the person calls it. Only on this phone. */
    val nickname: String? = null,
    val isFavorite: Boolean = false,
    /** When it last answered a check of presence, and how many it has left unanswered since it was last heard. */
    val answeredAt: Long? = null,
    val silences: Int = 0,
)

enum class LinkKind {
    /** This radio heard the other one itself. */
    DIRECT,

    /** One of the two told that it hears the other. */
    NEIGHBOR,

    /** Part of the way a traceroute went. */
    ROUTE,

    /** What came over the internet, which is no radio link. */
    MQTT,
}

/** Two nodes that reached each other, in no particular order: [a] is always the lower number. */
class Link private constructor(val a: Int, val b: Int, val kind: LinkKind, val snr: Float?) {
    override fun equals(other: Any?) = other is Link && a == other.a && b == other.b && kind == other.kind && snr == other.snr
    override fun hashCode() = 31 * a + b
    override fun toString() = "$a-$b $kind $snr"

    companion object {
        /** Null when one of the two is unknown or they are the same. */
        fun of(one: Int, other: Int, kind: LinkKind, snr: Float?): Link? =
            if (one == other || !one.isNode() || !other.isNode()) null else Link(minOf(one, other), maxOf(one, other), kind, snr)
    }
}

/** The answer to a message sent by this radio. */
data class Receipt(val messageId: Int, val from: Int, val error: Routing.Error)

/** A place someone marked for the others. [expiresAt] is null when it stays. */
data class Mark(val id: Int, val from: Int, val name: String, val description: String, val lat: Double, val lon: Double, val expiresAt: Long?)

data class Text(
    val text: String,
    val isReaction: Boolean,
    /** The packet with the message it is a reaction to. */
    val target: Int? = null,
    /** What it is when the message that it names is known here. Otherwise it is only a text that looks like one. */
    val coreReaction: CoreReaction? = null,
    /** Who wrote it, when the sender is a room server that passes it on. */
    val author: Int? = null,
    /** By the clock of the sender, in seconds, for MeshCore, where it is part of what names a message. */
    val stamp: Long? = null,
)

/** What a packet tells about the network. */
data class Contents(
    val node: NodeFacts?,
    val links: List<Link> = emptyList(),
    val text: Text? = null,
    val receipt: Receipt? = null,
    val mark: Mark? = null,
    /** What the sender told of itself, for knowing how fresh each thing is. */
    val told: Ask? = null,
    /** The hops of a traceroute. */
    val route: List<Link> = emptyList(),
    /** The ways it is known to have gone, one after the other, each by the nodes along it in their order. */
    val trails: List<List<Int>> = emptyList(),
    /** What it tells of nodes other than its sender. */
    val others: List<NodeFacts> = emptyList(),
)

fun Int.isNode() = this != 0 && this != EVERYONE

/** A node's number the way Meshtastic writes it. */
fun nodeId(num: Int) = "!%08x".format(num)

/** When the radio received [packet], as it hands over later what it heard while no phone was connected. */
fun heardAt(packet: MeshPacket, nowMillis: Long): Long {
    val time = packet.rx_time?.toMillis() ?: return nowMillis
    return if (time in 1..nowMillis + MAX_CLOCK_LEAD_MS) minOf(time, nowMillis) else nowMillis
}

/** What [packet] tells, [ownNode] being the connected radio. */
fun contentsOf(packet: MeshPacket, ownNode: Int, nowMillis: Long): Contents {
    if (!packet.from.isNode()) return Contents(node = null)
    val viaMqtt = packet.via_mqtt || packet.transport_mechanism == MeshPacket.TransportMechanism.TRANSPORT_MQTT
    val hops = packet.hops().takeIf { !viaMqtt && packet.from != ownNode }
    val isDirect = hops == 0 && (packet.rx_rssi ?: 0) != 0 && packet.cameOverLora()
    val snr = packet.rx_snr.takeIf { isDirect }
    val heard = NodeFacts(packet.from, heardAt(packet, nowMillis), snr = snr, hops = hops, viaMqtt = viaMqtt)
    val reception = when {
        viaMqtt -> Link.of(ownNode, packet.from, LinkKind.MQTT, null)
        isDirect -> Link.of(ownNode, packet.from, LinkKind.DIRECT, snr)
        else -> null
    }
    val data = packet.decoded
    // Another radio may ask with the same kind of packet, and then it tells nothing.
    val told = data?.let { Ask.entries.find { ask -> ask.port == it.portnum } }?.takeIf { it != Ask.ROUTE || data.request_id != 0 }
    return Contents(
        node = data?.let { heard.with(it) } ?: heard,
        links = listOfNotNull(reception) + data?.let { linksIn(it, packet, viaMqtt) }.orEmpty(),
        text = data?.takeIf { it.portnum == PortNum.TEXT_MESSAGE_APP && it.payload.size > 0 }?.let { Text(it.payload.utf8(), it.emoji != 0, it.reply_id.takeIf { id -> id != 0 && it.emoji != 0 }) },
        receipt = data?.takeIf { it.portnum == PortNum.ROUTING_APP && it.request_id != 0 }?.let { answer ->
            answer.payload.read(Routing.ADAPTER::decode)?.takeIf { it.route_request == null && it.route_reply == null }
                ?.let { Receipt(answer.request_id, packet.from, it.error_reason ?: Routing.Error.NONE) }
        },
        mark = data?.takeIf { it.portnum == PortNum.WAYPOINT_APP }?.payload?.read(Waypoint.ADAPTER::decode)?.let { markOf(it, packet.from) },
        told = told?.takeIf { data.payload.size > 0 },
        route = data?.takeIf { it.portnum == PortNum.TRACEROUTE_APP }?.let { linksIn(it, packet, viaMqtt) }.orEmpty(),
        trails = if (viaMqtt) emptyList() else data?.let { tracedIn(it, packet) }?.ifEmpty { null } ?: if (isDirect) listOf(listOf(packet.from, ownNode)) else emptyList(),
    )
}

private fun markOf(point: Waypoint, from: Int): Mark? {
    val lat = (point.latitude_i ?: return null) / 1e7
    val lon = (point.longitude_i ?: return null) / 1e7
    if (abs(lat) > 90 || abs(lon) > 180) return null
    return Mark(point.id, from, point.name.orEmpty().trim(), point.description.orEmpty().trim(), lat, lon, point.expire.takeIf { it != 0 }?.toMillis())
}

/** What the connected radio remembers of a node. */
fun factsOf(info: NodeInfo): NodeFacts = NodeFacts(
    info.num,
    heardAt = info.last_heard.takeIf { it != 0 }?.toMillis(),
    hops = info.hops_away.takeIf { !info.via_mqtt },
    snr = info.snr.takeIf { it != 0f && info.hops_away == 0 && !info.via_mqtt },
    viaMqtt = info.via_mqtt,
).with(info.user).with(info.position).with(info.device_metrics).run {
    copy(placedAt = info.position?.time?.takeIf { it != 0 && lat != null }?.toMillis())
}

private fun NodeFacts.with(data: Data): NodeFacts = when (data.portnum) {
    PortNum.NODEINFO_APP -> with(data.payload.read(User.ADAPTER::decode))
    PortNum.POSITION_APP -> with(data.payload.read(Position.ADAPTER::decode)).run { if (lat == null) this else copy(placedAt = heardAt) }
    PortNum.TELEMETRY_APP -> with(data.payload.read(Telemetry.ADAPTER::decode)?.device_metrics)
    else -> this
}

private fun NodeFacts.with(user: User?): NodeFacts = if (user == null) this else copy(
    longName = user.long_name.trim().ifEmpty { null },
    shortName = user.short_name.trim().ifEmpty { null },
    hardware = user.hw_model.name.takeIf { it != "UNSET" },
    role = user.role.name,
    hasKey = hasKey || user.public_key.size > 0,
)

private fun NodeFacts.with(position: Position?): NodeFacts {
    val lat = (position?.latitude_i ?: return this) / 1e7
    val lon = (position.longitude_i ?: return this) / 1e7
    // A radio with no position yet says 0, 0.
    if (abs(lat) > 90 || abs(lon) > 180 || abs(lat) < 0.01 && abs(lon) < 0.01) return this
    return copy(lat = lat, lon = lon, altitudeM = position.altitude)
}

private fun NodeFacts.with(metrics: DeviceMetrics?): NodeFacts =
    if (metrics == null) this else copy(battery = metrics.battery_level, voltage = metrics.voltage?.takeIf { it > 0 })

private fun linksIn(data: Data, packet: MeshPacket, viaMqtt: Boolean): List<Link> = when (data.portnum) {
    PortNum.NEIGHBORINFO_APP -> data.payload.read(NeighborInfo.ADAPTER::decode)?.neighbors.orEmpty()
        .mapNotNull { Link.of(packet.from, it.node_id, LinkKind.NEIGHBOR, it.snr) }

    PortNum.TRACEROUTE_APP -> data.payload.read(RouteDiscovery.ADAPTER::decode)?.let { found ->
        val kind = if (viaMqtt) LinkKind.MQTT else LinkKind.ROUTE
        val isAnswer = data.request_id != 0
        val asker = if (isAnswer) packet.to else packet.from
        val asked = if (isAnswer) packet.from else packet.to
        hopsOf(asker, found.route, asked, found.snr_towards, kind) + hopsOf(asked, found.route_back, asker, found.snr_back, kind)
    }.orEmpty()

    else -> emptyList()
}

/** The ways there and back that the answer to a traceroute tells. */
private fun tracedIn(data: Data, packet: MeshPacket): List<List<Int>> {
    if (data.portnum != PortNum.TRACEROUTE_APP || data.request_id == 0) return emptyList()
    val found = data.payload.read(RouteDiscovery.ADAPTER::decode) ?: return emptyList()
    fun made(from: Int, through: List<Int>, to: Int, snrs: List<Int>) = (listOf(from) + through + to).take(snrs.size + 1)
    return knownPartsOf(made(packet.to, found.route, packet.from, found.snr_towards)) + knownPartsOf(made(packet.from, found.route_back, packet.to, found.snr_back))
}

/** The stretches of [way] between nodes that are known, null being one that is not. Nothing is drawn across what is not known. */
internal fun knownPartsOf(way: List<Int?>): List<List<Int>> {
    val parts = mutableListOf(mutableListOf<Int>())
    for (node in way) if (node == null || !node.isNode()) parts += mutableListOf<Int>() else if (node != parts.last().lastOrNull()) parts.last() += node
    return parts.filter { it.size > 1 }
}

/** The one among [nodes] that transmitted [packet] last, by the only byte of its number that comes along; null when several may be. */
fun relayerOf(packet: MeshPacket, nodes: Collection<Int>, ownNode: Int): Int? {
    if (packet.via_mqtt || packet.relay_node == 0 || packet.hops() == 0) return null
    return nodes.filter { it != ownNode && (it and 0xff).let { last -> if (last == 0) 0xff else last } == packet.relay_node }.singleOrNull()
}

/**
 * The hops already made on the way [from] one end [to] the other. Each radio that receives a traceroute adds the SNR it
 * heard, so there are as many hops as values: one heard halfway says nothing about the rest of the way.
 */
private fun hopsOf(from: Int, through: List<Int>, to: Int, snrs: List<Int>, kind: LinkKind): List<Link> =
    (listOf(from) + through + to).zipWithNext().zip(snrs).mapNotNull { (hop, snr) ->
        Link.of(hop.first, hop.second, kind, if (snr == UNKNOWN_ROUTE_SNR) null else snr / 4f)
    }

private fun Int.toMillis() = (toLong() and 0xFFFFFFFFL) * 1000

/** Null when a node sent something that is not what it says it is. */
fun <T> ByteString.read(decode: (ByteString) -> T): T? = try {
    decode(this)
} catch (_: IOException) {
    null
}
