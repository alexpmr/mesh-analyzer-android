package com.pt2vhf.meshanalyzer.core

import kotlinx.serialization.json.JsonPrimitive
import org.meshtastic.proto.NodeInfo

/** A node of the connected radio's list. [lat] and [lon] are null when it never told where it is. */
data class Node(
    val num: Int,
    val longName: String?,
    val shortName: String?,
    val lat: Double?,
    val lon: Double?,
    val lastHeardMillis: Long?,
    val snr: Float?,
    val hops: Int?,
) {
    val label: String get() = shortName ?: longName ?: "!%08x".format(num)
}

fun nodeOf(info: NodeInfo): Node {
    val lat = info.position?.latitude_i
    val lon = info.position?.longitude_i
    // 0,0 is what a node without a fix sends.
    val placed = lat != null && lon != null && (lat != 0 || lon != 0)
    return Node(
        num = info.num,
        longName = info.user?.long_name?.ifBlank { null },
        shortName = info.user?.short_name?.ifBlank { null },
        lat = if (placed) lat!! / 1e7 else null,
        lon = if (placed) lon!! / 1e7 else null,
        lastHeardMillis = info.last_heard.takeIf { it > 0 }?.let { it * 1000L },
        snr = info.snr,
        hops = info.hops_away,
    )
}

/** The nodes that have a place, for the map. */
fun nodesGeoJson(nodes: Collection<Node>, ownNode: Int): String = nodes.filter { it.lat != null }.joinToString(
    ",",
    """{"type":"FeatureCollection","features":[""",
    "]}",
) {
    """{"type":"Feature","geometry":{"type":"Point","coordinates":[${"%.6f".format(java.util.Locale.ROOT, it.lon)},""" +
        """${"%.6f".format(java.util.Locale.ROOT, it.lat)}]},"properties":{"label":${JsonPrimitive(it.label)},"own":${it.num == ownNode}}}"""
}
