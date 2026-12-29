package com.pt2vhf.meshanalyzer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.Area
import com.pt2vhf.meshanalyzer.core.HighPlace
import com.pt2vhf.meshanalyzer.core.MAX_AREA_KM2
import com.pt2vhf.meshanalyzer.core.MIN_CORNERS
import com.pt2vhf.meshanalyzer.core.Spot
import com.pt2vhf.meshanalyzer.core.windOf
import java.util.Locale

private val counts = listOf(5, 10, 20, 50)

/** The area being drawn or searched, over the foot of the map. [view] is what is on screen, and [onLink] looks at the link from a place found. */
@Composable
fun AreaPanel(app: AnalyzerApp, tools: Tools, work: AreaWork, view: Area?, onShow: (Spot) -> Unit, onLink: (LinkEnd) -> Unit) {
    val told by app.settings.terrainTold.on.collectAsStateWithLifecycle()
    var listing by rememberSaveable { mutableStateOf(false) }
    val found = work.found
    val search = {
        app.settings.terrainTold.set(true)
        tools.search()
    }
    when {
        work.doing == Doing.ASKING -> Text(stringResource(R.string.area_asking))
        found != null && found.places.isEmpty() -> Text(stringResource(R.string.area_flat))
        found != null -> {
            Text(pluralStringResource(R.plurals.area_found, found.places.size, found.places.size, found.places.first().heightM), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.area_caution), style = MaterialTheme.typography.bodySmall)
        }

        else -> {
            Text(if (work.corners.isEmpty()) stringResource(R.string.area_start) else pluralStringResource(R.plurals.area_drawn, work.corners.size, work.corners.size, work.areaKm2))
            if (work.isTooLarge) Text(stringResource(R.string.area_too_large, MAX_AREA_KM2), color = MaterialTheme.colorScheme.error)
            if (work.corners.size >= MIN_CORNERS && work.isTooSmall) Text(stringResource(R.string.area_too_small), color = MaterialTheme.colorScheme.error)
            if (work.doing == Doing.FAILED) Text(stringResource(R.string.link_failed), color = MaterialTheme.colorScheme.error)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (each in counts) FilterChip(work.count == each, { tools.setCount(each) }, { Text(pluralStringResource(R.plurals.area_count, each, each)) })
            }
            if (!told) Text(stringResource(R.string.terrain_notice), style = MaterialTheme.typography.bodySmall)
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (found != null && found.places.isNotEmpty()) Button(onClick = { listing = true }) { Text(stringResource(R.string.area_list)) }
        if (found == null && work.isReady && work.doing != Doing.ASKING) Button(onClick = search) { Text(stringResource(R.string.area_search)) }
        if (work.corners.isEmpty() && view != null) OutlinedButton(onClick = { tools.use(view) }) { Text(stringResource(R.string.area_screen)) }
        if (work.corners.isNotEmpty()) TextButton(onClick = tools::undo) { Text(stringResource(if (work.isClosed) R.string.area_redraw else R.string.undo)) }
    }
    if (listing && found != null) {
        PlacesDialog(found.places, onShow = {
            listing = false
            onShow(it)
        }, onLink) { listing = false }
    }
}

@Composable
private fun PlacesDialog(places: List<HighPlace>, onShow: (Spot) -> Unit, onLink: (LinkEnd) -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.tool_places)) },
    text = {
        val context = LocalContext.current
        val winds = stringArrayResource(R.array.winds)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.area_caution), style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(places) { i, place ->
                    val name = stringResource(R.string.area_place, i + 1)
                    Text(stringResource(R.string.area_height, i + 1, place.heightM), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.area_from_middle, place.aboveMiddleM, place.distanceM / 1000, winds[windOf(place.bearing)]), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.place_at, place.spot.lat, place.spot.lon), style = MaterialTheme.typography.bodySmall)
                    if (place.isEdge) Text(stringResource(R.string.area_edge), style = MaterialTheme.typography.bodySmall)
                    FlowRow {
                        TextButton(onClick = { onShow(place.spot) }) { Text(stringResource(R.string.see_on_map)) }
                        TextButton(onClick = { onLink(LinkEnd(place.spot, name)) }) { Text(stringResource(R.string.link_analyze)) }
                        TextButton(onClick = { context.openMaps(place.spot) }) { Text(stringResource(R.string.open_maps)) }
                        TextButton(onClick = { context.copyText("%.6f, %.6f".format(Locale.ROOT, place.spot.lat, place.spot.lon)) }) { Text(stringResource(R.string.copy)) }
                    }
                    HorizontalDivider()
                }
            }
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
)

private fun Context.openMaps(spot: Spot) {
    val place = "%.6f,%.6f".format(Locale.ROOT, spot.lat, spot.lon)
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$place?q=$place")))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.no_maps, Toast.LENGTH_LONG).show()
    }
}
