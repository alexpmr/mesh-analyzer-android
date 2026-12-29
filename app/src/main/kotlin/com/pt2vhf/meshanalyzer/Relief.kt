package com.pt2vhf.meshanalyzer

import android.graphics.Bitmap
import com.pt2vhf.meshanalyzer.core.heightsUnder
import com.pt2vhf.meshanalyzer.core.reliefColor
import com.pt2vhf.meshanalyzer.core.reliefZoom
import com.pt2vhf.meshanalyzer.core.tilesUnder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer

internal const val RELIEF = "relief"
internal const val RELIEF_STEP_M = 50
internal const val RELIEF_COLOR = 0xFF41905B.toInt()

/** How the ground is painted: what is above [cutM] metres, in [color], covering the map by [opacity] percent. */
data class ReliefLook(val cutM: Int, val opacity: Int, val color: Int)

/** The heights now on screen, so that another cut or colour needs no other. */
internal class ReliefHeights {
    var frame: Frame? = null
    var heights = FloatArray(0)
}

/**
 * Keeps the ground above a height painted over the map for as long as it runs. [onMissing] tells whether part of the heights on screen
 * could not be had. Amazon, which has them, then sees which part of the map is on screen.
 */
internal suspend fun showRelief(map: MapLibreMap, style: Style, tiles: TerrainTiles, look: ReliefLook, last: ReliefHeights, onMissing: (Boolean) -> Unit): Nothing {
    style.getLayerAs<RasterLayer>(RELIEF)?.setProperties(PropertyFactory.rasterOpacity(look.opacity / 100f))
    // The map may not have moved since the last cut.
    if (last.frame?.has(map.frame()) != true) last.frame = null
    keepPicture(map, style, RELIEF, last.frame) { frame ->
        if (frame != last.frame) {
            val zoom = reliefZoom(frame.zoom)
            val wanted = tilesUnder(frame.left, frame.top, frame.right, frame.bottom, zoom)
            val known = tiles.get(wanted)
            onMissing(known.size < wanted.size)
            last.heights = withContext(Dispatchers.Default) { heightsUnder(frame.left, frame.top, frame.right, frame.bottom, zoom, frame.width, frame.height, known) }
            // What is missing is asked for again when the map moves.
            last.frame = frame.takeIf { known.size == wanted.size }
        }
        val heights = last.heights
        withContext(Dispatchers.Default) {
            Bitmap.createBitmap(IntArray(heights.size) { reliefColor(heights[it], look.cutM, look.color) }, frame.width, frame.height, Bitmap.Config.ARGB_8888)
        }
    }
}
