package com.pt2vhf.meshanalyzer

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.pt2vhf.meshanalyzer.core.Fix
import com.pt2vhf.meshanalyzer.core.Neighbour
import com.pt2vhf.meshanalyzer.core.NodeFacts
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val FOUND = "found-nodes"

/** Asks who hears the radio with a tap, and tells everyone who it is with a long press. Shows the seconds left until it can ask again. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DiscoverButton(latest: Discovery?) {
    val context = LocalContext.current
    val rest by produceState(RecorderService.restOf(isSearch = true), latest?.id) {
        while (true) {
            value = RecorderService.restOf(isSearch = true)
            if (value == 0L) break
            delay(500)
        }
    }
    val label = stringResource(R.string.discover)
    Box(
        Modifier.size(48.dp).padding(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface).combinedClickable(
            role = Role.Button,
            onClickLabel = label,
            onLongClickLabel = stringResource(R.string.announce),
            onLongClick = { context.withFreeRadio(isSearch = false) { radio -> RecorderService.announce(radio) { context.say(if (it) R.string.announced else R.string.not_transmitted) } } },
        ) { context.withFreeRadio(isSearch = true, RecorderService::search) },
        Alignment.Center,
    ) {
        if (rest > 0) Text(ceil(rest / 1000f).toInt().toString(), color = Color.White, style = MaterialTheme.typography.labelLarge)
        else Icon(painterResource(R.drawable.ic_discover), label, tint = Color.White)
    }
}

/** Runs [act] with the radio, or says why it cannot transmit now. */
private fun Context.withFreeRadio(isSearch: Boolean, act: (MeshRadio) -> Unit) {
    val radio = RecorderService.mesh.value
    val rest = RecorderService.restOf(isSearch)
    when {
        radio == null -> say(R.string.ask_offline)
        rest > 0 && isSearch -> Toast.makeText(this, getString(R.string.discover_rest, ceil(rest / 1000f).toInt()), Toast.LENGTH_SHORT).show()
        rest > 0 -> Toast.makeText(this, getString(R.string.announce_rest, ceil(rest / 60_000f).toInt()), Toast.LENGTH_SHORT).show()
        RecorderService.isAirBusy() -> say(R.string.air_busy)
        else -> act(radio)
    }
}

private fun Context.say(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

/** Who answered [search], and the way out. */
@Composable
internal fun DiscoveryNote(app: AnalyzerApp, search: Discovery, onNode: (Int) -> Unit, onClear: () -> Unit, modifier: Modifier) = Surface(
    modifier, RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surface, tonalElevation = 6.dp,
) {
    val names by produceState(emptyMap<Int, NodeFacts>(), search.answers.size) { value = withContext(Dispatchers.IO) { app.mesh.nodes().associateBy { it.num } } }
    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f, fill = false).heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
            val count = search.answers.size
            Text(
                when {
                    !search.isSent -> stringResource(R.string.not_transmitted)
                    count > 0 -> pluralStringResource(R.plurals.discover_found, count, count)
                    search.isOver -> stringResource(R.string.discover_none)
                    else -> stringResource(R.string.discover_waiting)
                },
                style = MaterialTheme.typography.labelLarge,
            )
            // The ones that hear best come first.
            for (each in search.answers.sortedByDescending { it.there ?: Float.NEGATIVE_INFINITY }) {
                Text(
                    names.titleOf(each.node) + ": " + signalText(each),
                    Modifier.combinedClickable { onNode(each.node) }.padding(vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (search.isOver && search.isSent && count == 0) Text(stringResource(R.string.discover_none_text), style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onClear) { Text(stringResource(R.string.close)) }
    }
}

@Composable
private fun signalText(neighbour: Neighbour) = listOfNotNull(
    neighbour.there?.let { stringResource(R.string.discover_there, it) },
    neighbour.back?.let { stringResource(R.string.discover_back, it) },
).joinToString(", ").ifEmpty { stringResource(R.string.snr_unknown) }

/** The ones who answered [search] and the lines to them, as far as the places are known. The phone stands for a radio that does not know its own. */
internal fun foundFeatures(search: Discovery?, places: Map<Int, Point>, phone: Fix?): FeatureCollection {
    val own = search?.let { places[it.own] ?: phone?.run { Point.fromLngLat(lon, lat) } }
    return FeatureCollection.fromFeatures(
        search?.answers.orEmpty().mapNotNull { places[it.node] }.flatMap { place ->
            listOfNotNull(Feature.fromGeometry(place), own?.let { Feature.fromGeometry(LineString.fromLngLats(listOf(it, place))) })
        },
    )
}

/** Goes under the nodes. */
internal fun addFound(style: Style) {
    style.addSource(GeoJsonSource(FOUND))
    val isPlace = Expression.eq(Expression.geometryType(), Expression.literal("Point"))
    style.addLayer(LineLayer("found-lines", FOUND).withProperties(PropertyFactory.lineColor(THERE_COLOR), PropertyFactory.lineWidth(4f), PropertyFactory.lineDasharray(arrayOf(2f, 1f))))
    style.addLayer(
        CircleLayer("found-rings", FOUND).withFilter(isPlace).withProperties(
            PropertyFactory.circleRadius(24f),
            PropertyFactory.circleColor(THERE_COLOR),
            PropertyFactory.circleOpacity(0.25f),
            PropertyFactory.circleStrokeColor(THERE_COLOR),
            PropertyFactory.circleStrokeWidth(3f),
        ),
    )
}

internal fun showFound(style: Style, found: FeatureCollection) {
    style.getSourceAs<GeoJsonSource>(FOUND)?.setGeoJson(found)
}
