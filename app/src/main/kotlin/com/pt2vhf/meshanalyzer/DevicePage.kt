package com.pt2vhf.meshanalyzer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.Change
import com.pt2vhf.meshanalyzer.core.Danger
import com.pt2vhf.meshanalyzer.core.Kind
import com.pt2vhf.meshanalyzer.core.RadioSetup
import com.pt2vhf.meshanalyzer.core.ReadySetup
import com.pt2vhf.meshanalyzer.core.SettingGroup
import com.pt2vhf.meshanalyzer.core.accepts
import com.pt2vhf.meshanalyzer.core.changesIn
import com.pt2vhf.meshanalyzer.core.deviceSettings
import com.pt2vhf.meshanalyzer.core.draftOf
import com.pt2vhf.meshanalyzer.core.leftBy
import com.pt2vhf.meshanalyzer.core.obstacleTo
import com.pt2vhf.meshanalyzer.core.positionNotes
import com.pt2vhf.meshanalyzer.core.posixOf
import com.pt2vhf.meshanalyzer.core.readySetupsFor
import com.pt2vhf.meshanalyzer.core.slotsToShow
import com.pt2vhf.meshanalyzer.core.tell
import com.pt2vhf.meshanalyzer.core.with
import java.time.Instant
import java.time.ZoneId

internal val Danger.warning
    get() = when (this) {
        Danger.REGION -> R.string.danger_region
        Danger.CHANNEL -> R.string.danger_channel
        Danger.BLUETOOTH -> R.string.danger_bluetooth
        Danger.CABLE -> R.string.danger_cable
        Danger.KEYS -> R.string.danger_keys
        Danger.REMOTE -> R.string.danger_remote
        Danger.ADMIN -> R.string.danger_admin
    }

/** Everything that can be set in the connected radio, in groups, with one button that writes it all. */
@Composable
fun DevicePage(app: AnalyzerApp, editor: DeviceEditor) {
    val radio by RecorderService.mesh.collectAsStateWithLifecycle()
    val coverageOnly by app.settings.coverageOnly.on.collectAsStateWithLifecycle()
    val state by editor.state.collectAsStateWithLifecycle()
    LaunchedEffect(radio?.ownNode) { if (radio != null && (state.setup == null || state.node != radio?.ownNode)) editor.read() }
    if (radio == null && state.work == null) Text(stringResource(if (coverageOnly) R.string.device_coverage_only else R.string.device_offline))
    (radio as? MeshCoreRadio)?.let { CoreDevice(it.device, it::advertise, it::restart) }
    DeviceContents(state, radio != null, editor)
}

@Composable
internal fun DeviceContents(state: DeviceState, isConnected: Boolean, editor: DeviceEditor) {
    var open by rememberSaveable { mutableStateOf<SettingGroup?>(null) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    state.result?.let { Result(it) }
    if (state.readFailed) Text(stringResource(R.string.device_read_failed), color = MaterialTheme.colorScheme.error)
    state.work?.let { work ->
        Text(
            stringResource(
                when (work) {
                    DeviceWork.READING -> R.string.device_reading
                    DeviceWork.WRITING -> R.string.device_writing
                    DeviceWork.RETURNING -> R.string.device_returning
                    DeviceWork.CHECKING -> R.string.device_checking
                },
            ),
        )
        if (work == DeviceWork.READING) LinearProgressIndicator({ state.step }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    val isFree = state.work == null && isConnected
    val setup = state.setup
    if (setup == null) {
        if (isFree) OutlinedButton(onClick = editor::read) { Text(stringResource(R.string.device_read)) }
        return
    }
    val changes = remember(setup, state.draft) { changesIn(setup, state.draft) }
    val obstacle = remember(setup, changes) { obstacleTo(setup, changes) }
    Text(stringResource(R.string.device_text), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { reviewing = true }, enabled = isFree && changes.isNotEmpty() && obstacle == null) { Text(stringResource(R.string.save)) }
        if (changes.isEmpty()) TextButton(onClick = editor::read, enabled = isFree) { Text(stringResource(R.string.device_read_again)) }
        else TextButton(onClick = editor::discard, enabled = state.work == null) { Text(stringResource(R.string.device_discard)) }
    }
    if (changes.isNotEmpty()) Text(pluralStringResource(R.plurals.device_changes, changes.size, changes.size), style = MaterialTheme.typography.bodySmall)
    obstacle?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    var ready by rememberSaveable { mutableStateOf<ReadySetup?>(null) }
    if (state.work == null) ReadySetups(setup) {
        ready = it
        editor.fill(draftOf(it, setup, posixOf(ZoneId.systemDefault(), Instant.now())))
        reviewing = true
    }
    val slots = remember(setup, state.draft) { setup.core?.let { slotsToShow(it, state.draft) }.orEmpty() }
    for (group in SettingGroup.entries) {
        val settings = deviceSettings.filter { it.group == group && (it.slot == null || it.slot in slots) && it.of(setup) != null }.ifEmpty { null } ?: continue
        HorizontalDivider()
        val changed = changes.count { it.setting.group == group }
        Row(
            Modifier.fillMaxWidth().clickable { open = if (open == group) null else group }.padding(vertical = 10.dp),
            Arrangement.SpaceBetween,
        ) {
            Text(group.label + if (changed > 0) " ($changed)" else "", style = MaterialTheme.typography.titleMedium)
            Text(if (open == group) "▴" else "▾")
        }
        if (open == group && group == SettingGroup.CHANNELS) PositionNotes(setup, changes)
        if (open == group) for (setting in settings) SettingField(setting.label, setting.kind, setting.of(setup).orEmpty(), state.draft[setting.id], state.work == null) { editor.type(setting.id, it) }
    }
    fun endReview() {
        reviewing = false
        ready = null
    }
    if (reviewing) Review(setup, changes, ready, isFree && obstacle == null, ::endReview) {
        endReview()
        editor.save()
    }
}

/** The setups that need no choosing, one tap each. Nothing is written before the person sees what changes. */
@Composable
private fun ReadySetups(setup: RadioSetup, onPick: (ReadySetup) -> Unit) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().clickable { isOpen = !isOpen }.padding(vertical = 10.dp), Arrangement.SpaceBetween) {
        Text(stringResource(R.string.ready_setups), style = MaterialTheme.typography.titleMedium)
        Text(if (isOpen) "▴" else "▾")
    }
    if (!isOpen) return
    Text(stringResource(if (setup.core == null) R.string.ready_setups_text else R.string.ready_setups_core), style = MaterialTheme.typography.bodySmall)
    for (ready in readySetupsFor(setup)) {
        OutlinedButton(onClick = { onPick(ready) }, Modifier.fillMaxWidth()) { Text(ready.label) }
        Text(ready.text, style = MaterialTheme.typography.bodySmall)
    }
}

/** What to know of the position in the channels, as they would be with [changes]. */
@Composable
private fun PositionNotes(setup: RadioSetup, changes: List<Change>) {
    val notes = remember(setup, changes) { positionNotes(setup.with(changes.filter { it.setting.accepts(it.after) })) }
    for (note in notes) Text(note, style = MaterialTheme.typography.bodySmall)
}

/** What the radio [has] or the person typed. [typed] is null while nobody has touched it, and [onType] gets null for going back to that. */
@Composable
internal fun SettingField(label: String, kind: Kind, has: String, typed: String?, isOn: Boolean, onType: (String?) -> Unit) {
    val value = typed ?: has
    when (kind) {
        Kind.Switch -> SwitchRow(label, value.toBoolean()) { if (isOn) onType(it.toString()) }
        is Kind.OneOf -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Box {
                var choosing by remember { mutableStateOf(false) }
                TextButton(onClick = { choosing = true }, enabled = isOn) { Text(kind.tell(value) + " ▾") }
                DropdownMenu(choosing, { choosing = false }) {
                    for ((each, name) in kind.options) {
                        DropdownMenuItem({ Text(name) }, {
                            choosing = false
                            onType(each)
                        })
                    }
                }
            }
        }
        is Kind.Secret -> OutlinedTextField(
            typed.orEmpty(), { onType(it.ifEmpty { null }) }, Modifier.fillMaxWidth(), isOn,
            label = { Text(label) },
            supportingText = { Text(stringResource(if (has.isEmpty()) R.string.secret_none else R.string.secret_kept)) },
            isError = typed != null && !kind.accepts(typed),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true,
        )
        else -> OutlinedTextField(
            value, { onType(it) }, Modifier.fillMaxWidth(), isOn,
            label = { Text(label) },
            isError = !kind.accepts(value),
            visualTransformation = VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = when {
                    kind is Kind.Whole && kind.range.first >= 0 -> KeyboardType.Number
                    kind is Kind.Decimal && kind.from >= 0 -> KeyboardType.Decimal
                    else -> KeyboardType.Text
                },
            ),
            singleLine = true,
        )
    }
}

@Composable
private fun Review(setup: RadioSetup, changes: List<Change>, ready: ReadySetup?, canSave: Boolean, onDismiss: () -> Unit, onSave: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(ready?.label ?: stringResource(R.string.device_review)) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (danger in changes.mapNotNull { it.setting.danger }.distinct()) Text(stringResource(danger.warning), color = MaterialTheme.colorScheme.error)
            if (ready != null && !ready.isCore) for (left in leftBy(setup)) Text(left, color = MaterialTheme.colorScheme.error)
            if (changes.isEmpty()) return@Column Text(stringResource(R.string.ready_same))
            ChangeList(changes)
            if (changes.any { it.setting.group == SettingGroup.CHANNELS }) PositionNotes(setup, changes)
            Text(stringResource(R.string.device_restart), style = MaterialTheme.typography.bodySmall)
        }
    },
    confirmButton = { TextButton(onClick = onSave, enabled = canSave && changes.isNotEmpty()) { Text(stringResource(R.string.device_write)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)

@Composable
private fun ChangeList(changes: List<Change>) {
    for (change in changes) {
        val setting = change.setting
        val to = if (setting.kind is Kind.Secret) stringResource(R.string.secret_new) else stringResource(R.string.device_change, setting.tell(change.before), setting.tell(change.after))
        Text("${setting.group.label}, ${setting.label}: $to", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Result(result: SaveResult) {
    if (!result.isKnown) {
        Text(stringResource(R.string.device_unknown), color = MaterialTheme.colorScheme.error)
        return ChangeList(result.missing)
    }
    if (result.missing.isEmpty()) return Text(stringResource(R.string.device_saved), color = MaterialTheme.colorScheme.primary)
    Text(stringResource(R.string.device_missing), color = MaterialTheme.colorScheme.error)
    ChangeList(result.missing)
    if (result.written.isEmpty()) return
    Text(stringResource(R.string.device_written))
    ChangeList(result.written)
}
