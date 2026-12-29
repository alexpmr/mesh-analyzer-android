package com.pt2vhf.meshanalyzer

import com.pt2vhf.meshanalyzer.core.Area
import com.pt2vhf.meshanalyzer.core.Sight
import com.pt2vhf.meshanalyzer.core.Spot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsTest {
    private val here = Spot(-15.80, -47.90)
    private val there = LinkEnd(Spot(-15.70, -47.80), "Repetidor", 33)
    private var told = true
    private var answer: (List<Spot>) -> List<Double>? = { places -> places.map { 1000.0 } }
    private val asked = mutableListOf<Int>()
    private val tools = Tools(CoroutineScope(Dispatchers.Unconfined), { told }) { places ->
        asked += places.size
        answer(places)
    }

    @Test
    fun `two taps make a link, and a node tapped gives its name`() {
        tools.openLink(null, null, LinkSetup(heightA = 90.0, heightB = 90.0))
        assertTrue(tools.takesTaps)
        tools.tap(here, null)
        assertEquals(1, tools.link!!.picking)
        assertNull(tools.link!!.result)
        tools.tap(Spot(0.0, 0.0), there)
        assertFalse("the map has its taps back", tools.takesTaps)
        val work = tools.link!!
        assertEquals(listOf(null, "Repetidor"), work.ends.map { it!!.name })
        assertEquals(Sight.CLEAR, work.result!!.sight)
        // Another antenna asks for nothing.
        tools.setSetup(work.setup.copy(heightA = 0.0, heightB = 0.0))
        assertEquals(1, asked.size)
        assertEquals(Sight.BLOCKED, tools.link!!.result!!.sight)
    }

    @Test
    fun `nothing is asked before the person knows of it, nor while an end is dragged`() {
        told = false
        tools.openLink(LinkEnd(here), there, LinkSetup())
        assertTrue(asked.isEmpty())
        tools.analyze()
        assertEquals(1, asked.size)
        told = true
        repeat(5) { tools.drag(1, Spot(-15.70 + it / 100.0, -47.80), isDone = false) }
        assertEquals(1, asked.size)
        assertNull(tools.link!!.result)
        tools.drag(1, Spot(-15.65, -47.80), isDone = true)
        assertEquals(2, asked.size)
        assertNull("a place where no node is", tools.link!!.ends[1]!!.name)
        assertNotNull(tools.link!!.result)
    }

    @Test
    fun `without the ground it says so, and ends too close or too far ask for nothing`() {
        answer = { null }
        tools.openLink(LinkEnd(here), there, LinkSetup())
        assertEquals(Doing.FAILED, tools.link!!.doing)
        asked.clear()
        tools.setEnd(1, LinkEnd(here))
        assertTrue(tools.link!!.isTooClose)
        tools.setEnd(1, LinkEnd(Spot(-25.0, -40.0)))
        assertTrue(tools.link!!.isTooFar)
        assertTrue(asked.isEmpty())
        tools.close()
        assertFalse(tools.isOpen)
    }

    @Test
    fun `an answer that comes after the tool is closed is left`() = runBlocking {
        val late = CompletableDeferred<Unit>()
        val slow = Tools(this, { true }) { places ->
            late.await()
            places.map { 0.0 }
        }
        slow.openLink(LinkEnd(here), there, LinkSetup())
        yield()
        assertEquals(Doing.ASKING, slow.link!!.doing)
        slow.close()
        late.complete(Unit)
        yield()
        assertNull(slow.link)
    }

    @Test
    fun `an area is drawn corner by corner and searched`() = runBlocking {
        val top = Spot(-15.75, -47.85)
        answer = { places -> places.map { 1200 - 10_000 * (Math.abs(it.lat - top.lat) + Math.abs(it.lon - top.lon)) } }
        tools.openArea()
        for (corner in listOf(here, Spot(-15.70, -47.90), Spot(-15.70, -47.80), Spot(-15.80, -47.80), Spot(0.0, 0.0))) tools.tap(corner, null)
        assertTrue("half of Brazil", tools.area!!.isTooLarge)
        tools.search()
        assertTrue(asked.isEmpty())
        tools.undo()
        assertTrue(tools.area!!.isReady)
        tools.search()
        withTimeout(10_000) { while (tools.area!!.doing == Doing.ASKING) yield() }
        val places = tools.area!!.found!!.places
        assertEquals("one hill, one place", 1, places.size)
        assertEquals(top.lat, places.single().spot.lat, 0.002)
        assertFalse(tools.takesTaps)
        tools.undo()
        assertEquals("the drawing opens again", listOf(4, false, null), tools.area!!.run { listOf(corners.size, isClosed, found) })
        tools.use(Area(-16.0, -48.0, -15.9, -47.9))
        assertEquals(4, tools.area!!.corners.size)
    }
}
