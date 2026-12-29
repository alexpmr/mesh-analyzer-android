package com.pt2vhf.meshanalyzer

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.distanceM
import com.pt2vhf.meshanalyzer.core.nodeId
import com.pt2vhf.meshanalyzer.core.plain

/** From where distances are measured. */
data class Origin(val lat: Double, val lon: Double, val isRadio: Boolean)

/** What the table of nodes can tell, as in the version for computers. The name is always there, so it is no column. */
enum class NodeColumn(@param:StringRes val label: Int, val width: Dp) {
    HEARD(R.string.fact_heard, 104.dp),
    HOPS(R.string.fact_hops, 72.dp),
    BATTERY(R.string.fact_battery, 80.dp),
    DISTANCE(R.string.column_distance, 88.dp),
    SNR(R.string.column_snr, 72.dp),
    NICKNAME(R.string.nickname, 128.dp),
    LONG_NAME(R.string.column_long_name, 160.dp),
    SHORT_NAME(R.string.fact_short, 96.dp),
    KEY(R.string.fact_key, 72.dp),
    ROLE(R.string.fact_role, 128.dp),
    HARDWARE(R.string.fact_hardware, 164.dp),
    VOLTAGE(R.string.column_voltage, 80.dp),
    PLACED(R.string.column_placed, 112.dp),
    PRESENCE(R.string.presence, 136.dp),
    ID(R.string.fact_id, 104.dp),
    ;

    /** What the column is put in order by; null goes last whichever way. */
    fun value(node: NodeFacts, from: Origin?): Comparable<*>? = when (this) {
        HEARD -> node.heardAt
        HOPS -> node.hops
        BATTERY -> node.battery
        DISTANCE -> node.distanceFrom(from)
        SNR -> node.snr
        NICKNAME -> node.nickname?.plain()
        LONG_NAME -> node.longName?.plain()
        SHORT_NAME -> node.shortName?.plain()
        KEY -> if (node.hasKey) 1 else null
        ROLE -> node.role
        HARDWARE -> node.hardware
        VOLTAGE -> node.voltage
        PLACED -> node.placedAt
        PRESENCE -> if (node.silences > 0) -node.silences.toLong() else node.answeredAt
        ID -> node.num.toLong() and 0xFFFFFFFFL
    }

    fun text(context: Context, node: NodeFacts, from: Origin?): String? = when (this) {
        HEARD -> node.heardAt?.let { context.ago(it).toString() }
        HOPS -> node.hops?.toString()
        BATTERY -> node.battery?.let { context.batteryText(it) }
        DISTANCE -> node.distanceFrom(from)?.let { if (it < 1_000) context.getString(R.string.metres, it.toInt()) else context.getString(R.string.kilometres, it / 1_000) }
        SNR -> node.snr?.let { "%.1f dB".format(it) }
        NICKNAME -> node.nickname
        LONG_NAME -> node.longName
        SHORT_NAME -> node.shortName
        KEY -> if (node.hasKey) context.getString(R.string.yes) else null
        ROLE -> node.role?.replace('_', ' ')
        HARDWARE -> node.hardware?.replace('_', ' ')
        VOLTAGE -> node.voltage?.let { context.getString(R.string.volts, it) }
        PLACED -> node.placedAt?.let { context.ago(it).toString() }
        PRESENCE -> context.presenceText(node)
        ID -> nodeId(node.num)
    }

    companion object {
        val usual get() = setOf(HEARD, HOPS, BATTERY, DISTANCE, SNR)
    }
}

private fun NodeFacts.distanceFrom(from: Origin?): Double? {
    return distanceM((from ?: return null).lat, from.lon, lat ?: return null, lon ?: return null)
}

fun Context.batteryText(percent: Int) = if (percent > 100) getString(R.string.powered) else getString(R.string.percent, percent)

/** What the checks of presence have to tell; null when there were none. */
fun Context.presenceText(node: NodeFacts): String? = when {
    node.silences > 0 -> getString(R.string.presence_silent, node.silences)
    else -> node.answeredAt?.let { getString(R.string.presence_answered, ago(it)) }
}

/** In the order of [column], with the nodes that do not tell it at the end either way, and the latest heard first among equals. */
fun List<NodeFacts>.inOrder(column: NodeColumn, up: Boolean, from: Origin?): List<NodeFacts> {
    val (known, unknown) = map { it to column.value(it, from) }.partition { it.second != null }
    val order = Comparator<Pair<NodeFacts, Comparable<*>?>> { one, other -> compareValues(one.second, other.second) }
    return (known.sortedWith(if (up) order else order.reversed()) + unknown).map { it.first }
}

private val NAME_WIDTH = 132.dp
private val PICTURE_SIZE = 24.dp

@Composable
fun NodesScreen(app: AnalyzerApp, picked: Set<Int>?, setPicked: (Set<Int>?) -> Unit, onSettings: () -> Unit, onMenu: (Int) -> Unit, onNode: (Int) -> Unit) {
    val nodes by remember { app.mesh.watch { nodes() } }.collectAsStateWithLifecycle(null)
    val own by app.settings.ownNode.collectAsStateWithLifecycle()
    val place by RecorderService.place.collectAsStateWithLifecycle()
    val onlineOnly by app.settings.onlineOnly.on.collectAsStateWithLifecycle()
    val columns by app.settings.nodeColumns.value.collectAsStateWithLifecycle()
    val order by app.settings.nodeOrder.value.collectAsStateWithLifecycle()
    val up by app.settings.nodeOrderUp.on.collectAsStateWithLifecycle()
    var search by rememberSaveable { mutableStateOf("") }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var repeaters by rememberSaveable { mutableStateOf(false) }
    var erasing by rememberSaveable { mutableStateOf(false) }
    val left by remember(own) { app.mesh.watch { own?.let { toForget(it).size } ?: 0 } }.collectAsStateWithLifecycle(0)
    if (erasing && picked != null) EraseDialog(app, nodes.orEmpty().filter { it.num in picked }) {
        erasing = false
        if (it) setPicked(null)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        val all = nodes ?: return@Column
        val now = System.currentTimeMillis()
        val radio = all.find { it.num == own }
        val lat = radio?.lat
        val lon = radio?.lon
        val origin = if (lat != null && lon != null) Origin(lat, lon, isRadio = true) else place?.let { Origin(it.lat, it.lon, isRadio = false) }
        val wanted = search.trim().plain()
        val found = all.filter { (!onlineOnly || it.isOnline(now) || it.num == own) && it.matches(wanted) }
        Heading(stringResource(R.string.nodes), stringResource(R.string.count_of, found.size, all.size), onSettings)
        if (all.isEmpty()) return@Column EmptyMesh(app, R.string.nodes_none)
        OutlinedTextField(
            search,
            { search = it },
            Modifier.fillMaxWidth().padding(top = 4.dp),
            placeholder = { Text(stringResource(R.string.nodes_search)) },
            singleLine = true,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
            FilterChip(!onlineOnly, { app.settings.onlineOnly.set(false) }, { Text(stringResource(R.string.kind_all)) })
            FilterChip(onlineOnly, { app.settings.onlineOnly.set(true) }, { Text(stringResource(R.string.online)) })
            TextButton(onClick = { choosing = true }) { Text(stringResource(R.string.columns)) }
            TextButton(onClick = { repeaters = true }) { Text(stringResource(R.string.repeaters)) }
            if (picked == null) TextButton(onClick = { setPicked(emptySet()) }) { Text(stringResource(R.string.pick)) }
        }
        if (picked != null) PickBar(found.filter { it.num != own }, picked, setPicked) { erasing = true }
        if (left > 0) Text(pluralStringResource(R.plurals.nodes_to_forget, left, left), style = MaterialTheme.typography.bodySmall)
        if (NodeColumn.DISTANCE in columns) {
            val from = when (origin?.isRadio) {
                true -> R.string.distance_from_radio
                false -> R.string.distance_from_phone
                null -> R.string.distance_unknown
            }
            Text(stringResource(from), style = MaterialTheme.typography.labelSmall)
        }
        // The names stay while the rest moves sideways, all rows together.
        val sideways = rememberScrollState()
        val shown = NodeColumn.entries.filter { it in columns }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.column_name), Modifier.width(NAME_WIDTH + 40.dp).padding(start = 40.dp), style = MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(sideways)) {
                for (column in shown) {
                    val arrow = if (column != order) "" else if (up) " ▲" else " ▼"
                    Text(
                        stringResource(column.label) + arrow,
                        Modifier.width(column.width).clickable {
                            // Closest and first in the alphabet to begin with, but the latest and the strongest.
                            val startsUp = column in listOf(NodeColumn.DISTANCE, NodeColumn.HOPS, NodeColumn.NICKNAME, NodeColumn.LONG_NAME, NodeColumn.SHORT_NAME, NodeColumn.ROLE, NodeColumn.HARDWARE, NodeColumn.ID)
                            app.settings.nodeOrderUp.set(if (column == order) !up else startsUp)
                            app.settings.nodeOrder.set(column)
                        }.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        HorizontalDivider()
        val rows = remember(found, order, up, origin) { found.inOrder(order, up, origin) }
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { it.num }) { node ->
                Row(
                    Modifier.fillMaxWidth().then(if (node.num == own) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) else Modifier)
                        .combinedClickable(onLongClickLabel = stringResource(R.string.node_actions), onLongClick = { onMenu(node.num) }) {
                            if (picked == null) onNode(node.num) else if (node.num != own) setPicked(if (node.num in picked) picked - node.num else picked + node.num)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (picked != null) Checkbox(node.num in picked, null, Modifier.size(40.dp), enabled = node.num != own)
                    else Star(node.isFavorite, node.title) { RecorderService.setFavorite(app, node.num, !node.isFavorite) }
                    Column(Modifier.width(NAME_WIDTH).padding(vertical = 6.dp).padding(end = 8.dp)) {
                        Text(node.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        val short = if (node.num == own) stringResource(R.string.your_radio) else node.shortName ?: nodeId(node.num)
                        Text(short, maxLines = 1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.horizontalScroll(sideways), verticalAlignment = Alignment.CenterVertically) {
                        for (column in shown) {
                            val hasPicture = column == NodeColumn.HARDWARE && node.hardware != null
                            if (hasPicture) RadioPicture(node.hardware, PICTURE_SIZE, Modifier.padding(end = 4.dp))
                            Text(
                                column.text(LocalContext.current, node, origin) ?: "—",
                                Modifier.width(if (hasPicture) column.width - PICTURE_SIZE - 4.dp else column.width).padding(end = 8.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
    if (repeaters) RepeatersDialog(app, onNode) { repeaters = false }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.columns)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { ColumnOptions(app.settings) } },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}

/** Whether any name, the number, the role or the hardware has [wanted], which is [plain]. */
fun NodeFacts.matches(wanted: String) =
    wanted.isEmpty() || listOfNotNull(nickname, longName, shortName, nodeId(num), hardware?.replace('_', ' '), role).any { wanted in it.plain() }

@Composable
fun Star(isOn: Boolean, name: String, onClick: () -> Unit) {
    val label = stringResource(if (isOn) R.string.unfavorite else R.string.favorite, name)
    IconButton(onClick, Modifier.size(40.dp).semantics { contentDescription = label }) {
        Text(if (isOn) "★" else "☆", color = if (isOn) Color(0xFFFACC15) else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 20.sp)
    }
}

/** Which columns the table of nodes has. */
@Composable
fun ColumnOptions(settings: Settings) {
    val columns by settings.nodeColumns.value.collectAsStateWithLifecycle()
    for (column in NodeColumn.entries) {
        SwitchRow(stringResource(column.label), column in columns) { on -> settings.nodeColumns.set(if (on) columns + column else columns - column) }
    }
}
