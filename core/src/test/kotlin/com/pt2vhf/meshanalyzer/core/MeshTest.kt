package com.pt2vhf.meshanalyzer.core

import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.User

private const val OWN = 0x11111111
private const val OTHER = 0x22222222
private const val NOW = 1_800_000_000_000L

class MeshTest {
    private fun text(text: String, from: Int = OTHER, to: Int = BROADCAST, channel: Int = 0, port: PortNum = PortNum.TEXT_MESSAGE_APP) =
        MeshPacket.Builder().apply {
            this.from = from
            this.to = to
            this.channel = channel
            id = 42
            rx_time = (NOW / 1000 - 5).toInt()
            rx_rssi = -101
            rx_snr = -3.5f
            decoded = Data.Builder().portnum(port).payload(text.encodeUtf8()).build()
        }.build()

    @Test
    fun `a text packet becomes a message of its channel or of a direct chat`() {
        val heard = messageOf(text("olá, rede"), OWN, NOW)!!
        assertEquals(Message(42, OTHER, BROADCAST, 0, "olá, rede", NOW - 5000, mine = false, rssi = -101, snr = -3.5f), heard)
        assertEquals(Chat.Channel(0), heard.chat(OWN))
        assertEquals(Chat.Direct(OTHER), messageOf(text("só pra você", to = OWN), OWN, NOW)!!.chat(OWN))
        // A message this radio sent comes back from it with no signal, and goes in the chat with whoever got it.
        val sent = messageOf(text("indo", from = OWN, to = OTHER).newBuilder().rx_rssi(null).rx_snr(0f).build(), OWN, NOW)!!
        assertTrue(sent.mine)
        assertEquals(Chat.Direct(OTHER), sent.chat(OWN))
        assertNull(sent.rssi)
    }

    @Test
    fun `packets that are not text, or have none, are no message`() {
        assertNull(messageOf(text("x", port = PortNum.POSITION_APP), OWN, NOW))
        assertNull(messageOf(text(""), OWN, NOW))
        assertNull(messageOf(MeshPacket.Builder().from(OTHER).build(), OWN, NOW))
        // Without the radio's time it is the moment it arrived.
        assertEquals(NOW, messageOf(text("agora").newBuilder().rx_time(0).build(), OWN, NOW)!!.timeMillis)
    }

    private fun info(num: Int, lat: Int? = -157938890, lon: Int? = -478827780, long: String? = "Brasília Centro", short: String? = "BSB1") =
        NodeInfo.Builder().apply {
            this.num = num
            user = if (long == null && short == null) null else User.Builder().long_name(long.orEmpty()).short_name(short.orEmpty()).build()
            position = if (lat == null) null else Position.Builder().latitude_i(lat).longitude_i(lon).build()
            last_heard = (NOW / 1000 - 60).toInt()
            snr = 7.25f
            hops_away = 1
        }.build()

    @Test
    fun `a node of the radio's list keeps its names, place and how it was heard`() {
        assertEquals(
            Node(OTHER, "Brasília Centro", "BSB1", -15.793889, -47.882778, NOW - 60_000, 7.25f, 1),
            nodeOf(info(OTHER)),
        )
        // A node that never told where it is, or told the null island, has no place; one with no name goes by its number.
        val nowhere = nodeOf(info(OTHER, lat = null, long = null, short = null))
        assertNull(nowhere.lat)
        assertEquals("!22222222", nowhere.label)
        assertNull(nodeOf(info(OTHER, lat = 0, lon = 0)).lat)
        assertEquals("BSB1", nodeOf(info(OTHER)).label)
    }

    @Test
    fun `only nodes with a place go on the map, the radio's own marked`() {
        val json = nodesGeoJson(listOf(nodeOf(info(OWN)), nodeOf(info(OTHER, lat = null)), nodeOf(info(0x33333333, short = "A\"B"))), OWN)
        assertEquals(
            """{"type":"FeatureCollection","features":[""" +
                """{"type":"Feature","geometry":{"type":"Point","coordinates":[-47.882778,-15.793889]},"properties":{"label":"BSB1","own":true}},""" +
                """{"type":"Feature","geometry":{"type":"Point","coordinates":[-47.882778,-15.793889]},"properties":{"label":"A\"B","own":false}}]}""",
            json,
        )
    }

    @Test
    fun `the chats of channels are the radio's enabled ones`() {
        fun channel(index: Int, role: Channel.Role, name: String) =
            Channel.Builder().index(index).role(role).settings(ChannelSettings.Builder().name(name).build()).build()
        assertEquals(
            listOf(ChatChannel(0, ""), ChatChannel(2, "Brasília")),
            chatChannelsOf(
                listOf(
                    channel(0, Channel.Role.PRIMARY, ""),
                    channel(1, Channel.Role.DISABLED, "velho"),
                    channel(2, Channel.Role.SECONDARY, "Brasília"),
                ),
            ),
        )
    }

    @Test
    fun `chats list the radio's channels and the direct ones, the latest first`() {
        fun msg(id: Int, from: Int, to: Int, channel: Int, at: Long) = Message(id, from, to, channel, "m$id", at, from == OWN, null, null)
        val channels = listOf(ChatChannel(0, ""), ChatChannel(1, "Brasília"))
        val messages = listOf(
            msg(1, OTHER, BROADCAST, 0, NOW - 50_000),
            msg(2, OTHER, OWN, 0, NOW - 40_000),
            msg(3, OWN, OTHER, 0, NOW - 30_000),
            msg(4, 0x33333333, OWN, 0, NOW - 45_000),
            // Of a channel the radio no longer has: still listed, as its messages were kept.
            msg(5, OTHER, BROADCAST, 5, NOW - 60_000),
        )
        assertEquals(
            listOf(
                ChatSummary(Chat.Direct(OTHER), messages[2]),
                ChatSummary(Chat.Direct(0x33333333), messages[3]),
                ChatSummary(Chat.Channel(0), messages[0]),
                ChatSummary(Chat.Channel(5), messages[4]),
                ChatSummary(Chat.Channel(1), null),
            ),
            chatsOf(messages, channels, OWN),
        )
        assertEquals(listOf(messages[1], messages[2]), messages.filter { it.chat(OWN) == Chat.Direct(OTHER) })
    }
}
