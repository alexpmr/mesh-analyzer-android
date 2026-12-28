package com.pt2vhf.meshanalyzer.core

import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User

/** How long an answer may take, as it crosses the network twice. One that comes later still counts. */
const val ANSWER_TIMEOUT_MS = 60_000L

/** What a node can be asked. The firmware refuses a second one of a kind too soon, so [gapMs] goes between them. */
enum class Ask(val port: PortNum, val gapMs: Long) {
    /** Only whether it is there, and how long it takes to say so. */
    PING(PortNum.REPLY_APP, 10_000),
    ROUTE(PortNum.TRACEROUTE_APP, 30_000),
    TELEMETRY(PortNum.TELEMETRY_APP, 10_000),
    POSITION(PortNum.POSITION_APP, 10_000),
    NODE(PortNum.NODEINFO_APP, 10_000),
}

sealed interface Outcome {
    /** Not sent yet, because the one before it was a moment ago. */
    data object Queued : Outcome
    data object Waiting : Outcome
    data class Answered(val packet: MeshPacket) : Outcome

    /** The node, a radio on the way or the connected one said no. */
    data class Refused(val error: Routing.Error) : Outcome
    data object Silent : Outcome

    /** It did not get to the connected radio. */
    data object NotSent : Outcome
}

/** Something asked of [node] in the packet [id]. */
data class Question(val id: Int, val node: Int, val ask: Ask, val outcome: Outcome, /** Asked by the app itself. */ val isAuto: Boolean = false, /** From asking to the answer. */ val tookMs: Long? = null) {
    val isPending get() = outcome == Outcome.Queued || outcome == Outcome.Waiting

    /** This question once [packet] has come. Only what names the question answers it: nodes also tell these things unasked. */
    fun after(packet: MeshPacket): Question {
        val data = packet.decoded?.takeIf { it.request_id == id } ?: return this
        if (packet.from == node && data.portnum == ask.port) return copy(outcome = Outcome.Answered(packet))
        if (data.portnum != PortNum.ROUTING_APP || outcome is Outcome.Answered) return this
        return when (val error = data.payload.read(Routing.ADAPTER::decode)?.error_reason ?: Routing.Error.NONE) {
            // It arrived, or someone repeated it; the answer itself is another packet, unless that was the question.
            Routing.Error.NONE -> if (ask == Ask.PING && packet.from == node) copy(outcome = Outcome.Answered(packet)) else this
            Routing.Error.MAX_RETRANSMIT -> copy(outcome = Outcome.Silent)
            else -> copy(outcome = Outcome.Refused(error))
        }
    }

    /**
     * The packet that asks, on the [channel] where the node was heard. It tells nothing of this radio but its number, except
     * when asking who the node is: that also says who asks, and an empty [me] could wipe this radio's name over there. A ping
     * asks for no answer but the receipt that any node gives.
     */
    fun packet(channel: Int, me: User?): MeshPacket {
        val payload = when (ask) {
            Ask.PING -> "ping".encodeToByteArray()
            Ask.ROUTE -> RouteDiscovery.ADAPTER.encode(RouteDiscovery.Builder().build())
            Ask.TELEMETRY -> Telemetry.ADAPTER.encode(Telemetry.Builder().device_metrics(DeviceMetrics.Builder().build()).build())
            Ask.POSITION -> Position.ADAPTER.encode(Position.Builder().build())
            Ask.NODE -> User.ADAPTER.encode(requireNotNull(me) { "The radio has not told who it is" })
        }
        return MeshPacket.Builder()
            .id(id)
            .to(node)
            .channel(channel)
            .want_ack(true)
            .decoded(Data.Builder().portnum(ask.port).payload(payload.toByteString()).want_response(ask != Ask.PING).build())
            .build()
    }
}

/** Asks whoever hears this radio directly to say so, with how well. Nobody repeats it: the firmware refuses it with more hops. */
fun searchPacket(id: Int): MeshPacket = MeshPacket.Builder().id(id).to(EVERYONE).hop_limit(0)
    .decoded(Data.Builder().portnum(PortNum.TRACEROUTE_APP).payload(RouteDiscovery.ADAPTER.encode(RouteDiscovery.Builder().build()).toByteString()).want_response(true).build())
    .build()

/** Tells the network who this radio is, asking nothing of anyone. */
fun announcePacket(id: Int, me: User, hops: Int): MeshPacket = MeshPacket.Builder().id(id).to(EVERYONE).hop_limit(hops)
    .decoded(Data.Builder().portnum(PortNum.NODEINFO_APP).payload(User.ADAPTER.encode(me).toByteString()).build())
    .build()

/** Someone who hears this radio directly, by the SNR it heard [there] and the one its answer came [back] with. */
data class Neighbour(val node: Int, val there: Float?, val back: Float?)

/** Who [packet] says that heard the search [id]; null when it is not an answer to it. */
fun neighbourIn(packet: MeshPacket, id: Int): Neighbour? {
    if (packet.decoded?.portnum != PortNum.TRACEROUTE_APP || packet.decoded?.request_id != id || !packet.from.isNode()) return null
    return Neighbour(packet.from, routeIn(packet)?.there?.firstOrNull()?.snr, packet.rx_snr)
}

/** A radio that got the packet, and the SNR it got it with; null when it did not tell. */
data class Hop(val node: Int, val snr: Float?)

/** The ways there and back, each from its first radio on. [back] is empty when the answer does not tell it. */
data class Route(val there: List<Hop>, val back: List<Hop>)

/** The route in the [answer] to a traceroute; null when it is broken. */
fun routeIn(answer: MeshPacket): Route? {
    val found = answer.decoded?.payload?.read(RouteDiscovery.ADAPTER::decode) ?: return null
    fun way(through: List<Int>, to: Int, snrs: List<Int>) =
        (through + to).mapIndexed { i, node -> Hop(node, snrs.getOrNull(i)?.takeIf { it != UNKNOWN_ROUTE_SNR }?.let { it / 4f }) }
    val tellsBack = found.route_back.isNotEmpty() || found.snr_back.isNotEmpty()
    return Route(
        way(found.route, answer.from, found.snr_towards),
        if (tellsBack) way(found.route_back, answer.to, found.snr_back) else emptyList(),
    )
}

/** One hop of a way, from the radio that transmitted to the one that heard it with [snr]. */
data class Leg(val from: Int, val to: Int, val snr: Float?)

/** The hops of a way that starts at [start]. */
fun legsOf(start: Int, hops: List<Hop>): List<Leg> = (listOf(start) + hops.map { it.node }).zip(hops) { from, hop -> Leg(from, hop.node, hop.snr) }

/** How clear a signal is, by how far its SNR is above the lowest one that [spreadFactor] decodes. */
fun qualityOf(snr: Float, spreadFactor: Int): Quality = qualityOf(snr - snrLimit(spreadFactor))
