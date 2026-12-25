package com.pt2vhf.meshanalyzer

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.Chat
import com.pt2vhf.meshanalyzer.core.ChatChannel
import com.pt2vhf.meshanalyzer.core.Message
import com.pt2vhf.meshanalyzer.core.Node
import com.pt2vhf.meshanalyzer.core.chat
import com.pt2vhf.meshanalyzer.core.chatsOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What one text packet carries. */
private const val MAX_TEXT_BYTES = 200

private fun keyOf(chat: Chat) = when (chat) {
    is Chat.Channel -> "c${chat.index}"
    is Chat.Direct -> "d${chat.node}"
}

private val CHAT_SAVER = Saver<Chat?, String>(
    save = { chat -> chat?.let(::keyOf).orEmpty() },
    restore = { saved ->
        saved.drop(1).toIntOrNull()?.let { if (saved[0] == 'c') Chat.Channel(it) else Chat.Direct(it) }
    },
)

/** The chats of the channels and with other nodes, and the one open. */
@Composable
fun MessagesScreen(app: MeshAnalyzerApp, modifier: Modifier = Modifier) {
    val version by app.messages.version.collectAsStateWithLifecycle()
    val messages by produceState(emptyList<Message>(), version) { value = withContext(Dispatchers.IO) { app.messages.all() } }
    val own by RecorderService.ownNode.collectAsStateWithLifecycle()
    val channels by RecorderService.channels.collectAsStateWithLifecycle()
    val nodes by RecorderService.nodes.collectAsStateWithLifecycle()
    var open by rememberSaveable(stateSaver = CHAT_SAVER) { mutableStateOf<Chat?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val ownNode = own ?: 0

    Column(modifier.background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        when (val chat = open) {
            null -> ChatList(chatsOf(messages, channels, ownNode).map { it.chat to it.last }, channels, nodes, onOpen = { open = it }) {
                choosing = true
            }

            else -> {
                BackHandler { open = null }
                Conversation(app, chat, messages.filter { it.chat(ownNode) == chat }, channels, nodes) { open = null }
            }
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.chat_choose_node)) },
            text = {
                val others = nodes.values.filter { it.num != own }.sortedBy { it.label.lowercase() }
                if (others.isEmpty()) {
                    Text(stringResource(R.string.chat_no_nodes))
                } else {
                    LazyColumn {
                        items(others, key = { it.num }) { node ->
                            Column(
                                Modifier.fillMaxWidth().clickable {
                                    choosing = false
                                    open = Chat.Direct(node.num)
                                }.padding(vertical = 12.dp),
                            ) {
                                Text(node.longName ?: node.label)
                                Text(node.label, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ColumnScope.ChatList(
    chats: List<Pair<Chat, Message?>>,
    channels: List<ChatChannel>,
    nodes: Map<Int, Node>,
    onOpen: (Chat) -> Unit,
    onNew: () -> Unit,
) {
    Text(stringResource(R.string.tab_messages), Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
    LazyColumn(Modifier.weight(1f)) {
        items(chats, key = { (chat, _) -> keyOf(chat) }) { (chat, last) ->
            Column(Modifier.fillMaxWidth().clickable { onOpen(chat) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(titleOf(chat, channels, nodes), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    last?.let { Text(timeText(it.timeMillis), style = MaterialTheme.typography.bodySmall) }
                }
                Text(
                    last?.text ?: stringResource(R.string.chat_none),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
        }
    }
    OutlinedButton(onClick = onNew, Modifier.padding(16.dp)) { Text(stringResource(R.string.chat_new)) }
}

@Composable
private fun ColumnScope.Conversation(
    app: MeshAnalyzerApp,
    chat: Chat,
    messages: List<Message>,
    channels: List<ChatChannel>,
    nodes: Map<Int, Node>,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recorder by RecorderService.state.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.scrollToItem(messages.size - 1) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.chat_back)) }
    }
    Text(titleOf(chat, channels, nodes), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (messages.isEmpty()) item { Text(stringResource(R.string.chat_none), Modifier.padding(16.dp)) }
        items(messages, key = { "${it.from}-${it.id}" }) { message -> Bubble(message, chat is Chat.Channel, nodes) }
    }
    val connected = recorder.phase == Phase.CONNECTED
    val tooLong = text.encodeToByteArray().size > MAX_TEXT_BYTES
    when {
        !connected -> Text(stringResource(R.string.chat_not_connected), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        tooLong -> Text(stringResource(R.string.chat_too_long), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
    }
    Row(Modifier.imePadding().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text(stringResource(R.string.chat_hint)) })
        Button(
            onClick = {
                sending = true
                scope.launch {
                    if (RecorderService.send(app, text.trim(), chat)) text = ""
                    else Toast.makeText(context, R.string.chat_failed, Toast.LENGTH_SHORT).show()
                    sending = false
                }
            },
            enabled = connected && !sending && !tooLong && text.isNotBlank(),
        ) { Text(stringResource(R.string.chat_send)) }
    }
}

@Composable
private fun Bubble(message: Message, showSender: Boolean, nodes: Map<Int, Node>) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 300.dp).background(
                if (message.mine) Color(0xFF14532D) else Color(0xFF1E293B),
                RoundedCornerShape(12.dp),
            ).padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (showSender && !message.mine) {
                Text(nodes[message.from]?.label ?: "!%08x".format(message.from), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
            Text(message.text, color = Color.White)
            val signal = message.rssi?.let { rssi -> stringResource(R.string.chat_signal, rssi, message.snr ?: 0f) }
            Text(listOfNotNull(timeText(message.timeMillis), signal).joinToString("  "), style = MaterialTheme.typography.labelSmall, color = Color(0xFFB4C7E5))
        }
    }
}

@Composable
private fun titleOf(chat: Chat, channels: List<ChatChannel>, nodes: Map<Int, Node>): String = when (chat) {
    is Chat.Channel -> channels.firstOrNull { it.index == chat.index }?.name?.ifEmpty { null }
        ?: if (chat.index == 0) stringResource(R.string.channel_primary) else stringResource(R.string.channel_n, chat.index)

    is Chat.Direct -> nodes[chat.node]?.let { it.longName ?: it.label } ?: "!%08x".format(chat.node)
}

/** The hour for today's, with the day for older ones. */
private fun timeText(millis: Long): String {
    val time = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val pattern = if (time.toLocalDate() == LocalDate.now()) "HH:mm" else "dd/MM HH:mm"
    return time.format(DateTimeFormatter.ofPattern(pattern))
}
