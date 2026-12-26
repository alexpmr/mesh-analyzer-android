package com.pt2vhf.meshanalyzer.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val EARTH_M = 6_371_000.0

// Radio bends a little with the air, as if the Earth were larger.
private const val BENT_EARTH_M = EARTH_M * 4 / 3
private const val NOISE_FIGURE_DB = 6.0

/** The service that tells the heights takes up to 100 points at a time. */
const val PATH_POINTS = 100
const val MIN_PATH_M = 20.0
const val MAX_PATH_M = 300_000.0

data class Spot(val lat: Double, val lon: Double)

/** What the two radios are like. Powers and gains are those of the version for computers until the person says otherwise. */
data class PathRadio(
    val frequencyMHz: Double = 915.0,
    val powerDbm: Double = 22.0,
    val bandwidthKHz: Double = 250.0,
    val spreadFactor: Int = 11,
    val gainDbi: Double = 2.0,
    val cableDb: Double = 0.5,
)

enum class Sight {
    /** Six tenths of the first Fresnel zone are free all the way. */
    CLEAR,

    /** One end sees the other, but the ground is close enough to weaken the signal. */
    PARTIAL,
    BLOCKED,
}

/** A point of the way: how far it is from the start, the ground with the curve of the Earth, the straight line and its Fresnel zone. */
data class ProfilePoint(val distanceM: Double, val groundM: Double, val lineM: Double, val fresnelM: Double)

/** [marginDb] is how much the signal is above the weakest one the radio can read. */
data class PathResult(
    val distanceM: Double,
    val profile: List<ProfilePoint>,
    val sight: Sight,
    /** The tightest place, by the share of the Fresnel zone that is free there; below 0 the ground is above the line. */
    val worst: ProfilePoint,
    val worstRatio: Double,
    val signalDbm: Double,
    val snrDb: Double,
    val marginDb: Double,
)

fun pathM(a: Spot, b: Spot): Double {
    val h = sin((b.lat - a.lat).rad / 2).pow(2) + cos(a.lat.rad) * cos(b.lat.rad) * sin((b.lon - a.lon).rad / 2).pow(2)
    return 2 * EARTH_M * asin(sqrt(h))
}

private val Double.rad get() = this * PI / 180

/** [PATH_POINTS] places evenly spread from [a] to [b], both included. */
fun pathBetween(a: Spot, b: Spot): List<Spot> = List(PATH_POINTS) { i ->
    val f = i / (PATH_POINTS - 1.0)
    Spot(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f)
}

/** Where the heights of [path] are asked, on the site of Open-Meteo. */
fun elevationUrl(path: List<Spot>): String = "https://api.open-meteo.com/v1/elevation?latitude=" +
    path.joinToString(",") { "%.5f".format(java.util.Locale.ROOT, it.lat) } + "&longitude=" +
    path.joinToString(",") { "%.5f".format(java.util.Locale.ROOT, it.lon) }

/** The heights in the answer, in metres; null when it is not one for [count] points. */
fun elevationsIn(answer: String, count: Int): List<Double>? = try {
    Json.parseToJsonElement(answer).jsonObject["elevation"]?.jsonArray?.map { it.jsonPrimitive.double }?.takeIf { heights -> heights.size == count && heights.all { it.isFinite() } }
} catch (_: SerializationException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

/**
 * How a signal would go over [ground], the heights evenly spread along [distanceM], with the antennas [heightA] and
 * [heightB] metres above it. Trees and buildings are not in the heights, so the real signal may be weaker.
 */
fun analyzePath(distanceM: Double, ground: List<Double>, heightA: Double, heightB: Double, radio: PathRadio): PathResult {
    require(ground.size >= 3 && distanceM > 0)
    val last = ground.lastIndex
    val wave = 299.792458 / radio.frequencyMHz
    val start = ground.first() + heightA
    val end = ground.last() + heightB
    val profile = ground.mapIndexed { i, height ->
        val d1 = distanceM * i / last
        val d2 = distanceM - d1
        ProfilePoint(d1, height + d1 * d2 / (2 * BENT_EARTH_M), start + (end - start) * i / last, sqrt((wave * d1 * d2 / distanceM).coerceAtLeast(0.0)))
    }
    val worst = profile.subList(1, last).minBy { it.free }
    val ends = profile.mapIndexed { i, point -> if (i == 0) start else if (i == last) end else point.groundM }
    val loss = 20 * log10(distanceM / 1000) + 20 * log10(radio.frequencyMHz) + 32.44 + bendingLoss(profile.map { it.distanceM }, ends, wave, 0, last, deeper = true)
    val signal = radio.powerDbm + 2 * (radio.gainDbi - radio.cableDb) - loss
    val snr = signal - (-174 + 10 * log10(radio.bandwidthKHz * 1000) + NOISE_FIGURE_DB)
    val sight = if (worst.free >= 0.6) Sight.CLEAR else if (worst.free > 0) Sight.PARTIAL else Sight.BLOCKED
    return PathResult(distanceM, profile, sight, worst, worst.free, signal, snr, snr - snrLimit(radio.spreadFactor))
}

private val ProfilePoint.free get() = (lineM - groundM) / fresnelM

/** The loss over one sharp edge (ITU-R P.526). */
private fun edgeLoss(v: Double) = if (v <= -0.78) 0.0 else 6.9 + 20 * log10(sqrt((v - 0.1).pow(2) + 1) + v - 0.1)

/** What the ground between [i] and [j] takes from the signal: its worst edge and then, on each side of it, one more (Deygout). */
private fun bendingLoss(at: List<Double>, heights: List<Double>, wave: Double, i: Int, j: Int, deeper: Boolean): Double {
    if (j - i < 2) return 0.0
    val span = at[j] - at[i]
    val (edge, v) = (i + 1..<j).map { k ->
        val d1 = at[k] - at[i]
        val d2 = at[j] - at[k]
        k to (heights[k] - heights[i] - (heights[j] - heights[i]) * d1 / span) * sqrt(2 * span / (wave * d1 * d2))
    }.maxBy { it.second }
    if (v <= -0.78) return 0.0
    val sides = if (deeper) bendingLoss(at, heights, wave, i, edge, false) + bendingLoss(at, heights, wave, edge, j, false) else 0.0
    return edgeLoss(v) + sides
}
