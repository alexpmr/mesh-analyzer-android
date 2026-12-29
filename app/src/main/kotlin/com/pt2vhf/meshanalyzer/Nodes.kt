package com.pt2vhf.meshanalyzer

import android.content.Context
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.LinkKind
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.canWrite
import com.pt2vhf.meshanalyzer.core.isRoom
import com.pt2vhf.meshanalyzer.core.takesOrders
import com.pt2vhf.meshanalyzer.core.nodeId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull

private const val MAX_NICKNAME = 40

/** What [read] gives, again whenever the network changes, and at least once a minute because time passes too. */
fun <T> MeshStore.watch(read: MeshStore.() -> T): Flow<T> = flow {
    while (true) {
        val seen = version.value
        emit(read())
        delay(1_000)
        withTimeoutOrNull(60_000) { version.first { it != seen } }
    }
}.flowOn(Dispatchers.IO)

fun Context.ago(time: Long): CharSequence = System.currentTimeMillis().let { now ->
    if (now - time < DateUtils.MINUTE_IN_MILLIS) getString(R.string.just_now) else DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS)
}

/** What the person calls the node, or the longest name known for it. */
val NodeFacts.title: String get() = nickname ?: longName ?: nodeId(num)

fun Map<Int, NodeFacts>.titleOf(num: Int) = this[num]?.title ?: nodeId(num)

@Composable
fun Heading(title: String, detail: String?, onSettings: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
    if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium)
    SettingsButton(onSettings)
}

@Composable
fun SettingsButton(onClick: () -> Unit) = IconButton(onClick) { Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings)) }

/** What a screen of the network says while it has nothing to show. */
@Composable
fun EmptyMesh(app: AnalyzerApp, @StringRes text: Int) {
    val coverageOnly by app.settings.coverageOnly.on.collectAsStateWithLifecycle()
    Text(stringResource(if (coverageOnly) R.string.mesh_off else text), Modifier.padding(vertical = 16.dp))
}

/** How the node was last heard; null when it is not known. */
@Composable
private fun wayText(node: NodeFacts): String? {
    val hops = node.hops
    return when {
        node.viaMqtt -> stringResource(R.string.by_mqtt)
        hops == null -> null
        hops == 0 -> node.snr?.let { stringResource(R.string.direct_snr, it) } ?: stringResource(R.string.direct)
        else -> pluralStringResource(R.plurals.hops, hops, hops)
    }
}

private class NodeDetails(val node: NodeFacts?, val links: List<SeenLink>, val names: Map<Int, NodeFacts>, val isBlocked: Boolean)

@Composable
fun NodeDialog(app: AnalyzerApp, num: Int, onShow: (lat: Double, lon: Double) -> Unit, onWrite: () -> Unit, onRoute: (FoundRoute) -> Unit, onAnalyze: (LinkEnd) -> Unit, onDismiss: () -> Unit) {
    val details by remember(num) {
        app.mesh.watch {
            val all = nodes().associateBy { it.num }
            NodeDetails(all[num], links(0).filter { it.link.a == num || it.link.b == num }, all, num in hidden())
        }
    }.collectAsStateWithLifecycle(null)
    val own by app.settings.ownNode.collectAsStateWithLifecycle()
    val shown = details ?: return
    val node = shown.node
    val lat = node?.lat
    val lon = node?.lon
    var naming by rememberSaveable(num) { mutableStateOf(false) }
    var charts by rememberSaveable(num) { mutableStateOf(false) }
    var managing by rememberSaveable(num) { mutableStateOf(false) }
    var blocking by rememberSaveable(num) { mutableStateOf(false) }
    var reporting by rememberSaveable(num) { mutableStateOf(false) }
    val radio by RecorderService.mesh.collectAsStateWithLifecycle()
    val core = radio as? MeshCoreRadio
    if (managing && core != null) return RemoteDialog(core, num, shown.names) { managing = false }
    if (blocking) return BlockDialog(app, num, node?.title ?: nodeId(num)) { blocking = false }
    if (reporting) return ReportDialog(app, num, node?.title ?: nodeId(num), message = null) { reporting = false }
    if (naming) return NicknameDialog(app, num, node?.nickname) { naming = false }
    if (charts) return ChartsDialog(app, num, node?.title ?: nodeId(num)) { charts = false }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(node?.title ?: nodeId(num), Modifier.weight(1f))
                if (num != own) Star(node?.isFavorite == true, node?.title ?: nodeId(num)) { RecorderService.setFavorite(app, num, node?.isFavorite != true) }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val context = LocalContext.current
                FlowRow {
                    TextButton(onClick = { naming = true }) { Text(stringResource(if (node?.nickname == null) R.string.nickname_give else R.string.nickname_change)) }
                    TextButton(onClick = { charts = true }) { Text(stringResource(R.string.charts)) }
                    node?.end?.takeIf { num != own }?.let { end -> TextButton(onClick = { onAnalyze(end) }) { Text(stringResource(R.string.link_analysis)) } }
                    if (num != own && core != null && node?.takesOrders == true) TextButton(onClick = { managing = true }) { Text(stringResource(R.string.remote)) }
                    if (num != own) {
                        TextButton(onClick = { if (shown.isBlocked) RecorderService.setBlocked(app, num, false) else blocking = true }) {
                            Text(stringResource(if (shown.isBlocked) R.string.unblock else R.string.block))
                        }
                        TextButton(onClick = { reporting = true }) { Text(stringResource(R.string.report)) }
                    }
                }
                if (shown.isBlocked) Text(stringResource(R.string.blocked_node), color = MaterialTheme.colorScheme.error)
                Fact(R.string.column_long_name, node?.longName?.takeIf { node.nickname != null })
                Fact(R.string.fact_id, nodeId(num))
                Fact(R.string.fact_short, node?.shortName)
                node?.hardware?.let {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioPicture(it, 56.dp)
                        Fact(R.string.fact_hardware, it.replace('_', ' '))
                    }
                }
                Fact(R.string.fact_role, node?.role?.replace('_', ' '))
                Fact(R.string.fact_key, stringResource(R.string.yes).takeIf { node?.hasKey == true })
                if (num != own) {
                    Fact(R.string.fact_heard, node?.heardAt?.let { context.ago(it).toString() } ?: stringResource(R.string.never_heard))
                    Fact(R.string.fact_way, node?.let { wayText(it) })
                    Fact(R.string.presence, node?.let { context.presenceText(it) })
                }
                val voltage = node?.voltage?.let { stringResource(R.string.volts, it) }
                val battery = node?.battery?.let { context.batteryText(it) }
                Fact(R.string.fact_battery, listOfNotNull(battery, voltage).joinToString(" · ").ifEmpty { null })
                if (lat != null && lon != null) {
                    Fact(R.string.fact_place, "%.5f, %.5f".format(Locale.ROOT, lat, lon))
                    Fact(R.string.column_placed, node.placedAt?.let { context.ago(it).toString() })
                    Fact(R.string.fact_altitude, node.altitudeM?.let { stringResource(R.string.metres, it) })
                }
                HorizontalDivider()
                if (num != own) {
                    AskNode(own, num, shown.names, onRoute)
                    HorizontalDivider()
                }
                Section(R.string.links)
                if (shown.links.isEmpty()) Text(stringResource(R.string.links_none), style = MaterialTheme.typography.bodySmall)
                for ((link, seenAt) in shown.links.take(30)) {
                    val other = shown.names.titleOf(if (link.a == num) link.b else link.a)
                    val snr = link.snr?.let { stringResource(R.string.snr, it) }
                    Column {
                        Text(other)
                        Text(
                            listOfNotNull(stringResource(link.kind.label), snr, context.ago(seenAt)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = {
            Row {
                if (num != own && !shown.isBlocked && canWrite(shown.names[own], node)) TextButton(onClick = onWrite) { Text(stringResource(if (node?.isRoom == true) R.string.room_open else R.string.write)) }
                if (lat != null && lon != null) TextButton(onClick = { onShow(lat, lon) }) { Text(stringResource(R.string.see_on_map)) }
            }
        },
    )
}

/** A name for the node that only this phone sees. */
@Composable
internal fun NicknameDialog(app: AnalyzerApp, num: Int, current: String?, onDone: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(current.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.nickname)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(MAX_NICKNAME) }, Modifier.fillMaxWidth(), singleLine = true)
                Text(stringResource(R.string.nickname_text), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                RecorderService.setNickname(app, num, name.trim().ifEmpty { null })
                onDone()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun Fact(@StringRes name: Int, value: String?) {
    if (value != null) Fact(stringResource(name), value)
}

@Composable
fun Fact(name: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(name, Modifier.weight(0.4f), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        Text(value, Modifier.weight(0.6f), style = MaterialTheme.typography.bodyMedium)
    }
}

private val LinkKind.label
    @StringRes get() = when (this) {
        LinkKind.DIRECT -> R.string.link_direct
        LinkKind.NEIGHBOR -> R.string.link_neighbor
        LinkKind.ROUTE -> R.string.link_route
        LinkKind.MQTT -> R.string.link_mqtt
    }
