package com.pt2vhf.meshanalyzer.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

const val MIN_CORNERS = 3
const val MAX_CORNERS = 100
const val MAX_AREA_KM2 = 5_000.0
const val MIN_AREA_KM2 = 0.001
const val MAX_PLACES = 50
private const val M_PER_DEGREE = PI * 6_371_000 / 180
private const val SAMPLES = 2_500
private const val MIN_STEP_M = 30.0
private const val MIN_APART_M = 150.0

/** [isEdge] tells that the ground may go on rising outside the area. The rest is from its middle. */
data class HighPlace(val spot: Spot, val heightM: Double, val isEdge: Boolean, val aboveMiddleM: Double, val distanceM: Double, val bearing: Double)

/** [stepM] is how far apart the places looked at are. */
class HighPlaces(val places: List<HighPlace>, val middle: Spot, val areaKm2: Double, val stepM: Double)

/** An area of the ground by its [corners], flattened around them. */
class Ground(val corners: List<Spot>) {
    private val origin = Spot(corners.map { it.lat }.average(), corners.map { it.lon }.average())
    private val lonM = M_PER_DEGREE * cos(origin.lat * PI / 180)
    internal val flat = corners.map { Flat((it.lon - origin.lon) * lonM, (it.lat - origin.lat) * M_PER_DEGREE) }

    private val edges = flat.indices.map { flat[(it + flat.size - 1) % flat.size] to flat[it] }
    private val doubled = edges.sumOf { (a, b) -> a.x * b.y - b.x * a.y }
    val areaKm2 = abs(doubled) / 2 / 1e6

    /** The middle of the area, or of its corners when they are in a line. */
    val middle: Spot = if (abs(doubled) < 1e-6) origin else spotAt(
        Flat(edges.sumOf { (a, b) -> (a.x + b.x) * (a.x * b.y - b.x * a.y) } / (3 * doubled), edges.sumOf { (a, b) -> (a.y + b.y) * (a.x * b.y - b.x * a.y) } / (3 * doubled)),
    )

    internal fun spotAt(flat: Flat) = Spot(origin.lat + flat.y / M_PER_DEGREE, origin.lon + flat.x / lonM)

    internal fun has(place: Flat): Boolean =
        edges.count { (a, b) -> (a.y > place.y) != (b.y > place.y) && place.x < (a.x - b.x) * (place.y - b.y) / (a.y - b.y) + b.x } % 2 == 1
}

/** A place in metres to the east and to the north of an origin. */
internal class Flat(val x: Double, val y: Double)

private class Top(val at: Flat, val heightM: Double, val isEdge: Boolean)

/**
 * The [count] highest places of [ground], each the top of another hill, the highest first. [heightsOf] tells the heights in metres; null when
 * it cannot. The highest is not always the best: trees, buildings and how to get there are not in the heights.
 */
suspend fun highPlaces(ground: Ground, count: Int, heightsOf: suspend (List<Spot>) -> List<Double>?): HighPlaces? {
    val size = sqrt(ground.areaKm2 * 1e6)
    val step = maxOf(MIN_STEP_M, size / sqrt(SAMPLES.toDouble()))
    val left = ground.flat.minOf { it.x }
    val bottom = ground.flat.minOf { it.y }
    val cells = LinkedHashMap<Pair<Int, Int>, Int>()
    val samples = mutableListOf<Flat>()
    for (row in 0..((ground.flat.maxOf { it.y } - bottom) / step).toInt()) for (column in 0..((ground.flat.maxOf { it.x } - left) / step).toInt()) {
        val place = Flat(left + (column + 0.5) * step, bottom + (row + 0.5) * step)
        if (!ground.has(place)) continue
        cells[row to column] = samples.size
        samples += place
    }
    // Those of a narrow area, where the grid may miss everything.
    samples += ground.flat
    val heights = heightsOf(samples.map(ground::spotAt)) ?: return null
    // A top has nothing higher around it. This way the slopes of one hill do not take all the places.
    val tops = cells.mapNotNull { (cell, i) ->
        val around = (-1..1).flatMap { down -> (-1..1).map { cells[cell.first + down to cell.second + it] } }
        val known = around.filterNotNull().map { heights[it] }
        if (known.all { it <= heights[i] } && known.any { it < heights[i] }) Top(samples[i], heights[i], isEdge = null in around) else null
    }
    val apart = maxOf(2 * step, MIN_APART_M, 0.08 * size)
    val coarse = tops.apart(apart, count * 2)
    // Closer around each, the real top.
    val near = coarse.flatMap { top ->
        (-2..2).flatMap { down -> (-2..2).map { Flat(top.at.x + down * step / 2.5, top.at.y + it * step / 2.5) } }.filter(ground::has).map { it to top.isEdge }
    }
    val finer = if (near.isEmpty()) emptyList() else {
        val found = heightsOf(near.map { ground.spotAt(it.first) }) ?: return null
        near.mapIndexed { i, (at, isEdge) -> Top(at, found[i], isEdge) }
    }
    val middleHeight = heightsOf(listOf(ground.middle))?.single() ?: return null
    val places = (coarse + finer).apart(apart, count * 3).map { top ->
        val spot = ground.spotAt(top.at)
        HighPlace(spot, top.heightM, top.isEdge, top.heightM - middleHeight, pathM(ground.middle, spot), bearing(ground.middle, spot))
    }
    return HighPlaces(places.sortedWith(compareBy({ -it.heightM }, { it.distanceM })).take(count), ground.middle, ground.areaKm2, step)
}

/** The highest [limit] that are all at least [distance] metres from each other. */
private fun List<Top>.apart(distance: Double, limit: Int): List<Top> {
    val chosen = mutableListOf<Top>()
    for (top in sortedByDescending { it.heightM }) {
        if (chosen.size >= limit) break
        if (chosen.all { hypot(top.at.x - it.at.x, top.at.y - it.at.y) >= distance }) chosen += top
    }
    return chosen
}
