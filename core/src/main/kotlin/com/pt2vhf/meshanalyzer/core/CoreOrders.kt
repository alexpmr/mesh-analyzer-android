package com.pt2vhf.meshanalyzer.core

import java.io.EOFException
import okio.Buffer
import okio.ByteString

// Repeaters and room servers have no app of their own. Who has the password gives them orders in words, one at a time and over
// the air, as in the firmware's CommonCLI.cpp.

/** What a repeater or a room server counts since it started. */
data class CoreStats(
    val millivolts: Int,
    val waiting: Int,
    val noiseDbm: Int,
    val rssi: Int,
    val snr: Float,
    val received: Long,
    val sent: Long,
    /** In seconds, like the next two. */
    val sendingTime: Long,
    val upTime: Long,
    /** Only a repeater tells it. */
    val receivingTime: Long? = null,
    /** Only a room server tells these: what was written there, and how many times that was passed on. */
    val posts: Int? = null,
    val passedOn: Int? = null,
)

/** Null when [counts] is not whole. */
fun coreStatsOf(counts: ByteString, isRoom: Boolean): CoreStats? = try {
    with(Buffer().write(counts)) {
        fun unsignedShort() = readShortLe().toInt() and 0xFFFF
        fun unsigned() = readIntLe().toLong() and 0xFFFFFFFFL
        val stats = CoreStats(
            millivolts = unsignedShort(), waiting = unsignedShort(), noiseDbm = readShortLe().toInt(), rssi = readShortLe().toInt(),
            received = unsigned(), sent = unsigned(), sendingTime = unsigned(), upTime = unsigned(), snr = run {
                // How many went and came by flood and straight, and the errors.
                skip(4 * 4 + 2)
                readShortLe() / 4f
            },
        )
        // The repetitions it dropped.
        skip(2 * 2)
        when {
            size < 4 -> stats
            isRoom -> stats.copy(posts = unsignedShort(), passedOn = unsignedShort())
            else -> stats.copy(receivingTime = unsigned())
        }
    }
} catch (_: EOFException) {
    null
}

/** One setting of a repeater or a room server. */
class RemoteSetting(
    val key: String,
    val label: String,
    val kind: Kind,
    /** What the person is told before it changes. */
    val danger: Danger? = null,
    /** Null for both kinds of node. */
    val kindOfNode: CoreKind? = null,
    /** The node does not tell it, so it can only be replaced. */
    val isWriteOnly: Boolean = false,
) {
    val question get() = "get $key"

    /** The value in the [reply] to [question]; null when the node does not have the setting. */
    fun valueIn(reply: String): String? {
        val value = reply.takeIf { it.startsWith(">") }?.drop(1)?.trim() ?: return null
        return when (kind) {
            Kind.Switch -> (value == "on").toString()
            // The node keeps some as numbers with more digits than were given.
            is Kind.Decimal -> value.toDoubleOrNull()?.let(::plainNumber)
            else -> value.replace('\n', '|')
        }
    }

    fun order(value: String): String {
        val said = when (kind) {
            Kind.Switch -> if (value.toBoolean()) "on" else "off"
            is Kind.Decimal, is Kind.Written -> value.replace(" ", "").let { if (kind is Kind.Decimal) it.replace(',', '.') else it }
            else -> value.trim()
        }
        return if (isWriteOnly) "$key $said" else "set $key $said"
    }

    /** Whether the node, that now tells [told], has what was written as [value]. */
    fun isSame(told: String, value: String): Boolean = when (kind) {
        is Kind.Decimal -> told.toDoubleOrNull()?.let { has -> value.replace(',', '.').toDoubleOrNull()?.let { kotlin.math.abs(has - it) < 1e-4 } } == true
        is Kind.Written -> numbersIn(told).let { has -> has.size == 4 && has.zip(numbersIn(value)).all { (a, b) -> kotlin.math.abs(a - b) < 1e-3 } }
        else -> told == value.trim()
    }
}

private fun plainNumber(value: Double) = "%.6f".format(java.util.Locale.ROOT, value).trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }

private fun numbersIn(text: String) = text.split(',').mapNotNull { it.trim().toDoubleOrNull() }

/** Frequency, bandwidth, spreading factor and coding rate, the way the firmware takes them. */
private fun isRadio(text: String): Boolean {
    if (text.count { it == ',' } != 3) return false
    val (frequency, bandwidth, spread, coding) = numbersIn(text).takeIf { it.size == 4 } ?: return false
    return frequency in 150.0..2500.0 && bandwidth in 7.0..500.0 && spread in (5..12).map(Int::toDouble) && coding in (5..8).map(Int::toDouble)
}

private fun isPassword(text: String) = text.isNotBlank() && text.encodeToByteArray().size <= CORE_PASSWORD_BYTES

/** In the order of the screen, which is also the order in which they are written: what may cut the way to the node goes last. */
val remoteSettings = listOf(
    RemoteSetting("name", "Nome", Kind.Words(31, 1)),
    RemoteSetting("owner.info", "Quem cuida dele (| separa as linhas)", Kind.Words(119)),
    RemoteSetting("lat", "Latitude", Kind.Decimal(-90f, 90f)),
    RemoteSetting("lon", "Longitude", Kind.Decimal(-180f, 180f)),
    RemoteSetting("advert.interval", "Anúncio só por perto, a cada (minutos: 60 a 240, 0 = nunca)", Kind.Whole(0L..240L)),
    RemoteSetting("flood.advert.interval", "Anúncio a toda a rede, a cada (horas: 3 a 168, 0 = nunca)", Kind.Whole(0L..168L)),
    RemoteSetting("flood.max", "Máximo de saltos do que repete (até 64)", Kind.Whole(0L..64L)),
    RemoteSetting(
        "loop.detect", "Evitar pacotes que andam em círculo",
        Kind.OneOf(listOf("off" to "Não", "minimal" to "Pouco", "moderate" to "Médio", "strict" to "Muito")), kindOfNode = CoreKind.REPEATER,
    ),
    RemoteSetting("allow.read.only", "Deixar entrar sem senha, só para ler", Kind.Switch, kindOfNode = CoreKind.ROOM),
    RemoteSetting("guest.password", "Senha de visitante (até 15 letras)", Kind.Secret(::isPassword)),
    RemoteSetting("password", "Senha de administrador (até 15 letras)", Kind.Secret(::isPassword), Danger.ADMIN, isWriteOnly = true),
    RemoteSetting("tx", "Potência (dBm)", Kind.Whole(-9L..30L), Danger.REMOTE),
    RemoteSetting("repeat", "Repetir os pacotes", Kind.Switch, Danger.REMOTE),
    RemoteSetting("radio", "Rádio, depois de reiniciar (MHz,kHz,SF,CR)", Kind.Written(::isRadio), Danger.REMOTE),
)

/** Those that a node of this [kind] may have. */
fun remoteSettingsOf(kind: CoreKind) = remoteSettings.filter { it.kindOfNode == null || it.kindOfNode == kind }

// After these the node goes away, for a moment or until someone goes there, or changes who it is.
private val drastic = listOf("reboot", "clkreboot", "poweroff", "shutdown", "start ota", "erase", "set prv.key", "set radio", "set freq", "set repeat", "tempradio", "set tx", "password", "powersaving")
private val silent = listOf("reboot", "clkreboot", "poweroff", "shutdown")
private val secret = listOf("password", "set guest.password", "set ro.password", "set prv.key", "set bridge.secret")

/** Whether the person should be asked before [order] goes. */
fun isDrastic(order: String) = drastic.any { order.trim().lowercase().startsWith(it) }

/** Whether the node gives no answer to [order], because it is no longer there to do it. */
fun isSilent(order: String) = silent.any { order.trim().lowercase().startsWith(it) }

/** [order] and the [reply] to it as they can stay on the screen. */
fun withoutSecrets(order: String, reply: String?): Pair<String, String?> {
    val word = secret.find { order.trim().lowercase().startsWith(it) } ?: return order to reply
    return (if (order.trim().length > word.length) "$word ••••" else order) to reply?.let { if (it.startsWith("Err", ignoreCase = true)) it else "••••" }
}

/** A neighbour that a repeater heard: the number of the node, how many seconds ago, and the SNR. */
data class RemoteNeighbor(val node: Int, val secondsAgo: Long, val snr: Float)

/** Null when [reply] is not a list of them. */
fun neighborsIn(reply: String): List<RemoteNeighbor>? {
    val found = reply.lines().filter { it.isNotBlank() }.map { line ->
        val parts = line.trim().split(':')
        val node = parts[0].takeIf { it.length == 8 }?.toLongOrNull(16)?.toInt() ?: return null
        RemoteNeighbor(node, parts.getOrNull(1)?.toLongOrNull() ?: return null, (parts.getOrNull(2)?.toIntOrNull() ?: return null) / 4f)
    }
    return found.ifEmpty { null }
}
