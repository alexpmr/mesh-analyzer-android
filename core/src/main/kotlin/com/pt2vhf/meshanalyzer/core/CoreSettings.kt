package com.pt2vhf.meshanalyzer.core

import kotlin.math.roundToInt
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig

private const val SECRET_SIZE = 16
private val noSecret = ByteArray(SECRET_SIZE).toByteString()

/** No radio has room for more channels than this. */
private const val MAX_SLOTS = 64

/** The bandwidths of the LoRa chips, in kHz. */
private val bandwidths = listOf("7.8", "10.4", "15.6", "20.8", "31.25", "41.7", "62.5", "125", "250", "500")

/** Everything a MeshCore radio keeps that can be set from here. [channels] has all there is room for, with no name in the free ones. */
data class CoreSetup(val self: CoreFrame.Self, val device: CoreFrame.Device?, val channels: List<CoreFrame.Channel>)

/** The same in the terms of the settings of any radio. */
fun CoreSetup.asSetup() = RadioSetup(null, LocalConfig.Builder().build(), LocalModuleConfig.Builder().build(), emptyList(), this)

private val CoreFrame.Channel.isUsed get() = name.isNotEmpty() || secret != noSecret

/** The channels to show: those in use, those that the person is writing in, and the first with nothing. */
fun slotsToShow(setup: CoreSetup, draft: Map<String, String>): Set<Int> {
    val busy = setup.channels.filter { it.isUsed || slotKeys(it.index).any(draft::containsKey) }.map { it.index }.toSet()
    return busy + listOfNotNull(setup.channels.firstOrNull { it.index !in busy }?.index)
}

private fun slotKeys(index: Int) = listOf("core.channel$index.name", "core.channel$index.key")

/** A channel whose name starts with # is open to who knows the name, as the key comes from it. */
fun openChannelKey(name: String): ByteString = name.encodeUtf8().sha256().substring(0, SECRET_SIZE)

/** The key of the channel that every MeshCore radio comes with. */
private val publicKey = "8b3387e9c5cdea6ac9e5edbaa115cd72".decodeHex()

/** Whether anyone may have the key of the channel, instead of only those it was given to. */
val CoreFrame.Channel.isOpen get() = secret == publicKey || secret == noSecret || name.startsWith('#') && secret == openChannelKey(name)

private fun channelKeyOf(text: String): ByteString? {
    val typed = text.trim()
    val isHex = typed.length == 2 * SECRET_SIZE && typed.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
    return if (isHex) typed.decodeHex() else typed.decodeBase64()?.takeIf { it.size == SECRET_SIZE }
}

internal fun obstacleTo(setup: CoreSetup, then: CoreSetup): String? {
    if (then.self.powerDbm != setup.self.powerDbm && then.self.powerDbm > then.self.maxPowerDbm) return "A potência deste rádio vai até ${then.self.maxPowerDbm} dBm."
    for (channel in then.channels) {
        if (channel.isUsed && channel.name.isEmpty()) return "O canal ${channel.index} precisa de um nome."
        if (channel.isUsed && channel.secret == noSecret) return "O canal ${channel.index} precisa de uma chave. Só os que começam com # dispensam, porque a chave deles sai do nome."
    }
    return null
}

private val whoGets = listOf("0" to "Ninguém", "1" to "Só quem foi permitido no app do MeshCore", "2" to "Todos os contatos")

/** The settings of a MeshCore radio, which are null for any other. */
internal fun MutableList<Setting>.core() {
    fun add(id: String, group: SettingGroup, label: String, kind: Kind, danger: Danger? = null, slot: Int? = null, read: (CoreSetup) -> String?, write: CoreSetup.(String) -> CoreSetup) {
        this += Setting("core.$id", group, label, kind, danger, { it.core?.let(read) }, { setup, value -> setup.copy(core = setup.core?.write(value)) }, slot)
    }
    fun self(id: String, group: SettingGroup, label: String, kind: Kind, danger: Danger? = null, read: (CoreFrame.Self) -> String, write: CoreFrame.Self.(String) -> CoreFrame.Self) =
        add(id, group, label, kind, danger, read = { read(it.self) }) { copy(self = self.write(it)) }
    self("name", SettingGroup.OWNER, "Nome", Kind.Words(31, 1), read = { it.name }) { copy(name = it.trim()) }
    self("frequency", SettingGroup.LORA, "Frequência (MHz)", Kind.Decimal(150f, 2500f), Danger.REGION, { it.frequencyMHz.toString() }) { copy(frequencyMHz = (it.number() * 1e3).roundToInt() / 1e3) }
    self("bandwidth", SettingGroup.LORA, "Largura de banda (kHz)", Kind.OneOf(bandwidths.map { it to it.replace('.', ',') }), Danger.REGION, { it.bandwidthKHz.toString().removeSuffix(".0") }) { copy(bandwidthKHz = it.toDouble()) }
    self("spread_factor", SettingGroup.LORA, "Fator de espalhamento (5 a 12)", Kind.Whole(5L..12L), Danger.REGION, { it.spreadFactor.toString() }) { copy(spreadFactor = it.toInt()) }
    self("coding_rate", SettingGroup.LORA, "Taxa de código (4/x, de 5 a 8)", Kind.Whole(5L..8L), Danger.REGION, { it.codingRate.toString() }) { copy(codingRate = it.toInt()) }
    self("power", SettingGroup.LORA, "Potência (dBm)", Kind.Whole(-9L..30L), read = { it.powerDbm.toString() }) { copy(powerDbm = it.toInt()) }
    add("repeat", SettingGroup.LORA, "Repetir os pacotes dos outros (o rádio só aceita em algumas frequências)", Kind.Switch, read = { it.device?.repeats?.toString() }) { copy(device = device?.copy(repeats = it.toBoolean())) }
    for (index in 0..<MAX_SLOTS) channel(index, ::add)
    self("auto_add", SettingGroup.DEVICE, "Guardar sozinho os nós que se anunciam", Kind.Switch, read = { (it.manualAdd and 1 == 0).toString() }) { copy(manualAdd = if (it.toBoolean()) manualAdd and 1.inv() else manualAdd or 1) }
    self("extra_acks", SettingGroup.DEVICE, "Repetir as confirmações, para não se perderem", Kind.Switch, read = { (it.extraAcks != 0).toString() }) { copy(extraAcks = if (it.toBoolean()) maxOf(extraAcks, 1) else 0) }
    add("path_hash", SettingGroup.DEVICE, "Tamanho do nome de cada repetidor no caminho", Kind.OneOf(listOf("0" to "1 byte", "1" to "2 bytes", "2" to "3 bytes")), read = { it.device?.pathHash?.toString() }) {
        copy(device = device?.copy(pathHash = it.toInt()))
    }
    self("lat", SettingGroup.POSITION, "Latitude (0 = não informada)", Kind.Decimal(-90f, 90f), read = { (it.lat ?: 0.0).toString() }) { copy(lat = it.degrees()) }
    self("lon", SettingGroup.POSITION, "Longitude (0 = não informada)", Kind.Decimal(-180f, 180f), read = { (it.lon ?: 0.0).toString() }) { copy(lon = it.degrees()) }
    self("place_policy", SettingGroup.POSITION, "Enviar a posição nos anúncios", Kind.Switch, read = { (it.placePolicy != 0).toString() }) { copy(placePolicy = if (it.toBoolean()) maxOf(placePolicy, 1) else 0) }
    add("pin", SettingGroup.BLUETOOTH, "PIN (6 algarismos, vale depois de reiniciar o rádio)", Kind.Secret { pin -> pin.length == 6 && pin.all { it in '0'..'9' } && pin[0] != '0' }, Danger.BLUETOOTH, read = { it.device?.takeIf { device -> device.version.isNotEmpty() }?.pin?.let { pin -> if (pin == 0) "" else pin.toString() } }) {
        copy(device = device?.copy(pin = it.toInt()))
    }
    for ((shift, id, label) in listOf(Triple(0, "battery", "Quem pode pedir a bateria"), Triple(2, "place", "Quem pode pedir a posição"), Triple(4, "sensors", "Quem pode pedir as medições dos sensores"))) {
        self("telemetry_$id", SettingGroup.TELEMETRY, label, Kind.OneOf(whoGets), read = { (it.telemetry shr shift and 3).toString() }) { copy(telemetry = telemetry and (3 shl shift).inv() or (it.toInt() shl shift)) }
    }
}

private fun channel(
    index: Int,
    add: (String, SettingGroup, String, Kind, Danger?, Int?, (CoreSetup) -> String?, CoreSetup.(String) -> CoreSetup) -> Unit,
) {
    fun CoreSetup.change(what: CoreFrame.Channel.() -> CoreFrame.Channel) = copy(channels = channels.map { if (it.index == index) it.what() else it })
    val (name, key) = slotKeys(index).map { it.removePrefix("core.") }
    add(name, SettingGroup.CHANNELS, "Canal $index: nome (vazio apaga o canal)", Kind.Words(31), Danger.CHANNEL, index, { setup -> setup.channels.find { it.index == index }?.name }) { typed ->
        change {
            val new = typed.trim()
            when {
                new.isEmpty() -> copy(name = "", secret = noSecret)
                new.startsWith('#') -> copy(name = new, secret = openChannelKey(new))
                // The key of an open channel is no secret, so it does not stay with another name.
                this.name.startsWith('#') && new != this.name -> copy(name = new, secret = noSecret)
                else -> copy(name = new)
            }
        }
    }
    add(
        key, SettingGroup.CHANNELS, "Canal $index: chave (base64 ou hexadecimal, de 16 bytes)", Kind.Secret { channelKeyOf(it) != null }, Danger.CHANNEL, index,
        { setup -> setup.channels.find { it.index == index }?.let { if (it.secret == noSecret) "" else it.secret.base64() } },
    ) { typed -> change { copy(secret = channelKeyOf(typed)!!) } }
}

private fun String.number() = replace(',', '.').toDouble()

/** As the radio keeps it, in millionths. Zero in both is none. */
private fun String.degrees(): Double? = ((number() * 1e6).roundToInt() / 1e6).takeIf { it != 0.0 }
