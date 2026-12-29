package com.pt2vhf.meshanalyzer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.MAX_ANTENNA_M
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.PathRadio
import com.pt2vhf.meshanalyzer.core.Sight
import com.pt2vhf.meshanalyzer.core.Spot
import com.pt2vhf.meshanalyzer.core.bearing
import com.pt2vhf.meshanalyzer.core.neededHeights
import com.pt2vhf.meshanalyzer.core.nodeId
import com.pt2vhf.meshanalyzer.core.placeIn
import com.pt2vhf.meshanalyzer.core.plain
import com.pt2vhf.meshanalyzer.core.settings
import com.pt2vhf.meshanalyzer.core.windOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.sdk.LoRaFrequency
import java.util.Locale

/** Less than this margin comes and goes with the weather and the leaves. */
internal const val SAFE_MARGIN_DB = 10.0
internal const val HEARD_DAYS = 30
private const val DAY_MS = 24 * 60 * 60_000L
private const val MAX_LISTED = 200

/** What the settings of the radio in use tell. A power of 0 leaves it to the firmware, and then it is the usual one. */
internal fun LoRaConfig?.pathRadio(channelName: String): PathRadio {
    val usual = PathRadio()
    if (this == null) return usual
    val plan = LoRaFrequency.plan(this, channelName)
    return usual.copy(
        frequencyMHz = plan.frequencyMHz?.toDouble()?.takeIf { it > 100 } ?: usual.frequencyMHz,
        powerDbm = tx_power.takeIf { it > 0 }?.toDouble() ?: usual.powerDbm,
        bandwidthKHz = plan.bandwidthKHz.toDouble(),
        spreadFactor = settings().spreadFactor,
    )
}

/** What the radio connected now tells of itself, or what is usual. */
fun usualSetup(): LinkSetup = RecorderService.mesh.value?.path.let { LinkSetup(it ?: PathRadio(), isAssumed = it == null) }

val NodeFacts.end get() = lat?.let { lat -> lon?.let { lon -> LinkEnd(Spot(lat, lon), title, num) } }

internal fun Context.titleOf(end: LinkEnd) = end.name ?: getString(R.string.place_at, end.spot.lat, end.spot.lon)

private fun Spot.text() = "%.6f, %.6f".format(Locale.ROOT, lat, lon)

internal fun Context.copyText(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
    Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
}

/** The link that is being looked at, over the foot of the map. */
@Composable
fun LinkPanel(app: AnalyzerApp, tools: Tools, work: LinkWork) {
    val context = LocalContext.current
    val told by app.settings.terrainTold.on.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf<Int?>(null) }
    var reading by rememberSaveable { mutableStateOf(false) }
    var changing by rememberSaveable { mutableStateOf(false) }
    for ((i, end) in work.ends.withIndex()) {
        Row(Modifier.fillMaxWidth().clickable { choosing = i }.padding(vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text("AB"[i].toString(), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
            Text(end?.let { context.titleOf(it) } ?: stringResource(R.string.link_end_none), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.link_end_choose), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
    }
    work.picking?.let { Text(stringResource(R.string.link_tap, "AB"[it].toString()), style = MaterialTheme.typography.bodyMedium) }
    val verdict = work.verdictText
    when {
        work.isTooClose -> Text(stringResource(R.string.link_too_close))
        work.isTooFar -> Text(stringResource(R.string.link_too_far))
        !work.isReady -> Unit
        work.doing == Doing.ASKING -> Text(stringResource(R.string.link_asking))
        verdict != null -> Text(stringResource(R.string.link_short, stringResource(verdict), work.distanceM!! / 1000, work.result!!.marginDb), style = MaterialTheme.typography.titleSmall)
        else -> {
            if (!told) Text(stringResource(R.string.terrain_notice), style = MaterialTheme.typography.bodySmall)
            if (work.doing == Doing.FAILED) Text(stringResource(R.string.link_failed), color = MaterialTheme.colorScheme.error)
            Button(onClick = {
                app.settings.terrainTold.set(true)
                tools.analyze()
            }) { Text(stringResource(R.string.link_ask)) }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (work.result != null) OutlinedButton(onClick = { reading = true }) { Text(stringResource(R.string.link_see)) }
        TextButton(onClick = { changing = true }) { Text(stringResource(R.string.link_setup)) }
    }
    choosing?.let { end ->
        EndDialog(app, end, onPick = { tools.setEnd(end, it) }, onTap = { tools.pick(end) }) { choosing = null }
    }
    if (changing) SetupDialog(work.setup, tools::setSetup) { changing = false }
    if (reading && work.result != null) LinkDialog(app, work) { reading = false }
}

/** Where an end of the link is: a node, this phone, a typed place or the next tap on the map. */
@Composable
private fun EndDialog(app: AnalyzerApp, end: Int, onPick: (LinkEnd) -> Unit, onTap: () -> Unit, onDismiss: () -> Unit) {
    val nodes by remember { app.mesh.watch { nodes().filter { it.end != null } } }.collectAsStateWithLifecycle(emptyList())
    val phone by RecorderService.place.collectAsStateWithLifecycle()
    val here = stringResource(R.string.link_phone)
    var search by rememberSaveable { mutableStateOf("") }
    fun pick(place: LinkEnd) {
        onPick(place)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.link_end, "AB"[end].toString())) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        onTap()
                        onDismiss()
                    }) { Text(stringResource(R.string.link_end_tap)) }
                    phone?.let { OutlinedButton(onClick = { pick(LinkEnd(Spot(it.lat, it.lon), here)) }) { Text(here) } }
                }
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.link_end_search)) }, singleLine = true)
                val typed = remember(search) { placeIn(search) }
                if (typed != null) TextButton(onClick = { pick(LinkEnd(typed)) }) { Text(stringResource(R.string.link_end_typed, typed.lat, typed.lon)) }
                val found = remember(nodes, search) { nodes.filter { it.matches(search.trim().plain()) }.sortedBy { it.title.plain() }.take(MAX_LISTED) }
                if (found.isEmpty() && typed == null) Text(stringResource(R.string.link_end_nobody), style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(found, key = { it.num }) { node ->
                        Column(Modifier.fillMaxWidth().clickable { node.end?.let(::pick) }.padding(vertical = 8.dp)) {
                            Text(node.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(node.shortName ?: nodeId(node.num), style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun String.numberIn(range: ClosedFloatingPointRange<Double>) = replace(',', '.').toDoubleOrNull()?.takeIf { it in range }

private fun Double.short() = toString().removeSuffix(".0")

/** What the two stations are like. Nothing is kept while something typed is not a number that makes sense. */
@Composable
private fun SetupDialog(setup: LinkSetup, onSet: (LinkSetup) -> Unit, onDismiss: () -> Unit) {
    val radio = setup.radio
    val start = listOf(setup.heightA, setup.heightB, radio.frequencyMHz, radio.powerDbm, radio.gainDbi, radio.gainBDbi, radio.cableDb, radio.cableBDb, radio.spreadFactor.toDouble(), radio.bandwidthKHz)
    var typed by rememberSaveable { mutableStateOf(start.map { it.short() }) }
    fun type(i: Int, text: String) {
        typed = typed.toMutableList().apply { this[i] = text.take(8) }
    }
    val fields = listOf(
        Triple(0, R.string.link_height_a, 0.0..MAX_ANTENNA_M), Triple(1, R.string.link_height_b, 0.0..MAX_ANTENNA_M),
        Triple(2, R.string.link_frequency, 100.0..6000.0), Triple(3, R.string.link_power, -10.0..40.0),
        Triple(4, R.string.link_gain_a, -10.0..30.0), Triple(5, R.string.link_gain_b, -10.0..30.0),
        Triple(6, R.string.link_cable_a, 0.0..30.0), Triple(7, R.string.link_cable_b, 0.0..30.0),
    )
    val read = fields.map { (i, _, range) -> typed[i].numberIn(range) }
    val own = remember { RecorderService.mesh.value?.path }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.link_setup)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // A is the one that transmits, so its power is the one that counts.
                    DevicePicker(R.string.link_device_a) {
                        type(3, it.powerDbm.short())
                        type(4, it.gainDbi.short())
                    }
                    DevicePicker(R.string.link_device_b) { type(5, it.gainDbi.short()) }
                }
                for (pair in fields.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((i, label, _) in pair) OutlinedTextField(
                        typed[i], { type(i, it) }, Modifier.weight(1f), label = { Text(stringResource(label)) }, singleLine = true,
                        isError = read[i] == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                }
                val (factor, width) = typed[8].toDouble().toInt() to typed[9].toDouble()
                val name = radioPresets.find { it.second == factor && it.third == width }?.first ?: stringResource(R.string.link_modem, factor, width.short())
                Picker(stringResource(R.string.link_preset, name), radioPresets, { it.first }) {
                    type(8, it.second.toString())
                    type(9, it.third.short())
                }
                own?.let { own ->
                    TextButton(onClick = {
                        for ((i, value) in listOf(2 to own.frequencyMHz, 3 to own.powerDbm, 8 to own.spreadFactor.toDouble(), 9 to own.bandwidthKHz)) type(i, value.short())
                    }) { Text(stringResource(R.string.link_as_radio)) }
                }
                Text(stringResource(R.string.link_setup_text), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val (heightA, heightB, frequency, power, gainA) = read.map { it!! }
                    val changed = PathRadio(frequency, power, typed[9].toDouble(), typed[8].toDouble().toInt(), gainA, read[6]!!, read[5]!!, read[7]!!)
                    onSet(LinkSetup(changed, heightA, heightB, setup.isAssumed && changed == radio))
                    onDismiss()
                },
                enabled = read.none { it == null },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun DevicePicker(@StringRes label: Int, onPick: (RadioDevice) -> Unit) = Picker(stringResource(label), radioDevices, { "${it.maker} ${it.name}" }, onPick)

@Composable
private fun <T> Picker(label: String, choices: List<T>, nameOf: (T) -> String, onPick: (T) -> Unit) = Column {
    var isOpen by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { isOpen = true }) { Text("$label ▾") }
    DropdownMenu(isOpen, { isOpen = false }) {
        for (each in choices) DropdownMenuItem({ Text(nameOf(each)) }, {
            isOpen = false
            onPick(each)
        })
    }
}

/** What to say of the link, and each fact by its name, for the screen and for the document. */
internal class LinkReport(val lines: List<String>, val facts: List<Pair<String, String>>, val notes: List<String>)

internal fun Context.reportOf(work: LinkWork, heard: HeardLink?): LinkReport {
    val result = work.result!!
    val radio = work.setup.radio
    val (a, b) = work.spots
    val ground = work.ground!!
    val winds = resources.getStringArray(R.array.winds)
    fun way(from: Spot, to: Spot) = bearing(from, to).let { getString(R.string.bearing, it, winds[windOf(it)]) }
    fun height(metres: Double?) = metres?.let { getString(R.string.link_height, it) } ?: getString(R.string.link_height_none, MAX_ANTENNA_M)
    val sight = when (result.sight) {
        Sight.CLEAR -> getString(R.string.sight_clear)
        Sight.PARTIAL -> getString(R.string.sight_partial, result.worst.distanceM / 1000)
        Sight.BLOCKED -> getString(R.string.sight_blocked, result.worst.distanceM / 1000, result.worst.groundM - result.worst.lineM)
    }
    val facts = listOf(
        R.string.column_distance to getString(R.string.kilometres_fine, result.distanceM / 1000),
        R.string.link_way to getString(R.string.link_ways, way(a, b), way(b, a)),
        R.string.link_ground to getString(R.string.link_grounds, ground.first(), ground.last()),
        R.string.link_signal to getString(R.string.history_signal, Math.round(result.signalDbm).toInt(), result.snrDb.toFloat()),
        R.string.link_margin to getString(R.string.link_margin_text, result.marginDb),
        R.string.link_limit to getString(R.string.dbm_fine, radio.sensitivityDbm),
        R.string.link_free_loss to getString(R.string.db_fine, result.freeSpaceDb),
        R.string.link_ground_loss to getString(R.string.db_fine, result.bendingDb),
        R.string.link_worst to getString(R.string.link_worst_text, result.worst.distanceM / 1000, result.worst.lineM - result.worst.groundM, (result.worstRatio * 100).coerceIn(0.0, 100.0)),
        R.string.link_radio to getString(R.string.link_radio_text, radio.frequencyMHz, radio.powerDbm, radio.spreadFactor, radio.bandwidthKHz),
        R.string.link_antennas to getString(R.string.link_antennas_text, work.setup.heightA, radio.gainDbi, radio.cableDb, work.setup.heightB, radio.gainBDbi, radio.cableBDb),
    ).map { (name, value) -> getString(name) to value }
    val needed = if (result.sight == Sight.CLEAR) null else neededHeights(result.distanceM, ground, work.setup.heightA, work.setup.heightB, radio.frequencyMHz).let { (onlyA, onlyB, both) ->
        getString(R.string.link_needed) to getString(R.string.link_needed_text, height(onlyA), height(onlyB), height(both))
    }
    val observed = heard?.let {
        getString(R.string.link_heard) to if (it.count == 0) getString(R.string.link_heard_none, HEARD_DAYS) else getString(R.string.link_heard_text, it.snr, it.rssi, it.count, HEARD_DAYS)
    }
    val notes = listOfNotNull(if (work.setup.isAssumed) getString(R.string.link_assumed) else null, getString(R.string.link_caution))
    return LinkReport(listOf(getString(work.verdictText!!), sight), facts + listOfNotNull(needed, observed), notes)
}

@Composable
private fun LinkDialog(app: AnalyzerApp, work: LinkWork, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val own by app.settings.ownNode.collectAsStateWithLifecycle()
    // Only what this radio heard with nobody in between tells of the link.
    val other = work.ends.mapNotNull { it?.node }.takeIf { it.size == 2 && own in it }?.find { it != own }
    val heard by produceState<HeardLink?>(null, other) {
        value = other?.let { withContext(Dispatchers.IO) { app.mesh.heardLink(it, System.currentTimeMillis() - HEARD_DAYS * DAY_MS) } }
    }
    val report = remember(work, heard) { context.reportOf(work, heard) }
    val save = rememberLauncherForActivityResult(CreateDocument("application/pdf")) { file ->
        if (file != null) scope.launch {
            val isSaved = withContext(Dispatchers.IO) { context.saveLink(file, work, report) }
            Toast.makeText(context, if (isSaved) R.string.saved else R.string.not_saved, Toast.LENGTH_LONG).show()
        }
    }
    InsightDialog(stringResource(R.string.link_analysis), onDismiss) {
        for ((i, end) in work.ends.withIndex()) if (end != null) Text(stringResource(R.string.link_end_at, "AB"[i].toString(), context.titleOf(end)))
        Text(report.lines.first(), style = MaterialTheme.typography.titleMedium)
        for (line in report.lines.drop(1)) Text(line)
        Profile(work)
        for ((name, value) in report.facts) Fact(name, value)
        for (note in report.notes) Text(note, style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { save.launch("enlace.pdf") }) { Text(stringResource(R.string.link_pdf)) }
            TextButton(onClick = { context.copyText(work.spots.withIndex().joinToString("\n") { (i, spot) -> "${"AB"[i]}: ${spot.text()}" }) }) { Text(stringResource(R.string.copy_places)) }
        }
    }
}

/** The ground, the straight line between the antennas and the zone around it that should be free. */
@Composable
private fun Profile(work: LinkWork) {
    val chart = remember(work) { LinkChart(work.result!!) }
    val label = stringResource(R.string.link_chart, chart.low, chart.high)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = label }) {
        drawIntoCanvas { chart.draw(it.nativeCanvas, size.width, size.height, 1.dp.toPx(), isOnPaper = false) }
    }
    Text(label, style = MaterialTheme.typography.labelSmall)
    Text(stringResource(R.string.link_legend), style = MaterialTheme.typography.labelSmall)
}
