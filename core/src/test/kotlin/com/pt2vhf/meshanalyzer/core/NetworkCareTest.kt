package com.pt2vhf.meshanalyzer.core

import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

private const val OWN = 0x10
private const val ANA = 0x21
private const val BOB = 0x32
private const val NOW = 1_800_000_000_000
private const val HOUR = 60 * 60_000L

class NetworkCareTest {
    @Test
    fun `sending again waits longer each time and fits in the day`() {
        val waits = (1..<MAX_TRIES).map(::resendAfter)
        assertEquals(waits.sorted().distinct(), waits)
        assertTrue(waits.sum() < KEEP_PRIVATE_MS)
        assertEquals(waits.last(), resendAfter(99))
    }

    private fun problems(node: NodeFacts, channelUse: Float? = null, told: Set<Problem> = emptySet()) = problemsIn(listOf(node), channelUse, OWN, told, NOW)

    @Test
    fun `a silent favorite is told of, and not one that was never followed or is long gone`() {
        val ana = NodeFacts(ANA, NOW - 7 * HOUR, isFavorite = true)
        assertEquals(setOf(Problem(Trouble.SILENT, ANA)), problems(ana))
        assertEquals(emptySet<Problem>(), problems(ana.copy(isFavorite = false)))
        assertEquals(emptySet<Problem>(), problems(ana.copy(heardAt = NOW - HOUR)))
        assertEquals(emptySet<Problem>(), problems(ana.copy(heardAt = NOW - 31 * 24 * HOUR)))
        assertEquals(emptySet<Problem>(), problems(ana.copy(num = OWN)))
    }

    @Test
    fun `a low battery matters in repeaters and favorites, and does not come and go`() {
        val low = Problem(Trouble.BATTERY, ANA)
        val router = NodeFacts(ANA, NOW - HOUR, role = "ROUTER", battery = 19)
        assertEquals(setOf(low), problems(router))
        assertEquals(emptySet<Problem>(), problems(router.copy(role = "CLIENT")))
        assertEquals(emptySet<Problem>(), problems(router.copy(battery = 0)))
        assertEquals(emptySet<Problem>(), problems(router.copy(battery = 22)))
        assertEquals(setOf(low), problems(router.copy(battery = 22), told = setOf(low)))
        assertEquals(emptySet<Problem>(), problems(router.copy(battery = 25), told = setOf(low)))
        assertEquals(setOf(low), problems(router.copy(heardAt = NOW - 30 * HOUR), told = setOf(low)))
        assertEquals(low, Problem.of(low.toString()))
        assertNull(Problem.of("x"))
    }

    @Test
    fun `a busy channel is over only once it is clearly so`() {
        val busy = Problem(Trouble.BUSY)
        val ana = NodeFacts(ANA, NOW)
        assertEquals(setOf(busy), problems(ana, 31f))
        assertEquals(emptySet<Problem>(), problems(ana, 28f))
        assertEquals(setOf(busy), problems(ana, 28f, setOf(busy)))
        assertEquals(setOf(busy), problems(ana, null, setOf(busy)))
        assertEquals(emptySet<Problem>(), problems(ana, 20f, setOf(busy)))
    }

    @Test
    fun `a name counts only as a word of its own`() {
        assertTrue(isCalled("Oi, JOSÉ! tudo bem?", listOf("José")))
        assertTrue(isCalled("banana para a Ana", listOf("ana")))
        assertFalse(isCalled("banana", listOf("Ana")))
        assertFalse(isCalled("a b", listOf("a", null, "")))
    }

    @Test
    fun `calls of teste are answered with restraint`() {
        val replies = AutoReply()
        fun call(text: String = " TESTÉ ", from: Int = ANA, at: Long = NOW, now: Long = at) = replies.wants(Text(text, false), from, OWN, at, now)
        assertFalse(call("teste 1"))
        assertFalse(call(from = OWN))
        assertFalse(call(now = NOW + 3 * 60_000))
        assertTrue(call())
        assertFalse(call(at = NOW + 60_000))
        assertTrue(call(at = NOW + 5 * 60_000))
        for (other in 1..8) assertTrue(call(from = 100 + other, at = NOW + 6 * 60_000))
        assertFalse(call(from = 200, at = NOW + 6 * 60_000))
        assertTrue(call(from = 200, at = NOW + 2 * HOUR))
    }

    private fun telemetry(battery: Int, hops: Int = 0) = MeshPacket.Builder().from(ANA).to(EVERYONE).rx_snr(6.5f).rx_rssi(-80).hop_start(3).hop_limit(3 - hops)
        .transport_mechanism(MeshPacket.TransportMechanism.TRANSPORT_LORA)
        .decoded(
            Data.Builder().portnum(PortNum.TELEMETRY_APP).payload(
                Telemetry.ADAPTER.encode(
                    Telemetry.Builder().device_metrics(DeviceMetrics.Builder().battery_level(battery).voltage(3.9f).channel_utilization(12f).build()).build(),
                ).toByteString(),
            ).build(),
        ).build()

    @Test
    fun `a packet tells how its sender is`() {
        assertEquals(mapOf(Vital.SNR to 6.5f, Vital.BATTERY to 80f, Vital.VOLTAGE to 3.9f, Vital.CHANNEL_USE to 12f), vitalsIn(telemetry(80), OWN))
        assertEquals(setOf(Vital.VOLTAGE, Vital.CHANNEL_USE), vitalsIn(telemetry(101, hops = 1), OWN).keys)
        assertEquals("Recebido: SNR 6.5 dB, RSSI -80 dBm, direto", receptionText(telemetry(80)))
        assertEquals("Recebido: SNR 6.5 dB, RSSI -80 dBm, 2 saltos", receptionText(telemetry(80, hops = 2)))
    }

    @Test
    fun `a chart has the average of each step`() {
        val line = timeline(listOf(NOW to 10f, NOW - 1 to 20f, NOW - HOUR to 5f, NOW - 25 * HOUR to 99f), Span.DAY, NOW)
        assertEquals(48, line.size)
        assertEquals(15f, line.last())
        assertEquals(5f, line[45])
        assertEquals(2, line.count { it != null })
    }

    @Test
    fun `a repeater is judged by the hours someone listened`() {
        val nodes = listOf(NodeFacts(ANA, NOW, role = "ROUTER"), NodeFacts(BOB, NOW, role = "REPEATER"), NodeFacts(5, NOW, role = "CLIENT"))
        val signs = mapOf(0 to setOf(1L, 2, 3, 9), ANA to setOf(1L, 2, 3, 9), BOB to setOf(3L, 5))
        val (bob, ana) = repeatersIn(nodes, signs, mapOf(ANA to 1L, BOB to 2L), listOf(setOf(ANA), setOf(ANA, BOB)))
        assertEquals(listOf(BOB, 1, 3, 1), listOf(bob.node.num, bob.hours, bob.listened, bob.routes))
        assertEquals(1f, ana.availability)
        assertEquals(2, ana.routes)
        assertNull(repeatersIn(nodes, mapOf(0 to setOf(1L)), emptyMap(), emptyList()).first().availability)
    }
}
