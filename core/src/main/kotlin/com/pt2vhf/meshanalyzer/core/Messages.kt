package com.pt2vhf.meshanalyzer.core

import org.meshtastic.proto.Channel
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum

/** The address of a packet for every node of a channel. */
const val BROADCAST = -1

/** A text message heard or sent by the connected radio. [rssi] and [snr] are null for one it sent. */
data class Message(
    val id: Int,
    val from: Int,
    val to: Int,
    val channel: Int,
    val text: String,
    val timeMillis: Long,
    val mine: Boolean,
    val rssi: Int?,
    val snr: Float?,
)

/** Where a message is shown: the chat of a channel, or the direct one with another node. */
sealed interface Chat {
    data class Channel(val index: Int) : Chat
    data class Direct(val node: Int) : Chat
}

fun Message.chat(ownNode: Int): Chat = when {
    to == BROADCAST -> Chat.Channel(channel)
    from == ownNode -> Chat.Direct(to)
    else -> Chat.Direct(from)
}

/** Null for a packet that is no text message. Without the radio's time, it is [now]. */
fun messageOf(packet: MeshPacket, ownNode: Int, now: Long): Message? {
    val data = packet.decoded?.takeIf { it.portnum == PortNum.TEXT_MESSAGE_APP } ?: return null
    val text = data.payload.utf8().takeIf { it.isNotEmpty() } ?: return null
    val mine = packet.from == ownNode
    return Message(
        id = packet.id,
        from = packet.from,
        to = packet.to,
        channel = packet.channel,
        text = text,
        timeMillis = packet.rx_time?.takeIf { it > 0 }?.let { it * 1000L } ?: now,
        mine = mine,
        rssi = packet.rx_rssi?.takeIf { !mine && it != 0 },
        snr = packet.rx_snr.takeIf { !mine },
    )
}

/** A channel of the radio that has a chat. [name] is empty for the primary one left with its preset's name. */
data class ChatChannel(val index: Int, val name: String)

fun chatChannelsOf(channels: List<Channel>): List<ChatChannel> =
    channels.filter { it.role != Channel.Role.DISABLED }.sortedBy { it.index }.map { ChatChannel(it.index, it.settings?.name.orEmpty()) }

/** A chat and its latest message; null for a channel nobody wrote in yet. */
data class ChatSummary(val chat: Chat, val last: Message?)

/** Every chat with messages, the latest first, then the radio's channels that have none. */
fun chatsOf(messages: List<Message>, channels: List<ChatChannel>, ownNode: Int): List<ChatSummary> {
    val written = messages.groupBy { it.chat(ownNode) }
        .map { (chat, them) -> ChatSummary(chat, them.maxBy { it.timeMillis }) }
        .sortedByDescending { it.last!!.timeMillis }
    val chats = written.map { it.chat }.toSet()
    return written + channels.map { Chat.Channel(it.index) }.filter { it !in chats }.map { ChatSummary(it, null) }
}
