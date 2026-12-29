package com.pt2vhf.meshanalyzer

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.NumberFormat
import kotlin.math.roundToInt

private const val MAX_WIDTH = 12

private val periods = listOf(0 to R.string.period_all, 24 to R.string.period_day, 7 * 24 to R.string.period_week, 30 * 24 to R.string.period_month)

private val lineColors = listOf(
    0xFFFFFF00 to R.string.color_yellow,
    0xFFFF3322 to R.string.color_red,
    0xFFFF9500 to R.string.color_orange,
    0xFF34C759 to R.string.color_green,
    0xFF63B9FB to R.string.color_light_blue,
    0xFF2563EB to R.string.color_blue,
    0xFFC084FC to R.string.color_purple,
    0xFFEC4899 to R.string.color_pink,
    0xFFFFFFFF to R.string.color_white,
    0xFF000000 to R.string.color_black,
).map { (color, name) -> color.toInt() to name }

private val LineKind.label
    @StringRes get() = when (this) {
        LineKind.SOLID -> R.string.line_solid
        LineKind.DASHED -> R.string.line_dashed
        LineKind.DOTTED -> R.string.line_dotted
    }

private val MapNetwork.label
    @StringRes get() = when (this) {
        MapNetwork.ALL -> R.string.network_all
        MapNetwork.MESHTASTIC -> R.string.network_meshtastic
        MapNetwork.MESHCORE -> R.string.network_meshcore
    }

private val MapLook.label
    @StringRes get() = when (this) {
        MapLook.HEAT -> R.string.look_heat
        MapLook.POINTS -> R.string.look_points
        MapLook.NOISE -> R.string.look_noise
    }

internal val MapLook.text
    @StringRes get() = when (this) {
        MapLook.HEAT -> R.string.look_heat_text
        MapLook.POINTS -> R.string.look_points_text
        MapLook.NOISE -> R.string.look_noise_text
    }

@Composable
fun LayersDialog(settings: Settings, counts: MapCounts, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.layers)) },
    text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) { LayerOptions(settings, counts) } },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
)

/** What the map shows, with how many there are of each. */
@Composable
fun LayerOptions(settings: Settings, counts: MapCounts) {
    val layers = settings.run {
        listOf(
            Triple(R.string.layer_nodes, showNodes, counts.nodes),
            Triple(R.string.layer_names, showNames, null),
            Triple(R.string.layer_links, showLinks, counts.links),
            Triple(R.string.layer_mqtt, showMqtt, counts.mqtt),
            Triple(R.string.layer_marks, showMarks, counts.marks),
            Triple(R.string.layer_traffic, showTraffic, null),
            Triple(R.string.layer_routes, showRoutes, counts.routes),
            Triple(R.string.layer_public, showPublic, null),
            Triple(R.string.layer_coverage, showCoverage, null),
            Triple(R.string.layer_radar, showRadar, null),
            Triple(R.string.layer_relief, showRelief, null),
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { layers.forEach { it.second.set(true) } }) { Text(stringResource(R.string.select_all)) }
        TextButton(onClick = { layers.forEach { it.second.set(false) } }) { Text(stringResource(R.string.select_none)) }
    }
    for ((label, option, count) in layers) {
        val on by option.on.collectAsStateWithLifecycle()
        val name = stringResource(label)
        SwitchRow(if (count == null) name else stringResource(R.string.with_count, name, count), on, option::set)
    }
    val look by settings.mapLook.value.collectAsStateWithLifecycle()
    Section(R.string.look)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (each in MapLook.entries) FilterChip(look == each, { settings.mapLook.set(each) }, { Text(stringResource(each.label)) })
    }
    Text(stringResource(look.text), style = MaterialTheme.typography.bodySmall)
    val traffic by settings.showTraffic.on.collectAsStateWithLifecycle()
    if (traffic) {
        val seconds by settings.trafficSeconds.value.collectAsStateWithLifecycle()
        Section(R.string.traffic_seconds)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (each in 1..5) FilterChip(seconds == each, { settings.trafficSeconds.set(each) }, { Text(stringResource(R.string.seconds_short, each)) })
        }
        val speed by settings.trafficSpeed.value.collectAsStateWithLifecycle()
        Section(R.string.traffic_speed)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (each in listOf(50, 100, 200, 400)) FilterChip(speed == each, { settings.trafficSpeed.set(each) }, { Text(stringResource(R.string.times_short, NumberFormat.getInstance().format(each / 100.0))) })
        }
        Text(stringResource(R.string.traffic_text), style = MaterialTheme.typography.bodySmall)
    }
    val radar by settings.showRadar.on.collectAsStateWithLifecycle()
    if (radar) {
        val opacity by settings.radarOpacity.value.collectAsStateWithLifecycle()
        val label = stringResource(R.string.radar_opacity, opacity)
        Text(label, style = MaterialTheme.typography.bodySmall)
        Slider(opacity.toFloat(), { settings.radarOpacity.set(it.roundToInt()) }, Modifier.semantics { contentDescription = label }, valueRange = 10f..100f)
        Text(stringResource(R.string.radar_colors), style = MaterialTheme.typography.bodySmall)
    }
    Text(stringResource(R.string.radar_text), style = MaterialTheme.typography.bodySmall)
    val relief by settings.showRelief.on.collectAsStateWithLifecycle()
    if (relief) ReliefOptions(settings)
    Text(stringResource(R.string.relief_text) + " " + stringResource(R.string.terrain_notice), style = MaterialTheme.typography.bodySmall)
    val network by settings.mapNetwork.value.collectAsStateWithLifecycle()
    Section(R.string.map_network)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (each in MapNetwork.entries) FilterChip(network == each, { settings.mapNetwork.set(each) }, { Text(stringResource(each.label)) })
    }
    Text(stringResource(R.string.map_network_text), style = MaterialTheme.typography.bodySmall)
    val hours by settings.mapHours.value.collectAsStateWithLifecycle()
    Section(R.string.map_period)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((each, label) in periods) FilterChip(hours == each, { settings.mapHours.set(each) }, { Text(stringResource(label)) })
    }
    Text(stringResource(R.string.layers_text), style = MaterialTheme.typography.bodySmall)
}

/** How the links are drawn. */
@Composable
fun LinkOptions(settings: Settings) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val radio by settings.radioLinks.value.collectAsStateWithLifecycle()
    val mqtt by settings.mqttLinks.value.collectAsStateWithLifecycle()
    LookOptions(R.string.layer_links, radio, settings.radioLinks::set)
    LookOptions(R.string.layer_mqtt, mqtt, settings.mqttLinks::set)
    if (radio == mqtt) Text(stringResource(R.string.looks_equal), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    TextButton(
        onClick = {
            settings.radioLinks.set(settings.radioLinks.usual)
            settings.mqttLinks.set(settings.mqttLinks.usual)
        },
    ) { Text(stringResource(R.string.looks_usual)) }
}

@Composable
private fun LookOptions(@StringRes title: Int, look: LineLook, set: (LineLook) -> Unit) {
    val name = stringResource(title)
    Section(title)
    // Over the grey of a map, as black and white have to be seen too.
    Canvas(Modifier.fillMaxWidth().height(28.dp).background(Color(0xFF7C8796))) {
        val width = look.width.dp.toPx()
        val pattern = when (look.kind) {
            LineKind.SOLID -> null
            LineKind.DASHED -> floatArrayOf(4 * width, 3 * width)
            LineKind.DOTTED -> floatArrayOf(0.1f * width, 2.5f * width)
        }
        drawLine(
            Color(look.color),
            Offset(16.dp.toPx(), size.height / 2),
            Offset(size.width - 16.dp.toPx(), size.height / 2),
            width,
            if (look.kind == LineKind.DOTTED) StrokeCap.Round else StrokeCap.Butt,
            pattern?.let { PathEffect.dashPathEffect(it) },
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((color, label) in lineColors) {
            val isPicked = look.color == color
            val said = stringResource(R.string.color_of, name, stringResource(label))
            Box(
                Modifier.size(40.dp).selectable(isPicked, role = Role.RadioButton) { set(look.copy(color = color)) }.semantics { contentDescription = said },
                Alignment.Center,
            ) {
                Box(
                    Modifier.size(if (isPicked) 34.dp else 26.dp).background(Color(color), CircleShape)
                        .border(if (isPicked) 4.dp else 1.dp, if (isPicked) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape),
                )
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (kind in LineKind.entries) FilterChip(look.kind == kind, { set(look.copy(kind = kind)) }, { Text(stringResource(kind.label)) })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val width = stringResource(R.string.line_width, look.width)
        Text(width, style = MaterialTheme.typography.bodySmall)
        Slider(
            look.width.toFloat(),
            { set(look.copy(width = it.roundToInt())) },
            Modifier.weight(1f).semantics { contentDescription = "$name, $width" },
            valueRange = 1f..MAX_WIDTH.toFloat(),
            steps = MAX_WIDTH - 2,
        )
    }
}
