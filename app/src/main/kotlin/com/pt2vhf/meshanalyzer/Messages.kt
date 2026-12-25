package com.pt2vhf.meshanalyzer

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Badge
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pt2vhf.meshanalyzer.core.MAX_TEXT_BYTES
import com.pt2vhf.meshanalyzer.core.NodeFacts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val SHOWN = 300

private class Inbox(val talks: List<Pair<Talk, Conversation?>>, val channels: Map<Int, String>, val names: Map<Int, NodeFacts>)

/** The channels of the radio, always there, and the nodes that wrote or were written to. [onOpen] gets the one tapped. */
@Composable
fun MessagesScreen(app: AnalyzerApp, open: Talk?, onOpen: (Talk?) -> Unit) {
    val own by app.settings.ownNode.collectAsStateWithLifecycle()
    val radio = own
    if (radio == null) {
        return Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Heading(stringResource(R.string.messages), null)
            EmptyMesh(app, R.string.messages_none)
        }
    }
    val inbox by remember(radio) {
        app.mesh.watch {
            val had = conversations(radio)
            val channels = channels(radio)
            val quiet = channels.keys.map(Talk::Channel).filter { channel -> had.none { it.latest.talk == channel } }
            Inbox(had.map { it.latest.talk to it } + quiet.map { it to null }, channels, nodes().associateBy { it.num })
        }
    }.collectAsStateWithLifecycle(null)
    val shown = inbox ?: return
    if (open != null) return ConversationScreen(app, radio, open, shown.names, titleOf(open, shown)) { onOpen(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Heading(stringResource(R.string.messages), null)
        if (shown.talks.isEmpty()) return@Column EmptyMesh(app, R.string.messages_none)
        Text(stringResource(R.string.messages_text), style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown.talks) { (talk, had) ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(talk) }.padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(titleOf(talk, shown), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val latest = had?.latest
                        val text = latest?.let { if (talk is Talk.Channel && it.from != radio) "${shown.names.titleOf(it.from)}: ${it.text}" else it.text }
                        Text(
                            text ?: stringResource(R.string.talk_empty),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    had?.let {
                        Text(LocalContext.current.ago(it.latest.time).toString(), style = MaterialTheme.typography.labelSmall)
                        if (it.unread > 0) Badge { Text(it.unread.toString()) }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun titleOf(talk: Talk, inbox: Inbox) = when (talk) {
    is Talk.Channel -> stringResource(R.string.channel_title, inbox.channels[talk.index] ?: talk.index.toString())
    is Talk.Private -> inbox.names.titleOf(talk.node)
}

@Composable
private fun ConversationScreen(app: AnalyzerApp, radio: Int, talk: Talk, names: Map<Int, NodeFacts>, title: String, onBack: () -> Unit) {
    val messages by remember(radio, talk) { app.mesh.watch { messages(radio, talk, SHOWN) } }.collectAsStateWithLifecycle(emptyList())
    val connected by RecorderService.mesh.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(talk) {
        openTalk.value = talk
        context.dismissNotice(talk)
        onPauseOrDispose { openTalk.value = null }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(talk, messages.lastOrNull()?.id) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { withContext(Dispatchers.IO) { app.mesh.setSeen(radio, talk) } }
    }
    val time = remember { DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault()) }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
        }
        // The list starts at the bottom, where the latest message is, and stays there as others come.
        val list = rememberLazyListState()
        LaunchedEffect(messages.lastOrNull()?.id) { if (list.firstVisibleItemIndex <= 1) list.scrollToItem(0) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            list,
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
        ) {
            items(messages.reversed(), key = { it.id }) { Bubble(it, names.takeIf { talk is Talk.Channel }, time) }
        }
        val sender = connected?.takeIf { it.ownNode == radio }
        if (sender == null) {
            Text(stringResource(R.string.cannot_send), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
        } else {
            Writer(talk) { text -> RecorderService.send(app, sender, talk, text) }
        }
    }
}

@Composable
private fun Bubble(message: Message, names: Map<Int, NodeFacts>?, time: DateTimeFormatter) {
    val isMine = message.delivery != Delivery.RECEIVED
    Box(Modifier.fillMaxWidth(), if (isMine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 300.dp)
                .background(if (isMine) Color(0xFF14532D) else Color(0xFF1E293B), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (!isMine && names != null) {
                Text(names.titleOf(message.from), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
            SelectionContainer {
                Text(if (message.isReaction) stringResource(R.string.reacted, message.text) else message.text, color = Color.White)
            }
            val sentAt = time.format(Instant.ofEpochMilli(message.time))
            Text(
                listOfNotNull(sentAt, message.delivery.label?.let { stringResource(it) }).joinToString(" · "),
                color = Color(0xFFCBD5E1),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

private val Delivery.label: Int?
    @StringRes get() = when (this) {
        Delivery.RECEIVED -> null
        Delivery.SENDING -> R.string.delivery_sending
        Delivery.SENT -> R.string.delivery_sent
        Delivery.REPEATED -> R.string.delivery_repeated
        Delivery.DELIVERED -> R.string.delivery_delivered
        Delivery.UNCONFIRMED -> R.string.delivery_unconfirmed
        Delivery.FAILED -> R.string.delivery_failed
    }

@Composable
private fun Writer(talk: Talk, onSend: (String) -> Unit) {
    var text by rememberSaveable(talk.toString()) { mutableStateOf("") }
    val size = text.trim().encodeToByteArray().size
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            text,
            { text = it },
            Modifier.weight(1f),
            placeholder = { Text(stringResource(R.string.write_here)) },
            supportingText = { Text(stringResource(R.string.bytes_of, size, MAX_TEXT_BYTES)) },
            isError = size > MAX_TEXT_BYTES,
            maxLines = 4,
        )
        IconButton(
            onClick = {
                onSend(text.trim())
                text = ""
            },
            enabled = size in 1..MAX_TEXT_BYTES,
        ) { Icon(painterResource(R.drawable.ic_send), stringResource(R.string.send)) }
    }
}
