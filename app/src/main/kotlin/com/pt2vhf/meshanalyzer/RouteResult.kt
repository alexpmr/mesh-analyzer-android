package com.pt2vhf.meshanalyzer

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.Leg
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Quality
import com.pt2vhf.meshanalyzer.core.qualityOf

private val Quality.level
    @StringRes get() = when (this) {
        Quality.STRONG -> R.string.level_strong
        Quality.FAIR -> R.string.level_fair
        Quality.WEAK, Quality.SILENT -> R.string.level_weak
    }

/** The way there and the way back, one radio under the other, with how well each heard the one before. */
@Composable
fun RouteResult(found: FoundRoute, names: Map<Int, NodeFacts>, spreadFactor: Int, onMap: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Way(R.string.route_there, THERE_COLOR, found.from, found.there, names, spreadFactor)
    if (found.back.isEmpty()) Text(stringResource(R.string.route_back_unknown), style = MaterialTheme.typography.bodyMedium)
    else Way(R.string.route_back, BACK_COLOR, found.to, found.back, names, spreadFactor)
    OutlinedButton(onClick = onMap) { Text(stringResource(R.string.see_on_map)) }
}

@Composable
private fun Way(@StringRes title: Int, color: Int, start: Int, legs: List<Leg>, names: Map<Int, NodeFacts>, spreadFactor: Int) =
    Column(Modifier.fillMaxWidth().background(Color(0xFF1E293B), RoundedCornerShape(8.dp)).padding(12.dp)) {
        // The radios in the middle are what Meshtastic calls hops.
        val hops = legs.size - 1
        val how = if (hops == 0) stringResource(R.string.direct) else pluralStringResource(R.plurals.hops, hops, hops)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp, 4.dp).background(Color(color)))
            Text(stringResource(title, how), style = MaterialTheme.typography.labelLarge)
        }
        Station(start, names)
        for (leg in legs) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("↓", Modifier.width(12.dp), textAlign = TextAlign.Center)
                val snr = leg.snr
                if (snr == null) {
                    Text(stringResource(R.string.snr_unknown), style = MaterialTheme.typography.bodySmall)
                } else {
                    Box(Modifier.size(10.dp).background(qualityOf(snr, spreadFactor).color, CircleShape))
                    Text(stringResource(R.string.snr_quality, snr, stringResource(qualityOf(snr, spreadFactor).level)), style = MaterialTheme.typography.bodySmall)
                }
            }
            Station(leg.to, names)
        }
    }

@Composable
private fun Station(num: Int, names: Map<Int, NodeFacts>) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.width(12.dp), Alignment.Center) { Box(Modifier.size(8.dp).background(Color.White, CircleShape)) }
    Text(if (num == EVERYONE) stringResource(R.string.route_unknown_node) else names.titleOf(num), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** What the map cannot show of the route on it, and the way out. */
@Composable
internal fun RouteNote(picture: RoutePicture, names: Map<Int, NodeFacts>, onClear: () -> Unit, modifier: Modifier) = Surface(
    modifier, RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surface, tonalElevation = 6.dp,
) {
    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f, fill = false)) {
            Text(stringResource(R.string.route_to, names.titleOf(picture.found.to)), style = MaterialTheme.typography.labelLarge)
            val back = if (picture.found.back.isEmpty()) R.string.route_back_unknown else R.string.route_legend_back
            for (line in listOfNotNull(
                stringResource(R.string.route_legend_there),
                stringResource(back),
                if (picture.missing.isEmpty()) null else stringResource(R.string.route_missing, picture.missing.joinToString { names.titleOf(it) }),
                if (picture.hasUnknown) stringResource(R.string.route_has_unknown) else null,
            )) Text(line, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onClear) { Text(stringResource(R.string.route_clear)) }
    }
}
