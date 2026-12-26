package com.pt2vhf.meshanalyzer.core

import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

private const val HOUR_MS = 60 * 60_000L

/** What a chart of a node can show. */
enum class Vital { BATTERY, VOLTAGE, SNR, CHANNEL_USE }

/** How far back a chart goes, and the time each of its points stands for. */
enum class Span(val hours: Int, val stepMs: Long) {
    DAY(24, HOUR_MS / 2),
    WEEK(7 * 24, 3 * HOUR_MS),
    MONTH(30 * 24, 12 * HOUR_MS),
}

/** What [packet] tells of the one who sent it, [own] being the connected radio. */
fun vitalsIn(packet: MeshPacket, own: Int): Map<Vital, Float> = buildMap {
    val facts = contentsOf(packet, own, 0).node ?: return@buildMap
    // Only when it was heard with nobody in between is the signal its own.
    facts.snr?.let { put(Vital.SNR, it) }
    // More than 100 is a radio with external power.
    facts.battery?.takeIf { it in 1..100 }?.let { put(Vital.BATTERY, it.toFloat()) }
    facts.voltage?.let { put(Vital.VOLTAGE, it) }
    val data = packet.decoded?.takeIf { it.portnum == PortNum.TELEMETRY_APP } ?: return@buildMap
    data.payload.read(Telemetry.ADAPTER::decode)?.device_metrics?.channel_utilization?.let { put(Vital.CHANNEL_USE, it) }
}

/** The average of each step of [span] up to [now], null where nothing was told. [told] has when and how much. */
fun timeline(told: List<Pair<Long, Float>>, span: Span, now: Long): List<Float?> {
    val steps = (span.hours * HOUR_MS / span.stepMs).toInt()
    val start = now - steps * span.stepMs
    val by = told.filter { it.first in start + 1..now }.groupBy { ((it.first - start - 1) / span.stepMs).toInt() }
    return List(steps) { step -> by[step]?.map { it.second }?.average()?.toFloat() }
}
