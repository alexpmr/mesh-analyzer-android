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

/** What the connected MeshCore radio is and how it is set, with the buttons that make it tell who it is. */
@Composable
internal fun CoreDevice(self: CoreFrame.Self, device: CoreFrame.Device?, advertise: suspend (toAll: Boolean) -> Boolean) =
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val scope = rememberCoroutineScope()
        var isBusy by remember { mutableStateOf(false) }
        var went by remember { mutableStateOf<Boolean?>(null) }
        Text(stringResource(R.string.core_text), style = MaterialTheme.typography.bodySmall)
        Fact(R.string.core_name, self.name)
        Fact(R.string.core_model, device?.model?.ifEmpty { null })
        Fact(R.string.core_version, device?.version?.ifEmpty { null })
        Fact(R.string.core_frequency, stringResource(R.string.core_megahertz, self.frequencyMHz))
        Fact(R.string.core_bandwidth, stringResource(R.string.core_kilohertz, self.bandwidthKHz.toString().removeSuffix(".0")))
        Fact(R.string.core_spread, "SF${self.spreadFactor}")
        Fact(R.string.core_coding, "4/${self.codingRate}")
        Fact(R.string.core_power, stringResource(R.string.core_dbm, self.powerDbm))
        Section(R.string.core_advert)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, toAll) in listOf(R.string.core_advert_near to false, R.string.core_advert_all to true)) {
                OutlinedButton(
                    onClick = {
                        isBusy = true
                        scope.launch {
                            went = advertise(toAll)
                            isBusy = false
                        }
                    },
                    enabled = !isBusy,
                ) { Text(stringResource(label)) }
            }
        }
        went?.let { Text(stringResource(if (it) R.string.core_advert_sent else R.string.core_advert_failed), style = MaterialTheme.typography.bodyMedium) }
        Text(stringResource(R.string.core_advert_text), style = MaterialTheme.typography.bodySmall)
    }
