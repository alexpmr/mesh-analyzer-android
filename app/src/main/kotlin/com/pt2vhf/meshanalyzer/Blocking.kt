package com.pt2vhf.meshanalyzer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pt2vhf.meshanalyzer.core.nodeId

private const val REPORTS_TO = "alexpmr@gmail.com"
private const val MAX_DETAILS = 1_000

/** Why someone is reported. */
internal enum class Reason(@param:StringRes val label: Int) {
    HARASSMENT(R.string.reason_harassment),
    HATE(R.string.reason_hate),
    SEXUAL(R.string.reason_sexual),
    ILLEGAL(R.string.reason_illegal),
    SPAM(R.string.reason_spam),
    OTHER(R.string.reason_other),
}

/** What the person agrees with before writing. With no [onAccept] it is only to be read. */
@Composable
internal fun RulesDialog(onAccept: (() -> Unit)?, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.rules)) },
    text = { Text(stringResource(R.string.rules_text), Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = { TextButton(onClick = onAccept ?: onDismiss) { Text(stringResource(if (onAccept == null) R.string.close else R.string.accept)) } },
    dismissButton = { if (onAccept != null) TextButton(onClick = onDismiss) { Text(stringResource(R.string.not_now)) } },
)

/** Asks before blocking the node [num], called [name]. */
@Composable
internal fun BlockDialog(app: AnalyzerApp, num: Int, name: String, onDone: () -> Unit) = AlertDialog(
    onDismissRequest = onDone,
    title = { Text(stringResource(R.string.block_title, name)) },
    text = { Text(stringResource(R.string.block_text), Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = {
        TextButton(onClick = {
            RecorderService.setBlocked(app, num, true)
            onDone()
        }) { Text(stringResource(R.string.block)) }
    },
    dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
)

/** Prepares an e-mail about the node [num], called [name], or about its [message]. Only the person sends it. */
@Composable
internal fun ReportDialog(app: AnalyzerApp, num: Int, name: String, message: Message?, onDone: () -> Unit) {
    val context = LocalContext.current
    var reason by rememberSaveable { mutableStateOf<Reason?>(null) }
    var details by rememberSaveable { mutableStateOf("") }
    var alsoBlock by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.report_title, name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                message?.let { Text("“${it.text}”", maxLines = 4) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (each in Reason.entries) FilterChip(reason == each, { reason = each }, { Text(stringResource(each.label)) })
                }
                OutlinedTextField(details, { details = it.take(MAX_DETAILS) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.report_details)) }, maxLines = 4)
                SwitchRow(stringResource(R.string.report_block), alsoBlock) { alsoBlock = it }
                Text(stringResource(R.string.report_text, REPORTS_TO), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    reason?.let { context.writeReport(context.reportOf(num, name, message, it, details.trim())) }
                    if (alsoBlock) RecorderService.setBlocked(app, num, true)
                    onDone()
                },
                enabled = reason != null,
            ) { Text(stringResource(R.string.report_write)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
    )
}

/** What the e-mail says. It tells nothing of who reports. */
internal fun Context.reportOf(num: Int, name: String, message: Message?, reason: Reason, details: String): String = listOfNotNull(
    getString(R.string.report_node, name, nodeId(num)),
    getString(R.string.report_reason, getString(reason.label)),
    message?.let { getString(if (it.talk is Talk.Channel) R.string.report_in_channel else R.string.report_in_private, fullTime(it.time)) },
    message?.let { getString(R.string.report_message, it.text) },
    details.ifEmpty { null }?.let { getString(R.string.report_said, it) },
    getString(R.string.report_version, BuildConfig.VERSION_NAME),
).joinToString("\n\n")

private fun Context.writeReport(text: String) {
    val subject = getString(R.string.report_subject)
    val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$REPORTS_TO?subject=${Uri.encode(subject)}&body=${Uri.encode(text)}"))
    try {
        startActivity(mail)
    } catch (_: ActivityNotFoundException) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
        Toast.makeText(this, getString(R.string.report_copied, REPORTS_TO), Toast.LENGTH_LONG).show()
    }
}
