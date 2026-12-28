package com.pt2vhf.meshanalyzer

import android.animation.ValueAnimator
import android.os.SystemClock
import com.pt2vhf.meshanalyzer.core.relayerOf
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

private const val RADIO_COLOR = "#63B9FB"
private const val INTERNET_COLOR = "#C084FC"
private const val STEP_MS = 60L

/** At the same time, so that a busy network does not tire the phone. */
private const val MAX_MOVING = 18

/** How the packets show on the map: whether those from the internet do too, and for how long each. */
data class TrafficLook(val mqtt: Boolean, val millis: Long)

/** What moves on the map from [start] on: a pulse where [way] has one place, and otherwise a dot that goes along it. A place is null where nobody knows where the node is. */
internal class Moving(private val way: List<Point?>, private val color: String, val start: Long, private val millis: Long) {
    fun isOver(now: Long) = now - start >= millis

    fun at(now: Long): Feature? {
        val age = ((now - start).toFloat() / millis).takeIf { it in 0f..1f } ?: return null
        if (way.size == 1) return feature(way.single() ?: return null, 10f + 24f * age, 0.65f * (1 - age))
        val along = age * (way.size - 1)
        val step = along.toInt().coerceAtMost(way.size - 2)
        val from = way[step] ?: return null
        val to = way[step + 1] ?: return null
        val part = (along - step).toDouble()
        val place = Point.fromLngLat(from.longitude() + (to.longitude() - from.longitude()) * part, from.latitude() + (to.latitude() - from.latitude()) * part)
        return feature(place, 6f, 1f)
    }

    private fun feature(place: Point, radius: Float, opacity: Float) = Feature.fromGeometry(place).apply {
        addNumberProperty("radius", radius)
        addNumberProperty("opacity", opacity)
        addStringProperty("color", color)
    }
}

/** The pulse where [passing] came from, and the dots on the ways it is known to have gone, one after the other. */
internal fun movesOf(passing: Passing, places: Map<Int, Point>, look: TrafficLook, now: Long): List<Moving> {
    val packet = passing.packet
    val color = if (packet.via_mqtt) INTERNET_COLOR else RADIO_COLOR
    val pulse = places[packet.from]?.let { Moving(listOf(it), color, now, look.millis) }
    // Only the last who repeated it tells who it is, and in one byte: with several that it may be, nothing goes along.
    val trails = passing.trails.ifEmpty { listOfNotNull(relayerOf(packet, places.keys, passing.own)?.let { listOf(it, passing.own) }) }
    val dots = trails.map { trail -> trail.map(places::get) }.filter { way -> way.zipWithNext().any { (a, b) -> a != null && b != null } }
    return listOfNotNull(pulse) + dots.mapIndexed { i, way -> Moving(way, color, now + i * look.millis, look.millis) }
}

/** Shows the packets on the map as they come, until cancelled. */
internal suspend fun showTraffic(style: Style, camera: MapCamera): Unit = coroutineScope {
    val moving = ArrayDeque<Moving>()
    var isRunning = false
    RecorderService.traffic.collect { passing ->
        val look = camera.traffic?.takeIf { it.mqtt || !passing.packet.via_mqtt } ?: return@collect
        // Someone who turned the animations of the phone off gets none here either.
        if (!ValueAnimator.areAnimatorsEnabled()) return@collect
        moving += movesOf(passing, camera.mesh?.places.orEmpty(), look, SystemClock.elapsedRealtime()).take(MAX_MOVING - moving.size)
        if (isRunning || moving.isEmpty()) return@collect
        isRunning = true
        launch {
            while (moving.isNotEmpty()) {
                val now = SystemClock.elapsedRealtime()
                moving.removeAll { it.isOver(now) }
                style.getSourceAs<GeoJsonSource>(TRAFFIC)?.setGeoJson(FeatureCollection.fromFeatures(moving.mapNotNull { it.at(now) }))
                delay(STEP_MS)
            }
            isRunning = false
        }
    }
}
