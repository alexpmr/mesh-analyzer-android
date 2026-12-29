package com.pt2vhf.meshanalyzer.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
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

/** The service that tells the heights when their pictures cannot be had takes up to this many points at a time. */
const val HEIGHTS_AT_ONCE = 100
private const val POINT_EVERY_M = 60
private const val FREE_ENOUGH = 0.6

/** The highest antenna worth looking at. */
const val MAX_ANTENNA_M = 300.0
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
    /** Those of the other end. */
    val gainBDbi: Double = gainDbi,
    val cableBDb: Double = cableDb,
) {
    val noiseDbm get() = -174 + 10 * log10(bandwidthKHz * 1000) + NOISE_FIGURE_DB

    /** The weakest signal that can be read. */
    val sensitivityDbm get() = noiseDbm + snrLimit(spreadFactor)
}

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
    /** What the distance alone takes from the signal, and what the ground does. */
    val freeSpaceDb: Double,
    val bendingDb: Double,
)

fun pathM(a: Spot, b: Spot): Double {
    val h = sin((b.lat - a.lat).rad / 2).pow(2) + cos(a.lat.rad) * cos(b.lat.rad) * sin((b.lon - a.lon).rad / 2).pow(2)
    return 2 * EARTH_M * asin(sqrt(h))
}

private val Double.rad get() = this * PI / 180

/** Places evenly spread along the shortest way from [a] to [b], both included: one every 60 m, but neither too few nor too many. */
fun pathBetween(a: Spot, b: Spot): List<Spot> {
    val count = (pathM(a, b) / POINT_EVERY_M).toInt().coerceIn(40, 256)
    return List(count) { alongPath(a, b, it / (count - 1.0)) }
}

/** The place that is [part] of the way from [a] to [b]. */
fun alongPath(a: Spot, b: Spot, part: Double): Spot {
    val angle = pathM(a, b) / EARTH_M
    if (angle < 1e-9) return a
    val fromA = sin((1 - part) * angle) / sin(angle)
    val fromB = sin(part * angle) / sin(angle)
    val x = fromA * cos(a.lat.rad) * cos(a.lon.rad) + fromB * cos(b.lat.rad) * cos(b.lon.rad)
    val y = fromA * cos(a.lat.rad) * sin(a.lon.rad) + fromB * cos(b.lat.rad) * sin(b.lon.rad)
    val z = fromA * sin(a.lat.rad) + fromB * sin(b.lat.rad)
    return Spot(atan2(z, hypot(x, y)) * 180 / PI, atan2(y, x) * 180 / PI)
}

/** Which way [b] is from [a], in degrees from the north to the east. */
fun bearing(a: Spot, b: Spot): Double {
    val turn = (b.lon - a.lon).rad
    return (atan2(sin(turn) * cos(b.lat.rad), cos(a.lat.rad) * sin(b.lat.rad) - sin(a.lat.rad) * cos(b.lat.rad) * cos(turn)) * 180 / PI).mod(360.0)
}

/** Which of the 16 winds a [bearing] is nearest to, clockwise from the north. */
fun windOf(bearing: Double) = (bearing / 22.5).roundToInt().mod(16)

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
    val profile = profileOf(distanceM, ground, heightA, heightB, wave)
    val worst = profile.tightest()
    val ends = profile.mapIndexed { i, point -> if (i == 0) start else if (i == last) end else point.groundM }
    val freeSpace = 20 * log10(distanceM / 1000) + 20 * log10(radio.frequencyMHz) + 32.44
    val bending = bendingLoss(profile.map { it.distanceM }, ends, wave, 0, last, deeper = true)
    val signal = radio.powerDbm + radio.gainDbi - radio.cableDb + radio.gainBDbi - radio.cableBDb - freeSpace - bending
    val snr = signal - radio.noiseDbm
    val sight = if (worst.free >= FREE_ENOUGH) Sight.CLEAR else if (worst.free > 0) Sight.PARTIAL else Sight.BLOCKED
    return PathResult(distanceM, profile, sight, worst, worst.free, signal, snr, signal - radio.sensitivityDbm, freeSpace, bending)
}

private fun profileOf(distanceM: Double, ground: List<Double>, heightA: Double, heightB: Double, wave: Double): List<ProfilePoint> {
    val last = ground.lastIndex
    val start = ground.first() + heightA
    val end = ground.last() + heightB
    return ground.mapIndexed { i, height ->
        val d1 = distanceM * i / last
        val d2 = distanceM - d1
        ProfilePoint(d1, height + d1 * d2 / (2 * BENT_EARTH_M), start + (end - start) * i / last, sqrt((wave * d1 * d2 / distanceM).coerceAtLeast(0.0)))
    }
}

private fun List<ProfilePoint>.tightest() = subList(1, lastIndex).minBy { it.free }

/**
 * How high the antenna of A must be, that of B, and both alike, to leave six tenths of the first Fresnel zone free, in steps of
 * half a metre. The other stays as it is; null is higher than [MAX_ANTENNA_M].
 */
fun neededHeights(distanceM: Double, ground: List<Double>, heightA: Double, heightB: Double, frequencyMHz: Double): List<Double?> {
    fun lowest(heights: (Double) -> Pair<Double, Double>): Double? {
        fun isFree(height: Double) = heights(height).let { (a, b) -> profileOf(distanceM, ground, a, b, 299.792458 / frequencyMHz).tightest().free >= FREE_ENOUGH }
        if (!isFree(MAX_ANTENNA_M)) return null
        var low = 0.0
        var high = MAX_ANTENNA_M
        if (isFree(low)) return low
        repeat(30) {
            val middle = (low + high) / 2
            if (isFree(middle)) high = middle else low = middle
        }
        return ceil(high * 2) / 2
    }
    return listOf(lowest { it to heightB }, lowest { heightA to it }, lowest { it to it })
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
