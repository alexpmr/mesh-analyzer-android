package com.pt2vhf.meshanalyzer

import android.util.Log
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.LoraSettings
import com.pt2vhf.meshanalyzer.core.MAX_TEXT_BYTES
import com.pt2vhf.meshanalyzer.core.Outcome
import com.pt2vhf.meshanalyzer.core.PathRadio
import com.pt2vhf.meshanalyzer.core.RadioSetup
import com.pt2vhf.meshanalyzer.core.SettingGroup
import com.pt2vhf.meshanalyzer.core.announcePacket
import com.pt2vhf.meshanalyzer.core.searchPacket
import com.pt2vhf.meshanalyzer.core.settings
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel.Factory.UNLIMITED
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.SendFailure
import org.meshtastic.sdk.SendState

private const val HANDING_TIMEOUT_MS = 30_000L
private const val CANCEL_TIMEOUT_MS = 2_000L

private const val USUAL_HOPS = 3

/** How many numbers of packets from the app the firmware keeps. */
private const val REMEMBERED_BY_RADIO = 20

/** The connected radio, while this app has it to itself: it can send messages and ask nodes things. */
interface MeshRadio {
    val ownNode: Int

    /** The LoRa settings in use; null until the radio tells. */
    val lora: LoraSettings?

    /** What they mean for how far a signal goes. */
    val path: PathRadio?

    /** Stores [text] as about to be sent, and tells how to send it. */
    suspend fun write(store: MeshStore, talk: Talk, text: String, once: Boolean = false): Written

    /** Sends [text] and stores it. Returns once the radio has taken or refused it, if not later; the answers come among the packets. */
    suspend fun sendText(store: MeshStore, talk: Talk, text: String, once: Boolean = false) = write(store, talk, text, once).send()

    /** Sends the pieces of a long text in their order, [restMs] apart. All are stored first, so that none is lost if the app closes meanwhile. */
    suspend fun sendPieces(store: MeshStore, talk: Talk, pieces: List<String>, restMs: Long) =
        pieces.map { write(store, talk, it) }.forEachIndexed { i, piece ->
            if (i > 0) delay(restMs)
            // One that has waited for too long is already among those to send again.
            if (withContext(Dispatchers.IO) { store.delivery(piece.message) } == Delivery.SENDING) piece.send()
        }

    /**
     * Sends [message] again. One that waits in a channel goes as the same packet, so that whoever had already got it does not
     * show it twice. Nobody was heard repeating that one, so nobody is known to be keeping it from going on.
     */
    suspend fun sendAgain(store: MeshStore, message: Message, why: Again)

    /** Whether [message] can be named in a reaction to it. */
    fun canReact(message: Message): Boolean

    /** Sends [emoji] as a reaction to the message [to] and stores it. The same one is not sent twice. */
    suspend fun react(store: MeshStore, to: Message, emoji: String)

    /** Asks [node] something. What comes of it shows up in [questions], and is returned. */
    suspend fun ask(questions: Questions, node: Int, ask: Ask, isAuto: Boolean = false): Outcome?

    /** Whether the radio took the change to its own list. Nothing is transmitted. */
    suspend fun setFavorite(node: Int, favorite: Boolean): Boolean

    /** Makes the radio forget [node]. Whether it no longer has it. Nothing is transmitted. */
    suspend fun forget(node: Int): Boolean

    /** Calls whoever hears this radio directly, by the number [id] that the answers have. Whether the radio took it. */
    suspend fun search(id: Int): Boolean

    /** Tells the whole network who this radio is. Whether it did. */
    suspend fun announce(): Boolean

    /** The longest text that can go to [talk]. */
    fun maxTextBytes(talk: Talk): Int
}

/** It waits in a channel and has been sent, so it goes again as it went. */
internal val Message.isSamePacketAgain get() = talk is Talk.Channel && delivery == Delivery.WAITING && packetId != 0

/** The stored [message] and how to hand it to the radio. */
class Written(val message: Long, val send: suspend () -> Unit)

/** Until the radio tells, the one of the usual settings. */
val MeshRadio?.spreadFactor get() = (this?.lora ?: (null as LoRaConfig?).settings()).spreadFactor

class MeshtasticRadio(private val client: RadioClient, override val ownNode: Int) : MeshRadio, Configurable {
    private val config get() = client.configBundle.value?.configs?.firstNotNullOfOrNull { it.lora }
    override val lora get() = config?.settings()

    /** The name of the main channel decides the frequency. */
    override val path get() = config?.pathRadio(client.channels.value?.find { it.role == Channel.Role.PRIMARY }?.settings?.name.orEmpty())

    override fun maxTextBytes(talk: Talk) = MAX_TEXT_BYTES

    /** The channels as last read, so that only those that changed are written. */
    @Volatile
    private var channels: List<Channel>? = null

    override suspend fun readSetup(known: RadioSetup?, groups: Set<SettingGroup>, onStep: (Float) -> Unit) =
        client.readSetup(known, groups, onStep).also { channels = it.channels }

    override suspend fun writeSetup(setup: RadioSetup, groups: Set<SettingGroup>) = client.writeSetup(setup, groups, channels)

    override suspend fun write(store: MeshStore, talk: Talk, text: String, once: Boolean): Written {
        val id = client.nextPacketId().raw
        val message = withContext(Dispatchers.IO) { store.addOutgoing(ownNode, talk, id, text, System.currentTimeMillis(), once) }
        return Written(message) { send(store, message, id, talk, text) }
    }

    override suspend fun sendAgain(store: MeshStore, message: Message, why: Again) {
        val target = message.target?.let { withContext(Dispatchers.IO) { store.message(it) } }
        suspend fun sendAs(id: Int, why: Again) {
            withContext(Dispatchers.IO) { store.setSentAgain(message.id, id, why, System.currentTimeMillis()) }
            send(store, message.id, id, message.talk, message.text, target?.packetId ?: 0)
        }
        if (message.isSamePacketAgain) {
            makeForget()
            val isTaken = coroutineScope {
                // It drops in silence a packet whose number it still knows, and tells the place in its queue of any other.
                val told = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeoutOrNull(HANDING_TIMEOUT_MS) { client.fromRadio.first { it.queueStatus?.mesh_packet_id == message.packetId } } != null
                }
                sendAs(message.packetId, why)
                told.await()
            }
            // Seen twice by some is better than never leaving.
            if (!isTaken) sendAs(client.nextPacketId().raw, Again.CHANCE)
        } else {
            sendAs(client.nextPacketId().raw, why)
        }
    }

    /** The radio drops a packet from the app whose number is among the last ones it got. What is asked of itself counts, and is not transmitted. */
    private suspend fun makeForget() = withTimeoutOrNull(HANDING_TIMEOUT_MS) {
        try {
            repeat(REMEMBERED_BY_RADIO) { client.admin.getOwner() }
        } catch (e: MeshtasticException) {
            Log.i("MeshRadio", "The radio did not answer for itself", e)
        }
    }

    override fun canReact(message: Message) = message.packetId != 0

    override suspend fun react(store: MeshStore, to: Message, emoji: String) {
        val id = client.nextPacketId().raw
        val message = withContext(Dispatchers.IO) { store.addReaction(ownNode, to, id, emoji, System.currentTimeMillis()) } ?: return
        send(store, message, id, to.talk, emoji, to.packetId)
    }

    /** As a reaction to the packet [reactsTo], when it is not 0. Returns whether the radio told what it did with it. */
    private suspend fun send(store: MeshStore, message: Long, id: Int, talk: Talk, text: String, reactsTo: Int = 0) {
        val failure = try {
            (hand(textPacket(id, talk, text, reactsTo)) as? SendState.Failed)?.reason
        } catch (e: MeshtasticException) {
            Log.w("MeshRadio", "The message did not reach the radio", e)
            SendFailure.Disconnected
        }
        // With these the radio did transmit it, and only the answer is missing.
        val isSent = failure == null || failure == SendFailure.MaxRetransmit || failure == SendFailure.AckTimeout || failure == SendFailure.NoRoute
        val error = when (failure) {
            is SendFailure.QueueRejected -> Routing.Error.fromValue(failure.res)
            is SendFailure.Other -> failure.routingError
            else -> null
        }
        withContext(Dispatchers.IO) { store.setHanded(message, if (isSent) Delivery.SENT else Delivery.FAILED, System.currentTimeMillis(), isHopeless(error)) }
    }

    /** On the channel where the radio hears the node. */
    override suspend fun ask(questions: Questions, node: Int, ask: Ask, isAuto: Boolean): Outcome? =
        questions.ask(client.nextPacketId().raw, node, ask, isAuto) { question ->
            val nodes = client.nodeSnapshot().values
            val channel = nodes.find { it.num == node }?.channel ?: 0
            val me = (client.ownNode.value ?: nodes.find { it.num == ownNode })?.user?.takeIf { it.long_name.isNotBlank() }
            if (ask == Ask.NODE && me == null) throw IOException("The radio has not told who it is")
            val state = hand(question.packet(channel, me))
            if (state is SendState.Failed) throw IOException("The radio refused it: $state")
        }

    override suspend fun setFavorite(node: Int, favorite: Boolean): Boolean = try {
        client.admin.setFavorite(NodeId(node), favorite) is AdminResult.Success
    } catch (e: MeshtasticException) {
        Log.i("MeshRadio", "The favorite did not reach the radio", e)
        false
    }

    override suspend fun forget(node: Int): Boolean = try {
        client.admin.removeNode(NodeId(node)) is AdminResult.Success
    } catch (e: MeshtasticException) {
        Log.i("MeshRadio", "The radio did not forget the node", e)
        false
    }

    override suspend fun search(id: Int) = isTaken { searchPacket(id) }

    override suspend fun announce() = isTaken {
        val me = client.ownNode.value?.user?.takeIf { it.long_name.isNotBlank() }
        me?.let { announcePacket(client.nextPacketId().raw, it, config?.hop_limit?.takeIf { hops -> hops > 0 } ?: USUAL_HOPS) }
    }

    private suspend fun isTaken(packet: () -> MeshPacket?): Boolean = try {
        packet()?.let { hand(it) !is SendState.Failed } == true
    } catch (e: MeshtasticException) {
        Log.i("MeshRadio", "The radio did not transmit it", e)
        false
    }

    /** Gives [packet] to the radio, and returns what the radio made of it. */
    private suspend fun hand(packet: MeshPacket): SendState {
        val handle = client.send(packet)
        withTimeoutOrNull(HANDING_TIMEOUT_MS) { handle.state.first { it != SendState.Queued } }?.let { return it }
        // Whoever asked is told that it was not sent, so it must not go later on. One that is just leaving is not stopped.
        handle.cancel()
        return withTimeoutOrNull(CANCEL_TIMEOUT_MS) { handle.state.first { it != SendState.Queued } } ?: SendState.Failed(SendFailure.Cancelled)
    }
}

/**
 * Every packet the radio gives, with the number of that radio. The ones it kept while no app was there come before it has
 * told who it is, and are held until it does: it gives them only once.
 */
internal fun RadioClient.packetsWithOwner(): Flow<Pair<MeshPacket, Int>> =
    fromRadio.mapNotNull { it.packet }.buffer(UNLIMITED).map { it to configBundle.filterNotNull().first().myInfo.my_node_num }

/** In private the radio picks the channel and the key by itself, from what it knows of the node. */
internal fun textPacket(id: Int, talk: Talk, text: String, reactsTo: Int = 0): MeshPacket = MeshPacket.Builder().apply {
    this.id = id
    to = if (talk is Talk.Private) talk.node else EVERYONE
    channel = if (talk is Talk.Channel) talk.index else 0
    want_ack = true
    decoded = Data.Builder().portnum(PortNum.TEXT_MESSAGE_APP).payload(text.encodeUtf8())
        .apply { if (reactsTo != 0) reply_id(reactsTo).emoji(1) }.build()
}.build()

/** What a channel of the radio is called, which may be nothing, and whether only those who were given its key can read it. */
data class ChannelFacts(val name: String, val hasOwnKey: Boolean = false)

// One byte, or none, stands for a key that every radio knows, and this is the one that they do.
private val usualKey = "d4f1bb3a20290759f0bcffabcf4e6901".decodeHex()

/** The channels in use. One without a name is called after the radio's [preset], as in the official app. */
fun channelsIn(channels: List<Channel>, preset: String?): Map<Int, ChannelFacts> =
    channels.filter { it.role != Channel.Role.DISABLED }.associate { channel ->
        val usual = preset.orEmpty().split('_').joinToString("") { word -> word.lowercase().replaceFirstChar(Char::uppercase) }
        val key = channel.settings?.psk ?: ByteString.EMPTY
        channel.index to ChannelFacts(channel.settings?.name.orEmpty().ifEmpty { usual }, key.size > 1 && key != usualKey)
    }
