package com.pt2vhf.meshanalyzer.core

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

// How far from its middle a spot keeps its whole intensity, before it fades to nothing at the edge.
private const val FLAT = 0.45f

// The most opaque a colour gets, and the intensity from which it is, as on the site.
private const val HEAT_ALPHA = 190
private const val OPAQUE_FROM = 0.15f

/** How far to the east and to the south a place is on the square map of the whole world, both from 0 to 1. */
fun mercatorX(lon: Double) = (lon + 180) / 360
fun mercatorY(lat: Double) = (1 - asinh(tan(lat.coerceIn(-85.05, 85.05) * PI / 180)) / PI) / 2
fun lonAt(mercatorX: Double) = mercatorX * 360 - 180
fun latAt(mercatorY: Double) = atan(sinh(PI * (1 - 2 * mercatorY))) * 180 / PI

/** A place on the picture, in its pixels, with an intensity from 0 to 1. */
class HeatSpot(val x: Float, val y: Float, val intensity: Float)

/**
 * The colours of a picture of [width] by [height] with [spots] that reach [radius]. Where they overlap the most intense wins, so
 * that the colour never comes from how many are close together, and only then the intensity becomes a colour of [colors].
 */
fun heatPicture(width: Int, height: Int, spots: List<HeatSpot>, radius: Float, colors: IntArray): IntArray {
    val shades = ByteArray(width * height)
    for (spot in spots) {
        val top = floor(spot.y - radius).toInt().coerceAtLeast(0)
        val bottom = ceil(spot.y + radius).toInt().coerceAtMost(height - 1)
        val left = floor(spot.x - radius).toInt().coerceAtLeast(0)
        val right = ceil(spot.x + radius).toInt().coerceAtMost(width - 1)
        for (y in top..bottom) for (x in left..right) {
            val away = hypot(x + 0.5f - spot.x, y + 0.5f - spot.y) / radius
            if (away >= 1) continue
            val shade = (255 * spot.intensity * if (away <= FLAT) 1f else (1 - away) / (1 - FLAT)).roundToInt()
            val at = y * width + x
            if (shade > shades[at].toInt() and 0xFF) shades[at] = shade.toByte()
        }
    }
    return IntArray(shades.size) { colors[shades[it].toInt() and 0xFF] }
}

/** The colour of each intensity from 0 to 255 along [ramp], whose places go from 0 to 1. The least intense fade out. */
fun heatColors(ramp: List<Pair<Float, Int>>) = IntArray(256) { shade ->
    val intensity = shade / 255f
    val (from, to) = ramp.zipWithNext().first { (_, end) -> intensity <= end.first }
    val part = (intensity - from.first) / (to.first - from.first)
    fun channel(shift: Int): Int {
        val start = from.second shr shift and 0xFF
        return (start + ((to.second shr shift and 0xFF) - start) * part).roundToInt() shl shift
    }
    val alpha = (HEAT_ALPHA * (intensity / OPAQUE_FROM).coerceAtMost(1f)).roundToInt()
    if (alpha == 0) return@IntArray 0
    alpha shl 24 or channel(16) or channel(8) or channel(0)
}
