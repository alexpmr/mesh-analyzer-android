package com.pt2vhf.meshanalyzer

import android.util.Log
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.CORE_TEXT_BYTES
import com.pt2vhf.meshanalyzer.core.CoreBook
import com.pt2vhf.meshanalyzer.core.CoreCommand
import com.pt2vhf.meshanalyzer.core.CoreContact
import com.pt2vhf.meshanalyzer.core.CoreFrame
import com.pt2vhf.meshanalyzer.core.CorePayload
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Outcome
import com.pt2vhf.meshanalyzer.core.PathRadio
import com.pt2vhf.meshanalyzer.core.Translated
import com.pt2vhf.meshanalyzer.core.advertIn
import com.pt2vhf.meshanalyzer.core.channelPayload
import com.pt2vhf.meshanalyzer.core.coreNumber
import com.pt2vhf.meshanalyzer.core.corePacketOf
import com.pt2vhf.meshanalyzer.core.coreReceipt
import com.pt2vhf.meshanalyzer.core.coreRoute
import com.pt2vhf.meshanalyzer.core.coreStatus
import com.pt2vhf.meshanalyzer.core.coreTelemetry
import com.pt2vhf.meshanalyzer.core.facts
import com.pt2vhf.meshanalyzer.core.of
import com.pt2vhf.meshanalyzer.core.readingsIn
import com.pt2vhf.meshanalyzer.core.settings
import com.pt2vhf.meshanalyzer.core.tracePath
import com.pt2vhf.meshanalyzer.core.translate
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import org.meshtastic.proto.Routing

private const val TAG = "MeshCoreRadio"

// A radio may keep hundreds of nodes, and gives them one by one.
private const val CONTACTS_TIMEOUT_MS = 90_000L
private const val USUAL_CHANNELS = 8
private const val TRIES = 3
private const val MIN_WAIT_MS = 3_000L
private const val MAX_WAIT_MS = 45_000L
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
}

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
    val self: CoreFrame.Self,
    /** Null for a firmware too old to tell. */
    val device: CoreFrame.Device?,
    private val listener: CoreListener,
    private val clock: () -> Long,
) : MeshRadio {
    override val ownNode = coreNumber(self.key)
    override val lora = self.settings()
    override val path = PathRadio().of(self)

    private val book = CoreBook()

    @Volatile
    private var channels = emptyMap<Int, CoreFrame.Channel>()

    private class Awaited(val node: Int, val packet: Int, val arrived: CompletableDeferred<Unit>)

    /** The messages on their way, by what confirms each. */
    private val confirmations = remembering<Int, Awaited>()

    /** Those sent to a channel, by what goes on the air. */
    private val echoes = remembering<ByteString, Int>()

    /** What was asked, by what the answer has: the node and the packet that the app calls it. */
    private val traces = remembering<Int, Int>()
    private val asked = remembering<Pair<Ask, ByteString>, Pair<Int, Int>>()

    private val lastTime = AtomicLong()

    /** In seconds. Never twice the same, because the nodes drop what looks like something they have already had. */
    private fun newTime() = lastTime.updateAndGet { maxOf(clock() / 1000, it + 1) }

    override fun maxTextBytes(talk: Talk) = when (talk) {
        // The name goes along with the text, with a colon and a space.
        is Talk.Channel -> CORE_TEXT_BYTES - self.name.encodeToByteArray().size - 2
        is Talk.Private -> CORE_TEXT_BYTES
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

    /** The names of the channels in use. */
    suspend fun readChannels(): Map<Int, String> {
        channels = buildMap {
            for (index in 0..<(device?.maxChannels ?: USUAL_CHANNELS)) {
                val channel = orNull { session.ask(CoreCommand.channel(index)) { it as? CoreFrame.Channel } } ?: break
                if (channel.name.isNotEmpty()) put(index, channel)
            }
        }
        return channels.mapValues { it.value.name }
    }

    /** Takes the messages that the radio keeps for the app. Those that are not [areLive] have waited there. */
    suspend fun readMessages(areLive: Boolean) {
        while (true) {
            val next = session.ask(CoreCommand.nextMessage) { frame ->
                frame.takeIf { it is CoreFrame.Message || it == CoreFrame.NoMessage || it is CoreFrame.Other && it.code == DATA_IN_CHANNEL }
            }
            if (next == CoreFrame.NoMessage) return
            if (next is CoreFrame.Message && !next.isCommand) listener.onTold(translate(next, ownNode, book, clock(), areLive))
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
            is CoreFrame.Traced -> traces.remove(push.tag)?.let { node -> listener.onTold(coreRoute(push, node, ownNode, push.tag, book, now)) }
            is CoreFrame.PathFound -> asked.remove(Ask.ROUTE to push.sender)?.let { (node, packet) -> listener.onTold(coreRoute(push, node, ownNode, packet, book, now)) }
            is CoreFrame.Told -> asked.remove(Ask.TELEMETRY to push.sender)?.let { (node, packet) ->
                for (told in coreTelemetry(readingsIn(push.readings), node, ownNode, packet, now)) listener.onTold(told)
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

    override suspend fun sendText(store: MeshStore, talk: Talk, text: String, once: Boolean) {
        val id = newId()
        send(store, withContext(Dispatchers.IO) { store.addOutgoing(ownNode, talk, id, text, clock(), once) }, id, talk, text, newTime())
    }

    override suspend fun sendAgain(store: MeshStore, message: Message, byHand: Boolean) {
        val id = newId()
        withContext(Dispatchers.IO) { store.setSentAgain(message.id, id, byHand, clock()) }
        // In private the time stays, so that whoever had already got it sees that it is the same one.
        val time = if (message.talk is Talk.Private) message.time / 1000 else newTime()
        send(store, message.id, id, message.talk, message.text, time)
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
            val trace = if (ask == Ask.ROUTE) tracePath(contact) else null
            val command = when {
                trace != null -> CoreCommand.trace(id, trace).also { traces[id] = node }
                ask == Ask.ROUTE -> CoreCommand.findPath(contact.key).also { asked[ask to start] = node to id }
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

    /** Makes the radio tell who it is: to everyone, through the repeaters, or only to those around. Whether it did. */
    suspend fun advertise(toAll: Boolean): Boolean = try {
        session.ask(CoreCommand.advertise(toAll)) { it as? CoreFrame.Done }
        true
    } catch (e: IOException) {
        Log.i(TAG, "The radio did not tell who it is", e)
        false
    }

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
        /** Greets the radio, and sets its clock. */
        suspend fun open(session: MeshCoreSession, listener: CoreListener, clock: () -> Long = System::currentTimeMillis): MeshCoreRadio {
            val device = try {
                session.ask(CoreCommand.device) { it as? CoreFrame.Device }
            } catch (e: CoreRefusedException) {
                Log.i(TAG, "An old firmware", e)
                null
            }
            val self = session.ask(CoreCommand.start("Mesh Analyzer")) { it as? CoreFrame.Self }
            return MeshCoreRadio(session, self, device, listener, clock).apply {
                // It refuses to go back in time, which is no harm.
                orNull { session.ask(CoreCommand.setTime(clock() / 1000)) { it as? CoreFrame.Done } }
            }
        }
    }
}
