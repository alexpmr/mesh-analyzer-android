package com.pt2vhf.meshanalyzer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.Mark
import com.pt2vhf.meshanalyzer.core.Noise
import com.pt2vhf.meshanalyzer.core.Quality
import com.pt2vhf.meshanalyzer.core.Reading
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Which test in the recording to look at. */
enum class Insight { SIGNAL, STATS, HISTORY }

private val fine = Color(0xFF22C55E)
private val busy = Color(0xFFF59E0B)
private val bad = Color(0xFFEF4444)
private val off = Color(0xFF94A3B8)

private const val STALL_MS = 2 * 60_000L
private const val STALE_FIX_MS = 20_000L

/** What the button of the connection shows at a glance. */
val RecorderState.color
    get() = when (phase) {
        Phase.IDLE -> off
        Phase.CONNECTED -> fine
        Phase.SEARCHING, Phase.CONNECTING, Phase.RECONNECTING -> busy
        Phase.IN_USE, Phase.CABLE, Phase.FAILED -> bad
    }

/** Whether nothing will go on until the person does something. */
val RecorderState.needsPerson get() = phase == Phase.IN_USE || phase == Phase.CABLE || phase == Phase.FAILED

/** How the recording goes, and what can be done about it. */
@Composable
fun ConnectionDialog(
    state: RecorderState,
    coverageOnly: Boolean,
    counts: Counts,
    look: MapLook,
    radio: Radio?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onChoose: () -> Unit,
    onNodes: () -> Unit,
    onInsight: (Insight) -> Unit,
    onDismiss: () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.connection)) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(statusText(state, coverageOnly), style = MaterialTheme.typography.titleMedium)
            radio?.let { Text(it.name ?: it.address, style = MaterialTheme.typography.bodySmall) }
            when {
                state.running -> Button(onClick = onStop) { Text(stringResource(R.string.stop)) }
                radio == null -> Button(onClick = onChoose) { Text(stringResource(R.string.choose_radio)) }
                else -> Button(onClick = onStart) { Text(stringResource(R.string.start)) }
            }
            conditionsText(state)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            state.tests?.takeIf { state.phase == Phase.CONNECTED }?.let { Text(testsText(it)) }
            state.beacon?.takeIf { state.phase == Phase.CONNECTED }?.let { beacon ->
                val at = { time: Long -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(time)) }
                Text(beacon.lastAt?.let { stringResource(R.string.beacon_times, at(it), at(beacon.nextAt)) } ?: stringResource(R.string.beacon_next, at(beacon.nextAt)))
            }
            if (state.phase == Phase.CONNECTED && !state.isPrivate) stallText(state)?.let { Text(it) }
            if (state.running) BatteryOption()
            if (!state.isPrivate && (state.phase == Phase.CONNECTED || state.last != null)) Text(lastText(state.last))
            if (radio != null) TextButton(onClick = onChoose) { Text(stringResource(R.string.change_radio)) }
            state.known?.let { known ->
                HorizontalDivider()
                Text(stringResource(R.string.known_nodes, known.count, known.placeless))
                if (known.isPartial) Text(stringResource(R.string.known_partial), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onNodes) { Text(stringResource(R.string.known_see)) }
            }
            HorizontalDivider()
            Section(R.string.coverage)
            Text(stringResource(R.string.counts, counts.total, counts.queued))
            Legend(look)
            Text(stringResource(if (look == MapLook.HEAT) R.string.legend_text else look.text), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.legend_public), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.legend_heard), style = MaterialTheme.typography.labelMedium)
            // Three buttons do not fit side by side on a narrow phone or with large text.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((insight, label) in listOf(Insight.SIGNAL to R.string.my_signal, Insight.STATS to R.string.my_stats, Insight.HISTORY to R.string.history)) {
                    OutlinedButton(onClick = { onInsight(insight) }) { Text(stringResource(label)) }
                }
            }
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
)

/** Something to read about a place marked on the network. */
@Composable
fun MarkDialog(app: AnalyzerApp, id: Int, onDismiss: () -> Unit) {
    val mark by produceState<Mark?>(null, id) { value = withContext(Dispatchers.IO) { app.mesh.marks(0, System.currentTimeMillis()).find { it.id == id } } }
    val from by produceState<String?>(null, mark) { value = mark?.let { withContext(Dispatchers.IO) { app.mesh.nodes().associateBy { node -> node.num }.titleOf(it.from) } } }
    val shown = mark ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(shown.name.ifBlank { stringResource(R.string.port_waypoint) }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (shown.description.isNotBlank()) Text(shown.description)
                Fact(R.string.fact_from, from)
                Fact(R.string.fact_place, "%.5f, %.5f".format(Locale.ROOT, shown.lat, shown.lon))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
fun statusText(state: RecorderState, coverageOnly: Boolean) = stringResource(
    when (state.phase) {
        Phase.IDLE -> R.string.status_idle
        Phase.SEARCHING -> R.string.status_searching
        Phase.IN_USE -> if (coverageOnly) R.string.status_in_use else R.string.status_in_use_alone
        Phase.CABLE -> R.string.status_cable
        Phase.CONNECTING -> R.string.status_connecting
        Phase.RECONNECTING -> R.string.status_reconnecting
        Phase.FAILED -> R.string.status_failed
        Phase.CONNECTED -> when {
            state.isPrivate -> R.string.status_private
            state.hasFix -> R.string.status_listening
            else -> R.string.status_waiting_gps
        }
    },
)

@Composable
private fun testsText(tests: Tests) = stringResource(R.string.tests, tests.sent, tests.heardBack) + when {
    !tests.canSend -> stringResource(R.string.tests_unavailable)
    tests.busy -> stringResource(R.string.tests_busy)
    else -> ""
}

/** How well the phone knows where it is and how much battery the radio has, as far as they are known. */
@Composable
private fun conditionsText(state: RecorderState): String? = listOfNotNull(
    state.accuracyM?.let { stringResource(R.string.gps_accuracy, it) },
    state.battery?.let { battery ->
        val percent = battery.percent
        when {
            percent == null -> stringResource(R.string.battery_external)
            battery.charging -> stringResource(R.string.battery_charging, percent)
            else -> stringResource(R.string.battery, percent)
        }
    },
).joinToString(" · ").ifEmpty { null }

@Composable
private fun lastText(last: Reading?) = when (last) {
    is Reading.Placed -> last.sample.signal?.let { signal ->
        stringResource(R.string.last_heard, signal.rssi, signal.snr) + pathText(signal)
    }.orEmpty()
    Reading.FromInternet -> stringResource(R.string.last_from_internet)
    Reading.Old -> stringResource(R.string.last_old)
    Reading.NoPosition -> stringResource(R.string.last_no_position)
    Reading.VaguePosition -> stringResource(R.string.last_vague_position)
    Reading.NotHeard, null -> stringResource(R.string.none_heard)
}

/** Since when nothing is recorded, and why, once that takes long. */
@Composable
private fun stallText(state: RecorderState): String? {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(10_000)
            value = System.currentTimeMillis()
        }
    }
    val since = state.recordedAt?.takeIf { now - it > STALL_MS } ?: return null
    val fix = RecorderService.place.collectAsStateWithLifecycle().value
    val why = when {
        fix == null || now - fix.timeMillis > STALE_FIX_MS -> R.string.stall_no_gps
        !fix.isPrecise -> R.string.stall_vague_gps
        state.tests == null -> R.string.stall_no_tests
        !state.tests.canSend || state.tests.busy -> R.string.stall_heard_none
        else -> R.string.stall_not_heard
    }
    return stringResource(R.string.stall, LocalContext.current.ago(since), stringResource(why))
}

/** Some phones hold back an app that is not on screen, which leaves holes in the coverage. */
@Composable
private fun BatteryOption() {
    val context = LocalContext.current
    var isHeldBack by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        isHeldBack = !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }
    if (!isHeldBack) return
    Text(stringResource(R.string.battery_saving_text), style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }) { Text(stringResource(R.string.battery_saving_open)) }
}

/** What the colours of the coverage mean, always as they are on the map. */
@Composable
fun Legend(look: MapLook = MapLook.HEAT, modifier: Modifier = Modifier) = Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    val palette = LocalPalette.current
    val dots = when (look) {
        MapLook.HEAT -> emptyList()
        MapLook.POINTS -> listOf(R.string.look_weak to Quality.WEAK, R.string.look_fair to Quality.FAIR, R.string.look_strong to Quality.STRONG).map { (name, it) -> name to palette.of(it) }
        MapLook.NOISE -> listOf(R.string.noise_low to Noise.QUIET, R.string.noise_mid to Noise.MODERATE, R.string.noise_high to Noise.LOUD).map { (name, it) -> name to palette.of(it) }
    }
    for ((name, color) in dots) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(stringResource(name), style = MaterialTheme.typography.labelMedium)
    }
    if (look != MapLook.HEAT) return@Row
    Text(stringResource(R.string.legend_least), style = MaterialTheme.typography.labelMedium)
    Box(Modifier.width(72.dp).height(10.dp).background(Brush.horizontalGradient(*palette.heat.toTypedArray()), RoundedCornerShape(5.dp)))
    Text(stringResource(R.string.legend_most), style = MaterialTheme.typography.labelMedium)
}
