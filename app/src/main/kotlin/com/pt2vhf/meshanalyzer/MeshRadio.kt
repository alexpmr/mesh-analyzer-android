package com.pt2vhf.meshanalyzer

import android.util.Log
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.EVERYONE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.SendState
import java.io.IOException

private const val HANDING_TIMEOUT_MS = 30_000L

/** The connected radio, while this app has it to itself: it can send messages and ask nodes things. */
class MeshRadio(private val client: RadioClient, val ownNode: Int) {
    /** Sends [text] and stores it. Returns once the radio has taken or refused it; the answers come among the packets. */
    suspend fun sendText(store: MeshStore, talk: Talk, text: String) {
        val id = client.nextPacketId().raw
        val message = withContext(Dispatchers.IO) { store.addOutgoing(ownNode, talk, id, text, System.currentTimeMillis()) }
        val delivery = try {
            if (hand(textPacket(id, talk, text)) is SendState.Failed) Delivery.FAILED else Delivery.SENT
        } catch (e: Exception) {
            if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
            Log.w("MeshRadio", "The message did not reach the radio", e)
            Delivery.FAILED
        }
        withContext(Dispatchers.IO) { store.setHanded(message, delivery) }
    }

    /** Asks [node] something on the channel where the radio hears it. What comes of it shows up in [questions]. */
    suspend fun ask(questions: Questions, node: Int, ask: Ask) = questions.ask(client.nextPacketId().raw, node, ask) { question ->
        val channel = client.nodeSnapshot().values.find { it.num == node }?.channel ?: 0
        val state = hand(question.packet(channel))
        if (state is SendState.Failed) throw IOException("The radio refused it: $state")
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
