package com.pt2vhf.meshanalyzer.core

import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

private const val HOUR_MS = 60 * 60_000L
private const val DAY_MS = 24 * HOUR_MS

/** How long a node heard counts as online. */
const val ONLINE_MS = 2 * HOUR_MS

private const val PRESENCE_WINDOW_MS = 72 * HOUR_MS
private const val SPOKE_MS = DAY_MS
private const val MAX_PER_HOUR = 24
private const val MAX_PRESENCE_PER_HOUR = MAX_PER_HOUR / 2
private const val MIN_GAP_MS = 60_000L
private const val PRESENCE_RETRY_MS = 30 * 60_000L
private const val FACT_RETRY_MS = 15 * 60_000L
private const val ANSWERED_REST_MS = 6 * HOUR_MS
private const val MAX_CHANNEL_USE = 25f
private const val MAX_AIR_USE = 7f

// These do not answer, or sleep most of the time.
private val quiet = setOf("CLIENT_MUTE", "TRACKER", "TAK_TRACKER", "SENSOR")

/** What the app asks the nodes by itself, when the person wants it to. */
enum class Check(val ask: Ask, /** How long what it brings stays fresh. */ val freshMs: Long) {
    NODE(Ask.NODE, 30 * DAY_MS),
    POSITION(Ask.POSITION, 7 * DAY_MS),
    TELEMETRY(Ask.TELEMETRY, DAY_MS),
    ROUTE(Ask.ROUTE, 14 * DAY_MS),

    /** Whether a silent node is still there. Any answer will do, and who it is is the shortest one. */
    PRESENCE(Ask.NODE, 0),
}

/** What was asked of [node] before: [sentAt] and [tries] since it last answered, and when [told] it was last heard of. */
data class Asked(val node: Int, val check: Check, val told: Long?, val sentAt: Long?, val dueAt: Long, val tries: Int)

/** When to ask again after [tries] with no answer. */
fun retryAfter(check: Check, tries: Int): Long {
    val first = if (check == Check.PRESENCE) PRESENCE_RETRY_MS shl (tries - 1).coerceIn(0, 6) else FACT_RETRY_MS shl tries.coerceIn(0, 7)
    return first.coerceAtMost(DAY_MS)
}

/** When to ask again after an answer. */
fun restAfter(check: Check): Long = if (check == Check.PRESENCE) ONLINE_MS else ANSWERED_REST_MS

/** Whether the radio says that the air has no room for what can wait. */
fun isAirBusy(channelUse: Float?, airUse: Float?) = (channelUse ?: 0f) > MAX_CHANNEL_USE || (airUse ?: 0f) > MAX_AIR_USE

/** How much of the time the channel is in use and the radio [ownNode] transmits, when [packet] is it telling so. */
fun airIn(packet: MeshPacket, ownNode: Int): Pair<Float?, Float?>? {
    val data = packet.decoded?.takeIf { packet.from == ownNode && it.portnum == PortNum.TELEMETRY_APP } ?: return null
    return data.payload.read(Telemetry.ADAPTER::decode)?.device_metrics?.let { it.channel_utilization to it.air_util_tx }
}

/** Which of [recent], the checks already sent and when, leaves room for one more at [now]. */
private fun room(recent: List<Pair<Long, Check>>, now: Long): (Check) -> Boolean {
    val hour = recent.filter { (at, _) -> now - at < HOUR_MS }
    if (hour.size >= MAX_PER_HOUR || hour.any { (at, _) -> now - at < MIN_GAP_MS }) return { false }
    val presence = hour.count { (_, check) -> check == Check.PRESENCE }
    return { it != Check.PRESENCE || presence < MAX_PRESENCE_PER_HOUR }
}

/**
 * What to ask next, null being nothing: first what is missing, then who has been silent the longest, then what is old. The
 * same rules as in the version for computers. A MeshCore node is never asked by the app itself.
 */
fun nextCheck(nodes: List<NodeFacts>, asked: List<Asked>, wanted: Set<Check>, recent: List<Pair<Long, Check>>, own: Int, now: Long): Pair<Int, Check>? {
    val hasRoom = room(recent, now)
    val before = asked.associateBy { it.node to it.check }
    val open = nodes.filter { it.num != own && it.num.isNode() && !it.viaMqtt && !it.isMeshCore && it.heardAt != null }
    val candidates = open.flatMap { node ->
        val age = now - node.heardAt!!
        wanted.filter(hasRoom).mapNotNull { check ->
            val past = before[node.num to check]
            // Heard again since: the count of silences starts over.
            val isBack = check == Check.PRESENCE && past?.sentAt?.let { node.heardAt > it } == true
            if (past != null && past.dueAt > now && !isBack) return@mapNotNull null
            if (check == Check.PRESENCE) {
                if (age !in ONLINE_MS..PRESENCE_WINDOW_MS || node.role in quiet) return@mapNotNull null
                return@mapNotNull Triple(node.num to check, 1, node.heardAt)
            }
            if (age > SPOKE_MS) return@mapNotNull null
            val has = when (check) {
                Check.NODE -> node.longName != null && node.shortName != null && node.hardware != null
                Check.POSITION -> node.lat != null
                Check.TELEMETRY -> node.battery != null || node.voltage != null
                else -> true
            }
            val told = maxOf(past?.told ?: 0, if (check == Check.POSITION) node.placedAt ?: 0 else 0)
            if (has && told != 0L && now - told < check.freshMs) null else Triple(node.num to check, if (has) 2 else 0, past?.sentAt ?: 0)
        }
    }
    return candidates.minWithOrNull(compareBy({ it.second }, { it.third }))?.first
}

/** Someone is on the [radio] list, and [base] is what that list was when the app last saw it: changes from both sides stay. */
fun mergeFavorites(local: Set<Int>, base: Set<Int>, radio: Set<Int>): Set<Int> = local + (radio - base) - (base - radio)
