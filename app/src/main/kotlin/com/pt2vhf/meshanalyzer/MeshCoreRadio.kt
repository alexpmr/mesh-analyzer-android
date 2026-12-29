package com.pt2vhf.meshanalyzer

import android.util.Log
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.CORE_POST_BYTES
import com.pt2vhf.meshanalyzer.core.CORE_TEXT_BYTES
import com.pt2vhf.meshanalyzer.core.CoreAccess
import com.pt2vhf.meshanalyzer.core.CoreBook
import com.pt2vhf.meshanalyzer.core.CoreCommand
import com.pt2vhf.meshanalyzer.core.CoreContact
import com.pt2vhf.meshanalyzer.core.CoreFrame
import com.pt2vhf.meshanalyzer.core.CoreKind
import com.pt2vhf.meshanalyzer.core.CorePayload
import com.pt2vhf.meshanalyzer.core.CoreSetup
import com.pt2vhf.meshanalyzer.core.CoreStats
import com.pt2vhf.meshanalyzer.core.Neighbour
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Outcome
import com.pt2vhf.meshanalyzer.core.PathRadio
import com.pt2vhf.meshanalyzer.core.RadioSetup
import com.pt2vhf.meshanalyzer.core.SettingGroup
import com.pt2vhf.meshanalyzer.core.Translated
import com.pt2vhf.meshanalyzer.core.advertIn
import com.pt2vhf.meshanalyzer.core.asSetup
import com.pt2vhf.meshanalyzer.core.channelPayload
import com.pt2vhf.meshanalyzer.core.coreFound
import com.pt2vhf.meshanalyzer.core.coreHash
import com.pt2vhf.meshanalyzer.core.coreNumber
import com.pt2vhf.meshanalyzer.core.corePacketOf
import com.pt2vhf.meshanalyzer.core.coreReactionText
import com.pt2vhf.meshanalyzer.core.coreReceipt
import com.pt2vhf.meshanalyzer.core.coreRoute
import com.pt2vhf.meshanalyzer.core.coreStatsOf
import com.pt2vhf.meshanalyzer.core.coreStatus
import com.pt2vhf.meshanalyzer.core.coreTelemetry
import com.pt2vhf.meshanalyzer.core.facts
import com.pt2vhf.meshanalyzer.core.isOpen
import com.pt2vhf.meshanalyzer.core.of
import com.pt2vhf.meshanalyzer.core.readingsIn
import com.pt2vhf.meshanalyzer.core.roomAuthor
import com.pt2vhf.meshanalyzer.core.roomHash
import com.pt2vhf.meshanalyzer.core.settings
import com.pt2vhf.meshanalyzer.core.tracePath
import com.pt2vhf.meshanalyzer.core.translate
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Routing

private const val TAG = "MeshCoreRadio"

// A radio may keep hundreds of nodes, and gives them one by one.
private const val CONTACTS_TIMEOUT_MS = 90_000L
private const val USUAL_CHANNELS = 8
private const val TRIES = 3
private const val MIN_WAIT_MS = 3_000L
private const val MAX_WAIT_MS = 45_000L

/** A node does what it is told before it answers, and the way back is as long. */
private const val MIN_ORDER_WAIT_MS = 10_000L
private const val MAX_ORDER_WAIT_MS = 60_000L
private const val FIRST_STATUS_MS = 60_000L
private const val STATUS_EVERY_MS = 5 * 60_000L

/** How many answers still to come are kept in mind, as some never do. */
private const val MAX_AWAITED = 64
private const val NOT_FOUND = 2
private const val DATA_IN_CHANNEL = 27

/** Where what a [MeshCoreRadio] hears goes. */
interface CoreListener {
    /** Something of the network. */
    suspend fun onTold(told: Translated)

    /** What the radio knows of the nodes. */
    suspend fun onNodes(nodes: List<NodeFacts>)

    /** Any reception, for the coverage. */
    suspend fun onHeard(heard: Translated)

    /** Someone who answered the search [id], in [answer]. */
    suspend fun onFound(id: Int, neighbour: Neighbour, answer: MeshPacket) {}

    /** The channels in use, after they were changed from here. */
    suspend fun onChannels(channels: Map<Int, ChannelFacts>) {}
}

/** What came of asking a node to let this radio in. A wrong password is not told apart from a node out of reach: both are [Silent]. */
sealed interface Entry {
    data class In(val access: CoreAccess) : Entry
    data object Refused : Entry
    data object Silent : Entry
}

/** How it is going with a room since the radio connected. */
enum class RoomState { ENTERING, IN, REFUSED, SILENT }

private fun <K, V> remembering(): MutableMap<K, V> = Collections.synchronizedMap(
    object : LinkedHashMap<K, V>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > MAX_AWAITED
    },
)

/**
 * The connected MeshCore radio. It sends the message again by itself until it is confirmed, as in this network that is up to
 * the app, and what it hears comes out in the app's own terms.
 */
class MeshCoreRadio private constructor(
    private val session: MeshCoreSession,
    self: CoreFrame.Self,
    device: CoreFrame.Device?,
    private val listener: CoreListener,
    private val clock: () -> Long,
) : MeshRadio, Configurable, RemoteRadio {
    /** The radio as last read. */
    @Volatile
    var self = self
        private set

    /** Null for a firmware too old to tell. */
    @Volatile
    var device = device
        private set

    override val ownNode = coreNumber(self.key)
    override val lora get() = self.settings()
    override val path get() = PathRadio().of(self)

    private val book = CoreBook()

    @Volatile
    private var channels = emptyMap<Int, CoreFrame.Channel>()

    /** All that there is room for, also those with nothing. */
    @Volatile
    private var slots = emptyList<CoreFrame.Channel>()

    private class Awaited(val node: Int, val packet: Int, val arrived: CompletableDeferred<Unit>)

    /** The messages on their way, by what confirms each. */
    private val confirmations = remembering<Int, Awaited>()

    /** Those sent to a channel, by what goes on the air. */
    private val echoes = remembering<ByteString, Int>()

    /** What was asked, by what the answer has: the node and the packet that the app calls it. */
    private val traces = remembering<Int, Int>()

    /** The traces that only ask whether the node is there. */
    private val pings = remembering<Int, Unit>()
    private val asked = remembering<Pair<Ask, ByteString>, Pair<Int, Int>>()

    /** Who waits to be let in, for the counts of a node and for what it says to an order, by the start of its key. */
    private val entries = ConcurrentHashMap<ByteString, CompletableDeferred<Entry>>()
    private val counts = ConcurrentHashMap<ByteString, CompletableDeferred<ByteString>>()
    private val orders = remembering<Pair<ByteString, String>, CompletableDeferred<String>>()
    private val lastOrder = AtomicInteger(Random.nextInt(100))

    private val _rooms = MutableStateFlow(emptyMap<Int, RoomState>())
    val rooms: StateFlow<Map<Int, RoomState>> = _rooms.asStateFlow()

    private val lastTime = AtomicLong()
    private val lastPost = AtomicLong()

    /** For how many seconds the clock of the radio is ahead of the phone's. It never goes back. */
    @Volatile
    private var ahead = 0L

    /** In seconds. Never twice the same, because the nodes drop what looks like something they have already had. */
    private fun newTime() = lastTime.updateAndGet { maxOf(clock() / 1000, it + 1) }

    /** A room drops what looks older than the last thing it had from this radio, which wrote some of it by its own clock. */
    private fun postTime() = lastPost.updateAndGet { maxOf(clock() / 1000 + ahead, it + 1) }

    private fun isRoom(talk: Talk) = talk is Talk.Private && book[talk.node]?.kind == CoreKind.ROOM

    private fun timeFor(talk: Talk) = if (isRoom(talk)) postTime() else newTime()

    override fun maxTextBytes(talk: Talk) = when (talk) {
        // The name goes along with the text, with a colon and a space.
        is Talk.Channel -> CORE_TEXT_BYTES - self.name.encodeToByteArray().size - 2
        is Talk.Private -> if (isRoom(talk)) CORE_POST_BYTES else CORE_TEXT_BYTES
    }

    /** Reads the nodes that the radio keeps. */
    suspend fun readNodes(): List<CoreContact> {
        val found = mutableListOf<CoreContact>()
        session.ask(CoreCommand.contacts, CONTACTS_TIMEOUT_MS) { frame ->
            if (frame is CoreFrame.Contact) found += frame.contact
            frame as? CoreFrame.ContactsEnd
        }
        for (contact in found) book.put(contact, isKept = true)
        listener.onNodes(found.map { it.facts() } + self.facts(clock()))
        return found
    }

    /** The channels in use. */
    suspend fun readChannels(): Map<Int, ChannelFacts> {
        val told = device?.maxChannels
        slots = buildList {
            for (index in 0..<(told ?: USUAL_CHANNELS)) {
                // Without knowing how many there are, the first one refused is past the end.
                add(orNull { session.ask(CoreCommand.channel(index)) { it as? CoreFrame.Channel } } ?: if (told == null) break else continue)
            }
        }
        channels = slots.filter { it.name.isNotEmpty() }.associateBy { it.index }
        return channels.mapValues { (_, channel) -> ChannelFacts(channel.name, !channel.isOpen) }
    }

    /** Takes the messages that the radio keeps for the app. Those that are not [areLive] have waited there. */
    suspend fun readMessages(areLive: Boolean) {
        while (true) {
            val next = session.ask(CoreCommand.nextMessage) { frame ->
                frame.takeIf { it is CoreFrame.Message || it == CoreFrame.NoMessage || it is CoreFrame.Other && it.code == DATA_IN_CHANNEL }
            }
            if (next == CoreFrame.NoMessage) return
            if (next !is CoreFrame.Message) continue
            if (next.isCommand) onReply(next) else listener.onTold(translate(next, ownNode, book, clock(), areLive))
        }
    }

    /** Handles what the radio tells by itself until the connection ends. For the coverage alone, the messages stay in the radio. */
    suspend fun follow(coverageOnly: Boolean) {
        for (push in session.pushes) {
            try {
                if (push is CoreFrame.Heard) hear(push, coverageOnly) else if (!coverageOnly) handle(push)
            } catch (e: CoreRefusedException) {
                Log.i(TAG, "The radio refused a part", e)
            }
        }
    }

    private suspend fun hear(heard: CoreFrame.Heard, coverageOnly: Boolean) {
        val packet = corePacketOf(heard.raw)
        if (packet?.kind == CorePayload.ADVERT) advertIn(packet.payload)?.takeIf { it.key != self.key }?.let { book.put(it, isKept = false) }
        val told = translate(heard, ownNode, book, clock())
        listener.onHeard(told)
        if (coverageOnly) return
        listener.onTold(told)
        // Its own message, repeated by someone who heard it.
        if (packet?.kind == CorePayload.CHANNEL_TEXT) echoes.remove(packet.payload)?.let { tellArrival(ownNode, it, Routing.Error.NONE) }
    }

    private suspend fun handle(push: CoreFrame.Push) {
        val now = clock()
        when (push) {
            is CoreFrame.Advertised -> refresh(push.key)?.let { listener.onNodes(listOf(it.facts().copy(heardAt = now, hops = null))) }
            is CoreFrame.PathChanged -> refresh(push.key)?.let { listener.onNodes(listOf(it.facts().copy(heardAt = now, hops = null))) }
            is CoreFrame.Met -> {
                book.put(push.contact, isKept = false)
                listener.onNodes(listOf(push.contact.facts().copy(heardAt = now, hops = null)))
            }
            is CoreFrame.Dropped -> book.drop(coreNumber(push.key))
            CoreFrame.MessageWaiting -> readMessages(areLive = true)
            // Also when it comes so late that the message was already given up on.
            is CoreFrame.Confirmed -> confirmations.remove(push.confirmation)?.let {
                it.arrived.complete(Unit)
                tellArrival(it.node, it.packet, Routing.Error.NONE)
            }
            is CoreFrame.Traced -> traces.remove(push.tag)?.let { node ->
                if (pings.remove(push.tag) != null) tellArrival(node, push.tag, Routing.Error.NONE)
                else listener.onTold(coreRoute(push, node, ownNode, push.tag, book, now))
            }
            is CoreFrame.PathFound -> {
                asked.remove(Ask.ROUTE to push.sender)?.let { (node, packet) -> listener.onTold(coreRoute(push, node, ownNode, packet, book, now)) }
                asked.remove(Ask.PING to push.sender)?.let { (node, packet) -> tellArrival(node, packet, Routing.Error.NONE) }
            }
            is CoreFrame.Told -> asked.remove(Ask.TELEMETRY to push.sender)?.let { (node, packet) ->
                for (told in coreTelemetry(readingsIn(push.readings), node, ownNode, packet, now)) listener.onTold(told)
            }
            is CoreFrame.LoggedIn -> entries.remove(push.sender)?.complete(Entry.In(push.access))
            is CoreFrame.LoginFailed -> entries.remove(push.sender)?.complete(Entry.Refused)
            is CoreFrame.Status -> counts.remove(push.sender)?.complete(push.counts)
            is CoreFrame.Found -> {
                val node = coreNumber(push.key)
                // It says no more of itself than its key.
                val facts = book[node]?.facts() ?: NodeFacts(node, null, hardware = CoreKind.REPEATER.hardware)
                listener.onNodes(listOf(facts.copy(heardAt = now, hops = 0, snr = push.back)))
                listener.onFound(push.tag, Neighbour(node, push.there, push.back), coreFound(push, now))
            }
            is CoreFrame.Heard, is CoreFrame.OtherPush -> Unit
        }
    }

    private suspend fun tellArrival(from: Int, packet: Int, error: Routing.Error) = listener.onTold(coreReceipt(from, ownNode, packet, error, clock()))

    /** Null when the radio refuses. */
    private suspend fun <T> orNull(ask: suspend () -> T): T? = try {
        ask()
    } catch (e: CoreRefusedException) {
        Log.i(TAG, "Refused", e)
        null
    }

    /** What the radio now has of the node, as the way there changes. Null when it does not keep it. */
    private suspend fun refresh(key: ByteString): CoreContact? {
        val contact = orNull { session.ask(CoreCommand.contact(key)) { (it as? CoreFrame.Contact)?.contact } }
        if (contact == null) book.drop(coreNumber(key)) else book.put(contact, isKept = true)
        return contact
    }

    /** The node as the radio has it, which is made to keep it when it does not. */
    private suspend fun reach(node: Int): CoreContact {
        val known = book[node] ?: throw IOException("Nobody has told the key of this node")
        return refresh(known.key) ?: known.copy(path = null, changedAt = clock() / 1000).also {
            session.ask(CoreCommand.put(it)) { reply -> reply as? CoreFrame.Done }
            book.put(it, isKept = true)
        }
    }

    override suspend fun write(store: MeshStore, talk: Talk, text: String, once: Boolean): Written {
        val id = newId()
        val time = timeFor(talk)
        val message = withContext(Dispatchers.IO) { store.addOutgoing(ownNode, talk, id, text, clock(), once, time) }
        return Written(message) { send(store, message, id, talk, text, time) }
    }

    override suspend fun sendAgain(store: MeshStore, message: Message, why: Again) {
        val id = newId()
        // In private the time stays, as in a packet that is the same again, so that whoever had already got it sees that it is the same one.
        val isSame = message.isSamePacketAgain && message.stamp != null
        val time = if (isSame || message.talk is Talk.Private && !isRoom(message.talk)) message.stamp ?: (message.time / 1000) else timeFor(message.talk)
        val target = withContext(Dispatchers.IO) {
            store.setSentAgain(message.id, id, why, clock(), time)
            message.target?.let(store::message)
        }
        send(store, message.id, id, message.talk, if (target == null) message.text else reactionText(store, target, message.text), time)
    }

    override fun canReact(message: Message) = isRoom(message.talk) || message.stamp != null

    override suspend fun react(store: MeshStore, to: Message, emoji: String) {
        val id = newId()
        val time = timeFor(to.talk)
        val message = withContext(Dispatchers.IO) { store.addReaction(ownNode, to, id, emoji, clock(), time) } ?: return
        send(store, message, id, to.talk, reactionText(store, to, emoji), time)
    }

    /** What goes on the air for a reaction with [emoji] to the message [to]. */
    private suspend fun reactionText(store: MeshStore, to: Message, emoji: String): String {
        if (isRoom(to.talk)) return coreReactionText(emoji, roomAuthor(to.from), roomHash(to.text))
        val author = if (to.talk is Talk.Private) null else if (to.from == ownNode) self.name else {
            withContext(Dispatchers.IO) { store.nameOf(to.from) } ?: book[to.from]?.name.orEmpty()
        }
        return coreReactionText(emoji, author, coreHash(to.text, to.stamp ?: (to.time / 1000)))
    }

    private suspend fun send(store: MeshStore, message: Long, id: Int, talk: Talk, text: String, time: Long) {
        var isHanded = false
        suspend fun hand(delivery: Delivery, isFinal: Boolean = false) {
            if (isHanded) return
            isHanded = true
            withContext(Dispatchers.IO) { store.setHanded(message, delivery, clock(), isFinal) }
        }
        try {
            when (talk) {
                is Talk.Channel -> {
                    // Before it goes, as someone may repeat it at once.
                    channels[talk.index]?.let { echoes[channelPayload(it.secret, self.name, text, time)] = id }
                    session.ask(CoreCommand.channelText(talk.index, text, time)) { it.takeIf { it == CoreFrame.Done || it is CoreFrame.Sent } }
                    hand(Delivery.SENT)
                }
                is Talk.Private -> sendPrivate(reach(talk.node), id, text, time) { hand(Delivery.SENT) }
            }
        } catch (e: IOException) {
            Log.w(TAG, "The message did not reach the radio", e)
            // The radio does not have the channel, and will not have it later either.
            hand(Delivery.FAILED, isFinal = e is CoreRefusedException && e.code == NOT_FOUND && talk is Talk.Channel)
        }
    }

    private suspend fun sendPrivate(to: CoreContact, id: Int, text: String, time: Long, onHanded: suspend () -> Unit) {
        val awaited = Awaited(to.num, id, CompletableDeferred())
        for (attempt in 0..<TRIES) {
            // The way there may no longer work, and without one everybody repeats the message.
            if (attempt == TRIES - 1) orNull { session.ask(CoreCommand.resetPath(to.key)) { it as? CoreFrame.Done } }
            val sent = session.ask(CoreCommand.text(to.key, text, time, attempt)) { frame ->
                (frame as? CoreFrame.Sent)?.also { confirmations[it.confirmation] = awaited }
            }
            onHanded()
            if (withTimeoutOrNull(sent.waitMs.coerceIn(MIN_WAIT_MS, MAX_WAIT_MS)) { awaited.arrived.await() } != null) return
        }
        tellArrival(ownNode, id, Routing.Error.MAX_RETRANSMIT)
    }

    override suspend fun ask(questions: Questions, node: Int, ask: Ask, isAuto: Boolean): Outcome? {
        val id = newId()
        return questions.ask(id, node, ask, isAuto) {
            val contact = reach(node)
            val start = contact.key.substring(0, 6)
            // In this network, whether a node is there is found by looking for the way to it.
            val isWay = ask == Ask.ROUTE || ask == Ask.PING
            val trace = if (isWay) tracePath(contact) else null
            if (trace != null && ask == Ask.PING) pings[id] = Unit
            val command = when {
                trace != null -> CoreCommand.trace(id, trace).also { traces[id] = node }
                isWay -> CoreCommand.findPath(contact.key).also { asked[ask to start] = node to id }
                ask == Ask.TELEMETRY -> CoreCommand.telemetry(contact.key).also { asked[ask to start] = node to id }
                else -> throw IOException("A MeshCore node is not asked for this")
            }
            session.ask(command) { reply -> (reply as? CoreFrame.Sent)?.let { } }
        }
    }

    override suspend fun setFavorite(node: Int, favorite: Boolean): Boolean = try {
        val contact = book[node]?.takeIf { book.isKept(node) }?.let { refresh(it.key) }
        if (contact == null) false else {
            val changed = contact.withFavorite(favorite)
            session.ask(CoreCommand.put(changed)) { it as? CoreFrame.Done }
            book.put(changed, isKept = true)
            true
        }
    } catch (e: IOException) {
        Log.i(TAG, "The favorite did not reach the radio", e)
        false
    }

    /** Asks [node] to let this radio in. The password goes no further than here. */
    override suspend fun enter(node: Int, password: String): Entry = try {
        val contact = reach(node)
        val start = contact.key.substring(0, 6)
        val answer = CompletableDeferred<Entry>()
        entries[start] = answer
        try {
            // The way there may no longer work, so the second time everybody passes it on.
            (0..1).firstNotNullOfOrNull { attempt ->
                if (attempt > 0) orNull { session.ask(CoreCommand.resetPath(contact.key)) { it as? CoreFrame.Done } }
                val sent = session.ask(CoreCommand.login(contact.key, password)) { it as? CoreFrame.Sent }
                withTimeoutOrNull(sent.waitMs.coerceIn(MIN_ORDER_WAIT_MS, MAX_WAIT_MS)) { answer.await() }
            } ?: Entry.Silent
        } finally {
            entries.remove(start, answer)
        }
    } catch (e: IOException) {
        Log.i(TAG, "Could not ask to be let in", e)
        Entry.Silent
    }

    /** Enters [room], where a blank [password] is for one that needs none or already knows this radio. */
    suspend fun enterRoom(store: MeshStore, room: Int, password: String) {
        if (_rooms.value[room] == RoomState.ENTERING) return
        _rooms.update { it + (room to RoomState.ENTERING) }
        val entry = enter(room, password)
        if (entry is Entry.In) {
            withContext(Dispatchers.IO) { store.setRoom(ownNode, room, entry.access) }
            // The room stops telling a radio that did not confirm the last few posts, until it asks for something.
            try {
                book[room]?.let { contact -> orNull { session.ask(CoreCommand.status(contact.key)) { it as? CoreFrame.Sent } } }
            } catch (e: IOException) {
                Log.i(TAG, "Lost the radio in a room", e)
            }
        }
        _rooms.update {
            it + (room to when (entry) {
                is Entry.In -> RoomState.IN
                Entry.Refused -> RoomState.REFUSED
                Entry.Silent -> RoomState.SILENT
            })
        }
    }

    /** Tells the rooms that the person is in that this radio is back, so that they give what it missed. */
    suspend fun returnToRooms(store: MeshStore) {
        for (room in withContext(Dispatchers.IO) { store.rooms(ownNode) }.keys) if (book[room] != null) enterRoom(store, room, "")
    }

    /** Leaves [room]. It has no word for that, and just gives up after a few posts that nobody confirms. */
    suspend fun leaveRoom(store: MeshStore, room: Int) {
        withContext(Dispatchers.IO) { store.setRoom(ownNode, room, null) }
        _rooms.update { it - room }
        val key = book[room]?.key ?: return
        try {
            orNull { session.ask(CoreCommand.logout(key)) { it as? CoreFrame.Done } }
        } catch (e: IOException) {
            Log.i(TAG, "Lost the radio on the way out of a room", e)
        }
    }

    override suspend fun stats(node: Int): CoreStats? = try {
        val contact = reach(node)
        val start = contact.key.substring(0, 6)
        val answer = CompletableDeferred<ByteString>()
        counts[start] = answer
        try {
            val sent = session.ask(CoreCommand.status(contact.key)) { it as? CoreFrame.Sent }
            withTimeoutOrNull(sent.waitMs.coerceIn(MIN_ORDER_WAIT_MS, MAX_WAIT_MS)) { answer.await() }?.let { coreStatsOf(it, contact.kind == CoreKind.ROOM) }
        } finally {
            counts.remove(start, answer)
        }
    } catch (e: IOException) {
        Log.i(TAG, "Could not ask for the counts", e)
        null
    }

    override suspend fun order(node: Int, order: String, awaits: Boolean): String? {
        val key = (reach(node)).key
        // The node puts this before what it says, which tells the answers apart.
        val mark = "%02d".format(lastOrder.updateAndGet { (it + 1) % 100 })
        val waiting = key.substring(0, 6) to mark
        val answer = CompletableDeferred<String>()
        orders[waiting] = answer
        try {
            val sent = session.ask(CoreCommand.order(key, "$mark|$order", newTime())) { it as? CoreFrame.Sent }
            if (!awaits) return null
            return withTimeoutOrNull((2 * sent.waitMs).coerceIn(MIN_ORDER_WAIT_MS, MAX_ORDER_WAIT_MS)) { answer.await() }
        } finally {
            orders.remove(waiting)
        }
    }

    private fun onReply(message: CoreFrame.Message) {
        val mark = message.text.substringBefore('|', "")
        orders.remove((message.sender ?: return) to mark)?.complete(message.text.substringAfter('|').trim())
    }

    override fun kindOf(node: Int) = book[node]?.kind

    private val remotes = ConcurrentHashMap<Int, RemoteControl>()

    /** What the person is doing with [node], which lasts as long as this connection. */
    fun remote(node: Int): RemoteControl = remotes.getOrPut(node) { RemoteControl(this, node) }

    // It takes each change at once.
    override val restarts get() = false

    override suspend fun readSetup(known: RadioSetup?, groups: Set<SettingGroup>, onStep: (Float) -> Unit): RadioSetup {
        self = session.ask(CoreCommand.start(APP_NAME)) { it as? CoreFrame.Self }
        device = orNull { session.ask(CoreCommand.device) { it as? CoreFrame.Device } }
        onStep(0.2f)
        if (known == null || SettingGroup.CHANNELS in groups || slots.isEmpty()) listener.onChannels(readChannels())
        listener.onNodes(listOf(self.facts(clock())))
        onStep(1f)
        return CoreSetup(self, device, slots).asSetup()
    }

    /** Only what is not as last read, and the settings of the air at the end. One that the radio refuses does not stop the others. */
    override suspend fun writeSetup(setup: RadioSetup, groups: Set<SettingGroup>): Boolean {
        val new = setup.core ?: return false
        val (was, had) = self to device
        val now = new.self
        var isTaken = true
        suspend fun write(command: ByteString) {
            if (orNull { session.ask(command) { it as? CoreFrame.Done } } == null) isTaken = false
        }
        if (now.name != was.name) write(CoreCommand.setName(now.name))
        if (now.lat != was.lat || now.lon != was.lon) write(CoreCommand.setPlace(now.lat ?: 0.0, now.lon ?: 0.0))
        fun others(of: CoreFrame.Self) = listOf(of.manualAdd, of.telemetry, of.placePolicy, of.extraAcks)
        if (others(now) != others(was)) write(CoreCommand.setOthers(now))
        new.device?.pathHash?.takeIf { it != had?.pathHash }?.let { write(CoreCommand.setPathHash(it)) }
        for (channel in new.channels) if (channel != slots.find { it.index == channel.index }) write(CoreCommand.setChannel(channel))
        new.device?.pin?.takeIf { it != had?.pin }?.let { write(CoreCommand.setPin(it)) }
        if (now.powerDbm != was.powerDbm) write(CoreCommand.setPower(now.powerDbm))
        fun air(of: CoreFrame.Self, device: CoreFrame.Device?) = listOf(of.frequencyMHz, of.bandwidthKHz, of.spreadFactor, of.codingRate, device?.repeats)
        if (air(now, new.device) != air(was, had)) write(CoreCommand.setRadio(now, new.device?.repeats))
        return isTaken
    }

    /** Whether the radio was told to restart, after which the connection is lost and made again. */
    suspend fun restart(): Boolean = try {
        session.tell(CoreCommand.restart)
        true
    } catch (e: IOException) {
        Log.i(TAG, "The radio did not get the order to restart", e)
        false
    }

    /** Makes the radio tell who it is: to everyone, through the repeaters, or only to those around. Whether it did. */
    suspend fun advertise(toAll: Boolean): Boolean = try {
        session.ask(CoreCommand.advertise(toAll)) { it as? CoreFrame.Done }
        true
    } catch (e: IOException) {
        Log.i(TAG, "The radio did not tell who it is", e)
        false
    }

    override suspend fun forget(node: Int): Boolean = try {
        // One that the radio does not keep has nothing to forget.
        book[node]?.takeIf { book.isKept(node) }?.let { contact ->
            try {
                session.ask(CoreCommand.forget(contact.key)) { it as? CoreFrame.Done }
            } catch (e: CoreRefusedException) {
                if (e.code != NOT_FOUND) throw e
            }
            book.drop(node)
        }
        true
    } catch (e: IOException) {
        Log.i(TAG, "The radio did not forget the node", e)
        false
    }

    override suspend fun search(id: Int): Boolean = try {
        session.ask(CoreCommand.search(id)) { it as? CoreFrame.Done }
        true
    } catch (e: IOException) {
        // Also from a firmware too old for this.
        Log.i(TAG, "The radio did not call those around", e)
        false
    }

    override suspend fun announce() = advertise(toAll = true)

    /** Tells the battery and how busy the air is, now and then, until the connection ends. */
    suspend fun watchStatus(): Nothing {
        var before: Pair<Long, CoreFrame.AirTime>? = null
        while (true) {
            val battery = orNull { session.ask(CoreCommand.battery) { it as? CoreFrame.Millivolts } }
            val now = orNull { session.ask(CoreCommand.airTime) { it as? CoreFrame.AirTime } }?.let { clock() to it }
            listener.onTold(coreStatus(ownNode, battery?.value ?: 0, before, now, clock()))
            delay(if (before == null) FIRST_STATUS_MS else STATUS_EVERY_MS)
            before = now
        }
    }

    private fun newId() = Random.nextInt(1, Int.MAX_VALUE)

    companion object {
        private const val APP_NAME = "Mesh Analyzer"

        /** Greets the radio, and sets its clock. */
        suspend fun open(session: MeshCoreSession, listener: CoreListener, clock: () -> Long = System::currentTimeMillis): MeshCoreRadio {
            val device = try {
                session.ask(CoreCommand.device) { it as? CoreFrame.Device }
            } catch (e: CoreRefusedException) {
                Log.i(TAG, "An old firmware", e)
                null
            }
            val self = session.ask(CoreCommand.start(APP_NAME)) { it as? CoreFrame.Self }
            return MeshCoreRadio(session, self, device, listener, clock).apply {
                // It refuses to go back in time, which is no harm.
                orNull { session.ask(CoreCommand.setTime(clock() / 1000)) { it as? CoreFrame.Done } }
                orNull { session.ask(CoreCommand.time) { it as? CoreFrame.Time } }?.let { ahead = maxOf(0, it.seconds - clock() / 1000) }
            }
        }
    }
}
