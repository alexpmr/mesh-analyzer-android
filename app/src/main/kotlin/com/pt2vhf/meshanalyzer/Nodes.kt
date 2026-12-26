package com.pt2vhf.meshanalyzer

import android.content.Context
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.LinkKind
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.nodeId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.Locale

private val marks = Regex("\\p{Mn}+")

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

/** The longest name known for a node. */
val NodeFacts.title: String get() = longName ?: nodeId(num)

fun Map<Int, NodeFacts>.titleOf(num: Int) = this[num]?.title ?: nodeId(num)

/** Without accents or capitals, for searching. */
fun String.plain() = Normalizer.normalize(this, Normalizer.Form.NFD).replace(marks, "").lowercase()

@Composable
fun NodesScreen(app: AnalyzerApp, onNode: (Int) -> Unit) {
    val nodes by remember { app.mesh.watch { nodes() } }.collectAsStateWithLifecycle(null)
    val own by app.settings.ownNode.collectAsStateWithLifecycle()
    var search by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val all = nodes ?: return@Column
        val wanted = search.trim().plain()
        val found = all.filter { node -> listOfNotNull(node.longName, node.shortName, nodeId(node.num)).any { wanted in it.plain() } }
        Heading(stringResource(R.string.nodes), stringResource(R.string.count_of, found.size, all.size))
        if (all.isEmpty()) return@Column EmptyMesh(app, R.string.nodes_none)
        OutlinedTextField(
            search,
            { search = it },
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            placeholder = { Text(stringResource(R.string.nodes_search)) },
            singleLine = true,
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(found, key = { it.num }) { node ->
                NodeRow(node, node.num == own) { onNode(node.num) }
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun Heading(title: String, detail: String?) = Row(
    Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
) {
    Text(title, Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineSmall)
    if (detail != null) Text(detail, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium)
}

/** What a screen of the network says while it has nothing to show. */
@Composable
fun EmptyMesh(app: AnalyzerApp, @StringRes text: Int) {
    val coverageOnly by app.settings.coverageOnly.on.collectAsStateWithLifecycle()
    Text(stringResource(if (coverageOnly) R.string.mesh_off else text), Modifier.padding(vertical = 16.dp))
}

@Composable
fun NodeTag(node: NodeFacts?, num: Int, isOwn: Boolean) {
    val color = when {
        isOwn -> Color(0xFFB45309)
        node?.viaMqtt == true -> Color(0xFF7E22CE)
        else -> Color(0xFF0369A1)
    }
    Box(Modifier.widthIn(min = 56.dp).background(color, RoundedCornerShape(8.dp)).padding(8.dp), Alignment.Center) {
        Text(node?.label ?: "%04x".format(num and 0xffff), color = Color.White, maxLines = 1, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun NodeRow(node: NodeFacts, isOwn: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    NodeTag(node, node.num, isOwn)
    Column(Modifier.weight(1f)) {
        Text(node.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val heard = node.heardAt?.let { LocalContext.current.ago(it) } ?: stringResource(R.string.never_heard)
        val details = listOfNotNull(
            if (isOwn) stringResource(R.string.your_radio) else heard,
            wayText(node).takeIf { !isOwn },
            node.battery?.let { if (it > 100) stringResource(R.string.powered) else stringResource(R.string.percent, it) },
        )
        Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
    }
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

private class NodeDetails(val node: NodeFacts?, val links: List<SeenLink>, val names: Map<Int, NodeFacts>)

@Composable
fun NodeDialog(app: AnalyzerApp, num: Int, onShow: (lat: Double, lon: Double) -> Unit, onWrite: () -> Unit, onDismiss: () -> Unit) {
    val details by remember(num) {
        app.mesh.watch {
            val all = nodes().associateBy { it.num }
            NodeDetails(all[num], links(0).filter { it.link.a == num || it.link.b == num }, all)
        }
    }.collectAsStateWithLifecycle(null)
    val own by app.settings.ownNode.collectAsStateWithLifecycle()
    val shown = details ?: return
    val node = shown.node
    val lat = node?.lat
    val lon = node?.lon
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(node?.title ?: nodeId(num)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val context = LocalContext.current
                Fact(R.string.fact_id, nodeId(num))
                Fact(R.string.fact_short, node?.shortName)
                Fact(R.string.fact_hardware, node?.hardware?.replace('_', ' '))
                Fact(R.string.fact_role, node?.role)
                if (num != own) {
                    Fact(R.string.fact_heard, node?.heardAt?.let { context.ago(it).toString() } ?: stringResource(R.string.never_heard))
                    Fact(R.string.fact_way, node?.let { wayText(it) })
                }
                val voltage = node?.voltage?.let { stringResource(R.string.volts, it) }
                val battery = node?.battery?.let { if (it > 100) stringResource(R.string.powered) else stringResource(R.string.percent, it) }
                Fact(R.string.fact_battery, listOfNotNull(battery, voltage).joinToString(" · ").ifEmpty { null })
                if (lat != null && lon != null) {
                    Fact(R.string.fact_place, "%.5f, %.5f".format(Locale.ROOT, lat, lon))
                    Fact(R.string.fact_altitude, node?.altitudeM?.let { stringResource(R.string.metres, it) })
                }
                HorizontalDivider()
                if (num != own) {
                    AskNode(num, shown.names)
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
                if (num != own) TextButton(onClick = onWrite) { Text(stringResource(R.string.write)) }
                if (lat != null && lon != null) TextButton(onClick = { onShow(lat, lon) }) { Text(stringResource(R.string.see_on_map)) }
            }
        },
    )
}

@Composable
fun Fact(@StringRes name: Int, value: String?) {
    if (value == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(name), Modifier.weight(0.4f), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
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
