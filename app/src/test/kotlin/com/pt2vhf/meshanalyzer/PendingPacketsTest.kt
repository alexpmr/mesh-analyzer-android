package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Config as RadioConfig
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.QueueStatus
import org.meshtastic.proto.Routing
import org.meshtastic.proto.ToRadio
import org.meshtastic.proto.User
import org.meshtastic.sdk.Frame
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.RadioTransport
import org.meshtastic.sdk.TransportIdentity
import org.meshtastic.sdk.TransportState
import org.meshtastic.sdk.WireFraming
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val OWN = 0x11223344

/**
 * A Meshtastic radio that, like the firmware, gives what it kept for the phone between its settings and its nodes, and drops in
 * silence a packet from the phone whose number is among the last 20.
 */
private class KeepingRadio(private val kept: List<MeshPacket> = emptyList(), private val answersForItself: Boolean = true) : RadioTransport {
    val texts = CopyOnWriteArrayList<Int>()
    private val recent = ArrayDeque<Int>()
    private val out = Channel<Frame>(Channel.UNLIMITED)
    override val identity = TransportIdentity("test:1")
    override val state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    override suspend fun connect() { state.value = TransportState.Connected }
    override suspend fun disconnect() { state.value = TransportState.Disconnected }
    override fun frames(): Flow<Frame> = out.receiveAsFlow()

    private fun say(build: FromRadio.Builder.() -> Unit) {
        val body = FromRadio.ADAPTER.encode(FromRadio.Builder().apply(build).build())
        out.trySend(Frame(Buffer().writeByte(0x94).writeByte(0xC3).writeShort(body.size).write(body).readByteString()))
    }

    private fun take(packet: MeshPacket) {
        if (packet.id in recent) return
        recent += packet.id
        if (recent.size > 20) recent.removeFirst()
        if (packet.decoded?.portnum == PortNum.TEXT_MESSAGE_APP) texts += packet.id
        say { queueStatus(QueueStatus.Builder().res(0).free(15).maxlen(16).mesh_packet_id(packet.id).build()) }
        if (packet.decoded?.portnum == PortNum.TEXT_MESSAGE_APP && texts.size == 1) {
            // Nobody was heard repeating the first one.
            val news = Routing.ADAPTER.encode(Routing.Builder().error_reason(Routing.Error.MAX_RETRANSMIT).build()).toByteString()
            val data = Data.Builder().portnum(PortNum.ROUTING_APP).payload(news).request_id(packet.id).build()
            say { packet(MeshPacket.Builder().from(OWN).to(OWN).id(7).decoded(data).build()) }
        }
        if (packet.decoded?.portnum != PortNum.ADMIN_APP || !answersForItself) return
        val answer = AdminMessage.Builder().get_owner_response(User.Builder().long_name("Eu").build()).build()
        val data = Data.Builder().portnum(PortNum.ADMIN_APP).payload(AdminMessage.ADAPTER.encode(answer).toByteString()).request_id(packet.id).build()
        say { packet(MeshPacket.Builder().from(OWN).to(OWN).id(packet.id + 1_000_000).decoded(data).build()) }
    }

    private var isFirst = true

    override suspend fun send(frame: Frame) {
        val told = ToRadio.ADAPTER.decode(frame.bytes.substring(WireFraming.HEADER_SIZE))
        told.packet?.let(::take)
        val nonce = told.want_config_id ?: return
        if (isFirst) {
            isFirst = false
            say { my_info(MyNodeInfo.Builder().my_node_num(OWN).build()) }
            say { metadata(DeviceMetadata.Builder().firmware_version("2.7.15.567b8ea").build()) }
            say { config(RadioConfig.Builder().lora(RadioConfig.LoRaConfig.Builder().build()).build()) }
            say { config_complete_id(nonce) }
            for (packet in kept) say { packet(packet) }
        } else {
            say { node_info(NodeInfo.Builder().num(OWN).build()) }
            say { config_complete_id(nonce) }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class PendingPacketsTest {
    @Test
    fun whatTheRadioKeptIsNotLost() = runBlocking {
        val kept = (1..3).map { i ->
            MeshPacket.Builder().id(i).from(7).to(OWN)
                .decoded(Data.Builder().portnum(PortNum.TEXT_MESSAGE_APP).payload("mensagem $i".encodeUtf8()).build()).build()
        }
        val client = RadioClient.Builder().transport(KeepingRadio(kept)).storage(InMemoryStorageProvider()).build()
        val got = CopyOnWriteArrayList<Pair<String, Int>>()
        val collecting = launch(Dispatchers.Default) {
            client.packetsWithOwner().filter { (packet) -> packet.decoded?.portnum == PortNum.TEXT_MESSAGE_APP }
                .collect { (packet, own) -> got += packet.decoded!!.payload.utf8() to own }
        }
        delay(200)
        withTimeout(60_000) {
            client.connect()
            while (got.size < 3) delay(20)
        }
        assertEquals((1..3).map { "mensagem $it" to OWN }, got.toList())
        collecting.cancel()
        client.disconnect()
    }

    private fun resent(radio: KeepingRadio): List<Int> = runBlocking {
        val client = RadioClient.Builder().transport(radio).storage(InMemoryStorageProvider()).build()
        val store = MeshStore(ApplicationProvider.getApplicationContext())
        try {
            withTimeout(60_000) { client.connect() }
            val mine = MeshtasticRadio(client, OWN)
            val talk = Talk.Channel(0)
            mine.sendText(store, talk, "Oi")
            val sent = store.messages(OWN, talk, 1).single()
            store.expire(Long.MAX_VALUE, System.currentTimeMillis(), OWN)
            mine.sendAgain(store, store.message(sent.id)!!, Again.DUE)
            assertEquals(Delivery.SENT, store.delivery(sent.id))
            withTimeout(5_000) { while (radio.texts.size < 2) delay(10) }
            assertEquals(sent.packetId, radio.texts.first())
        } finally {
            client.disconnect()
            store.close()
        }
        radio.texts
    }

    @Test
    fun inAChannelTheSamePacketGoesAgain() = assertEquals(1, resent(KeepingRadio()).distinct().size)

    @Test
    fun aPacketThatTheRadioStillRemembersGoesAsAnother() = assertEquals(2, resent(KeepingRadio(answersForItself = false)).distinct().size)
}
