package com.pt2vhf.meshanalyzer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import com.pt2vhf.meshanalyzer.core.Area
import com.pt2vhf.meshanalyzer.core.LinkKind
import com.pt2vhf.meshanalyzer.core.Mark
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.isMeshCore
import com.pt2vhf.meshanalyzer.core.isNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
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

/** The properties that have a node's number and a marked place's. */
internal const val NODE_NUM = "num"
internal const val MARK_ID = "mark"
private const val NODES = "mesh-nodes"
private const val NODE_NAMES = "mesh-names"
private const val LINKS = "mesh-links"
private const val RADIO_LINKS = "mesh-radio-links"
private const val MQTT_LINKS = "mesh-mqtt-links"
private const val ROUTES = "mesh-routes"
private const val BUSY = "mesh-busy"
private const val MARKS = "mesh-marks"
private const val TRAFFIC = "mesh-traffic"
internal val NODE_LAYERS = arrayOf(NODES, NODE_NAMES, MARKS)

private const val ROUTE_COLOR = "#C792EA"
private const val BUSY_COLOR = "#FF5C8A"
private const val MARK_COLOR = "#A36EFF"
private const val TRAFFIC_COLOR = "#63B9FB"
private const val NAME_SP = 12f
private const val MAX_ROUTES = 80

// Two silences may be bad luck; from there on a node looks gone.
private const val GONE_SILENCES = 2
private const val GONE_OPACITY = 0.4f

private const val PULSE_MS = 1_200L
private const val PULSE_STEP_MS = 60L
private const val MAX_PULSES = 18

/** How each of the two kinds of link is drawn. */
data class LinkLooks(val radio: LineLook, val mqtt: LineLook)

/** How many of each there are to see, whether or not they are on the map. */
data class MapCounts(val nodes: Int = 0, val links: Int = 0, val mqtt: Int = 0, val marks: Int = 0, val routes: Int = 0)

/** What the map draws of the network. [images] are the pictures it needs, by name, and [places] says where each node is. */
class MeshFeatures(
    val nodes: FeatureCollection,
    val links: FeatureCollection,
    val routes: FeatureCollection,
    val busy: FeatureCollection,
    val marks: FeatureCollection,
    val images: Map<String, Bitmap>,
    val places: Map<Int, Point>,
    val area: Area?,
    val counts: MapCounts,
)

/** MeshCore has no short names, so its long ones are cut. */
private const val MAX_LABEL = 12

private fun String.takeWhole(count: Int) = substring(0, offsetByCodePoints(0, minOf(count, codePointCount(0, length)))).trim()

/** What to call a node where there is little room. */
val NodeFacts.label: String get() = nickname ?: shortName ?: longName?.takeIf { isMeshCore }?.takeWhole(MAX_LABEL) ?: "%04x".format(num and 0xffff)

/** What the person wants to see on the map. */
data class MapWishes(
    val own: Int?,
    val nodes: Boolean = true,
    val links: Boolean = true,
    val mqtt: Boolean = true,
    val names: Boolean = true,
    val marks: Boolean = true,
    val routes: Boolean = false,
    val hours: Int = 7 * 24,
    val network: MapNetwork = MapNetwork.ALL,
)

/** What the network told lately, the latest first. */
class Network(val nodes: List<NodeFacts>, val links: List<SeenLink>, val marks: List<Mark>, val routes: List<SeenRoute>)

/** The nodes heard from [since] on, and the links as wanted. The own radio is always there. */
fun MeshStore.shown(own: Int?, since: Long, links: Boolean, mqtt: Boolean): Pair<List<NodeFacts>, List<SeenLink>> {
    val nodes = nodes().filter { it.num.isNode() && (it.num == own || (it.heardAt ?: 0) >= since) }
    return nodes to links(since).filter { if (it.link.kind == LinkKind.MQTT) mqtt else links }
}

/** Only what is of the kind of network that the person wants to see. */
internal fun Network.only(wanted: MapNetwork): Network {
    if (wanted == MapNetwork.ALL) return this
    val (core, others) = nodes.partition { it.isMeshCore }
    val shown = if (wanted == MapNetwork.MESHCORE) core else others
    val nums = shown.mapTo(mutableSetOf()) { it.num }
    // MeshCore has no marked places.
    val places = if (wanted == MapNetwork.MESHCORE) emptyList() else marks
    return Network(shown, links.filter { it.link.a in nums && it.link.b in nums }, places, routes.filter { it.from in nums && it.to in nums })
}

/** The nodes that told where they are, the links between them and the rest, as the map draws them. [drawn] has the pictures made before. */
internal fun Context.meshFeatures(network: Network, wishes: MapWishes, drawn: Map<String, Bitmap>, nowMillis: Long): MeshFeatures {
    val placed = network.nodes.mapNotNull { node ->
        val lat = node.lat ?: return@mapNotNull null
        val lon = node.lon ?: return@mapNotNull null
        node.num to (node to Point.fromLngLat(lon, lat))
    }.toMap()
    val images = mutableMapOf<String, Bitmap>()
    fun picture(name: String, draw: () -> Bitmap) = name.also { images.getOrPut(it) { drawn[it] ?: draw() } }

    val nodes = if (!wishes.nodes) emptyList() else placed.values.map { (node, point) ->
        val marker = node.marker(wishes.own, nowMillis)
        Feature.fromGeometry(point).apply {
            addNumberProperty(NODE_NUM, node.num)
            addStringProperty("icon", picture(marker.image) { draw(marker) })
            if (wishes.names) addStringProperty("name", picture("name ${node.label}") { nameTag(node.label) })
            addNumberProperty("opacity", if (node.silences >= GONE_SILENCES) GONE_OPACITY else 1f)
        }
    }
    fun line(a: Int, b: Int): Feature? {
        val ends = listOf(a, b).map { placed[it]?.second ?: return null }
        return Feature.fromGeometry(LineString.fromLngLats(ends))
    }
    val links = network.links.mapNotNull { (link) -> line(link.a, link.b)?.apply { addBooleanProperty("mqtt", link.kind == LinkKind.MQTT) } }
    val isMqtt = { feature: Feature -> feature.getBooleanProperty("mqtt") }

    val routes = if (wishes.routes) network.routes else emptyList()
    val through = routes.flatMap { route -> route.hops.flatMap { listOf(it.first, it.second) }.toSet() - route.from - route.to }.groupingBy { it }.eachCount()
    val most = through.values.maxOrNull() ?: 1
    val busy = through.mapNotNull { (num, times) ->
        placed[num]?.let { (_, point) -> Feature.fromGeometry(point).apply { addNumberProperty("radius", 18f + 14f * times / most) } }
    }
    val marks = if (!wishes.marks) emptyList() else network.marks.map { mark ->
        Feature.fromGeometry(Point.fromLngLat(mark.lon, mark.lat)).apply { addNumberProperty(MARK_ID, mark.id) }
    }
    return MeshFeatures(
        FeatureCollection.fromFeatures(nodes),
        FeatureCollection.fromFeatures(links.filter { if (isMqtt(it)) wishes.mqtt else wishes.links }),
        FeatureCollection.fromFeatures(routes.take(MAX_ROUTES).flatMap { it.hops }.distinct().mapNotNull { (a, b) -> line(a, b) }),
        FeatureCollection.fromFeatures(busy),
        FeatureCollection.fromFeatures(marks),
        images,
        placed.mapValues { it.value.second },
        if (nodes.isEmpty()) null else placed.values.map { (_, at) -> Area(at.latitude(), at.longitude(), at.latitude(), at.longitude()) }.reduce(Area::plus),
        MapCounts(placed.size, links.count { !isMqtt(it) }, links.count(isMqtt), network.marks.size, network.routes.size),
    )
}

private const val HOUR_MS = 60 * 60_000L

/** Keeps the network on the map, as the person wants it, until cancelled. */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun Context.showNetwork(app: AnalyzerApp, camera: MapCamera): Unit = coroutineScope {
    val settings = app.settings
    launch { settings.showTraffic.on.collect { camera.showsTraffic = it } }
    val shown = settings.run {
        combine(listOf(showNodes, showLinks, showMqtt, showNames, showMarks, showRoutes).map { it.on }) { it.toList() }
    }
    combine(settings.ownNode, shown, settings.mapHours.value, settings.mapNetwork.value) { own, on, hours, network ->
        MapWishes(own, on[0], on[1], on[2], on[3], on[4], on[5], hours, network)
    }.flatMapLatest { wishes ->
        app.mesh.watch {
            val now = System.currentTimeMillis()
            val since = now - wishes.hours * HOUR_MS
            // Everything is counted, so that the list of what to see can tell how many there are.
            val (nodes, links) = shown(wishes.own, since, links = true, mqtt = true)
            wishes to Network(nodes, links, marks(since, now), routes(since)).only(wishes.network)
        }
    }.collect { (wishes, network) ->
        camera.mesh = withContext(Dispatchers.Default) { meshFeatures(network, wishes, camera.mesh?.images.orEmpty(), System.currentTimeMillis()) }
    }
}

/** Drawn here, so that the names need no font from the map's site and also show without internet. */
internal fun Context.nameTag(name: String, back: Int = Color.argb(200, 11, 18, 32)): Bitmap {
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
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = back }
        drawRoundRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), pad, pad, fill)
        drawText(name, pad, pad / 2 - text.ascent(), text)
    }
    return bitmap
}

internal fun addMesh(style: Style) {
    val isMqtt = Expression.eq(Expression.get("mqtt"), Expression.literal(true))
    for (source in listOf(LINKS, ROUTES, BUSY, TRAFFIC, MARKS, NODES)) style.addSource(GeoJsonSource(source))
    style.addLayer(LineLayer(RADIO_LINKS, LINKS).withFilter(Expression.not(isMqtt)).withProperties(PropertyFactory.lineOpacity(0.9f)))
    style.addLayer(LineLayer(MQTT_LINKS, LINKS).withFilter(isMqtt).withProperties(PropertyFactory.lineOpacity(0.9f)))
    style.addLayer(
        LineLayer(ROUTES, ROUTES).withProperties(
            PropertyFactory.lineColor(ROUTE_COLOR),
            PropertyFactory.lineWidth(3f),
            PropertyFactory.lineOpacity(0.7f),
        ),
    )
    style.addLayer(
        CircleLayer(BUSY, BUSY).withProperties(
            PropertyFactory.circleColor(BUSY_COLOR),
            PropertyFactory.circleOpacity(0.25f),
            PropertyFactory.circleRadius(Expression.get("radius")),
            PropertyFactory.circleStrokeColor(BUSY_COLOR),
            PropertyFactory.circleStrokeWidth(2f),
        ),
    )
    style.addLayer(
        CircleLayer(TRAFFIC, TRAFFIC).withProperties(
            PropertyFactory.circleColor(TRAFFIC_COLOR),
            PropertyFactory.circleRadius(Expression.get("radius")),
            PropertyFactory.circleOpacity(Expression.get("opacity")),
        ),
    )
    style.addLayer(
        CircleLayer(MARKS, MARKS).withProperties(
            PropertyFactory.circleColor(MARK_COLOR),
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleStrokeColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(2f),
        ),
    )
    addRouteLines(style)
    style.addLayer(
        SymbolLayer(NODES, NODES).withProperties(
            PropertyFactory.iconImage(Expression.get("icon")),
            PropertyFactory.iconOpacity(Expression.get("opacity")),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ),
    )
    style.addLayer(
        SymbolLayer(NODE_NAMES, NODES).withFilter(Expression.has("name")).withProperties(
            PropertyFactory.iconImage(Expression.get("name")),
            PropertyFactory.iconOpacity(Expression.get("opacity")),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconOffset(arrayOf(0f, -MARKER_DP / 2)),
        ),
    )
    addRouteArrows(style)
}

internal fun showMesh(style: Style, mesh: MeshFeatures) {
    for ((name, image) in mesh.images) if (style.getImage(name) == null) style.addImage(name, image)
    for ((source, features) in listOf(LINKS to mesh.links, ROUTES to mesh.routes, BUSY to mesh.busy, MARKS to mesh.marks, NODES to mesh.nodes)) {
        style.getSourceAs<GeoJsonSource>(source)?.setGeoJson(features)
    }
}

internal fun showLooks(style: Style, looks: LinkLooks) {
    for ((layer, look) in listOf(RADIO_LINKS to looks.radio, MQTT_LINKS to looks.mqtt)) {
        style.getLayerAs<LineLayer>(layer)?.setProperties(
            PropertyFactory.lineColor(look.color),
            PropertyFactory.lineWidth(look.width.toFloat()),
            PropertyFactory.lineCap(if (look.kind == LineKind.DOTTED) Property.LINE_CAP_ROUND else Property.LINE_CAP_BUTT),
            // In widths of the line. A solid one has no gap, as the pattern cannot be taken off again.
            PropertyFactory.lineDasharray(
                when (look.kind) {
                    LineKind.SOLID -> arrayOf(1f, 0f)
                    LineKind.DASHED -> arrayOf(4f, 3f)
                    LineKind.DOTTED -> arrayOf(0.1f, 2.5f)
                },
            ),
        )
    }
}

/** Makes a ring grow around each node on the map as a packet of its own comes, until cancelled. */
internal suspend fun showTraffic(style: Style, camera: MapCamera): Unit = coroutineScope {
    val pulses = ArrayDeque<Pair<Point, Long>>()
    var isMoving = false
    RecorderService.traffic.collect { node ->
        val place = camera.mesh?.places?.get(node)
        if (!camera.showsTraffic || place == null || pulses.size >= MAX_PULSES) return@collect
        pulses.addLast(place to SystemClock.elapsedRealtime())
        if (isMoving) return@collect
        isMoving = true
        launch {
            while (pulses.isNotEmpty()) {
                val now = SystemClock.elapsedRealtime()
                while (pulses.firstOrNull()?.let { (_, start) -> now - start >= PULSE_MS } == true) pulses.removeFirst()
                val rings = pulses.map { (point, start) ->
                    val age = (now - start).toFloat() / PULSE_MS
                    Feature.fromGeometry(point).apply {
                        addNumberProperty("radius", 12f + 26f * age)
                        addNumberProperty("opacity", 0.7f * (1 - age))
                    }
                }
                style.getSourceAs<GeoJsonSource>(TRAFFIC)?.setGeoJson(FeatureCollection.fromFeatures(rings))
                delay(PULSE_STEP_MS)
            }
            isMoving = false
        }
    }
}
