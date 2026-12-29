package com.pt2vhf.meshanalyzer.core

import kotlin.math.abs
import kotlin.math.floor

/** The heights of the ground come in square pictures of the world (Terrarium), each of this many points across. */
const val TILE_POINTS = 256
private const val FINEST_ZOOM = 12 // about 38 m to a point at the equator
private const val COARSEST_ZOOM = 6
private const val MAX_TILES = 80

// Farther than this from what is around it, a height is a flaw of the picture, common near water.
private const val SPIKE_M = 250f
private const val SPIKE_HINT_M = 150f

data class TileId(val zoom: Int, val x: Int, val y: Int) {
    val url get() = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/$zoom/$x/$y.png"
}

/** The heights in the [colors] of a picture, in metres, a row after the other and without its flaws. */
fun heightsOf(colors: IntArray): FloatArray =
    FloatArray(colors.size) { i -> (colors[i] shr 8 and 0xFFFF) + (colors[i] and 0xFF) / 256f - 32768 }.also(::despike)

/** Puts the middle height of the 5 by 5 points around in place of each that cannot be. The grid is [size] points across. */
internal fun despike(grid: FloatArray, size: Int = TILE_POINTS) {
    for (y in 0..<size) for (x in 0..<size) {
        val height = grid[y * size + x]
        var low = Float.MAX_VALUE
        var high = -Float.MAX_VALUE
        fun look(column: Int, row: Int) {
            if (column !in 0..<size || row !in 0..<size) return
            low = minOf(low, grid[row * size + column])
            high = maxOf(high, grid[row * size + column])
        }
        look(x - 2, y)
        look(x + 2, y)
        look(x, y - 2)
        look(x, y + 2)
        // Quick to tell for nearly all of them.
        if (height >= low - SPIKE_HINT_M && height <= high + SPIKE_HINT_M) continue
        val around = (maxOf(0, y - 2)..minOf(size - 1, y + 2)).flatMap { row -> (maxOf(0, x - 2)..minOf(size - 1, x + 2)).map { grid[row * size + it] } }.sorted()
        val middle = around[around.size / 2]
        if (abs(height - middle) > SPIKE_M) grid[y * size + x] = middle
    }
}

/** What it takes to know the heights of [places]: the finest pictures that are not too many. */
class HeightsWanted(private val places: List<Spot>) {
    private val zoom = (FINEST_ZOOM downTo COARSEST_ZOOM + 1).firstOrNull { zoom -> tilesAt(zoom).size <= MAX_TILES } ?: COARSEST_ZOOM

    val tiles: Set<TileId> = tilesAt(zoom)

    private inline fun around(place: Spot, zoom: Int, use: (left: Int, top: Int, right: Double, down: Double) -> Unit) {
        val points = (TILE_POINTS shl zoom).toDouble()
        // From the middle of the point to the left and above.
        val x = mercatorX(place.lon) * points - 0.5
        val y = mercatorY(place.lat) * points - 0.5
        use(floor(x).toInt(), floor(y).toInt(), x - floor(x), y - floor(y))
    }

    private fun tileOf(column: Int, row: Int, zoom: Int): TileId {
        val across = 1 shl zoom
        return TileId(zoom, Math.floorDiv(column, TILE_POINTS).mod(across), Math.floorDiv(row, TILE_POINTS).coerceIn(0, across - 1))
    }

    private fun tilesAt(zoom: Int): Set<TileId> = buildSet {
        for (place in places) around(place, zoom) { left, top, _, _ ->
            for (column in left..left + 1) for (row in top..top + 1) add(tileOf(column, row, zoom))
        }
    }

    /** The height of each place, in metres, between those of the four points around it; null when any of [tiles] is missing. */
    fun from(known: Map<TileId, FloatArray>): List<Double>? {
        if (!known.keys.containsAll(tiles)) return null
        fun at(column: Int, row: Int) =
            known.getValue(tileOf(column, row, zoom))[row.mod(TILE_POINTS) * TILE_POINTS + column.mod(TILE_POINTS)].toDouble()
        return places.map { place ->
            var height = 0.0
            around(place, zoom) { left, top, right, down ->
                height = (at(left, top) * (1 - right) + at(left + 1, top) * right) * (1 - down) + (at(left, top + 1) * (1 - right) + at(left + 1, top + 1) * right) * down
            }
            height
        }
    }
}

// From the cut up, the colour goes from darker to lighter over this many metres.
private const val SHADE_SPAN_M = 1_800f
private const val RELIEF_ALPHA = 210

/** The [color] of the ground at [heightM] when only what is above [cutM] is painted; 0 for what is not. */
fun reliefColor(heightM: Float, cutM: Int, color: Int): Int {
    // A height that is not known is not above anything either.
    if (!(heightM >= cutM)) return 0
    val high = ((heightM - cutM) / SHADE_SPAN_M).coerceAtMost(1f)
    fun channel(shift: Int): Int {
        val plain = color shr shift and 0xFF
        return (plain * (0.8f + 0.2f * high) + (255 - plain) * 0.42f * high).toInt().coerceIn(0, 255) shl shift
    }
    return RELIEF_ALPHA shl 24 or channel(16) or channel(8) or channel(0)
}

/** The tile zoom whose points are about as far apart as the pixels of a picture of the map, two of its points to a pixel. */
fun reliefZoom(mapZoom: Double) = mapZoom.toInt().coerceIn(0, FINEST_ZOOM)

/** The tiles under a part of the map, in the measures of [mercatorX] and [mercatorY]. */
fun tilesUnder(left: Double, top: Double, right: Double, bottom: Double, zoom: Int): Set<TileId> {
    val across = 1 shl zoom
    return buildSet {
        for (x in floor(left * across).toInt()..floor(right * across).toInt()) for (y in floor(top * across).toInt()..floor(bottom * across).toInt()) {
            if (y in 0..<across) add(TileId(zoom, x.mod(across), y))
        }
    }
}

/** The heights under each pixel of a picture of that part, a row after the other; not a number where no tile is known. */
fun heightsUnder(left: Double, top: Double, right: Double, bottom: Double, zoom: Int, width: Int, height: Int, known: Map<TileId, FloatArray>): FloatArray {
    val points = TILE_POINTS shl zoom
    val columns = IntArray(width) { floor((left + (right - left) * (it + 0.5) / width) * points).toInt().mod(points) }
    val heights = FloatArray(width * height) { Float.NaN }
    for (y in 0..<height) {
        val row = floor((top + (bottom - top) * (y + 0.5) / height) * points).toInt()
        if (row !in 0..<points) continue
        var heightsOfTile: FloatArray? = null
        var last = -1
        for (x in 0..<width) {
            val tile = columns[x] / TILE_POINTS
            if (tile != last) {
                heightsOfTile = known[TileId(zoom, tile, row / TILE_POINTS)]
                last = tile
            }
            heights[y * width + x] = heightsOfTile?.get(row % TILE_POINTS * TILE_POINTS + columns[x] % TILE_POINTS) ?: continue
        }
    }
    return heights
}
