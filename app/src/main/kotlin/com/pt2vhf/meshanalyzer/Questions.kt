package com.pt2vhf.meshanalyzer

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.ANSWER_TIMEOUT_MS
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.Hop
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Outcome
import com.pt2vhf.meshanalyzer.core.Question
import com.pt2vhf.meshanalyzer.core.routeIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Routing

/** What was asked of the nodes since the app opened: the latest of each kind for each node, one at a time on the air. */
class Questions(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private val _asked = MutableStateFlow(emptyMap<Pair<Int, Ask>, Question>())
    val asked: StateFlow<Map<Pair<Int, Ask>, Question>> = _asked.asStateFlow()

    private val sentAt = mutableMapOf<Ask, Long>()

    /**
     * Asks [node] through [send], which throws when the radio does not take the packet. Returns once it is answered,
     * refused or given up on, with what came of it. Does nothing, and gives null, while another question is pending. One that
     * the app asks by itself, being [isAuto], does not keep the person from asking.
     */
    suspend fun ask(id: Int, node: Int, ask: Ask, isAuto: Boolean = false, send: suspend (Question) -> Unit): Outcome? {
        val question = Question(id, node, ask, Outcome.Queued, isAuto)
        val key = node to ask
        _asked.update { all -> if (all.values.any { it.isPending && (isAuto || !it.isAuto) }) all else all + (key to question) }
        if (_asked.value[key]?.id != id) return null
        fun become(outcome: Outcome) = _asked.update { all ->
            // An answer may have come first, and then it stands.
            val now = all[key]?.takeIf { it.id == id && it.isPending } ?: return@update all
            all + (key to now.copy(outcome = outcome))
        }
        try {
            sentAt[ask]?.let { delay(it + ask.gapMs - clock()) }
            sentAt[ask] = clock()
            become(Outcome.Waiting)
            send(question)
            withTimeoutOrNull(ANSWER_TIMEOUT_MS) { asked.first { it[key]?.takeIf { now -> now.id == id }?.isPending != true } }
            become(Outcome.Silent)
        } catch (e: Exception) {
            become(Outcome.NotSent)
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            Log.w("Questions", "The question did not reach the radio", e)
        }
        return _asked.value[key]?.takeIf { it.id == id }?.outcome
    }

    fun onPacket(packet: MeshPacket) {
        if ((packet.decoded?.request_id ?: 0) == 0) return
        _asked.update { all -> all.mapValues { it.value.after(packet) } }
    }

    fun clear() = _asked.update { all -> all.filterValues { it.isPending } }
}

private val Ask.label
    @StringRes get() = when (this) {
        Ask.ROUTE -> R.string.ask_route
        Ask.TELEMETRY -> R.string.ask_telemetry
        Ask.POSITION -> R.string.ask_position
        Ask.NODE -> R.string.ask_node
    }

/** The buttons that ask [node] something, and what came of it. */
@Composable
fun AskNode(node: Int, names: Map<Int, NodeFacts>) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val radio by RecorderService.mesh.collectAsStateWithLifecycle()
    val asked by RecorderService.questions.asked.collectAsStateWithLifecycle()
    val connected = radio
    val pending = asked.values.find { it.isPending && !it.isAuto }
    Section(R.string.ask)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (ask in Ask.entries) {
            OutlinedButton(
                onClick = { if (connected != null) RecorderService.ask(connected, node, ask) },
                enabled = connected != null && pending == null,
            ) { Text(stringResource(ask.label)) }
        }
    }
    val note = when {
        connected == null -> stringResource(R.string.ask_offline)
        pending != null && pending.node != node -> stringResource(R.string.ask_busy, names.titleOf(pending.node))
        else -> stringResource(R.string.ask_text)
    }
    Text(note, style = MaterialTheme.typography.bodySmall)
    for (ask in Ask.entries) {
        val question = asked[node to ask] ?: continue
        Text(stringResource(ask.label), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        for (line in LocalContext.current.tell(question, names)) Text(line, style = MaterialTheme.typography.bodyMedium)
    }
}

/** What became of [question], one fact to a line. */
internal fun Context.tell(question: Question, names: Map<Int, NodeFacts>): List<String> = when (val outcome = question.outcome) {
    Outcome.Queued -> listOf(getString(R.string.ask_queued))
    Outcome.Waiting -> listOf(getString(R.string.ask_waiting))
    Outcome.Silent -> listOf(getString(R.string.ask_silent))
    Outcome.NotSent -> listOf(getString(R.string.ask_not_sent))
    is Outcome.Refused -> listOf(
        when (outcome.error) {
            Routing.Error.NO_RESPONSE -> getString(R.string.ask_nothing)
            Routing.Error.RATE_LIMIT_EXCEEDED, Routing.Error.DUTY_CYCLE_LIMIT -> getString(R.string.ask_too_soon)
            else -> getString(R.string.said_failed, outcome.error.name)
        },
    )
    is Outcome.Answered -> if (question.ask == Ask.ROUTE) {
        routeIn(outcome.packet)?.let { route ->
            fun way(from: Int, hops: List<Hop>) = (listOf(names.titleOf(from)) + hops.map { hop ->
                val name = if (hop.node == EVERYONE) "?" else names.titleOf(hop.node)
                hop.snr?.let { getString(R.string.route_hop, name, it) } ?: name
            }).joinToString(" → ")
            listOf(
                getString(R.string.route_there, way(outcome.packet.to, route.there)),
                if (route.back.isEmpty()) getString(R.string.route_back_unknown) else getString(R.string.route_back, way(question.node, route.back)),
            )
        }.orEmpty()
    } else {
        describe(outcome.packet.decoded, names)
    }.ifEmpty { listOf(getString(R.string.ask_nothing)) }
}
