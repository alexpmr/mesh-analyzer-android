package com.pt2vhf.meshanalyzer

import android.content.ClipData
import android.content.ClipboardManager
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pt2vhf.meshanalyzer.core.CORE_TEXT_BYTES
import com.pt2vhf.meshanalyzer.core.MAX_PIECES
import com.pt2vhf.meshanalyzer.core.MAX_TEXT_BYTES
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.hueOf
import com.pt2vhf.meshanalyzer.core.isMeshCore
import com.pt2vhf.meshanalyzer.core.isRoom
import com.pt2vhf.meshanalyzer.core.mentionIn
import com.pt2vhf.meshanalyzer.core.nodeId
import com.pt2vhf.meshanalyzer.core.piecesOf
import com.pt2vhf.meshanalyzer.core.plain
import com.pt2vhf.meshanalyzer.core.quoteOf
import com.pt2vhf.meshanalyzer.core.replyIn
import com.pt2vhf.meshanalyzer.core.withEmoji
import com.pt2vhf.meshanalyzer.core.withMention
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHOWN = 300

/** Messages of the same person this close together go as one block. */
private const val GROUP_MS = 5 * 60_000L
private const val MAX_MENTIONS = 6

private val fullTime = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")

fun fullTime(time: Long): String = fullTime.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(time))

private val emojis = listOf("😀", "😂", "😊", "🥰", "😍", "👍", "👍🏽", "❤️", "💛", "🎉", "👏", "🙏", "📡", "📻", "🌦️", "⚡", "🔋", "🛰️", "🇧🇷", "✅")

/** The same colour in every place a node shows up, and in the version for computers. */
fun hueOf(node: Int) = hueOf(nodeId(node))

private fun hueColor(hue: Int) = Color.hsl(hue.toFloat(), 0.65f, 0.72f)

fun NodeFacts?.initials(num: Int) = (this?.shortName ?: this?.title ?: nodeId(num).takeLast(4)).let { it.substring(0, it.offsetByCodePoints(0, minOf(2, it.codePointCount(0, it.length)))) }.uppercase()

@Composable
fun Avatar(text: String, hue: Int?) = Box(
    Modifier.size(36.dp).background(hue?.let { Color.hsl(it.toFloat(), 0.45f, 0.32f) } ?: Color(0xFF14532D), CircleShape),
    Alignment.Center,
) { Text(text, color = Color.White, maxLines = 1, fontSize = 13.sp, fontWeight = FontWeight.Bold) }

/** What to call a node in what goes on the air: never the nickname, which is only for this phone. */
internal fun Map<Int, NodeFacts>.publicName(num: Int) = this[num]?.longName ?: nodeId(num)

@Composable
fun ConversationScreen(
    app: AnalyzerApp,
    radio: Int,
    talk: Talk,
    names: Map<Int, NodeFacts>,
    title: String,
    target: Long?,
    onBack: (() -> Unit)?,
    onSettings: () -> Unit,
    onMenu: (Int) -> Unit,
    onNode: (Int) -> Unit,
) {
    val messages by remember(radio, talk, target) { app.mesh.watch { messages(radio, talk, SHOWN, target) } }.collectAsStateWithLifecycle(emptyList())
    val reactions by remember(radio, talk) { app.mesh.watch { reactions(radio, talk) } }.collectAsStateWithLifecycle(emptyMap())
    val connected by RecorderService.mesh.collectAsStateWithLifecycle()
    val room = (talk as? Talk.Private)?.node?.takeIf { names[it]?.isRoom == true }
    val access by remember(radio, room) { app.mesh.watch { room?.let { rooms(radio)[it] } } }.collectAsStateWithLifecycle(null)
    val context = LocalContext.current
    LifecycleResumeEffect(talk) {
        openTalk.value = talk
        context.dismissNotice(talk)
        onPauseOrDispose { openTalk.value = null }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest = messages.lastOrNull()?.id
    val latestReaction = reactions.values.maxOfOrNull { it.last().id }
    LaunchedEffect(talk, latest, latestReaction) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { withContext(Dispatchers.IO) { app.mesh.setSeen(radio, talk) } }
    }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    var quote by rememberSaveable(talk.toString()) { mutableStateOf<String?>(null) }
    var detailed by remember { mutableStateOf<Message?>(null) }
    var repeating by remember { mutableStateOf<Message?>(null) }
    var reacting by remember { mutableStateOf<Message?>(null) }
    var reacted by remember { mutableStateOf<Long?>(null) }
    var blocking by remember { mutableStateOf<Message?>(null) }
    var reporting by remember { mutableStateOf<Message?>(null) }
    val mayWrite by app.settings.rulesAccepted.on.collectAsStateWithLifecycle()
    var reading by rememberSaveable { mutableStateOf(false) }
    val sender = connected?.takeIf { it.ownNode == radio }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
            val seen = if (talk !is Talk.Private) Modifier else {
                Modifier.combinedClickable(onLongClickLabel = stringResource(R.string.node_actions), onLongClick = { onMenu(talk.node) }) { onNode(talk.node) }
            }
            Text(title, seen.weight(1f).padding(8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
            val core = sender as? MeshCoreRadio
            if (room != null && access != null && core != null) TextButton(onClick = { RecorderService.leaveRoom(app, core, room) }) { Text(stringResource(R.string.room_leave)) }
            // Beside the list, it is there.
            if (onBack != null) SettingsButton(onSettings)
        }
        // The list starts at the bottom, where the latest message is, and stays there as others come.
        val list = rememberLazyListState()
        val scope = rememberCoroutineScope()
        var readTo by remember(talk) { mutableLongStateOf(0) }
        val atEnd by remember { derivedStateOf { list.firstVisibleItemIndex <= 1 } }
        LaunchedEffect(latest) { if (atEnd && target == null || messages.lastOrNull()?.delivery == Delivery.SENDING) list.scrollToItem(0) }
        LaunchedEffect(latest, atEnd) { if (atEnd && latest != null) readTo = latest }
        LaunchedEffect(target, messages.isNotEmpty()) {
            val place = messages.asReversed().indexOfFirst { it.id == target }
            if (place >= 0) list.scrollToItem(place)
        }
        Box(Modifier.weight(1f)) {
            val newest = messages.asReversed()
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), list, reverseLayout = true) {
                itemsIndexed(newest, key = { _, message -> message.id }) { i, message ->
                    val before = newest.getOrNull(i + 1)
                    val isGrouped = before != null && before.from == message.from && message.time - before.time in 0..GROUP_MS
                    Bubble(message, reactions[message.id].orEmpty(), names, talk is Talk.Channel || room != null, isGrouped, message.id == target, now, { reacted = message.id }) { dismiss ->
                        val act = { what: () -> Unit ->
                            {
                                dismiss()
                                what()
                            }
                        }
                        MessageActions(
                            message,
                            canSend = sender != null,
                            canReply = sender != null || room == null,
                            canReact = sender?.canReact(message) == true && message.delivery !in unsent && (room == null || access?.canPost == true),
                            onReact = act { if (mayWrite) reacting = message else reading = true },
                            onReply = act { quote = quoteOf(names.publicName(message.from), message.text) },
                            onAgain = act { repeating = message },
                            onNow = act { sender?.let { RecorderService.sendAgain(app, it, message) } },
                            onStop = act { RecorderService.stopWaiting(app, message) },
                            onBlock = act { blocking = message },
                            onReport = act { reporting = message },
                            onNode = act { onMenu(message.from) },
                            onDetails = act { detailed = message },
                            onCopied = dismiss,
                        )
                    }
                }
            }
            if (messages.isEmpty() && talk is Talk.Channel) {
                Text(stringResource(R.string.channel_empty), Modifier.align(Alignment.Center).padding(24.dp))
            }
            if (!atEnd && latest != null && latest > readTo && readTo != 0L) {
                Button(onClick = { scope.launch { list.animateScrollToItem(0) } }, Modifier.align(Alignment.BottomCenter).padding(8.dp)) {
                    Text(stringResource(R.string.new_messages))
                }
            }
        }
        if (sender == null) {
            val coverageOnly by app.settings.coverageOnly.on.collectAsStateWithLifecycle()
            val said = stringResource(
                when {
                    room != null -> R.string.cannot_send
                    coverageOnly -> R.string.will_send_coverage_only
                    connected != null -> R.string.will_send_other_radio
                    else -> R.string.will_send_later
                },
            )
            Text(said, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
        }
        if (room == null || sender != null && (sender !is MeshCoreRadio || RoomEntrance(app, sender, room, access))) {
            if (!mayWrite) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.rules_first), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { reading = true }) { Text(stringResource(R.string.rules_read)) }
                }
                return@Column
            }
            val maxBytes = sender?.maxTextBytes(talk) ?: maxTextBytesOf(names[radio], talk)
            Writer(talk, maxBytes, quote, names, { quote = null }) { pieces ->
                if (sender != null) RecorderService.send(app, sender, talk, pieces) else RecorderService.sendLater(app, radio, talk, pieces)
                quote = null
            }
        }
    }
    if (reading) {
        RulesDialog(
            onAccept = {
                app.settings.rulesAccepted.set(true)
                reading = false
            },
            onDismiss = { reading = false },
        )
    }
    blocking?.let { BlockDialog(app, it.from, names.titleOf(it.from)) { blocking = null } }
    reporting?.let { ReportDialog(app, it.from, names.titleOf(it.from), it) { reporting = null } }
    reacting?.let { message ->
        EmojiDialog({ reacting = null }) { emoji ->
            reacting = null
            sender?.let { RecorderService.react(app, it, message, emoji) }
        }
    }
    reacted?.let { id ->
        val again = sender?.let { radio -> { reaction: Message -> RecorderService.sendAgain(app, radio, reaction) } }
        ReactionsDialog(reactions[id].orEmpty(), names, again) { reacted = null }
    }
    detailed?.let { message ->
        val fresh = messages.find { it.id == message.id } ?: message
        DeliveryDialog(app, fresh, names, { num ->
            detailed = null
            onNode(num)
        }) { detailed = null }
    }
    repeating?.let { message ->
        AlertDialog(
            onDismissRequest = { repeating = null },
            title = { Text(stringResource(R.string.send_again)) },
            text = { Text(stringResource(R.string.send_again_text)) },
            confirmButton = {
                TextButton(onClick = {
                    repeating = null
                    sender?.let { RecorderService.sendAgain(app, it, message) }
                }) { Text(stringResource(R.string.send_again)) }
            },
            dismissButton = { TextButton(onClick = { repeating = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun MessageActions(
    message: Message,
    canSend: Boolean,
    canReply: Boolean,
    canReact: Boolean,
    onReact: () -> Unit,
    onReply: () -> Unit,
    onAgain: () -> Unit,
    onNow: () -> Unit,
    onStop: () -> Unit,
    onBlock: () -> Unit,
    onReport: () -> Unit,
    onNode: () -> Unit,
    onDetails: () -> Unit,
    onCopied: () -> Unit,
) {
    val context = LocalContext.current
    @Composable
    fun Action(@StringRes label: Int, isOn: Boolean = true, onClick: () -> Unit) = DropdownMenuItem({ Text(stringResource(label)) }, onClick, enabled = isOn)
    if (!message.isReaction) {
        Action(R.string.react, canReact, onReact)
        Action(R.string.reply, canReply, onReply)
    }
    Action(R.string.copy) {
        val clip = ClipData.newPlainText(null, replyIn(message.text)?.body ?: message.text)
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        onCopied()
    }
    if (message.delivery == Delivery.FAILED || message.delivery == Delivery.UNCONFIRMED) Action(R.string.send_again, canSend, onAgain)
    if (message.delivery == Delivery.WAITING) {
        Action(R.string.send_now, canSend, onNow)
        Action(R.string.stop_waiting, onClick = onStop)
    }
    if (message.delivery == Delivery.RECEIVED) {
        Action(R.string.report, onClick = onReport)
        Action(R.string.block, onClick = onBlock)
        Action(R.string.node_actions, onClick = onNode)
    }
    Action(R.string.delivery_details, onClick = onDetails)
}

@Composable
private fun Bubble(
    message: Message,
    reactions: List<Message>,
    names: Map<Int, NodeFacts>,
    inChannel: Boolean,
    isGrouped: Boolean,
    isTarget: Boolean,
    now: Long,
    onReactions: () -> Unit,
    actions: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val isMine = message.delivery != Delivery.RECEIVED
    val node = names[message.from]
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(top = if (isGrouped) 2.dp else 10.dp),
        if (isMine) Arrangement.End else Arrangement.spacedBy(8.dp),
        Alignment.Top,
    ) {
        if (inChannel && !isMine) {
            if (isGrouped) Spacer(Modifier.width(36.dp)) else Avatar(node.initials(message.from), hueOf(message.from))
        }
        Column(horizontalAlignment = if (isMine) Alignment.End else Alignment.Start) {
            Box {
                Column(
                    Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (isTarget) Color(0xFF854D0E) else if (isMine) Color(0xFF14532D) else Color(0xFF1E293B))
                        .combinedClickable(onLongClickLabel = stringResource(R.string.message_actions), onLongClick = { menu = true }, onClick = {})
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    if (inChannel && !isMine && !isGrouped) {
                        Text(names.titleOf(message.from), color = hueColor(hueOf(message.from)), style = MaterialTheme.typography.labelLarge)
                        Text(
                            listOfNotNull(node?.shortName, nodeId(message.from)).joinToString(" · "),
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    val reply = if (message.isReaction) null else replyIn(message.text)
                    reply?.let { Quote(it.author, it.excerpt, names) }
                    Text(if (message.isReaction) stringResource(R.string.reacted, message.text) else reply?.body ?: message.text, color = Color.White)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val day = Instant.ofEpochMilli(message.time).atZone(ZoneId.systemDefault()).toLocalDate()
                        val isToday = day == LocalDate.now() && message.time <= now + 60_000
                        val label = if (isToday) LocalContext.current.ago(message.time).toString() else fullTime(message.time)
                        Text(label, color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelSmall)
                        message.look?.let { (tick, color, words) ->
                            val said = stringResource(words)
                            Text(tick, Modifier.semantics { contentDescription = said }, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                DropdownMenu(menu, { menu = false }) { actions { menu = false } }
            }
            if (reactions.isNotEmpty()) Reactions(reactions, onReactions)
        }
    }
}

/** Each emoji with how many reacted with it. */
@Composable
private fun Reactions(reactions: List<Message>, onClick: () -> Unit) {
    val counts = reactions.groupingBy { it.text }.eachCount().entries.joinToString("  ") { (emoji, count) -> if (count == 1) emoji else "$emoji $count" }
    val said = stringResource(R.string.reactions_of, counts)
    Text(
        counts,
        Modifier.padding(top = 2.dp).widthIn(max = 300.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF334155))
            .clickable(onClickLabel = stringResource(R.string.reactions), onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp)
            .semantics { contentDescription = said },
        color = Color.White,
        fontSize = 15.sp,
    )
}

@Composable
private fun EmojiDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.react)) },
    text = { FlowRow { for (emoji in emojis) TextButton(onClick = { onPick(emoji) }) { Text(emoji, fontSize = 22.sp) } } },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)

/** Who reacted, and what became of the reactions sent from here. */
@Composable
private fun ReactionsDialog(reactions: List<Message>, names: Map<Int, NodeFacts>, onAgain: ((Message) -> Unit)?, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.reactions)) },
    text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(reactions, key = { it.id }) { reaction ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(reaction.text, fontSize = 22.sp)
                    Column(Modifier.weight(1f)) {
                        Text(names.titleOf(reaction.from))
                        Text(listOfNotNull(fullTime(reaction.time), reaction.look?.let { stringResource(it.words) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                    if (onAgain != null && (reaction.delivery == Delivery.FAILED || reaction.delivery == Delivery.UNCONFIRMED)) {
                        TextButton(onClick = { onAgain(reaction) }) { Text(stringResource(R.string.send_again)) }
                    }
                }
            }
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
)

@Composable
private fun Quote(author: String, excerpt: String, names: Map<Int, NodeFacts>) {
    val known = names.values.find { author == it.longName || author == it.shortName }?.num
    val color = hueColor(known?.let(::hueOf) ?: hueOf(author))
    Row(Modifier.height(IntrinsicSize.Min).padding(bottom = 4.dp).background(Color(0x33000000), RoundedCornerShape(6.dp))) {
        Spacer(Modifier.width(3.dp).fillMaxHeight().background(color))
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(author, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(excerpt, color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The longest text that the radio [own], which is not here to tell, takes for [talk]. */
private fun maxTextBytesOf(own: NodeFacts?, talk: Talk) = when {
    own?.isMeshCore != true -> MAX_TEXT_BYTES
    talk is Talk.Private -> CORE_TEXT_BYTES
    // The name goes along with the text.
    else -> CORE_TEXT_BYTES - own.longName.orEmpty().encodeToByteArray().size - 2
}

/** Nobody else has these yet, so there is nothing to react to. */
private val unsent = setOf(Delivery.SENDING, Delivery.FAILED, Delivery.WAITING)

private class Look(val tick: String, val color: Color, @param:StringRes val words: Int) {
    operator fun component1() = tick
    operator fun component2() = color
    operator fun component3() = words
}

private val fine = Color(0xFF34C759)
private val bad = Color(0xFFF8AFAF)
private val busy = Color(0xFFEFD1A2)

/** The signs of the version for computers. None of them says that a message was read. */
private val Message.look: Look?
    get() = when (delivery) {
        Delivery.RECEIVED -> null
        Delivery.SENDING -> Look("◷", busy, R.string.delivery_sending)
        Delivery.SENT -> Look("✓", fine, R.string.delivery_sent)
        Delivery.REPEATED -> Look("✓✓", fine, R.string.delivery_repeated)
        Delivery.DELIVERED -> Look("✓✓", fine, R.string.delivery_delivered)
        Delivery.UNCONFIRMED -> Look("!", bad, R.string.delivery_unconfirmed)
        Delivery.FAILED -> Look("!", bad, R.string.delivery_failed)
        Delivery.WAITING -> Look("⏸\uFE0E", busy, if (tries == 0) R.string.delivery_no_radio else R.string.delivery_waiting)
    }

/** Everything known of how [message] travelled. */
@Composable
private fun DeliveryDialog(app: AnalyzerApp, message: Message, names: Map<Int, NodeFacts>, onNode: (Int) -> Unit, onDismiss: () -> Unit) {
    val heard by produceState<HeardPacket?>(null, message) { value = withContext(Dispatchers.IO) { app.mesh.packetOf(message) } }
    val other = if (message.delivery == Delivery.RECEIVED) message.from else (message.talk as? Talk.Private)?.node
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delivery_details)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Fact(R.string.fact_time, fullTime(message.time))
                Fact(R.string.fact_from, names.titleOf(message.from))
                (message.talk as? Talk.Private)?.takeIf { message.delivery != Delivery.RECEIVED }?.let { Fact(R.string.fact_to, names.titleOf(it.node)) }
                Fact(R.string.fact_state, message.look?.let { stringResource(it.words) })
                if (message.delivery == Delivery.WAITING && message.tries > 0) Fact(R.string.fact_due, message.dueAt?.let { due ->
                    val time = fullTime(maxOf(due, System.currentTimeMillis()))
                    stringResource(if (message.talk is Talk.Private) R.string.due_or_heard else R.string.due_or_near, time)
                })
                if (message.delivery != Delivery.RECEIVED && message.tries > 1) Fact(R.string.fact_tries, message.tries.toString())
                Fact(R.string.fact_packet, message.packetId.takeIf { it != 0 }?.let { "%08x".format(it) })
                val packet = heard?.packet
                if (packet == null) {
                    Text(stringResource(if (message.delivery == Delivery.RECEIVED) R.string.details_gone else R.string.details_none), style = MaterialTheme.typography.bodySmall)
                } else {
                    if (message.delivery != Delivery.RECEIVED) Text(stringResource(R.string.details_answer), style = MaterialTheme.typography.bodySmall)
                    if (packet.hop_start != 0) Fact(R.string.fact_hops, stringResource(R.string.hops_used, packet.hop_start - packet.hop_limit, packet.hop_start))
                    Fact(R.string.fact_relay, packet.relay_node.takeIf { it != 0 }?.let { relayText(it, names) })
                    Fact(R.string.fact_signal, signalText(packet))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = { if (other != null) TextButton(onClick = { onNode(other) }) { Text(stringResource(R.string.see_route)) } },
    )
}

@Composable
private fun Writer(talk: Talk, maxBytes: Int, quote: String?, names: Map<Int, NodeFacts>, onUnquote: () -> Unit, onSend: (List<String>) -> Unit) {
    var field by rememberSaveable(talk.toString(), stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val text = quote.orEmpty() + field.text.trim()
    val size = text.encodeToByteArray().size
    val pieces = remember(text, maxBytes) { piecesOf(text, maxBytes) }
    fun write(new: String) {
        field = TextFieldValue(new, TextRange(new.length))
    }
    // Only at the end of the text, where most of the writing happens.
    val isAtEnd = field.selection.collapsed && field.selection.end == field.text.length
    val mention = if (isAtEnd) mentionIn(field.text)?.plain() else null
    Column(Modifier.fillMaxWidth().padding(8.dp)) {
        quote?.let(::replyIn)?.let { (author, excerpt) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Quote(author, excerpt, names) }
                TextButton(onClick = onUnquote) { Text(stringResource(R.string.cancel)) }
            }
        }
        if (mention != null) {
            val people = names.values.filter { it.longName != null && it.matches(mention) }.sortedByDescending { it.heardAt ?: 0 }.take(MAX_MENTIONS)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (node in people) AssistChip({ write(withMention(field.text, node.shortName ?: node.longName!!)) }, { Text(node.title, maxLines = 1) })
            }
        }
        if (picking) {
            FlowRow {
                for (emoji in emojis) TextButton(onClick = {
                    val (start, end) = field.selection.min to field.selection.max
                    field = TextFieldValue(field.text.replaceRange(start, end, emoji), TextRange(start + emoji.length))
                }) { Text(emoji, fontSize = 20.sp) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val label = stringResource(R.string.emoji)
            IconButton(onClick = { picking = !picking }, Modifier.semantics { contentDescription = label }) { Text("☺", fontSize = 22.sp) }
            OutlinedTextField(
                field,
                { new ->
                    // One more character at the end may finish an emoticon; anything else may be a correction of one.
                    val isTyped = new.text.length == field.text.length + 1 && new.selection.collapsed && new.selection.end == new.text.length
                    val better = if (isTyped) withEmoji(new.text) else new.text
                    field = if (better == new.text) new else TextFieldValue(better, TextRange(better.length))
                },
                Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.write_here)) },
                supportingText = {
                    Text(
                        when (pieces?.size) {
                            null -> stringResource(R.string.pieces_too_many, MAX_PIECES)
                            1 -> stringResource(R.string.bytes_of, size, maxBytes)
                            else -> stringResource(R.string.pieces_of, pieces.size, size)
                        },
                    )
                },
                isError = pieces == null,
                maxLines = 6,
            )
            IconButton(
                onClick = {
                    pieces?.let(onSend)
                    write("")
                    picking = false
                },
                enabled = field.text.isNotBlank() && pieces != null,
            ) { Icon(painterResource(R.drawable.ic_send), stringResource(R.string.send)) }
        }
    }
}
