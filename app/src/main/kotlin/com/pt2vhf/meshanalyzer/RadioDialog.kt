package com.pt2vhf.meshanalyzer

import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch

/** What a search for radios has found so far. */
class RadioSearch {
    var radios by mutableStateOf(emptyList<FoundRadio>())
        internal set

    /** Whether the scan is not working. */
    var failed by mutableStateOf(false)
        internal set

    /** The devices on the cable that are not known to be radios. */
    var unknown by mutableStateOf(emptyList<String>())
        internal set

    /** Everything that was heard, radio or not. */
    internal val around = mutableStateMapOf<String, Unit>()
    val heardCount get() = around.size
}

/** Looks for radios while on screen and [isOn]. It starts over with each new [round]. [known] are the addresses of those already used. */
@Composable
fun rememberRadioSearch(known: Set<String>, isOn: Boolean = true, round: Int = 0): RadioSearch {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val search = remember(round) { RadioSearch() }
    val latestKnown by rememberUpdatedState(known)
    LaunchedEffect(search, isOn) {
        if (!isOn) return@LaunchedEffect
        val heard = ConcurrentHashMap<String, Sighting>()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                // Android refuses a scan for a while after several in a row, and Bluetooth may be turned on later.
                val scan = scanAround().retryWhen { cause, _ ->
                    Log.i("Radios", "The scan stopped", cause)
                    search.failed = true
                    delay(5_000)
                    true
                }
                scan.collect { told ->
                    search.failed = false
                    search.around[told.address] = Unit
                    val radio = told.radio ?: return@collect
                    // Some advertisements leave the name out; keep the one already seen.
                    val before = heard.put(radio.address, Sighting(radio.copy(name = radio.name ?: heard[radio.address]?.radio?.name), SystemClock.elapsedRealtime()))
                    if (before == null) search.radios = radiosAtHand(context.radiosOfThisPhone(latestKnown), heard.values, SystemClock.elapsedRealtime())
                }
            }
            while (true) {
                search.radios = radiosAtHand(context.radiosOfThisPhone(latestKnown), heard.values, SystemClock.elapsedRealtime())
                search.unknown = context.unknownUsbDevices()
                delay(2_000)
            }
        }
    }
    return search
}

@get:StringRes
val Link.label
    get() = when (this) {
        Link.NEARBY -> R.string.radio_nearby
        Link.PAIRED -> R.string.radio_paired
        Link.IN_USE -> R.string.radio_in_use
        Link.CABLE -> R.string.radio_cable
    }

/** How the search goes. */
@Composable
fun searchText(search: RadioSearch) =
    if (search.failed) stringResource(R.string.scan_failed) else stringResource(R.string.scanning, search.heardCount, search.radios.count { it.link == Link.NEARBY })

/** The radios to choose from, wherever they are. [known] are the addresses of those already used. */
@Composable
fun RadioDialog(known: Set<String>, onPick: (Radio) -> Unit, onDismiss: () -> Unit) {
    val search = rememberRadioSearch(known)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_radio)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(searchText(search))
                val list = rememberLazyListState()
                LazyColumn(Modifier.weight(1f, fill = false), list) {
                    // Always first, also because the list holds on to its first item: without one that stays, a radio
                    // found later would come in above the part on screen, out of sight.
                    item(key = "cable") {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                            Text(stringResource(R.string.usb_title))
                            val status = when {
                                search.radios.any { it.link == Link.CABLE } -> stringResource(R.string.usb_found)
                                search.unknown.isNotEmpty() -> stringResource(R.string.usb_unknown, search.unknown.joinToString())
                                else -> stringResource(R.string.usb_none)
                            }
                            Text(status, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    items(search.radios, key = { it.radio.address }) { each ->
                        val (radio, link) = each
                        Column(Modifier.fillMaxWidth().clickable { onPick(radio) }.padding(vertical = 12.dp)) {
                            Text(radio.name ?: stringResource(R.string.unnamed_radio))
                            Text(radio.address, style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(link.label), style = MaterialTheme.typography.bodySmall)
                            if (each.isMeshCore) Text(stringResource(R.string.radio_mesh_core), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (hint in listOf(R.string.scan_missing, R.string.scan_hint)) {
                                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (list.canScrollForward) Text(stringResource(R.string.scroll_more), color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
