package com.pt2vhf.meshanalyzer.core

import com.squareup.wire.Message
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config.BluetoothConfig
import org.meshtastic.proto.Config.DeviceConfig
import org.meshtastic.proto.Config.DisplayConfig
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Config.NetworkConfig
import org.meshtastic.proto.Config.PositionConfig
import org.meshtastic.proto.Config.PositionConfig.PositionFlags
import org.meshtastic.proto.Config.SecurityConfig
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.MemberRole
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.ModuleConfig.CannedMessageConfig.InputEventChar
import org.meshtastic.proto.ModuleSettings
import org.meshtastic.proto.Team
import org.meshtastic.proto.User

/** Everything a radio keeps that can be set from here. A section that the radio did not send is null, and stays out. */
data class RadioSetup(
    val owner: User?,
    val config: LocalConfig,
    val modules: LocalModuleConfig,
    val channels: List<Channel>,
    /** What a MeshCore radio keeps, which is all there is of one. */
    val core: CoreSetup? = null,
)

/** What a value can be. All of them are written as text, the way the person types them. */
sealed interface Kind {
    data object Switch : Kind
    data class Whole(val range: LongRange) : Kind
    data class Decimal(val from: Float, val to: Float) : Kind
    data class Words(val maxBytes: Int, val minBytes: Int = 0) : Kind
    data object Address : Kind

    /** Something written in a way of its own. */
    data class Written(val accepts: (String) -> Boolean) : Kind

    /** Never shown: it can only be replaced. */
    data class Secret(val accepts: (String) -> Boolean) : Kind

    /** The names of the values, with what each is called. The radio may have one that is not offered, and [tellOther] says what it is. */
    data class OneOf(val options: List<Pair<String, String>>, val tellOther: (String) -> String = { it }) : Kind
}

/** What can go wrong with a change, so that the person is told before. */
enum class Danger { REGION, CHANNEL, BLUETOOTH, CABLE, KEYS, REMOTE, ADMIN }

enum class SettingGroup(val label: String) {
    OWNER("Identificação"),
    LORA("LoRa"),
    CHANNELS("Canais"),
    DEVICE("Dispositivo"),
    POSITION("Posição"),
    POWER("Energia"),
    DISPLAY("Tela"),
    BLUETOOTH("Bluetooth"),
    NETWORK("Rede"),
    SECURITY("Segurança"),
    MQTT("MQTT"),
    TELEMETRY("Telemetria"),
    NEIGHBORS("Vizinhos"),
    STORE_FORWARD("Guardar e encaminhar"),
    RANGE_TEST("Teste de alcance"),
    NOTIFICATION("Aviso externo"),
    CANNED("Mensagens prontas"),
    SERIAL("Porta serial"),
    AUDIO("Áudio"),
    DETECTION("Sensor de detecção"),
    PAXCOUNTER("Contador de pessoas"),
    REMOTE_HARDWARE("Pinos remotos"),
    LIGHTING("Luz ambiente"),
    STATUS("Mensagem de estado"),
    TRAFFIC("Controle de tráfego"),
    TAK("TAK"),
}

fun Kind.accepts(value: String): Boolean = when (this) {
    Kind.Switch -> value.toBooleanStrictOrNull() != null
    is Kind.Whole -> value.toLongOrNull()?.let { it in range } == true
    is Kind.Decimal -> value.replace(',', '.').toFloatOrNull()?.let { it in from..to } == true
    is Kind.Words -> value.toByteArray().size in minBytes..maxBytes
    Kind.Address -> addressOf(value) != null
    is Kind.Written -> accepts(value)
    is Kind.Secret -> accepts(value)
    is Kind.OneOf -> options.any { it.first == value }
}

/** What the person reads for [value]. */
fun Kind.tell(value: String): String = when (this) {
    Kind.Switch -> if (value.toBoolean()) "ligado" else "desligado"
    is Kind.Secret -> if (value.isEmpty()) "vazia" else "••••"
    is Kind.OneOf -> options.find { it.first == value }?.second ?: tellOther(value)
    else -> value.ifEmpty { "vazio" }
}

/** One setting. [read] gives null when this radio does not have it, and [write] gets only what [accepts] takes. */
class Setting(
    val id: String,
    val group: SettingGroup,
    val label: String,
    val kind: Kind,
    val danger: Danger?,
    private val read: (RadioSetup) -> String?,
    private val write: (RadioSetup, String) -> RadioSetup,
    /** The channel it is of, in a MeshCore radio, which has room for too many to show them all. */
    val slot: Int? = null,
) {
    fun of(setup: RadioSetup): String? = read(setup)

    fun set(setup: RadioSetup, value: String): RadioSetup = write(setup, value)

    fun accepts(value: String): Boolean = kind.accepts(value)

    fun tell(value: String): String = kind.tell(value)
}

data class Change(val setting: Setting, val before: String, val after: String)

/** What the person typed in [draft], by the id of the setting, that is not what the radio has. */
fun changesIn(setup: RadioSetup, draft: Map<String, String>): List<Change> = deviceSettings.mapNotNull { setting ->
    val before = setting.of(setup) ?: return@mapNotNull null
    val after = draft[setting.id] ?: return@mapNotNull null
    // Written differently, it may still be the same.
    val same = if (setting.accepts(after)) setting.of(setting.set(setup, after)) == before else false
    if (same) null else Change(setting, before, after)
}

fun RadioSetup.with(changes: List<Change>): RadioSetup = changes.fold(this) { setup, change -> change.setting.set(setup, change.after) }

/** Why [changes] cannot be written; null when they can. */
fun obstacleTo(setup: RadioSetup, changes: List<Change>): String? {
    changes.find { !it.setting.accepts(it.after) }?.let { return "Valor inválido: ${it.setting.group.label}, ${it.setting.label}." }
    val then = setup.with(changes)
    if (setup.core != null && then.core != null) return obstacleTo(setup.core, then.core)
    val used = then.channels.map { it.role != Channel.Role.DISABLED }
    if (used.indexOf(false).let { gap -> gap >= 0 && used.drop(gap).any { it } }) return "Os canais em uso precisam ser seguidos, sem pular nenhum."
    // Without a key, whatever goes in it is open, and the person may not know.
    then.channels.zip(setup.channels).find { (new, old) -> new.role != Channel.Role.DISABLED && old.role == Channel.Role.DISABLED && new.settings?.psk.orEmpty().size == 0 }
        ?.let { (new, _) -> return "O canal ${new.index} precisa de uma chave. A pública, igual à do canal padrão, é AQ==." }
    val lora = then.config.lora
    if (lora != null && setup.config.lora?.region != LoRaConfig.RegionCode.UNSET && lora.region == LoRaConfig.RegionCode.UNSET) return "Escolha a região: sem ela o rádio não transmite."
    if (lora != null && changes.any { it.setting.group == SettingGroup.LORA } && !lora.use_preset && (lora.bandwidth == 0 || lora.spread_factor !in 5..12 || lora.coding_rate !in 4..8)) {
        return "Sem predefinição, informe a largura de banda, o fator de espalhamento (5 a 12) e a taxa de código (4 a 8)."
    }
    val network = then.config.network
    if (network != null && network.wifi_enabled && network.wifi_ssid.isEmpty()) return "Para ligar o Wi-Fi, informe o nome da rede."
    val bluetooth = then.config.bluetooth
    if (bluetooth != null && bluetooth.mode == BluetoothConfig.PairingMode.FIXED_PIN && bluetooth.fixed_pin !in 100_000..999_999) return "O PIN fixo do Bluetooth precisa ter 6 algarismos."
    return null
}

/** The parts of the setup that [changes] touch, as the radio takes them one by one. */
fun groupsIn(changes: List<Change>): Set<SettingGroup> = changes.mapTo(linkedSetOf()) { it.setting.group }

private fun ByteString?.orEmpty() = this ?: ByteString.EMPTY

private fun addressOf(text: String): Int? {
    val parts = text.split('.').map { it.toIntOrNull()?.takeIf { part -> part in 0..255 } ?: return null }
    // The first number goes in the lowest byte.
    return if (parts.size == 4) parts.foldIndexed(0) { i, all, part -> all or (part shl (8 * i)) } else null
}

private fun addressText(address: Int) = (0..3).joinToString(".") { (address ushr (8 * it) and 0xFF).toString() }

private val seconds = 0L..UInt.MAX_VALUE.toLong()
private val pins = 0L..255L

/** The radio stores what it is given for a secret when it shows this instead of it. */
private fun isWifiPassword(text: String) = text.isEmpty() || text.toByteArray().size in 8..63 || text.length == 64 && text.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }

private fun keyOf(text: String) = text.trim().decodeBase64()?.takeIf { it.size in listOf(1, 16, 32) }

/** Lists the settings of one part of the setup, that has a message [M] of its own. */
private class Part<M : Message<M, B>, B : Message.Builder<M, B>>(
    private val into: MutableList<Setting>,
    private val group: SettingGroup,
    private val prefix: String,
    private val titled: String,
    private val get: (RadioSetup) -> M?,
    private val put: (RadioSetup, M) -> RadioSetup,
) {
    fun add(id: String, label: String, kind: Kind, danger: Danger?, read: (M) -> String, write: B.(String) -> Unit) {
        into += Setting("$prefix.$id", group, titled + label, kind, danger, { get(it)?.let(read) }, { setup, value ->
            get(setup)?.let { put(setup, it.newBuilder().apply { write(value) }.build()) } ?: setup
        })
    }

    fun switch(id: String, label: String, danger: Danger? = null, read: (M) -> Boolean, write: B.(Boolean) -> Unit) =
        add(id, label, Kind.Switch, danger, { read(it).toString() }) { write(it.toBoolean()) }

    fun whole(id: String, label: String, range: LongRange = seconds, danger: Danger? = null, read: (M) -> Int, write: B.(Int) -> Unit) =
        add(id, label, Kind.Whole(range), danger, { if (range.first < 0) read(it).toString() else read(it).toUInt().toString() }) { write(it.toLong().toInt()) }

    fun decimal(id: String, label: String, from: Float, to: Float, danger: Danger? = null, read: (M) -> Float, write: B.(Float) -> Unit) =
        add(id, label, Kind.Decimal(from, to), danger, { read(it).toString() }) { write(it.replace(',', '.').toFloat()) }

    fun words(id: String, label: String, maxBytes: Int, minBytes: Int = 0, danger: Danger? = null, read: (M) -> String, write: B.(String) -> Unit) =
        add(id, label, Kind.Words(maxBytes, minBytes), danger, read, write)

    inline fun <reified E : Enum<E>> oneOf(id: String, label: String, names: Map<E, String> = emptyMap(), danger: Danger? = null, crossinline read: (M) -> E, crossinline write: B.(E) -> Unit) {
        val options = enumValues<E>().map { it.name to (names[it] ?: it.name) }
        add(id, label, Kind.OneOf(options), danger, { read(it).name }) { name -> write(enumValues<E>().first { it.name == name }) }
    }
}

private val deviceRoles = mapOf(
    DeviceConfig.Role.CLIENT to "Cliente",
    DeviceConfig.Role.CLIENT_MUTE to "Cliente que não repete",
    DeviceConfig.Role.ROUTER to "Roteador",
    @Suppress("DEPRECATION") DeviceConfig.Role.ROUTER_CLIENT to "Roteador e cliente (antigo)",
    @Suppress("DEPRECATION") DeviceConfig.Role.REPEATER to "Repetidor (antigo)",
    DeviceConfig.Role.TRACKER to "Rastreador",
    DeviceConfig.Role.SENSOR to "Sensor",
    DeviceConfig.Role.TAK to "TAK",
    DeviceConfig.Role.CLIENT_HIDDEN to "Cliente oculto",
    DeviceConfig.Role.LOST_AND_FOUND to "Achados e perdidos",
    DeviceConfig.Role.TAK_TRACKER to "Rastreador TAK",
    DeviceConfig.Role.ROUTER_LATE to "Roteador tardio",
    DeviceConfig.Role.CLIENT_BASE to "Cliente base",
)

/** Every setting, in the order of the screen. */
val deviceSettings: List<Setting> by lazy { buildList { basics(); modules(); core() } }

private fun MutableList<Setting>.basics() {
    Part(this, SettingGroup.OWNER, "owner", "", { it.owner }) { setup, it -> setup.copy(owner = it) }.run {
        words("long_name", "Nome", 39, 1, read = { it.long_name }) { long_name = it }
        words("short_name", "Nome curto (até 4 letras)", 4, 1, read = { it.short_name }) { short_name = it }
        switch("is_licensed", "Radioamador licenciado (sem criptografia)", Danger.KEYS, { it.is_licensed }) { is_licensed = it }
        switch("is_unmessagable", "Não recebe mensagens", read = { it.is_unmessagable == true }) { is_unmessagable = it }
    }
    fun <M : Message<M, B>, B : Message.Builder<M, B>> config(group: SettingGroup, id: String, get: (LocalConfig) -> M?, put: LocalConfig.Builder.(M) -> Unit) =
        Part(this, group, id, "", { get(it.config) }) { setup, it -> setup.copy(config = setup.config.newBuilder().apply { put(it) }.build()) }
    config(SettingGroup.LORA, "lora", { it.lora }) { lora = it }.run {
        oneOf("region", "Região", danger = Danger.REGION, read = { it.region }) { region = it }
        switch("use_preset", "Usar uma predefinição", Danger.REGION, { it.use_preset }) { use_preset = it }
        oneOf("modem_preset", "Predefinição", danger = Danger.REGION, read = { it.modem_preset }) { modem_preset = it }
        whole("bandwidth", "Largura de banda, sem predefinição (kHz)", 0L..2000L, Danger.REGION, { it.bandwidth }) { bandwidth = it }
        whole("spread_factor", "Fator de espalhamento, sem predefinição", 0L..12L, Danger.REGION, { it.spread_factor }) { spread_factor = it }
        whole("coding_rate", "Taxa de código, sem predefinição (4/x)", 0L..8L, Danger.REGION, { it.coding_rate }) { coding_rate = it }
        whole("hop_limit", "Limite de saltos", 1L..7L, read = { it.hop_limit }) { hop_limit = it }
        switch("tx_enabled", "Transmissão ligada", Danger.REGION, { it.tx_enabled }) { tx_enabled = it }
        whole("tx_power", "Potência (dBm, 0 = máxima permitida)", 0L..30L, read = { it.tx_power }) { tx_power = it }
        whole("channel_num", "Slot de frequência (0 = automático)", 0L..1000L, Danger.REGION, { it.channel_num }) { channel_num = it }
        decimal("override_frequency", "Frequência fixa (MHz, 0 = automática)", 0f, 2500f, Danger.REGION, { it.override_frequency }) { override_frequency = it }
        decimal("frequency_offset", "Correção de frequência (kHz)", -100f, 100f, read = { it.frequency_offset }) { frequency_offset = it }
        switch("override_duty_cycle", "Ignorar o limite de tempo no ar", Danger.REGION, { it.override_duty_cycle }) { override_duty_cycle = it }
        switch("sx126x_rx_boosted_gain", "Ganho reforçado na recepção", read = { it.sx126x_rx_boosted_gain }) { sx126x_rx_boosted_gain = it }
        switch("pa_fan_disabled", "Desligar a ventoinha do amplificador", read = { it.pa_fan_disabled }) { pa_fan_disabled = it }
        oneOf(
            "fem_lna_mode", "Amplificador de recepção",
            mapOf(
                LoRaConfig.FEM_LNA_Mode.DISABLED to "Desligado", LoRaConfig.FEM_LNA_Mode.ENABLED to "Ligado",
                LoRaConfig.FEM_LNA_Mode.NOT_PRESENT to "Não tem", LoRaConfig.FEM_LNA_Mode.AUTO to "Automático",
            ),
            read = { it.fem_lna_mode },
        ) { fem_lna_mode = it }
        switch("ignore_mqtt", "Ignorar o que veio do MQTT", read = { it.ignore_mqtt }) { ignore_mqtt = it }
        switch("config_ok_to_mqtt", "Permitir que enviem meus pacotes ao MQTT", read = { it.config_ok_to_mqtt }) { config_ok_to_mqtt = it }
    }
    for (index in 0..7) channel(index)
    config(SettingGroup.DEVICE, "device", { it.device }) { device = it }.run {
        oneOf("role", "Função na rede", deviceRoles, read = { it.role }) { role = it }
        oneOf(
            "rebroadcast_mode", "O que repetir",
            mapOf(
                DeviceConfig.RebroadcastMode.ALL to "Tudo", DeviceConfig.RebroadcastMode.ALL_SKIP_DECODING to "Tudo, sem decodificar",
                DeviceConfig.RebroadcastMode.LOCAL_ONLY to "Só dos meus canais", DeviceConfig.RebroadcastMode.KNOWN_ONLY to "Só de nós conhecidos",
                DeviceConfig.RebroadcastMode.NONE to "Nada", DeviceConfig.RebroadcastMode.CORE_PORTNUMS_ONLY to "Só os tipos principais",
            ),
            read = { it.rebroadcast_mode },
        ) { rebroadcast_mode = it }
        whole("node_info_broadcast_secs", "Intervalo da identificação (s)", read = { it.node_info_broadcast_secs }) { node_info_broadcast_secs = it }
        words("tzdef", "Fuso horário (POSIX)", 64, read = { it.tzdef }) { tzdef = it }
        switch("double_tap_as_button_press", "Toque duplo vale como botão", read = { it.double_tap_as_button_press }) { double_tap_as_button_press = it }
        switch("disable_triple_click", "Desligar o clique triplo", read = { it.disable_triple_click }) { disable_triple_click = it }
        switch("led_heartbeat_disabled", "Apagar o LED que pisca", read = { it.led_heartbeat_disabled }) { led_heartbeat_disabled = it }
        oneOf(
            "buzzer_mode", "Campainha",
            mapOf(
                DeviceConfig.BuzzerMode.ALL_ENABLED to "Sempre", DeviceConfig.BuzzerMode.DISABLED to "Nunca",
                DeviceConfig.BuzzerMode.NOTIFICATIONS_ONLY to "Só avisos", DeviceConfig.BuzzerMode.SYSTEM_ONLY to "Só do sistema",
                DeviceConfig.BuzzerMode.DIRECT_MSG_ONLY to "Só mensagens privadas",
            ),
            read = { it.buzzer_mode },
        ) { buzzer_mode = it }
        whole("button_gpio", "Pino do botão (0 = o da placa)", pins, read = { it.button_gpio }) { button_gpio = it }
        whole("buzzer_gpio", "Pino da campainha (0 = o da placa)", pins, read = { it.buzzer_gpio }) { buzzer_gpio = it }
    }
    config(SettingGroup.POSITION, "position", { it.position }) { position = it }.run {
        oneOf(
            "gps_mode", "GPS",
            mapOf(PositionConfig.GpsMode.DISABLED to "Desligado", PositionConfig.GpsMode.ENABLED to "Ligado", PositionConfig.GpsMode.NOT_PRESENT to "Não tem"),
            read = { it.gps_mode },
        ) { gps_mode = it }
        switch("fixed_position", "Posição fixa", read = { it.fixed_position }) { fixed_position = it }
        whole("position_broadcast_secs", "Intervalo de envio (s)", read = { it.position_broadcast_secs }) { position_broadcast_secs = it }
        switch("smart", "Enviar conforme o movimento", read = { it.position_broadcast_smart_enabled }) { position_broadcast_smart_enabled = it }
        whole("smart_distance", "Distância mínima em movimento (m)", read = { it.broadcast_smart_minimum_distance }) { broadcast_smart_minimum_distance = it }
        whole("smart_interval", "Intervalo mínimo em movimento (s)", read = { it.broadcast_smart_minimum_interval_secs }) { broadcast_smart_minimum_interval_secs = it }
        whole("gps_update_interval", "Intervalo de leitura do GPS (s)", read = { it.gps_update_interval }) { gps_update_interval = it }
        for ((flag, label) in listOf(
            PositionFlags.ALTITUDE to "altitude", PositionFlags.ALTITUDE_MSL to "altitude sobre o nível do mar", PositionFlags.GEOIDAL_SEPARATION to "separação do geoide",
            PositionFlags.DOP to "precisão (DOP)", PositionFlags.HVDOP to "precisão horizontal e vertical", PositionFlags.SATINVIEW to "satélites",
            PositionFlags.SEQ_NO to "número de sequência", PositionFlags.TIMESTAMP to "hora", PositionFlags.HEADING to "direção", PositionFlags.SPEED to "velocidade",
        )) {
            switch("flag_${flag.name}", "Enviar também: $label", read = { it.position_flags and flag.value != 0 }) {
                position_flags = if (it) position_flags or flag.value else position_flags and flag.value.inv()
            }
        }
        whole("rx_gpio", "Pino RX do GPS (0 = o da placa)", pins, read = { it.rx_gpio }) { rx_gpio = it }
        whole("tx_gpio", "Pino TX do GPS (0 = o da placa)", pins, read = { it.tx_gpio }) { tx_gpio = it }
        whole("gps_en_gpio", "Pino que liga o GPS (0 = o da placa)", pins, read = { it.gps_en_gpio }) { gps_en_gpio = it }
    }
    config(SettingGroup.POWER, "power", { it.power }) { power = it }.run {
        switch("is_power_saving", "Economia de energia", Danger.BLUETOOTH, { it.is_power_saving }) { is_power_saving = it }
        whole("on_battery_shutdown_after_secs", "Desligar na bateria depois de (s, 0 = nunca)", read = { it.on_battery_shutdown_after_secs }) { on_battery_shutdown_after_secs = it }
        decimal("adc_multiplier_override", "Correção da leitura da bateria (0 = a da placa)", 0f, 10f, read = { it.adc_multiplier_override }) { adc_multiplier_override = it }
        whole("wait_bluetooth_secs", "Espera pelo Bluetooth (s)", read = { it.wait_bluetooth_secs }) { wait_bluetooth_secs = it }
        whole("sds_secs", "Sono profundo (s)", read = { it.sds_secs }) { sds_secs = it }
        whole("ls_secs", "Sono leve (s)", read = { it.ls_secs }) { ls_secs = it }
        whole("min_wake_secs", "Tempo mínimo acordado (s)", read = { it.min_wake_secs }) { min_wake_secs = it }
        whole("device_battery_ina_address", "Endereço do sensor INA da bateria", pins, read = { it.device_battery_ina_address }) { device_battery_ina_address = it }
    }
    config(SettingGroup.DISPLAY, "display", { it.display }) { display = it }.run {
        whole("screen_on_secs", "Tela ligada por (s)", read = { it.screen_on_secs }) { screen_on_secs = it }
        whole("auto_screen_carousel_secs", "Trocar de tela a cada (s, 0 = não)", read = { it.auto_screen_carousel_secs }) { auto_screen_carousel_secs = it }
        switch("flip_screen", "Tela de cabeça para baixo", read = { it.flip_screen }) { flip_screen = it }
        oneOf("units", "Unidades", mapOf(DisplayConfig.DisplayUnits.METRIC to "Métricas", DisplayConfig.DisplayUnits.IMPERIAL to "Imperiais"), read = { it.units }) { units = it }
        oneOf("oled", "Tipo do OLED", mapOf(DisplayConfig.OledType.OLED_AUTO to "Automático"), read = { it.oled }) { oled = it }
        oneOf(
            "displaymode", "Cores",
            mapOf(
                DisplayConfig.DisplayMode.DEFAULT to "Padrão", DisplayConfig.DisplayMode.TWOCOLOR to "Duas cores",
                DisplayConfig.DisplayMode.INVERTED to "Invertida", DisplayConfig.DisplayMode.COLOR to "Colorida",
            ),
            read = { it.displaymode },
        ) { displaymode = it }
        switch("heading_bold", "Título em negrito", read = { it.heading_bold }) { heading_bold = it }
        switch("wake_on_tap_or_motion", "Acordar com toque ou movimento", read = { it.wake_on_tap_or_motion }) { wake_on_tap_or_motion = it }
        oneOf("compass_orientation", "Orientação da bússola", read = { it.compass_orientation }) { compass_orientation = it }
        switch("use_12h_clock", "Relógio de 12 horas", read = { it.use_12h_clock }) { use_12h_clock = it }
        switch("use_long_node_name", "Mostrar o nome longo dos nós", read = { it.use_long_node_name }) { use_long_node_name = it }
        switch("enable_message_bubbles", "Mensagens em balões", read = { it.enable_message_bubbles }) { enable_message_bubbles = it }
    }
    config(SettingGroup.BLUETOOTH, "bluetooth", { it.bluetooth }) { bluetooth = it }.run {
        switch("enabled", "Bluetooth ligado", Danger.BLUETOOTH, { it.enabled }) { enabled = it }
        oneOf(
            "mode", "Pareamento",
            mapOf(
                BluetoothConfig.PairingMode.RANDOM_PIN to "PIN sorteado, na tela", BluetoothConfig.PairingMode.FIXED_PIN to "PIN fixo",
                BluetoothConfig.PairingMode.NO_PIN to "Sem PIN",
            ),
            Danger.BLUETOOTH, { it.mode },
        ) { mode = it }
        add("fixed_pin", "PIN fixo (6 algarismos)", Kind.Secret { pin -> pin.length == 6 && pin.all { it in '0'..'9' } && pin[0] != '0' }, Danger.BLUETOOTH, { it.fixed_pin.toString() }) { fixed_pin = it.toInt() }
    }
    config(SettingGroup.NETWORK, "network", { it.network }) { network = it }.run {
        switch("wifi_enabled", "Wi-Fi ligado", Danger.BLUETOOTH, { it.wifi_enabled }) { wifi_enabled = it }
        words("wifi_ssid", "Nome da rede Wi-Fi", 32, read = { it.wifi_ssid }) { wifi_ssid = it }
        add("wifi_psk", "Senha do Wi-Fi", Kind.Secret(::isWifiPassword), null, { it.wifi_psk }) { wifi_psk = it }
        switch("eth_enabled", "Rede com fio ligada", read = { it.eth_enabled }) { eth_enabled = it }
        words("ntp_server", "Servidor de hora (NTP)", 32, read = { it.ntp_server }) { ntp_server = it }
        words("rsyslog_server", "Servidor de registro (syslog)", 32, read = { it.rsyslog_server }) { rsyslog_server = it }
        switch("udp", "Rede local por UDP", read = { it.enabled_protocols and 1 != 0 }) { enabled_protocols = if (it) enabled_protocols or 1 else enabled_protocols and 1.inv() }
        switch("ipv6_enabled", "IPv6", read = { it.ipv6_enabled }) { ipv6_enabled = it }
        oneOf("address_mode", "Endereço", mapOf(NetworkConfig.AddressMode.DHCP to "Automático (DHCP)", NetworkConfig.AddressMode.STATIC to "Fixo"), read = { it.address_mode }) { address_mode = it }
        fun address(id: String, label: String, read: (NetworkConfig.IpV4Config) -> Int, write: NetworkConfig.IpV4Config.Builder.(Int) -> Unit) =
            add(id, label, Kind.Address, null, { addressText(it.ipv4_config?.let(read) ?: 0) }) {
                ipv4_config = (ipv4_config?.newBuilder() ?: NetworkConfig.IpV4Config.Builder()).apply { write(addressOf(it)!!) }.build()
            }
        address("ip", "Endereço fixo", { it.ip }) { ip = it }
        address("gateway", "Roteador", { it.gateway }) { gateway = it }
        address("subnet", "Máscara", { it.subnet }) { subnet = it }
        address("dns", "DNS", { it.dns }) { dns = it }
    }
    config(SettingGroup.SECURITY, "security", { it.security }) { security = it }.run {
        switch("serial_enabled", "Console pela USB", Danger.CABLE, { it.serial_enabled }) { serial_enabled = it }
        oneOf(
            "packet_signature_policy", "Assinatura dos pacotes",
            mapOf(
                SecurityConfig.PacketSignaturePolicy.PACKET_SIGNATURE_POLICY_COMPATIBLE to "Compatível",
                SecurityConfig.PacketSignaturePolicy.PACKET_SIGNATURE_POLICY_BALANCED to "Equilibrada",
                SecurityConfig.PacketSignaturePolicy.PACKET_SIGNATURE_POLICY_STRICT to "Rígida",
            ),
            read = { it.packet_signature_policy },
        ) { packet_signature_policy = it }
    }
}

private fun MutableList<Setting>.channel(index: Int) = Part(this, SettingGroup.CHANNELS, "channel$index", if (index == 0) "Principal: " else "Canal $index: ", { setup ->
    setup.channels.find { it.index == index }
}) { setup, new -> setup.copy(channels = setup.channels.map { if (it.index == index) new else it }) }.run {
    fun Channel.Builder.change(what: ChannelSettings.Builder.() -> Unit) {
        settings = (settings?.newBuilder() ?: ChannelSettings.Builder()).apply(what).build()
    }
    if (index > 0) switch("used", "em uso", Danger.CHANNEL, { it.role != Channel.Role.DISABLED }) { role = if (it) Channel.Role.SECONDARY else Channel.Role.DISABLED }
    words("name", "nome", 11, danger = Danger.CHANNEL, read = { it.settings?.name.orEmpty() }) { change { name = it } }
    add("psk", "chave (base64)", Kind.Secret { keyOf(it) != null }, Danger.CHANNEL, { it.settings?.psk.orEmpty().base64() }) { change { psk = keyOf(it)!! } }
    switch("uplink", "enviar ao MQTT", Danger.CHANNEL, { it.settings?.uplink_enabled == true }) { change { uplink_enabled = it } }
    switch("downlink", "receber do MQTT", Danger.CHANNEL, { it.settings?.downlink_enabled == true }) { change { downlink_enabled = it } }
    add("precision", "posição", precisions, Danger.CHANNEL, { (it.settings?.module_settings?.position_precision ?: 0).toString() }) {
        change { module_settings = (module_settings?.newBuilder() ?: ModuleSettings.Builder()).position_precision(it.toInt()).build() }
    }
    switch("muted", "silenciado no rádio", Danger.CHANNEL, { it.settings?.module_settings?.is_muted == true }) {
        change { module_settings = (module_settings?.newBuilder() ?: ModuleSettings.Builder()).is_muted(it).build() }
    }
}

private fun MutableList<Setting>.modules() {
    fun <M : Message<M, B>, B : Message.Builder<M, B>> module(group: SettingGroup, id: String, get: (LocalModuleConfig) -> M?, put: LocalModuleConfig.Builder.(M) -> Unit) =
        Part(this, group, id, "", { get(it.modules) }) { setup, it -> setup.copy(modules = setup.modules.newBuilder().apply { put(it) }.build()) }
    module(SettingGroup.MQTT, "mqtt", { it.mqtt }) { mqtt = it }.run {
        switch("enabled", "Ligado", read = { it.enabled }) { enabled = it }
        words("address", "Servidor", 63, read = { it.address }) { address = it }
        words("username", "Usuário", 63, read = { it.username }) { username = it }
        add("password", "Senha", Kind.Secret { it.toByteArray().size <= 31 }, null, { it.password }) { password = it }
        words("root", "Tópico raiz", 31, read = { it.root }) { root = it }
        switch("encryption_enabled", "Enviar criptografado", read = { it.encryption_enabled }) { encryption_enabled = it }
        switch("tls_enabled", "Conexão segura (TLS)", read = { it.tls_enabled }) { tls_enabled = it }
        switch("proxy_to_client_enabled", "Usar a internet do celular", read = { it.proxy_to_client_enabled }) { proxy_to_client_enabled = it }
        switch("map_reporting_enabled", "Aparecer no mapa público do Meshtastic", read = { it.map_reporting_enabled }) { map_reporting_enabled = it }
        fun ModuleConfig.MQTTConfig.Builder.report(what: ModuleConfig.MapReportSettings.Builder.() -> Unit) {
            map_report_settings = (map_report_settings?.newBuilder() ?: ModuleConfig.MapReportSettings.Builder()).apply(what).build()
        }
        switch("map_location", "Mapa: enviar a posição", read = { it.map_report_settings?.should_report_location == true }) { report { should_report_location = it } }
        whole("map_interval", "Mapa: intervalo (s)", read = { it.map_report_settings?.publish_interval_secs ?: 0 }) { report { publish_interval_secs = it } }
        whole("map_precision", "Mapa: precisão da posição", 0L..32L, read = { it.map_report_settings?.position_precision ?: 0 }) { report { position_precision = it } }
    }
    module(SettingGroup.TELEMETRY, "telemetry", { it.telemetry }) { telemetry = it }.run {
        switch("device_telemetry_enabled", "Enviar bateria e uso do canal", read = { it.device_telemetry_enabled }) { device_telemetry_enabled = it }
        whole("device_update_interval", "Intervalo da bateria (s)", read = { it.device_update_interval }) { device_update_interval = it }
        switch("environment_measurement_enabled", "Medir o ambiente", read = { it.environment_measurement_enabled }) { environment_measurement_enabled = it }
        whole("environment_update_interval", "Intervalo do ambiente (s)", read = { it.environment_update_interval }) { environment_update_interval = it }
        switch("environment_screen_enabled", "Ambiente na tela", read = { it.environment_screen_enabled }) { environment_screen_enabled = it }
        switch("environment_display_fahrenheit", "Temperatura em Fahrenheit", read = { it.environment_display_fahrenheit }) { environment_display_fahrenheit = it }
        switch("air_quality_enabled", "Medir a qualidade do ar", read = { it.air_quality_enabled }) { air_quality_enabled = it }
        whole("air_quality_interval", "Intervalo da qualidade do ar (s)", read = { it.air_quality_interval }) { air_quality_interval = it }
        switch("air_quality_screen_enabled", "Qualidade do ar na tela", read = { it.air_quality_screen_enabled }) { air_quality_screen_enabled = it }
        switch("power_measurement_enabled", "Medir a energia", read = { it.power_measurement_enabled }) { power_measurement_enabled = it }
        whole("power_update_interval", "Intervalo da energia (s)", read = { it.power_update_interval }) { power_update_interval = it }
        switch("power_screen_enabled", "Energia na tela", read = { it.power_screen_enabled }) { power_screen_enabled = it }
        switch("health_measurement_enabled", "Medir sinais do corpo", read = { it.health_measurement_enabled }) { health_measurement_enabled = it }
        whole("health_update_interval", "Intervalo dos sinais do corpo (s)", read = { it.health_update_interval }) { health_update_interval = it }
        switch("health_screen_enabled", "Sinais do corpo na tela", read = { it.health_screen_enabled }) { health_screen_enabled = it }
    }
    module(SettingGroup.NEIGHBORS, "neighbor_info", { it.neighbor_info }) { neighbor_info = it }.run {
        switch("enabled", "Ligado", read = { it.enabled }) { enabled = it }
        whole("update_interval", "Intervalo (s)", read = { it.update_interval }) { update_interval = it }
        switch("transmit_over_lora", "Enviar também pelo rádio", read = { it.transmit_over_lora }) { transmit_over_lora = it }
    }
    module(SettingGroup.STORE_FORWARD, "store_forward", { it.store_forward }) { store_forward = it }.run {
        switch("enabled", "Ligado", read = { it.enabled }) { enabled = it }
        switch("is_server", "Este rádio guarda as mensagens", read = { it.is_server }) { is_server = it }
        switch("heartbeat", "Avisar que está disponível", read = { it.heartbeat }) { heartbeat = it }
        whole("records", "Quantas guardar (0 = automático)", read = { it.records }) { records = it }
        whole("history_return_max", "Quantas devolver no máximo", read = { it.history_return_max }) { history_return_max = it }
        whole("history_return_window", "Devolver as dos últimos (min)", read = { it.history_return_window }) { history_return_window = it }
    }
    module(SettingGroup.RANGE_TEST, "range_test", { it.range_test }) { range_test = it }.run {
        switch("enabled", "Ligado", read = { it.enabled }) { enabled = it }
        whole("sender", "Enviar a cada (s, 0 = só receber)", read = { it.sender }) { sender = it }
        switch("save", "Gravar no rádio", read = { it.save }) { save = it }
        switch("clear_on_reboot", "Apagar ao reiniciar", read = { it.clear_on_reboot }) { clear_on_reboot = it }
    }
    module(SettingGroup.NOTIFICATION, "external_notification", { it.external_notification }) { external_notification = it }.run {
        switch("enabled", "Ligado", read = { it.enabled }) { enabled = it }
        switch("alert_message", "LED ao chegar mensagem", read = { it.alert_message }) { alert_message = it }
        switch("alert_message_buzzer", "Campainha ao chegar mensagem", read = { it.alert_message_buzzer }) { alert_message_buzzer = it }
        switch("alert_message_vibra", "Vibrar ao chegar mensagem", read = { it.alert_message_vibra }) { alert_message_vibra = it }
        switch("alert_bell", "LED no sinal de chamada", read = { it.alert_bell }) { alert_bell = it }
        switch("alert_bell_buzzer", "Campainha no sinal de chamada", read = { it.alert_bell_buzzer }) { alert_bell_buzzer = it }
        switch("alert_bell_vibra", "Vibrar no sinal de chamada", read = { it.alert_bell_vibra }) { alert_bell_vibra = it }
        whole("output_ms", "Duração (ms)", read = { it.output_ms }) { output_ms = it }
        whole("nag_timeout", "Repetir por (s)", read = { it.nag_timeout }) { nag_timeout = it }
        switch("active", "LED acende com nível alto", read = { it.active }) { active = it }
        switch("use_pwm", "Campainha por PWM", read = { it.use_pwm }) { use_pwm = it }
        switch("use_i2s_as_buzzer", "Campainha pelo áudio I2S", read = { it.use_i2s_as_buzzer }) { use_i2s_as_buzzer = it }
        whole("output", "Pino do LED", pins, read = { it.output }) { output = it }
        whole("output_buzzer", "Pino da campainha", pins, read = { it.output_buzzer }) { output_buzzer = it }
        whole("output_vibra", "Pino do vibrador", pins, read = { it.output_vibra }) { output_vibra = it }
    }
    module(SettingGroup.CANNED, "canned_message", { it.canned_message }) { canned_message = it }.run {
        switch("send_bell", "Enviar o sinal de chamada junto", read = { it.send_bell }) { send_bell = it }
        switch("rotary1_enabled", "Botão giratório", read = { it.rotary1_enabled }) { rotary1_enabled = it }
        switch("updown1_enabled", "Botões de subir e descer", read = { it.updown1_enabled }) { updown1_enabled = it }
        whole("pin_a", "Pino A", pins, read = { it.inputbroker_pin_a }) { inputbroker_pin_a = it }
        whole("pin_b", "Pino B", pins, read = { it.inputbroker_pin_b }) { inputbroker_pin_b = it }
        whole("pin_press", "Pino do aperto", pins, read = { it.inputbroker_pin_press }) { inputbroker_pin_press = it }
        val keys = mapOf(
            InputEventChar.NONE to "Nada", InputEventChar.UP to "Subir", InputEventChar.DOWN to "Descer", InputEventChar.LEFT to "Esquerda",
            InputEventChar.RIGHT to "Direita", InputEventChar.SELECT to "Escolher", InputEventChar.BACK to "Voltar", InputEventChar.CANCEL to "Cancelar",
        )
        oneOf("event_cw", "Girar à direita", keys, read = { it.inputbroker_event_cw }) { inputbroker_event_cw = it }
        oneOf("event_ccw", "Girar à esquerda", keys, read = { it.inputbroker_event_ccw }) { inputbroker_event_ccw = it }
        oneOf("event_press", "Apertar", keys, read = { it.inputbroker_event_press }) { inputbroker_event_press = it }
    }
    module(SettingGroup.SERIAL, "serial", { it.serial }) { serial = it }.run {
        switch("enabled", "Ligada", read = { it.enabled }) { enabled = it }
        oneOf("mode", "Modo", read = { it.mode }) { mode = it }
        oneOf("baud", "Velocidade", read = { it.baud }) { baud = it }
        whole("timeout", "Espera (ms)", read = { it.timeout }) { timeout = it }
        switch("echo", "Devolver o que chega", read = { it.echo }) { echo = it }
        whole("rxd", "Pino RX", pins, read = { it.rxd }) { rxd = it }
        whole("txd", "Pino TX", pins, read = { it.txd }) { txd = it }
        switch("override_console_serial_port", "Tomar o lugar do console", Danger.CABLE, { it.override_console_serial_port }) { override_console_serial_port = it }
    }
    module(SettingGroup.AUDIO, "audio", { it.audio }) { audio = it }.run {
        switch("codec2_enabled", "Voz ligada", read = { it.codec2_enabled }) { codec2_enabled = it }
        oneOf("bitrate", "Taxa", read = { it.bitrate }) { bitrate = it }
        whole("ptt_pin", "Pino do PTT", pins, read = { it.ptt_pin }) { ptt_pin = it }
        whole("i2s_ws", "Pino I2S WS", pins, read = { it.i2s_ws }) { i2s_ws = it }
        whole("i2s_sd", "Pino I2S SD", pins, read = { it.i2s_sd }) { i2s_sd = it }
        whole("i2s_din", "Pino I2S DIN", pins, read = { it.i2s_din }) { i2s_din = it }
        whole("i2s_sck", "Pino I2S SCK", pins, read = { it.i2s_sck }) { i2s_sck = it }
    }
    module(SettingGroup.DETECTION, "detection_sensor", { it.detection_sensor }) { detection_sensor = it }.run {
        switch("enabled", "Ligado", read = { it.enabled }) { enabled = it }
        words("name", "Nome", 19, read = { it.name }) { name = it }
        whole("monitor_pin", "Pino observado", pins, read = { it.monitor_pin }) { monitor_pin = it }
        oneOf("detection_trigger_type", "Disparo", read = { it.detection_trigger_type }) { detection_trigger_type = it }
        switch("use_pullup", "Usar o pull-up", read = { it.use_pullup }) { use_pullup = it }
        whole("minimum_broadcast_secs", "Intervalo mínimo entre avisos (s)", read = { it.minimum_broadcast_secs }) { minimum_broadcast_secs = it }
        whole("state_broadcast_secs", "Repetir o estado a cada (s, 0 = não)", read = { it.state_broadcast_secs }) { state_broadcast_secs = it }
        switch("send_bell", "Enviar o sinal de chamada junto", read = { it.send_bell }) { send_bell = it }
    }
    module(SettingGroup.PAXCOUNTER, "paxcounter", { it.paxcounter }) { paxcounter = it }.run {
        switch("enabled", "Ligado", read = { it.enabled }) { enabled = it }
        whole("interval", "Intervalo (s)", read = { it.paxcounter_update_interval }) { paxcounter_update_interval = it }
        whole("wifi_threshold", "Sinal mínimo do Wi-Fi (dBm)", -150L..0L, read = { it.wifi_threshold }) { wifi_threshold = it }
        whole("ble_threshold", "Sinal mínimo do Bluetooth (dBm)", -150L..0L, read = { it.ble_threshold }) { ble_threshold = it }
    }
    module(SettingGroup.REMOTE_HARDWARE, "remote_hardware", { it.remote_hardware }) { remote_hardware = it }.run {
        switch("enabled", "Ligado", read = { it.enabled }) { enabled = it }
        switch("allow_undefined_pin_access", "Permitir qualquer pino", read = { it.allow_undefined_pin_access }) { allow_undefined_pin_access = it }
    }
    module(SettingGroup.LIGHTING, "ambient_lighting", { it.ambient_lighting }) { ambient_lighting = it }.run {
        switch("led_state", "Ligada", read = { it.led_state }) { led_state = it }
        whole("current", "Corrente", 0L..31L, read = { it.current }) { current = it }
        whole("red", "Vermelho", 0L..255L, read = { it.red }) { red = it }
        whole("green", "Verde", 0L..255L, read = { it.green }) { green = it }
        whole("blue", "Azul", 0L..255L, read = { it.blue }) { blue = it }
    }
    module(SettingGroup.STATUS, "statusmessage", { it.statusmessage }) { statusmessage = it }.run {
        words("node_status", "Texto", 79, read = { it.node_status }) { node_status = it }
    }
    module(SettingGroup.TRAFFIC, "traffic_management", { it.traffic_management }) { traffic_management = it }.run {
        whole("position_min_interval_secs", "Intervalo mínimo entre posições de um nó (s)", read = { it.position_min_interval_secs }) { position_min_interval_secs = it }
        whole("nodeinfo_direct_response_max_hops", "Responder identificação até (saltos)", 0L..7L, read = { it.nodeinfo_direct_response_max_hops }) { nodeinfo_direct_response_max_hops = it }
        whole("rate_limit_window_secs", "Janela do limite (s)", read = { it.rate_limit_window_secs }) { rate_limit_window_secs = it }
        whole("rate_limit_max_packets", "Pacotes por janela", read = { it.rate_limit_max_packets }) { rate_limit_max_packets = it }
        whole("unknown_packet_threshold", "Limite de pacotes desconhecidos", read = { it.unknown_packet_threshold }) { unknown_packet_threshold = it }
    }
    module(SettingGroup.TAK, "tak", { it.tak }) { tak = it }.run {
        oneOf<Team>("team", "Equipe", read = { it.team }) { team = it }
        oneOf<MemberRole>("role", "Função", read = { it.role }) { role = it }
    }
}
