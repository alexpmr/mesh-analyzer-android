package com.pt2vhf.meshanalyzer

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.RepeaterHealth
import com.pt2vhf.meshanalyzer.core.Span
import com.pt2vhf.meshanalyzer.core.Vital
import com.pt2vhf.meshanalyzer.core.timeline
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private const val HOUR_MS = 60 * 60_000L

private val Span.label
    @StringRes get() = when (this) {
        Span.DAY -> R.string.period_day
        Span.WEEK -> R.string.period_week
        Span.MONTH -> R.string.period_month
    }

private val Vital.label
    @StringRes get() = when (this) {
        Vital.BATTERY -> R.string.fact_battery
        Vital.VOLTAGE -> R.string.column_voltage
        Vital.SNR -> R.string.column_snr
        Vital.CHANNEL_USE -> R.string.chart_channel_use
    }

private val Vital.unit
    get() = when (this) {
        Vital.BATTERY, Vital.CHANNEL_USE -> "%.0f%%"
        Vital.VOLTAGE -> "%.2f V"
        Vital.SNR -> "%.1f dB"
    }

/** What the axis spans. A battery is read against full and empty; the others against what they were. */
internal fun Vital.axis(values: List<Float>): Pair<Float, Float> {
    if (this == Vital.BATTERY) return 0f to 100f
    if (this == Vital.CHANNEL_USE) return 0f to (ceil(values.max() / 10) * 10).coerceIn(10f, 100f)
    val step = if (this == Vital.VOLTAGE) 0.1f else 5f
    val low = floor(values.min() / step) * step
    return low to (ceil(values.max() / step) * step).coerceAtLeast(low + step)
}

@Composable
fun ChartsDialog(app: AnalyzerApp, num: Int, title: String, onDismiss: () -> Unit) {
    var span by rememberSaveable { mutableStateOf(Span.DAY) }
    val own by app.settings.ownNode.collectAsStateWithLifecycle()
    val told by remember(span, own) {
        app.mesh.watch { System.currentTimeMillis().let { now -> now to vitals(num, own ?: 0, now - span.hours * HOUR_MS) } }
    }.collectAsStateWithLifecycle(null)
    InsightDialog(title, onDismiss) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (each in Span.entries) FilterChip(span == each, { span = each }, { Text(stringResource(each.label)) })
        }
        val (now, vitals) = told ?: return@InsightDialog
        for (vital in Vital.entries) vitals[vital]?.let { VitalChart(vital, timeline(it, span, now), span, now) }
        Text(stringResource(if (vitals.isEmpty()) R.string.chart_none else R.string.chart_text), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun VitalChart(vital: Vital, points: List<Float?>, span: Span, now: Long) {
    val known = points.filterNotNull().ifEmpty { return }
    var picked by remember(span) { mutableStateOf<Int?>(null) }
    val at = picked?.takeIf { points.getOrNull(it) != null } ?: points.indexOfLast { it != null }
    val time = remember { DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault()) }
    fun timeOf(point: Int) = time.format(Instant.ofEpochMilli(now - (points.size - point) * span.stepMs))
    val (low, high) = vital.axis(known)
    val line = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    val name = stringResource(vital.label)
    val said = stringResource(R.string.chart_said, name, vital.unit.format(known.min()), vital.unit.format(known.max()), vital.unit.format(known.last()))
    Section(vital.label)
    Text(stringResource(R.string.chart_at, vital.unit.format(points[at]), timeOf(at)))
    Row(Modifier.fillMaxWidth().height(96.dp), Arrangement.spacedBy(6.dp)) {
        Column(Modifier.width(48.dp).fillMaxHeight(), Arrangement.SpaceBetween) {
            Text(vital.unit.format(high), style = MaterialTheme.typography.labelSmall)
            Text(vital.unit.format(low), style = MaterialTheme.typography.labelSmall)
        }
        Canvas(
            Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = said }.pointerInput(points) {
                detectTapGestures { picked = points.nearest(it.x / size.width) }
            }.pointerInput(points) {
                detectHorizontalDragGestures { change, _ -> picked = points.nearest(change.position.x / size.width) }
            },
        ) {
            fun place(i: Int, value: Float) = Offset(size.width * (i + 0.5f) / points.size, size.height * (1 - (value - low) / (high - low)))
            for (y in listOf(0f, size.height / 2, size.height)) drawLine(Color.White.copy(alpha = 0.12f), Offset(0f, y), Offset(size.width, y))
            place(at, low).let { drawLine(Color.White.copy(alpha = 0.4f), Offset(it.x, 0f), it) }
            // Where nothing was told the line stops, and what stands alone is a dot.
            val path = Path()
            points.forEachIndexed { i, value ->
                if (value == null) return@forEachIndexed
                val here = place(i, value)
                if (points.getOrNull(i - 1) != null) path.lineTo(here.x, here.y) else path.moveTo(here.x, here.y)
                if (points.getOrNull(i - 1) == null && points.getOrNull(i + 1) == null) drawCircle(line, 2.dp.toPx(), here)
            }
            drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(surface, 6.dp.toPx(), place(at, points[at]!!))
            drawCircle(line, 4.dp.toPx(), place(at, points[at]!!))
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(timeOf(0), style = MaterialTheme.typography.labelSmall)
        Text(stringResource(R.string.just_now), style = MaterialTheme.typography.labelSmall)
    }
}

/** The point with a value that is closest to [share] of the way. */
private fun List<Float?>.nearest(share: Float): Int? = indices.filter { this[it] != null }.minByOrNull { kotlin.math.abs((it + 0.5f) / size - share) }

/** How the repeaters have done, the ones that need care first. */
@Composable
fun RepeatersDialog(app: AnalyzerApp, onNode: (Int) -> Unit, onDismiss: () -> Unit) {
    var span by rememberSaveable { mutableStateOf(Span.WEEK) }
    val repeaters by remember(span) { app.mesh.watch { repeaters(System.currentTimeMillis() - span.hours * HOUR_MS) } }.collectAsStateWithLifecycle(null)
    InsightDialog(stringResource(R.string.repeaters), onDismiss) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (each in Span.entries) FilterChip(span == each, { span = each }, { Text(stringResource(each.label)) })
        }
        Text(stringResource(R.string.repeaters_text), style = MaterialTheme.typography.bodySmall)
        val shown = repeaters ?: return@InsightDialog
        if (shown.isEmpty()) Text(stringResource(R.string.repeaters_none))
        for (health in shown) RepeaterRow(health) { onNode(health.node.num) }
    }
}

@Composable
private fun RepeaterRow(health: RepeaterHealth, onClick: () -> Unit) = androidx.compose.material3.Surface(onClick, Modifier.fillMaxWidth(), color = Color.Transparent) {
    val context = LocalContext.current
    Column {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Text(health.node.title, Modifier.weight(1f))
            Text(health.availability?.let { stringResource(R.string.percent, (it * 100).roundToInt()) } ?: stringResource(R.string.no_data))
        }
        Text(
            listOfNotNull(
                stringResource(R.string.repeater_hours, health.hours, health.listened),
                health.node.battery?.let { stringResource(R.string.repeater_battery, context.batteryText(it)) },
                stringResource(R.string.repeater_routes, health.routes),
                health.node.heardAt?.let { stringResource(R.string.repeater_heard, context.ago(it).toString().replaceFirstChar { first -> first.lowercase() }) },
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
