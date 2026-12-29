package com.pt2vhf.meshanalyzer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pt2vhf.meshanalyzer.core.Area
import com.pt2vhf.meshanalyzer.core.NOISE_LOUD_DBM
import com.pt2vhf.meshanalyzer.core.NOISE_MODERATE_DBM
import com.pt2vhf.meshanalyzer.core.Noise
import com.pt2vhf.meshanalyzer.core.PrivateArea
import com.pt2vhf.meshanalyzer.core.Quality
import com.pt2vhf.meshanalyzer.core.Spot
import kotlinx.coroutines.flow.MutableStateFlow
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.engine.LocationEngineDefault
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.pow

private const val LIGHT_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val DARK_STYLE = "https://tiles.openfreemap.org/styles/dark"
private const val COVERAGE = "coverage"
private const val PUBLIC = "public"
internal const val PUBLIC_SPOTS = "public-spots"
private const val PICKED = "picked"
private const val PRIVATE = "private"
private const val FOLLOW_ZOOM = 14.0
private const val FAR_ZOOM = 10.0
private const val FRAME_MAX_ZOOM = 16.0
private const val PICKED_RADIUS_PX = 16f
private const val HEARD_RADIUS_PX = 3.5f
private const val FRAME_MARGIN = 0.0004

// Half the spacing of the readings kept. It does not stand for how far the signal reaches.
private const val SPOT_RADIUS_M = 27.5f
private const val SPOT_MIN_PX = 5f

// A little over half an area at zoom 13.
private const val PUBLIC_MIN_PX = 7f

// The heat is a picture, which cannot be tapped. The points under it can, and MapLibre finds none that is fully clear.
private const val CLEAR = 0.004f

// Everyone's is fainter than this phone's own.
private val ownHeat = Heat("coverage-heat", 1f) { 0.0005 }
private val publicHeat = Heat("public-heat", 0.6f) { zoom -> 0.001 * 2.0.pow((13 - zoom).coerceAtLeast(0.0)) }
private const val COVERAGE_SPOTS = "coverage-spots"

/** Apart from the qualities, and visible on both maps. */
private const val PICKED_COLOR = 0xFF2563EB.toInt()
private const val PRIVATE_COLOR = 0xFF7C3AED.toInt()

/** Screen pixels to a metre at the equator, at zoom 22. */
private const val PX_PER_M_AT_22 = 53.59f

private fun String?.orNothing() = this ?: """{"type":"FeatureCollection","features":[]}"""

fun mapStyle(dark: Boolean) = if (dark) DARK_STYLE else LIGHT_STYLE

/** Moves the map from outside it. Does nothing until the map has loaded. */
class MapCamera {
    internal var map: MapLibreMap? = null
        set(value) {
            field = value
            value?.addOnCameraIdleListener { look(value) }
            value?.let(::look)
        }

    /** What is on screen and the zoom, once the map stops moving. */
    val view = MutableStateFlow<Pair<Area, Double>?>(null)

    /** Everyone's coverage on screen, and the area it takes everywhere. */
    var publicGeoJson by mutableStateOf<String?>(null)
    var publicArea by mutableStateOf<Area?>(null)

    /** The network's nodes and links on the map, and what to do when a node or a marked place is tapped. */
    internal var mesh by mutableStateOf<MeshFeatures?>(null)
    internal var onNode: (Int) -> Unit = {}
    internal var onMark: (Int) -> Unit = {}

    /** For a tap on this phone's coverage: how many passes confirmed the place, how good their signal was, whether this radio was heard there, and the noise. */
    internal var onPlace: (passes: Int, signal: Float, heardBack: Boolean, noiseDbm: Float?) -> Unit = { _, _, _, _ -> }

    /** For a long press on a node. */
    internal var onMenu: (Int) -> Unit = {}

    /** The route that takes the place of the network, while there is one. */
    internal var route by mutableStateOf<RoutePicture?>(null)

    /** How the packets move on the map; null while they do not. */
    internal var traffic by mutableStateOf<TrafficLook?>(null)

    /** The latest picture of the rain; null while it is not wanted or not known. */
    internal var radar by mutableStateOf<Radar?>(null)

    /** What the open tool has over the map, and what to do when a handle of it is dragged. */
    internal var tool by mutableStateOf<ToolPicture?>(null)
    internal var onDrag: (index: Int, spot: Spot, isDone: Boolean) -> Unit = { _, _, _ -> }

    /** Takes a tap on a place, with the node there if any, before the map does; null while no tool wants it. */
    internal var onTool: ((spot: Spot, node: Int?) -> Unit)? = null

    /** The ground as the person wants it painted, null while they do not, and whether some of it could not be had. */
    internal var relief by mutableStateOf<ReliefLook?>(null)
    internal var isReliefMissing by mutableStateOf(false)

    /** The place that [show] marks. */
    internal var picked by mutableStateOf<LatLng?>(null)
        private set

    private fun look(map: MapLibreMap) {
        val bounds = map.projection.visibleRegion.latLngBounds
        val area = Area(bounds.latitudeSouth, bounds.longitudeWest, bounds.latitudeNorth, bounds.longitudeEast)
        view.value = area to map.cameraPosition.zoom
    }

    /** Shows the whole of [area], [padding] being the pixels to keep free at the left, top, right and bottom. */
    fun frame(area: Area, padding: IntArray) {
        val map = map ?: return
        // The margin fits the spots on the edges, and gives a single spot a size.
        val bounds = LatLngBounds.from(
            area.north + FRAME_MARGIN,
            area.east + FRAME_MARGIN,
            area.south - FRAME_MARGIN,
            area.west - FRAME_MARGIN,
        )
        val camera = map.getCameraForLatLngBounds(bounds, padding) ?: return
        stopFollowing(map)
        picked = null
        val zoom = camera.zoom.coerceAtMost(FRAME_MAX_ZOOM)
        map.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(camera).zoom(zoom).build()))
    }

    /** Moves to a place and marks it, until the map is framed or follows the phone again. */
    fun show(lat: Double, lon: Double) {
        val map = map ?: return
        stopFollowing(map)
        picked = LatLng(lat, lon)
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), FRAME_MAX_ZOOM))
    }

    private fun stopFollowing(map: MapLibreMap) {
        if (map.locationComponent.isLocationComponentActivated) map.locationComponent.cameraMode = CameraMode.NONE
    }

    /** Whether the map turns to the direction of travel, instead of keeping the north up. */
    internal var headingUp = false

    /** Goes back to following the phone, after the map was moved by hand or by [frame]. */
    fun follow() {
        val location = map?.locationComponent?.takeIf { it.isLocationComponentActivated } ?: return
        picked = null
        val mode = if (headingUp) CameraMode.TRACKING_GPS else CameraMode.TRACKING_GPS_NORTH
        location.setCameraMode(mode, 750L, FOLLOW_ZOOM, null, null, null)
    }
}

/**
 * The map with the coverage spots in [geoJson], everyone's under them, [privateAreas], and the phone's position once [locate] allows it. It moves in close
 * when [hasFix] says the GPS has found the phone. [showOwn] and [showPublic] are the layers the person wants to see, each as [look] tells.
 */
@Composable
fun CoverageMap(
    camera: MapCamera,
    geoJson: String?,
    privateAreas: List<PrivateArea>,
    dark: Boolean,
    headingUp: Boolean,
    locate: Boolean,
    hasFix: Boolean,
    showOwn: Boolean,
    showPublic: Boolean,
    look: MapLook,
    looks: LinkLooks,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = remember { MapView(context).apply { onCreate(null) } }
    var ready by remember { mutableStateOf<MapLibreMap?>(null) }
    var loaded by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, view) {
        // A new observer is brought up to the current state, so the view gets every event it missed.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                Lifecycle.Event.ON_DESTROY -> view.onDestroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(view) {
        view.getMapAsync { map ->
            // The orientation button takes its place.
            map.uiSettings.isCompassEnabled = false
            map.cameraPosition = CameraPosition.Builder().target(LatLng(-15.8, -47.9)).zoom(3.0).build()
            map.addOnMapClickListener { place ->
                val node = map.queryRenderedFeatures(map.projection.toScreenLocation(place), *NODE_LAYERS).firstOrNull()
                camera.onTool?.let { use ->
                    use(Spot(place.latitude, place.longitude), node?.getNumberProperty(NODE_NUM)?.toInt())
                    return@addOnMapClickListener true
                }
                node?.getNumberProperty(NODE_NUM)?.let { camera.onNode(it.toInt()) }
                node?.getNumberProperty(MARK_ID)?.let { camera.onMark(it.toInt()) }
                if (node == null) {
                    map.queryRenderedFeatures(map.projection.toScreenLocation(place), COVERAGE_SPOTS).firstOrNull()?.let { spot ->
                        camera.onPlace(spot.getNumberProperty("passes").toInt(), spot.getNumberProperty("signal").toFloat(), spot.getBooleanProperty("heard"), spot.getNumberProperty("noise")?.toFloat())
                    }
                }
                node != null
            }
            map.addOnMapLongClickListener { place ->
                val node = map.queryRenderedFeatures(map.projection.toScreenLocation(place), *NODE_LAYERS).firstNotNullOfOrNull { it.getNumberProperty(NODE_NUM) }
                node?.let { camera.onMenu(it.toInt()) }
                node != null
            }
            dragHandles(view, map, { camera.tool?.handles.orEmpty().map { it.second } }) { index, spot, isDone -> camera.onDrag(index, spot, isDone) }
            camera.map = map
            ready = map
        }
    }
    val palette = LocalPalette.current
    LaunchedEffect(ready, dark, palette) {
        val map = ready ?: return@LaunchedEffect
        // The style being replaced can no longer be drawn on.
        loaded = null
        map.setStyle(mapStyle(dark)) { style ->
            addCoverage(style)
            addMesh(style)
            addTools(style)
            loaded = map to style
        }
    }
    LaunchedEffect(loaded, looks) {
        val (_, style) = loaded ?: return@LaunchedEffect
        showLooks(style, looks)
    }
    LaunchedEffect(loaded, camera.radar) {
        val (_, style) = loaded ?: return@LaunchedEffect
        showRadar(style, camera.radar)
    }
    LaunchedEffect(loaded) {
        val (_, style) = loaded ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { showTraffic(style, camera) }
    }
    LaunchedEffect(loaded, geoJson, showOwn) {
        val (_, style) = loaded ?: return@LaunchedEffect
        style.getSourceAs<GeoJsonSource>(COVERAGE)?.setGeoJson(geoJson.takeIf { showOwn }.orNothing())
    }
    LaunchedEffect(loaded, camera.publicGeoJson, showPublic) {
        val (_, style) = loaded ?: return@LaunchedEffect
        camera.publicGeoJson.takeIf { showPublic }.orNothing().let { style.getSourceAs<GeoJsonSource>(PUBLIC)?.setGeoJson(it) }
    }
    val tiles = (context.applicationContext as AnalyzerApp).terrain
    val heights = remember { ReliefHeights() }
    LaunchedEffect(loaded, camera.relief) {
        val (map, style) = loaded ?: return@LaunchedEffect
        val relief = camera.relief ?: return@LaunchedEffect Unit.also { hidePicture(style, RELIEF) }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { showRelief(map, style, tiles, relief, heights) { camera.isReliefMissing = it } }
    }
    LaunchedEffect(loaded, camera.tool) {
        val (_, style) = loaded ?: return@LaunchedEffect
        showTool(context, style, camera.tool)
    }
    LaunchedEffect(loaded, look) {
        val (_, style) = loaded ?: return@LaunchedEffect
        showLook(style, look, palette)
    }
    LaunchedEffect(loaded, geoJson, showOwn, look) {
        val (map, style) = loaded ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { showHeat(map, style, ownHeat, geoJson.takeIf { showOwn && look == MapLook.HEAT }, palette) }
    }
    LaunchedEffect(loaded, camera.publicGeoJson, showPublic, look) {
        val (map, style) = loaded ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { showHeat(map, style, publicHeat, camera.publicGeoJson.takeIf { showPublic && look == MapLook.HEAT }, palette) }
    }
    LaunchedEffect(loaded, camera.mesh, camera.route) {
        val (_, style) = loaded ?: return@LaunchedEffect
        (camera.route?.mesh ?: camera.mesh)?.let { showMesh(style, it) }
        showRoute(style, camera.route)
    }
    val discovery by RecorderService.discovery.collectAsStateWithLifecycle()
    LaunchedEffect(loaded, camera.mesh, discovery) {
        val (_, style) = loaded ?: return@LaunchedEffect
        showFound(style, foundFeatures(discovery, camera.mesh?.places.orEmpty(), RecorderService.place.value))
    }
    LaunchedEffect(loaded, camera.picked) {
        val (_, style) = loaded ?: return@LaunchedEffect
        val places = camera.picked?.let { Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)) }
        style.getSourceAs<GeoJsonSource>(PICKED)?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(places)))
    }
    LaunchedEffect(loaded, privateAreas) {
        val (_, style) = loaded ?: return@LaunchedEffect
        val circles = privateAreas.map { area ->
            Feature.fromGeometry(Polygon.fromLngLats(listOf(area.outline().map { (lat, lon) -> Point.fromLngLat(lon, lat) })))
        }
        style.getSourceAs<GeoJsonSource>(PRIVATE)?.setGeoJson(FeatureCollection.fromFeatures(circles))
    }
    LaunchedEffect(loaded, locate) {
        val (map, style) = loaded ?: return@LaunchedEffect
        if (locate) showPosition(context, map, style, camera)
    }
    LaunchedEffect(ready, headingUp) {
        val map = ready ?: return@LaunchedEffect
        // With the north up, turning the map by hand would leave it otherwise.
        map.uiSettings.isRotateGesturesEnabled = headingUp
        if (camera.headingUp == headingUp) return@LaunchedEffect
        camera.headingUp = headingUp
        if (!headingUp) map.moveCamera(CameraUpdateFactory.bearingTo(0.0))
        camera.follow()
    }
    LaunchedEffect(loaded, locate, hasFix) {
        val (map, _) = loaded ?: return@LaunchedEffect
        // Following ignores its zoom when it starts before the first fix.
        if (locate && hasFix && map.cameraPosition.zoom < FAR_ZOOM) map.locationComponent.zoomWhileTracking(FOLLOW_ZOOM)
    }
    AndroidView(factory = { view }, modifier = modifier)
}

private fun CircleLayer.asHeard(opacity: Float) =
    withFilter(Expression.eq(Expression.get("heard"), Expression.literal(true))).withProperties(
        PropertyFactory.circleColor(Color.WHITE),
        PropertyFactory.circleRadius(HEARD_RADIUS_PX),
        PropertyFactory.circleOpacity(opacity),
        PropertyFactory.circleStrokeColor(Color.BLACK),
        PropertyFactory.circleStrokeWidth(1.5f),
        PropertyFactory.circleStrokeOpacity(opacity),
    )

/** What the colours of the points tell; the heat has its own pictures. */
private fun showLook(style: Style, look: MapLook, palette: Palette) {
    val quality = Expression.match(
        Expression.toNumber(Expression.get("quality")),
        Expression.color(palette.of(Quality.WEAK).toArgb()),
        Expression.stop(Quality.FAIR.ordinal, Expression.color(palette.of(Quality.FAIR).toArgb())),
        Expression.stop(Quality.STRONG.ordinal, Expression.color(palette.of(Quality.STRONG).toArgb())),
    )
    val noise = Expression.step(
        Expression.toNumber(Expression.get("noise")),
        Expression.color(palette.of(Noise.QUIET).toArgb()),
        Expression.stop(NOISE_MODERATE_DBM, Expression.color(palette.of(Noise.MODERATE).toArgb())),
        Expression.stop(NOISE_LOUD_DBM, Expression.color(palette.of(Noise.LOUD).toArgb())),
    )
    for ((id, opacity) in listOf(PUBLIC_SPOTS to 0.55f, COVERAGE_SPOTS to 0.9f)) {
        val layer = style.getLayerAs<CircleLayer>(id) ?: continue
        // The best signal is drawn last, or the loudest noise.
        layer.setProperties(
            PropertyFactory.circleOpacity(if (look == MapLook.HEAT) CLEAR else opacity),
            PropertyFactory.circleColor(if (look == MapLook.NOISE) noise else quality),
            PropertyFactory.circleSortKey(Expression.toNumber(Expression.get(if (look == MapLook.NOISE) "noise" else "quality"))),
        )
        layer.setFilter(if (look == MapLook.NOISE) Expression.has("noise") else Expression.literal(true))
    }
}

private fun addCoverage(style: Style) {
    // Areas of about 110 m, larger when zoomed out so that there are never too many.
    val publicRadius = Expression.interpolate(
        Expression.exponential(2f),
        Expression.zoom(),
        Expression.stop(13f, PUBLIC_MIN_PX),
        Expression.stop(22f, PUBLIC_MIN_PX * (1 shl 9)),
    )
    // Grows with the map from a dot that stays visible when zoomed out.
    val ownRadius = Expression.interpolate(
        Expression.exponential(2f),
        Expression.zoom(),
        Expression.stop(12f, SPOT_MIN_PX),
        Expression.stop(22f, Expression.product(Expression.get("stretch"), Expression.literal(SPOT_RADIUS_M * PX_PER_M_AT_22))),
    )
    style.addSource(GeoJsonSource(PUBLIC))
    style.addSource(GeoJsonSource(COVERAGE))
    style.addLayer(pictureLayer(RELIEF, 1f))
    style.addLayer(CircleLayer(PUBLIC_SPOTS, PUBLIC).withProperties(PropertyFactory.circleRadius(publicRadius)))
    style.addLayer(CircleLayer(COVERAGE_SPOTS, COVERAGE).withProperties(PropertyFactory.circleRadius(ownRadius)))
    for (heat in listOf(publicHeat, ownHeat)) style.addLayer(pictureLayer(heat.id, heat.opacity))
    // Where the network heard someone's radio too, and this phone's.
    style.addLayer(CircleLayer("public-heard-spots", PUBLIC).asHeard(0.6f))
    style.addLayer(CircleLayer("heard-spots", COVERAGE).asHeard(1f))
    style.addSource(GeoJsonSource(PRIVATE))
    style.addLayer(
        FillLayer("private-areas", PRIVATE).withProperties(
            PropertyFactory.fillColor(PRIVATE_COLOR),
            PropertyFactory.fillOpacity(0.25f),
        ),
    )
    style.addLayer(
        LineLayer("private-edges", PRIVATE).withProperties(
            PropertyFactory.lineColor(PRIVATE_COLOR),
            PropertyFactory.lineWidth(2f),
            PropertyFactory.lineDasharray(arrayOf(2f, 2f)),
        ),
    )
    style.addSource(GeoJsonSource(PICKED))
    style.addLayer(
        CircleLayer("picked-place", PICKED).withProperties(
            PropertyFactory.circleOpacity(0f),
            PropertyFactory.circleRadius(PICKED_RADIUS_PX),
            PropertyFactory.circleStrokeColor(PICKED_COLOR),
            PropertyFactory.circleStrokeWidth(4f),
        ),
    )
}

@SuppressLint("MissingPermission") // Called only once location is granted.
private fun showPosition(context: Context, map: MapLibreMap, style: Style, camera: MapCamera) {
    // After a change of style, the position keeps being shown as it was.
    if (map.locationComponent.isLocationComponentActivated) return
    val engine = TravelEngine(LocationEngineDefault.getDefaultLocationEngine(context))
    map.locationComponent.apply {
        activateLocationComponent(LocationComponentActivationOptions.builder(context, style).locationEngine(engine).build())
        isLocationComponentEnabled = true
    }
    camera.follow()
}
