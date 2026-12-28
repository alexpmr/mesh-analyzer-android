package com.pt2vhf.meshanalyzer

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pt2vhf.meshanalyzer.core.NodeFacts

private const val LONG_SILENT_MS = 30L * 24 * 60 * 60_000
private const val MAX_NAMED = 12

/** A quick way to pick the nodes that are likely not to be wanted. */
internal enum class Pick(@param:StringRes val label: Int, val has: (NodeFacts, Long) -> Boolean) {
    // Without the time nobody knows whether it was long ago.
    SILENT(R.string.pick_silent, { node, now -> node.heardAt?.let { now - it > LONG_SILENT_MS } == true }),
    MQTT(R.string.pick_mqtt, { node, _ -> node.viaMqtt }),
    NAMELESS(R.string.pick_nameless, { node, _ -> node.longName == null && node.nickname == null }),
    LISTED(R.string.pick_listed, { _, _ -> true }),
}

/** What can be done while nodes are being picked in the table. [listed] are the ones that it shows. */
@Composable
internal fun PickBar(listed: List<NodeFacts>, picked: Set<Int>, set: (Set<Int>?) -> Unit, onErase: () -> Unit) = Column {
    Text(pluralStringResource(R.plurals.picked, picked.size, picked.size), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.pick_text), style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (pick in Pick.entries) TextButton(onClick = {
            val now = System.currentTimeMillis()
            set(picked + listed.filter { pick.has(it, now) }.map { it.num })
        }) { Text(stringResource(pick.label)) }
        TextButton(onClick = onErase, enabled = picked.isNotEmpty()) { Text(stringResource(R.string.erase_nodes), color = if (picked.isEmpty()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error) }
        TextButton(onClick = { set(null) }) { Text(stringResource(R.string.cancel)) }
    }
}

/** Asks before erasing [nodes]. The favorites among many stay, unless the person says otherwise. */
@Composable
internal fun EraseDialog(app: AnalyzerApp, nodes: List<NodeFacts>, onDone: (isErased: Boolean) -> Unit) {
    val favorites = nodes.count { it.isFavorite }
    var withFavorites by rememberSaveable { mutableStateOf(nodes.size == 1) }
    var fromRadio by rememberSaveable { mutableStateOf(true) }
    var withTalks by rememberSaveable { mutableStateOf(false) }
    val erased = nodes.filter { withFavorites || !it.isFavorite }
    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text(pluralStringResource(R.plurals.erase_nodes_title, erased.size, erased.size)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                val names = erased.take(MAX_NAMED).joinToString { it.title }
                Text(if (erased.size > MAX_NAMED) stringResource(R.string.erase_nodes_more, names, erased.size - MAX_NAMED) else names)
                if (favorites > 0 && nodes.size > 1) SwitchRow(pluralStringResource(R.plurals.erase_favorites, favorites, favorites), withFavorites) { withFavorites = it }
                SwitchRow(stringResource(R.string.erase_from_radio), fromRadio) { fromRadio = it }
                Text(stringResource(R.string.erase_from_radio_text), style = MaterialTheme.typography.bodySmall)
                SwitchRow(stringResource(R.string.erase_talks), withTalks) { withTalks = it }
                Text(stringResource(R.string.erase_nodes_text), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    RecorderService.eraseNodes(app, erased.map { it.num }, fromRadio, withTalks)
                    onDone(true)
                },
                enabled = erased.isNotEmpty(),
            ) { Text(stringResource(R.string.erase)) }
        },
        dismissButton = { TextButton(onClick = { onDone(false) }) { Text(stringResource(R.string.cancel)) } },
    )
}
