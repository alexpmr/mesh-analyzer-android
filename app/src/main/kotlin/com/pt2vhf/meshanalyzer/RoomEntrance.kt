package com.pt2vhf.meshanalyzer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.CORE_PASSWORD_BYTES
import com.pt2vhf.meshanalyzer.core.CoreAccess

/** What goes where the person would write to [room], while there is something to do before. Returns whether it is possible to write. */
@Composable
internal fun RoomEntrance(app: AnalyzerApp, radio: MeshCoreRadio, room: Int, access: CoreAccess?): Boolean {
    val state = radio.rooms.collectAsStateWithLifecycle().value[room]
    var isTrying by remember(room) { mutableStateOf(false) }
    if (state == RoomState.ENTERING) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.room_entering), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        // Back from a lost connection, there is no need to wait.
        return access?.canPost == true
    }
    val trouble = when (state) {
        RoomState.SILENT -> R.string.room_silent
        RoomState.REFUSED -> R.string.room_refused
        else -> null
    }
    if (access == null || isTrying) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (trouble != null) Text(stringResource(trouble), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.room_text), style = MaterialTheme.typography.bodySmall)
            PasswordRow(R.string.room_enter) {
                isTrying = false
                RecorderService.enterRoom(app, radio, room, it)
            }
        }
        return false
    }
    val words = trouble ?: R.string.room_read_only.takeIf { !access.canPost } ?: return true
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(words), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { isTrying = true }) { Text(stringResource(R.string.room_again)) }
    }
    return access.canPost
}

/** The password goes to [onEnter] and is kept nowhere. */
@Composable
internal fun PasswordRow(action: Int, isOn: Boolean = true, onEnter: (String) -> Unit) = Row(
    Modifier.fillMaxWidth(),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterVertically,
) {
    var password by remember { mutableStateOf("") }
    val fits = password.encodeToByteArray().size <= CORE_PASSWORD_BYTES
    OutlinedTextField(
        password, { password = it }, Modifier.weight(1f), isOn,
        label = { Text(stringResource(R.string.password)) },
        isError = !fits,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        singleLine = true,
    )
    Button(onClick = {
        onEnter(password)
        password = ""
    }, enabled = isOn && fits) { Text(stringResource(action)) }
}
