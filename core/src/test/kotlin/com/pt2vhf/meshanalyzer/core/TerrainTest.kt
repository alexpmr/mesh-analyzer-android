package com.pt2vhf.meshanalyzer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerrainTest {
    private fun over(ground: (Int) -> Double, km: Double = 5.0, height: Double = 30.0) =
        analyzePath(km * 1000, List(PATH_POINTS, ground), height, height, PathRadio())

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
        assertEquals(listOf(a, PATH_POINTS), listOf(path.first(), path.size))
        assertEquals(b.lat, path.last().lat, 1e-9)
        assertEquals(15_430.0, pathM(a, b), 60.0)
        assertTrue(elevationUrl(path).startsWith("https://api.open-meteo.com/v1/elevation?latitude=-15.80000,"))
        assertEquals(listOf(1.0, 2.5), elevationsIn("""{"elevation":[1, 2.5]}""", 2))
        for (bad in listOf("""{"elevation":[1]}""", """{"error":true}""", "<html>", """{"elevation":[1, null]}""")) assertNull(elevationsIn(bad, 2))
    }
}
