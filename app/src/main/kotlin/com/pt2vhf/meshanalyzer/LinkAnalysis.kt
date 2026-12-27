package com.pt2vhf.meshanalyzer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.MAX_PATH_M
import com.pt2vhf.meshanalyzer.core.MIN_PATH_M
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.PATH_POINTS
import com.pt2vhf.meshanalyzer.core.PathRadio
import com.pt2vhf.meshanalyzer.core.PathResult
import com.pt2vhf.meshanalyzer.core.Sight
import com.pt2vhf.meshanalyzer.core.Spot
import com.pt2vhf.meshanalyzer.core.analyzePath
import com.pt2vhf.meshanalyzer.core.elevationUrl
import com.pt2vhf.meshanalyzer.core.elevationsIn
import com.pt2vhf.meshanalyzer.core.pathBetween
import com.pt2vhf.meshanalyzer.core.pathM
import com.pt2vhf.meshanalyzer.core.settings
import kotlinx.coroutines.launch
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.sdk.LoRaFrequency

/** Less than this margin comes and goes with the weather and the leaves. */
private const val SAFE_MARGIN_DB = 10.0
private const val MAX_HEIGHT_M = 300.0

private val groundColor = Color(0xFF8B7355)
private val zoneColor = Color(0xFF38BDF8)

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

/** How a signal would go over the ground from here to [node]. The heights come from the internet, and only when asked for. */
@Composable
fun LinkAnalysisDialog(app: AnalyzerApp, node: NodeFacts, own: NodeFacts?, onDismiss: () -> Unit) {
    val phone by RecorderService.place.collectAsStateWithLifecycle()
    val radio by RecorderService.mesh.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val there = Spot(node.lat ?: return, node.lon ?: return)
    val starts = listOfNotNull(
        phone?.let { false to Spot(it.lat, it.lon) },
        own?.lat?.let { lat -> own.lon?.let { lon -> true to Spot(lat, lon) } },
    )
    var fromRadio by rememberSaveable { mutableStateOf(false) }
    val here = (starts.find { it.first == fromRadio } ?: starts.firstOrNull())?.second
    var hereHeight by rememberSaveable { mutableStateOf("2") }
    var thereHeight by rememberSaveable { mutableStateOf("2") }
    var ground by remember(fromRadio) { mutableStateOf<Pair<Double, List<Double>>?>(null) }
    var asking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    InsightDialog(stringResource(R.string.link_analysis), onDismiss) {
        Text(stringResource(R.string.link_to, node.title))
        if (here == null) return@InsightDialog Text(stringResource(R.string.link_nowhere))
        if (starts.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!fromRadio, { fromRadio = false }, { Text(stringResource(R.string.link_from_phone)) })
                FilterChip(fromRadio, { fromRadio = true }, { Text(stringResource(R.string.link_from_radio)) })
            }
        }
        val distance = pathM(here, there)
        if (distance < MIN_PATH_M) return@InsightDialog Text(stringResource(R.string.link_too_close))
        if (distance > MAX_PATH_M) return@InsightDialog Text(stringResource(R.string.link_too_far))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, value, set) in listOf(
                Triple(R.string.link_height_here, hereHeight) { it: String -> hereHeight = it },
                Triple(R.string.link_height_there, thereHeight) { it: String -> thereHeight = it },
            )) {
                OutlinedTextField(
                    value, { set(it.take(5)) }, Modifier.weight(1f), label = { Text(stringResource(label)) }, singleLine = true,
                    isError = value.height() == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        }
        val heights = hereHeight.height()?.let { a -> thereHeight.height()?.let { b -> a to b } }
        val known = ground
        if (known == null) {
            Text(stringResource(R.string.link_notice), style = MaterialTheme.typography.bodySmall)
            Button(
                onClick = {
                    asking = true
                    failed = false
                    val asked = fromRadio
                    scope.launch {
                        val heard = textAt(elevationUrl(pathBetween(here, there)))?.let { elevationsIn(it, PATH_POINTS) }
                        asking = false
                        failed = heard == null
                        if (heard != null && asked == fromRadio) ground = distance to heard
                    }
                },
                enabled = !asking,
            ) { Text(stringResource(if (asking) R.string.link_asking else R.string.link_ask)) }
            if (failed) Text(stringResource(R.string.link_failed), color = MaterialTheme.colorScheme.error)
        } else if (heights != null) {
            val settings = remember(radio) { radio?.lora.pathRadio(radio?.mainChannel.orEmpty()) }
            LinkReport(analyzePath(known.first, known.second, heights.first, heights.second, settings), settings, isAssumed = radio?.lora == null)
        }
    }
}

private fun String.height() = replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..MAX_HEIGHT_M }

@Composable
internal fun LinkReport(result: PathResult, radio: PathRadio, isAssumed: Boolean) {
    val verdict = when {
        result.marginDb < 0 -> R.string.link_no
        result.marginDb < SAFE_MARGIN_DB || result.sight == Sight.BLOCKED -> R.string.link_maybe
        else -> R.string.link_yes
    }
    Text(stringResource(verdict), style = MaterialTheme.typography.titleMedium)
    Text(
        when (result.sight) {
            Sight.CLEAR -> stringResource(R.string.sight_clear)
            Sight.PARTIAL -> stringResource(R.string.sight_partial, result.worst.distanceM / 1000)
            Sight.BLOCKED -> stringResource(R.string.sight_blocked, result.worst.distanceM / 1000, result.worst.groundM - result.worst.lineM)
        },
    )
    Profile(result)
    Fact(R.string.column_distance, stringResource(R.string.kilometres, result.distanceM / 1000))
    Fact(R.string.link_signal, stringResource(R.string.history_signal, Math.round(result.signalDbm).toInt(), result.snrDb.toFloat()))
    Fact(R.string.link_margin, stringResource(R.string.link_margin_text, result.marginDb))
    Fact(R.string.link_radio, stringResource(R.string.link_radio_text, radio.frequencyMHz, radio.powerDbm, radio.gainDbi, radio.spreadFactor))
    if (isAssumed) Text(stringResource(R.string.link_assumed), style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.link_caution), style = MaterialTheme.typography.bodySmall)
}

/** The ground, the straight line between the antennas and the zone around it that should be free. */
@Composable
private fun Profile(result: PathResult) {
    val points = result.profile
    val low = points.minOf { minOf(it.groundM, it.lineM) }
    val high = points.maxOf { maxOf(it.groundM, it.lineM + it.fresnelM) }.coerceAtLeast(low + 10)
    val label = stringResource(R.string.link_chart, low, high)
    Canvas(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = label }) {
        fun place(distance: Double, height: Double) =
            Offset((distance / result.distanceM * size.width).toFloat(), (size.height * (1 - (height - low) / (high - low))).toFloat())
        fun Path.along(places: List<Offset>, isFirst: Boolean) = places.forEachIndexed { i, at -> if (isFirst && i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y) }
        val zone = Path().apply {
            along(points.map { place(it.distanceM, it.lineM + it.fresnelM) }, true)
            along(points.reversed().map { place(it.distanceM, it.lineM - it.fresnelM) }, false)
            close()
        }
        val ground = Path().apply {
            along(points.map { place(it.distanceM, it.groundM) }, true)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(zone, zoneColor.copy(alpha = 0.25f))
        drawPath(ground, groundColor)
        drawPath(zone, zoneColor.copy(alpha = 0.6f), style = Stroke(1.dp.toPx()))
        drawLine(Color.White, place(0.0, points.first().lineM), place(result.distanceM, points.last().lineM), 2.dp.toPx())
        drawCircle(Color(0xFFEF4444), 4.dp.toPx(), place(result.worst.distanceM, result.worst.groundM))
    }
    Text(label, style = MaterialTheme.typography.labelSmall)
    Text(stringResource(R.string.link_legend), style = MaterialTheme.typography.labelSmall)
}
