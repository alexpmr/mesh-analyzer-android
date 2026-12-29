package com.pt2vhf.meshanalyzer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.Spot
import kotlin.math.roundToInt

private val reliefTops = listOf(500, 1_000, 2_000, 3_000, 5_000, 9_000)
private val reliefColors = listOf(RELIEF_COLOR to R.string.color_green, 0xFFB45309.toInt() to R.string.color_orange, 0xFF2563EB.toInt() to R.string.color_blue, 0xFF7C3AED.toInt() to R.string.color_purple, 0xFFDC2626.toInt() to R.string.color_red)

/** The tools of the map, each with what it is for. */
@Composable
fun ToolsDialog(settings: Settings, onLink: () -> Unit, onPlaces: () -> Unit, onDismiss: () -> Unit) {
    val relief by settings.showRelief.on.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((name, text, open) in listOf(
                    Triple(R.string.link_analysis, R.string.tool_link_text, onLink),
                    Triple(R.string.tool_places, R.string.tool_places_text, onPlaces),
                    Triple(if (relief) R.string.relief_hide else R.string.layer_relief, R.string.relief_text) { settings.showRelief.set(!relief) },
                )) {
                    Column(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            onDismiss()
                            open()
                        }.padding(vertical = 8.dp),
                    ) {
                        Text(stringResource(name), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(text), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(stringResource(R.string.terrain_notice), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

/** The open tool, over the foot of the map. */
@Composable
fun ToolPanel(app: AnalyzerApp, tools: Tools, camera: MapCamera, onShow: (Spot) -> Unit, onLink: (LinkEnd) -> Unit, modifier: Modifier) = Surface(
    modifier.fillMaxWidth(), RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surface, tonalElevation = 6.dp,
) {
    val view by camera.view.collectAsStateWithLifecycle()
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).heightIn(max = 340.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (tools.link != null) R.string.link_analysis else R.string.tool_places), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = tools::close) { Text(stringResource(R.string.close)) }
        }
        tools.link?.let { LinkPanel(app, tools, it) }
        tools.area?.let { AreaPanel(app, tools, it, view?.first, onShow, onLink) }
    }
}

/** From which height the ground is painted, while it is. */
@Composable
fun ReliefBar(settings: Settings, isMissing: Boolean, modifier: Modifier = Modifier) {
    val cut by settings.reliefCut.value.collectAsStateWithLifecycle()
    val top by settings.reliefTop.value.collectAsStateWithLifecycle()
    val label = stringResource(R.string.relief_cut, cut)
    Surface(modifier, RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            if (isMissing) Text(stringResource(R.string.relief_missing), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
            Slider(
                cut.toFloat().coerceAtMost(top.toFloat()),
                { settings.reliefCut.set((it / RELIEF_STEP_M).roundToInt() * RELIEF_STEP_M) },
                Modifier.semantics { contentDescription = label },
                valueRange = 0f..top.toFloat(),
            )
        }
    }
}

/** How the ground is painted. */
@Composable
fun ReliefOptions(settings: Settings) {
    val top by settings.reliefTop.value.collectAsStateWithLifecycle()
    val opacity by settings.reliefOpacity.value.collectAsStateWithLifecycle()
    val color by settings.reliefColor.value.collectAsStateWithLifecycle()
    Section(R.string.relief_top)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (each in reliefTops) FilterChip(top == each, {
            settings.reliefTop.set(each)
            if (settings.reliefCut.value.value > each) settings.reliefCut.set(each)
        }, { Text(stringResource(R.string.metres, each)) })
    }
    val label = stringResource(R.string.relief_opacity, opacity)
    Text(label, style = MaterialTheme.typography.bodySmall)
    Slider(opacity.toFloat(), { settings.reliefOpacity.set(it.roundToInt()) }, Modifier.semantics { contentDescription = label }, valueRange = 10f..100f)
    val name = stringResource(R.string.layer_relief)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((each, said) in reliefColors) {
            val text = stringResource(R.string.color_of, name, stringResource(said))
            Box(Modifier.size(40.dp).selectable(each == color, role = Role.RadioButton) { settings.reliefColor.set(each) }.semantics { contentDescription = text }, Alignment.Center) {
                Box(Modifier.size(if (each == color) 34.dp else 26.dp).background(Color(each), CircleShape).border(if (each == color) 4.dp else 1.dp, if (each == color) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape))
            }
        }
    }
}
