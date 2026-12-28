package com.pt2vhf.meshanalyzer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.asksFor
import com.pt2vhf.meshanalyzer.core.canWrite
import com.pt2vhf.meshanalyzer.core.isRoom
import com.pt2vhf.meshanalyzer.core.takesOrders

/** What can be done with a node, for a long press on it in the list or on the map. */
@Composable
fun NodeMenu(app: AnalyzerApp, num: Int, onShow: (lat: Double, lon: Double) -> Unit, onWrite: () -> Unit, onDetails: () -> Unit, onPick: () -> Unit, onDismiss: () -> Unit) {
    val names by remember { app.mesh.watch { nodes().associateBy { it.num } } }.collectAsStateWithLifecycle(null)
    val hidden by remember { app.mesh.watch { hidden() } }.collectAsStateWithLifecycle(emptySet())
    val own by app.settings.ownNode.collectAsStateWithLifecycle()
    val radio by RecorderService.mesh.collectAsStateWithLifecycle()
    val asked by RecorderService.questions.asked.collectAsStateWithLifecycle()
    val node = (names ?: return)[num]
    var naming by rememberSaveable(num) { mutableStateOf(false) }
    var managing by rememberSaveable(num) { mutableStateOf(false) }
    var erasing by rememberSaveable(num) { mutableStateOf(false) }
    var blocking by rememberSaveable(num) { mutableStateOf(false) }
    var reporting by rememberSaveable(num) { mutableStateOf(false) }
    val isBlocked = num in hidden
    val core = radio as? MeshCoreRadio
    if (managing && core != null) return RemoteDialog(core, num, names.orEmpty(), onDismiss)
    if (erasing && node != null) return EraseDialog(app, listOf(node)) { onDismiss() }
    if (blocking) return BlockDialog(app, num, names.orEmpty().titleOf(num), onDismiss)
    if (reporting) return ReportDialog(app, num, names.orEmpty().titleOf(num), message = null, onDismiss)
    if (naming) return NicknameDialog(app, num, node?.nickname, onDismiss)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(names.orEmpty().titleOf(num)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val lat = node?.lat
                val lon = node?.lon
                Item(stringResource(if (node?.nickname == null) R.string.nickname_give else R.string.nickname_change)) { naming = true }
                if (num != own) {
                    Item(stringResource(if (node?.isFavorite == true) R.string.menu_unfavorite else R.string.menu_favorite)) {
                        RecorderService.setFavorite(app, num, node?.isFavorite != true)
                        onDismiss()
                    }
                    if (!isBlocked && canWrite(names.orEmpty()[own], node)) Item(stringResource(if (node?.isRoom == true) R.string.room_open else R.string.write), onClick = onWrite)
                    if (core != null && node?.takesOrders == true) Item(stringResource(R.string.remote)) { managing = true }
                }
                if (lat != null && lon != null) Item(stringResource(R.string.see_on_map)) { onShow(lat, lon) }
                Item(stringResource(R.string.menu_details), onClick = onDetails)
                if (num != own && node != null) {
                    Item(stringResource(R.string.pick), onClick = onPick)
                    Item(stringResource(R.string.erase_node)) { erasing = true }
                }
                if (num != own) {
                    Item(stringResource(if (isBlocked) R.string.unblock else R.string.block)) {
                        if (isBlocked) {
                            RecorderService.setBlocked(app, num, false)
                            onDismiss()
                        } else blocking = true
                    }
                    Item(stringResource(R.string.report)) { reporting = true }
                }
                val asks = asksFor(names.orEmpty()[own], node)
                if (num == own || asks.isEmpty()) return@Column
                HorizontalDivider()
                val connected = radio
                val isFree = connected != null && asked.values.none { it.isPending && !it.isAuto }
                for (ask in asks) Item(stringResource(R.string.menu_ask, stringResource(ask.label)), isFree) {
                    if (connected != null) RecorderService.ask(connected, num, ask)
                    // The answer shows up there, or in a window of its own.
                    if (ask.hasWindow) onDismiss() else onDetails()
                }
                if (connected == null) Text(stringResource(R.string.ask_offline), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun Item(text: String, isOn: Boolean = true, onClick: () -> Unit) = Text(
    text,
    Modifier.fillMaxWidth().clickable(isOn, role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
    color = if (isOn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
)
