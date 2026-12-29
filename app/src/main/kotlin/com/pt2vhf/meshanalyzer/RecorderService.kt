package com.pt2vhf.meshanalyzer

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import com.pt2vhf.meshanalyzer.core.ActiveMode
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.AutoReply
import com.pt2vhf.meshanalyzer.core.Battery
import com.pt2vhf.meshanalyzer.core.CONNECT_SETTLE_MS
import com.pt2vhf.meshanalyzer.core.CUSTOM_PRESET
import com.pt2vhf.meshanalyzer.core.Cell
import com.pt2vhf.meshanalyzer.core.Check
import com.pt2vhf.meshanalyzer.core.Contents
import com.pt2vhf.meshanalyzer.core.Fix
import com.pt2vhf.meshanalyzer.core.LoraSettings
import com.pt2vhf.meshanalyzer.core.NEW_NEIGHBOUR_MS
import com.pt2vhf.meshanalyzer.core.Neighbour
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Outcome
import com.pt2vhf.meshanalyzer.core.PassWatch
import com.pt2vhf.meshanalyzer.core.Reading
import com.pt2vhf.meshanalyzer.core.Sample
import com.pt2vhf.meshanalyzer.core.Translated
import com.pt2vhf.meshanalyzer.core.airIn
import com.pt2vhf.meshanalyzer.core.batteryIn
import com.pt2vhf.meshanalyzer.core.chanceRest
import com.pt2vhf.meshanalyzer.core.contentsOf
import com.pt2vhf.meshanalyzer.core.factsOf
import com.pt2vhf.meshanalyzer.core.heardAt
import com.pt2vhf.meshanalyzer.core.isAirBusy
import com.pt2vhf.meshanalyzer.core.isCorePreset
import com.pt2vhf.meshanalyzer.core.isMeshCore
import com.pt2vhf.meshanalyzer.core.isNode
import com.pt2vhf.meshanalyzer.core.neighbourIn
import com.pt2vhf.meshanalyzer.core.nextCheck
import com.pt2vhf.meshanalyzer.core.problemsIn
import com.pt2vhf.meshanalyzer.core.quoteOf
import com.pt2vhf.meshanalyzer.core.presetSetIn
import com.pt2vhf.meshanalyzer.core.readingOf
import com.pt2vhf.meshanalyzer.core.readingOfEcho
import com.pt2vhf.meshanalyzer.core.receptionIn
import com.pt2vhf.meshanalyzer.core.receptionText
import com.pt2vhf.meshanalyzer.core.settings
import com.pt2vhf.meshanalyzer.core.stretchOf
import com.pt2vhf.meshanalyzer.core.testSignal
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.RadioClient

enum class Phase { IDLE, SEARCHING, IN_USE, CABLE, CONNECTING, CONNECTED, RECONNECTING, FAILED }

data class RecorderState(
    val phase: Phase = Phase.IDLE,
    val hasFix: Boolean = false,
    /** The latest packet from another radio since the recording began; null when none has come. */
    val last: Reading? = null,
    /** Of the latest GPS fix, in metres. */
    val accuracyM: Float? = null,
    /** The connected radio's; null until it tells. */
    val battery: Battery? = null,
    /** The phone is in one of the places where the person wants nothing recorded. */
    val isPrivate: Boolean = false,
    /** Null while the active mode is off. */
    val tests: Tests? = null,
    /** Null while the beacon is off. */
    val beacon: Beacon? = null,
    /** What the connected radio knew of the network; null until it tells. */
    val known: KnownNodes? = null,
    /** When the coverage was last recorded, or the radio connected if nothing was since; null until it does. */
    val recordedAt: Long? = null,
) {
    val running get() = phase != Phase.IDLE && phase != Phase.FAILED
}

/** How many nodes the radio gave, those that never told where they are, and whether it only keeps the ones that the person adds. */
data class KnownNodes(val count: Int, val placeless: Int, val isPartial: Boolean)

/** When the radio last transmitted a signal of any kind, and when the next one goes. */
data class Beacon(val lastAt: Long?, val nextAt: Long)

/** The call [id] of the radio [own] to those around, made at [at] by the steady clock, and who [answers]. */
data class Discovery(val id: Int, val own: Int, val at: Long, val answers: List<Neighbour> = emptyList(), val isOver: Boolean = false, val isSent: Boolean = true) {
    fun with(neighbour: Neighbour) = copy(answers = answers.filter { it.node != neighbour.node } + neighbour)
}

/** A [packet] that the radio [own] has just heard, and the ways it is known to have gone. */
class Passing(val packet: MeshPacket, val trails: List<List<Int>>, val own: Int)

/** The test signals of this recording. [canSend] is false when the radio gives no log, where their repetition shows up. */
data class Tests(val sent: Int = 0, val heardBack: Int = 0, val busy: Boolean = false, val canSend: Boolean = true)

/**
 * Keeps the radio connected, and stores what it hears of the network and a reading for each packet. It makes the radio
 * transmit only the messages the person sends, which may go again when they do not arrive, what the person asks of a node
 * and, once the person accepts each, test signals, checks of the nodes and answers to "teste".
 */
class RecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    @Volatile
    private var passes = PassWatch()
    private val sounds = Sounds()

    /** The LoRa settings in use while the radio is known to be listening, for judging a silence; null otherwise. */
    @Volatile
    private var listening: Listening? = null

    /** Set while the radio can take messages from this app and its log is being followed. */
    @Volatile
    private var sender: Sender? = null

    /** Null while neither the active mode nor the beacon is on. */
    @Volatile
    private var active: ActiveMode? = null

    /** The MeshCore radio, whether or not its nodes and messages are read. */
    @Volatile
    private var coreRadio: MeshCoreRadio? = null

    private class Air(val channelUse: Float?, val airUse: Float?, val at: Long)

    private class Listening(val lora: LoraSettings, val until: Long)

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val radios = radiosToUse((application as AnalyzerApp).settings)
        if (intent?.action == ACTION_STOP || radios.isEmpty()) {
            if (intent?.action == ACTION_STOP) tellWaiting(this)
            stopSelf()
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this,
            1,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )
        // Started again while recording, it moves to the radio chosen since.
        val previous = job
        _state.value = RecorderState(Phase.CONNECTING)
        job = scope.launch {
            previous?.cancelAndJoin()
            listening = null
            _state.value = RecorderState(Phase.CONNECTING)
            try {
                record(radios)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Recorder", "Recording ended", e)
                _state.value = RecorderState(Phase.FAILED)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        sounds.close()
        _state.update { if (it.phase == Phase.FAILED) it else RecorderState() }
        super.onDestroy()
    }

    private suspend fun record(radios: List<Radio>): Unit = coroutineScope {
        val fix = MutableStateFlow<Fix?>(null)
        val settings = (application as AnalyzerApp).settings
        // Recording again where it had just been is the same pass.
        passes = PassWatch(withContext(Dispatchers.IO) { (application as AnalyzerApp).store.recentPlaces(System.currentTimeMillis() - RECENT_MS) })
        launch {
            combine(settings.active.on, settings.beacon.on) { moving, beacon -> moving || beacon }.distinctUntilChanged().collect { on ->
                active = if (on) ActiveMode() else null
                _state.update { it.copy(tests = if (on) Tests() else null) }
            }
        }
        launch {
            combine(settings.beacon.on, settings.beaconMinutes.value) { on, minutes -> minutes.takeIf { on } }.collectLatest { minutes ->
                _state.update { it.copy(beacon = null) }
                if (minutes != null) sendBeacons(minutes * 60_000L)
            }
        }
        launch {
            var passing: Cell? = null
            fixes().collect { new ->
                _place.value = new
                passes.onFix(new)
                val isPrivate = settings.privateAreas.value.any { it.has(new.lat, new.lon) }
                _state.update { it.copy(isPrivate = isPrivate) }
                if (isPrivate) {
                    fix.value = null
                    return@collect
                }
                fix.value = new
                _state.update { it.copy(hasFix = new.isPrecise, accuracyM = new.accuracyM) }
                val lora = listening?.takeIf { SystemClock.elapsedRealtime() < it.until }?.lora
                val stretch = stretchOf(new.lat, new.lon)
                if (lora != null && new.isPrecise && stretch != passing) {
                    passing = stretch
                    withContext(Dispatchers.IO) { (application as AnalyzerApp).store.addPassed(stretch) }
                }
                if (lora != null) test(new)
            }
        }
        var left = radios
        while (true) {
            if (left.size > 1) onPhase(Phase.SEARCHING)
            val radio = findRadio(left, settings.radiosToTry().map { it.address }.toSet())
            onPhase(Phase.CONNECTING)
            var worked = false
            val onRadioPhase = { phase: Phase ->
                if (phase == Phase.CONNECTED && !worked) {
                    worked = true
                    settings.rememberRadio(radio)
                }
                onPhase(phase)
            }
            try {
                recordFrom(radio, fix, onRadioPhase)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                left = left - radio
                if (worked || left.isEmpty()) throw e
                Log.i("Recorder", "Trying the next radio", e)
            }
        }
    }

    private fun onPhase(phase: Phase) {
        val lost = _state.value.phase == Phase.CONNECTED && phase == Phase.RECONNECTING
        // The next radio has a battery of its own.
        _state.update { it.copy(phase = phase, recordedAt = if (phase == Phase.CONNECTED) it.recordedAt ?: System.currentTimeMillis() else it.recordedAt, known = it.known.takeIf { phase == Phase.CONNECTED }, battery = it.battery.takeIf { phase == Phase.CONNECTED || phase == Phase.RECONNECTING }) }
        if (lost && (application as AnalyzerApp).settings.soundLost.on.value) sounds.lost()
    }

    /**
     * Reads the packets, which has the nodes and the messages and needs the radio to itself. When the person wants the
     * coverage only, it follows the radio's log where it can, because every connected app gets the whole log, so it works
     * with or without the official app. A radio that gives no log is read packet by packet all the same.
     */
    private suspend fun recordFrom(radio: Radio, fix: StateFlow<Fix?>, onPhase: (Phase) -> Unit) {
        val address = radio.address
        if (radio.isUsb) recordFromCable(address, fix, onPhase)
        if (radio.isMeshCore) {
            // It takes one app at a time, whatever that app wants of it.
            waitUntilFree(address, ASK_ALONE_MS, onPhase)
            followMeshCore(address, onPhase) { session, onUsePhase -> recordFromCore(session, fix, onUsePhase) }
        }
        val settings = (application as AnalyzerApp).settings
        if (!settings.coverageOnly.on.value) {
            // Android may call a radio connected with no app holding it, so this does not wait for ever.
            waitUntilFree(address, ASK_ALONE_MS, onPhase)
            recordFromClient(radioClient(address), fix, onPhase)
        }
        var known = settings.logSetup(address)
        var prepared = false
        while (true) {
            val setup = known ?: prepareLog(address, onPhase)?.also {
                settings.setLogSetup(address, it)
                prepared = true
            } ?: break
            try {
                var current: LogSetup = setup
                val onLogPhase = { phase: Phase ->
                    if (phase != Phase.CONNECTED) listening = null
                    onPhase(phase)
                }
                followLog(address, onLogPhase, { sender = it }) { line ->
                    val lora = keep(line, current, fix.value)
                    if (lora != current.lora) {
                        current = current.copy(lora = lora)
                        settings.setLogSetup(address, current)
                    }
                }
            } catch (e: SilentLogException) {
                Log.i("Recorder", "The radio sends no log", e)
                // The setting may have been turned off or the radio reset. If it was just set up, there is no log to be had.
                settings.setLogSetup(address, null)
                known = null
                if (prepared) break
            }
        }
        // Reading the packets for good takes messages away from the official app, so this waits for as long as it takes.
        do {
            val free = waitUntilFree(address, ASK_AGAIN_MS, onPhase)
        } while (!free)
        recordFromClient(radioClient(address), fix, onPhase)
    }

    /** Plugs in and out until cancelled. The cable carries both the log and the packets. */
    private suspend fun recordFromCable(address: String, fix: StateFlow<Fix?>, onPhase: (Phase) -> Unit): Nothing {
        val settings = (application as AnalyzerApp).settings
        while (true) {
            val device = awaitUsb(address) { onPhase(Phase.CABLE) }
            onPhase(Phase.CONNECTING)
            var worked = false
            fun onUsePhase(isCore: Boolean) = { phase: Phase ->
                if (phase == Phase.CONNECTED) {
                    worked = true
                    settings.setCableMeshCore(address, isCore)
                }
                onPhase(phase)
            }
            try {
                val wasCore = settings.isCableMeshCore(address)
                // A MeshCore radio says at once that it is one. Asked first, because it would be lost with what a Meshtastic one is told.
                val isCore = wasCore != false && useCable(device) { session ->
                    (wasCore == true || session.isMeshCore()).also { if (it) recordFromCore(session, fix, onUsePhase(true)) }
                }
                if (!isCore) recordFromClient(usbClient(device), fix, onUsePhase(false), comesBack = false)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.i("Recorder", "Lost the cable", e)
                // Another radio with the same maker's numbers may be there now.
                if (!worked) settings.setCableMeshCore(address, null)
            }
            listening = null
            onPhase(Phase.RECONNECTING)
            delay(3_000)
        }
    }

    /** Follows a MeshCore radio until the connection ends, which is always by an exception. It gives no log, so there are no test signals. */
    private suspend fun recordFromCore(session: MeshCoreSession, fix: StateFlow<Fix?>, onPhase: (Phase) -> Unit): Unit = coroutineScope {
        val app = application as AnalyzerApp
        val coverageOnly = app.settings.coverageOnly.on.value
        val opened = CompletableDeferred<MeshCoreRadio>()
        val radio = MeshCoreRadio.open(
            session,
            object : CoreListener {
                override suspend fun onTold(told: Translated) {
                    val own = opened.await().ownNode
                    batteryIn(told.packet, own)?.let(::onBattery)
                    if (!coverageOnly) take(app, told.packet, told.contents, own)
                }

                override suspend fun onNodes(nodes: List<NodeFacts>) = withContext(Dispatchers.IO) { app.mesh.addNodes(nodes) }

                override suspend fun onHeard(heard: Translated) = opened.await().let { keep(heard.packet, it.ownNode, it.lora, fix.value) }

                override suspend fun onFound(id: Int, neighbour: Neighbour, answer: MeshPacket) = opened.await().let { onNeighbour(id, neighbour, answer, it) }

                override suspend fun onChannels(channels: Map<Int, ChannelFacts>) = opened.await().let { withContext(Dispatchers.IO) { app.mesh.setChannels(it.ownNode, channels) } }
            },
        )
        opened.complete(radio)
        coreRadio = radio
        onPhase(Phase.CONNECTED)
        launch {
            while (true) {
                listening = Listening(radio.lora, SystemClock.elapsedRealtime() + 5_000)
                delay(1_000)
            }
        }
        launch { radio.watchStatus() }
        try {
            if (!coverageOnly) launch { followCore(app, radio) }
            radio.follow(coverageOnly)
            throw IOException("Disconnected")
        } finally {
            coreRadio = null
            listening = null
            setMesh(null)
        }
    }

    /** Reads what the radio knows, and then tends to the messages until cancelled. */
    private suspend fun followCore(app: AnalyzerApp, radio: MeshCoreRadio): Unit = coroutineScope {
        val own = radio.ownNode
        val known = radio.readNodes()
        val channels = radio.readChannels()
        val changes = withContext(Dispatchers.IO) {
            app.mesh.setChannels(own, channels)
            app.mesh.joinFavorites(own, known.map { it.num }.toSet(), known.filter { it.isFavorite }.map { it.num }.toSet())
        }
        app.settings.setOwnNode(own)
        setMesh(radio)
        launch { tend(app) }
        launch { watchTroubles(app, own, isCore = true) }
        radio.readMessages(areLive = false)
        launch { radio.returnToRooms(app.mesh) }
        showKnown(known.size, known.count { it.lat == null }, isPartial = radio.self.manualAdd and 1 != 0)
        forgetErased(app, radio)
        for ((node, favorite) in changes) if (radio.setFavorite(node, favorite)) {
            withContext(Dispatchers.IO) { app.mesh.setRadioFavorite(own, node, favorite) }
        }
    }

    /** Handles a line of the log, null being a piece of one, and returns the LoRa settings in use after it. */
    private suspend fun keep(line: String?, setup: LogSetup, fix: Fix?): LoraSettings {
        val now = SystemClock.elapsedRealtime()
        // Lines keep coming while the radio works, whether or not it hears anyone.
        listening = Listening(setup.lora, now + MAX_LOG_GAP_MS)
        if (line == null) return setup.lora
        val lora = presetSetIn(line)?.takeIf { setup.lora.preset != CUSTOM_PRESET } ?: setup.lora
        batteryIn(line)?.let(::onBattery)
        active?.onLine(line, now)
        val packet = receptionIn(line, System.currentTimeMillis()) ?: return lora
        if (active?.isEcho(packet, setup.ownNode, now) == true) keepEcho(packet, lora, fix) else keep(packet, setup.ownNode, lora, fix)
        return lora
    }

    private suspend fun keepEcho(packet: MeshPacket, lora: LoraSettings, fix: Fix?) {
        val reading = readingOfEcho(packet, lora, fix, System.currentTimeMillis())
        if (reading == Reading.FromInternet) return
        if (active?.onEcho() == true) _state.update { it.copy(tests = it.tests?.run { copy(heardBack = heardBack + 1) }) }
        keep(reading)
    }

    /** Makes the radio transmit a test signal at [fix], when it is time for one. */
    private suspend fun test(fix: Fix) {
        val active = active ?: return
        val now = SystemClock.elapsedRealtime()
        val busy = active.isBusy(now)
        _state.update { it.copy(tests = it.tests?.copy(busy = busy, canSend = sender != null)) }
        if (sender != null && (application as AnalyzerApp).settings.active.on.value && active.wants(fix, now)) transmitTest(active, fix, now)
    }

    /**
     * Makes the radio transmit [everyMs] after the last signal of any kind, wherever the phone is, until cancelled. Many radios
     * may have this on, so the first one takes a while drawn by lot.
     */
    private suspend fun sendBeacons(everyMs: Long) {
        var counted = testedAt
        var due = 0L
        fun plan(at: Long) {
            due = at
            val toWall = System.currentTimeMillis() - SystemClock.elapsedRealtime()
            _state.update { it.copy(beacon = Beacon(counted.takeIf { it > 0 }?.plus(toWall), at + toWall)) }
        }
        plan(SystemClock.elapsedRealtime() + Random.nextLong(everyMs))
        while (true) {
            delay(BEACON_CHECK_MS)
            val now = SystemClock.elapsedRealtime()
            if (testedAt != counted) {
                counted = testedAt
                plan(counted + everyMs)
            }
            if (now < due) continue
            // With no room on the air it misses its turn, and does not make up for it later.
            plan(now + everyMs)
            if (_state.value.isPrivate) continue
            val active = active ?: continue
            val core = coreRadio
            when {
                core != null -> if (!isAirBusy() && core.advertise(toAll = false)) testedAt = SystemClock.elapsedRealtime()
                sender != null && !active.isBusy(now) && !isAirBusy() -> transmitTest(active, null, now)
            }
        }
    }

    /** Makes the radio transmit a test signal, which tells of the place [fix] when it is given. */
    private suspend fun transmitTest(active: ActiveMode, fix: Fix?, now: Long) {
        val send = sender ?: return
        val id = Random.nextInt(1, Int.MAX_VALUE)
        // Taken as sent before it is, because the repetition may come first.
        active.onSent(id, fix, now)
        testedAt = now
        try {
            withTimeout(SEND_TIMEOUT_MS) { send(testSignal(id, System.currentTimeMillis())) }
            _state.update { it.copy(tests = it.tests?.run { copy(sent = sent + 1) }) }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.w("Recorder", "The test signal did not reach the radio", e)
        }
    }

    /**
     * Sets up the log, which takes a moment of the radio to itself. Android also calls a radio connected when only Android
     * itself holds it, with every app closed, so after asking for a while this tries all the same.
     */
    private suspend fun prepareLog(address: String, onPhase: (Phase) -> Unit): LogSetup? {
        var ask = ASK_FIRST_MS
        while (!waitUntilFree(address, ask, onPhase)) {
            ask = ASK_AGAIN_MS
            try {
                return withTimeout(PREPARE_TIMEOUT_MS) { setUpLog(address) }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.i("Recorder", "The radio in use could not be set up", e)
            }
        }
        return setUpLog(address)
    }

    /**
     * Whether the radio is free, asking the person for up to [askMs] to disconnect the official app. That is only if it
     * stays, as Android takes a moment to let go of a radio.
     */
    private suspend fun waitUntilFree(address: String, askMs: Long, onPhase: (Phase) -> Unit): Boolean {
        withTimeoutOrNull(5_000) { while (isRadioInUse(address)) delay(500) }
        if (!isRadioInUse(address)) return true
        onPhase(Phase.IN_USE)
        withTimeoutOrNull(askMs) { while (isRadioInUse(address)) delay(1_000) }
        onPhase(Phase.CONNECTING)
        return !isRadioInUse(address)
    }

    /**
     * Over Bluetooth this needs the radio to itself, because each packet goes to whichever app reads it first. When the
     * radio also gives its log here, that is what counts, and the packets are left alone. Ends only by an exception, which
     * a lost connection is too when [comesBack] says that this [client] does not make it again.
     */
    private suspend fun recordFromClient(
        client: RadioClient,
        fix: StateFlow<Fix?>,
        onPhase: (Phase) -> Unit,
        comesBack: Boolean = true,
    ): Unit = coroutineScope {
        var setup: LogSetup? = null
        val loggedAt = MutableStateFlow<Long?>(null)
        fun hasLog() = loggedAt.value?.let { SystemClock.elapsedRealtime() - it < MAX_LOG_GAP_MS } == true
        val connectedAt = MutableStateFlow<Long?>(null)
        launch {
            client.connection.collect { connection ->
                // Reported here too when it comes after a good connection; ending the recording lets it be started again.
                if (connection is ConnectionState.Failed) throw connection.cause
                if (!comesBack && connection is ConnectionState.Disconnected && connectedAt.value != null) throw IOException("Disconnected")
                connectedAt.value = if (connection is ConnectionState.Connected) SystemClock.elapsedRealtime() else null
                phaseOf(connection)?.let(onPhase)
            }
        }
        launch {
            while (true) {
                delay(1_000)
                if (hasLog()) continue
                sender = null
                val lora = client.configBundle.value?.configs?.firstNotNullOfOrNull { it.lora }
                val settled = connectedAt.value?.let { SystemClock.elapsedRealtime() - it >= CONNECT_SETTLE_MS } == true
                listening = if (settled) Listening(lora.settings(), SystemClock.elapsedRealtime() + 5_000) else null
            }
        }
        if (!(application as AnalyzerApp).settings.coverageOnly.on.value) launch { followMesh(client) }
        // The raw stream also carries packets on channels the radio cannot decrypt, and those are coverage too.
        launch { client.fromRadio.collect { if (!hasLog()) keep(it, client, connectedAt.value, fix.value) } }
        launch {
            client.deviceLogs.collect { record ->
                val current = setup ?: return@collect
                loggedAt.value = SystemClock.elapsedRealtime()
                sender = { client.sendRaw(it) }
                setup = current.copy(lora = keep(record.value.message, current, fix.value))
            }
        }
        try {
            client.connect()
            val config = client.configBundle.first { it != null }!!
            setup = LogSetup(config.myInfo.my_node_num, config.configs.firstNotNullOfOrNull { it.lora }.settings())
            client.turnOnLog(config)
            awaitCancellation()
        } finally {
            sender = null
            setMesh(null)
            withContext(NonCancellable) { client.disconnect() }
        }
    }

    /** Tells how many nodes came from the radio, and of how many nobody knows the place. */
    private fun showKnown(count: Int, placeless: Int, isPartial: Boolean) {
        _state.update { it.copy(known = KnownNodes(count, placeless, isPartial)) }
    }

    /** Stores the nodes, links, packets and messages until cancelled. */
    private suspend fun followMesh(client: RadioClient): Unit = coroutineScope {
        val app = application as AnalyzerApp
        launch {
            client.connection.map { it is ConnectionState.Connected }.distinctUntilChanged().collectLatest { connected ->
                setMesh(null)
                if (!connected) return@collectLatest
                val config = client.configBundle.filterNotNull().first()
                val own = config.myInfo.my_node_num
                val radio = MeshtasticRadio(client, own)
                setMesh(radio)
                app.settings.setOwnNode(own)
                val known = try {
                    client.nodeSnapshot().values
                } catch (e: MeshtasticException) {
                    Log.i("Recorder", "Lost the radio before it gave its nodes", e)
                    return@collectLatest
                }
                val changes = withContext(Dispatchers.IO) {
                    app.mesh.addNodes(known.map(::factsOf))
                    app.mesh.joinFavorites(own, known.map { it.num }.toSet(), known.filter { it.is_favorite }.map { it.num }.toSet())
                }
                val others = known.filter { it.num != own }
                showKnown(others.size, others.count { factsOf(it).lat == null }, isPartial = false)
                forgetErased(app, radio)
                for ((node, favorite) in changes) if (radio.setFavorite(node, favorite)) {
                    withContext(Dispatchers.IO) { app.mesh.setRadioFavorite(own, node, favorite) }
                }
                coroutineScope {
                    launch { watchTroubles(app, own, isCore = false) }
                    checkNodes(app, radio)
                }
            }
        }
        launch {
            combine(client.channels, client.configBundle.filterNotNull(), ::Pair).collect { (channels, config) ->
                if (channels.isNullOrEmpty()) return@collect
                val preset = config.configs.firstNotNullOfOrNull { it.lora }.settings().preset
                withContext(Dispatchers.IO) { app.mesh.setChannels(config.myInfo.my_node_num, channelsIn(channels, preset)) }
            }
        }
        launch { tend(app) }
        client.packetsWithOwner().collect { (packet, own) -> take(app, packet, contentsOf(packet, own, System.currentTimeMillis()), own) }
    }

    /** Stores what the radio [own] received, tells the person of it, and answers what is to be answered. */
    private suspend fun take(app: AnalyzerApp, packet: MeshPacket, contents: Contents, own: Int) {
        questions.onPacket(packet)
        val now = System.currentTimeMillis()
        _discovery.value?.let { search -> neighbourIn(packet, search.id)?.let { found -> _mesh.value?.let { onNeighbour(search.id, found, packet, it) } } }
        val new = withContext(Dispatchers.IO) { app.mesh.add(packet, contents, own, now) }
        if (new != null) notifyMessage(new, own)
        airIn(packet, own)?.let { (channel, transmitting) -> air = Air(channel, transmitting, SystemClock.elapsedRealtime()) }
        if (packet.from == own || now - heardAt(packet, now) > FRESH_MS) return
        _traffic.tryEmit(Passing(packet, contents.trails, own))
        if (!packet.from.isNode()) return
        val radio = _mesh.value?.takeIf { !isAirBusy() } ?: return
        // Those in a room did not write to this radio.
        if (new != null && contents.text?.author == null && app.settings.autoReply.on.value && autoReply.wants(contents.text!!, packet.from, own, heardAt(packet, now), now)) {
            reply(app, radio, new, packet)
        }
        // Someone heard over the internet may be far from any radio.
        if (packet.via_mqtt) return
        sendWaiting(app, radio, Talk.Private(packet.from), dueBy = null)
        if (packet.hop_start == 0 || packet.hop_start != packet.hop_limit) return
        // With others around all the time, what waits goes when it is due. One who comes near after a while makes a chance.
        val last = neighbourAt.getAndSet(SystemClock.elapsedRealtime())
        if (SystemClock.elapsedRealtime() - last > NEW_NEIGHBOUR_MS) {
            for (talk in withContext(Dispatchers.IO) { app.mesh.waitingChannels(own) }) sendWaiting(app, radio, talk, dueBy = null)
        }
    }

    /** Someone answered the search [id] with [answer], so this place has coverage both ways. */
    private suspend fun onNeighbour(id: Int, neighbour: Neighbour, answer: MeshPacket, radio: MeshRadio) {
        val search = _discovery.updateAndGet { if (it?.id == id && !it.isOver) it.with(neighbour) else it }
        if (search?.id != id) return
        val fix = _place.value?.takeIf { !_state.value.isPrivate }
        val reading = readingOf(answer, radio.ownNode, radio.lora ?: return, fix, System.currentTimeMillis())
        if (reading is Reading.Placed) store(reading.sample.run { copy(signal = signal?.copy(heardBack = true)) })
    }

    /** Sends the messages that wait, gives up on old ones and forgets what is no longer kept. Runs until cancelled. */
    private suspend fun tend(app: AnalyzerApp): Unit = coroutineScope {
        launch {
            while (true) {
                val now = System.currentTimeMillis()
                val radio = _mesh.value
                withContext(Dispatchers.IO) {
                    val away = if (radio == null) 0 else now - app.settings.lastWith(radio.ownNode, now)
                    if (radio != null && away > AWAY_MS) app.mesh.waitLonger(radio.ownNode, away, now)
                    app.mesh.expire(now - ANSWER_WAIT_MS, now, radio?.ownNode)
                    if (radio != null && away > LONG_AWAY_MS) app.mesh.bringForward(radio.ownNode, now)
                }
                if (radio != null && resending.isEmpty() && !isAirBusy()) {
                    withContext(Dispatchers.IO) { app.mesh.nextDue(radio.ownNode, now) }?.let { sendWaiting(app, radio, it, dueBy = now) }
                }
                // What was written with no radio goes as soon as there is one.
                withTimeoutOrNull(60_000) { _mesh.first { it != null && it !== radio } }
            }
        }
        launch {
            while (true) {
                withContext(Dispatchers.IO) { app.dropOld() }
                delay(60 * 60_000)
            }
        }
    }

    /** Tells the person of what goes wrong in the network, once for each problem until it is over. Runs until cancelled. */
    private suspend fun watchTroubles(app: AnalyzerApp, own: Int, isCore: Boolean) {
        // What the radio heard while the phone was away takes a moment to come.
        delay(TROUBLES_START_MS)
        while (true) {
            val wanted = app.settings.alerts.filterValues { it.on.value }.keys
            val told = app.settings.toldProblems.value.value
            // This radio knows nothing new of the other kind of network.
            val nodes = withContext(Dispatchers.IO) { app.mesh.nodes() }.filter { it.isMeshCore == isCore }
            val channelUse = air?.takeIf { SystemClock.elapsedRealtime() - it.at < AIR_NEWS_MS }?.channelUse
            val problems = problemsIn(nodes, channelUse, own, told, System.currentTimeMillis()).filterTo(mutableSetOf()) { it.trouble in wanted }
            for (over in told - problems) dismissProblem(over)
            for (new in problems - told) notifyProblem(new, nodes.associateBy { it.num }, channelUse)
            if (problems != told) app.settings.toldProblems.set(problems)
            delay(60_000)
        }
    }

    /** Asks the nodes, one at a time and now and then, what the person wants to keep up to date. Runs until cancelled. */
    private suspend fun checkNodes(app: AnalyzerApp, radio: MeshRadio) {
        val settings = app.settings
        delay(CHECKS_START_MS)
        while (true) {
            delay(CHECKS_EVERY_MS)
            val wanted = buildSet {
                if (settings.fillIn.on.value) addAll(settings.fillInWith.value.value)
                if (settings.checkPresence.on.value) add(Check.PRESENCE)
            }
            val isTaken = questions.asked.value.values.any { it.isPending } || resending.isNotEmpty() || SystemClock.elapsedRealtime() - testedAt < CHECKS_START_MS
            if (wanted.isEmpty() || isTaken || isAirBusy()) continue
            val now = System.currentTimeMillis()
            val (node, check) = withContext(Dispatchers.IO) {
                val asked = app.mesh.asked()
                // What went before the app was last closed counts too.
                val recent = (checked + asked.mapNotNull { past -> past.sentAt?.let { it to past.check } }).distinct()
                nextCheck(app.mesh.nodes(), asked, wanted, recent, radio.ownNode, now)?.also { (node, check) -> app.mesh.setAsked(node, check, now) }
            } ?: continue
            checked += now to check
            checked.removeAll { (at, _) -> now - at > 60 * 60_000 }
            val outcome = radio.ask(questions, node, check.ask, isAuto = true)
            withContext(Dispatchers.IO) {
                val isHeard = app.mesh.nodes().find { it.num == node }?.heardAt?.let { it > now } == true
                app.mesh.setAnswered(node, check, outcome is Outcome.Answered || check == Check.PRESENCE && isHeard, System.currentTimeMillis())
            }
        }
    }

    private suspend fun keep(message: FromRadio, client: RadioClient, connectedAt: Long?, fix: Fix?) {
        val packet = message.packet ?: return
        val config = client.configBundle.value ?: return
        batteryIn(packet, config.myInfo.my_node_num)?.let(::onBattery)
        if (connectedAt == null || SystemClock.elapsedRealtime() - connectedAt < CONNECT_SETTLE_MS) return
        val lora = config.configs.firstNotNullOfOrNull { it.lora }.settings()
        keep(packet, config.myInfo.my_node_num, lora, fix)
    }

    private fun onBattery(battery: Battery) = _state.update { it.copy(battery = battery) }

    private suspend fun keep(packet: MeshPacket, ownNode: Int, lora: LoraSettings, fix: Fix?) {
        val reading = readingOf(packet, ownNode, lora, fix, System.currentTimeMillis())
        if (reading != Reading.NotHeard) keep(reading)
    }

    private suspend fun keep(reading: Reading) {
        _state.update { it.copy(last = reading) }
        if (reading !is Reading.Placed) return
        if ((application as AnalyzerApp).settings.soundHeard.on.value) sounds.heard()
        store(reading.sample)
    }

    private suspend fun store(sample: Sample) {
        val app = application as AnalyzerApp
        // The public map is of the Meshtastic network.
        val share = app.settings.share.value && !isCorePreset(sample.preset)
        _state.update { it.copy(recordedAt = sample.timeMillis) }
        withContext(Dispatchers.IO) { app.store.add(sample, queue = share, begins = passes.begins(sample.lat, sample.lon)) }
        if (share) UploadWorker.schedule(app)
    }

    @SuppressLint("MissingPermission") // The activity starts the service only once location is granted.
    private fun fixes(): Flow<Fix> = callbackFlow {
        val manager = getSystemService(LocationManager::class.java)
        val listener = LocationListenerCompat { location ->
            // The phone's clock can be set at any time, so the age comes from the monotonic one.
            val age = SystemClock.elapsedRealtime() - location.elapsedRealtimeNanos / 1_000_000
            if (location.hasAccuracy()) {
                trySend(Fix(location.latitude, location.longitude, location.accuracy, System.currentTimeMillis() - age))
            }
        }
        val request = LocationRequestCompat.Builder(2_000).setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build()
        LocationManagerCompat.requestLocationUpdates(
            manager,
            LocationManager.GPS_PROVIDER,
            request,
            ContextCompat.getMainExecutor(this@RecorderService),
            listener,
        )
        awaitClose { LocationManagerCompat.removeUpdates(manager, listener) }
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_launcher_monochrome)
        .setContentTitle(getString(R.string.channel_name))
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
        )
        .addAction(
            0,
            getString(R.string.stop),
            PendingIntent.getService(this, 0, intent(this).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE),
        )
        .build()
        .also {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW),
            )
        }

    companion object {
        private const val CHANNEL = "recording"
        private const val ASK_FIRST_MS = 10_000L
        private const val ASK_AGAIN_MS = 60_000L
        private const val ASK_ALONE_MS = 20_000L
        private const val ANSWER_WAIT_MS = 180_000L
        private const val PREPARE_TIMEOUT_MS = 45_000L
        private const val MAX_LOG_GAP_MS = 120_000L
        private const val SEND_TIMEOUT_MS = 10_000L
        private const val AIR_NEWS_MS = 15 * 60_000L
        private const val FRESH_MS = 60_000L
        private const val TROUBLES_START_MS = 5 * 60_000L
        private const val CHECKS_START_MS = 60_000L
        private const val CHECKS_EVERY_MS = 15_000L
        private const val HEARD_REST_MS = 5_000L
        private const val FORGET_REST_MS = 300L
        private const val BEACON_CHECK_MS = 5_000L

        /** The radio takes one search each 30 seconds. An announcement goes through the whole network, so it is rarer. */
        const val SEARCH_MS = 30_000L
        const val ANNOUNCE_MS = 10 * 60_000L
        private const val RECENT_MS = 12 * 60 * 60_000L
        private const val AWAY_MS = 2 * 60_000L

        /** Long enough that a radio that comes and goes does not use up the tries of a message. */
        private const val LONG_AWAY_MS = 15 * 60_000L
        private const val ACTION_STOP = "stop"

        private val _state = MutableStateFlow(RecorderState())
        val state: StateFlow<RecorderState> = _state.asStateFlow()

        private val _mesh = MutableStateFlow<MeshRadio?>(null)

        /** The radio that can send messages now; null when there is none. */
        val mesh: StateFlow<MeshRadio?> = _mesh.asStateFlow()

        /** The same, when its settings can be read and written. */
        private val _configurable = MutableStateFlow<Configurable?>(null)

        private fun setMesh(radio: MeshRadio?) {
            _configurable.value = radio as? Configurable
            _mesh.value = radio
        }

        /** Outlives the screen it was written on. */
        private val sending = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** Sends the [pieces] of what was written, which is one when it fits in a message. */
        fun send(app: AnalyzerApp, radio: MeshRadio, talk: Talk, pieces: List<String>) {
            sending.launch { radio.sendPieces(app.mesh, talk, pieces, HEARD_REST_MS) }
        }

        /** Leaves the [pieces] of what was written to go once the radio [own] connects. */
        fun sendLater(app: AnalyzerApp, own: Int, talk: Talk, pieces: List<String>) {
            sending.launch(Dispatchers.IO) { for (piece in pieces) app.mesh.addUnsent(own, talk, piece, System.currentTimeMillis()) }
        }

        fun sendAgain(app: AnalyzerApp, radio: MeshRadio, message: Message) {
            sending.launch { radio.sendAgain(app.mesh, message, Again.BY_HAND) }
        }

        fun react(app: AnalyzerApp, radio: MeshRadio, to: Message, emoji: String) {
            sending.launch { radio.react(app.mesh, to, emoji) }
        }

        fun enterRoom(app: AnalyzerApp, radio: MeshCoreRadio, room: Int, password: String) {
            sending.launch { radio.enterRoom(app.mesh, room, password) }
        }

        fun leaveRoom(app: AnalyzerApp, radio: MeshCoreRadio, room: Int) {
            sending.launch { radio.leaveRoom(app.mesh, room) }
        }

        private val autoReply = AutoReply()

        /** Tells the one who sent [message], where it was asked, how the radio got it in [packet]. */
        private fun reply(app: AnalyzerApp, radio: MeshRadio, message: Message, packet: MeshPacket) {
            sending.launch {
                val names = withContext(Dispatchers.IO) { app.mesh.nodes().associateBy { it.num } }
                // The nodes are still repeating what came.
                delay(HEARD_REST_MS)
                val reception = receptionText(packet)
                val quoted = quoteOf(names.publicName(message.from), message.text) + reception
                val fits = quoted.encodeToByteArray().size <= radio.maxTextBytes(message.talk)
                radio.sendText(app.mesh, message.talk, if (fits) quoted else reception, once = true)
            }
        }

        /** The conversations whose waiting messages are going. */
        private val resending: MutableSet<Talk> = ConcurrentHashMap.newKeySet()

        /** When each last had a chance because someone was heard, and how many in a row have come to nothing. */
        private val chances = ConcurrentHashMap<Talk, Pair<Long, Int>>()

        /** When a node was last heard directly. */
        private val neighbourAt = AtomicLong(Long.MIN_VALUE / 2)

        /**
         * Sends what waits in [talk]: one message after the other, until one does not arrive. Either someone who may
         * take it was just heard, or it is time to try what is due by [dueBy].
         */
        private fun sendWaiting(app: AnalyzerApp, radio: MeshRadio, talk: Talk, dueBy: Long?) {
            val rests = dueBy == null && chances[talk]?.let { (at, failures) -> SystemClock.elapsedRealtime() - at < chanceRest(failures) } == true
            if (rests || !resending.add(talk)) return
            sending.launch {
                try {
                    val waiting = withContext(Dispatchers.IO) { app.mesh.waiting(radio.ownNode, talk, dueBy) }
                    if (dueBy == null) {
                        if (waiting.isEmpty()) chances.remove(talk)
                        else chances[talk] = SystemClock.elapsedRealtime() to (chances[talk]?.second ?: 0) + 1
                    }
                    for (message in waiting) {
                        // Others may be repeating what was just heard, and the radio takes one text every two seconds.
                        delay(HEARD_REST_MS)
                        if (_mesh.value !== radio) break
                        // The person may have given up on it meanwhile.
                        if (withContext(Dispatchers.IO) { app.mesh.delivery(message.id) } != Delivery.WAITING) continue
                        radio.sendAgain(app.mesh, message, if (dueBy == null) Again.CHANCE else Again.DUE)
                        // In a channel nobody confirms, so the next one does not wait for that.
                        val pending = if (talk is Talk.Channel) listOf(Delivery.SENDING) else onTheWay
                        val end = withTimeoutOrNull(ANSWER_WAIT_MS + 60_000) {
                            app.mesh.version.map { withContext(Dispatchers.IO) { app.mesh.delivery(message.id) } }.first { it !in pending }
                        }
                        if (end == Delivery.DELIVERED) chances.remove(talk)
                        if (end == Delivery.DELIVERED || talk is Talk.Channel && end != null && end !in listOf(Delivery.WAITING, Delivery.FAILED)) continue
                        break
                    }
                } finally {
                    resending -= talk
                }
            }
        }

        private val onTheWay = listOf(Delivery.SENDING, Delivery.SENT, Delivery.REPEATED)

        /** Stars a node here and, when there is a radio, on it too. Without one, the next to connect gets the change. */
        fun setFavorite(app: AnalyzerApp, node: Int, favorite: Boolean) {
            sending.launch {
                withContext(Dispatchers.IO) { app.mesh.setFavorite(node, favorite) }
                val radio = _mesh.value ?: return@launch
                if (radio.setFavorite(node, favorite)) withContext(Dispatchers.IO) { app.mesh.setRadioFavorite(radio.ownNode, node, favorite) }
            }
        }

        /** Hides what [node] writes, or shows it again. */
        fun setBlocked(app: AnalyzerApp, node: Int, blocked: Boolean) {
            sending.launch {
                withContext(Dispatchers.IO) { app.mesh.setBlocked(node, blocked) }
                if (blocked) app.dismissNotice(Talk.Private(node))
            }
        }

        /** Erases [nodes] here and, when [fromRadio], on the radio last used. One that is not connected forgets them when it is. */
        fun eraseNodes(app: AnalyzerApp, nodes: List<Int>, fromRadio: Boolean, withTalks: Boolean) {
            sending.launch {
                val own = app.settings.ownNode.value
                withContext(Dispatchers.IO) { app.mesh.erase(nodes - setOfNotNull(own), own.takeIf { fromRadio }, withTalks, System.currentTimeMillis()) }
                _mesh.value?.let { forgetErased(app, it) }
            }
        }

        private val forgetting = Mutex()

        /** Makes [radio] forget the nodes that were erased, one by one. What fails stays for the next connection. */
        private suspend fun forgetErased(app: AnalyzerApp, radio: MeshRadio) = forgetting.withLock {
            for (node in withContext(Dispatchers.IO) { app.mesh.toForget(radio.ownNode) }) {
                if (_mesh.value !== radio || !radio.forget(node)) break
                withContext(Dispatchers.IO) { app.mesh.setForgotten(radio.ownNode, node) }
                delay(FORGET_REST_MS)
            }
        }

        /** Null takes the name off. */
        fun setNickname(app: AnalyzerApp, node: Int, nickname: String?) {
            sending.launch(Dispatchers.IO) { app.mesh.setNickname(node, nickname) }
        }

        fun stopWaiting(app: AnalyzerApp, message: Message) {
            sending.launch(Dispatchers.IO) { app.mesh.stopWaiting(message.id) }
        }

        /** The checks sent in the last hour, whatever the radio, as they share the air. */
        private val checked = CopyOnWriteArrayList<Pair<Long, Check>>()

        private val _traffic = MutableSharedFlow<Passing>(extraBufferCapacity = 32)

        /** The packets of others, as they come. */
        val traffic: SharedFlow<Passing> = _traffic.asSharedFlow()

        /** When the latest signal went that the person did not write, so that the others keep away from it. */
        @Volatile
        private var testedAt = Long.MIN_VALUE / 2

        /** How busy the radio last said the air was, and when. */
        @Volatile
        private var air: Air? = null

        fun isAirBusy() = air?.takeIf { SystemClock.elapsedRealtime() - it.at < AIR_NEWS_MS }?.let { isAirBusy(it.channelUse, it.airUse) } == true

        private val _discovery = MutableStateFlow<Discovery?>(null)

        /** The latest call to those around, while it is on screen. */
        val discovery: StateFlow<Discovery?> = _discovery.asStateFlow()

        private var searchedAt = Long.MIN_VALUE / 2
        private var announcedAt = Long.MIN_VALUE / 2

        /** How long to wait before the next search, or the next announcement; 0 when it can go. */
        fun restOf(isSearch: Boolean): Long =
            (if (isSearch) searchedAt + SEARCH_MS else announcedAt + ANNOUNCE_MS).minus(SystemClock.elapsedRealtime()).coerceAtLeast(0)

        /** Asks who hears [radio] now. The answers come for as long as the radio would refuse another search. */
        fun search(radio: MeshRadio) {
            if (restOf(isSearch = true) > 0) return
            val now = SystemClock.elapsedRealtime()
            val search = Discovery(Random.nextInt(1, Int.MAX_VALUE), radio.ownNode, now)
            searchedAt = now
            testedAt = now
            _discovery.value = search
            fun change(to: Discovery.() -> Discovery) = _discovery.update { if (it?.id == search.id) it.to() else it }
            sending.launch {
                if (!radio.search(search.id)) return@launch change { copy(isOver = true, isSent = false) }
                delay(SEARCH_MS)
                change { copy(isOver = true) }
            }
        }

        fun endSearch() {
            _discovery.value = null
        }

        /** Tells the whole network who [radio] is, and then [onDone] whether it did. */
        fun announce(radio: MeshRadio, onDone: (Boolean) -> Unit) {
            if (restOf(isSearch = false) > 0) return
            announcedAt = SystemClock.elapsedRealtime()
            testedAt = announcedAt
            sending.launch {
                val isDone = radio.announce()
                // Nothing went, so there is nothing to rest from.
                if (!isDone) announcedAt = Long.MIN_VALUE / 2
                withContext(Dispatchers.Main) { onDone(isDone) }
            }
        }

        private val _place = MutableStateFlow<Fix?>(null)

        /** Where the phone last was. */
        val place: StateFlow<Fix?> = _place.asStateFlow()

        val questions = Questions()

        val device = DeviceEditor(_configurable)

        fun ask(radio: MeshRadio, node: Int, ask: Ask) {
            sending.launch { radio.ask(questions, node, ask) }
        }

        fun intent(context: Context) = Intent(context, RecorderService::class.java)

        fun start(context: Context) = ContextCompat.startForegroundService(context, intent(context))

        fun stop(context: Context) {
            context.stopService(intent(context))
        }

        /** Tells how many messages are left for when the radio is back. */
        fun tellWaiting(context: Context) {
            val app = context.applicationContext as AnalyzerApp
            val own = app.settings.ownNode.value ?: return
            sending.launch {
                val waiting = withContext(Dispatchers.IO) { app.mesh.countWaiting(own) }
                if (waiting == 0) return@launch
                withContext(Dispatchers.Main) {
                    Toast.makeText(app, app.resources.getQuantityString(R.plurals.left_waiting, waiting, waiting), Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}

/** Null where the state says nothing new to the person. */
private fun phaseOf(connection: ConnectionState): Phase? = when (connection) {
    is ConnectionState.Connected -> Phase.CONNECTED
    is ConnectionState.Reconnecting, is ConnectionState.DeviceSleeping -> Phase.RECONNECTING
    else -> null
}
