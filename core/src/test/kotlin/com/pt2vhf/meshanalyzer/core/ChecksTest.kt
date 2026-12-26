package com.pt2vhf.meshanalyzer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HOUR = 60 * 60_000L
private const val NOW = 1_800_000_000_000

class ChecksTest {
    private val all = Check.entries.toSet()
    private fun node(num: Int, hoursAgo: Long, role: String = "CLIENT") = NodeFacts(num, NOW - hoursAgo * HOUR, role = role)
    private fun full(num: Int, hoursAgo: Long) = node(num, hoursAgo).copy(longName = "a", shortName = "a", hardware = "a", lat = 1.0, lon = 1.0, placedAt = NOW, battery = 5)
    private fun fresh(num: Int) = Check.entries.map { Asked(num, it, NOW, null, 0, 0) }

    private fun next(nodes: List<NodeFacts>, asked: List<Asked> = emptyList(), wanted: Set<Check> = all, recent: List<Pair<Long, Check>> = emptyList()) =
        nextCheck(nodes, asked, wanted, recent, own = 1, now = NOW)

    @Test
    fun `what is missing comes first, then the silent, then the old`() {
        val old = full(2, 0)
        val silent = full(3, 5)
        val unknown = node(4, 0)
        val asked = fresh(3)
        assertEquals(4 to Check.NODE, next(listOf(old, silent, unknown), asked))
        assertEquals(3 to Check.PRESENCE, next(listOf(old, silent), asked))
        assertEquals(2, next(listOf(old), asked)!!.first)
        assertNull(next(listOf(full(2, 0)), fresh(2)))
    }

    @Test
    fun `only nodes heard by radio in time are asked, and never the ones that sleep`() {
        val presence = setOf(Check.PRESENCE)
        assertNull(next(listOf(node(1, 5), node(2, 1), node(3, 80), node(4, 5, "SENSOR"), node(5, 5).copy(viaMqtt = true)), wanted = presence))
        assertNull(next(listOf(node(2, 30)), wanted = all - Check.PRESENCE))
    }

    @Test
    fun `a silent node waits longer each time, until it is heard again`() {
        val presence = setOf(Check.PRESENCE)
        val waiting = Asked(2, Check.PRESENCE, null, NOW - 3 * HOUR, NOW + HOUR, 3)
        assertNull(next(listOf(node(2, 5)), listOf(waiting), presence))
        assertEquals(2 to Check.PRESENCE, next(listOf(node(2, 2)), listOf(waiting), presence))
        assertEquals(listOf(1, 2, 4, 48, 48), listOf(1, 2, 3, 7, 60).map { (retryAfter(Check.PRESENCE, it) / (HOUR / 2)).toInt() })
    }

    @Test
    fun `there is a minute between checks and a limit an hour, half of it for presence`() {
        val nodes = listOf(node(2, 5), node(3, 0))
        assertNull(next(nodes, recent = listOf(NOW - 30_000 to Check.NODE)))
        assertNull(next(nodes, recent = List(24) { NOW - (it + 2) * 60_000L to Check.NODE }))
        val half = List(12) { NOW - (it + 2) * 60_000L to Check.PRESENCE }
        assertNull(next(nodes, wanted = setOf(Check.PRESENCE), recent = half))
        assertEquals(2 to Check.NODE, next(nodes, recent = half))
        assertTrue(isAirBusy(26f, null) && isAirBusy(null, 8f) && !isAirBusy(null, null))
    }

    @Test
    fun `favorites changed on either side are kept`() {
        assertEquals(setOf(1, 2), mergeFavorites(setOf(1), emptySet(), setOf(2)))
        // 1 was taken off here and 2 on the radio; 3 is new here and 4 there.
        assertEquals(setOf(3, 4), mergeFavorites(setOf(2, 3), setOf(1, 2), setOf(1, 4)))
    }
}
