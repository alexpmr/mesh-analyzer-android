package com.pt2vhf.meshanalyzer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeatPictureTest {
    private val colors = heatColors(listOf(0f to 0x00FF00, 0.5f to 0xFFFF00, 1f to 0xFF0000))

    @Test
    fun `a place on the map comes back from the map`() {
        for ((lat, lon) in listOf(-15.79 to -47.88, 0.0 to 0.0, 60.0 to 170.0)) {
            assertEquals(lat, latAt(mercatorY(lat)), 1e-9)
            assertEquals(lon, lonAt(mercatorX(lon)), 1e-9)
        }
        assertTrue("the south is further down", mercatorY(-15.0) > mercatorY(15.0))
    }

    @Test
    fun `the colours follow the ramp and the least intense fade out`() {
        assertEquals(0, colors[0])
        assertEquals(190 shl 24 or 0xFF0000, colors[255])
        assertEquals("half way", listOf(190, 254, 255, 0), listOf(24, 16, 8, 0).map { colors[127] ushr it and 0xFF })
    }

    @Test
    fun `where spots overlap the most intense wins`() {
        val weak = HeatSpot(10f, 10f, 0.2f)
        val strong = HeatSpot(14f, 10f, 1f)
        fun at(spots: List<HeatSpot>, x: Int) = heatPicture(24, 20, spots, 8f, colors)[10 * 24 + x]
        assertEquals("many weak ones do not add up", at(listOf(weak), 10), at(List(20) { weak }, 10))
        assertEquals(colors[255], at(listOf(strong, weak), 14))
        assertEquals(at(listOf(strong, weak), 12), at(listOf(weak, strong), 12))
        assertEquals("out of reach there is nothing", 0, at(listOf(weak), 23))
        // A spot past the edge still paints what it reaches.
        assertTrue(heatPicture(4, 4, listOf(HeatSpot(-3f, 2f, 1f)), 8f, colors).any { it != 0 })
    }

    @Test
    fun `each place tells its quality and its noise`() {
        val grid = CoverageGrid()
        grid.add(-15.79, -47.88, 2f, noiseDbm = -110f)
        grid.add(-15.79, -47.88, 14f, noiseDbm = -100f)
        assertTrue("\"quality\":3,\"noise\":-105}" in grid.toGeoJson())
        val public = publicCoverageGeoJson("""{"cells":[[-15.8,-47.9,-73.8,5.8,null],[-15.7,-47.8,-120,-16,-104.2]],"heat":[4,1],"back":[[-15.7,-47.8]]}""")!!
        assertTrue(public, "\"heard\":true,\"quality\":1,\"noise\":-104}" in public && "\"heard\":false,\"quality\":3}" in public)
    }
}
