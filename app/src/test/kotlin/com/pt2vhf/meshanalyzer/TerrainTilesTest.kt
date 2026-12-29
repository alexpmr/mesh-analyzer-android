package com.pt2vhf.meshanalyzer

import android.graphics.Bitmap
import com.pt2vhf.meshanalyzer.core.Spot
import com.pt2vhf.meshanalyzer.core.TileId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class TerrainTilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    // 1000.5 m all over, as the pictures write it.
    private val tile = ByteArrayOutputStream().also {
        val color = 0xFF shl 24 or ((32768 + 1000) shl 8) or 128
        Bitmap.createBitmap(IntArray(256 * 256) { color }, 256, 256, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    @Test
    fun `what was had once is not asked again`() = runBlocking {
        val asked = mutableListOf<String>()
        val places = listOf(Spot(-15.8, -47.9), Spot(-15.7, -47.8))
        val online = TerrainTiles(folder.root) { url -> tile.also { synchronized(asked) { asked += url } } }
        assertEquals(listOf(1000.5, 1000.5), online.heights(places))
        assertTrue(asked.isNotEmpty() && asked.all { it.startsWith("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/12/") })
        // Later, without internet.
        assertEquals(listOf(1000.5, 1000.5), TerrainTiles(folder.root) { null }.heights(places))
    }

    @Test
    fun `what is no picture is not kept`() = runBlocking {
        val id = TileId(5, 1, 2)
        assertTrue(TerrainTiles(folder.root) { "<html>".toByteArray() }.get(setOf(id)).isEmpty())
        assertTrue(folder.root.list()!!.isEmpty())
        assertEquals(setOf(id), TerrainTiles(folder.root) { tile }.get(setOf(id)).keys)
    }
}
