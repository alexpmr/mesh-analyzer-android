package com.pt2vhf.meshanalyzer.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Config.PositionConfig

/** The most exact position that the firmware lets out in a public channel, from 2.8 on. */
private const val MAX_PUBLIC_PRECISION = 15

/** A setup for a usual way of using a radio, for whoever does not want to choose everything alone. */
enum class ReadySetup(val label: String, val text: String, val isCore: Boolean = false) {
    WITH_ME("Comigo", "Portátil, carro ou trilha. O rádio conversa e também repete pacotes quando ninguém perto repetiu."),
    HOME_BASE(
        "Base em casa",
        "Telhado, sótão ou lugar alto, ligado na tomada. Dá prioridade aos nós favoritos do próprio rádio: marque com a estrela os seus outros rádios. Precisa de firmware recente.",
    ),
    NEAR_BASE("Perto da minha base", "Dentro de casa, ao lado de um nó mais bem colocado. Conversa, mas não repete pacotes."),
    CORE_BRAZIL("Rede Brasil", "Os valores que meshcore.com.br publica: 923,125 MHz, 62,5 kHz, SF 8, CR 4/8 e 2 bytes por repetidor no caminho.", isCore = true),
}

fun readySetupsFor(setup: RadioSetup): List<ReadySetup> = ReadySetup.entries.filter { it.isCore == (setup.core != null) }

private val LoRaConfig?.isElsewhere get() = this != null && region != LoRaConfig.RegionCode.UNSET && region != LoRaConfig.RegionCode.ANZ
private val LoRaConfig?.isOfAnotherNet get() = this != null && region != LoRaConfig.RegionCode.UNSET && (!use_preset || modem_preset != LoRaConfig.ModemPreset.LONG_FAST)

/**
 * What [ready] sets in the radio, by the id of each setting. Names, channels, keys and everything else stay as they are, and so
 * does what makes the radio hear others when it was already on another net. [zone] is null to leave the time zone.
 */
fun draftOf(ready: ReadySetup, setup: RadioSetup, zone: String?): Map<String, String> = buildMap {
    if (ready == ReadySetup.CORE_BRAZIL) {
        put("core.frequency", "923.125")
        put("core.bandwidth", "62.5")
        put("core.spread_factor", "8")
        put("core.coding_rate", "8")
        put("core.path_hash", "1")
        return@buildMap
    }
    val lora = setup.config.lora
    if (!lora.isElsewhere && !lora.isOfAnotherNet) {
        put("lora.region", "ANZ")
        put("lora.use_preset", "true")
        put("lora.modem_preset", "LONG_FAST")
        put("lora.channel_num", "0")
        put("lora.override_frequency", "0")
    }
    put("lora.hop_limit", "3")
    put("lora.tx_enabled", "true")
    put("lora.tx_power", "0")
    put(
        "device.role",
        when (ready) {
            ReadySetup.HOME_BASE -> "CLIENT_BASE"
            ReadySetup.NEAR_BASE -> "CLIENT_MUTE"
            else -> "CLIENT"
        },
    )
    put("device.rebroadcast_mode", "ALL")
    put("device.node_info_broadcast_secs", "10800")
    if (zone != null) put("device.tzdef", zone)
    put("position.position_broadcast_secs", "3600")
    if (setup.config.position?.gps_mode.let { it != null && it != PositionConfig.GpsMode.NOT_PRESENT }) {
        put("position.gps_mode", "ENABLED")
        put("position.smart", "true")
    }
    if (ready == ReadySetup.HOME_BASE) put("power.is_power_saving", "false")
}

/** What a ready setup for a Meshtastic radio leaves for the person to decide. */
fun leftBy(setup: RadioSetup): List<String> = listOfNotNull(
    setup.config.lora?.takeIf { it.isElsewhere }?.let {
        "A região ${it.region.name} foi mantida. No Brasil o usual é ANZ, e rádios em regiões diferentes não se ouvem. Para trocar, mude a Região em LoRa."
    },
    setup.config.lora?.takeIf { it.isOfAnotherNet }?.let { "O modo de transmissão foi mantido. O usual é a predefinição LONG_FAST, e rádios em modos diferentes não se ouvem. Para trocar, mude em LoRa." },
    if (setup.config.position?.fixed_position == true) "A posição fixa foi mantida: o rádio continua informando esse lugar, mesmo se for levado a outro." else null,
)

/** What the person may not expect of how the position goes out in the channels of [setup]. */
fun positionNotes(setup: RadioSetup): List<String> {
    val used = setup.channels.filter { it.role != Channel.Role.DISABLED }
    val sending = used.filter { it.precision > 0 }
    if (used.isEmpty()) return emptyList()
    if (sending.isEmpty()) return listOf("Nenhum canal envia a posição.")
    fun name(channel: Channel) = if (channel.index == 0) "Principal" else "Canal ${channel.index}"
    return listOfNotNull(
        // The firmware stops at the first one.
        "O rádio anuncia a posição só no primeiro canal que não está em “Não enviar”: ${name(sending.first())}.",
        sending.filter { it.precision > MAX_PUBLIC_PRECISION && it.isPublic }.takeIf { it.isNotEmpty() }?.let { open ->
            "${open.joinToString { name(it) }}: a chave é pública, e com firmware 2.8 ou mais novo a posição sai no máximo com ${distanceOf(MAX_PUBLIC_PRECISION)}. Para a exata, use um canal com chave própria e deixe os anteriores em “Não enviar”."
        },
    )
}

private val Channel.precision get() = settings?.module_settings?.position_precision ?: 0

/** Without a key or with one of the short ones that everybody knows. */
private val Channel.isPublic get() = (settings?.psk?.size ?: 0) <= 1

/** How far from the real place one told with [bits] may be. */
fun distanceOf(bits: Int): String {
    val metres = 23_905_787.925 / (1L shl bits)
    return if (metres < 1_000) "cerca de ${metres.toInt()} m" else "cerca de %.1f km".format(java.util.Locale.forLanguageTag("pt-BR"), metres / 1_000)
}

/** Not sent, the ones that the official app has for an approximate position, and exact. */
internal val precisions = Kind.OneOf(
    listOf("0" to "Não enviar") + (10..19).map { "$it" to "Aproximada, ${distanceOf(it)}" } + ("32" to "Exata"),
) { other -> other.toIntOrNull()?.takeIf { it in 1..31 }?.let { "Aproximada, ${distanceOf(it)}" } ?: other }

/** The time zone the way the radio takes it; null for one that changes in the summer, whose rules are not told here. */
fun posixOf(zone: ZoneId, now: Instant): String? {
    if (zone.rules.transitionRules.isNotEmpty()) return null
    val minutes = zone.rules.getOffset(now).totalSeconds / 60
    val hour = "%02d".format(abs(minutes) / 60)
    val rest = "%02d".format(abs(minutes) % 60).takeIf { it != "00" }
    // The name has the usual sign, and what comes after it the opposite one.
    return "<${if (minutes < 0) "-" else "+"}$hour${rest.orEmpty()}>${if (minutes > 0) "-" else ""}${abs(minutes) / 60}${rest?.let { ":$it" }.orEmpty()}"
}
