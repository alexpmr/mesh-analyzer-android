package com.pt2vhf.meshanalyzer

import android.graphics.Bitmap
import com.pt2vhf.meshanalyzer.core.latAt
import com.pt2vhf.meshanalyzer.core.lonAt
import com.pt2vhf.meshanalyzer.core.mercatorX
import com.pt2vhf.meshanalyzer.core.mercatorY
import kotlinx.coroutines.delay
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.ImageSource
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private const val WORLD_DP = 512
private const val DP_PER_PIXEL = 2
private const val MAX_PIXELS = 1_200

/** How much is drawn around the screen, in its size, and how much the zoom changes before it is drawn again. */
private const val MARGIN = 0.3
private const val ZOOM_STEP = 0.2
private const val LOOK_MS = 200L

/**
 * A picture of a part of the world, as [mercatorX] and [mercatorY] count, of [width] by [height] pixels and with [worldPixels] to the whole
 * world at this [zoom] of the map.
 */
internal data class Frame(val left: Double, val top: Double, val right: Double, val bottom: Double, val zoom: Double) {
    // On a large screen, or one that shows the map turned, the picture is coarser.
    val worldPixels = minOf(WORLD_DP * 2.0.pow(zoom) / DP_PER_PIXEL, MAX_PIXELS / maxOf(right - left, bottom - top))
    val width = ((right - left) * worldPixels).roundToInt().coerceAtLeast(1)
    val height = ((bottom - top) * worldPixels).roundToInt().coerceAtLeast(1)

    fun has(other: Frame) = other.left >= left && other.right <= right && other.top >= top && other.bottom <= bottom

    fun wider(): Frame {
        val (across, down) = right - left to bottom - top
        return copy(left = left - across * MARGIN, top = (top - down * MARGIN).coerceAtLeast(0.0), right = right + across * MARGIN, bottom = (bottom + down * MARGIN).coerceAtMost(1.0))
    }

    /** How many pixels of the picture a length on the screen takes. */
    fun pixels(dp: Double) = dp / (WORLD_DP * 2.0.pow(zoom)) * worldPixels
}

internal fun MapLibreMap.frame() = projection.visibleRegion.latLngBounds.run {
    Frame(mercatorX(longitudeWest), mercatorY(latitudeNorth), mercatorX(longitudeEast), mercatorY(latitudeSouth), cameraPosition.zoom)
}

/**
 * Keeps what [draw] makes over the map, in the layer called [id], for as long as it runs. It is drawn again as the map
 * moves, and at first in the [first] frame, if any.
 */
internal suspend fun keepPicture(map: MapLibreMap, style: Style, id: String, first: Frame? = null, draw: suspend (Frame) -> Bitmap): Nothing {
    var drawn: Frame? = null
    while (true) {
        val seen = map.frame()
        val isStale = drawn?.let { !it.has(seen) || abs(it.zoom - seen.zoom) > ZOOM_STEP } ?: true
        if (isStale && seen.right > seen.left && seen.bottom > seen.top) {
            val frame = first?.takeIf { drawn == null } ?: seen.wider()
            val picture = draw(frame)
            val (north, south) = latAt(frame.top) to latAt(frame.bottom)
            val (west, east) = lonAt(frame.left) to lonAt(frame.right)
            val corners = LatLngQuad(LatLng(north, west), LatLng(north, east), LatLng(south, east), LatLng(south, west))
            val source = style.getSourceAs<ImageSource>(id)
            if (source == null) {
                style.addSource(ImageSource(id, corners, picture))
            } else {
                source.setCoordinates(corners)
                source.setImage(picture)
            }
            style.getLayerAs<RasterLayer>(id)?.setProperties(PropertyFactory.visibility("visible"))
            drawn = frame
        }
        delay(LOOK_MS)
    }
}

internal fun hidePicture(style: Style, id: String) = style.getLayerAs<RasterLayer>(id)?.setProperties(PropertyFactory.visibility("none"))

/** An empty layer for [keepPicture]. */
internal fun pictureLayer(id: String, opacity: Float) =
    RasterLayer(id, id).withProperties(PropertyFactory.rasterOpacity(opacity), PropertyFactory.rasterFadeDuration(0f), PropertyFactory.visibility("none"))
