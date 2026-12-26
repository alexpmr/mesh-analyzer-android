package com.pt2vhf.meshanalyzer

import android.util.Log
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.Outcome
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.SendState

private const val HANDING_TIMEOUT_MS = 30_000L

/** The connected radio, while this app has it to itself: it can send messages and ask nodes things. */
class MeshRadio(private val client: RadioClient, val ownNode: Int) {
    /** Sends [text] and stores it. Returns once the radio has taken or refused it; the answers come among the packets. */
    suspend fun sendText(store: MeshStore, talk: Talk, text: String) {
        val id = client.nextPacketId().raw
        send(store, withContext(Dispatchers.IO) { store.addOutgoing(ownNode, talk, id, text, System.currentTimeMillis()) }, id, talk, text)
    }

    /** Sends [message] again. As another packet, because the radio drops one whose number it has just seen. */
    suspend fun sendAgain(store: MeshStore, message: Message, byHand: Boolean) {
        val id = client.nextPacketId().raw
        withContext(Dispatchers.IO) { store.setSentAgain(message.id, id, byHand, System.currentTimeMillis()) }
        send(store, message.id, id, message.talk, message.text)
    }

    private suspend fun send(store: MeshStore, message: Long, id: Int, talk: Talk, text: String) {
        val delivery = try {
            if (hand(textPacket(id, talk, text)) is SendState.Failed) Delivery.FAILED else Delivery.SENT
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            Log.w("MeshRadio", "The message did not reach the radio", e)
            Delivery.FAILED
        }
        withContext(Dispatchers.IO) { store.setHanded(message, delivery, System.currentTimeMillis()) }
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
    private suspend fun hand(packet: MeshPacket): SendState =
        withTimeout(HANDING_TIMEOUT_MS) { client.send(packet).state.first { it != SendState.Queued } }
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
