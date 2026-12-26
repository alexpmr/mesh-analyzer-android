package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshanalyzer.core.Ask
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Outcome
import com.pt2vhf.meshanalyzer.core.Question
import kotlinx.coroutines.runBlocking
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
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
        assertEquals("Ida: Eu → Bob (SNR 5.0 dB) → Ana (SNR 1.5 dB)", told(answered).first().replace(',', '.'))
        assertEquals("Volta: não informada", told(answered).last())
    }

    @Test
    fun `an answer without the fact says so`() {
        val asked = Question(1, ANA, Ask.POSITION, Outcome.Waiting)
        val nothing = "O nó recebeu o pedido, mas não informou o dado."
        assertEquals(listOf(nothing), told(asked.after(answerTo(asked))))
        assertEquals(listOf(nothing), told(asked.copy(outcome = Outcome.Refused(Routing.Error.NO_RESPONSE))))
    }
}
