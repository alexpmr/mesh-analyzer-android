package com.pt2vhf.meshanalyzer

import android.content.Intent
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.Check
import com.pt2vhf.meshanalyzer.core.Trouble
import com.pt2vhf.meshanalyzer.core.nodeId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val PRIVACY_URL = "https://www.pt2vhf.com/privacidade-meshanalyzer"
private val keptDays = listOf(1, 7, 30, 90, 180, 365, 730, 1825, 0)
private val keptPackets = listOf(20_000, 50_000, 100_000, 500_000)

internal enum class Page(@param:StringRes val label: Int, @param:StringRes val about: Int) {
    CONNECTIONS(R.string.page_connections, R.string.page_connections_about),
    DEVICE(R.string.page_device, R.string.page_device_about),
    MAP(R.string.map, R.string.page_map_about),
    MAPPING(R.string.page_mapping, R.string.page_mapping_about),
    NODES(R.string.nodes, R.string.page_nodes_about),
    MESSAGES(R.string.messages, R.string.page_messages_about),
    NOTICES(R.string.page_notices, R.string.page_notices_about),
    KEPT(R.string.page_kept, R.string.page_kept_about),
    BACKUP(R.string.page_backup, R.string.page_backup_about),
    SYSTEM(R.string.page_system, R.string.page_system_about),
}

/** What the page about the radios needs from the main screen. */
class RadioChoices(
    /** Those already used, to which the app connects by itself. */
    val known: List<Radio>,
    val chosen: Radio?,
    /** The one connected now, which no search finds. */
    val connected: Radio?,
    /** Whether Android already lets the app search. */
    val canSearch: Boolean,
    val canForget: (Radio) -> Boolean,
    val onUse: (Radio) -> Unit,
    val onForget: (Radio) -> Unit,
    /** Asks for what is missing to search. */
    val onAllow: () -> Unit,
)

@Composable
internal fun SettingsScreen(
    app: AnalyzerApp,
    camera: MapCamera,
    radios: RadioChoices,
    setShare: (Boolean) -> Unit,
    latest: Latest?,
    start: Page?,
    onDismiss: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(start) }
    // It starts as soon as the settings open, so that the radios are there when their page is.
    var round by rememberSaveable { mutableIntStateOf(0) }
    val search = rememberRadioSearch(radios.known.map { it.address }.toSet(), radios.canSearch && (page == null || page == Page.CONNECTIONS), round)
    val goBack = { if (page == null) onDismiss() else page = null }
    Dialog(goBack, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = goBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                    Text(stringResource(page?.label ?: R.string.settings), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
                }
                // Each page begins at its top.
                key(page) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when (page) {
                            null -> for (each in Page.entries) {
                                Column(Modifier.fillMaxWidth().clickable { page = each }.padding(vertical = 10.dp)) {
                                    Text(stringResource(each.label), style = MaterialTheme.typography.titleMedium)
                                    Small(each.about)
                                }
                                HorizontalDivider()
                            }
                            Page.CONNECTIONS -> ConnectionsPage(app, radios, search) { round++ }
                            Page.DEVICE -> DevicePage(app, RecorderService.device)
                            Page.MAP -> MapPage(app, camera)
                            Page.MAPPING -> MappingPage(app, camera, setShare)
                            Page.NODES -> NodesPage(app)
                            Page.MESSAGES -> MessagesPage(app)
                            Page.NOTICES -> NoticesPage(app)
                            Page.KEPT -> KeptPage(app)
                            Page.BACKUP -> BackupPage(app)
                            Page.SYSTEM -> SystemPage(app, latest)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Small(@StringRes text: Int) = Small(stringResource(text))

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)

@Composable
private fun ConnectionsPage(app: AnalyzerApp, choices: RadioChoices, search: RadioSearch, onSearch: () -> Unit) {
    Section(R.string.radios)
    val known = choices.known.associateBy { it.address }
    val connected = choices.connected
    // Only those that are on: one that is just remembered is not.
    val active = listOfNotNull(connected?.let { FoundRadio(it, if (it.isUsb) Link.CABLE else Link.IN_USE) }) +
        search.radios.filter { it.link != Link.PAIRED && it.radio.address != connected?.address }
    if (choices.canSearch) Small(searchText(search)) else Text(stringResource(R.string.search_not_allowed))
    if (choices.canSearch && active.isEmpty()) Text(stringResource(R.string.no_radios))
    if (search.unknown.isNotEmpty()) Small(stringResource(R.string.usb_unknown, search.unknown.joinToString()))
    for ((found, link) in active) {
        val radio = found.copy(name = found.name ?: known[found.address]?.name)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val picked = radio.address == choices.chosen?.address
            Row(
                Modifier.weight(1f).selectable(picked, role = Role.RadioButton) { choices.onUse(radio) }.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = picked, onClick = null)
                Column {
                    Text(radio.name ?: stringResource(R.string.unnamed_radio))
                    Text(radio.address, style = MaterialTheme.typography.bodySmall)
                    Small(if (radio.address == connected?.address) R.string.radio_ours else link.label)
                    if (radio.isMeshCore) Small(R.string.radio_mesh_core)
                }
            }
            if (radio.address in known) TextButton(onClick = { choices.onForget(radio) }, enabled = choices.canForget(radio)) { Text(stringResource(R.string.forget)) }
        }
    }
    OutlinedButton(onClick = if (choices.canSearch) onSearch else choices.onAllow) { Text(stringResource(R.string.search_radio)) }
    Small(R.string.scan_missing)
    Small(R.string.auto_connect_text)
    HorizontalDivider()
    val context = LocalContext.current
    val coverageOnly by app.settings.coverageOnly.on.collectAsStateWithLifecycle()
    SwitchRow(stringResource(R.string.coverage_only), coverageOnly) {
        app.settings.coverageOnly.set(it)
        // It talks to the radio in another way, so it connects again.
        if (RecorderService.state.value.running) RecorderService.start(context)
    }
    Small(R.string.coverage_only_text)
}

@Composable
private fun MapPage(app: AnalyzerApp, camera: MapCamera) {
    Section(R.string.layers)
    LayerOptions(app.settings, camera.mesh?.counts ?: MapCounts())
    HorizontalDivider()
    LinkOptions(app.settings)
    HorizontalDivider()
    Section(R.string.map)
    OptionRow(R.string.heading_up, app.settings.headingUp)
    OptionRow(R.string.color_blind, app.settings.colorBlind)
    HorizontalDivider()
    OfflineOptions(app, camera)
}

@Composable
private fun OfflineOptions(app: AnalyzerApp, camera: MapCamera) {
    val view by camera.view.collectAsStateWithLifecycle()
    val offline by app.offlineMaps.state.collectAsStateWithLifecycle()
    val theme by app.settings.mapTheme.value.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { app.offlineMaps.refresh() }
    Section(R.string.offline_title)
    Small(R.string.offline_text)
    OfflineText(offline)
    if (offline.busy) {
        OutlinedButton(onClick = app.offlineMaps::cancel) { Text(stringResource(R.string.cancel)) }
        return
    }
    OutlinedButton(
        onClick = {
            // One that follows the phone may need either.
            val styles = if (theme == MapTheme.AUTO) listOf(false, true) else listOf(theme == MapTheme.DARK)
            view?.let { (area, _) -> app.offlineMaps.download(area, styles.map(::mapStyle)) }
        },
        enabled = view != null,
    ) { Text(stringResource(R.string.offline_download)) }
    if (offline.regions > 0) TextButton(onClick = { app.offlineMaps.deleteAll() }) { Text(stringResource(R.string.offline_delete)) }
}

@Composable
private fun OfflineText(offline: OfflineState) {
    when (offline.download) {
        Download.NONE -> null
        Download.STARTING -> stringResource(R.string.offline_starting)
        Download.RUNNING -> stringResource(R.string.offline_progress, offline.percent)
        Download.WAITING -> stringResource(R.string.offline_waiting)
        Download.TOO_BIG -> stringResource(R.string.offline_too_big)
        Download.FAILED -> stringResource(R.string.offline_failed)
    }?.let { Text(it) }
    if (offline.regions > 0) {
        val date = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.systemDefault())
        val size = Formatter.formatShortFileSize(LocalContext.current, offline.bytes)
        val oldest = date.format(Instant.ofEpochMilli(offline.oldestMillis))
        Text(pluralStringResource(R.plurals.offline_saved, offline.regions, offline.regions, size, oldest))
    }
}

@Composable
private fun MappingPage(app: AnalyzerApp, camera: MapCamera, setShare: (Boolean) -> Unit) {
    val links = LocalUriHandler.current
    val share by app.settings.share.collectAsStateWithLifecycle()
    Section(R.string.active_mode)
    AskedOption(R.string.active_switch, app.settings.active, R.string.active_notice_title, R.string.active_notice_text)
    Small(R.string.active_text)
    HorizontalDivider()
    val beacon by app.settings.beacon.on.collectAsStateWithLifecycle()
    val minutes by app.settings.beaconMinutes.value.collectAsStateWithLifecycle()
    Section(R.string.beacon)
    AskedOption(R.string.beacon_switch, app.settings.beacon, R.string.beacon_notice_title, R.string.beacon_notice_text)
    if (beacon) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (each in listOf(5, 10, 15, 30, 60)) FilterChip(minutes == each, { app.settings.beaconMinutes.set(each) }, { Text(stringResource(R.string.minutes, each)) })
    }
    Small(R.string.beacon_text)
    HorizontalDivider()
    Section(R.string.public_map)
    SwitchRow(stringResource(R.string.share), share, setShare)
    Small(R.string.share_off)
    if (share) {
        OptionRow(R.string.share_heard, app.settings.shareHeard)
        Small(R.string.share_heard_text)
    }
    TextButton(onClick = { links.openUri(PRIVACY_URL) }) { Text(stringResource(R.string.privacy)) }
    HorizontalDivider()
    PrivateAreas(app, camera)
    HorizontalDivider()
    Section(R.string.while_mapping)
    OptionRow(R.string.sound_heard, app.settings.soundHeard)
    OptionRow(R.string.sound_lost, app.settings.soundLost)
    Small(R.string.sound_text)
}

@Composable
private fun NodesPage(app: AnalyzerApp) {
    val fillIn by app.settings.fillIn.on.collectAsStateWithLifecycle()
    val with by app.settings.fillInWith.value.collectAsStateWithLifecycle()
    Section(R.string.fill_in_title)
    AskedOption(R.string.fill_in, app.settings.fillIn, R.string.checks_notice_title, R.string.checks_notice_text)
    Small(R.string.fill_in_text)
    if (fillIn) {
        for ((check, label) in listOf(
            Check.NODE to R.string.ask_node,
            Check.POSITION to R.string.ask_position,
            Check.TELEMETRY to R.string.ask_telemetry,
            Check.ROUTE to R.string.ask_route,
        )) {
            SwitchRow(stringResource(label), check in with) { app.settings.fillInWith.set(if (it) with + check else with - check) }
        }
    }
    HorizontalDivider()
    Section(R.string.presence)
    AskedOption(R.string.check_presence, app.settings.checkPresence, R.string.checks_notice_title, R.string.checks_notice_text)
    Small(R.string.check_presence_text)
    HorizontalDivider()
    Section(R.string.columns)
    ColumnOptions(app.settings)
}

@Composable
private fun MessagesPage(app: AnalyzerApp) {
    val on by app.settings.keepUndelivered.on.collectAsStateWithLifecycle()
    SwitchRow(stringResource(R.string.keep_undelivered), on) {
        app.settings.keepUndelivered.set(it)
        app.mesh.keepsUndelivered = it
    }
    Small(R.string.keep_undelivered_text)
    HorizontalDivider()
    AskedOption(R.string.auto_reply, app.settings.autoReply, R.string.checks_notice_title, R.string.auto_reply_notice)
    Small(R.string.auto_reply_text)
    HorizontalDivider()
    val blocked by remember { app.mesh.watch { blocked() } }.collectAsStateWithLifecycle(emptyMap())
    Section(R.string.blocked_title)
    if (blocked.isEmpty()) Small(R.string.blocked_none)
    for ((num, name) in blocked) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(listOfNotNull(name, nodeId(num)).joinToString(" · "), Modifier.weight(1f))
        TextButton(onClick = { RecorderService.setBlocked(app, num, false) }) { Text(stringResource(R.string.unblock)) }
    }
    HorizontalDivider()
    var reading by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { reading = true }) { Text(stringResource(R.string.rules)) }
    if (reading) RulesDialog(onAccept = null) { reading = false }
}

@Composable
private fun NoticesPage(app: AnalyzerApp) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose { }
    }
    if (!allowed) Text(stringResource(R.string.notices_blocked), color = MaterialTheme.colorScheme.error)
    Section(R.string.notice_network)
    for ((trouble, option) in app.settings.alerts) {
        OptionRow(
            when (trouble) {
                Trouble.SILENT -> R.string.alert_silent_option
                Trouble.BATTERY -> R.string.alert_battery_option
                Trouble.BUSY -> R.string.alert_busy_option
            },
            option,
        )
    }
    Small(R.string.alerts_text)
    HorizontalDivider()
    Section(R.string.messages)
    OptionRow(R.string.alert_mention, app.settings.alertMention)
    OptionRow(R.string.sound_private, app.settings.soundPrivate)
    OptionRow(R.string.sound_channel, app.settings.soundChannel)
    Small(R.string.sound_messages_text)
    OutlinedButton(onClick = {
        context.startActivity(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName))
    }) { Text(stringResource(R.string.notices_open)) }
}

private val Kept.label
    @StringRes get() = when (this) {
        Kept.NODES -> R.string.nodes
        Kept.PACKETS -> R.string.kept_packets
        Kept.MESSAGES -> R.string.messages
        Kept.ROUTES -> R.string.kept_routes
        Kept.LINKS -> R.string.links
        Kept.MARKS -> R.string.kept_marks
    }

private class Erasure(@param:StringRes val title: Int, val text: String, val run: () -> Unit)

@Composable
private fun KeptPage(app: AnalyzerApp) {
    val scope = rememberCoroutineScope()
    val version by app.mesh.version.collectAsStateWithLifecycle()
    val stored by produceState<Pair<Map<Kept, Long>, Long>?>(null, version) {
        value = withContext(Dispatchers.IO) { app.mesh.counts() to app.mesh.size() }
    }
    var erasing by remember { mutableStateOf<Erasure?>(null) }
    fun erase(@StringRes title: Int, text: String, what: () -> Unit) {
        erasing = Erasure(title, text) {
            scope.launch(Dispatchers.IO) {
                what()
                app.mesh.shrink()
            }
        }
    }
    stored?.let { (_, bytes) -> Text(stringResource(R.string.kept_size, Formatter.formatShortFileSize(LocalContext.current, bytes))) }
    Small(R.string.kept_text)
    for (kept in Kept.entries) {
        val choice = app.settings.keptDays.getValue(kept)
        val days by choice.value.collectAsStateWithLifecycle()
        val name = stringResource(kept.label)
        val count = stored?.first?.get(kept) ?: 0
        HorizontalDivider()
        Text(stringResource(R.string.with_count, name, count))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Picker(keptDays, days, { daysText(it) }, choice::set) }
            val text = stringResource(R.string.erase_kind_text, name)
            TextButton(onClick = { erase(R.string.erase_kind, text) { app.mesh.clear(kept, null) } }, enabled = count > 0) { Text(stringResource(R.string.erase_kind)) }
        }
        if (kept == Kept.PACKETS) {
            val most by app.settings.keptPackets.value.collectAsStateWithLifecycle()
            Picker(keptPackets, most, { stringResource(R.string.kept_most, it) }) {
                app.settings.keptPackets.set(it)
                app.mesh.keptPackets = it
            }
        }
    }
    HorizontalDivider()
    val now = stringResource(R.string.clean_now_text)
    OutlinedButton(onClick = { erase(R.string.clean_now, now) { app.dropOld() } }) { Text(stringResource(R.string.clean_now)) }
    val all = stringResource(R.string.erase_network_text)
    OutlinedButton(onClick = {
        erase(R.string.erase_network, all) {
            app.mesh.clear()
            RecorderService.questions.clear()
        }
    }) { Text(stringResource(R.string.erase_network)) }
    erasing?.let { erasure ->
        AlertDialog(
            onDismissRequest = { erasing = null },
            title = { Text(stringResource(erasure.title)) },
            text = { Text(erasure.text) },
            confirmButton = {
                TextButton(onClick = {
                    erasing = null
                    erasure.run()
                }) { Text(stringResource(R.string.erase)) }
            },
            dismissButton = { TextButton(onClick = { erasing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun daysText(days: Int) = when {
    days == 0 -> stringResource(R.string.kept_for_ever)
    days % 365 == 0 -> pluralStringResource(R.plurals.kept_years, days / 365, days / 365)
    else -> pluralStringResource(R.plurals.kept_days, days, days)
}

/** A button with what is chosen, that opens the others. */
@Composable
private fun Picker(options: List<Int>, chosen: Int, text: @Composable (Int) -> String, onPick: (Int) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text(text(chosen) + " ▾") }
    DropdownMenu(open, { open = false }) {
        for (each in options) {
            DropdownMenuItem({ Text(text(each)) }, {
                open = false
                onPick(each)
            })
        }
    }
}

@Composable
private fun SystemPage(app: AnalyzerApp, latest: Latest?) {
    val theme by app.settings.mapTheme.value.collectAsStateWithLifecycle()
    Section(R.string.map_theme)
    for ((each, label) in listOf(MapTheme.AUTO to R.string.theme_auto, MapTheme.LIGHT to R.string.theme_light, MapTheme.DARK to R.string.theme_dark)) {
        Row(
            Modifier.fillMaxWidth().selectable(theme == each, role = Role.RadioButton) { app.settings.mapTheme.set(each) }.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = theme == each, onClick = null)
            Text(stringResource(label))
        }
    }
    HorizontalDivider()
    OptionRow(R.string.screen_on, app.settings.screenOn)
    HorizontalDivider()
    Section(R.string.app_version)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), Modifier.alignByBaseline(), style = MaterialTheme.typography.bodySmall)
        Text("(${BuildConfig.BUILT_ON})", Modifier.alignByBaseline(), fontSize = 9.sp)
    }
    Text(
        when {
            latest == null -> stringResource(R.string.update_unknown)
            latest.newer == null -> stringResource(R.string.update_none)
            else -> stringResource(R.string.update_available, latest.newer)
        },
        style = MaterialTheme.typography.bodySmall,
    )
    Text(stringResource(R.string.trademark), style = MaterialTheme.typography.labelSmall)
}

/** Turns on only after the person accepts that the radio will transmit. */
@Composable
private fun AskedOption(@StringRes label: Int, option: Option, @StringRes title: Int, @StringRes text: Int) {
    val on by option.on.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf(false) }
    SwitchRow(stringResource(label), on) { if (it) asking = true else option.set(false) }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(text), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                option.set(true)
            }) { Text(stringResource(R.string.active_accept)) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.not_now)) } },
    )
}

@Composable
private fun OptionRow(@StringRes label: Int, option: Option) {
    val on by option.on.collectAsStateWithLifecycle()
    SwitchRow(stringResource(label), on, option::set)
}

@Composable
fun SwitchRow(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(label, Modifier.weight(1f))
    Switch(checked = on, onCheckedChange = null)
}

@Composable
fun Section(@StringRes title: Int) = Text(
    stringResource(title),
    color = MaterialTheme.colorScheme.primary,
    style = MaterialTheme.typography.titleSmall,
)
