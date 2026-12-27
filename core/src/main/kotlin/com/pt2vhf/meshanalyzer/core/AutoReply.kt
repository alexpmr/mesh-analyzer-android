package com.pt2vhf.meshanalyzer.core

import org.meshtastic.proto.MeshPacket

private const val CALL = "teste"
private const val HOUR_MS = 60 * 60_000L
private const val FRESH_MS = 2 * 60_000L
private const val REST_MS = 5 * 60_000L
private const val MAX_PER_HOUR = 10

/** Decides which calls of "teste" get an answer, so that this never fills the air. */
class AutoReply {
    private val answered = mutableListOf<Pair<Long, Int>>()

    /** Whether to answer [text], which [from] sent at [time]. When it says yes, it counts as answered. */
    @Synchronized
    fun wants(text: Text, from: Int, own: Int, time: Long, now: Long): Boolean {
        // What the radio kept while no phone was there is no longer worth an answer.
        if (from == own || text.isReaction || text.text.trim().plain() != CALL || now - time > FRESH_MS) return false
        answered.removeAll { (at, _) -> now - at >= HOUR_MS }
        if (answered.size >= MAX_PER_HOUR || answered.any { (at, who) -> who == from && now - at < REST_MS }) return false
        answered += now to from
        return true
    }
}

/** How the radio heard [packet], for telling the one who sent it. */
fun receptionText(packet: MeshPacket): String {
    if (packet.via_mqtt || packet.transport_mechanism == MeshPacket.TransportMechanism.TRANSPORT_MQTT) return "Recebido pela internet (MQTT)"
    val hops = packet.hops()
    return listOfNotNull(
        "SNR %.1f dB".format(java.util.Locale.ROOT, packet.rx_snr),
        packet.rx_rssi?.takeIf { it != 0 }?.let { "RSSI $it dBm" },
        when (hops) {
            null -> null
            0 -> "direto"
            1 -> "1 salto"
            else -> "$hops saltos"
        },
    ).joinToString(", ", "Recebido: ")
}
