package com.pt2vhf.meshanalyzer

import android.util.Log
import com.pt2vhf.meshanalyzer.core.Change
import com.pt2vhf.meshanalyzer.core.Kind
import com.pt2vhf.meshanalyzer.core.RadioSetup
import com.pt2vhf.meshanalyzer.core.SettingGroup
import com.pt2vhf.meshanalyzer.core.changesIn
import com.pt2vhf.meshanalyzer.core.groupsIn
import com.pt2vhf.meshanalyzer.core.obstacleTo
import com.pt2vhf.meshanalyzer.core.with
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The radio restarts some seven seconds after a change that needs it. */
private const val RESTART_MS = 20_000L
private const val RETURN_MS = 3 * 60_000L

/** What the radio may tell instead of a password. Written back, it keeps the one it has. */
private const val HIDDEN = "sekrit"

/** A radio whose settings can be read and written. */
interface Configurable {
    val ownNode: Int

    /** Whether it may restart by itself after a change, and so has to be waited for. */
    val restarts: Boolean get() = true

    /** Reads [groups] again, over what is in [known]; everything when that is null. [onStep] tells how far it is, from 0 to 1. */
    suspend fun readSetup(known: RadioSetup?, groups: Set<SettingGroup>, onStep: (Float) -> Unit = {}): RadioSetup

    /** Writes [groups] of [setup]. Whether the radio said that it took them all, which only reading them again proves. */
    suspend fun writeSetup(setup: RadioSetup, groups: Set<SettingGroup>): Boolean
}

enum class DeviceWork { READING, WRITING, RETURNING, CHECKING }

/** What became of a save. [missing] are the changes that the radio does not have, and [isKnown] is false when it could not be asked. */
data class SaveResult(val written: List<Change>, val missing: List<Change>, val isKnown: Boolean = true)

data class DeviceState(
    val node: Int? = null,
    /** What the radio has, as last read. */
    val setup: RadioSetup? = null,
    /** What the person typed and is not in the radio yet, by the id of the setting. It never goes to the disk, as it may have a password. */
    val draft: Map<String, String> = emptyMap(),
    val work: DeviceWork? = null,
    val step: Float = 0f,
    val readFailed: Boolean = false,
    val result: SaveResult? = null,
)

/** Reads and changes the settings of the connected radio. It outlives the screen, so that leaving it does not stop a save halfway. */
class DeviceEditor(
    private val radio: StateFlow<Configurable?>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val restartMs: Long = RESTART_MS,
    private val returnMs: Long = RETURN_MS,
) {
    private val _state = MutableStateFlow(DeviceState())
    val state: StateFlow<DeviceState> = _state.asStateFlow()

    /** Reads everything from the radio, and keeps what the person had typed for the same one. */
    fun read() {
        val from = radio.value ?: return
        if (!begin(DeviceWork.READING) { if (it.node == from.ownNode) it.copy(result = null) else DeviceState(from.ownNode) }) return
        work {
            val setup = tryTo { from.readSetup(null, SettingGroup.entries.toSet()) { step -> _state.update { it.copy(step = step) } } }
            _state.update { it.copy(setup = setup ?: it.setup, readFailed = setup == null) }
        }
    }

    fun type(id: String, value: String?) = _state.update { it.copy(draft = if (value == null) it.draft - id else it.draft + (id to value), result = null) }

    /** Fills in many at once, over what was typed. */
    fun fill(values: Map<String, String>) = _state.update { it.copy(draft = it.draft + values, result = null) }

    fun discard() = _state.update { it.copy(draft = emptyMap(), result = null) }

    /** Writes what the person typed, waits for the radio to come back from the restart, and reads it again to see what it took. */
    fun save() {
        val to = radio.value ?: return
        val now = _state.value
        val setup = now.setup?.takeIf { now.node == to.ownNode } ?: return
        val changes = changesIn(setup, now.draft)
        if (changes.isEmpty() || obstacleTo(setup, changes) != null || !begin(DeviceWork.WRITING) { it.copy(result = null) }) return
        work {
            val groups = groupsIn(changes)
            val taken = tryTo { to.writeSetup(setup.with(changes), groups) } == true
            _state.update { it.copy(work = DeviceWork.RETURNING) }
            // Refused or cut halfway, some of it may have been written all the same.
            if (to.restarts || !taken) withTimeoutOrNull(if (taken) restartMs else 1_000) { radio.first { it !== to } }
            val back = withTimeoutOrNull(returnMs) { radio.first { it?.ownNode == to.ownNode } }
            _state.update { it.copy(work = DeviceWork.CHECKING) }
            // A restart that came late cuts the first reading.
            val then = back?.let { tryTo { it.readSetup(setup, groups) } }
                ?: withTimeoutOrNull(returnMs) { radio.first { it !== back && it?.ownNode == to.ownNode } }?.let { tryTo { it.readSetup(setup, groups) } }
            _state.update { state ->
                if (then == null) return@update state.copy(result = SaveResult(emptyList(), changes, isKnown = false))
                val (written, missing) = changes.partition { change ->
                    val has = change.setting.of(then)
                    has == change.setting.of(setup.with(listOf(change))) || change.setting.kind is Kind.Secret && has == HIDDEN
                }
                state.copy(setup = then, draft = state.draft - written.map { it.setting.id }.toSet(), result = SaveResult(written, missing))
            }
        }
    }

    private fun begin(work: DeviceWork, change: (DeviceState) -> DeviceState): Boolean {
        while (true) {
            val now = _state.value
            if (now.work != null) return false
            if (_state.compareAndSet(now, change(now).copy(work = work, step = 0f, readFailed = false))) return true
        }
    }

    private fun work(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } finally {
                _state.update { it.copy(work = null) }
            }
        }
    }

    /** Null when the radio went away or did not answer. */
    private suspend fun <T> tryTo(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        // The message has no setting in it, as some are secret.
        Log.w("DeviceEditor", "The radio did not do it: ${e.message}")
        null
    }
}
