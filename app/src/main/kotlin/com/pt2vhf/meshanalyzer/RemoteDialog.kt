package com.pt2vhf.meshanalyzer

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.CORE_TEXT_BYTES
import com.pt2vhf.meshanalyzer.core.CoreAccess
import com.pt2vhf.meshanalyzer.core.CoreKind
import com.pt2vhf.meshanalyzer.core.CoreStats
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.accepts
import com.pt2vhf.meshanalyzer.core.chargeAt
import com.pt2vhf.meshanalyzer.core.isDrastic
import com.pt2vhf.meshanalyzer.core.remoteSettingsOf
import com.pt2vhf.meshanalyzer.core.tell

/** The mark that tells the answers apart goes along with the order. */
private const val MAX_ORDER_BYTES = CORE_TEXT_BYTES - 3

/** How a repeater or a room server is, and what its administrator can change in it over the air. */
@Composable
internal fun RemoteDialog(radio: MeshCoreRadio, num: Int, names: Map<Int, NodeFacts>, onDismiss: () -> Unit) {
    val remote = remember(radio, num) { radio.remote(num) }
    val state by remote.state.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(names.titleOf(num)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { RemoteContents(state, remote, names) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
internal fun RemoteContents(state: RemoteState, remote: RemoteControl, names: Map<Int, NodeFacts>) {
    val isFree = state.work == null
    var drasticOrder by remember { mutableStateOf<String?>(null) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    fun give(order: String) = if (isDrastic(order)) drasticOrder = order else remote.tell(order)
    state.work?.let { work ->
        Text(
            stringResource(
                when (work) {
                    RemoteWork.ENTERING -> R.string.remote_entering
                    RemoteWork.COUNTING -> R.string.remote_counting
                    RemoteWork.READING -> R.string.remote_reading
                    RemoteWork.WRITING -> R.string.remote_writing
                    RemoteWork.ORDERING -> R.string.remote_ordering
                },
            ),
        )
        if (work == RemoteWork.READING || work == RemoteWork.WRITING) LinearProgressIndicator({ state.step }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (state.isSilent) Text(stringResource(R.string.remote_silent), color = MaterialTheme.colorScheme.error)
    state.failure?.let { Text(stringResource(if (it == Entry.Refused) R.string.room_refused else R.string.room_silent), color = MaterialTheme.colorScheme.error) }
    if (state.access != CoreAccess.ADMIN) {
        Text(stringResource(if (state.access == null) R.string.remote_text else R.string.remote_guest), style = MaterialTheme.typography.bodySmall)
        PasswordRow(R.string.remote_enter, isFree, remote::enter)
        if (state.access == null) return
    }
    Section(R.string.remote_stats)
    state.stats?.let { Stats(it) }
    OutlinedButton(onClick = remote::readStats, enabled = isFree) { Text(stringResource(R.string.remote_stats_read)) }
    if (state.access != CoreAccess.ADMIN) return
    HorizontalDivider()
    Section(R.string.remote_settings)
    Settings(state, remote, isFree) { reviewing = true }
    HorizontalDivider()
    Section(R.string.remote_actions)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val actions = listOfNotNull(
            R.string.core_advert_near to "advert.zerohop", R.string.core_advert_all to "advert",
            (R.string.remote_neighbors to "neighbors").takeIf { remote.kind == CoreKind.REPEATER },
            R.string.remote_clock to "clock", R.string.remote_clock_sync to "clock sync", R.string.remote_version to "ver",
            R.string.remote_clear to "clear stats", R.string.remote_restart to "reboot",
        )
        for ((label, order) in actions) OutlinedButton(onClick = { give(order) }, enabled = isFree) { Text(stringResource(label)) }
    }
    HorizontalDivider()
    Section(R.string.remote_order)
    Order(isFree, ::give)
    for (line in state.lines) Column {
        Text("> ${line.order}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        val neighbors = line.neighbors?.map { heard ->
            val ago = DateUtils.formatElapsedTime(heard.secondsAgo.coerceAtLeast(0))
            stringResource(R.string.remote_neighbor, names.titleOf(heard.node), ago, stringResource(R.string.snr, heard.snr))
        }?.joinToString("\n")
        Text(neighbors ?: line.reply ?: stringResource(if (line.isAwaited) R.string.remote_no_answer else R.string.remote_sent), style = MaterialTheme.typography.bodyMedium)
    }
    drasticOrder?.let { order ->
        Sure(stringResource(R.string.remote_sure, order.substringBefore(" ")), { drasticOrder = null }, { Text(stringResource(R.string.remote_sure_text)) }) {
            drasticOrder = null
            remote.tell(order)
        }
    }
    if (reviewing) Sure(stringResource(R.string.remote_review), { reviewing = false }, {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val changes = state.changes(remote.kind)
            for (danger in changes.mapNotNull { it.first.danger }.distinct()) Text(stringResource(danger.warning), color = MaterialTheme.colorScheme.error)
            for ((setting, value) in changes) Text("${setting.label}: ${setting.kind.tell(value)}")
        }
    }) {
        reviewing = false
        remote.save()
    }
}

@Composable
private fun Settings(state: RemoteState, remote: RemoteControl, isFree: Boolean, onSave: () -> Unit) {
    if (state.values.isEmpty()) {
        Text(stringResource(R.string.remote_settings_text), style = MaterialTheme.typography.bodySmall)
        return OutlinedButton(onClick = remote::readSettings, enabled = isFree) { Text(stringResource(R.string.device_read)) }
    }
    for (setting in remoteSettingsOf(remote.kind)) {
        // One that this firmware does not have is left out. Of a password that it does not tell, all there is to know is that there is one.
        val has = state.values[setting.key] ?: if (setting.isWriteOnly) "?" else continue
        SettingField(setting.label, setting.kind, has, state.draft[setting.key], isFree) { remote.type(setting.key, it) }
    }
    val changes = state.changes(remote.kind)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onSave, enabled = isFree && changes.isNotEmpty() && changes.all { (setting, value) -> setting.kind.accepts(value) }) { Text(stringResource(R.string.save)) }
        if (changes.isEmpty()) TextButton(onClick = remote::readSettings, enabled = isFree) { Text(stringResource(R.string.device_read_again)) }
        else TextButton(onClick = remote::discard, enabled = isFree) { Text(stringResource(R.string.device_discard)) }
    }
    for (result in state.results) {
        val end = if (result.isWritten) stringResource(R.string.remote_written) else result.reply ?: stringResource(R.string.remote_not_written)
        Text("${result.setting.label}: $end", color = if (result.isWritten) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Stats(stats: CoreStats) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (stats.millivolts > 0) Fact(R.string.fact_battery, "${chargeAt(stats.millivolts)}% · ${stringResource(R.string.volts, stats.millivolts / 1000f)}")
    Fact(R.string.remote_up, stringResource(R.string.remote_days, stats.upTime / 86_400, DateUtils.formatElapsedTime(stats.upTime % 86_400)))
    Fact(R.string.remote_packets, stringResource(R.string.remote_packets_of, stats.received, stats.sent))
    if (stats.upTime > 0) Fact(R.string.remote_air, listOfNotNull(
        stringResource(R.string.remote_air_sent, 100f * stats.sendingTime / stats.upTime),
        stats.receivingTime?.let { stringResource(R.string.remote_air_received, 100f * it / stats.upTime) },
    ).joinToString(" · "))
    Fact(R.string.remote_last, "${stringResource(R.string.snr, stats.snr)} · ${stringResource(R.string.core_dbm, stats.rssi)}")
    Fact(R.string.remote_noise, stringResource(R.string.core_dbm, stats.noiseDbm))
    Fact(R.string.remote_waiting, stats.waiting.toString())
    Fact(R.string.remote_posts, stats.posts?.toString())
}

@Composable
private fun Order(isFree: Boolean, onGive: (String) -> Unit) {
    // Not saved with the screen, as it may have a password.
    var order by remember { mutableStateOf("") }
    val fits = order.encodeToByteArray().size <= MAX_ORDER_BYTES
    Text(stringResource(R.string.remote_order_text), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(order, { order = it }, Modifier.weight(1f), isFree, isError = !fits, singleLine = true)
        Button(onClick = {
            onGive(order.trim())
            order = ""
        }, enabled = isFree && fits && order.isNotBlank()) { Text(stringResource(R.string.send)) }
    }
}

@Composable
private fun Sure(title: String, onDismiss: () -> Unit, text: @Composable () -> Unit, onDo: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = text,
    confirmButton = { TextButton(onClick = onDo) { Text(stringResource(R.string.remote_go)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)
