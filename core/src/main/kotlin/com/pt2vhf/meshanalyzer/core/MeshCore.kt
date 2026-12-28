package com.pt2vhf.meshanalyzer.core

import java.io.EOFException
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt
import okio.Buffer
import okio.BufferedSource
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString

// The Companion protocol of MeshCore, with which an app talks to a radio over Bluetooth or a cable. Everything is
// little-endian, and one command goes at a time. The layouts come from the firmware's companion_radio/MyMesh.cpp.

/** The longest text a packet carries, in bytes. In a channel the name of the sender takes part of it. */
const val CORE_TEXT_BYTES = 160

private const val SEARCH = 0x80
private const val FOUND = 0x90

/** The longest text that a room server keeps. */
const val CORE_POST_BYTES = 151

/** The longest password of a room server or a repeater. */
const val CORE_PASSWORD_BYTES = 15

private const val KEY_SIZE = 32
internal const val MAX_PATH_SIZE = 64
private const val NAME_SIZE = 32
private const val UNKNOWN_PATH = 0xFF
private const val FAVORITE = 1
private const val MAX_FRAME_SIZE = 512

/** What a MeshCore node is for. [hardware] and [role] are what the app shows and stores of it. */
enum class CoreKind(val code: Int, val hardware: String, val role: String) {
    COMPANION(1, "MeshCore Companion", "CLIENT"),
    REPEATER(2, "MeshCore Repetidor", "REPEATER"),
    ROOM(3, "MeshCore Room server", "ROUTER"),
    SENSOR(4, "MeshCore Sensor", "SENSOR");

    /** Whether it may pass on the packets of others, so that it can be part of a path. */
    val repeats get() = this == REPEATER || this == ROOM

    companion object {
        fun of(code: Int) = entries.find { it.code == code }
    }
}

/** What a room server or a repeater lets this radio do, from the least to the most. The order is that of the firmware. */
enum class CoreAccess {
    GUEST, READ_ONLY, READ_WRITE, ADMIN;

    /** Whether what is written to a room is taken. */
    val canPost get() = this >= READ_WRITE
}

/** A path through the repeaters, each known by the first [hashSize] bytes of its key. */
data class CorePath(val hashSize: Int, val hashes: List<ByteString>)

/** A node that the radio knows, or that told of itself. */
data class CoreContact(
    val key: ByteString,
    val kind: CoreKind?,
    val name: String,
    val flags: Int = 0,
    /** The way there; null when the radio does not know one, and then it floods. */
    val path: CorePath? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    /** By the clock of the node, in seconds. */
    val advertisedAt: Long = 0,
    /** By the clock of the radio, in seconds: when it last learned something of the node. */
    val changedAt: Long = 0,
) {
    val num get() = coreNumber(key)
    val isFavorite get() = flags and FAVORITE != 0

    fun withFavorite(on: Boolean) = copy(flags = if (on) flags or FAVORITE else flags and FAVORITE.inv())
}

/** The number by which the app knows a MeshCore node: the start of its key. */
fun coreNumber(key: ByteString): Int = Buffer().write(key, 0, 4).readInt()

/** Something the radio sent: the answer to a command, or, when it is a [Push], what it tells by itself. */
sealed interface CoreFrame {
    sealed interface Push : CoreFrame

    data object Done : CoreFrame

    /** The radio did not do what it was told. */
    data class Refused(val code: Int) : CoreFrame
    data object ContactsStart : CoreFrame
    data class Contact(val contact: CoreContact) : CoreFrame
    data object ContactsEnd : CoreFrame

    /** The radio itself. */
    data class Self(
        val key: ByteString,
        val name: String,
        val powerDbm: Int,
        val frequencyMHz: Double,
        val bandwidthKHz: Double,
        val spreadFactor: Int,
        val codingRate: Int,
        val lat: Double?,
        val lon: Double?,
        val maxPowerDbm: Int = 22,
        /** How many times more it confirms what it gets. */
        val extraAcks: Int = 0,
        /** Whether its adverts have its place; not 0 when they do. */
        val placePolicy: Int = 0,
        /** Who gets what it measures: two bits each for the battery, the place and the sensors, from the lowest. */
        val telemetry: Int = 0,
        /** The lowest bit is for not keeping by itself the nodes that advertise. */
        val manualAdd: Int = 0,
    ) : CoreFrame

    /** A message is on its way. [confirmation] is what comes back when it arrives, which should take less than [waitMs]. */
    data class Sent(val confirmation: Int, val waitMs: Long) : CoreFrame

    /** A message to this radio: from the node whose key starts with [sender], or in the channel [channel]. */
    data class Message(
        val sender: ByteString?,
        val channel: Int,
        /** How many repeaters it came through; null when that is not known. */
        val hops: Int?,
        val snr: Float?,
        /** By the clock of the sender, in seconds. */
        val time: Long,
        val text: String,
        /** The start of the key of who wrote it, when [sender] is a room server that passes it on. */
        val author: ByteString? = null,
        /** The output of a command to a node, which is no message. */
        val isCommand: Boolean = false,
    ) : CoreFrame
    data object NoMessage : CoreFrame
    data class Millivolts(val value: Int) : CoreFrame
    data class Device(
        val firmware: Int,
        val maxChannels: Int,
        val model: String,
        val version: String,
        /** Zero when the radio draws one. */
        val pin: Int = 0,
        /** Whether it passes on the packets of others. Null, like the next one, for a firmware that does not have it. */
        val repeats: Boolean? = null,
        /** How many bytes of its key each repeater adds to a path, less one. */
        val pathHash: Int? = null,
    ) : CoreFrame {
        // It must not end up in a log.
        override fun toString() = "Device($firmware, $model, $version)"
    }
    data class Channel(val index: Int, val name: String, val secret: ByteString) : CoreFrame {
        // The key must not end up in a log.
        override fun toString() = "Channel($index, $name)"
    }

    /** What the clock of the radio says, in seconds. */
    data class Time(val seconds: Long) : CoreFrame

    /** For how long the radio has transmitted and received since it started, in seconds. */
    data class AirTime(val sent: Long, val received: Long) : CoreFrame

    /** The radio heard the node with [key] tell of itself. */
    data class Advertised(val key: ByteString) : Push
    data class PathChanged(val key: ByteString) : Push
    data class Confirmed(val confirmation: Int) : Push
    data object MessageWaiting : Push

    /** A packet as it came from the air. */
    data class Heard(val snr: Float, val rssi: Int, val raw: ByteString) : Push

    /** A node that the radio heard and did not keep. */
    data class Met(val contact: CoreContact) : Push
    data class Dropped(val key: ByteString) : Push

    /** The way a packet took through [hashes] and back to this radio, with the SNR of each reception in quarters of a dB. */
    data class Traced(val tag: Int, val hashes: List<ByteString>, val snrs: List<Int>) : Push

    /** The node whose key starts with [sender] let this radio in. One that keeps a wrong password to itself says nothing. */
    data class LoggedIn(val sender: ByteString, val access: CoreAccess) : Push
    data class LoginFailed(val sender: ByteString) : Push
    data class Status(val sender: ByteString, val counts: ByteString) : Push
    data class Told(val sender: ByteString, val readings: ByteString) : Push

    /** The ways found to a node and back from it. */
    data class PathFound(val sender: ByteString, val there: CorePath, val back: CorePath) : Push

    /** The repeater with [key] answered the search [tag], which it heard with the SNR [there]. Its answer was heard with [back]. */
    data class Found(val tag: Int, val key: ByteString, val there: Float, val back: Float, val rssi: Int) : Push
    data class Other(val code: Int) : CoreFrame
    data class OtherPush(val code: Int) : Push
}

/** Null when the frame is not whole. */
fun coreFrameOf(bytes: ByteString): CoreFrame? = try {
    Buffer().write(bytes).run { frameOf(readByte().toInt() and 0xFF, this) }
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

private fun frameOf(code: Int, rest: Buffer): CoreFrame = with(rest) {
    when (code) {
        0 -> CoreFrame.Done
        // 15 is for what was left out of this firmware.
        1, 15 -> CoreFrame.Refused(if (exhausted()) 0 else byte())
        2 -> CoreFrame.ContactsStart
        3 -> CoreFrame.Contact(contact())
        4 -> CoreFrame.ContactsEnd
        5 -> self()
        6 -> {
            skip(1)
            CoreFrame.Sent(readIntLe(), unsigned())
        }
        7, 8, 16, 17 -> message(isInChannel = code == 8 || code == 17, hasSnr = code >= 16)
        9 -> CoreFrame.Time(unsigned())
        10 -> CoreFrame.NoMessage
        12 -> CoreFrame.Millivolts(readShortLe().toInt() and 0xFFFF)
        13 -> {
            val firmware = byte()
            // The first firmwares tell nothing else.
            if (size < 78) return CoreFrame.Device(firmware, 1, "", "")
            skip(1)
            val channels = byte()
            val pin = readIntLe()
            // The day it was built.
            skip(12)
            CoreFrame.Device(
                firmware, channels, text(40), text(20), pin,
                repeats = if (exhausted()) null else byte() != 0, pathHash = if (exhausted()) null else byte(),
            )
        }
        18 -> CoreFrame.Channel(byte(), text(NAME_SIZE), readByteString(16))
        24 -> {
            if (byte() != 1) return CoreFrame.Other(code)
            skip(4)
            CoreFrame.AirTime(unsigned(), unsigned())
        }
        0x80 -> CoreFrame.Advertised(key())
        0x81 -> CoreFrame.PathChanged(key())
        0x82 -> CoreFrame.Confirmed(readIntLe())
        0x83 -> CoreFrame.MessageWaiting
        0x85 -> {
            val isAdmin = byte() and 1 != 0
            val sender = readByteString(6)
            // An old server tells only whether it is the administrator, and took posts from everyone else.
            if (size < 5) return CoreFrame.LoggedIn(sender, if (isAdmin) CoreAccess.ADMIN else CoreAccess.READ_WRITE)
            skip(4)
            CoreFrame.LoggedIn(sender, CoreAccess.entries[byte() and 3])
        }
        0x86 -> {
            skip(1)
            CoreFrame.LoginFailed(readByteString(6))
        }
        0x87 -> {
            skip(1)
            CoreFrame.Status(readByteString(6), readByteString())
        }
        0x88 -> CoreFrame.Heard(readByte() / 4f, rssi(), readByteString())
        0x89 -> traced()
        0x8A -> CoreFrame.Met(contact())
        0x8B -> {
            skip(1)
            CoreFrame.Told(readByteString(6), readByteString())
        }
        0x8D -> {
            skip(1)
            CoreFrame.PathFound(readByteString(6), path(), path())
        }
        0x8E -> found()
        0x8F -> CoreFrame.Dropped(key())
        else -> if (code >= 0x80) CoreFrame.OtherPush(code) else CoreFrame.Other(code)
    }
}

private fun Buffer.found(): CoreFrame {
    val back = readByte() / 4f
    val rssi = rssi()
    skip(1)
    // Other things that nodes tell those around come in the same frame.
    if (size < 6 + KEY_SIZE || byte() != FOUND or CoreKind.REPEATER.code) return CoreFrame.OtherPush(0x8E)
    val there = readByte() / 4f
    return CoreFrame.Found(readIntLe(), key(), there, back, rssi)
}

/** A signal weaker than -128 dBm does not fit in its byte, and comes back as a positive number. */
private fun BufferedSource.rssi() = readByte().let { if (it > 0) it - 256 else it.toInt() }
private fun BufferedSource.byte() = readByte().toInt() and 0xFF
private fun BufferedSource.unsigned() = readIntLe().toLong() and 0xFFFFFFFFL
private fun BufferedSource.key() = readByteString(KEY_SIZE.toLong())

/** A text in a space of [size] bytes, ended by a zero when it does not fill it. */
private fun BufferedSource.text(size: Int) = readByteString(size.toLong()).text()

private fun ByteString.text(): String = untrimmed().trim()

private fun ByteString.untrimmed(): String = (indexOf(byteArrayOf(0)).takeIf { it >= 0 }?.let { substring(0, it) } ?: this).utf8()

/** The low bits of a path's length count its hashes, and the high ones say how long each is. */
private fun hashesIn(length: Int) = (length and 0x3F) to ((length shr 6) + 1)

private fun BufferedSource.path(): CorePath {
    val (count, size) = hashesIn(byte())
    require(size <= 3) { "No path has hashes of 4 bytes" }
    return CorePath(size, List(count) { readByteString(size.toLong()) })
}

private fun BufferedSource.degrees(): Double = readIntLe() / 1e6

/** Null for a node that does not say where it is. */
private fun placeOf(lat: Double, lon: Double): Pair<Double, Double>? =
    if (abs(lat) > 90 || abs(lon) > 180 || abs(lat) < 0.01 && abs(lon) < 0.01) null else lat to lon

private fun BufferedSource.contact(): CoreContact {
    val key = key()
    val kind = CoreKind.of(byte())
    val flags = byte()
    val length = byte()
    val hashes = readByteString(MAX_PATH_SIZE.toLong())
    val name = text(NAME_SIZE)
    val advertisedAt = unsigned()
    val place = placeOf(degrees(), degrees())
    val path = if (length == UNKNOWN_PATH) null else hashesIn(length).let { (count, size) ->
        if (count * size > hashes.size) null else CorePath(size, List(count) { hashes.substring(it * size, (it + 1) * size) })
    }
    return CoreContact(key, kind, name, flags, path, place?.first, place?.second, advertisedAt, if (exhausted()) 0 else unsigned())
}

private fun BufferedSource.self(): CoreFrame.Self {
    skip(1)
    val power = readByte().toInt()
    val maxPower = readByte().toInt()
    val key = key()
    val place = placeOf(degrees(), degrees())
    return CoreFrame.Self(
        key,
        powerDbm = power,
        maxPowerDbm = maxPower,
        extraAcks = byte(),
        placePolicy = byte(),
        telemetry = byte(),
        manualAdd = byte(),
        lat = place?.first,
        lon = place?.second,
        frequencyMHz = unsigned() / 1e3,
        bandwidthKHz = unsigned() / 1e3,
        spreadFactor = byte(),
        codingRate = byte(),
        name = readByteString().text(),
    )
}

private fun BufferedSource.message(isInChannel: Boolean, hasSnr: Boolean): CoreFrame.Message {
    val snr = if (hasSnr) (readByte() / 4f).also { skip(2) } else null
    val channel = if (isInChannel) byte() else 0
    val sender = if (isInChannel) null else readByteString(6)
    val hops = byte().takeIf { it != UNKNOWN_PATH }?.let { hashesIn(it).first }
    val kind = byte()
    val time = unsigned()
    val author = if (!isInChannel && kind == 2) readByteString(4) else null
    return CoreFrame.Message(sender, channel, hops, snr, time, readByteString().untrimmed(), author, isCommand = kind == 1 || kind == 3)
}

private fun BufferedSource.traced(): CoreFrame.Traced {
    skip(1)
    val length = byte()
    val size = 1 shl (byte() and 3)
    val tag = readIntLe()
    skip(4)
    val hashes = List(length / size) { readByteString(size.toLong()) }
    return CoreFrame.Traced(tag, hashes, List(hashes.size + 1) { readByte().toInt() })
}

/** The commands an app gives the radio. */
object CoreCommand {
    val device = of(22) { writeByte(3) }
    val contacts = of(4) {}
    val nextMessage = of(10) {}
    val battery = of(20) {}
    val airTime = of(56) { writeByte(1) }
    val time = of(5) {}

    /** It gets no answer. */
    val restart = of(19) { writeUtf8("reboot") }

    /** Tells the radio that an app is there, which makes it tell who it is. */
    fun start(app: String) = of(1) { write(ByteArray(7)).writeUtf8(app) }
    fun setTime(seconds: Long) = of(6) { writeIntLe(seconds.toInt()) }
    fun forget(key: ByteString) = of(15) { write(key) }
    fun contact(key: ByteString) = of(30) { write(key) }
    fun resetPath(key: ByteString) = of(13) { write(key) }
    fun channel(index: Int) = of(31) { writeByte(index) }
    fun advertise(toAll: Boolean) = of(7) { writeByte(if (toAll) 1 else 0) }
    fun telemetry(key: ByteString) = of(39) { write(ByteArray(3)).write(key) }
    fun login(key: ByteString, password: String) = of(26) { write(key).writeUtf8(password) }
    fun logout(key: ByteString) = of(29) { write(key) }

    /** Asks a repeater or a room server for its counts. */
    fun status(key: ByteString) = of(27) { write(key) }

    /** Gives the node an order in words, which it only takes from an administrator. What it says comes back as a message. */
    fun order(key: ByteString, order: String, time: Long) = of(2) { writeByte(1).writeByte(0).writeIntLe(time.toInt()).write(key, 0, 6).writeUtf8(order) }

    fun setName(name: String) = of(8) { writeUtf8(name) }
    fun setPlace(lat: Double, lon: Double) = of(14) { writeIntLe((lat * 1e6).roundToInt()).writeIntLe((lon * 1e6).roundToInt()) }
    fun setPower(dbm: Int) = of(12) { writeByte(dbm) }
    fun setPathHash(mode: Int) = of(61) { writeByte(0).writeByte(mode) }

    /** It counts from the next time the radio starts. */
    fun setPin(pin: Int) = of(37) { writeIntLe(pin) }
    fun setRadio(self: CoreFrame.Self, repeats: Boolean?) = of(11) {
        writeIntLe((self.frequencyMHz * 1e3).roundToInt()).writeIntLe((self.bandwidthKHz * 1e3).roundToInt())
        writeByte(self.spreadFactor).writeByte(self.codingRate)
        // Left out, the radio would stop repeating.
        if (repeats != null) writeByte(if (repeats) 1 else 0)
    }

    /** The parts of [self] that the radio takes together. */
    fun setOthers(self: CoreFrame.Self) = of(38) { writeByte(self.manualAdd).writeByte(self.telemetry).writeByte(self.placePolicy).writeByte(self.extraAcks) }
    fun setChannel(channel: CoreFrame.Channel) = of(32) {
        writeByte(channel.index)
        writeFilled(channel.name.encodeUtf8().run { substring(0, minOf(size, NAME_SIZE - 1)) }, NAME_SIZE)
        write(channel.secret)
    }

    /** Asks the repeaters that hear this radio directly to say so. Each answers with [tag]. */
    fun search(tag: Int) = of(55) { writeByte(SEARCH).writeByte(1 shl CoreKind.REPEATER.code).writeIntLe(tag).writeIntLe(0) }
    fun findPath(key: ByteString) = of(52) { writeByte(0).write(key) }

    /** The same [time] in each try of a message lets the other end see that it is one. */
    fun text(key: ByteString, text: String, time: Long, attempt: Int) =
        of(2) { writeByte(0).writeByte(attempt).writeIntLe(time.toInt()).write(key, 0, 6).writeUtf8(text) }

    fun channelText(index: Int, text: String, time: Long) = of(3) { writeByte(0).writeByte(index).writeIntLe(time.toInt()).writeUtf8(text) }

    /** Goes through each of [hashes], in order, and back to this radio. All are as long, being 1, 2 or 4 bytes. */
    fun trace(tag: Int, hashes: List<ByteString>) = of(36) {
        writeIntLe(tag).writeIntLe(0).writeByte(listOf(1, 2, 4).indexOf(hashes.first().size))
        for (hash in hashes) write(hash)
    }

    /** Makes the radio know [contact] as it is here. */
    fun put(contact: CoreContact) = of(9) {
        val path = contact.path
        write(contact.key).writeByte(contact.kind?.code ?: 0).writeByte(contact.flags)
        writeByte(if (path == null) UNKNOWN_PATH else path.hashes.size or (path.hashSize - 1 shl 6))
        writeFilled(Buffer().apply { path?.hashes?.forEach(::write) }.readByteString(), MAX_PATH_SIZE)
        writeFilled(contact.name.encodeUtf8().run { substring(0, minOf(size, NAME_SIZE - 1)) }, NAME_SIZE)
        writeIntLe(contact.advertisedAt.toInt())
        writeIntLe(((contact.lat ?: 0.0) * 1e6).toInt()).writeIntLe(((contact.lon ?: 0.0) * 1e6).toInt())
        writeIntLe(contact.changedAt.toInt())
    }

    private fun Buffer.writeFilled(bytes: ByteString, size: Int) = write(bytes).write(ByteArray(size - bytes.size))

    private fun of(code: Int, rest: Buffer.() -> Unit): ByteString = Buffer().writeByte(code).apply(rest).readByteString()
}

/** On the cable each frame goes after a mark and its length. */
fun onCable(frame: ByteString): ByteArray = Buffer().writeByte('<'.code).writeShortLe(frame.size).write(frame).readByteArray()

/** Finds the frames in what comes through the cable, where the radio may also write its log. */
class CableFrames {
    private val buffer = Buffer()

    fun add(bytes: ByteArray): List<ByteString> = buildList {
        buffer.write(bytes)
        while (true) {
            val start = buffer.indexOf('>'.code.toByte())
            if (start < 0) return@buildList buffer.clear()
            buffer.skip(start)
            if (buffer.size < 3) return@buildList
            val size = (buffer[1].toInt() and 0xFF) or (buffer[2].toInt() and 0xFF shl 8)
            if (size !in 1..MAX_FRAME_SIZE) {
                // It was part of something else.
                buffer.skip(1)
                continue
            }
            if (buffer.size < 3 + size) return@buildList
            buffer.skip(3)
            add(buffer.readByteString(size.toLong()))
        }
    }
}

/** What a MeshCore packet carries, by the number in its header. */
enum class CorePayload(val label: String) {
    REQUEST("pedido"),
    RESPONSE("resposta"),
    TEXT("mensagem privada"),
    ACK("confirmação"),
    ADVERT("anúncio"),
    CHANNEL_TEXT("mensagem de canal"),
    CHANNEL_DATA("dados de canal"),
    ANONYMOUS("pedido de acesso"),
    PATH("caminho"),
    TRACE("rastreio de rota"),
    MULTIPART("pacote em partes"),
    CONTROL("controle"),
    RESERVED_12("tipo 12"),
    RESERVED_13("tipo 13"),
    RESERVED_14("tipo 14"),
    RAW("dados"),
}

/** A packet as it is on the air. */
class CorePacket(
    val kind: CorePayload,
    /** Everyone repeats it, and [path] has those who did. Otherwise [path] has the ones that still have to. */
    val isFlood: Boolean,
    val path: CorePath,
    val payload: ByteString,
)

/** Null when [raw] is not a whole packet. */
fun corePacketOf(raw: ByteString): CorePacket? = try {
    with(Buffer().write(raw)) {
        val header = byte()
        val route = header and 3
        if (route == 0 || route == 3) skip(4)
        CorePacket(CorePayload.entries[header shr 2 and 0xF], isFlood = route <= 1, path(), readByteString())
    }
} catch (_: EOFException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

/** What a node tells of itself in the [payload] of an advert; null when it is broken. */
fun advertIn(payload: ByteString): CoreContact? = try {
    with(Buffer().write(payload)) {
        val key = key()
        val time = unsigned()
        // The signature, which the radio checks.
        skip(64)
        val flags = if (exhausted()) 0 else byte()
        val place = if (flags and 0x10 != 0) placeOf(degrees(), degrees()) else null
        if (flags and 0x20 != 0) skip(2)
        if (flags and 0x40 != 0) skip(2)
        val name = if (flags and 0x80 != 0) readByteString().text() else ""
        CoreContact(key, CoreKind.of(flags and 0xF), name, lat = place?.first, lon = place?.second, advertisedAt = time)
    }
} catch (_: EOFException) {
    null
}

/** What a node measures. The first voltage is that of its battery. */
data class CoreReadings(
    val volts: Float? = null,
    val temperature: Float? = null,
    val humidity: Float? = null,
    val pressure: Float? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val altitudeM: Int? = null,
)

// How many bytes each kind of the Cayenne LPP format takes.
private val readingSizes = mapOf(
    0 to 1, 1 to 1, 2 to 2, 3 to 2, 100 to 4, 101 to 2, 102 to 1, 103 to 2, 104 to 1, 113 to 6, 115 to 2, 116 to 2, 117 to 2, 118 to 4,
    120 to 1, 121 to 2, 125 to 2, 128 to 2, 130 to 4, 131 to 4, 132 to 2, 133 to 4, 134 to 6, 135 to 3, 136 to 9, 142 to 1,
)

/** Reads the Cayenne LPP format, which unlike the rest has the high byte first. The end is filled with zeros. */
fun readingsIn(bytes: ByteString): CoreReadings {
    var found = CoreReadings()
    val from = Buffer().write(bytes)
    while (from.size > 2) {
        if (from.byte() == 0) break
        val kind = from.byte()
        val size = readingSizes[kind] ?: break
        if (from.size < size) break
        val value = Buffer().write(from.readByteString(size.toLong()))
        fun three() = (value.readByte().toInt() shl 16) or (value.readShort().toInt() and 0xFFFF)
        found = when (kind) {
            103 -> found.copy(temperature = found.temperature ?: (value.readShort() / 10f))
            104 -> found.copy(humidity = found.humidity ?: (value.byte() / 2f))
            115 -> found.copy(pressure = found.pressure ?: (value.readShort() / 10f))
            116 -> found.copy(volts = found.volts ?: ((value.readShort().toInt() and 0xFFFF) / 100f))
            136 -> {
                val place = placeOf(three() / 1e4, three() / 1e4)
                val altitude = three() / 100
                if (place == null) found else found.copy(lat = place.first, lon = place.second, altitudeM = altitude)
            }
            else -> found
        }
    }
    return found
}

// The voltage of a lithium cell at each 10 % from full to empty, the same as in the Meshtastic firmware.
private val cellMillivolts = listOf(4190, 4050, 3990, 3890, 3800, 3720, 3630, 3530, 3420, 3300, 3100)

/** About how full a lithium cell is, in percent. MeshCore tells only the voltage. */
fun chargeAt(millivolts: Int): Int {
    if (millivolts >= cellMillivolts.first()) return 100
    val i = cellMillivolts.indexOfFirst { millivolts >= it }.takeIf { it > 0 } ?: return 0
    val (above, below) = cellMillivolts[i - 1] to cellMillivolts[i]
    return 100 - 10 * i + 10 * (millivolts - below) / (above - below)
}

/** The payload with which [text] goes in a channel that has [secret], by which its repetition is known. */
fun channelPayload(secret: ByteString, name: String, text: String, time: Long): ByteString {
    val plain = Buffer().writeIntLe(time.toInt()).writeByte(0).writeUtf8("$name: $text")
    plain.write(ByteArray(((16 - plain.size % 16) % 16).toInt()))
    val cipher = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding")
    cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(secret.toByteArray(), "AES"))
    val sealed = cipher.doFinal(plain.readByteArray()).toByteString()
    // The key of the seal has 32 bytes, and that of a channel only 16.
    val seal = sealed.hmacSha256(Buffer().write(secret).write(ByteArray(KEY_SIZE - secret.size)).readByteString())
    return Buffer().write(secret.sha256(), 0, 1).write(seal, 0, 2).write(sealed).readByteString()
}
