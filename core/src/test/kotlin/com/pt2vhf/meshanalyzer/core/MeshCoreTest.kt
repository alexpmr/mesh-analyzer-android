package com.pt2vhf.meshanalyzer.core

import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.Routing

private const val NOW = 1_800_000_000_000L
private const val OWN = 0x01020304

class MeshCoreTest {
    private fun key(start: String) = (start + "ee".repeat(32 - start.length / 2)).decodeHex()
    private fun bytes(write: Buffer.() -> Unit) = Buffer().apply(write).readByteString()

    private val repeaterA = CoreContact(key("aa01"), CoreKind.REPEATER, "Morro", path = CorePath(1, emptyList()))
    private val repeaterB = CoreContact(key("bb02"), CoreKind.REPEATER, "Serra", path = CorePath(1, listOf("aa".decodeHex())), lat = -22.9, lon = -43.2)
    private val friend = CoreContact(key("cc030405"), CoreKind.COMPANION, "João", flags = 1, path = CorePath(2, listOf("aa01".decodeHex(), "bb02".decodeHex())), advertisedAt = 1_700_000_000, changedAt = 1_700_000_100)
    private val book = CoreBook().apply { for (each in listOf(repeaterA, repeaterB, friend)) put(each, isKept = true) }

    private fun advert(of: CoreContact, path: String, header: Int): ByteString = bytes {
        writeByte(header).write(path.decodeHex())
        write(of.key).writeIntLe(1_700_000_000).write(ByteArray(64))
        writeByte(of.kind!!.code or 0x80 or if (of.lat != null) 0x10 else 0)
        if (of.lat != null) writeIntLe((of.lat * 1e6).toInt()).writeIntLe((of.lon!! * 1e6).toInt())
        writeUtf8(of.name)
    }

    private fun hear(raw: ByteString) = translate(CoreFrame.Heard(5.25f, -97, raw), OWN, book, NOW)

    @Test
    fun `a contact written to the radio is read back the same`() {
        val written = CoreCommand.put(friend)
        assertEquals(148, written.size)
        // The radio tells a contact in the same layout.
        assertEquals(CoreFrame.Contact(friend), coreFrameOf(bytes { writeByte(3).write(written, 1, written.size - 1) }))
        val flooded = friend.copy(path = null)
        assertEquals(CoreFrame.Met(flooded), coreFrameOf(bytes { writeByte(0x8A).write(CoreCommand.put(flooded), 1, 147) }))
    }

    @Test
    fun `the radio tells who it is and how it is set`() {
        val frame = bytes {
            writeByte(5).writeByte(1).writeByte(22).writeByte(30).write(key("01020304"))
            writeIntLe(-22_900_000).writeIntLe(-43_200_000).writeByte(1).writeByte(2).writeByte(0x15).writeByte(1)
            writeIntLe(915_800).writeIntLe(62_500).writeByte(8).writeByte(5).writeUtf8("PT2VHF")
        }
        val self = coreFrameOf(frame) as CoreFrame.Self
        assertEquals(CoreFrame.Self(key("01020304"), "PT2VHF", 22, 915.8, 62.5, 8, 5, -22.9, -43.2, maxPowerDbm = 30, extraAcks = 1, placePolicy = 2, telemetry = 0x15, manualAdd = 1), self)
        assertEquals(LoraSettings(8, "MESHCORE_SF8_BW62.5"), self.settings())
        assertTrue(isCorePreset(self.settings().preset))
        assertFalse(isCorePreset("LONG_FAST"))
        assertEquals(OWN, self.facts(NOW).num)
        assertTrue(self.facts(NOW).isMeshCore)
        assertNull("cut short", coreFrameOf(frame.substring(0, 40)))
    }

    @Test
    fun `answers and pushes are read`() {
        assertEquals(CoreFrame.Refused(2), coreFrameOf("0102".decodeHex()))
        assertEquals(CoreFrame.Sent(0x04030201, 5_000), coreFrameOf("06010102030488130000".decodeHex()))
        assertEquals(CoreFrame.Millivolts(4000), coreFrameOf("0ca00f0000000000000000".decodeHex()))
        assertEquals(CoreFrame.AirTime(100, 900), coreFrameOf("180188ffa01064000000 84030000".replace(" ", "").decodeHex()))
        assertEquals(CoreFrame.Confirmed(0x04030201), coreFrameOf("820102030401000000".decodeHex()))
        assertEquals(CoreFrame.Heard(-2.5f, -97, "0102".decodeHex()), coreFrameOf("88f69f0102".decodeHex()))
        assertEquals("too weak for one byte", -130, (coreFrameOf("88f67e0102".decodeHex()) as CoreFrame.Heard).rssi)
        assertEquals(CoreFrame.OtherPush(0x90), coreFrameOf("90".decodeHex()))
        assertNull(coreFrameOf(ByteString.EMPTY))
        val device = bytes {
            writeByte(13).writeByte(11).writeByte(50).writeByte(8).writeIntLe(123456).write(ByteArray(12))
            write("Heltec V3".encodeUtf8()).write(ByteArray(31)).write("v1.12.0".encodeUtf8()).write(ByteArray(13)).writeByte(1).writeByte(2)
        }
        assertEquals(CoreFrame.Device(11, 8, "Heltec V3", "v1.12.0", pin = 123456, repeats = true, pathHash = 2), coreFrameOf(device))
        val channel = bytes { writeByte(18).writeByte(1).writeUtf8("Praia").write(ByteArray(27)).write(ByteArray(16) { 7 }) }
        assertEquals(CoreFrame.Channel(1, "Praia", ByteArray(16) { 7 }.toByteString()), coreFrameOf(channel))
    }

    @Test
    fun `a repeater that hears the radio says how well`() {
        assertEquals("37" + "80" + "04" + "78563412" + "00000000", CoreCommand.search(0x12345678).hex())
        val frame = bytes { writeByte(0x8E).writeByte(21).writeByte(-97).writeByte(0).writeByte(0x92).writeByte(-10).writeIntLe(0x12345678).write(repeaterA.key) }
        val found = coreFrameOf(frame) as CoreFrame.Found
        assertEquals(CoreFrame.Found(0x12345678, repeaterA.key, there = -2.5f, back = 5.25f, rssi = -97), found)
        val packet = coreFound(found, NOW)
        val reading = readingOf(packet, OWN, LoraSettings(8, "MESHCORE_SF8_BW62.5"), Fix(-22.9, -43.2, 5f, NOW), NOW) as Reading.Placed
        assertEquals(-97, reading.sample.signal!!.rssi)
        // Others may use the same frame for something else.
        assertEquals(CoreFrame.OtherPush(0x8E), coreFrameOf(bytes { writeByte(0x8E).writeByte(21).writeByte(-97).writeByte(0).writeByte(0x92) }))
    }

    @Test
    fun `frames are found in the cable among the log and in pieces`() {
        val frames = CableFrames()
        val one = bytes { writeByte('>'.code).writeShortLe(2).writeByte(1).writeByte(2) }.toByteArray()
        assertEquals(emptyList<ByteString>(), frames.add("boot -> ok\n".encodeToByteArray() + one.take(3)))
        // The arrow in the log was taken for the start of a frame, and is given up on.
        assertEquals(listOf("0102".decodeHex(), "0102".decodeHex()), frames.add(one.drop(3).toByteArray() + one))
        assertEquals("3c02000a0b", onCable("0a0b".decodeHex()).toByteString().hex())
    }

    @Test
    fun `an advert heard straight gives the node and a link`() {
        // A flood that nobody has repeated yet.
        val (packet, contents) = hear(advert(repeaterB, "00", 0x11)).run { packet to contents }
        val num = repeaterB.num
        assertEquals(num, packet.from)
        assertEquals(EVERYONE, packet.to)
        val node = contents.node!!
        assertEquals("Serra", node.longName)
        assertEquals("REPEATER", node.role)
        assertEquals(-22.9, node.lat!!, 1e-6)
        assertEquals(0, node.hops)
        assertEquals(5.25f, node.snr)
        assertEquals(listOf(Link.of(OWN, num, LinkKind.DIRECT, 5.25f)), contents.links)
        val reading = readingOf(packet, OWN, LoraSettings(8, "MESHCORE_SF8_BW62.5"), Fix(-22.0, -43.0, 5f, NOW), NOW) as Reading.Placed
        assertEquals(0, reading.sample.signal!!.hops)
        assertEquals(-97, reading.sample.signal.rssi)
        assertEquals(CorePayload.ADVERT, corePacketIn(packet.decoded)!!.kind)
        // Called only to those around, which is no flood.
        assertEquals(0, hear(advert(repeaterB, "00", 0x12)).contents.node!!.hops)
    }

    @Test
    fun `an advert that was repeated links those on the way`() {
        val (packet, contents) = hear(advert(friend, "02aabb", 0x11)).run { packet to contents }
        assertEquals(2, packet.hops())
        assertEquals(2, contents.node!!.hops)
        assertNull("the signal is the last repeater's", contents.node.snr)
        assertEquals(
            setOf(
                Link.of(OWN, repeaterB.num, LinkKind.DIRECT, 5.25f),
                Link.of(friend.num, repeaterA.num, LinkKind.ROUTE, null),
                Link.of(repeaterA.num, repeaterB.num, LinkKind.ROUTE, null),
            ),
            contents.links.toSet(),
        )
        assertEquals(listOf(repeaterB.num to 5.25f), contents.others.map { it.num to it.snr })
        // Two repeaters with the same start cannot be told apart.
        book.put(CoreContact(key("bb77"), CoreKind.REPEATER, "Outro"), isKept = false)
        assertEquals(listOf(Link.of(friend.num, repeaterA.num, LinkKind.ROUTE, null)), hear(advert(friend, "02aabb", 0x11)).contents.links)
        // With hashes of two bytes they can.
        assertEquals(3, hear(advert(friend, "42aa01bb02", 0x11)).contents.links.size)
    }

    @Test
    fun `a sealed packet still counts as heard`() {
        val sealed = hear("0901bbcc11223344".decodeHex())
        assertEquals(0, sealed.packet.from)
        assertNull(sealed.contents.node)
        assertEquals(1, sealed.packet.hops())
        assertEquals(listOf(repeaterB.num), sealed.contents.others.map { it.num })
        // One on its way through known repeaters does not say who transmitted it.
        val directed = hear("0a01bb11223344".decodeHex())
        assertNull(directed.packet.hops())
        assertEquals(emptyList<Link>(), directed.contents.links)
        // Garbage was received all the same.
        val broken = hear("11".decodeHex())
        assertEquals(-97, broken.packet.rx_rssi)
        assertTrue(isCoreRaw(broken.packet.decoded))
        assertNull(corePacketIn(broken.packet.decoded))
    }

    @Test
    fun `messages tell who wrote them`() {
        val private = coreFrameOf(bytes { writeByte(16).writeByte(20).writeShort(0).write(friend.key, 0, 6).writeByte(2).writeByte(0).writeIntLe(1_799_999_000).writeUtf8("oi") })
        assertEquals(CoreFrame.Message(friend.key.substring(0, 6), 0, 2, 5f, 1_799_999_000, "oi"), private)
        val got = translate(private as CoreFrame.Message, OWN, book, NOW, isLive = false)
        assertEquals(friend.num, got.packet.from)
        assertEquals(OWN, got.packet.to)
        assertEquals(1_799_999_000, got.packet.rx_time)
        assertEquals("oi", got.contents.text!!.text)
        assertEquals("the same one again is the same packet", got.packet.id, translate(private, OWN, book, NOW + 9, isLive = true).packet.id)

        val inChannel = coreFrameOf(bytes { writeByte(8).writeByte(1).writeByte(0xFF).writeByte(0).writeIntLe(1_799_999_000).writeUtf8("João: olá: tudo?") }) as CoreFrame.Message
        val heard = translate(inChannel, OWN, book, NOW, isLive = true)
        assertEquals(friend.num, heard.packet.from)
        assertEquals(1, heard.packet.channel)
        assertEquals("olá: tudo?", heard.contents.text!!.text)
        assertNull(heard.packet.hops())
        val stranger = translate(inChannel.copy(text = "Ana: oi"), OWN, book, NOW, isLive = true).contents.node!!
        assertEquals("Ana", stranger.longName)
        assertTrue(stranger.isMeshCore)
        assertFalse(stranger.isCompanion)

        val fromRoom = coreFrameOf(bytes { writeByte(7).write(repeaterA.key, 0, 6).writeByte(0).writeByte(2).writeIntLe(5).write(friend.key, 0, 4).writeUtf8("bom dia") }) as CoreFrame.Message
        val post = translate(fromRoom, OWN, book, NOW, isLive = true)
        assertEquals(Text("bom dia", isReaction = false, author = friend.num, stamp = 5), post.contents.text)
        assertEquals(repeaterA.num, post.packet.from)
        assertEquals("the room's clock is not to be believed", (NOW / 1000).toInt(), post.packet.rx_time)
        assertEquals("written before", 1_799_999_000, translate(fromRoom.copy(time = 1_799_999_000), OWN, book, NOW, isLive = true).packet.rx_time)
        assertTrue((coreFrameOf(bytes { writeByte(7).write(friend.key, 0, 6).writeByte(0).writeByte(1).writeIntLe(5).writeUtf8("ver") }) as CoreFrame.Message).isCommand)
    }

    @Test
    fun `a trace is a route there and back`() {
        assertEquals(listOf("aa", "bb", "aa"), tracePath(repeaterB)!!.map { it.hex() })
        assertNull("a companion does not pass it on", tracePath(friend))
        assertEquals("24010000000000000000aabbaa", CoreCommand.trace(1, tracePath(repeaterB)!!).hex())
        val traced = coreFrameOf("890003000100000000000000aabbaa14080c10".decodeHex()) as CoreFrame.Traced
        val answer = coreRoute(traced, repeaterB.num, OWN, request = 77, book, NOW)
        assertEquals(
            Route(listOf(Hop(repeaterA.num, 5f), Hop(repeaterB.num, 2f)), listOf(Hop(repeaterA.num, 3f), Hop(OWN, 4f))),
            routeIn(answer.packet),
        )
        assertTrue(Question(77, repeaterB.num, Ask.ROUTE, Outcome.Waiting).after(answer.packet).outcome is Outcome.Answered)
        assertEquals(4, answer.contents.route.size)

        val found = coreFrameOf(bytes { writeByte(0x8D).writeByte(0).write(friend.key, 0, 6).write("02aabb01bb".decodeHex()) }) as CoreFrame.PathFound
        val route = routeIn(coreRoute(found, friend.num, OWN, request = 78, book, NOW).packet)!!
        assertEquals(listOf(repeaterA.num, repeaterB.num, friend.num), route.there.map { it.node })
        assertEquals(listOf(Hop(repeaterB.num, null), Hop(OWN, null)), route.back)
    }

    @Test
    fun `telemetry is read until the zeros at its end`() {
        // 4.05 V, 25.5 degrees, 60 % and a place.
        val readings = readingsIn("01740195016700ff0168780188fc8178f96880002ee000000000".decodeHex())
        assertEquals(4.05f, readings.volts)
        assertEquals(25.5f, readings.temperature)
        assertEquals(60f, readings.humidity)
        assertEquals(listOf(-22.9, -43.2, 120), listOf(readings.lat, readings.lon, readings.altitudeM))
        val told = coreTelemetry(readings, friend.num, OWN, request = 9, NOW)
        assertEquals(3, told.size)
        assertEquals(90, told.first().contents.node!!.battery)
        assertTrue(Question(9, friend.num, Ask.TELEMETRY, Outcome.Waiting).after(told.first().packet).outcome is Outcome.Answered)
        assertEquals("nothing told is an answer too", 1, coreTelemetry(CoreReadings(), friend.num, OWN, 9, NOW).size)
    }

    @Test
    fun `charge and use of the air come from what the radio counts`() {
        assertEquals(listOf(100, 90, 95, 0, 0), listOf(4200, 4050, 4120, 3100, 2900).map(::chargeAt))
        val status = coreStatus(OWN, 4050, 0L to CoreFrame.AirTime(10, 20), 100_000L to CoreFrame.AirTime(12, 28), NOW)
        assertEquals(Battery(90, charging = false), batteryIn(status.packet, OWN))
        assertEquals(10f to 2f, airIn(status.packet, OWN))
        val restarted = coreStatus(OWN, 0, 0L to CoreFrame.AirTime(10, 20), 100_000L to CoreFrame.AirTime(0, 0), NOW)
        assertEquals(null to null, airIn(restarted.packet, OWN))
    }

    @Test
    fun `the repetition of a channel message is known by its payload`() {
        // The public channel of MeshCore, whose packets start with 11.
        val secret = "izOH6cXN6mrJ5e26oRXNcg==".decodeBase64()!!
        val payload = channelPayload(secret, "PT2VHF", "olá", 1_800_000_000)
        assertEquals(0x11, payload[0].toInt())
        assertEquals(3 + 32, payload.size)
        assertFalse(payload == channelPayload(secret, "PT2VHF", "olá", 1_800_000_001))
    }

    @Test
    fun `a receipt says that it arrived`() {
        val receipt = coreReceipt(friend.num, OWN, 55, Routing.Error.NONE, NOW)
        assertEquals(Receipt(55, friend.num, Routing.Error.NONE), receipt.contents.receipt)
    }

    @Test
    fun `the app asks nothing of these nodes by itself, nor finds their silence strange`() {
        val quiet = repeaterA.facts().copy(heardAt = NOW - 10 * 60 * 60_000L, isFavorite = true)
        assertNull(nextCheck(listOf(quiet), emptyList(), Check.entries.toSet(), emptyList(), OWN, NOW))
        assertEquals(emptySet<Problem>(), problemsIn(listOf(quiet), null, OWN, emptySet(), NOW))
    }
}
