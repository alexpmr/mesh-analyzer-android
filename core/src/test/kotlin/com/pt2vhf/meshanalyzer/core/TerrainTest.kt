package com.pt2vhf.meshanalyzer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class TerrainTest {
    private val count = 100

    private fun over(ground: (Int) -> Double, km: Double = 5.0, height: Double = 30.0) =
        analyzePath(km * 1000, List(count, ground), height, height, PathRadio())

    @Test
    fun `flat ground under high antennas leaves the way free`() {
        val result = over({ 1000.0 })
        assertEquals(Sight.CLEAR, result.sight)
        // Free space at 5 km and 915 MHz: 105.6 dB. 22 dBm and twice 1.5 dB.
        assertEquals(22 + 3 - 105.65, result.signalDbm, 0.1)
        assertEquals(result.signalDbm + 114.0, result.snrDb, 0.1)
        assertEquals(result.snrDb + 17.5, result.marginDb, 0.01)
    }

    @Test
    fun `a hill in the middle blocks it and takes strength away`() {
        val free = over({ 0.0 })
        val hill = over({ if (it == 50) 80.0 else 0.0 })
        assertEquals(Sight.BLOCKED, hill.sight)
        assertEquals(2525.0, hill.worst.distanceM, 1.0)
        assertTrue(hill.signalDbm < free.signalDbm - 15)
        // A little under the line: seen, but not free.
        assertEquals(Sight.PARTIAL, over({ if (it == 50) 25.0 else 0.0 }).sight)
    }

    @Test
    fun `the curve of the Earth counts on long ways`() = assertEquals(Sight.BLOCKED, over({ 0.0 }, km = 60.0, height = 2.0).sight)

    @Test
    fun `the heights are asked for the whole way`() {
        val a = Spot(-15.8, -47.9)
        val b = Spot(-15.7, -47.8)
        val path = pathBetween(a, b)
        assertEquals(256, path.size)
        assertEquals(a.lon, path.first().lon, 1e-9)
        assertEquals(b.lat, path.last().lat, 1e-9)
        assertEquals("a short way needs fewer", 40, pathBetween(a, Spot(-15.801, -47.901)).size)
        assertEquals(15_430.0, pathM(a, b), 60.0)
        assertTrue(elevationUrl(path).startsWith("https://api.open-meteo.com/v1/elevation?latitude=-15.80000,"))
        assertEquals(listOf(1.0, 2.5), elevationsIn("""{"elevation":[1, 2.5]}""", 2))
        for (bad in listOf("""{"elevation":[1]}""", """{"error":true}""", "<html>", """{"elevation":[1, null]}""")) assertNull(elevationsIn(bad, 2))
    }

    // The numbers below are what the version for computers (survey.py) gives for the same ground.
    private val hills = { at: Spot -> 900 + 300 * sin((4000 * at.lat).rad) * cos((3500 * at.lon).rad) + 40 * sin((20000 * at.lon).rad) }
    private val Double.rad get() = this * PI / 180

    @Test
    fun `a link comes out as in the version for computers`() {
        val a = Spot(-15.8, -47.9)
        val b = Spot(-15.65, -47.75)
        val radio = PathRadio(919.875, 27.0, 250.0, 9, gainDbi = 5.0, cableDb = 1.0, gainBDbi = 3.0, cableBDb = 0.2)
        val far = analyzePath(pathM(a, b), pathBetween(a, b).map(hills), 10.0, 15.0, radio)
        assertEquals(listOf(23151, 3631, -355, 1190, 818, -1670, -1265, -405), listOf(far.distanceM, far.worst.distanceM, far.worst.lineM - far.worst.groundM, far.freeSpaceDb * 10, far.bendingDb * 10, far.signalDbm * 10, radio.sensitivityDbm * 10, far.marginDb * 10).map { it.roundToInt() })
        assertEquals(-11.25, far.worstRatio, 0.01)
        assertEquals(listOf(439, 2239), listOf(bearing(a, b), bearing(b, a)).map { (it * 10).roundToInt() })
        assertEquals("NE", 2, windOf(bearing(a, b)))
        assertEquals(listOf(0, 0, 15), listOf(windOf(0.0), windOf(355.0), windOf(337.0)))

        val c = Spot(-15.79, -47.89)
        val ground = pathBetween(a, c).map(hills)
        val near = analyzePath(pathM(a, c), ground, 3.0, 4.0, PathRadio())
        assertEquals(listOf(954, 386), listOf(near.freeSpaceDb, near.bendingDb).map { (it * 10).roundToInt() })
        assertEquals(22.4, near.marginDb, 0.06)
        assertEquals(listOf(91.0, 43.0, 26.0), neededHeights(near.distanceM, ground, 3.0, 4.0, 915.0))
        assertEquals(listOf(null, null, null), neededHeights(far.distanceM, pathBetween(a, b).map(hills), 10.0, 15.0, 919.875))
    }

    @Test
    fun `the highest places come out as in the version for computers`() {
        val ground = Ground(listOf(Spot(-15.9, -48.0), Spot(-15.9, -47.8), Spot(-15.7, -47.75), Spot(-15.75, -48.0)))
        val found = now { highPlaces(ground, 5) { places -> places.map(hills) } }!!
        assertEquals(460.987, found.areaKm2, 0.001)
        assertEquals(429, found.stepM.roundToInt())
        assertEquals(listOf(12397, 12393, 12381, 12304, 12301), found.places.map { (it.heightM * 10).roundToInt() })
        assertEquals(listOf(11591, 12314, 5156, 4165, 5890), found.places.map { it.distanceM.roundToInt() })
        assertEquals(616.0, found.places.first().aboveMiddleM, 0.1)
        assertEquals(-47.983544, found.places.first().spot.lon, 1e-6)
        assertNull("without the heights there is nothing to tell", now { highPlaces(ground, 5) { null } })
    }

    /** Runs what suspends but never waits. */
    private fun <T> now(block: suspend () -> T): T {
        var result: Result<T>? = null
        block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
        return result!!.getOrThrow()
    }

    @Test
    fun `heights that cannot be are put right`() {
        val grid = FloatArray(32 * 32) { 1000 + (it % 32 + it / 32) * 0.5f }
        for ((at, height) in listOf(5 * 32 + 7 to 3418f, 0 to -900f, 20 * 32 + 30 to 9000f, 20 * 32 + 31 to 9000f)) grid[at] = height
        val before = grid.copyOf()
        despike(grid, 32)
        assertEquals(listOf(1006f, 1001f, 1025f, 1025f), listOf(5 * 32 + 7, 0, 20 * 32 + 30, 20 * 32 + 31).map { grid[it] })
        assertEquals(4, grid.indices.count { grid[it] != before[it] })
    }

    @Test
    fun `heights are read between the points of the pictures`() {
        // 1000.5 m, as the pictures write it.
        assertEquals(1000.5f, heightsOf(IntArray(TILE_POINTS * TILE_POINTS) { 0xFF shl 24 or ((32768 + 1000) shl 8) or 128 })[300])
        val places = listOf(Spot(-15.8, -47.9), Spot(-15.7, -47.8))
        val wanted = HeightsWanted(places)
        assertEquals(setOf(12), wanted.tiles.map { it.zoom }.toSet())
        assertNull(wanted.from(emptyMap()))
        // Every point as high as it is far to the east, so that what is between them shows.
        val slope = wanted.tiles.associateWith { tile -> FloatArray(TILE_POINTS * TILE_POINTS) { (tile.x * TILE_POINTS + it % TILE_POINTS) / 100f } }
        val heights = wanted.from(slope)!!
        assertEquals((mercatorX(-47.9) * (256 shl 12) - 0.5) / 100, heights[0], 0.001)
        assertTrue("a larger area takes coarser pictures", HeightsWanted(List(400) { Spot(-20.0 + it % 20, -60.0 + it / 20) }).tiles.first().zoom < 12)
    }

    @Test
    fun `only what is above the cut is painted`() {
        assertEquals(0, reliefColor(999f, 1000, 0x41905B))
        assertEquals(0, reliefColor(Float.NaN, 0, 0x41905B))
        val low = reliefColor(1000f, 1000, 0x41905B)
        assertEquals(listOf(210, 52, 115, 72), listOf(24, 16, 8, 0).map { low ushr it and 0xFF })
        assertTrue("higher is lighter", reliefColor(2800f, 1000, 0x41905B) and 0xFF > low and 0xFF)
        val tiles = tilesUnder(mercatorX(-48.0), mercatorY(-15.5), mercatorX(-47.0), mercatorY(-16.0), 8)
        val known = tiles.associateWith { FloatArray(TILE_POINTS * TILE_POINTS) { i -> i / TILE_POINTS.toFloat() } }
        val under = heightsUnder(mercatorX(-48.0), mercatorY(-15.5), mercatorX(-47.0), mercatorY(-16.0), 8, 10, 10, known)
        assertTrue(under.none { it.isNaN() })
        assertTrue(heightsUnder(0.1, 0.1, 0.2, 0.2, 3, 4, 4, emptyMap()).all { it.isNaN() })
    }
}
