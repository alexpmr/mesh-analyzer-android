package com.pt2vhf.meshanalyzer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.canWrite
import com.pt2vhf.meshanalyzer.core.isNode
import com.pt2vhf.meshanalyzer.core.isRoom
import com.pt2vhf.meshanalyzer.core.plain
import com.pt2vhf.meshanalyzer.core.replyIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val MAX_FOUND = 100
private const val DAY_MS = 24 * 60 * 60_000L

/** From this width on, the list and the conversation go side by side, as on a computer. */
private val WIDE = 600.dp

/** [everyone] there is to write to, each with the conversation had, if any. */
class Inbox(val everyone: List<Pair<Talk, Conversation?>>, val channels: Map<Int, ChannelFacts>, val names: Map<Int, NodeFacts>, val blocked: Set<Int>) {
    /** The channels of the radio, and whoever else there are messages with. */
    val talks = everyone.filter { (talk, had) -> had != null || talk is Talk.Channel }

    /** Those of [some] whose name has [search]. */
    fun find(some: List<Pair<Talk, Conversation?>>, search: String): List<Pair<Talk, Conversation?>> {
        val wanted = search.trim().plain()
        return some.filter { (talk, _) ->
            when (talk) {
                is Talk.Channel -> wanted in "canal ${talk.index} ${channels[talk.index]?.name.orEmpty()}".plain()
                is Talk.Private -> names[talk.node]?.matches(wanted) ?: wanted.isEmpty()
            }
        }
    }
}

/**
 * Everyone the radio [own] can write to: its channels, the favorites, the conversations with the latest first, and then the
 * nodes with none.
 */
fun MeshStore.inbox(own: Int): Inbox {
    // Whoever was erased is still named in the conversations.
    val nodes = nodes(withErased = true).associateBy { it.num }
    val listed = nodes()
    val channels = channels(own)
    val blocked = hidden()
    val had = conversations(own).associateBy { it.latest.talk }
    val reachable = listed.filter { it.num != own && it.num.isNode() && it.num !in blocked && canWrite(nodes[own], it) }
    val stars = reachable.filter { it.isFavorite }.map { Talk.Private(it.num) }.sortedByDescending { had[it]?.latest?.id ?: 0 }
    val others = reachable.map { Talk.Private(it.num) }
    val order: Set<Talk> = LinkedHashSet<Talk>() + channels.keys.map(Talk::Channel) + stars + had.keys + others
    return Inbox(order.map { it to had[it] }, channels, nodes, blocked)
}

/** The conversations of the radio, with the one [asked] for open. [onOpen] gets the one tapped, [onNode] a node to see and [onMenu] one to do something with. [onChannels] goes to the settings of the radio. */
@Composable
fun MessagesScreen(app: AnalyzerApp, asked: Talk?, onOpen: (Talk?) -> Unit, onSettings: () -> Unit, onChannels: () -> Unit, onMenu: (Int) -> Unit, onNode: (Int) -> Unit) {
    val own by app.settings.ownNode.collectAsStateWithLifecycle()
    val radio = own
    if (radio == null) {
        return Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Heading(stringResource(R.string.messages), null, onSettings)
            EmptyMesh(app, R.string.messages_none)
        }
    }
    val inbox by remember(radio) { app.mesh.watch { inbox(radio) } }.collectAsStateWithLifecycle(null)
    val shown = inbox ?: return
    // Blocking someone leaves the conversation with them.
    val open = asked?.takeIf { it !is Talk.Private || it.node !in shown.blocked }
    // An old message found in the search, to open the conversation at.
    var target by rememberSaveable { mutableStateOf<Long?>(null) }
    fun open(talk: Talk?, at: Long? = null) {
        target = at
        onOpen(talk)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val isWide = maxWidth >= WIDE
        val conversation = @Composable { talk: Talk ->
            ConversationScreen(app, radio, talk, shown.names, titleOf(talk, shown), target, onBack = { open(null) }.takeIf { !isWide }, onSettings, onMenu, onNode)
        }
        when {
            isWide -> Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(0.4f)) { TalkList(app, radio, shown, open, onSettings, onChannels, onMenu, ::open) }
                VerticalDivider()
                Column(Modifier.weight(0.6f)) {
                    if (open == null) Text(stringResource(R.string.talk_pick), Modifier.padding(24.dp)) else conversation(open)
                }
            }
            open != null -> conversation(open)
            else -> TalkList(app, radio, shown, null, onSettings, onChannels, onMenu, ::open)
        }
    }
}

@Composable
private fun TalkList(
    app: AnalyzerApp,
    radio: Int,
    inbox: Inbox,
    open: Talk?,
    onSettings: () -> Unit,
    onChannels: () -> Unit,
    onMenu: (Int) -> Unit,
    onOpen: (Talk, Long?) -> Unit,
) {
    var search by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var starting by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Heading(stringResource(R.string.messages), null, onSettings)
        if (inbox.everyone.isEmpty()) return@Column EmptyMesh(app, R.string.messages_none)
        if (inbox.talks.isEmpty()) {
            Text(stringResource(R.string.talks_none), Modifier.padding(vertical = 16.dp))
            Button(onClick = { starting = true }) { Text(stringResource(R.string.talk_new)) }
            return@Column
        }
        OutlinedTextField(
            search,
            { search = it },
            Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.talk_search)) },
            singleLine = true,
        )
        FlowRow {
            TextButton(onClick = { starting = true }) { Text(stringResource(R.string.talk_new)) }
            TextButton(onClick = { searching = true }) { Text(stringResource(R.string.history_search)) }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(inbox.find(inbox.talks, search), key = { it.first.toString() }) { (talk, had) ->
                TalkRow(talk, had, inbox, radio, isOpen = talk == open, onMenu) { onOpen(talk, null) }
                HorizontalDivider()
            }
            item {
                Text(stringResource(R.string.channels_from_radio), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onChannels) { Text(stringResource(R.string.channels_of_radio)) }
            }
        }
    }
    if (searching) {
        SearchDialog(
            app,
            radio,
            inbox,
            onPick = {
                searching = false
                onOpen(it.talk, it.id)
            },
            onDismiss = { searching = false },
        )
    }
    if (starting) {
        NewTalkDialog(
            inbox,
            radio,
            onPick = {
                starting = false
                onOpen(it, null)
            },
            onDismiss = { starting = false },
        )
    }
}

/** Every channel and node that can be written to, also those with no messages yet. */
@Composable
private fun NewTalkDialog(inbox: Inbox, radio: Int, onPick: (Talk) -> Unit, onDismiss: () -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.talk_new)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.talk_search)) }, singleLine = true)
                val found = inbox.find(inbox.everyone, search)
                if (found.isEmpty()) Text(stringResource(R.string.found_none))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(found, key = { it.first.toString() }) { (talk, had) ->
                        TalkRow(talk, had, inbox, radio, isOpen = false, onMenu = null) { onPick(talk) }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A long press on the conversation with a node opens what can be done with it, through [onMenu]. */
@Composable
private fun TalkRow(talk: Talk, had: Conversation?, inbox: Inbox, radio: Int, isOpen: Boolean, onMenu: ((Int) -> Unit)?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth()
        .then(if (isOpen) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)) else Modifier)
        .combinedClickable(
            onLongClickLabel = stringResource(R.string.node_actions),
            onLongClick = if (onMenu != null && talk is Talk.Private) ({ onMenu(talk.node) }) else null,
            onClick = onClick,
        ).padding(vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val node = (talk as? Talk.Private)?.let { inbox.names[it.node] }
    when (talk) {
        is Talk.Channel -> Avatar("#", hue = null)
        is Talk.Private -> Avatar(node.initials(talk.node), hueOf(talk.node))
    }
    Column(Modifier.weight(1f)) {
        Row {
            if (node?.isFavorite == true) Text("★ ", color = Color(0xFFFACC15))
            Text(titleOf(talk, inbox), Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if ((talk as? Talk.Channel)?.let { inbox.channels[it.index] }?.hasOwnKey == true) {
                Icon(painterResource(R.drawable.ic_lock), stringResource(R.string.channel_locked), Modifier.padding(start = 6.dp).size(16.dp))
            }
        }
        val latest = had?.latest
        val text = latest?.let { if (it.isReaction) stringResource(R.string.reacted, it.text) else replyIn(it.text)?.body ?: it.text }
            ?.let { if (latest.from != radio && latest.from != (talk as? Talk.Private)?.node) "${inbox.names.titleOf(latest.from)}: $it" else it }
        Text(
            text ?: stringResource(if (node?.isRoom == true) R.string.room_empty else R.string.talk_empty),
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

@Composable
private fun titleOf(talk: Talk, inbox: Inbox) = when (talk) {
    is Talk.Channel -> {
        val name = inbox.channels[talk.index]?.name.orEmpty()
        if (name.isEmpty()) stringResource(R.string.channel_title, talk.index) else stringResource(R.string.channel_named, talk.index, name)
    }
    is Talk.Private -> inbox.names.titleOf(talk.node)
}

/** Looks for a text in all the conversations of the radio. */
@Composable
private fun SearchDialog(app: AnalyzerApp, radio: Int, inbox: Inbox, onPick: (Message) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    // In days, 0 being everything.
    var period by rememberSaveable { mutableIntStateOf(0) }
    var found by remember { mutableStateOf<List<Message>?>(null) }
    LaunchedEffect(text, period) {
        val wanted = text.trim().plain()
        found = null
        if (wanted.length < 2) return@LaunchedEffect
        // While the person types, it waits.
        delay(300)
        val since = if (period == 0) 0 else System.currentTimeMillis() - period * DAY_MS
        found = withContext(Dispatchers.IO) { app.mesh.search(radio, since, MAX_FOUND) { wanted in it.text.plain() } }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_search)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.history_search_hint)) }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((days, label) in listOf(7 to R.string.period_week, 30 to R.string.period_month, 365 to R.string.period_year, 0 to R.string.period_all)) {
                        FilterChip(period == days, { period = days }, { Text(stringResource(label)) })
                    }
                }
                val some = found
                if (some?.isEmpty() == true) Text(stringResource(R.string.found_none))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(some.orEmpty(), key = { it.id }) { message ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(message) }.padding(vertical = 8.dp)) {
                            Text(
                                "${titleOf(message.talk, inbox)} · ${inbox.names.titleOf(message.from)}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(replyIn(message.text)?.body ?: message.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text(fullTime(message.time), style = MaterialTheme.typography.labelSmall)
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
