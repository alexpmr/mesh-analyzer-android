package com.pt2vhf.meshanalyzer

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.pt2vhf.meshanalyzer.core.Contents
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.Link
import com.pt2vhf.meshanalyzer.core.LinkKind
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Receipt
import com.pt2vhf.meshanalyzer.core.heardAt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Routing

/** A channel of the radio, or a node written to in private. */
sealed interface Talk {
    data class Channel(val index: Int) : Talk
    data class Private(val node: Int) : Talk
}

/** What is known of a message sent from here. Nothing tells whether it was read. */
enum class Delivery {
    RECEIVED,

    /** On its way to the radio. */
    SENDING,

    /** The radio took it, and no answer has come yet. */
    SENT,

    /** Someone was heard repeating it. */
    REPEATED,

    /** The one it was for has received it. */
    DELIVERED,

    /** Transmitted, and nobody was heard repeating or confirming it. */
    UNCONFIRMED,
    FAILED,
}

data class Message(
    val id: Long,
    val time: Long,
    val talk: Talk,
    val from: Int,
    val text: String,
    val isReaction: Boolean,
    val delivery: Delivery,
)

/** The latest message of a conversation, and how many were not seen yet. */
data class Conversation(val latest: Message, val unread: Int)

data class HeardPacket(val id: Long, val time: Long, val packet: MeshPacket)

/** [seenAt] is when it was last known to work. */
data class SeenLink(val link: Link, val seenAt: Long, val times: Int)

/**
 * The network as the radio hears it: nodes, links, packets and messages. All of it stays on this phone. Calls block; keep
 * them off the main thread.
 */
class MeshStore(context: Context, private val keptPackets: Int = 20_000) : SQLiteOpenHelper(context, "mesh.db", null, 1) {
    private val _version = MutableStateFlow(0)

    /** Changes whenever anything stored does. */
    val version: StateFlow<Int> = _version.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE node (
                num INTEGER PRIMARY KEY, heard INTEGER, long_name TEXT, short_name TEXT, hardware TEXT, role TEXT,
                lat REAL, lon REAL, altitude INTEGER, battery INTEGER, voltage REAL, snr REAL, hops INTEGER,
                mqtt INTEGER NOT NULL)""",
        )
        db.execSQL(
            """CREATE TABLE packet (
                id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL,
                sender INTEGER NOT NULL, packet_id INTEGER NOT NULL, raw BLOB NOT NULL)""",
        )
        // A radio may hand over again what it had already sent. Packets without a number cannot be told apart.
        db.execSQL("CREATE UNIQUE INDEX packet_once ON packet(sender, packet_id) WHERE packet_id <> 0")
        db.execSQL(
            """CREATE TABLE link (
                a INTEGER NOT NULL, b INTEGER NOT NULL, kind TEXT NOT NULL, snr REAL,
                seen INTEGER NOT NULL, times INTEGER NOT NULL, PRIMARY KEY (a, b, kind)) WITHOUT ROWID""",
        )
        // Each radio has its own channels, so conversations belong to the radio that had them. The peer is null in a channel.
        db.execSQL(
            """CREATE TABLE message (
                id INTEGER PRIMARY KEY AUTOINCREMENT, radio INTEGER NOT NULL, time INTEGER NOT NULL,
                channel INTEGER NOT NULL, peer INTEGER, sender INTEGER NOT NULL, packet_id INTEGER NOT NULL,
                text TEXT NOT NULL, reaction INTEGER NOT NULL, delivery TEXT NOT NULL, unread INTEGER NOT NULL)""",
        )
        db.execSQL("CREATE INDEX message_talk ON message(radio, peer, channel, id)")
        db.execSQL("CREATE TABLE channel (radio INTEGER NOT NULL, idx INTEGER NOT NULL, name TEXT NOT NULL, PRIMARY KEY (radio, idx)) WITHOUT ROWID")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** Stores what the radio [own] received. Returns the message in it, if it has one that is new. */
    fun add(packet: MeshPacket, contents: Contents, own: Int, nowMillis: Long): Message? {
        val time = heardAt(packet, nowMillis)
        val message = change {
            val row = ContentValues().apply {
                put("time", time)
                put("sender", packet.from)
                put("packet_id", packet.id)
                put("raw", MeshPacket.ADAPTER.encode(packet))
            }
            val id = insertWithOnConflict("packet", null, row, SQLiteDatabase.CONFLICT_IGNORE)
            if (id == -1L) return@change null
            execSQL("DELETE FROM packet WHERE id <= ?", arrayOf(id - keptPackets))
            contents.node?.let { put(it) }
            for (link in contents.links) put(link, time)
            contents.receipt?.let { put(it, own) }
            val text = contents.text?.takeIf { packet.from != own && (packet.to == EVERYONE || packet.to == own) } ?: return@change null
            val talk = if (packet.to == EVERYONE) Talk.Channel(packet.channel) else Talk.Private(packet.from)
            val new = Message(0, time, talk, packet.from, text.text, text.isReaction, Delivery.RECEIVED)
            new.copy(id = put(new, own, packet.id))
        }
        return message
    }

    /** Takes in what the radio already knew of the network. */
    fun addNodes(nodes: List<NodeFacts>) = change { for (node in nodes) put(node) }

    /** Stores a message about to be sent, and returns its id. */
    fun addOutgoing(own: Int, talk: Talk, packetId: Int, text: String, nowMillis: Long): Long =
        change { put(Message(0, nowMillis, talk, own, text, isReaction = false, Delivery.SENDING), own, packetId) }

    /** What became of handing the message [id] to the radio. An answer may have come first, and then it stands. */
    fun setHanded(id: Long, delivery: Delivery) = change {
        execSQL("UPDATE message SET delivery = ? WHERE id = ? AND delivery = ?", arrayOf<Any?>(delivery.name, id, Delivery.SENDING.name))
    }

    /** Gives up on answers to what was sent before [before]. */
    fun expire(before: Long) = change {
        val stopped = "UPDATE message SET delivery = ? WHERE time < ? AND delivery = ?"
        execSQL(stopped, arrayOf<Any?>(Delivery.UNCONFIRMED.name, before, Delivery.SENT.name))
        execSQL(stopped, arrayOf<Any?>(Delivery.FAILED.name, before, Delivery.SENDING.name))
    }

    private fun SQLiteDatabase.put(receipt: Receipt, own: Int) {
        val found = rawQuery(
            "SELECT id, peer FROM message WHERE radio = $own AND sender = $own AND packet_id = ${receipt.messageId} AND delivery IN ('SENDING', 'SENT', 'REPEATED')",
            null,
        ).use { if (it.moveToFirst()) it.getLong(0) to it.intOrNull(1) else null }
        val (id, peer) = found ?: return
        val delivery = when {
            // The radio answers for itself when it hears someone repeat the message, or gives up waiting for that.
            receipt.from == own -> when (receipt.error) {
                Routing.Error.NONE -> Delivery.REPEATED
                Routing.Error.MAX_RETRANSMIT -> Delivery.UNCONFIRMED
                else -> Delivery.FAILED
            }
            receipt.from != peer -> return
            receipt.error == Routing.Error.NONE -> Delivery.DELIVERED
            else -> Delivery.FAILED
        }
        execSQL("UPDATE message SET delivery = ? WHERE id = ?", arrayOf<Any?>(delivery.name, id))
    }

    /** Keeps what [node] leaves out, and what is newer than it. */
    private fun SQLiteDatabase.put(node: NodeFacts) {
        val known = rawQuery("SELECT heard FROM node WHERE num = ${node.num}", null).use { if (it.moveToFirst()) it.longOrNull(0) ?: 0L else null }
        val isOld = known != null && (node.heardAt ?: 0) < known
        val row = ContentValues().apply {
            fun note(column: String, value: Any?) {
                when (value) {
                    is String -> put(column, value)
                    is Int -> put(column, value)
                    is Double -> put(column, value)
                    is Float -> put(column, value)
                    is Long -> put(column, value)
                }
            }
            note("long_name", node.longName)
            note("short_name", node.shortName)
            note("hardware", node.hardware)
            note("role", node.role)
            note("lat", node.lat)
            note("lon", node.lon)
            note("altitude", node.altitudeM)
            note("battery", node.battery)
            note("voltage", node.voltage)
            note("heard", node.heardAt)
            note("snr", node.snr)
            note("hops", node.hops)
            put("mqtt", if (node.viaMqtt) 1 else 0)
        }
        when {
            known == null -> insertOrThrow("node", null, row.apply { put("num", node.num) })
            // Something older only fills in what is missing.
            isOld -> for ((column, value) in row.valueSet()) {
                if (column != "mqtt") execSQL("UPDATE node SET $column = ? WHERE num = ${node.num} AND $column IS NULL", arrayOf(value))
            }
            else -> update("node", row, "num = ${node.num}", null)
        }
    }

    private fun SQLiteDatabase.put(link: Link, time: Long) {
        execSQL("INSERT OR IGNORE INTO link VALUES (?, ?, ?, NULL, 0, 0)", arrayOf<Any?>(link.a, link.b, link.kind.name))
        execSQL(
            "UPDATE link SET snr = COALESCE(?, snr), seen = MAX(seen, ?), times = times + 1 WHERE a = ? AND b = ? AND kind = ?",
            arrayOf<Any?>(link.snr, time, link.a, link.b, link.kind.name),
        )
    }

    private fun SQLiteDatabase.put(message: Message, own: Int, packetId: Int): Long = insertOrThrow(
        "message",
        null,
        ContentValues().apply {
            put("radio", own)
            put("time", message.time)
            put("channel", (message.talk as? Talk.Channel)?.index ?: 0)
            put("peer", (message.talk as? Talk.Private)?.node)
            put("sender", message.from)
            put("packet_id", packetId)
            put("text", message.text)
            put("reaction", if (message.isReaction) 1 else 0)
            put("delivery", message.delivery.name)
            put("unread", if (message.delivery == Delivery.RECEIVED) 1 else 0)
        },
    )

    fun setChannels(radio: Int, names: Map<Int, String>) = change {
        delete("channel", "radio = $radio", null)
        for ((index, name) in names) execSQL("INSERT INTO channel VALUES (?, ?, ?)", arrayOf<Any?>(radio, index, name))
    }

    fun channels(radio: Int): Map<Int, String> = query("SELECT idx, name FROM channel WHERE radio = $radio ORDER BY idx") { getInt(0) to getString(1) }.toMap()

    /** Every node, the latest heard first and those never heard last. */
    fun nodes(): List<NodeFacts> = query(
        """SELECT num, heard, long_name, short_name, hardware, role, lat, lon, altitude, battery, voltage, snr, hops, mqtt
            FROM node ORDER BY heard IS NULL, heard DESC, num""",
    ) {
        NodeFacts(
            getInt(0), longOrNull(1), getString(2), getString(3), getString(4), getString(5),
            doubleOrNull(6), doubleOrNull(7), intOrNull(8), intOrNull(9),
            doubleOrNull(10)?.toFloat(), doubleOrNull(11)?.toFloat(), intOrNull(12), getInt(13) == 1,
        )
    }

    /** The links that worked from [since] on, the latest first. */
    fun links(since: Long): List<SeenLink> = query("SELECT a, b, kind, snr, seen, times FROM link WHERE seen >= $since ORDER BY seen DESC") {
        Link.of(getInt(0), getInt(1), LinkKind.valueOf(getString(2)), doubleOrNull(3)?.toFloat())?.let { SeenLink(it, getLong(4), getInt(5)) }
    }.filterNotNull()

    /** The latest [limit] packets, the newest first. */
    fun packets(limit: Int): List<HeardPacket> = query("SELECT id, time, raw FROM packet ORDER BY id DESC LIMIT $limit") {
        HeardPacket(getLong(0), getLong(1), MeshPacket.ADAPTER.decode(getBlob(2)))
    }

    /** The latest [limit] messages of a conversation, the oldest first. */
    fun messages(radio: Int, talk: Talk, limit: Int): List<Message> =
        query("SELECT $MESSAGE FROM message WHERE radio = $radio AND ${talk.condition()} ORDER BY id DESC LIMIT $limit") { message() }.reversed()

    /** The conversations of [radio] that have messages, the latest first. */
    fun conversations(radio: Int): List<Conversation> = query(
        """SELECT $MESSAGE, (SELECT SUM(unread) FROM message AS other
                WHERE other.radio = message.radio AND other.peer IS message.peer AND other.channel = message.channel)
            FROM message WHERE id IN (SELECT MAX(id) FROM message WHERE radio = $radio GROUP BY peer, channel) ORDER BY id DESC""",
    ) { Conversation(message(), getInt(8)) }

    fun setSeen(radio: Int, talk: Talk) {
        // Without a change nobody is told, or reading a conversation would read it again for ever.
        if (query("SELECT 1 FROM message WHERE radio = $radio AND unread = 1 AND ${talk.condition()} LIMIT 1") { }.isEmpty()) return
        change { execSQL("UPDATE message SET unread = 0 WHERE radio = $radio AND ${talk.condition()}") }
    }

    /** Forgets the whole network: nodes, links, packets and messages. */
    fun clear() = change { for (table in listOf("node", "link", "packet", "message")) delete(table, null, null) }

    private fun Talk.condition() = when (this) {
        is Talk.Channel -> "peer IS NULL AND channel = $index"
        is Talk.Private -> "peer = $node"
    }

    /** The message in the current row, read by [MESSAGE]. */
    private fun Cursor.message() = Message(
        getLong(0), getLong(1), intOrNull(3)?.let(Talk::Private) ?: Talk.Channel(getInt(2)), getInt(4), getString(5),
        getInt(6) == 1, Delivery.valueOf(getString(7)),
    )

    private fun <T> query(sql: String, read: Cursor.() -> T): List<T> = readableDatabase.rawQuery(sql, null).use { c ->
        buildList { while (c.moveToNext()) add(c.read()) }
    }

    private fun <T> change(work: SQLiteDatabase.() -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        val result = try {
            db.work().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
        synchronized(_version) { _version.value++ }
        return result
    }

    private companion object {
        const val MESSAGE = "id, time, channel, peer, sender, text, reaction, delivery"
    }
}

private fun Cursor.intOrNull(column: Int) = if (isNull(column)) null else getInt(column)
private fun Cursor.longOrNull(column: Int) = if (isNull(column)) null else getLong(column)
private fun Cursor.doubleOrNull(column: Int) = if (isNull(column)) null else getDouble(column)
