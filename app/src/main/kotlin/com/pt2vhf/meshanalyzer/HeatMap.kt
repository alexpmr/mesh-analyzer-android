package com.pt2vhf.meshanalyzer

import android.graphics.Bitmap
import androidx.compose.ui.graphics.toArgb
import com.pt2vhf.meshanalyzer.core.HeatSpot
import com.pt2vhf.meshanalyzer.core.heatColors
import com.pt2vhf.meshanalyzer.core.heatPicture
import com.pt2vhf.meshanalyzer.core.mercatorX
import com.pt2vhf.meshanalyzer.core.mercatorY
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

private const val MIN_RADIUS_DP = 24.0
private const val CELLS_PER_RADIUS = 1.8

/** [cellDegrees] is the size of what each spot stands for, at a zoom. */
internal class Heat(val id: String, val opacity: Float, val cellDegrees: (zoom: Double) -> Double)

private class HeatPlace(val x: Double, val y: Double, val intensity: Float)

/**
 * Keeps a picture of the coverage in [geoJson] over the map for as long as it runs: MapLibre's own heat map adds up what is close
 * together, and would be red where there are many readings, not where they are good.
 */
internal suspend fun showHeat(map: MapLibreMap, style: Style, heat: Heat, geoJson: String?, palette: Palette) {
    val colors = heatColors(palette.heat.map { (at, color) -> at to color.toArgb() })
    val places = withContext(Dispatchers.Default) {
        geoJson?.let { FeatureCollection.fromJson(it).features() }.orEmpty().map {
            val place = it.geometry() as Point
            HeatPlace(mercatorX(place.longitude()), mercatorY(place.latitude()), it.getNumberProperty("intensity").toFloat())
        }
    }
    if (places.isEmpty()) {
        hidePicture(style, heat.id)
        return
    }
    keepPicture(map, style, heat.id) { frame ->
        withContext(Dispatchers.Default) {
            val scale = frame.worldPixels
            val radius = maxOf(frame.pixels(MIN_RADIUS_DP), heat.cellDegrees(frame.zoom) / 360 * CELLS_PER_RADIUS * scale)
            val near = places.map { HeatSpot(((it.x - frame.left) * scale).toFloat(), ((it.y - frame.top) * scale).toFloat(), it.intensity) }
                .filter { it.x > -radius && it.x < frame.width + radius && it.y > -radius && it.y < frame.height + radius }
            Bitmap.createBitmap(heatPicture(frame.width, frame.height, near, radius.toFloat(), colors), frame.width, frame.height, Bitmap.Config.ARGB_8888)
        }
    }
}
