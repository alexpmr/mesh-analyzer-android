package com.pt2vhf.meshanalyzer

import android.util.Log
import com.pt2vhf.meshanalyzer.core.CoreAccess
import com.pt2vhf.meshanalyzer.core.CoreKind
import com.pt2vhf.meshanalyzer.core.CoreStats
import com.pt2vhf.meshanalyzer.core.RemoteNeighbor
import com.pt2vhf.meshanalyzer.core.RemoteSetting
import com.pt2vhf.meshanalyzer.core.accepts
import com.pt2vhf.meshanalyzer.core.isSilent
import com.pt2vhf.meshanalyzer.core.neighborsIn
import com.pt2vhf.meshanalyzer.core.remoteSettingsOf
import com.pt2vhf.meshanalyzer.core.withoutSecrets
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "RemoteControl"
private const val MAX_LINES = 30

/** A radio through which repeaters and room servers can be given orders. */
interface RemoteRadio {
    fun kindOf(node: Int): CoreKind?
    suspend fun enter(node: Int, password: String): Entry

    /** Null when the node does not answer. */
    suspend fun stats(node: Int): CoreStats?

    /** What [node] says to [order]; null when it says nothing, or when that is not waited for. */
    suspend fun order(node: Int, order: String, awaits: Boolean = true): String?
}

enum class RemoteWork { ENTERING, COUNTING, READING, WRITING, ORDERING }

/** What came of an order. A null [reply] is none. */
data class RemoteLine(val order: String, val reply: String?, val isAwaited: Boolean = true, val neighbors: List<RemoteNeighbor>? = null)

/** What came of writing one setting. [reply] is what the node said when it did not take it, and null when it said nothing. */
data class RemoteResult(val setting: RemoteSetting, val isWritten: Boolean, val reply: String?)

data class RemoteState(
    /** Null until the node lets this radio in. */
    val access: CoreAccess? = null,
    val work: RemoteWork? = null,
    val step: Float = 0f,
    /** What came of the last try to get in, when it was not that. */
    val failure: Entry? = null,
    val stats: CoreStats? = null,
    /** The node did not answer the last thing it was asked. */
    val isSilent: Boolean = false,
    /** What the node has, by the key of the setting. One it did not tell is not here. */
    val values: Map<String, String> = emptyMap(),
    /** What the person typed. It never goes to the disk, as it may have a password. */
    val draft: Map<String, String> = emptyMap(),
    val results: List<RemoteResult> = emptyList(),
    /** The latest first. */
    val lines: List<RemoteLine> = emptyList(),
) {
    /** What was typed and is not what the node has, in the order in which it is written. */
    fun changes(kind: CoreKind): List<Pair<RemoteSetting, String>> = remoteSettingsOf(kind).mapNotNull { setting ->
        val typed = draft[setting.key] ?: return@mapNotNull null
        val has = values[setting.key]
        if (has != null && setting.isSame(has, typed)) null else setting to typed
    }
}

/** Gives orders to one node, one at a time. It outlives the screen, so that leaving it does not stop anything halfway. */
class RemoteControl(
    private val radio: RemoteRadio,
    val node: Int,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val _state = MutableStateFlow(RemoteState())
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    val kind get() = radio.kindOf(node)?.takeIf { it == CoreKind.ROOM } ?: CoreKind.REPEATER

    fun enter(password: String) = work(RemoteWork.ENTERING) {
        val entry = radio.enter(node, password)
        _state.update { it.copy(access = (entry as? Entry.In)?.access ?: it.access, failure = entry.takeIf { entry !is Entry.In }) }
        if (entry is Entry.In) count()
    }

    fun readStats() = work(RemoteWork.COUNTING) { count() }

    private suspend fun count() {
        val stats = radio.stats(node)
        _state.update { it.copy(stats = stats ?: it.stats, isSilent = stats == null) }
    }

    /** Asks for each setting, which over the air takes a while. */
    fun readSettings() = work(RemoteWork.READING) {
        val settings = remoteSettingsOf(kind).filter { !it.isWriteOnly }
        settings.forEachIndexed { i, setting ->
            _state.update { it.copy(step = i.toFloat() / settings.size) }
            // The first that gets no answer after a second try says that the others will not either.
            val reply = ask(setting) ?: return@work _state.update { it.copy(isSilent = true) }
            setting.valueIn(reply)?.let { value -> _state.update { it.copy(values = it.values + (setting.key to value)) } }
        }
    }

    private suspend fun ask(setting: RemoteSetting) = radio.order(node, setting.question) ?: radio.order(node, setting.question)

    fun type(key: String, value: String?) = _state.update { it.copy(draft = if (value == null) it.draft - key else it.draft + (key to value), results = emptyList()) }

    fun discard() = _state.update { it.copy(draft = emptyMap(), results = emptyList()) }

    /** Writes what the person typed, and asks for each again to see that the node has it. */
    fun save() {
        val changes = _state.value.changes(kind)
        if (changes.isEmpty() || changes.any { (setting, value) -> !setting.kind.accepts(value) }) return
        work(RemoteWork.WRITING) {
            _state.update { it.copy(results = emptyList()) }
            changes.forEachIndexed { i, (setting, value) ->
                _state.update { it.copy(step = i.toFloat() / changes.size) }
                val reply = radio.order(node, setting.order(value))
                val has = if (setting.isWriteOnly) null else ask(setting)?.let(setting::valueIn)
                // The answer may have been lost, and what the node has now is what counts.
                val isWritten = if (setting.isWriteOnly) reply?.startsWith("password now") == true else has != null && setting.isSame(has, value)
                _state.update {
                    it.copy(
                        values = if (has == null) it.values else it.values + (setting.key to has),
                        draft = if (isWritten) it.draft - setting.key else it.draft,
                        results = it.results + RemoteResult(setting, isWritten, reply.takeIf { !isWritten && !setting.isWriteOnly || reply?.startsWith("Err") == true }),
                    )
                }
            }
        }
    }

    /** Gives the node an [order] in the words of its firmware. */
    fun tell(order: String) = work(RemoteWork.ORDERING) {
        val awaits = !isSilent(order)
        val reply = radio.order(node, order.trim(), awaits)
        val (shown, said) = withoutSecrets(order.trim(), reply)
        val neighbors = reply?.takeIf { order.trim() == "neighbors" }?.let(::neighborsIn)
        _state.update { it.copy(lines = (listOf(RemoteLine(shown, said, awaits, neighbors)) + it.lines).take(MAX_LINES)) }
    }

    private fun work(work: RemoteWork, block: suspend () -> Unit) {
        while (true) {
            val now = _state.value
            if (now.work != null) return
            if (_state.compareAndSet(now, now.copy(work = work, step = 0f, isSilent = false))) break
        }
        scope.launch {
            try {
                block()
            } catch (e: IOException) {
                // The order is not in the message, as it may have a password.
                Log.i(TAG, "Lost the radio: ${e.message}")
                _state.update { it.copy(isSilent = true) }
            } finally {
                _state.update { it.copy(work = null) }
            }
        }
    }
}
