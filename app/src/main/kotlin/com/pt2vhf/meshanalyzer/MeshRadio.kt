package com.pt2vhf.meshanalyzer

import android.util.Log
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.Outcome
import com.pt2vhf.meshanalyzer.core.RadioSetup
import com.pt2vhf.meshanalyzer.core.SettingGroup
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.proto.Channel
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

/** The connected radio, while this app has it to itself: it can send messages and ask nodes things. */
class MeshRadio(private val client: RadioClient, override val ownNode: Int) : Configurable {
    /** The LoRa settings in use. */
    val lora get() = client.configBundle.value?.configs?.firstNotNullOfOrNull { it.lora }

    /** The name of the channel that decides the frequency; null when it has none. */
    val mainChannel get() = client.channels.value?.find { it.role == Channel.Role.PRIMARY }?.settings?.name

    /** The channels as last read, so that only those that changed are written. */
    @Volatile
    private var channels: List<Channel>? = null

    override suspend fun readSetup(known: RadioSetup?, groups: Set<SettingGroup>, onStep: (Float) -> Unit) =
        client.readSetup(known, groups, onStep).also { channels = it.channels }

    override suspend fun writeSetup(setup: RadioSetup, groups: Set<SettingGroup>) = client.writeSetup(setup, groups, channels)

    /** Sends [text] and stores it. Returns once the radio has taken or refused it; the answers come among the packets. */
    suspend fun sendText(store: MeshStore, talk: Talk, text: String, once: Boolean = false) {
        val id = client.nextPacketId().raw
        send(store, withContext(Dispatchers.IO) { store.addOutgoing(ownNode, talk, id, text, System.currentTimeMillis(), once) }, id, talk, text)
    }

    /** Sends [message] again. As another packet, because the radio drops one whose number it has just seen. */
    suspend fun sendAgain(store: MeshStore, message: Message, byHand: Boolean) {
        val id = client.nextPacketId().raw
        withContext(Dispatchers.IO) { store.setSentAgain(message.id, id, byHand, System.currentTimeMillis()) }
        send(store, message.id, id, message.talk, message.text)
    }

    private suspend fun send(store: MeshStore, message: Long, id: Int, talk: Talk, text: String) {
        val failure = try {
            (hand(textPacket(id, talk, text)) as? SendState.Failed)?.reason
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

    /** Asks [node] something on the channel where the radio hears it. What comes of it shows up in [questions], and is returned. */
    suspend fun ask(questions: Questions, node: Int, ask: Ask, isAuto: Boolean = false): Outcome? =
        questions.ask(client.nextPacketId().raw, node, ask, isAuto) { question ->
            val nodes = client.nodeSnapshot().values
            val channel = nodes.find { it.num == node }?.channel ?: 0
            val me = (client.ownNode.value ?: nodes.find { it.num == ownNode })?.user?.takeIf { it.long_name.isNotBlank() }
            if (ask == Ask.NODE && me == null) throw IOException("The radio has not told who it is")
            val state = hand(question.packet(channel, me))
            if (state is SendState.Failed) throw IOException("The radio refused it: $state")
        }

    /** Whether the radio took the change to its own list. Nothing is transmitted. */
    suspend fun setFavorite(node: Int, favorite: Boolean): Boolean = try {
        client.admin.setFavorite(NodeId(node), favorite) is AdminResult.Success
    } catch (e: MeshtasticException) {
        Log.i("MeshRadio", "The favorite did not reach the radio", e)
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

/** In private the radio picks the channel and the key by itself, from what it knows of the node. */
internal fun textPacket(id: Int, talk: Talk, text: String): MeshPacket = MeshPacket.Builder().apply {
    this.id = id
    to = if (talk is Talk.Private) talk.node else EVERYONE
    channel = if (talk is Talk.Channel) talk.index else 0
    want_ack = true
    decoded = Data.Builder().portnum(PortNum.TEXT_MESSAGE_APP).payload(text.encodeUtf8()).build()
}.build()

/** The names of the channels in use. One without a name is called after the radio's [preset], as in the official app. */
fun channelNames(channels: List<Channel>, preset: String?): Map<Int, String> =
    channels.filter { it.role != Channel.Role.DISABLED }.associate { channel ->
        val usual = preset.orEmpty().split('_').joinToString("") { word -> word.lowercase().replaceFirstChar(Char::uppercase) }
        channel.index to channel.settings?.name.orEmpty().ifEmpty { usual.ifEmpty { "Canal ${channel.index}" } }
    }
