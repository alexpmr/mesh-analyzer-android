package com.pt2vhf.meshanalyzer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PointF
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.graphics.toArgb
import com.pt2vhf.meshanalyzer.core.Quality
import com.pt2vhf.meshanalyzer.core.Sight
import com.pt2vhf.meshanalyzer.core.Spot
import com.pt2vhf.meshanalyzer.core.alongPath
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.hypot

private const val TOOL_LINES = "tool-lines"
private const val TOOL_POINTS = "tool-points"
private const val TOOL_COLOR = 0xFF2563EB.toInt()
private const val WORST_COLOR = 0xFFEF4444.toInt()
private const val REACH_DP = 26f

/** What a tool has over the map: a [line], closed when it [isArea], in a [color]; the [handles], which can be dragged; and places with a label. */
class ToolPicture(val line: List<Spot>, val isArea: Boolean, val color: Int, val handles: List<Pair<String, Spot>>, val places: List<Pair<String, Spot>>, val worst: Spot?)

private enum class Verdict { YES, MAYBE, NO }

private val LinkWork.verdict
    get() = result?.let {
        when {
            it.marginDb < 0 -> Verdict.NO
            it.marginDb < SAFE_MARGIN_DB || it.sight == Sight.BLOCKED -> Verdict.MAYBE
            else -> Verdict.YES
        }
    }

internal val LinkWork.verdictText
    get() = when (verdict) {
        null -> null
        Verdict.YES -> R.string.link_yes
        Verdict.MAYBE -> R.string.link_maybe
        Verdict.NO -> R.string.link_no
    }

internal fun Tools.picture(palette: Palette): ToolPicture? {
    link?.let { work ->
        val color = when (work.verdict) {
            null -> TOOL_COLOR
            Verdict.YES -> palette.of(Quality.STRONG).toArgb()
            Verdict.MAYBE -> palette.of(Quality.FAIR).toArgb()
            Verdict.NO -> palette.of(Quality.WEAK).toArgb()
        }
        // The tightest place says little when nothing is in the way.
        val worst = work.result?.takeIf { it.sight != Sight.CLEAR }?.let { alongPath(work.spots[0], work.spots[1], it.worst.distanceM / it.distanceM) }
        return ToolPicture(work.spots, false, color, work.ends.mapIndexedNotNull { i, end -> end?.let { "AB"[i].toString() to it.spot } }, emptyList(), worst)
    }
    return area?.let { work ->
        ToolPicture(work.corners, true, TOOL_COLOR, work.corners.map { "" to it }, work.found?.places.orEmpty().mapIndexed { i, place -> "${i + 1}" to place.spot }, null)
    }
}

private fun Spot.point() = Point.fromLngLat(lon, lat)

internal fun addTools(style: Style) {
    style.addSource(GeoJsonSource(TOOL_LINES))
    style.addSource(GeoJsonSource(TOOL_POINTS))
    val color = Expression.toColor(Expression.get("color"))
    val isArea = Expression.eq(Expression.geometryType(), Expression.literal("Polygon"))
    style.addLayer(FillLayer("tool-area", TOOL_LINES).withFilter(isArea).withProperties(PropertyFactory.fillColor(color), PropertyFactory.fillOpacity(0.12f)))
    // A dark edge keeps the line apart from any map.
    style.addLayer(LineLayer("tool-edge", TOOL_LINES).withProperties(PropertyFactory.lineColor(Color.BLACK), PropertyFactory.lineWidth(6f), PropertyFactory.lineOpacity(0.5f)))
    style.addLayer(LineLayer("tool-line", TOOL_LINES).withProperties(PropertyFactory.lineColor(color), PropertyFactory.lineWidth(4f)))
    style.addLayer(
        CircleLayer("tool-dots", TOOL_POINTS).withFilter(Expression.has("color")).withProperties(
            PropertyFactory.circleColor(color),
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleStrokeColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(2f),
        ),
    )
    style.addLayer(
        SymbolLayer("tool-tags", TOOL_POINTS).withFilter(Expression.has("tag")).withProperties(
            PropertyFactory.iconImage(Expression.get("tag")),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ),
    )
}

internal fun showTool(context: Context, style: Style, tool: ToolPicture?) {
    fun Spot.feature() = Feature.fromGeometry(point())
    val line = tool?.line.orEmpty().map { it.point() }
    val lines = when {
        line.size < 2 -> null
        tool!!.isArea && line.size > 2 -> Polygon.fromLngLats(listOf(line + line.first()))
        else -> LineString.fromLngLats(line)
    }?.let { Feature.fromGeometry(it).apply { addStringProperty("color", tool!!.color.css()) } }
    val points = tool?.run {
        listOfNotNull(worst?.feature()?.apply { addStringProperty("color", WORST_COLOR.css()) }) + (handles.map { it to color } + places.map { it to PLACE_COLOR }).map { (labelled, color) ->
            val (label, spot) = labelled
            spot.feature().apply {
                if (label.isEmpty()) return@apply addStringProperty("color", color.css())
                val image = "tool $label $color"
                if (style.getImage(image) == null) style.addImage(image, context.nameTag(" $label ", color))
                addStringProperty("tag", image)
            }
        }
    }
    style.getSourceAs<GeoJsonSource>(TOOL_LINES)?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(lines)))
    style.getSourceAs<GeoJsonSource>(TOOL_POINTS)?.setGeoJson(FeatureCollection.fromFeatures(points.orEmpty()))
}

private const val PLACE_COLOR = 0xFFB45309.toInt()

private fun Int.css() = "#%06X".format(this and 0xFFFFFF)

/** Lets the handles of the tool be dragged on [view], before the map takes the touch for itself. */
@SuppressLint("ClickableViewAccessibility") // The ends can be picked from a list or typed too, and the area be that of the screen.
internal fun dragHandles(view: View, map: MapLibreMap, handles: () -> List<Spot>, onDrag: (index: Int, spot: Spot, isDone: Boolean) -> Unit) {
    val reach = REACH_DP * view.resources.displayMetrics.density
    var dragged: Int? = null
    view.setOnTouchListener { _, event ->
        val at = map.projection.fromScreenLocation(PointF(event.x, event.y)).run { Spot(latitude, longitude) }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragged = handles().map { map.projection.toScreenLocation(LatLng(it.lat, it.lon)) }
                    .withIndex().minByOrNull { (_, place) -> hypot(place.x - event.x, place.y - event.y) }
                    ?.takeIf { (_, place) -> hypot(place.x - event.x, place.y - event.y) <= reach }?.index
                dragged != null
            }

            MotionEvent.ACTION_MOVE -> dragged?.let { onDrag(it, at, false) } != null
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> (dragged?.let { onDrag(it, at, true) } != null).also { dragged = null }
            else -> dragged != null
        }
    }
}
