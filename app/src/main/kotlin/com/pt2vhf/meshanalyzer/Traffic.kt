package com.pt2vhf.meshanalyzer

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshanalyzer.core.CorePayload
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.advertIn
import com.pt2vhf.meshanalyzer.core.corePacketIn
import com.pt2vhf.meshanalyzer.core.facts
import com.pt2vhf.meshanalyzer.core.isCoreRaw
import com.pt2vhf.meshanalyzer.core.nodeId
import com.pt2vhf.meshanalyzer.core.read
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User
import org.meshtastic.proto.Waypoint
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val SHOWN = 500

private enum class Kind(@param:StringRes val label: Int, vararg val ports: PortNum) {
    TEXT(R.string.kind_text, PortNum.TEXT_MESSAGE_APP),
    POSITION(R.string.kind_position, PortNum.POSITION_APP, PortNum.WAYPOINT_APP),
    NODE(R.string.kind_node, PortNum.NODEINFO_APP),
    TELEMETRY(R.string.kind_telemetry, PortNum.TELEMETRY_APP),
    ROUTE(R.string.kind_route, PortNum.TRACEROUTE_APP, PortNum.NEIGHBORINFO_APP, PortNum.ROUTING_APP),
    OTHER(R.string.kind_other),
}

private val Data?.kind: Kind get() = when (corePacketIn(this)?.kind) {
    CorePayload.TEXT, CorePayload.CHANNEL_TEXT -> Kind.TEXT
    CorePayload.ADVERT -> Kind.NODE
    CorePayload.PATH, CorePayload.TRACE -> Kind.ROUTE
    else -> Kind.entries.find { this?.portnum in it.ports } ?: Kind.OTHER
}

private class Traffic(val packets: List<HeardPacket>, val names: Map<Int, NodeFacts>)

/** What the radio hears, as it comes. */
@Composable
fun TrafficScreen(app: AnalyzerApp, onSettings: () -> Unit) {
    val traffic by remember { app.mesh.watch { Traffic(packets(SHOWN), nodes(withErased = true).associateBy { it.num }) } }.collectAsStateWithLifecycle(null)
    var only by rememberSaveable { mutableStateOf<Kind?>(null) }
    var picked by remember { mutableStateOf<HeardPacket?>(null) }
    val time = remember { DateTimeFormatter.ofPattern("dd/MM HH:mm:ss").withZone(ZoneId.systemDefault()) }
    val shown = traffic ?: return
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Heading(stringResource(R.string.traffic), null, onSettings)
        if (shown.packets.isEmpty()) return@Column EmptyMesh(app, R.string.traffic_none)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(only == null, { only = null }, { Text(stringResource(R.string.kind_all)) })
            for (kind in Kind.entries) FilterChip(only == kind, { only = kind }, { Text(stringResource(kind.label)) })
        }
        val wanted = shown.packets.filter { only == null || it.packet.decoded.kind == only }
        LazyColumn(Modifier.fillMaxSize()) {
            items(wanted, key = { it.id }) { heard ->
                PacketRow(heard, shown.names, time) { picked = heard }
                HorizontalDivider()
            }
        }
    }
    picked?.let { PacketDialog(it, shown.names, time) { picked = null } }
}

@Composable
private fun PacketRow(heard: HeardPacket, names: Map<Int, NodeFacts>, time: DateTimeFormatter, onClick: () -> Unit) {
    val packet = heard.packet
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(
            stringResource(R.string.from_to, party(packet.from, names), destination(packet, names)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val summary = if (heard.isBlocked) stringResource(R.string.blocked_text) else LocalContext.current.describe(packet.decoded, names).firstOrNull()
        Text(
            listOfNotNull(LocalContext.current.portText(packet), summary).joinToString(": "),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            listOfNotNull(time.format(Instant.ofEpochMilli(heard.time)), signalText(packet)).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun PacketDialog(heard: HeardPacket, names: Map<Int, NodeFacts>, time: DateTimeFormatter, onDismiss: () -> Unit) {
    val packet = heard.packet
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(LocalContext.current.portText(packet)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (heard.isBlocked) Text(stringResource(R.string.blocked_text)) else for (line in LocalContext.current.describe(packet.decoded, names)) Text(line)
                HorizontalDivider()
                Fact(R.string.fact_time, time.format(Instant.ofEpochMilli(heard.time)))
                Fact(R.string.fact_from, party(packet.from, names) + if (packet.from == 0) "" else " (${nodeId(packet.from)})")
                Fact(R.string.fact_to, destination(packet, names))
                Fact(R.string.fact_signal, signalText(packet))
                val hops = packet.hop_start - packet.hop_limit
                // MeshCore has no limit to tell.
                if (packet.hop_start != 0) Fact(R.string.fact_hops, if (isCoreRaw(packet.decoded)) "$hops" else stringResource(R.string.hops_used, hops, packet.hop_start))
                Fact(R.string.fact_relay, packet.relay_node.takeIf { it != 0 }?.let { relayText(it, names) })
                Fact(R.string.fact_channel, packet.channel.takeIf { packet.decoded != null && !isCoreRaw(packet.decoded) }?.toString())
                Fact(R.string.fact_packet, "%08x".format(packet.id))
                Fact(R.string.fact_size, stringResource(R.string.bytes, (packet.decoded?.payload ?: packet.encrypted)?.size ?: 0))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun destination(packet: MeshPacket, names: Map<Int, NodeFacts>) =
    if (packet.to == EVERYONE) stringResource(R.string.everyone) else party(packet.to, names)

/** A MeshCore packet leaves out who it is from and for, unless it is an advert. */
@Composable
private fun party(num: Int, names: Map<Int, NodeFacts>) = if (num == 0) stringResource(R.string.unknown_party) else names.titleOf(num)

/** Only the last byte of the number travels in the packet, so it may stand for more than one node. */
@Composable
internal fun relayText(byte: Int, names: Map<Int, NodeFacts>): String {
    val known = names.values.filter { it.num and 0xff == byte }
    return when (known.size) {
        0 -> stringResource(R.string.relay_unknown, byte)
        1 -> stringResource(R.string.relay_likely, known.single().title)
        else -> stringResource(R.string.relay_several, known.take(3).joinToString { it.title })
    }
}

@Composable
internal fun signalText(packet: MeshPacket): String? {
    val rssi = packet.rx_rssi ?: 0
    return when {
        packet.via_mqtt || packet.transport_mechanism == MeshPacket.TransportMechanism.TRANSPORT_MQTT -> stringResource(R.string.by_mqtt)
        rssi == 0 -> null
        else -> stringResource(R.string.history_signal, rssi, packet.rx_snr)
    }
}

private fun Context.portText(packet: MeshPacket): String = when (packet.decoded?.portnum) {
    null -> getString(R.string.port_encrypted)
    PortNum.TEXT_MESSAGE_APP -> getString(R.string.port_text)
    PortNum.POSITION_APP -> getString(R.string.port_position)
    PortNum.NODEINFO_APP -> getString(R.string.port_node)
    PortNum.TELEMETRY_APP -> getString(R.string.port_telemetry)
    PortNum.TRACEROUTE_APP -> getString(R.string.port_traceroute)
    PortNum.NEIGHBORINFO_APP -> getString(R.string.port_neighbors)
    PortNum.ROUTING_APP -> getString(R.string.port_routing)
    PortNum.WAYPOINT_APP -> getString(R.string.port_waypoint)
    else -> if (isCoreRaw(packet.decoded)) getString(R.string.port_mesh_core, corePacketIn(packet.decoded)?.kind?.label ?: "?")
    else packet.decoded!!.portnum.name.removeSuffix("_APP")
}

/** What was just heard, in a line. [unplaced] is how many packets came from nodes that are not on the map, when this is one of them. */
fun Context.seenText(packet: MeshPacket, names: Map<Int, NodeFacts>, unplaced: Int?): String {
    val to = if (packet.to == EVERYONE) getString(R.string.everyone) else if (packet.to == 0) getString(R.string.unknown_party) else names.titleOf(packet.to)
    val text = getString(R.string.traffic_seen, portText(packet), names.titleOf(packet.from), to)
    return if (unplaced == null) text else getString(R.string.traffic_unplaced, text, unplaced)
}

/** What [data] says, one fact to a line and the main one first. */
internal fun Context.describe(data: Data?, names: Map<Int, NodeFacts>): List<String> {
    val payload = data?.payload ?: return emptyList()
    fun String.unless(empty: Boolean) = takeIf { !empty }
    return when (data.portnum) {
        PortNum.TEXT_MESSAGE_APP -> listOf(payload.utf8())

        PortNum.POSITION_APP -> payload.read(Position.ADAPTER::decode)?.run {
            val lat = latitude_i
            val lon = longitude_i
            listOfNotNull(
                if (lat == null || lon == null) null else "%.5f, %.5f".format(Locale.ROOT, lat / 1e7, lon / 1e7),
                altitude?.let { getString(R.string.said_altitude, it) },
                getString(R.string.said_satellites, sats_in_view).unless(sats_in_view == 0),
            )
        }

        PortNum.NODEINFO_APP -> payload.read(User.ADAPTER::decode)?.run {
            listOf("$long_name ($short_name)", hw_model.name.replace('_', ' '), role.name)
        }

        PortNum.TELEMETRY_APP -> payload.read(Telemetry.ADAPTER::decode)?.run {
            listOfNotNull(
                device_metrics?.battery_level?.let { if (it > 100) getString(R.string.powered) else getString(R.string.said_battery, it) },
                device_metrics?.voltage?.let { getString(R.string.volts, it) },
                device_metrics?.channel_utilization?.let { getString(R.string.said_channel_use, it) },
                device_metrics?.air_util_tx?.let { getString(R.string.said_air_use, it) },
                environment_metrics?.temperature?.let { getString(R.string.said_temperature, it) },
                environment_metrics?.relative_humidity?.let { getString(R.string.said_humidity, it) },
                environment_metrics?.barometric_pressure?.let { getString(R.string.said_pressure, it) },
            )
        }

        PortNum.TRACEROUTE_APP -> payload.read(RouteDiscovery.ADAPTER::decode)?.run {
            fun way(nodes: List<Int>) = nodes.joinToString(", ") { if (it == EVERYONE) "?" else names.titleOf(it) }
            listOfNotNull(
                getString(if (data.request_id == 0) R.string.said_route_asked else R.string.said_route_answered),
                getString(R.string.said_through, way(route)).unless(route.isEmpty()),
                getString(R.string.said_back_through, way(route_back)).unless(route_back.isEmpty()),
            )
        }

        PortNum.NEIGHBORINFO_APP -> payload.read(NeighborInfo.ADAPTER::decode)?.neighbors?.map {
            getString(R.string.said_neighbor, names.titleOf(it.node_id), it.snr)
        }

        PortNum.ROUTING_APP -> payload.read(Routing.ADAPTER::decode)?.run {
            val error = error_reason ?: Routing.Error.NONE
            listOf(if (error == Routing.Error.NONE) getString(R.string.said_received) else getString(R.string.said_failed, error.name))
        }

        PortNum.WAYPOINT_APP -> payload.read(Waypoint.ADAPTER::decode)?.run { listOf(name, description).filter { it.isNotEmpty() } }

        PortNum.PRIVATE_APP -> corePacketIn(data)?.let { packet ->
            val advert = if (packet.kind == CorePayload.ADVERT) advertIn(packet.payload)?.facts() else null
            listOfNotNull(
                advert?.let { listOfNotNull(it.longName, it.hardware).joinToString(", ") },
                advert?.lat?.let { "%.5f, %.5f".format(Locale.ROOT, it, advert.lon) },
                getString(R.string.said_through, packet.path.hashes.joinToString(", ") { it.hex() }).unless(!packet.isFlood || packet.path.hashes.isEmpty()),
            )
        }

        else -> null
    }.orEmpty()
}
