package com.pt2vhf.meshanalyzer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pt2vhf.meshanalyzer.core.CoreFrame
import kotlinx.coroutines.launch

/** What the connected MeshCore radio is, with the buttons that make it tell who it is and restart. */
@Composable
internal fun CoreDevice(device: CoreFrame.Device?, advertise: suspend (toAll: Boolean) -> Boolean, restart: suspend () -> Boolean) =
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val scope = rememberCoroutineScope()
        var isBusy by remember { mutableStateOf(false) }
        var said by remember { mutableStateOf<Int?>(null) }
        fun act(done: Int, failed: Int, what: suspend () -> Boolean) {
            isBusy = true
            scope.launch {
                said = if (what()) done else failed
                isBusy = false
            }
        }
        Fact(R.string.core_model, device?.model?.ifEmpty { null })
        Fact(R.string.core_version, device?.version?.ifEmpty { null })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, toAll) in listOf(R.string.core_advert_near to false, R.string.core_advert_all to true)) {
                OutlinedButton(onClick = { act(R.string.core_advert_sent, R.string.core_advert_failed) { advertise(toAll) } }, enabled = !isBusy) { Text(stringResource(label)) }
            }
            OutlinedButton(onClick = { act(R.string.core_restarting, R.string.core_restart_failed, restart) }, enabled = !isBusy) { Text(stringResource(R.string.core_restart)) }
        }
        said?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
        Text(stringResource(R.string.core_advert_text), style = MaterialTheme.typography.bodySmall)
    }
