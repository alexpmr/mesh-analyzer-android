package com.pt2vhf.meshanalyzer.core

import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.meshtastic.proto.User

private const val OWN = 0x10
private const val ANA = 0x21
private const val BOB = 0x32

class QuestionTest {
    private val asked = Question(7, ANA, Ask.ROUTE, Outcome.Waiting)

    private fun answer(port: PortNum, payload: ByteString = ByteString.EMPTY, sender: Int = ANA, about: Int = 7) = MeshPacket.Builder()
        .from(sender).to(OWN).decoded(Data.Builder().portnum(port).payload(payload).request_id(about).build()).build()

    private fun routing(error: Routing.Error, sender: Int = ANA) =
        answer(PortNum.ROUTING_APP, Routing.ADAPTER.encode(Routing.Builder().error_reason(error).build()).toByteString(), sender)

    @Test
    fun `a question goes to one node and wants an answer`() {
        for (ask in Ask.entries) {
            val packet = asked.copy(ask = ask).packet(channel = 2, me = User.Builder().long_name("Eu").build())
            assertEquals(listOf(7, ANA, 2), listOf(packet.id, packet.to, packet.channel))
            assertEquals(ask.port, packet.decoded!!.portnum)
            assertEquals(ask != Ask.PING, packet.decoded!!.want_response)
            assertTrue(packet.want_ack)
        }
    }

    @Test
    fun `only what names the question answers it`() {
        val answer = answer(PortNum.TRACEROUTE_APP)
        assertEquals(Outcome.Answered(answer), asked.after(answer).outcome)
        assertEquals(asked, asked.after(answer(PortNum.TRACEROUTE_APP, about = 8)))
        assertEquals(asked, asked.after(answer(PortNum.TRACEROUTE_APP, about = 0)))
        assertEquals(asked, asked.after(answer(PortNum.TRACEROUTE_APP, sender = BOB)))
        assertEquals(asked, asked.after(answer(PortNum.POSITION_APP)))
        assertEquals(asked, asked.after(MeshPacket.Builder().from(ANA).build()))
    }

    @Test
    fun `a receipt is not an answer, but a refusal ends the wait`() {
        assertEquals(asked, asked.after(routing(Routing.Error.NONE, OWN)))
        assertEquals(Outcome.Silent, asked.after(routing(Routing.Error.MAX_RETRANSMIT, OWN)).outcome)
        assertEquals(Outcome.Refused(Routing.Error.NO_RESPONSE), asked.after(routing(Routing.Error.NO_RESPONSE)).outcome)
    }

    @Test
    fun `a late answer counts, and nothing after it undoes it`() {
        val answered = asked.copy(outcome = Outcome.Silent).after(answer(PortNum.TRACEROUTE_APP))
        assertTrue(answered.outcome is Outcome.Answered)
        assertEquals(answered, answered.after(routing(Routing.Error.MAX_RETRANSMIT, OWN)))
    }

    @Test
    fun `a route has who received it at each hop, and how well`() {
        fun route(build: RouteDiscovery.Builder.() -> Unit) =
            routeIn(answer(PortNum.TRACEROUTE_APP, RouteDiscovery.ADAPTER.encode(RouteDiscovery.Builder().apply(build).build()).toByteString()))
        assertEquals(
            Route(listOf(Hop(BOB, 5f), Hop(ANA, null)), listOf(Hop(BOB, -2.5f), Hop(OWN, 3f))),
            route { route(listOf(BOB)).snr_towards(listOf(20, -128)).route_back(listOf(BOB)).snr_back(listOf(-10, 12)) },
        )
        // Without a word on the way back, it is unknown rather than direct.
        assertEquals(Route(listOf(Hop(ANA, 1f)), emptyList()), route { snr_towards(listOf(4)) })
    }

    @Test
    fun `a search stays with those around, who tell how well they heard it`() {
        val search = searchPacket(7)
        assertEquals(listOf(EVERYONE, 0, false), listOf(search.to, search.hop_limit, search.want_ack))
        assertTrue(search.decoded!!.want_response)
        val said = answer(PortNum.TRACEROUTE_APP, RouteDiscovery.ADAPTER.encode(RouteDiscovery.Builder().snr_towards(listOf(-30)).build()).toByteString())
        assertEquals(Neighbour(ANA, -7.5f, 6f), neighbourIn(said.newBuilder().rx_snr(6f).build(), 7))
        assertNull(neighbourIn(said, 8))
        assertNull(neighbourIn(answer(PortNum.POSITION_APP), 7))
    }

    @Test
    fun `a ping is answered by the receipt of the node itself`() {
        val ping = asked.copy(ask = Ask.PING)
        // Someone else only passed it on.
        assertEquals(ping, ping.after(routing(Routing.Error.NONE, OWN)))
        val receipt = routing(Routing.Error.NONE)
        assertEquals(Outcome.Answered(receipt), ping.after(receipt).outcome)
        assertEquals(Outcome.Silent, ping.after(routing(Routing.Error.MAX_RETRANSMIT, OWN)).outcome)
    }
}
