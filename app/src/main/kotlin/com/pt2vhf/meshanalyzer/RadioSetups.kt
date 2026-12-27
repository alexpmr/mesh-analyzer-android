package com.pt2vhf.meshanalyzer

import com.pt2vhf.meshanalyzer.core.RadioSetup
import com.pt2vhf.meshanalyzer.core.SettingGroup
import java.io.IOException
import org.meshtastic.proto.AdminMessage.ConfigType
import org.meshtastic.proto.AdminMessage.ModuleConfigType
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Config
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ChannelIndex
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.RadioClient

private const val CHANNELS = 8
private const val KEY_BYTES = 32

private val configs = mapOf(
    SettingGroup.DEVICE to ConfigType.DEVICE_CONFIG,
    SettingGroup.POSITION to ConfigType.POSITION_CONFIG,
    SettingGroup.POWER to ConfigType.POWER_CONFIG,
    SettingGroup.DISPLAY to ConfigType.DISPLAY_CONFIG,
    SettingGroup.SECURITY to ConfigType.SECURITY_CONFIG,
    SettingGroup.LORA to ConfigType.LORA_CONFIG,
    SettingGroup.NETWORK to ConfigType.NETWORK_CONFIG,
    SettingGroup.BLUETOOTH to ConfigType.BLUETOOTH_CONFIG,
)

private val modules = mapOf(
    SettingGroup.MQTT to ModuleConfigType.MQTT_CONFIG,
    SettingGroup.TELEMETRY to ModuleConfigType.TELEMETRY_CONFIG,
    SettingGroup.NEIGHBORS to ModuleConfigType.NEIGHBORINFO_CONFIG,
    SettingGroup.STORE_FORWARD to ModuleConfigType.STOREFORWARD_CONFIG,
    SettingGroup.RANGE_TEST to ModuleConfigType.RANGETEST_CONFIG,
    SettingGroup.NOTIFICATION to ModuleConfigType.EXTNOTIF_CONFIG,
    SettingGroup.CANNED to ModuleConfigType.CANNEDMSG_CONFIG,
    SettingGroup.SERIAL to ModuleConfigType.SERIAL_CONFIG,
    SettingGroup.AUDIO to ModuleConfigType.AUDIO_CONFIG,
    SettingGroup.DETECTION to ModuleConfigType.DETECTIONSENSOR_CONFIG,
    SettingGroup.PAXCOUNTER to ModuleConfigType.PAXCOUNTER_CONFIG,
    SettingGroup.REMOTE_HARDWARE to ModuleConfigType.REMOTEHARDWARE_CONFIG,
    SettingGroup.LIGHTING to ModuleConfigType.AMBIENTLIGHTING_CONFIG,
    SettingGroup.STATUS to ModuleConfigType.STATUSMESSAGE_CONFIG,
    SettingGroup.TRAFFIC to ModuleConfigType.TRAFFICMANAGEMENT_CONFIG,
    SettingGroup.TAK to ModuleConfigType.TAK_CONFIG,
)

/** The section of [group] alone, as the radio takes it; null when this radio does not have it. */
internal fun LocalConfig.section(group: SettingGroup): Config? = when (group) {
    SettingGroup.DEVICE -> device?.let { Config.Builder().device(it) }
    SettingGroup.POSITION -> position?.let { Config.Builder().position(it) }
    SettingGroup.POWER -> power?.let { Config.Builder().power(it) }
    SettingGroup.DISPLAY -> display?.let { Config.Builder().display(it) }
    SettingGroup.SECURITY -> security?.let { Config.Builder().security(it) }
    SettingGroup.LORA -> lora?.let { Config.Builder().lora(it) }
    SettingGroup.NETWORK -> network?.let { Config.Builder().network(it) }
    SettingGroup.BLUETOOTH -> bluetooth?.let { Config.Builder().bluetooth(it) }
    else -> null
}?.build()

internal fun LocalModuleConfig.section(group: SettingGroup): ModuleConfig? = when (group) {
    SettingGroup.MQTT -> mqtt?.let { ModuleConfig.Builder().mqtt(it) }
    SettingGroup.TELEMETRY -> telemetry?.let { ModuleConfig.Builder().telemetry(it) }
    SettingGroup.NEIGHBORS -> neighbor_info?.let { ModuleConfig.Builder().neighbor_info(it) }
    SettingGroup.STORE_FORWARD -> store_forward?.let { ModuleConfig.Builder().store_forward(it) }
    SettingGroup.RANGE_TEST -> range_test?.let { ModuleConfig.Builder().range_test(it) }
    SettingGroup.NOTIFICATION -> external_notification?.let { ModuleConfig.Builder().external_notification(it) }
    SettingGroup.CANNED -> canned_message?.let { ModuleConfig.Builder().canned_message(it) }
    SettingGroup.SERIAL -> serial?.let { ModuleConfig.Builder().serial(it) }
    SettingGroup.AUDIO -> audio?.let { ModuleConfig.Builder().audio(it) }
    SettingGroup.DETECTION -> detection_sensor?.let { ModuleConfig.Builder().detection_sensor(it) }
    SettingGroup.PAXCOUNTER -> paxcounter?.let { ModuleConfig.Builder().paxcounter(it) }
    SettingGroup.REMOTE_HARDWARE -> remote_hardware?.let { ModuleConfig.Builder().remote_hardware(it) }
    SettingGroup.LIGHTING -> ambient_lighting?.let { ModuleConfig.Builder().ambient_lighting(it) }
    SettingGroup.STATUS -> statusmessage?.let { ModuleConfig.Builder().statusmessage(it) }
    SettingGroup.TRAFFIC -> traffic_management?.let { ModuleConfig.Builder().traffic_management(it) }
    SettingGroup.TAK -> tak?.let { ModuleConfig.Builder().tak(it) }
    else -> null
}?.build()

/** This with the sections in [read] in the place of the ones it had. */
internal fun LocalConfig.join(read: Config): LocalConfig = newBuilder().apply {
    read.device?.let { device = it }
    read.position?.let { position = it }
    read.power?.let { power = it }
    read.network?.let { network = it }
    read.display?.let { display = it }
    read.lora?.let { lora = it }
    read.bluetooth?.let { bluetooth = it }
    read.security?.let { security = it }
}.build()

internal fun LocalModuleConfig.join(read: ModuleConfig): LocalModuleConfig = newBuilder().apply {
    read.mqtt?.let { mqtt = it }
    read.serial?.let { serial = it }
    read.external_notification?.let { external_notification = it }
    read.store_forward?.let { store_forward = it }
    read.range_test?.let { range_test = it }
    read.telemetry?.let { telemetry = it }
    read.canned_message?.let { canned_message = it }
    read.audio?.let { audio = it }
    read.remote_hardware?.let { remote_hardware = it }
    read.neighbor_info?.let { neighbor_info = it }
    read.ambient_lighting?.let { ambient_lighting = it }
    read.detection_sensor?.let { detection_sensor = it }
    read.paxcounter?.let { paxcounter = it }
    read.statusmessage?.let { statusmessage = it }
    read.traffic_management?.let { traffic_management = it }
    read.tak?.let { tak = it }
}.build()

private fun <T> AdminResult<T>.orThrow(what: String): T = (this as? AdminResult.Success)?.value ?: throw IOException("$what: ${this::class.simpleName}")

/** Reads [groups] over [known]. What the radio did not send when it connected is not asked, as it would never answer. */
internal suspend fun RadioClient.readSetup(known: RadioSetup?, groups: Set<SettingGroup>, onStep: (Float) -> Unit): RadioSetup = talk {
    val bundle = configBundle.value ?: throw IOException("Not connected")
    var config = known?.config ?: bundle.configs.fold(LocalConfig.Builder().build()) { all, each -> all.join(each) }
    var module = known?.modules ?: bundle.moduleConfigs.fold(LocalModuleConfig.Builder().build()) { all, each -> all.join(each) }
    var channels = known?.channels
    var owner = known?.owner
    val wanted = groups.filter { group ->
        when (group) {
            in configs -> config.section(group) != null
            in modules -> module.section(group) != null
            else -> true
        }
    }
    val steps = wanted.size + if (SettingGroup.CHANNELS in wanted) CHANNELS - 1 else 0
    var done = 0
    fun step() = onStep(++done / steps.toFloat())
    for (group in wanted) {
        when (group) {
            SettingGroup.OWNER -> owner = admin.getOwner().orThrow("Owner").also { step() }
            SettingGroup.CHANNELS -> channels = List(CHANNELS) { index ->
                // A slot never used may come without its number.
                admin.getChannel(ChannelIndex(index)).orThrow("Channel").newBuilder().index(index).build().also { step() }
            }
            in configs -> config = config.join(admin.getConfig(configs.getValue(group)).orThrow(group.name)).also { step() }
            else -> module = module.join(admin.getModuleConfig(modules.getValue(group)).orThrow(group.name)).also { step() }
        }
    }
    RadioSetup(owner ?: throw IOException("No owner"), config, module, channels ?: throw IOException("No channels"))
}

/** Writes [groups] in one go. What may cut the connection goes last. */
internal suspend fun RadioClient.writeSetup(setup: RadioSetup, groups: Set<SettingGroup>, before: List<Channel>?): Boolean = talk {
    // Given an empty key, the radio makes another, and would no longer be who the others know.
    if (SettingGroup.SECURITY in groups && setup.config.security?.private_key?.size != KEY_BYTES) throw IOException("The radio did not tell its key")
    admin.editSettings {
        for (group in modules.keys) if (group in groups) setup.modules.section(group)?.let { setModuleConfig(it) }
        if (SettingGroup.OWNER in groups) setup.owner?.let { setOwner(it) }
        if (SettingGroup.CHANNELS in groups) for (channel in setup.channels) if (before?.getOrNull(channel.index) != channel) setChannel(channel)
        for (group in configs.keys) if (group in groups) setup.config.section(group)?.let { setConfig(it) }
    } is AdminResult.Success
}

private inline fun <T> talk(block: () -> T): T = try {
    block()
} catch (e: MeshtasticException) {
    throw IOException("The radio went away", e)
} catch (e: IllegalStateException) {
    // Also what the coroutines are cancelled with, which has to go on.
    if (e is kotlinx.coroutines.CancellationException) throw e
    throw IOException("The radio was busy", e)
}
