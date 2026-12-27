package com.pt2vhf.meshanalyzer

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun BackupPage(app: AnalyzerApp) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<Int?>(null) }
    var found by remember { mutableStateOf<BackupFacts?>(null) }
    val save = rememberLauncherForActivityResult(CreateDocument("application/zip")) { file: Uri? ->
        if (file == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    app.writeBackup(context.contentResolver.openOutputStream(file, "wt") ?: throw IOException("No file"))
                    true
                } catch (e: IOException) {
                    Log.w("Backup", "Not saved", e)
                    false
                }
            }
            busy = false
            Toast.makeText(context, if (saved) R.string.backup_done else R.string.backup_failed, Toast.LENGTH_LONG).show()
        }
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { file: Uri? ->
        if (file == null) return@rememberLauncherForActivityResult
        busy = true
        refusal = null
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    found = app.stageBackup(context.contentResolver.openInputStream(file) ?: throw IOException("No file"))
                } catch (e: IOException) {
                    Log.w("Backup", "Not restored", e)
                    refusal = when ((e as? BackupException)?.refusal) {
                        Refusal.NOT_A_COPY -> R.string.restore_not_a_copy
                        Refusal.NEWER -> R.string.restore_newer
                        Refusal.DAMAGED -> R.string.restore_damaged
                        null -> R.string.restore_failed
                    }
                }
            }
            busy = false
        }
    }
    Text(stringResource(R.string.backup_text))
    Text(stringResource(R.string.backup_warning), color = MaterialTheme.colorScheme.error)
    OutlinedButton(onClick = { save.launch("mesh-analyzer-${LocalDate.now()}.zip") }, enabled = !busy) { Text(stringResource(R.string.backup_save)) }
    HorizontalDivider()
    Text(stringResource(R.string.restore_text))
    OutlinedButton(onClick = { open.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = !busy) { Text(stringResource(R.string.restore_open)) }
    if (busy) Text(stringResource(R.string.backup_busy))
    refusal?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    val facts = found ?: return
    fun cancel() {
        found = null
        app.dropStaged()
    }
    AlertDialog(
        onDismissRequest = ::cancel,
        title = { Text(stringResource(R.string.restore_ask)) },
        text = {
            val date = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(facts.madeAt))
            Text(stringResource(R.string.restore_facts, date, facts.version, facts.messages, facts.readings))
        },
        confirmButton = {
            TextButton(onClick = {
                found = null
                try {
                    activity?.restoreStaged()
                } catch (e: IOException) {
                    Log.w("Backup", "Not restored", e)
                    refusal = R.string.restore_failed
                }
            }) { Text(stringResource(R.string.restore_replace)) }
        },
        dismissButton = { TextButton(onClick = ::cancel) { Text(stringResource(R.string.cancel)) } },
    )
}
