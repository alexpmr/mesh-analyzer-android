package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.Fix
import com.pt2vhf.meshanalyzer.core.Hop
import com.pt2vhf.meshanalyzer.core.Leg
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Outcome
import com.pt2vhf.meshanalyzer.core.Question
import com.pt2vhf.meshanalyzer.core.Route
import kotlinx.coroutines.runBlocking
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

private const val OWN = 0x10
private const val ANA = 0x21
private const val BOB = 0x32

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class QuestionsTest {
    private val questions = Questions { 0 }
    private val names = listOf(NodeFacts(OWN, null, "Eu"), NodeFacts(ANA, null, "Ana"), NodeFacts(BOB, null, "Bob")).associateBy { it.num }

    private fun answerTo(question: Question, payload: ByteString = ByteString.EMPTY) = MeshPacket.Builder().from(question.node).to(OWN)
        .decoded(Data.Builder().portnum(question.ask.port).payload(payload).request_id(question.id).build()).build()

    private fun told(question: Question) = ApplicationProvider.getApplicationContext<TestApp>().tell(question, names)

    @Test
    fun `an answer ends the wait and others are refused meanwhile`() = runBlocking {
        questions.ask(1, ANA, Ask.POSITION) { question ->
            questions.ask(2, BOB, Ask.ROUTE) { error("One at a time") }
            assertEquals(setOf(ANA to Ask.POSITION), questions.asked.value.keys)
            questions.onPacket(answerTo(question))
        }
        assertTrue(questions.asked.value.getValue(ANA to Ask.POSITION).outcome is Outcome.Answered)
        questions.clear()
        assertTrue(questions.asked.value.isEmpty())
    }

    @Test
    fun `a radio that does not take the question is told apart from a silent node`() = runBlocking {
        questions.ask(1, ANA, Ask.TELEMETRY) { throw IOException("Gone") }
        assertEquals(Outcome.NotSent, questions.asked.value.getValue(ANA to Ask.TELEMETRY).outcome)
    }

    @Test
    fun `a route is told from one end to the other`() {
        val asked = Question(1, ANA, Ask.ROUTE, Outcome.Waiting)
        val found = RouteDiscovery.Builder().route(listOf(BOB)).snr_towards(listOf(20, 6)).build()
        val answered = asked.after(answerTo(asked, RouteDiscovery.ADAPTER.encode(found).toByteString()))
        val route = answered.route!!
        assertEquals(listOf(Leg(OWN, BOB, 5f), Leg(BOB, ANA, 1.5f)), route.there)
        assertTrue(route.back.isEmpty())
        assertEquals(setOf(OWN, BOB, ANA), route.nodes)
    }

    @Test
    fun `the map joins only nodes that heard each other and says which have no place`() {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        val eve = 0x43
        val hops = listOf(Hop(BOB, 5f), Hop(eve, null), Hop(ANA, 1.5f))
        val found = FoundRoute(OWN, ANA, Route(hops, listOf(Hop(BOB, 2f), Hop(OWN, 3f))))
        val placed = names.mapValues { (num, node) -> if (num == OWN) node else node.copy(lat = -15.0, lon = -47.0 - num / 1000.0) }
        val picture = app.routePicture(found, placed, OWN, Fix(-15.1, -47.0, 5f, 0), 11, Palette.USUAL, 0)
        // Bob to Eve and Eve to Ana have no line, and nothing joins Bob to Ana on the way there.
        assertEquals(listOf(false, true, true), picture.lines.features()!!.map { it.getBooleanProperty("back") })
        assertEquals(listOf(eve), picture.missing)
        assertTrue(picture.lines.features()!!.first().getNumberProperty("offset").toFloat() > 0)
    }

    @Test
    fun `an answer without the fact says so`() {
        val asked = Question(1, ANA, Ask.POSITION, Outcome.Waiting)
        val nothing = "O nó recebeu o pedido, mas não informou o dado."
        assertEquals(listOf(nothing), told(asked.after(answerTo(asked))))
        assertEquals(listOf(nothing), told(asked.copy(outcome = Outcome.Refused(Routing.Error.NO_RESPONSE))))
    }

    @Test
    fun `a ping tells how long the answer took`() = runBlocking {
        var now = 1_000L
        val questions = Questions { now }
        questions.ask(1, ANA, Ask.PING) { question ->
            now += 2_500
            val receipt = Routing.ADAPTER.encode(Routing.Builder().error_reason(Routing.Error.NONE).build()).toByteString()
            val answer = answerTo(question, receipt)
            questions.onPacket(answer.newBuilder().decoded(answer.decoded!!.newBuilder().portnum(PortNum.ROUTING_APP).build()).hop_start(3).hop_limit(3).build())
        }
        val asked = questions.asked.value.getValue(ANA to Ask.PING)
        assertEquals(2_500L, asked.tookMs)
        assertEquals(listOf("Respondeu em 2,5 s.", "A resposta veio direto."), told(asked).map { it.replace("2.5", "2,5") })
    }

    @Test
    fun `the window of a route opens when it is asked and when it ends`() {
        val asked = Question(1, ANA, Ask.ROUTE, Outcome.Queued)
        assertTrue(asked.opens(null))
        assertTrue(!asked.copy(outcome = Outcome.Waiting).opens(asked))
        assertTrue(asked.copy(outcome = Outcome.Silent).opens(asked))
        val answered = asked.after(answerTo(asked))
        assertTrue(answered.opens(asked.copy(outcome = Outcome.Silent)))
        assertTrue(!answered.after(answerTo(asked, "x".encodeToByteArray().toByteString())).opens(answered))
        assertTrue(!asked.copy(isAuto = true).opens(null))
        assertTrue(!asked.copy(ask = Ask.TELEMETRY).opens(null))
    }
}
