package com.pt2vhf.meshanalyzer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pt2vhf.meshanalyzer.core.Mark
import com.pt2vhf.meshanalyzer.core.Quality
import com.pt2vhf.meshanalyzer.core.Reading
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which test in the recording to look at. */
enum class Insight { SIGNAL, STATS, HISTORY }

private val fine = Color(0xFF22C55E)
private val busy = Color(0xFFF59E0B)
private val bad = Color(0xFFEF4444)
private val off = Color(0xFF94A3B8)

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
    radio: Radio?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onChoose: () -> Unit,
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
            if (!state.isPrivate && (state.phase == Phase.CONNECTED || state.last != null)) Text(lastText(state.last))
            if (radio != null) TextButton(onClick = onChoose) { Text(stringResource(R.string.change_radio)) }
            HorizontalDivider()
            Section(R.string.coverage)
            Text(stringResource(R.string.counts, counts.total, counts.queued))
            Legend()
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

@Composable
private fun Legend() {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for ((quality, label) in listOf(
            Quality.STRONG to R.string.legend_strong,
            Quality.FAIR to R.string.legend_fair,
            Quality.WEAK to R.string.legend_weak,
            Quality.SILENT to R.string.legend_silent,
        )) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(quality.color))
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
