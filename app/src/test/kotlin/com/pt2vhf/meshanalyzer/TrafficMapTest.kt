package com.pt2vhf.meshanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.maplibre.geojson.Point
import org.meshtastic.proto.MeshPacket

private const val OWN = 0x10
private const val ANA = 0x21
private const val BOB = 0x32
private const val LOST = 0x43

class TrafficMapTest {
    private val places = mapOf(OWN to Point.fromLngLat(0.0, 0.0), ANA to Point.fromLngLat(10.0, 0.0), BOB to Point.fromLngLat(20.0, 0.0))
    private val look = TrafficLook(mqtt = true, millis = 1000)

    private fun moves(trails: List<List<Int>>, change: MeshPacket.Builder.() -> Unit = {}) =
        movesOf(Passing(MeshPacket.Builder().from(ANA).hop_start(3).hop_limit(3).apply(change).build(), trails, OWN), places, look, now = 0)

    private fun Moving.lonAt(now: Long) = (at(now)?.geometry() as Point?)?.longitude()

    @Test
    fun `a dot goes along the way while the sender pulses`() {
        val (pulse, dot) = moves(listOf(listOf(ANA, OWN))).also { assertEquals(2, it.size) }
        assertEquals(listOf(10.0, 10.0), listOf(pulse.lonAt(0), pulse.lonAt(900)))
        assertEquals(listOf(10.0, 5.0, 0.0), listOf(dot.lonAt(0), dot.lonAt(500), dot.lonAt(1000)))
        assertNull(dot.at(1001))
    }

    @Test
    fun `the way back starts when the way there ends`() {
        val (_, there, back) = moves(listOf(listOf(OWN, ANA), listOf(ANA, OWN)))
        assertEquals(listOf(0L, 1000L), listOf(there.start, back.start))
        assertNull(back.at(500))
    }

    @Test
    fun `nothing goes across a node without a place`() {
        assertEquals(1, moves(listOf(listOf(LOST, OWN))).size)
        val dot = moves(listOf(listOf(LOST, ANA, BOB)))[1]
        assertNull(dot.at(200))
        assertEquals(15.0, dot.lonAt(750)!!, 0.01)
    }

    @Test
    fun `a repeated packet goes from the one that repeated it`() {
        val dot = moves(emptyList()) { hop_limit(1).relay_node(BOB) }[1]
        assertEquals(20.0, dot.lonAt(0)!!, 0.0)
        assertEquals(1, moves(emptyList()).size)
    }
}
