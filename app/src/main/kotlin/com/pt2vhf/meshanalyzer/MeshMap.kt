package com.pt2vhf.meshanalyzer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.LinkKind
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.isNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** The property that has a node's number. */
internal const val NODE_NUM = "num"
private const val NODES = "mesh-nodes"
private const val NODE_NAMES = "mesh-names"
private const val LINKS = "mesh-links"
internal val NODE_LAYERS = arrayOf(NODES, NODE_NAMES)

private const val OWN_COLOR = "#F59E0B"
private const val RADIO_COLOR = "#0EA5E9"
private const val MQTT_COLOR = "#A855F7"
private const val NAME_SP = 12f

class MeshFeatures(val nodes: FeatureCollection, val links: FeatureCollection, val names: Map<String, Bitmap>)

/** What to call a node where there is little room. */
val NodeFacts.label: String get() = shortName ?: "%04x".format(num and 0xffff)

/** The nodes that told where they are, and the links between them, as the map draws them. */
internal fun Context.meshFeatures(nodes: List<NodeFacts>, links: List<SeenLink>, own: Int?, drawn: Map<String, Bitmap>): MeshFeatures {
    val placed = nodes.mapNotNull { node ->
        val lat = node.lat ?: return@mapNotNull null
        val lon = node.lon ?: return@mapNotNull null
        node.num to (node to Point.fromLngLat(lon, lat))
    }.toMap()
    val nodeFeatures = placed.values.map { (node, point) ->
        Feature.fromGeometry(point).apply {
            addNumberProperty(NODE_NUM, node.num)
            addStringProperty("name", node.label)
            addStringProperty("color", if (node.num == own) OWN_COLOR else if (node.viaMqtt) MQTT_COLOR else RADIO_COLOR)
        }
    }
    val linkFeatures = links.mapNotNull { (link) ->
        val ends = listOf(link.a, link.b).map { placed[it]?.second ?: return@mapNotNull null }
        Feature.fromGeometry(LineString.fromLngLats(ends)).apply { addBooleanProperty("mqtt", link.kind == LinkKind.MQTT) }
    }
    val names = placed.values.map { (node) -> node.label }.distinct().associateWith { drawn[it] ?: nameTag(it) }
    return MeshFeatures(FeatureCollection.fromFeatures(nodeFeatures), FeatureCollection.fromFeatures(linkFeatures), names)
}

/** The nodes and links to show: heard from [since] on, and nothing that came over the internet unless [mqtt]. */
fun MeshStore.shown(own: Int?, since: Long, links: Boolean, mqtt: Boolean): Pair<List<NodeFacts>, List<SeenLink>> {
    val nodes = nodes().filter { it.num.isNode() && (it.num == own || (it.heardAt ?: 0) >= since && (mqtt || !it.viaMqtt)) }
    return nodes to if (links) links(since).filter { mqtt || it.link.kind != LinkKind.MQTT } else emptyList()
}

private const val SHOWN_MS = 7 * 24 * 60 * 60_000L

/** Keeps the nodes and links of the last week on the map, as the person wants them, until cancelled. */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun Context.showNetwork(app: AnalyzerApp, camera: MapCamera) {
    val settings = app.settings
    combine(settings.ownNode, settings.showNodes.on, settings.showLinks.on, settings.showMqtt.on) { own, nodes, links, mqtt ->
        app.mesh.watch {
            val (some, between) = shown(own, System.currentTimeMillis() - SHOWN_MS, links && nodes, mqtt)
            Triple(own, if (nodes) some else emptyList(), between)
        }
    }.flatMapLatest { it }.collect { (own, nodes, links) ->
        camera.mesh = withContext(Dispatchers.Default) { meshFeatures(nodes, links, own, camera.mesh?.names.orEmpty()) }
    }
}

/** What to see on the map. */
@Composable
fun LayersDialog(settings: Settings, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.layers)) },
    text = {
        Column {
            for ((label, option) in listOf(
                R.string.layer_coverage to settings.showCoverage,
                R.string.layer_public to settings.showPublic,
                R.string.layer_nodes to settings.showNodes,
                R.string.layer_links to settings.showLinks,
                R.string.layer_mqtt to settings.showMqtt,
            )) {
                val on by option.on.collectAsStateWithLifecycle()
                SwitchRow(label, on, option::set)
            }
            Text(stringResource(R.string.layers_text), style = MaterialTheme.typography.bodySmall)
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
)

/** Drawn here, so that the names need no font from the map's site and also show without internet. */
private fun Context.nameTag(name: String): Bitmap {
    val scale = resources.displayMetrics.density
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = NAME_SP * scale
        isFakeBoldText = true
    }
    val pad = 4 * scale
    val height = text.descent() - text.ascent()
    val bitmap = Bitmap.createBitmap((text.measureText(name) + 2 * pad).toInt().coerceAtLeast(1), (height + pad).toInt(), Bitmap.Config.ARGB_8888)
    Canvas(bitmap).apply {
        val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 11, 18, 32) }
        drawRoundRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), pad, pad, back)
        drawText(name, pad, pad / 2 - text.ascent(), text)
    }
    return bitmap
}

internal fun addMesh(style: Style) {
    style.addSource(GeoJsonSource(LINKS))
    val isMqtt = Expression.eq(Expression.get("mqtt"), Expression.literal(true))
    style.addLayer(
        LineLayer("mesh-radio-links", LINKS).withFilter(Expression.not(isMqtt)).withProperties(
            PropertyFactory.lineColor(RADIO_COLOR),
            PropertyFactory.lineWidth(2f),
            PropertyFactory.lineOpacity(0.7f),
        ),
    )
    // Dashed, as in the version for computers: it is no radio link.
    style.addLayer(
        LineLayer("mesh-mqtt-links", LINKS).withFilter(isMqtt).withProperties(
            PropertyFactory.lineColor(MQTT_COLOR),
            PropertyFactory.lineWidth(1.5f),
            PropertyFactory.lineOpacity(0.6f),
            PropertyFactory.lineDasharray(arrayOf(3f, 3f)),
        ),
    )
    style.addSource(GeoJsonSource(NODES))
    style.addLayer(
        CircleLayer(NODES, NODES).withProperties(
            PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.circleRadius(7f),
            PropertyFactory.circleStrokeColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(2f),
        ),
    )
    style.addLayer(
        SymbolLayer(NODE_NAMES, NODES).withProperties(
            PropertyFactory.iconImage(Expression.concat(Expression.literal("name "), Expression.get("name"))),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconOffset(arrayOf(0f, -10f)),
        ),
    )
}

internal fun showMesh(style: Style, mesh: MeshFeatures) {
    for ((name, tag) in mesh.names) if (style.getImage("name $name") == null) style.addImage("name $name", tag)
    style.getSourceAs<GeoJsonSource>(LINKS)?.setGeoJson(mesh.links)
    style.getSourceAs<GeoJsonSource>(NODES)?.setGeoJson(mesh.nodes)
}
