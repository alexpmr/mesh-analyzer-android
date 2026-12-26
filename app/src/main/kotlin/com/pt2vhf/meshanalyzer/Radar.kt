package com.pt2vhf.meshanalyzer

import com.pt2vhf.meshanalyzer.core.radarTiles
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet

private const val RADAR = "radar"
private const val NEWS = "https://api.rainviewer.com/public/weather-maps.json"
private const val MAX_ZOOM = 7f
private const val REFRESH_MS = 5 * 60_000L

/** Where the pictures of the rain are, and how much they cover the map, from 0 to 1. */
data class Radar(val tiles: String, val opacity: Float)

/** Keeps the latest picture of the rain on the map while the person wants it. RainViewer then sees which part of the map is on screen. */
suspend fun keepRadar(settings: Settings, camera: MapCamera): Nothing = settings.showRadar.on.collectLatest { on ->
    camera.radar = null
    while (on) {
        val tiles = textAt(NEWS)?.let(::radarTiles)
        if (tiles == null) {
            delay(REFRESH_MS / 5)
            continue
        }
        // Another opacity needs no other picture.
        withTimeoutOrNull(REFRESH_MS) { settings.radarOpacity.value.collect { camera.radar = Radar(tiles, it / 100f) } }
    }
}

internal fun showRadar(style: Style, radar: Radar?) {
    val old = style.getLayerAs<RasterLayer>(RADAR)
    // The source is called after its pictures, so that new ones take the place of the old.
    if (old != null && old.sourceId != radar?.tiles) {
        style.removeLayer(old)
        style.removeSource(old.sourceId)
    }
    if (radar == null) return
    if (old?.sourceId != radar.tiles) {
        val tiles = TileSet("2.1.0", radar.tiles).apply {
            maxZoom = MAX_ZOOM
            attribution = "Radar © RainViewer"
        }
        style.addSource(RasterSource(radar.tiles, tiles, 256))
        // Over the map and under everything of the network.
        style.addLayerBelow(RasterLayer(RADAR, radar.tiles), PUBLIC_SPOTS)
    }
    style.getLayerAs<RasterLayer>(RADAR)?.setProperties(PropertyFactory.rasterOpacity(radar.opacity))
}
