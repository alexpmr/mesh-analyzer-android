package com.pt2vhf.meshanalyzer.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private const val PUBLIC_CELL = 0.001
private const val PUBLIC_FINEST_ZOOM = 14
private const val PUBLIC_MAX_ZOOM = 17
private const val CELLS_PER_BLOCK = 50

// The site gives no preset, so the signal is measured against what the usual one, LongFast, can read.
private const val USUAL_SPREAD_FACTOR = 11

// What the site's bands stand for among the intensities of this phone's own coverage.
private val bandIntensity = listOf(0.15f, 0.4f, 0.7f, 1f)

/**
 * What to ask meshmapper_data.php for a map showing [view] at [mapZoom], MapLibre's zoom. The area grows to whole blocks,
 * of about 5 km or more, so that small moves ask nothing new and the site never learns the exact place on screen.
 */
fun publicCoverageQuery(view: Area, mapZoom: Double): String {
    // The site counts zoom in tiles half the size of MapLibre's.
    val zoom = (mapZoom + 1).roundToInt().coerceIn(0, PUBLIC_MAX_ZOOM)
    val block = CELLS_PER_BLOCK * PUBLIC_CELL * (1 shl (PUBLIC_FINEST_ZOOM - zoom).coerceAtLeast(0))
    fun below(degrees: Double, min: Double) = (floor(degrees / block) * block).coerceAtLeast(min)
    fun above(degrees: Double, max: Double) = (ceil(degrees / block) * block).coerceAtMost(max)
    return String.format(
        Locale.ROOT,
        "noise=1&z=%d&bbox=%.3f,%.3f,%.3f,%.3f",
        zoom, below(view.west, -180.0), below(view.south, -90.0), above(view.east, 179.999), above(view.north, 89.999),
    )
}

/**
 * The areas in the site's [reply] as GeoJSON points with an `intensity` whether a radio was `heard` there too, the
 * `quality` of the average signal from 1 to 3 and the estimated `noise`, where it is known, the most intense last; null when it is
 * not an answer. The site gives in `heat` a band from 1 to 4 for each of the `cells`.
 */
fun publicCoverageGeoJson(reply: String): String? = runCatching {
    val data = Json.parseToJsonElement(reply).jsonObject
    val heardBack = data["back"]?.jsonArray?.mapTo(HashSet(), ::numbers).orEmpty()
    val bands = data["heat"]?.jsonArray?.map { it.jsonPrimitive.int }.orEmpty()
    val heard = data.getValue("cells").jsonArray.mapIndexed { i, cell -> cell.jsonArray to bandIntensity[((bands.getOrNull(i) ?: 1) - 1).coerceIn(bandIntensity.indices)] }
    heard.sortedBy { (_, intensity) -> intensity }.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { (cell, intensity) ->
        val (lat, lon, _, snr) = cell.map { it.jsonPrimitive.doubleOrNull ?: 0.0 }
        val quality = qualityOf((snr - snrLimit(USUAL_SPREAD_FACTOR)).toFloat()).ordinal
        String.format(
            Locale.ROOT,
            """{"type":"Feature","properties":{"intensity":%.2f,"heard":%b,"quality":%d%s},"geometry":{"type":"Point","coordinates":[%.6f,%.6f]}}""",
            intensity, listOf(lat, lon) in heardBack, quality, noiseProperty(cell.getOrNull(4)?.jsonPrimitive?.doubleOrNull), lon, lat,
        )
    }
}.getOrNull()

/** The area with the whole public coverage, from the site's totals; null when there is none or it is not an answer. */
fun publicCoverageArea(totals: String): Area? = runCatching {
    val data: JsonObject = Json.parseToJsonElement(totals).jsonObject
    val (west, south, east, north) = numbers(data.getValue("bounds"))
    Area(south, west, north, east)
}.getOrNull()

private fun numbers(element: JsonElement) = element.jsonArray.map { it.jsonPrimitive.double }
