package com.pt2vhf.meshanalyzer

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.BLUETOOTH_SCAN
import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Color.TRANSPARENT
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import com.pt2vhf.meshanalyzer.core.Area
import com.pt2vhf.meshanalyzer.core.CoverageGrid
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Spot
import com.pt2vhf.meshanalyzer.core.isNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CHECK_AGAIN_MS = 12 * 60 * 60_000L
private const val CHECK_RETRY_MS = 60_000L
private const val SEEN_MS = 5_000L

internal val colors = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = Color(0xFF052E16),
    onPrimaryContainer = Color(0xFF052E16),
    secondaryContainer = Color(0xFF14532D),
    onSecondaryContainer = Color(0xFFDCFCE7),
    background = Color(0xFF0B1220),
    surface = Color(0xFF0B1220),
)

private val required = buildList {
    add(ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT >= 31) {
        add(BLUETOOTH_SCAN)
        add(BLUETOOTH_CONNECT)
    }
}

private val requested = buildList {
    addAll(required)
    add(ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= 33) add(POST_NOTIFICATIONS)
}

private fun Context.has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PERMISSION_GRANTED

class MainActivity : ComponentActivity() {
    private val asked = MutableStateFlow<Talk?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.talk()?.let { asked.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as AnalyzerApp
        if (savedInstanceState == null) asked.value = intent.talk()
        if (savedInstanceState == null && app.settings.share.value) UploadWorker.schedule(app, restart = true)
        // Android may have closed the screen of a recording that goes on; coming back to it is not a start.
        val starting = !RecorderService.state.value.running
        setContent {
            // A notice of a message was tapped.
            val asked by asked.collectAsStateWithLifecycle()
            var splash by rememberSaveable { mutableStateOf(starting) }
            val darkMap = isMapDark(app.settings)
            LaunchedEffect(splash, darkMap) {
                // The map is as dark as the person chose, and the opening screen and the panel dark, whatever the phone's theme.
                enableEdgeToEdge(
                    if (splash || darkMap) SystemBarStyle.dark(TRANSPARENT) else SystemBarStyle.light(TRANSPARENT, TRANSPARENT),
                    SystemBarStyle.dark(TRANSPARENT),
                )
            }
            val colorBlind by app.settings.colorBlind.on.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalPalette provides if (colorBlind) Palette.COLOR_BLIND else Palette.USUAL) {
                MaterialTheme(colorScheme = colors) {
                    Surface(Modifier.fillMaxSize().then(if (splash) Modifier.clearAndSetSemantics {} else Modifier)) {
                        // Already there under the opening screen, so that the radio and the map are ready sooner.
                        MainScreen(app, covered = splash, asked, { this.asked.value = null }, ::setShare, ::quit)
                    }
                    if (splash) Splash(onEnd = { splash = false })
                }
            }
        }
    }

    private fun setShare(on: Boolean) {
        val app = application as AnalyzerApp
        app.settings.setShare(on)
        // Turning sharing off also withdraws what has not been sent yet.
        if (!on) lifecycleScope.launch(Dispatchers.IO) { app.store.unqueue() }
    }

    /** Without this, the recording would go on in the background and the app would stay in the recent ones. */
    private fun quit() {
        RecorderService.stop(this)
        finishAndRemoveTask()
    }
}

/** What the person accepts before the first use, in this order. Google Play wants the location one on its own. The ones after it are only for who accepted an older one. */
private enum class Notice { RADIO, ACTIVE, LOCATION, BEACON, HEARD, HEAT }

/** What is still to be told to, or asked of, who has used an older version. */
private fun Settings.nextNotice(): Notice? = when {
    // Who used the app before the test signals were usual has not been asked about them.
    !activeAnswered -> Notice.ACTIVE
    asksBeacon -> Notice.BEACON
    asksShareHeard -> Notice.HEARD
    !heatTold.on.value -> Notice.HEAT
    else -> null
}

private enum class Tab(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    MAP(R.string.map, R.drawable.ic_map),
    NODES(R.string.nodes, R.drawable.ic_nodes),
    MESSAGES(R.string.messages, R.drawable.ic_message),
    TRAFFIC(R.string.traffic, R.drawable.ic_traffic),
}

/** What to open once the permissions are granted. */
private enum class Next { RADIOS, RECORD }

@Composable
private fun isMapDark(settings: Settings): Boolean {
    val theme by settings.mapTheme.value.collectAsStateWithLifecycle()
    return if (theme == MapTheme.AUTO) isSystemInDarkTheme() else theme == MapTheme.DARK
}

@Composable
private fun MainScreen(
    app: AnalyzerApp,
    covered: Boolean,
    asked: Talk?,
    onAnswered: () -> Unit,
    setShare: (Boolean) -> Unit,
    quit: () -> Unit,
) {
    val context = LocalContext.current
    val recorder by RecorderService.state.collectAsStateWithLifecycle()
    val radio by app.settings.radio.collectAsStateWithLifecycle()
    val knownRadios by app.settings.knownRadios.collectAsStateWithLifecycle()
    val accepted by app.settings.accepted.collectAsStateWithLifecycle()
    val coverage by remember { coverage(app.store) }.collectAsStateWithLifecycle(Coverage())

    var next by rememberSaveable { mutableStateOf(Next.RADIOS) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var notice by rememberSaveable { 
        mutableStateOf(if (app.settings.accepted.value) app.settings.nextNotice() else Notice.RADIO)
    }
    var latest by rememberSaveable { mutableStateOf<Latest?>(null) }
    var checkedAt by rememberSaveable { mutableStateOf<Long?>(null) }
    var newer by rememberSaveable { mutableStateOf<String?>(null) }
    var configuring by rememberSaveable { mutableStateOf(false) }
    // Where the settings open; null is the list of pages.
    var settingsPage by rememberSaveable { mutableStateOf<Page?>(null) }
    var insight by rememberSaveable { mutableStateOf<Insight?>(null) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var quitting by rememberSaveable { mutableStateOf(false) }
    var autoStarted by rememberSaveable { mutableStateOf(false) }
    var located by remember { mutableStateOf(context.has(ACCESS_FINE_LOCATION)) }

    var tab by rememberSaveable { mutableStateOf(Tab.MAP) }
    var talk by rememberSaveable(stateSaver = TalkSaver) { mutableStateOf<Talk?>(null) }
    var node by rememberSaveable { mutableStateOf<Int?>(null) }
    var menu by rememberSaveable { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    // The nodes picked in the table, while they are being picked.
    var picked by rememberSaveable { mutableStateOf<List<Int>?>(null) }
    var layers by rememberSaveable { mutableStateOf(false) }
    var connecting by rememberSaveable { mutableStateOf(false) }
    var mark by rememberSaveable { mutableStateOf<Int?>(null) }
    // The question whose window is open.
    var answer by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        var before = RecorderService.questions.asked.value
        RecorderService.questions.asked.collect { now ->
            now.entries.find { (key, question) -> question.opens(before[key]) }?.let { answer = it.value.id }
            before = now
        }
    }
    LaunchedEffect(asked) {
        if (asked == null) return@LaunchedEffect
        tab = Tab.MESSAGES
        talk = asked
        onAnswered()
    }

    fun proceed(to: Next) = when {
        to == Next.RADIOS -> choosing = true
        else -> RecorderService.start(context)
    }

    val permissions = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        located = context.has(ACCESS_FINE_LOCATION)
        if (required.all(context::has)) proceed(next) else denied = true
    }

    fun request(to: Next) {
        next = to
        if (!app.settings.accepted.value) {
            notice = Notice.RADIO
            return
        }
        if (required.all(context::has)) proceed(to) else permissions.launch(requested.toTypedArray())
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        if (autoStarted) return@LaunchedEffect
        val ready = accepted && required.all(context::has) && context.radiosToUse(app.settings).isNotEmpty()
        // Android lets a recording that uses the location start only while the app is on screen.
        lifecycle.withResumed { if (ready && !recorder.running) RecorderService.start(context) }
        autoStarted = true
    }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { app.dropOld() } }
    val cabled = remember { HashMap<String, Long>() }
    LaunchedEffect(accepted) {
        if (!accepted) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            context.watchCable(cabled) { plugged ->
                val current = app.settings.radio.value
                if (plugged.address == current?.address && RecorderService.state.value.running) return@watchCable
                choosing = false
                app.settings.setRadio(plugged)
                request(Next.RECORD)
            }
        }
    }
    LaunchedEffect(Unit) {
        // A recording can keep the app open for days, so opening counts every time it comes back to the screen.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (checkedAt?.let { SystemClock.elapsedRealtime() - it < CHECK_AGAIN_MS } == true) return@repeatOnLifecycle
            // Without internet it asks again, less and less often, until it gets an answer.
            var wait = CHECK_RETRY_MS
            var found = latestVersion()
            while (found == null) {
                delay(wait)
                wait = (wait * 2).coerceAtMost(CHECK_AGAIN_MS)
                found = latestVersion()
            }
            checkedAt = SystemClock.elapsedRealtime()
            latest = found
            newer = found.newer
        }
    }
    val darkMap = isMapDark(app.settings)
    val headingUp by app.settings.headingUp.on.collectAsStateWithLifecycle()
    val screenOn by app.settings.screenOn.on.collectAsStateWithLifecycle()
    val window = LocalView.current
    DisposableEffect(screenOn && recorder.running) {
        window.keepScreenOn = screenOn && recorder.running
        onDispose { window.keepScreenOn = false }
    }
    val privateAreas by app.settings.privateAreas.collectAsStateWithLifecycle()
    val camera = remember { MapCamera() }
    // The place on screen is often where the phone is, so nothing is asked before the notice is accepted.
    LaunchedEffect(accepted) {
        if (accepted) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { showPublicCoverage(camera) }
    }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing
    BackHandler {
        when {
            tab == Tab.MESSAGES && talk != null -> talk = null
            tab == Tab.NODES && picked != null -> picked = null
            tab != Tab.MAP -> tab = Tab.MAP
            app.tools.isOpen -> app.tools.close()
            else -> quitting = true
        }
    }
    fun frame(area: Area) = with(density) {
        val edge = 32.dp.roundToPx()
        // Room for the buttons, so that they cover no node, and for what is said of a route.
        val side = 72.dp.roundToPx()
        val under = if (camera.route == null) edge else 120.dp.roundToPx()
        camera.frame(area, intArrayOf(insets.getLeft(density, direction) + side, insets.getTop(density) + edge, insets.getRight(density, direction) + side, under))
    }
    val palette = LocalPalette.current
    var routeNames by remember { mutableStateOf(emptyMap<Int, NodeFacts>()) }
    fun showRoute(found: FoundRoute) {
        node = null
        tab = Tab.MAP
        scope.launch {
            routeNames = withContext(Dispatchers.IO) { app.mesh.nodes().associateBy { it.num } }
            val spreadFactor = RecorderService.mesh.value.spreadFactor
            camera.route = context.routePicture(found, routeNames, app.settings.ownNode.value, RecorderService.place.value, spreadFactor, palette, System.currentTimeMillis())
            camera.route?.mesh?.area?.let(::frame)
        }
    }
    val coverageOnly by app.settings.coverageOnly.on.collectAsStateWithLifecycle()
    val showOwn by app.settings.showCoverage.on.collectAsStateWithLifecycle()
    val look by app.settings.mapLook.value.collectAsStateWithLifecycle()
    val showRelief by app.settings.showRelief.on.collectAsStateWithLifecycle()
    val reliefCut by app.settings.reliefCut.value.collectAsStateWithLifecycle()
    val reliefOpacity by app.settings.reliefOpacity.value.collectAsStateWithLifecycle()
    val reliefColor by app.settings.reliefColor.value.collectAsStateWithLifecycle()
    val showPublic by app.settings.showPublic.on.collectAsStateWithLifecycle()
    val radioLinks by app.settings.radioLinks.value.collectAsStateWithLifecycle()
    val mqttLinks by app.settings.mqttLinks.value.collectAsStateWithLifecycle()
    val tools = app.tools
    var choosingTool by rememberSaveable { mutableStateOf(false) }
    val phoneName = stringResource(R.string.link_phone)
    // From a place to this radio, or to this phone while the radio has none; when neither is known, the person says to where.
    fun analyzeFrom(end: LinkEnd) = scope.launch {
        val ownRadio = withContext(Dispatchers.IO) { app.mesh.nodes().find { it.num == app.settings.ownNode.value } }?.end
        val phone = RecorderService.place.value?.let { LinkEnd(Spot(it.lat, it.lon), phoneName) }
        val here = ownRadio?.takeIf { it.node != end.node } ?: phone
        tab = Tab.MAP
        camera.route = null
        tools.openLink(here, end, usualSetup())
        val spots = listOfNotNull(here, end).map { it.spot }
        if (spots.size == 2) frame(Area(spots.minOf { it.lat }, spots.minOf { it.lon }, spots.maxOf { it.lat }, spots.maxOf { it.lon })) else camera.show(end.spot.lat, end.spot.lon)
    }
    SideEffect {
        camera.tool = tools.picture(palette)
        camera.relief = if (showRelief) ReliefLook(reliefCut, reliefOpacity, reliefColor) else null
        camera.onDrag = tools::drag
        camera.onTool = if (!tools.takesTaps) null else { spot, num ->
            scope.launch { tools.tap(spot, num?.let { withContext(Dispatchers.IO) { app.mesh.nodes().find { node -> node.num == it } } }?.end) }
        }
    }
    camera.onNode = { node = it }
    camera.onMark = { mark = it }
    camera.onMenu = { menu = it }
    camera.onPlace = { passes, signal, heardBack, noise -> Toast.makeText(context, context.placeText(passes, signal, heardBack, noise), Toast.LENGTH_LONG).show() }
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { keepRadar(app.settings, camera) } }
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { context.showNetwork(app, camera) } }
    val ownNode by app.settings.ownNode.collectAsStateWithLifecycle()
    val discovery by RecorderService.discovery.collectAsStateWithLifecycle()
    val unread by remember(ownNode) { app.mesh.watch { ownNode?.let { conversations(it).sumOf(Conversation::unread) } ?: 0 } }.collectAsStateWithLifecycle(0)

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            // The map stays under the other tabs, so that it does not load again.
            Box(Modifier.fillMaxSize().then(if (tab == Tab.MAP) Modifier else Modifier.clearAndSetSemantics {})) {
                CoverageMap(
                    camera, coverage.geoJson, privateAreas, darkMap, headingUp, located, recorder.hasFix, showOwn, showPublic, look,
                    LinkLooks(radioLinks, mqttLinks), Modifier.fillMaxSize(),
                )
                Column(
                    Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MapButton(R.drawable.ic_settings, R.string.settings) { configuring = true }
                    (camera.route?.mesh ?: camera.mesh)?.area?.let { area -> MapButton(R.drawable.ic_frame, R.string.frame) { frame(area) } }
                    if (recorder.hasFix) MapButton(R.drawable.ic_my_location, R.string.my_location) { camera.follow() }
                    DiscoverButton(discovery)
                }
                Column(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        MapButton(R.drawable.ic_radio, R.string.connection) { connecting = true }
                        val status = statusText(recorder, coverageOnly)
                        Box(
                            Modifier.align(Alignment.TopEnd).size(14.dp).background(recorder.color, CircleShape)
                                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape).semantics { contentDescription = status },
                        )
                    }
                    MapButton(R.drawable.ic_layers, R.string.layers) { layers = true }
                    MapButton(R.drawable.ic_tools, R.string.tools) { choosingTool = true }
                    MapButton(
                        if (headingUp) R.drawable.ic_heading_up else R.drawable.ic_north_up,
                        if (headingUp) R.string.turn_north_up else R.string.turn_heading_up,
                    ) {
                        app.settings.headingUp.set(!headingUp)
                        val now = if (headingUp) R.string.now_north_up else R.string.now_heading_up
                        Toast.makeText(context, now, Toast.LENGTH_SHORT).show()
                    }
                }
                var leftToStop by rememberSaveable { mutableStateOf(false) }
                LifecycleResumeEffect(Unit) {
                    // Back from stopping the official app, there is nothing else to do but connect.
                    if (leftToStop && RecorderService.state.value.phase != Phase.CONNECTED) RecorderService.start(context)
                    leftToStop = false
                    onPauseOrDispose { }
                }
                var hidden by rememberSaveable { mutableStateOf<Phase?>(null) }
                LaunchedEffect(recorder.phase) { if (recorder.phase != hidden) hidden = null }
                if (tools.isOpen) ToolPanel(app, tools, camera, { camera.show(it.lat, it.lon) }, { analyzeFrom(it) }, Modifier.align(Alignment.BottomCenter).padding(12.dp))
                camera.route?.takeIf { !tools.isOpen && (!recorder.needsPerson || recorder.phase == hidden) }?.let {
                    RouteNote(it, routeNames, { camera.route = null }, Modifier.align(Alignment.BottomCenter).padding(12.dp))
                }
                discovery?.takeIf { !tools.isOpen && camera.route == null && (!recorder.needsPerson || recorder.phase == hidden) }?.let { search ->
                    DiscoveryNote(app, search, { node = it }, RecorderService::endSearch, Modifier.align(Alignment.BottomCenter).padding(12.dp))
                }
                if (!tools.isOpen && camera.route == null && discovery == null && (!recorder.needsPerson || recorder.phase == hidden)) {
                    // Above what the map has to say of its makers.
                    Column(
                        Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 32.dp),
                        Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
                    ) {
                        if (camera.relief != null) ReliefBar(app.settings, camera.isReliefMissing)
                        MapNote(app, camera, hasLegend = showOwn || showPublic, Modifier)
                    }
                }
                if (!tools.isOpen && recorder.needsPerson && recorder.phase != hidden) {
                    Surface(
                        Modifier.align(Alignment.BottomCenter).padding(12.dp),
                        RoundedCornerShape(12.dp),
                        MaterialTheme.colorScheme.surface,
                        tonalElevation = 6.dp,
                    ) {
                        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(statusText(recorder, coverageOnly), style = MaterialTheme.typography.bodySmall)
                                if (recorder.phase == Phase.IN_USE || recorder.phase == Phase.FAILED) OfficialAppButton { leftToStop = true }
                            }
                            TextButton(onClick = { hidden = recorder.phase }) { Text(stringResource(R.string.close)) }
                        }
                    }
                }
            }
            if (tab != Tab.MAP) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.statusBarsPadding()) {
                        when (tab) {
                            Tab.MAP -> Unit
                            Tab.NODES -> NodesScreen(app, picked?.toSet(), { picked = it?.toList() }, { configuring = true }, { menu = it }) { node = it }
                            Tab.MESSAGES -> MessagesScreen(
                                app,
                                talk,
                                onOpen = { talk = it },
                                onSettings = { configuring = true },
                                onChannels = {
                                    settingsPage = Page.DEVICE
                                    configuring = true
                                },
                                onMenu = { menu = it },
                                onNode = { node = it },
                            )
                            Tab.TRAFFIC -> TrafficScreen(app) { configuring = true }
                        }
                    }
                }
            }
        }
        // In a conversation the keyboard needs the room.
        if (tab != Tab.MESSAGES || talk == null) NavigationBar {
            for (each in Tab.entries) {
                NavigationBarItem(
                    selected = tab == each,
                    onClick = { tab = each },
                    icon = {
                        BadgedBox(badge = { if (each == Tab.MESSAGES && unread > 0) Badge { Text(unread.toString()) } }) {
                            Icon(painterResource(each.icon), contentDescription = null)
                        }
                    },
                    label = { Text(stringResource(each.label)) },
                )
            }
        }
    }

    menu?.let { num ->
        NodeMenu(
            app,
            num,
            onShow = { lat, lon ->
                menu = null
                tab = Tab.MAP
                camera.show(lat, lon)
            },
            onWrite = {
                menu = null
                talk = Talk.Private(num)
                tab = Tab.MESSAGES
            },
            onDetails = {
                menu = null
                node = num
            },
            onPick = {
                menu = null
                picked = picked.orEmpty() + num
                tab = Tab.NODES
            },
            onDismiss = { menu = null },
        )
    }
    node?.let { num ->
        NodeDialog(
            app,
            num,
            onShow = { lat, lon ->
                node = null
                tab = Tab.MAP
                camera.show(lat, lon)
            },
            onWrite = {
                node = null
                talk = Talk.Private(num)
                tab = Tab.MESSAGES
            },
            onRoute = ::showRoute,
            onAnalyze = {
                node = null
                analyzeFrom(it)
            },
            onDismiss = { node = null },
        )
    }
    val asks by RecorderService.questions.asked.collectAsStateWithLifecycle()
    asks.values.find { it.id == answer }?.let { question ->
        val names by produceState(emptyMap<Int, NodeFacts>(), question.outcome) { value = withContext(Dispatchers.IO) { app.mesh.nodes().associateBy { it.num } } }
        AnswerDialog(
            question,
            names,
            onRoute = {
                answer = null
                showRoute(it)
            },
            onDismiss = { answer = null },
        )
    }
    if (choosingTool) {
        ToolsDialog(
            app.settings,
            onLink = {
                camera.route = null
                tools.openLink(null, null, usualSetup())
            },
            onPlaces = {
                camera.route = null
                tools.openArea()
            },
        ) { choosingTool = false }
    }
    if (layers) LayersDialog(app.settings, camera.mesh?.counts ?: MapCounts()) { layers = false }
    mark?.let { MarkDialog(app, it) { mark = null } }
    if (connecting) {
        ConnectionDialog(
            recorder,
            coverageOnly,
            coverage.counts,
            look,
            radio,
            onStart = { request(Next.RECORD) },
            onStop = {
                RecorderService.stop(context)
                RecorderService.tellWaiting(context)
            },
            onChoose = {
                connecting = false
                request(Next.RADIOS)
            },
            onNodes = {
                connecting = false
                tab = Tab.NODES
            },
            onInsight = {
                connecting = false
                insight = it
            },
            onDismiss = { connecting = false },
        )
    }

    if (choosing) {
        RadioDialog(
            known = remember(knownRadios) { knownRadios.map { it.address }.toSet() },
            onPick = {
                app.settings.setRadio(it)
                // Choosing a radio by hand reads its settings again, in case they changed while the app was closed. That
                // needs the radio to itself, so one in use goes on with the settings already known.
                if (it.isUsb || !context.isRadioInUse(it.address)) app.settings.setLogSetup(it.address, null)
                choosing = false
                request(Next.RECORD)
            },
            onDismiss = { choosing = false },
        )
    }
    when (notice.takeIf { !covered }) {
        Notice.RADIO -> NoticeDialog(
            R.string.radio_notice_title,
            R.string.radio_notice_text,
            R.string.go_on,
            onAccept = { notice = if (app.settings.activeAnswered) Notice.LOCATION else Notice.ACTIVE },
            onDismiss = { notice = null },
        )

        // Closing it without an answer asks again the next time.
        Notice.ACTIVE -> {
            val answer = { on: Boolean ->
                // One question about everything that the radio transmits by itself.
                app.settings.active.set(on)
                app.settings.beacon.set(on)
                notice = if (accepted) app.settings.nextNotice() else Notice.LOCATION
            }
            NoticeDialog(
                R.string.active_notice_title,
                R.string.active_notice_text,
                R.string.active_accept_best,
                onAccept = { answer(true) },
                onDismiss = { notice = null },
                onRefuse = { answer(false) },
            )
        }

        // Android's own location question comes right after this one.
        Notice.LOCATION -> NoticeDialog(
            R.string.location_notice_title,
            R.string.location_notice_text,
            R.string.accept_best,
            onAccept = {
                notice = null
                app.settings.accept()
                request(if (radio == null) Next.RADIOS else Next.RECORD)
            },
            onDismiss = { notice = null },
        )

        Notice.BEACON -> {
            val answer = { on: Boolean ->
                app.settings.beacon.set(on)
                notice = app.settings.nextNotice()
            }
            NoticeDialog(
                R.string.beacon_notice_title,
                R.string.beacon_notice_text,
                R.string.active_accept_best,
                onAccept = { answer(true) },
                onDismiss = { notice = null },
                onRefuse = { answer(false) },
            )
        }

        Notice.HEARD -> {
            val answer = { on: Boolean ->
                app.settings.shareHeard.set(on)
                notice = app.settings.nextNotice()
            }
            NoticeDialog(
                R.string.heard_notice_title,
                R.string.heard_notice_text,
                R.string.accept,
                onAccept = { answer(true) },
                onDismiss = { notice = null },
                onRefuse = { answer(false) },
            )
        }

        // There is nothing to choose, so closing it in any way is having read it.
        Notice.HEAT -> {
            val read = {
                app.settings.heatTold.set(true)
                notice = app.settings.nextNotice()
            }
            AlertDialog(
                onDismissRequest = read,
                title = { Text(stringResource(R.string.heat_notice_title)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                        Legend()
                        Text(stringResource(R.string.heat_notice_text))
                    }
                },
                confirmButton = { TextButton(onClick = read) { Text(stringResource(R.string.got_it)) } },
            )
        }

        null -> Unit
    }
    when (insight) {
        Insight.SIGNAL -> SignalDialog(app.store) { insight = null }
        Insight.STATS -> StatsDialog(app.store) { insight = null }
        Insight.HISTORY -> HistoryDialog(
            app.store,
            onShow = {
                insight = null
                camera.show(it.lat, it.lon)
            },
            onDismiss = { insight = null },
        )
        null -> Unit
    }
    if (configuring) {
        SettingsScreen(
            app,
            camera,
            RadioChoices(
                known = knownRadios,
                chosen = radio,
                connected = radio?.takeIf { recorder.phase == Phase.CONNECTED },
                canSearch = accepted && required.all(context::has),
                canForget = {
                    // Until one connects, the recording may still try any of them.
                    !recorder.running || recorder.phase == Phase.CONNECTED && it.address != radio?.address
                },
                onUse = {
                    configuring = false
                    if (!recorder.running || it.address != radio?.address) {
                        app.settings.setRadio(it)
                        request(Next.RECORD)
                    }
                },
                onForget = { app.settings.forgetRadio(it.address) },
                onAllow = {
                    configuring = false
                    request(Next.RADIOS)
                },
            ),
            setShare,
            latest,
            settingsPage,
        ) {
            configuring = false
            settingsPage = null
        }
    }
    newer?.takeIf { accepted && !covered }?.let { version ->
        val fromPlay = remember { context.isFromPlay() }
        AlertDialog(
            onDismissRequest = { newer = null },
            title = { Text(stringResource(R.string.update_title)) },
            text = {
                val how = stringResource(if (fromPlay) R.string.update_play else R.string.update_by_hand)
                Text(stringResource(R.string.update_text, version, BuildConfig.VERSION_NAME) + "\n\n" + how)
            },
            confirmButton = {
                // Google Play cannot install over a copy with another signature, so there is nothing to open for it.
                TextButton(onClick = {
                    newer = null
                    if (fromPlay) context.openPlay()
                }) { Text(stringResource(if (fromPlay) R.string.update_open else R.string.close)) }
            },
            dismissButton = if (fromPlay) {
                { TextButton(onClick = { newer = null }) { Text(stringResource(R.string.not_now)) } }
            } else {
                null
            },
        )
    }
    if (quitting) {
        AlertDialog(
            onDismissRequest = { quitting = false },
            title = { Text(stringResource(R.string.quit_title)) },
            text = {
                val waiting by remember(ownNode) { app.mesh.watch { ownNode?.let(::countWaiting) ?: 0 } }.collectAsStateWithLifecycle(0)
                val said = stringResource(if (recorder.running) R.string.quit_recording else R.string.quit_text)
                Text(if (waiting == 0) said else said + "\n\n" + pluralStringResource(R.plurals.left_waiting, waiting, waiting))
            },
            confirmButton = { TextButton(onClick = quit) { Text(stringResource(R.string.quit)) } },
            dismissButton = { TextButton(onClick = { quitting = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (denied) {
        AlertDialog(
            onDismissRequest = { denied = false },
            text = { Text(stringResource(R.string.permissions_needed)) },
            confirmButton = {
                TextButton(onClick = {
                    denied = false
                    val uri = Uri.fromParts("package", context.packageName, null)
                    context.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                }) { Text(stringResource(R.string.open_settings)) }
            },
            dismissButton = { TextButton(onClick = { denied = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun MapButton(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp),
        colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.surface, Color.White),
    ) {
        Icon(painterResource(icon), stringResource(label))
    }
}

private fun Context.placeText(passes: Int, signal: Float, heardBack: Boolean, noise: Float?) = listOfNotNull(
    resources.getQuantityString(
        R.plurals.place_passes, passes, passes,
        getString(if (signal >= 0.8f) R.string.place_strong else if (signal >= 0.5f) R.string.place_fair else R.string.place_weak),
    ),
    if (heardBack) getString(R.string.place_heard) else null,
    noise?.let { getString(R.string.place_noise, it) },
).joinToString(" ")

/** What the colours mean, and the latest packet heard while the map shows the traffic. */
@Composable
private fun MapNote(app: AnalyzerApp, camera: MapCamera, hasLegend: Boolean, modifier: Modifier) {
    val look by app.settings.mapLook.value.collectAsStateWithLifecycle()
    var seen by remember { mutableStateOf<String?>(null) }
    val isShown = camera.traffic != null
    val context = LocalContext.current
    LaunchedEffect(isShown) {
        seen = null
        if (!isShown) return@LaunchedEffect
        var unplaced = 0
        RecorderService.traffic.collectLatest { passing ->
            // MeshCore seals most of its packets, and then nobody knows whose they are.
            if (!passing.packet.from.isNode()) return@collectLatest
            val isPlaced = camera.mesh?.places?.containsKey(passing.packet.from) == true
            if (!isPlaced) unplaced++
            val names = withContext(Dispatchers.IO) { app.mesh.nodes().associateBy { it.num } }
            seen = context.seenText(passing.packet, names, unplaced.takeIf { !isPlaced })
            delay(SEEN_MS)
            seen = null
        }
    }
    if (!hasLegend && seen == null) return
    Surface(modifier, RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            seen?.let { Text(it, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (hasLegend) Legend(look)
        }
    }
}

@Composable
private fun NoticeDialog(
    @StringRes title: Int,
    @StringRes text: Int,
    @StringRes accept: Int,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
    onRefuse: () -> Unit = onDismiss,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(text), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onAccept) { Text(stringResource(accept)) } },
        dismissButton = { TextButton(onClick = onRefuse) { Text(stringResource(R.string.not_now)) } },
    )
}

private class Coverage(val geoJson: String? = null, val area: Area? = null, val counts: Counts = Counts())

/** The stored coverage, refreshed at most once a second while it changes. */
private fun coverage(store: SampleStore) = flow {
    val grid = CoverageGrid()
    var last = 0L
    store.version.collect {
        last = store.addTo(grid, last)
        emit(Coverage(grid.toGeoJson(), grid.covered(), store.counts()))
        delay(1_000)
    }
}.flowOn(Dispatchers.IO)
