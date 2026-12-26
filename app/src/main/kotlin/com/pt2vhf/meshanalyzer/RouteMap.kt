package com.pt2vhf.meshanalyzer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.Fix
import com.pt2vhf.meshanalyzer.core.Leg
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Quality
import com.pt2vhf.meshanalyzer.core.Route
import com.pt2vhf.meshanalyzer.core.legsOf
import com.pt2vhf.meshanalyzer.core.qualityOf
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val PICKED_ROUTE = "picked-route"
private const val PICKED_ARROWS = "picked-arrows"
private const val ARROW = "route-arrow"
private const val ARROW_DP = 22f

/** Apart from the qualities and from the usual links, on both maps. */
internal const val THERE_COLOR = 0xFF22D3EE.toInt()
internal const val BACK_COLOR = 0xFFFB923C.toInt()

// To the right of the way each one goes, so that both show where they share a stretch.
private const val SIDE_PX = 4f

/** Past the middle, so that the marks of the two ways do not fall on each other. */
private const val ARROW_AT = 0.62

/** The answer to a traceroute that [from] sent [to] another node. */
data class FoundRoute(val from: Int, val to: Int, val route: Route) {
    val there get() = legsOf(from, route.there)
    val back get() = legsOf(to, route.back)

    /** Every radio that could be named. */
    val nodes get() = (listOf(from, to) + (there + back).flatMap { listOf(it.from, it.to) }).toSet() - EVERYONE
}

/** What the map shows of one route instead of the network. [missing] are the nodes that never told where they are. */
internal class RoutePicture(
    val found: FoundRoute,
    val mesh: MeshFeatures,
    val lines: FeatureCollection,
    val arrows: FeatureCollection,
    val images: Map<String, Bitmap>,
    val missing: List<Int>,
) {
    val hasUnknown get() = (found.route.there + found.route.back).any { it.node == EVERYONE }
}

/** [phone] stands for the own radio when that one does not know where it is, as the two are together. */
internal fun Context.routePicture(found: FoundRoute, names: Map<Int, NodeFacts>, own: Int?, phone: Fix?, spreadFactor: Int, palette: Palette, nowMillis: Long): RoutePicture {
    val nodes = found.nodes.map { num ->
        val node = names[num] ?: NodeFacts(num, null)
        if (num == own && node.lat == null && phone != null) node.copy(lat = phone.lat, lon = phone.lon) else node
    }
    val mesh = meshFeatures(Network(nodes, emptyList(), emptyList(), emptyList()), MapWishes(own), emptyMap(), nowMillis)
    val images = mutableMapOf(ARROW to arrow())
    val stretches = { legs: List<Leg> -> legs.map { setOf(it.from, it.to) } }
    val shared = stretches(found.there) intersect stretches(found.back).toSet()
    val lines = mutableListOf<Feature>()
    val arrows = mutableListOf<Feature>()
    for ((isBack, legs) in listOf(false to found.there, true to found.back)) for (leg in legs) {
        // Without the place of one end there is no line. The ones around it are not joined, as they may not hear each other.
        val a = mesh.places[leg.from] ?: continue
        val b = mesh.places[leg.to] ?: continue
        if (a == b) continue
        lines += Feature.fromGeometry(LineString.fromLngLats(listOf(a, b))).apply {
            addBooleanProperty("back", isBack)
            addNumberProperty("offset", if (setOf(leg.from, leg.to) in shared) SIDE_PX else 0f)
        }
        val at = Point.fromLngLat(a.longitude() + (b.longitude() - a.longitude()) * ARROW_AT, a.latitude() + (b.latitude() - a.latitude()) * ARROW_AT)
        arrows += Feature.fromGeometry(at).apply {
            addNumberProperty("bearing", atan2((b.longitude() - a.longitude()) * cos(a.latitude() * PI / 180), b.latitude() - a.latitude()) * 180 / PI)
            leg.snr?.let { snr ->
                val quality = qualityOf(snr, spreadFactor)
                val name = "snr %.1f $quality".format(snr)
                images.getOrPut(name) { nameTag("%.1f dB".format(snr), palette.of(quality).toArgb()) }
                addStringProperty("snr", name)
            }
        }
    }
    return RoutePicture(
        found, mesh, FeatureCollection.fromFeatures(lines), FeatureCollection.fromFeatures(arrows), images,
        found.nodes.filter { it !in mesh.places },
    )
}

/** Points up; the map turns it. */
private fun Context.arrow(): Bitmap {
    val scale = resources.displayMetrics.density
    val bitmap = createBitmap((ARROW_DP * scale).toInt(), (ARROW_DP * scale).toInt())
    val shape = Path().apply {
        moveTo(11f, 3f)
        lineTo(18f, 18f)
        lineTo(11f, 14f)
        lineTo(4f, 18f)
        close()
    }
    Canvas(bitmap).apply {
        scale(scale, scale)
        drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1.5f; strokeJoin = Paint.Join.ROUND })
    }
    return bitmap
}

/** The lines go under the nodes, which come next; the arrows are added after them. */
internal fun addRouteLines(style: Style) {
    style.addSource(GeoJsonSource(PICKED_ROUTE))
    val isBack = Expression.eq(Expression.get("back"), Expression.literal(true))
    fun line(name: String, color: Int, width: Float) = LineLayer(name, PICKED_ROUTE).withProperties(
        PropertyFactory.lineColor(color),
        PropertyFactory.lineWidth(width),
        PropertyFactory.lineOffset(Expression.get("offset")),
    )
    style.addLayer(line("picked-route-edge", Color.BLACK, 7f).withProperties(PropertyFactory.lineOpacity(0.5f), PropertyFactory.lineCap(Property.LINE_CAP_ROUND)))
    style.addLayer(line("picked-route-there", THERE_COLOR, 4f).withFilter(Expression.not(isBack)))
    style.addLayer(line("picked-route-back", BACK_COLOR, 4f).withFilter(isBack).withProperties(PropertyFactory.lineDasharray(arrayOf(2.5f, 1.5f))))
}

internal fun addRouteArrows(style: Style) {
    style.addSource(GeoJsonSource(PICKED_ARROWS))
    style.addLayer(
        SymbolLayer("picked-route-arrows", PICKED_ARROWS).withProperties(
            PropertyFactory.iconImage(ARROW),
            PropertyFactory.iconRotate(Expression.get("bearing")),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ),
    )
    style.addLayer(
        SymbolLayer("picked-route-snr", PICKED_ARROWS).withFilter(Expression.has("snr")).withProperties(
            PropertyFactory.iconImage(Expression.get("snr")),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_TOP),
            PropertyFactory.iconOffset(arrayOf(0f, ARROW_DP / 2)),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ),
    )
}

/** Null takes the route off. */
internal fun showRoute(style: Style, picture: RoutePicture?) {
    picture?.images?.forEach { (name, image) -> if (style.getImage(name) == null) style.addImage(name, image) }
    val none = FeatureCollection.fromFeatures(emptyList())
    style.getSourceAs<GeoJsonSource>(PICKED_ROUTE)?.setGeoJson(picture?.lines ?: none)
    style.getSourceAs<GeoJsonSource>(PICKED_ARROWS)?.setGeoJson(picture?.arrows ?: none)
}
