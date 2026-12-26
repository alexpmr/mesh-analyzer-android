package com.pt2vhf.meshanalyzer

import android.util.Log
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.retryWhen

/** The radios to choose from, wherever they are. [known] are the addresses of those already used. */
@Composable
fun RadioDialog(known: Set<String>, onPick: (Radio) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val found = remember { mutableStateMapOf<String, FoundRadio>() }
    var failed by remember { mutableStateOf(false) }
    var unknown by remember { mutableStateOf(emptyList<String>()) }
    val around = remember { mutableStateMapOf<String, Unit>() }
    LaunchedEffect(Unit) {
        // Android refuses a scan for a while after several in a row, and Bluetooth may be turned on later.
        val scan = scanAround().retryWhen { cause, _ ->
            Log.i("Radios", "The scan stopped", cause)
            failed = true
            delay(5_000)
            true
        }
        scan.collect { heard ->
            failed = false
            around[heard.address] = Unit
            val radio = heard.radio ?: return@collect
            // Some advertisements leave the name out; keep the one already seen.
            val name = radio.name ?: found[radio.address]?.radio?.name
            found[radio.address] = FoundRadio(Radio(radio.address, name), Link.NEARBY)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            for (radio in context.radiosOfThisPhone(known)) {
                // One heard in the scan is free, unless some app has connected to it since.
                if (radio.link != Link.PAIRED || found[radio.radio.address]?.link != Link.NEARBY) found[radio.radio.address] = radio
            }
            val plugged = context.usbRadios().map { it.address }
            found.keys.filter { isUsbAddress(it) && it !in plugged }.forEach(found::remove)
            unknown = context.unknownUsbDevices()
            delay(2_000)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_radio)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (failed) stringResource(R.string.scan_failed) else stringResource(R.string.scanning, around.size, found.values.count { it.link == Link.NEARBY }))
                val list = rememberLazyListState()
                LazyColumn(Modifier.weight(1f, fill = false), list) {
                    // Always first, also because the list holds on to its first item: without one that stays, a radio
                    // found later would come in above the part on screen, out of sight.
                    item(key = "cable") {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                            Text(stringResource(R.string.usb_title))
                            val status = when {
                                found.values.any { it.link == Link.CABLE } -> stringResource(R.string.usb_found)
                                unknown.isNotEmpty() -> stringResource(R.string.usb_unknown, unknown.joinToString())
                                else -> stringResource(R.string.usb_none)
                            }
                            Text(status, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    items(found.values.inOrder(), key = { it.radio.address }) { each ->
                        val (radio, link) = each
                        Column(Modifier.fillMaxWidth().clickable(!each.isMeshCore) { onPick(radio) }.padding(vertical = 12.dp)) {
                            Text(radio.name ?: stringResource(R.string.unnamed_radio))
                            Text(radio.address, style = MaterialTheme.typography.bodySmall)
                            if (each.isMeshCore) Text(stringResource(R.string.radio_mesh_core), style = MaterialTheme.typography.bodySmall)
                            else when (link) {
                                Link.NEARBY -> R.string.radio_nearby
                                Link.PAIRED -> R.string.radio_paired
                                Link.IN_USE -> R.string.radio_in_use
                                Link.CABLE -> R.string.radio_cable
                            }.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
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
