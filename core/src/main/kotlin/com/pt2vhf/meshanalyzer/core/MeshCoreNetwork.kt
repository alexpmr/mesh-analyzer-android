package com.pt2vhf.meshanalyzer.core

import kotlin.math.roundToInt
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.EnvironmentMetrics
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.meshtastic.proto.Telemetry

// What a MeshCore radio hears, put in the same terms as what a Meshtastic one does, so that the map, the messages and the
// rest of the app need not know which of the two it is.

private const val CORE = "MeshCore"

/** What a node is called of which only the name is known, as in a channel. */
private const val NAME_ONLY = "MeshCore (canal)"

/** Meshtastic packets start with at most so many hops left, and the app only looks at how many were used. */
private const val MAX_HOPS = 7

/** Older than this, what a room says of when something was written is not believed. */
private const val OLD_POST_MS = 30 * 24 * 60 * 60_000L

private val rawMark = "$CORE:".encodeUtf8()

/** Whether the node is of a MeshCore network, which does not talk with a Meshtastic one. */
val NodeFacts.isMeshCore get() = hardware?.startsWith(CORE) == true

/** Whether someone reads what is written to the MeshCore node. */
val NodeFacts.isCompanion get() = hardware == CoreKind.COMPANION.hardware

/** Whether it is a room, which passes to those in it what each one writes to it. */
val NodeFacts.isRoom get() = hardware == CoreKind.ROOM.hardware

/** Whether it takes orders from who has its password. */
val NodeFacts.takesOrders get() = isRoom || hardware == CoreKind.REPEATER.hardware

/** What the radio [own] can ask [node]. The two kinds of network do not hear each other. */
fun asksFor(own: NodeFacts?, node: NodeFacts?): List<Ask> = when {
    own?.isMeshCore != true -> if (node?.isMeshCore == true) emptyList() else Ask.entries
    // The rest a MeshCore node only tells when it wants to.
    node?.isMeshCore == true && node.hardware != NAME_ONLY -> listOf(Ask.PING, Ask.ROUTE, Ask.TELEMETRY)
    else -> emptyList()
}

/** Whether the radio [own] can write to [node] in private. */
fun canWrite(own: NodeFacts?, node: NodeFacts?) = if (own?.isMeshCore == true) node?.isCompanion == true || node?.isRoom == true else node?.isMeshCore != true

private const val CORE_PRESET = "MESHCORE_"

/** Whether what [preset] is the name of are settings of a MeshCore radio. The public map is of Meshtastic only. */
fun isCorePreset(preset: String?) = preset?.startsWith(CORE_PRESET) == true

/** Named like in the version for computers. */
fun CoreFrame.Self.settings() = LoraSettings(spreadFactor, "${CORE_PRESET}SF${spreadFactor}_BW${bandwidthKHz.toString().removeSuffix(".0")}")

fun CoreFrame.Self.facts(nowMillis: Long) = NodeFacts(
    coreNumber(key), nowMillis, name.ifEmpty { null }, hardware = CoreKind.COMPANION.hardware, role = CoreKind.COMPANION.role,
    lat = lat, lon = lon, hasKey = true,
)

/** What the radio remembers of a node. Its last change is the nearest thing to when it was last heard. */
fun CoreContact.facts() = NodeFacts(
    num,
    heardAt = changedAt.takeIf { it != 0L }?.let { it * 1000 },
    longName = name.ifEmpty { null },
    hardware = kind?.hardware ?: CORE,
    role = kind?.role,
    lat = lat,
    lon = lon,
    hops = path?.hashes?.size,
    hasKey = true,
)

/** The nodes whose keys are known, to tell who the short names in the packets are. */
class CoreBook {
    private val contacts = mutableMapOf<Int, CoreContact>()

    /** Those that the radio itself keeps, without which it cannot send them anything. */
    private val kept = mutableSetOf<Int>()

    @Synchronized
    fun put(contact: CoreContact, isKept: Boolean) {
        val known = contacts[contact.num]
        // An advert does not tell the path, nor whether it is a favorite.
        if (isKept || known == null) contacts[contact.num] = contact
        else contacts[contact.num] = known.copy(
            kind = contact.kind ?: known.kind, name = contact.name.ifEmpty { known.name },
            lat = contact.lat ?: known.lat, lon = contact.lon ?: known.lon, advertisedAt = contact.advertisedAt,
        )
        if (isKept) kept += contact.num
    }

    @Synchronized
    fun drop(num: Int) {
        kept -= num
    }

    @Synchronized
    fun isKept(num: Int) = num in kept

    @Synchronized
    operator fun get(num: Int): CoreContact? = contacts[num]

    /** The repeater that [hash] stands for. Null when it may be more than one. */
    @Synchronized
    fun repeater(hash: ByteString): CoreContact? = contacts.values.filter { it.kind?.repeats == true && it.key.startsWith(hash) }.singleOrNull()

    /** The one called [name], when there is only one. */
    @Synchronized
    fun named(name: String): CoreContact? = contacts.values.filter { it.name == name && it.kind?.repeats != true }.singleOrNull()
}

/** A packet in the app's own terms, and what it tells. */
class Translated(val packet: MeshPacket, val contents: Contents)

private fun numberOf(vararg parts: Any): Int =
    Buffer().apply { for (part in parts) if (part is ByteString) write(part) else writeUtf8("$part\n") }.sha256().let { coreNumber(it) }

/** Zero hops used are written as none left out of some, because no number at all means that it is not known. */
private fun MeshPacket.Builder.hops(hops: Int?) = apply {
    if (hops == null) return@apply
    hop_start(maxOf(MAX_HOPS, hops))
    hop_limit(maxOf(MAX_HOPS, hops) - hops)
}

private fun data(port: PortNum, payload: ByteArray, request: Int = 0) =
    Data.Builder().portnum(port).payload(payload.toByteString()).request_id(request).build()

/** The answer of a repeater to a search, as a packet straight from it. */
fun coreFound(found: CoreFrame.Found, nowMillis: Long): MeshPacket = MeshPacket.Builder()
    .from(coreNumber(found.key))
    .rx_time((nowMillis / 1000).toInt())
    .rx_snr(found.back)
    .rx_rssi(found.rssi)
    .hops(0)
    .transport_mechanism(MeshPacket.TransportMechanism.TRANSPORT_LORA)
    .build()

/** The packet that the radio [own] picked up from the air. Most are sealed, so it is the way it came that tells something. */
fun translate(heard: CoreFrame.Heard, own: Int, book: CoreBook, nowMillis: Long): Translated {
    val core = corePacketOf(heard.raw)
    val advert = core?.takeIf { it.kind == CorePayload.ADVERT }?.let { advertIn(it.payload) }
    val sender = when {
        advert != null -> advert.num
        // This one says who asks, as the other end may not know them.
        core?.kind == CorePayload.ANONYMOUS && core.payload.size > 33 -> coreNumber(core.payload.substring(1, 33))
        else -> 0
    }
    // Someone who only calls those around sends it straight, with no path to follow.
    val hops = if (core == null) null else if (core.isFlood) core.path.hashes.size else 0.takeIf { advert != null && core.path.hashes.isEmpty() }
    val packet = MeshPacket.Builder()
        .id(numberOf(heard.raw, nowMillis))
        .from(sender)
        .to(if (advert != null || core?.kind == CorePayload.CHANNEL_TEXT || core?.kind == CorePayload.CHANNEL_DATA) EVERYONE else 0)
        .rx_time((nowMillis / 1000).toInt())
        .rx_snr(heard.snr)
        .rx_rssi(heard.rssi)
        .hops(hops)
        .transport_mechanism(MeshPacket.TransportMechanism.TRANSPORT_LORA)
        .decoded(data(PortNum.PRIVATE_APP, Buffer().write(rawMark).write(heard.raw).readByteArray()))
        .build()
    // Each who repeats a packet adds itself at the end, so the last is the one that was heard here.
    val through = if (core?.isFlood == true) core.path.hashes.map { book.repeater(it) } else emptyList()
    val isDirect = hops == 0 && sender.isNode() && sender != own
    val last = through.lastOrNull()?.takeIf { it.num != own }
    val way = listOf(sender.takeIf { it.isNode() }) + through.map { it?.num }
    val facts = when {
        !sender.isNode() -> null
        sender == own -> null
        advert != null -> advert.facts().copy(placedAt = nowMillis.takeIf { advert.lat != null })
        else -> NodeFacts(sender, null, hardware = book[sender]?.kind?.hardware ?: CORE)
    }
    return Translated(
        packet,
        Contents(
            node = facts?.copy(heardAt = nowMillis, hops = hops, snr = heard.snr.takeIf { isDirect }),
            links = listOfNotNull(
                if (isDirect) Link.of(own, sender, LinkKind.DIRECT, heard.snr) else null,
                last?.let { Link.of(own, it.num, LinkKind.DIRECT, heard.snr) },
            ) + way.zipWithNext().mapNotNull { (a, b) -> if (a == null || b == null) null else Link.of(a, b, LinkKind.ROUTE, null) },
            trails = if (hops == null) emptyList() else knownPartsOf(way + own),
            others = listOfNotNull(last?.facts()?.copy(heardAt = nowMillis, hops = 0, snr = heard.snr)),
        ),
    )
}

/** The packet inside [data], when it is one that a MeshCore radio picked up. */
fun corePacketIn(data: Data?): CorePacket? =
    data?.takeIf { it.portnum == PortNum.PRIVATE_APP && it.payload.startsWith(rawMark) }?.let { corePacketOf(it.payload.substring(rawMark.size)) }

/** Whether [data] is what a MeshCore radio picked up, even when it is broken. */
fun isCoreRaw(data: Data?) = data?.portnum == PortNum.PRIVATE_APP && data.payload.startsWith(rawMark)

/**
 * A message to the radio [own], or in one of its channels. One that [isLive] came now; otherwise the radio kept it, and only
 * the sender's clock tells when it was.
 */
fun translate(message: CoreFrame.Message, own: Int, book: CoreBook, nowMillis: Long, isLive: Boolean): Translated {
    val written = message.time * 1000
    val time = when {
        // A room gives those who come in what was written before, by a clock that may be wrong.
        message.author != null -> if (written in nowMillis - OLD_POST_MS..nowMillis) written else nowMillis
        isLive -> nowMillis
        else -> written.coerceIn(1, nowMillis)
    }
    val sender = message.sender
    // In a channel the name is part of the text, and nothing else tells who it is.
    val name = if (sender != null) null else message.text.substringBefore(": ", "").ifEmpty { null }
    val known = if (sender != null) book[coreNumber(sender)] else name?.let(book::named)
    val from = when {
        sender != null -> coreNumber(sender)
        known != null -> known.num
        else -> numberOf(CORE, name ?: "?")
    }
    val author = message.author?.let(::coreNumber)
    val text = if (name != null) message.text.substringAfter(": ") else message.text
    val packet = MeshPacket.Builder()
        .id(if (author == null) numberOf(from, message.time, message.channel, text) else numberOf(from, author, message.time, text))
        .from(from)
        .to(if (sender == null) EVERYONE else own)
        .channel(message.channel)
        .rx_time((time / 1000).toInt())
        .rx_snr(message.snr ?: 0f)
        .hops(message.hops)
        .decoded(data(PortNum.TEXT_MESSAGE_APP, text.encodeToByteArray()))
        .build()
    val facts = NodeFacts(
        from, time,
        longName = if (sender == null && known == null) name else null,
        hardware = if (sender == null && known == null) NAME_ONLY else known?.kind?.hardware ?: CORE,
        hops = message.hops,
    )
    return Translated(packet, Contents(facts, text = Text(text, isReaction = false, coreReaction = coreReactionIn(text), author = author, stamp = message.time)))
}

/** An answer from the node [from] to what the radio [own] sent as the packet [request]. */
private fun answer(from: Int, own: Int, request: Int, nowMillis: Long, port: PortNum, payload: ByteArray): Translated {
    val packet = MeshPacket.Builder().id(numberOf(from, request, port, nowMillis)).from(from).to(own)
        .rx_time((nowMillis / 1000).toInt()).decoded(data(port, payload, request)).build()
    return Translated(packet, contentsOf(packet, own, nowMillis))
}

/** What became of the packet [request]: it arrived, when [from] is who it was for, or was heard being repeated, when it is [own]. */
fun coreReceipt(from: Int, own: Int, request: Int, error: Routing.Error, nowMillis: Long) =
    answer(from, own, request, nowMillis, PortNum.ROUTING_APP, Routing.ADAPTER.encode(Routing.Builder().error_reason(error).build()))

/** The hashes to go through to reach [node] and come back; null when the radio does not know the way or nobody there would pass it on. */
fun tracePath(node: CoreContact): List<ByteString>? {
    val path = node.path?.takeIf { node.kind?.repeats == true } ?: return null
    // Three bytes are not one of the lengths of a trace, and their first two are as good.
    val size = if (path.hashSize == 3) 2 else path.hashSize
    val there = path.hashes.map { it.substring(0, size) }
    // No path is longer than that, going or coming.
    return (there + node.key.substring(0, size) + there.reversed()).takeIf { it.size * size <= MAX_PATH_SIZE }
}

private fun CoreBook.numbers(hashes: List<ByteString>) = hashes.map { repeater(it)?.num ?: EVERYONE }

/** The route to [node] found by going through [tracePath]. */
fun coreRoute(trace: CoreFrame.Traced, node: Int, own: Int, request: Int, book: CoreBook, nowMillis: Long): Translated {
    val half = trace.hashes.size / 2
    val through = book.numbers(trace.hashes)
    val found = RouteDiscovery.Builder()
        .route(through.take(half)).snr_towards(trace.snrs.take(half + 1))
        .route_back(through.drop(half + 1)).snr_back(trace.snrs.drop(half + 1))
        .build()
    return answer(node, own, request, nowMillis, PortNum.TRACEROUTE_APP, RouteDiscovery.ADAPTER.encode(found))
}

/** The route to [node] when only the paths are known, and not how well each hop went. */
fun coreRoute(found: CoreFrame.PathFound, node: Int, own: Int, request: Int, book: CoreBook, nowMillis: Long): Translated {
    fun unknown(path: CorePath) = List(path.hashes.size + 1) { UNKNOWN_ROUTE_SNR }
    val route = RouteDiscovery.Builder()
        .route(book.numbers(found.there.hashes)).snr_towards(unknown(found.there))
        .route_back(book.numbers(found.back.hashes)).snr_back(unknown(found.back))
        .build()
    return answer(node, own, request, nowMillis, PortNum.TRACEROUTE_APP, RouteDiscovery.ADAPTER.encode(route))
}

/** What [node] measures, the first being the answer to [request]. */
fun coreTelemetry(readings: CoreReadings, node: Int, own: Int, request: Int, nowMillis: Long): List<Translated> = buildList {
    val metrics = DeviceMetrics.Builder()
    readings.volts?.let { metrics.voltage(it).battery_level(chargeAt((it * 1000).roundToInt())) }
    add(telemetry(node, own, request, nowMillis, Telemetry.Builder().device_metrics(metrics.build())))
    if (readings.temperature != null || readings.humidity != null || readings.pressure != null) {
        val environment = EnvironmentMetrics.Builder()
            .temperature(readings.temperature).relative_humidity(readings.humidity).barometric_pressure(readings.pressure).build()
        add(telemetry(node, own, 0, nowMillis + 1, Telemetry.Builder().environment_metrics(environment)))
    }
    val lat = readings.lat ?: return@buildList
    val position = Position.Builder().latitude_i((lat * 1e7).roundToInt()).longitude_i((readings.lon!! * 1e7).roundToInt()).altitude(readings.altitudeM).build()
    add(answer(node, own, 0, nowMillis, PortNum.POSITION_APP, Position.ADAPTER.encode(position)))
}

private fun telemetry(from: Int, own: Int, request: Int, nowMillis: Long, told: Telemetry.Builder) =
    answer(from, own, request, nowMillis, PortNum.TELEMETRY_APP, Telemetry.ADAPTER.encode(told.build()))

/**
 * How the connected radio is. [before] and [after] are its times on the air and when each was read, in milliseconds, and
 * give how busy the channel was between the two.
 */
fun coreStatus(own: Int, millivolts: Int, before: Pair<Long, CoreFrame.AirTime>?, after: Pair<Long, CoreFrame.AirTime>?, nowMillis: Long): Translated {
    val metrics = DeviceMetrics.Builder()
    // A radio without a battery tells next to nothing.
    if (millivolts > 2_000) metrics.voltage(millivolts / 1000f).battery_level(chargeAt(millivolts))
    if (before != null && after != null && after.first > before.first) {
        val seconds = (after.first - before.first) / 1000f
        val sent = after.second.sent - before.second.sent
        val received = after.second.received - before.second.received
        // Less than before is a radio that has restarted.
        if (sent >= 0 && received >= 0) metrics.air_util_tx((100 * sent / seconds).coerceAtMost(100f)).channel_utilization((100 * (sent + received) / seconds).coerceAtMost(100f))
    }
    return telemetry(own, own, 0, nowMillis, Telemetry.Builder().device_metrics(metrics.build()))
}

/** What the settings of the radio tell. */
fun PathRadio.of(self: CoreFrame.Self) =
    copy(frequencyMHz = self.frequencyMHz, powerDbm = self.powerDbm.toDouble(), bandwidthKHz = self.bandwidthKHz, spreadFactor = self.spreadFactor)
