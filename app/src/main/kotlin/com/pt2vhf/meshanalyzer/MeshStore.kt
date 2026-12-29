package com.pt2vhf.meshanalyzer

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.pt2vhf.meshanalyzer.core.Asked
import com.pt2vhf.meshanalyzer.core.Check
import com.pt2vhf.meshanalyzer.core.Contents
import com.pt2vhf.meshanalyzer.core.CoreAccess
import com.pt2vhf.meshanalyzer.core.CoreReaction
import com.pt2vhf.meshanalyzer.core.EVERYONE
import com.pt2vhf.meshanalyzer.core.Link
import com.pt2vhf.meshanalyzer.core.LinkKind
import com.pt2vhf.meshanalyzer.core.KEEP_AWAY_MS
import com.pt2vhf.meshanalyzer.core.KEEP_CHANNEL_MS
import com.pt2vhf.meshanalyzer.core.KEEP_MS
import com.pt2vhf.meshanalyzer.core.MAX_CHANNEL_TRIES
import com.pt2vhf.meshanalyzer.core.MAX_TRIES
import com.pt2vhf.meshanalyzer.core.Mark
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Receipt
import com.pt2vhf.meshanalyzer.core.RepeaterHealth
import com.pt2vhf.meshanalyzer.core.Vital
import com.pt2vhf.meshanalyzer.core.coreHash
import com.pt2vhf.meshanalyzer.core.directSignal
import com.pt2vhf.meshanalyzer.core.heardAt
import com.pt2vhf.meshanalyzer.core.mergeFavorites
import com.pt2vhf.meshanalyzer.core.repeatersIn
import com.pt2vhf.meshanalyzer.core.resendAfter
import com.pt2vhf.meshanalyzer.core.restAfter
import com.pt2vhf.meshanalyzer.core.retryAfter
import com.pt2vhf.meshanalyzer.core.roomAuthor
import com.pt2vhf.meshanalyzer.core.roomHash
import com.pt2vhf.meshanalyzer.core.vitalsIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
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

    /** It did not arrive, and goes again by itself: after a while, or once the one it is for is heard. */
    WAITING,
}

private const val HOUR_MS = 60 * 60_000L

/** How far back a message can be for a MeshCore reaction to find it. */
private const val MAX_REACTED = 1_000

// Trying again would not help with any of these. A key that is missing may still come.
private val hopeless = setOf(
    Routing.Error.TOO_LARGE, Routing.Error.NO_CHANNEL, Routing.Error.BAD_REQUEST, Routing.Error.NOT_AUTHORIZED,
)

/** Why a message goes again. */
enum class Again {
    /** The person asked for it, which gives it all its tries back. */
    BY_HAND,

    /** Its time has come. */
    DUE,

    /** Someone who may take it was just heard. */
    CHANCE,
}

/** Whether a message that the radio answered with [error] would only be refused again. */
fun isHopeless(error: Routing.Error?) = error in hopeless

/** What is kept of the network, each for as long as the person wants. [table] has it, and [time] says how old a row is. */
enum class Kept(val table: String, val time: String) {
    NODES("node", "heard"),
    PACKETS("packet", "time"),
    MESSAGES("message", "time"),
    ROUTES("trace", "time"),
    LINKS("link", "seen"),
    MARKS("waypoint", "seen"),
}

/** A traceroute that was heard: who asked, who answered, and the hops between them. */
data class SeenRoute(val time: Long, val from: Int, val to: Int, val hops: List<Pair<Int, Int>>)

data class Message(
    val id: Long,
    val time: Long,
    val talk: Talk,
    val from: Int,
    val text: String,
    val isReaction: Boolean,
    val delivery: Delivery,
    val packetId: Int = 0,
    /** The stored packet with the latest answer to it; null when none came. */
    val receipt: Long? = null,
    /** How many times it was sent; 0 is one that still waits for its radio. */
    val tries: Int = 1,
    /** When it goes again, while it is [Delivery.WAITING]. */
    val dueAt: Long? = null,
    /** When it was sent by the clock of who wrote it, in seconds, where that is part of what names it. */
    val stamp: Long? = null,
    /** The message that this reaction is to; null when it is not known here. */
    val target: Long? = null,
)

/** The latest message of a conversation, and how many were not seen yet. */
data class Conversation(val latest: Message, val unread: Int)

/** The middle SNR and RSSI of [count] packets heard straight from a node. */
data class HeardLink(val count: Int, val snr: Float, val rssi: Int)

private const val MAX_HEARD = 5_000

/** [isBlocked] is one with what a blocked node wrote, which is not to be shown. */
data class HeardPacket(val id: Long, val time: Long, val packet: MeshPacket, val isBlocked: Boolean = false)

/** [seenAt] is when it was last known to work. */
data class SeenLink(val link: Link, val seenAt: Long, val times: Int)

/**
 * The network as the radio hears it: nodes, links, packets and messages. All of it stays on this phone. Calls block; keep
 * them off the main thread.
 */
class MeshStore(private val context: Context, @Volatile var keptPackets: Int = 100_000, name: String = "mesh.db") : SQLiteOpenHelper(context, name, null, VERSION) {
    /** Whether messages that do not arrive are sent again. */
    @Volatile
    var keepsUndelivered = true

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
        onUpgrade(db, 1, VERSION)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) upgradeTo2(db)
        if (oldVersion < 3) upgradeTo3(db)
        if (oldVersion < 4) upgradeTo4(db)
        if (oldVersion < 5) upgradeTo5(db)
        // Those the person does not want to read, with the name each had then.
        if (oldVersion < 6) db.execSQL("CREATE TABLE blocked (num INTEGER PRIMARY KEY, name TEXT, core INTEGER NOT NULL)")
        // Whether only those who were given the key can read the channel.
        db.execSQL("ALTER TABLE channel ADD COLUMN own_key INTEGER NOT NULL DEFAULT 0")
    }

    private fun upgradeTo5(db: SQLiteDatabase) {
        // When it was first sent, leaving out the time without the radio since; when the person last asked for it, if not when it
        // was written; whether the radio took it at least once; and how many sends were only because someone was heard.
        db.execSQL("ALTER TABLE message ADD COLUMN first INTEGER")
        db.execSQL("ALTER TABLE message ADD COLUMN began INTEGER")
        db.execSQL("UPDATE message SET first = time")
        db.execSQL("ALTER TABLE message ADD COLUMN aired INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE message ADD COLUMN chances INTEGER NOT NULL DEFAULT 0")
        // When the person erased the node, or 0. It leaves its name for the conversations, and comes back when it is heard after that.
        db.execSQL("ALTER TABLE node ADD COLUMN gone INTEGER NOT NULL DEFAULT 0")
        // The erased nodes that each radio still has to forget.
        db.execSQL("CREATE TABLE removal (radio INTEGER NOT NULL, num INTEGER NOT NULL, PRIMARY KEY (radio, num)) WITHOUT ROWID")
    }

    private fun upgradeTo4(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE message ADD COLUMN stamp INTEGER")
        db.execSQL("ALTER TABLE message ADD COLUMN target INTEGER")
        // The rooms that the person has entered, and what each lets this radio do. Their passwords are not kept.
        db.execSQL("CREATE TABLE room (radio INTEGER NOT NULL, num INTEGER NOT NULL, access TEXT NOT NULL, PRIMARY KEY (radio, num)) WITHOUT ROWID")
    }

    private fun upgradeTo3(db: SQLiteDatabase) {
        // When it goes again, and whether it is sent only once.
        db.execSQL("ALTER TABLE message ADD COLUMN due INTEGER")
        db.execSQL("ALTER TABLE message ADD COLUMN once INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX packet_sender ON packet(sender, time)")
        // The hours in which each node gave a sign of life. Those of 0 are the hours in which anything was heard at all.
        db.execSQL("CREATE TABLE sign (num INTEGER NOT NULL, hour INTEGER NOT NULL, PRIMARY KEY (num, hour)) WITHOUT ROWID")
        db.execSQL("INSERT OR IGNORE INTO sign SELECT sender, time / $HOUR_MS FROM packet UNION SELECT 0, time / $HOUR_MS FROM packet")
    }

    private fun upgradeTo2(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE node ADD COLUMN placed INTEGER")
        db.execSQL("ALTER TABLE node ADD COLUMN has_key INTEGER")
        // When it was last sent, how many times, and the packet that answered.
        db.execSQL("ALTER TABLE message ADD COLUMN tried INTEGER")
        db.execSQL("ALTER TABLE message ADD COLUMN tries INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE message ADD COLUMN receipt INTEGER")
        // Each time a message is sent it is another packet, and an answer to any of them will do.
        db.execSQL("CREATE TABLE sent (packet_id INTEGER NOT NULL, message INTEGER NOT NULL, PRIMARY KEY (packet_id, message)) WITHOUT ROWID")
        db.execSQL("INSERT INTO sent SELECT DISTINCT packet_id, id FROM message WHERE delivery <> 'RECEIVED'")
        // What the person wrote of a node, which stays when the node is forgotten.
        db.execSQL("CREATE TABLE note (num INTEGER PRIMARY KEY, nickname TEXT, favorite INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE radio_favorite (radio INTEGER NOT NULL, num INTEGER NOT NULL, PRIMARY KEY (radio, num)) WITHOUT ROWID")
        db.execSQL(
            """CREATE TABLE asked (
                node INTEGER NOT NULL, kind TEXT NOT NULL, told INTEGER, sent INTEGER, answered INTEGER,
                due INTEGER NOT NULL DEFAULT 0, tries INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (node, kind)) WITHOUT ROWID""",
        )
        db.execSQL("CREATE TABLE trace (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, a INTEGER NOT NULL, b INTEGER NOT NULL, hops TEXT NOT NULL)")
        db.execSQL(
            """CREATE TABLE waypoint (
                id INTEGER PRIMARY KEY, sender INTEGER NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL,
                lat REAL NOT NULL, lon REAL NOT NULL, expires INTEGER, seen INTEGER NOT NULL)""",
        )
    }

    /** Stores what the radio [own] received. Returns the message in it, if it has one that is new and not from someone blocked. */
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
            for (node in contents.others) put(node)
            for (link in contents.links) put(link, time)
            // Who is in a route or is someone's neighbour was heard by another node, and whoever repeated it by this radio.
            val seen = contents.links.filter { it.kind != LinkKind.MQTT }.flatMap { listOf(it.a, it.b) } - own
            for (num in (seen + packet.from).toSet() + 0) {
                if (num != EVERYONE) execSQL("INSERT OR IGNORE INTO sign VALUES ($num, ${time / HOUR_MS})")
            }
            contents.receipt?.let { put(it, own, id, nowMillis) }
            contents.mark?.let { put(it, time) }
            for (check in Check.entries) if (check.ask == contents.told && check != Check.PRESENCE) {
                note(packet.from, check)
                execSQL("UPDATE asked SET told = MAX(COALESCE(told, 0), ?) WHERE node = ? AND kind = ?", arrayOf<Any?>(time, packet.from, check.name))
            }
            if (contents.route.isNotEmpty()) {
                execSQL(
                    "INSERT INTO trace (time, a, b, hops) VALUES (?, ?, ?, ?)",
                    arrayOf<Any?>(time, packet.from, packet.to, contents.route.joinToString(",") { "${it.a}:${it.b}" }),
                )
            }
            val text = contents.text?.takeIf { packet.from != own && (packet.to == EVERYONE || packet.to == own) } ?: return@change null
            val talk = if (packet.to == EVERYONE) Talk.Channel(packet.channel) else Talk.Private(packet.from)
            val target = text.target?.let { messageOf(own, talk, it) } ?: text.coreReaction?.let { reacted(own, talk, it, isRoom = text.author != null) }
            val emoji = text.coreReaction?.emoji?.takeIf { target != null }
            val new = Message(
                0, time, talk, text.author ?: packet.from, emoji ?: text.text, text.isReaction || emoji != null, Delivery.RECEIVED,
                stamp = text.stamp, target = target,
            )
            // Whoever does not know that it arrived may react again.
            if (target != null && reaction(target, new.from, new.text) != null) null else new.copy(id = put(new, own, packet.id)).takeIf { longIn("SELECT 1 WHERE ${new.from} IN ($BLOCKED) OR ${packet.from} IN ($BLOCKED)") == null }
        }
        return message
    }

    /** The message in [talk] that came or went as the packet [packetId]. */
    private fun SQLiteDatabase.messageOf(own: Int, talk: Talk, packetId: Int): Long? = longIn(
        """SELECT id FROM message WHERE radio = $own AND ${talk.condition()} AND reaction = 0
            AND (packet_id = $packetId OR id IN (SELECT message FROM sent WHERE packet_id = $packetId)) ORDER BY id DESC LIMIT 1""",
    )

    /** The message in [talk] that [reaction] names. In a room the same text from two people is told apart by who wrote it. */
    private fun SQLiteDatabase.reacted(own: Int, talk: Talk, reaction: CoreReaction, isRoom: Boolean): Long? =
        rawQuery("SELECT id, text, stamp, sender FROM message WHERE radio = $own AND ${talk.condition()} AND reaction = 0 ORDER BY id DESC LIMIT $MAX_REACTED", null).use { c ->
            while (c.moveToNext()) {
                val hash = if (isRoom) roomHash(c.getString(1)) else c.longOrNull(2)?.let { coreHash(c.getString(1), it) }
                val isTheirs = !isRoom || reaction.author.equals(roomAuthor(c.getInt(3)), ignoreCase = true)
                if (hash == reaction.hash && isTheirs) return c.getLong(0)
            }
            null
        }

    private fun SQLiteDatabase.reaction(target: Long, from: Int, emoji: String): Long? =
        longIn("SELECT id FROM message WHERE target = $target AND sender = $from AND text = ?", emoji)

    private fun SQLiteDatabase.longIn(sql: String, vararg with: String): Long? = rawQuery(sql, with).use { if (it.moveToFirst()) it.getLong(0) else null }

    /** Takes in what the radio already knew of the network. */
    fun addNodes(nodes: List<NodeFacts>) = change { for (node in nodes) put(node) }

    private fun SQLiteDatabase.note(node: Int, check: Check) =
        execSQL("INSERT OR IGNORE INTO asked (node, kind) VALUES (?, ?)", arrayOf<Any?>(node, check.name))

    /** Takes note that [node] is being asked, so that it is not asked again even if the app closes before the answer. */
    fun setAsked(node: Int, check: Check, nowMillis: Long) = change {
        note(node, check)
        execSQL("UPDATE asked SET sent = ?, due = ? WHERE node = ? AND kind = ?", arrayOf<Any?>(nowMillis, nowMillis + retryAfter(check, 1), node, check.name))
    }

    /** What came of asking. Being heard again makes the count of silences start over. */
    fun setAnswered(node: Int, check: Check, answered: Boolean, nowMillis: Long) = change {
        val tries = if (answered) 0 else (asked().find { it.node == node && it.check == check }?.tries ?: 0) + 1
        val due = nowMillis + if (answered) restAfter(check) else retryAfter(check, tries)
        execSQL(
            "UPDATE asked SET tries = ?, due = ?, answered = COALESCE(?, answered) WHERE node = ? AND kind = ?",
            arrayOf<Any?>(tries, due, nowMillis.takeIf { answered }, node, check.name),
        )
    }

    fun asked(): List<Asked> = query(
        "SELECT node, kind, told, sent, due, CASE WHEN kind = 'PRESENCE' AND (SELECT heard FROM node WHERE num = asked.node) > sent THEN 0 ELSE tries END FROM asked",
    ) { Asked(getInt(0), Check.valueOf(getString(1)), longOrNull(2), longOrNull(3), getLong(4), getInt(5)) }

    /** Stores a message about to be sent, and returns its id. One sent [once] does not go again by itself. */
    fun addOutgoing(own: Int, talk: Talk, packetId: Int, text: String, nowMillis: Long, once: Boolean = false, stamp: Long? = null): Long = change {
        put(Message(0, nowMillis, talk, own, text, isReaction = false, Delivery.SENDING, stamp = stamp), own, packetId).also {
            setSent(it, packetId)
            execSQL("UPDATE message SET first = $nowMillis, once = ${if (once) 1 else 0} WHERE id = $it")
        }
    }

    /** Stores a message to go once [own] connects, and returns its id. */
    fun addUnsent(own: Int, talk: Talk, text: String, nowMillis: Long): Long = change {
        put(Message(0, nowMillis, talk, own, text, isReaction = false, Delivery.WAITING), own, 0).also { execSQL("UPDATE message SET tries = 0, due = 0 WHERE id = $it") }
    }

    /** Stores a reaction to [to] about to be sent, and returns its id; null when the same one was already made. */
    fun addReaction(own: Int, to: Message, packetId: Int, emoji: String, nowMillis: Long, stamp: Long? = null): Long? = change {
        if (reaction(to.id, own, emoji) != null) return@change null
        put(Message(0, nowMillis, to.talk, own, emoji, isReaction = true, Delivery.SENDING, stamp = stamp, target = to.id), own, packetId).also { setSent(it, packetId) }
    }

    private fun SQLiteDatabase.setSent(message: Long, packetId: Int) =
        execSQL("INSERT OR IGNORE INTO sent VALUES (?, ?)", arrayOf<Any?>(packetId, message))

    /** The message [id] is about to be sent again, as the packet [packetId]. */
    fun setSentAgain(id: Long, packetId: Int, why: Again, nowMillis: Long, stamp: Long? = null) = change {
        val count = when (why) {
            Again.BY_HAND -> "tries = 1, chances = 0, first = $nowMillis, began = $nowMillis"
            Again.DUE -> "tries = tries + 1, first = COALESCE(first, $nowMillis)"
            Again.CHANCE -> "tries = MAX(tries, 1), chances = chances + (tries > 0), first = COALESCE(first, $nowMillis)"
        }
        execSQL(
            "UPDATE message SET delivery = ?, packet_id = ?, tried = ?, $count, receipt = NULL, stamp = COALESCE(?, stamp) WHERE id = ?",
            arrayOf<Any?>(Delivery.SENDING.name, packetId, nowMillis, stamp, id),
        )
        setSent(id, packetId)
    }

    /**
     * What became of handing the message [id] to the radio. An answer may have come first, and then it stands. A message that
     * FAILED here was not transmitted; it goes again later, unless [isFinal] says that it would only fail again.
     */
    fun setHanded(id: Long, delivery: Delivery, nowMillis: Long, isFinal: Boolean = false) = change {
        if (delivery == Delivery.SENT) execSQL("UPDATE message SET aired = 1 WHERE id = $id")
        if (delivery == Delivery.FAILED && !isFinal) giveUp(delivery, nowMillis, "id = $id AND delivery = 'SENDING'")
        else execSQL("UPDATE message SET delivery = ? WHERE id = ? AND delivery = ?", arrayOf<Any?>(delivery.name, id, Delivery.SENDING.name))
    }

    /**
     * The messages that meet [condition] did not arrive: those that still can are sent again later, and the others become
     * [end]. In a channel that is when nobody was heard repeating them. For [counts], see [tooLate].
     */
    private fun SQLiteDatabase.giveUp(end: Delivery, nowMillis: Long, condition: String, counts: String = "1") {
        if (!keepsUndelivered) return execSQL("UPDATE message SET delivery = '${end.name}' WHERE $condition")
        val canWait = "reaction = 0 AND once = 0 AND tries < CASE WHEN peer IS NULL THEN $MAX_CHANNEL_TRIES ELSE $MAX_TRIES END AND NOT ${tooLate(nowMillis, counts)}"
        fun after(inChannel: Boolean, tries: Int) = (1..<tries).joinToString(" ", "CASE tries ", " END") { "WHEN $it THEN ${nowMillis + resendAfter(it, inChannel)}" }
        val due = "CASE WHEN peer IS NULL THEN ${after(true, MAX_CHANNEL_TRIES)} ELSE ${after(false, MAX_TRIES)} END"
        execSQL("UPDATE message SET due = $due, delivery = CASE WHEN $canWait THEN 'WAITING' ELSE '${end.name}' END WHERE $condition")
    }

    /** Whether it has been long enough: the time with its radio, for the messages where that [counts], and all of it for any. */
    private fun tooLate(nowMillis: Long, counts: String = "1") =
        "($counts AND COALESCE(first, $nowMillis) < CASE WHEN peer IS NULL THEN ${nowMillis - KEEP_CHANNEL_MS} ELSE ${nowMillis - KEEP_MS} END " +
            "OR COALESCE(began, time) < ${nowMillis - KEEP_AWAY_MS})"

    /** Leaves out of the time that the messages of [radio] have waited the [away] that it was not here, also of one cut short on its way. */
    fun waitLonger(radio: Int, away: Long, nowMillis: Long) = change {
        execSQL("UPDATE message SET first = MIN(first + $away, $nowMillis) WHERE radio = $radio AND delivery IN ('WAITING', 'SENDING', 'SENT', 'REPEATED')")
    }

    /** Makes everything that waits for [radio] due, as after a long time without it there is no reason to wait more. */
    fun bringForward(radio: Int, nowMillis: Long) =
        change { execSQL("UPDATE message SET due = $nowMillis WHERE radio = $radio AND delivery = 'WAITING' AND due > $nowMillis") }

    /** How many messages still wait to go through [radio], or are on their way with nothing heard of them. */
    fun countWaiting(radio: Int): Int =
        query("SELECT COUNT(*) FROM message WHERE radio = $radio AND reaction = 0 AND once = 0 AND delivery IN ('WAITING', 'SENDING')") { getInt(0) }.single()

    /**
     * Gives up on answers to what was sent before [before], and on what has waited for too long. The time only counts for the
     * messages of the [connected] radio, up to a point.
     */
    fun expire(before: Long, nowMillis: Long, connected: Int?) = change {
        val old = "COALESCE(tried, time) < $before"
        val counts = "radio IS ${connected ?: "NULL"}"
        giveUp(Delivery.UNCONFIRMED, nowMillis, "$old AND delivery = 'SENT'", counts)
        giveUp(Delivery.FAILED, nowMillis, "$old AND delivery = 'SENDING'", counts)
        // Someone repeated it, but the one it is for did not confirm. In a channel that is all there is to know.
        if (keepsUndelivered) giveUp(Delivery.UNCONFIRMED, nowMillis, "$old AND delivery = 'REPEATED' AND peer IS NOT NULL AND NOT ${tooLate(nowMillis, counts)}", counts)
        // One that still waits for its radio was never sent, so it does not count as sent again.
        val isOver = tooLate(nowMillis, counts)
        stopWaiting(if (keepsUndelivered) isOver else "(tries > 0 OR $isOver)")
    }

    private fun SQLiteDatabase.stopWaiting(condition: String) =
        execSQL("UPDATE message SET delivery = CASE WHEN aired = 0 THEN 'FAILED' ELSE 'UNCONFIRMED' END WHERE delivery = 'WAITING' AND $condition")

    /** What waits in [talk], in the order it was written; only what is due by [dueBy], when given. */
    fun waiting(radio: Int, talk: Talk, dueBy: Long? = null): List<Message> {
        val due = dueBy?.let { " AND COALESCE(due, 0) <= $it" }.orEmpty()
        return query("SELECT $MESSAGE FROM message WHERE radio = $radio AND ${talk.condition()} AND delivery = 'WAITING'$due ORDER BY id") { message() }
    }

    /** The channels of [radio] where something waits. */
    fun waitingChannels(radio: Int): List<Talk> =
        query("SELECT DISTINCT channel FROM message WHERE radio = $radio AND peer IS NULL AND delivery = 'WAITING'") { Talk.Channel(getInt(0)) }

    /** The conversation whose waiting message has been due for the longest. */
    fun nextDue(radio: Int, nowMillis: Long): Talk? = query(
        "SELECT $MESSAGE FROM message WHERE radio = $radio AND delivery = 'WAITING' AND COALESCE(due, 0) <= $nowMillis ORDER BY COALESCE(due, 0), id LIMIT 1",
    ) { message().talk }.firstOrNull()

    /** The person no longer wants the message [id] to go by itself. */
    fun stopWaiting(id: Long) = change { stopWaiting("id = $id") }

    fun delivery(id: Long): Delivery? = query("SELECT delivery FROM message WHERE id = $id") { Delivery.valueOf(getString(0)) }.firstOrNull()

    private fun SQLiteDatabase.put(receipt: Receipt, own: Int, packet: Long, nowMillis: Long) {
        val found = rawQuery(
            """SELECT id, peer, delivery, packet_id FROM message WHERE radio = $own AND sender = $own AND delivery NOT IN ('RECEIVED', 'DELIVERED')
                AND id IN (SELECT message FROM sent WHERE packet_id = ${receipt.messageId})""",
            null,
        ).use { if (it.moveToFirst()) Sent(it.getLong(0), it.intOrNull(1), Delivery.valueOf(it.getString(2)), it.getInt(3)) else null } ?: return
        val arrived = receipt.from == found.peer && receipt.error == Routing.Error.NONE
        // Only the good news still counts once it was given up on, or when it is about an earlier try.
        if (!arrived && (found.delivery !in listOf(Delivery.SENDING, Delivery.SENT, Delivery.REPEATED) || receipt.messageId != found.packetId)) return
        execSQL("UPDATE message SET receipt = $packet WHERE id = ${found.id}")
        fun become(delivery: Delivery) = execSQL("UPDATE message SET delivery = ? WHERE id = ?", arrayOf<Any?>(delivery.name, found.id))
        when {
            arrived -> become(Delivery.DELIVERED)
            // The radio answers for itself when it hears someone repeat the message, or gives up waiting for that.
            receipt.from == own && receipt.error == Routing.Error.NONE -> become(Delivery.REPEATED)
            receipt.from != own && receipt.from != found.peer -> Unit
            receipt.error in hopeless -> become(Delivery.FAILED)
            else -> giveUp(
                if (receipt.error == Routing.Error.MAX_RETRANSMIT) Delivery.UNCONFIRMED else Delivery.FAILED, nowMillis, "id = ${found.id}",
            )
        }
    }

    private class Sent(val id: Long, val peer: Int?, val delivery: Delivery, val packetId: Int)

    /** Someone who marks a place again changes it, and takes it off by making it end. */
    private fun SQLiteDatabase.put(mark: Mark, time: Long) = execSQL(
        "INSERT OR REPLACE INTO waypoint VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        arrayOf<Any?>(mark.id, mark.from, mark.name, mark.description, mark.lat, mark.lon, mark.expiresAt, time),
    )

    /** The marked places that still stand, told from [since] on. */
    fun marks(since: Long, nowMillis: Long): List<Mark> =
        query("SELECT id, sender, name, description, lat, lon, expires FROM waypoint WHERE seen >= $since AND (expires IS NULL OR expires > $nowMillis) AND sender NOT IN ($BLOCKED)") {
            Mark(getInt(0), getInt(1), getString(2), getString(3), getDouble(4), getDouble(5), longOrNull(6))
        }

    /** The traceroutes heard from [since] on, the latest first. */
    fun routes(since: Long): List<SeenRoute> = query("SELECT time, a, b, hops FROM trace WHERE time >= $since ORDER BY id DESC LIMIT 2000") {
        SeenRoute(getLong(0), getInt(1), getInt(2), getString(3).split(',').map { hop -> hop.split(':').let { (a, b) -> a.toInt() to b.toInt() } })
    }

    fun setNickname(node: Int, nickname: String?) = change {
        execSQL("INSERT OR IGNORE INTO note (num) VALUES ($node)")
        execSQL("UPDATE note SET nickname = ? WHERE num = $node", arrayOf<Any?>(nickname))
    }

    fun setFavorite(node: Int, favorite: Boolean) = change { putFavorite(node, favorite) }

    /**
     * What [node] writes, and has written, is hidden until it is unblocked. It goes on in the map and in the lists, and what
     * waited to be sent to it stops waiting.
     */
    fun setBlocked(node: Int, blocked: Boolean) = change {
        if (blocked) {
            execSQL(
                "INSERT OR IGNORE INTO blocked SELECT ids.num, long_name, COALESCE(hardware LIKE 'MeshCore%', 0) FROM (SELECT $node AS num) AS ids LEFT JOIN node ON node.num = ids.num",
            )
            stopWaiting("peer = $node")
        } else {
            execSQL("DELETE FROM blocked WHERE num = $node OR core = 1 AND name = (SELECT long_name FROM node WHERE num = $node AND hardware LIKE 'MeshCore%')")
        }
    }

    /** The nodes that the person blocked, with the name each had then. */
    fun blocked(): Map<Int, String?> = query("SELECT num, name FROM blocked ORDER BY name, num") { getInt(0) to getString(1) }.toMap()

    /** Every number that those in [blocked] go by. */
    fun hidden(): Set<Int> = query(BLOCKED) { getInt(0) }.toSet()

    private fun SQLiteDatabase.putFavorite(node: Int, favorite: Boolean) {
        execSQL("INSERT OR IGNORE INTO note (num) VALUES ($node)")
        execSQL("UPDATE note SET favorite = ${if (favorite) 1 else 0} WHERE num = $node")
    }

    /**
     * Brings the favorites here and those of [radio] together, [known] being the nodes it knows and [favorites] its own.
     * Returns what is left to change on the radio.
     */
    fun joinFavorites(radio: Int, known: Set<Int>, favorites: Set<Int>): Map<Int, Boolean> = change {
        val erased = query("SELECT num FROM node WHERE gone > 0") { getInt(0) }.toSet()
        joinFavoritesOf(radio, known - erased, favorites - erased)
    }

    private fun SQLiteDatabase.joinFavoritesOf(radio: Int, known: Set<Int>, favorites: Set<Int>): Map<Int, Boolean> {
        val local = query("SELECT num FROM note WHERE favorite = 1") { getInt(0) }.toSet()
        val base = query("SELECT num FROM radio_favorite WHERE radio = $radio") { getInt(0) }.toSet()
        // A node the radio has forgotten was not taken off by anyone.
        val merged = mergeFavorites(local, base intersect known, favorites)
        for (node in merged - local) putFavorite(node, true)
        for (node in local - merged) putFavorite(node, false)
        execSQL("DELETE FROM radio_favorite WHERE radio = $radio")
        for (node in favorites) execSQL("INSERT INTO radio_favorite VALUES ($radio, $node)")
        return known.filter { it != radio && (it in merged) != (it in favorites) }.associateWith { it in merged }
    }

    /** The radio took the change. */
    fun setRadioFavorite(radio: Int, node: Int, favorite: Boolean) = change {
        if (favorite) execSQL("INSERT OR IGNORE INTO radio_favorite VALUES ($radio, $node)")
        else execSQL("DELETE FROM radio_favorite WHERE radio = $radio AND num = $node")
    }

    /** Keeps what [node] leaves out, and what is newer than it. */
    private fun SQLiteDatabase.put(node: NodeFacts) {
        val (known, gone) = rawQuery("SELECT heard, gone FROM node WHERE num = ${node.num}", null)
            .use { if (it.moveToFirst()) (it.longOrNull(0) ?: 0L) to it.getLong(1) else null to 0L }
        if (gone > 0) {
            // The radio may still have it from before.
            if ((node.heardAt ?: 0) <= gone) return
            execSQL("UPDATE node SET gone = 0 WHERE num = ${node.num}")
            execSQL("DELETE FROM removal WHERE num = ${node.num}")
        }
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
            note("placed", node.placedAt)
            if (node.hasKey) put("has_key", 1)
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
            put("stamp", message.stamp)
            put("target", message.target)
        },
    )

    fun setChannels(radio: Int, channels: Map<Int, ChannelFacts>) = change {
        delete("channel", "radio = $radio", null)
        for ((index, channel) in channels) execSQL("INSERT INTO channel VALUES (?, ?, ?, ?)", arrayOf<Any?>(radio, index, channel.name, if (channel.hasOwnKey) 1 else 0))
    }

    fun channels(radio: Int): Map<Int, ChannelFacts> =
        query("SELECT idx, name, own_key FROM channel WHERE radio = $radio ORDER BY idx") { getInt(0) to ChannelFacts(getString(1), getInt(2) == 1) }.toMap()

    /** The rooms that the person is in with [radio]. */
    fun rooms(radio: Int): Map<Int, CoreAccess> = query("SELECT num, access FROM room WHERE radio = $radio") { getInt(0) to CoreAccess.valueOf(getString(1)) }.toMap()

    /** Null is out of the room. */
    fun setRoom(radio: Int, room: Int, access: CoreAccess?) = change {
        if (access == null) execSQL("DELETE FROM room WHERE radio = $radio AND num = $room")
        else execSQL("INSERT OR REPLACE INTO room VALUES ($radio, $room, ?)", arrayOf(access.name))
    }

    /** What the node [num] calls itself. */
    fun nameOf(num: Int): String? = query("SELECT long_name FROM node WHERE num = $num") { getString(0) }.firstOrNull()

    /**
     * Forgets [nodes], with their links, routes, nicknames and stars, until each is heard again. What waited to be sent to them
     * stops waiting. Their conversations stay unless [withTalks], and [radio], when given, still has to forget them.
     */
    fun erase(nodes: Collection<Int>, radio: Int?, withTalks: Boolean, nowMillis: Long) = change {
        for (num in nodes) {
            execSQL(
                """UPDATE node SET gone = $nowMillis, heard = NULL, lat = NULL, lon = NULL, altitude = NULL, battery = NULL, voltage = NULL,
                    snr = NULL, hops = NULL, placed = NULL, has_key = NULL, mqtt = 0 WHERE num = $num""",
            )
            execSQL("DELETE FROM link WHERE a = $num OR b = $num")
            // Each hop is "a:b", with a comma between them.
            execSQL("DELETE FROM trace WHERE a = $num OR b = $num OR ',' || REPLACE(hops, ':', ',') || ',' LIKE '%,$num,%'")
            execSQL("DELETE FROM asked WHERE node = $num")
            for (table in listOf("sign", "note", "radio_favorite", "room")) execSQL("DELETE FROM $table WHERE num = $num")
            stopWaiting("peer = $num")
            if (withTalks) execSQL("DELETE FROM message WHERE peer = $num")
            if (radio != null) execSQL("INSERT OR IGNORE INTO removal VALUES ($radio, $num)")
        }
        if (withTalks) execSQL("DELETE FROM sent WHERE message NOT IN (SELECT id FROM message)")
    }

    /** The erased nodes that [radio] still has to forget. */
    fun toForget(radio: Int): List<Int> = query("SELECT num FROM removal WHERE radio = $radio") { getInt(0) }

    fun setForgotten(radio: Int, node: Int) = change { execSQL("DELETE FROM removal WHERE radio = $radio AND num = $node") }

    /** Every node, the latest heard first and those never heard last. The erased ones only have their names. */
    fun nodes(withErased: Boolean = false): List<NodeFacts> = query(
        """SELECT node.num, heard, long_name, short_name, hardware, role, lat, lon, altitude, battery, voltage, snr, hops, mqtt,
                placed, has_key, nickname, favorite, answered, CASE WHEN heard > sent THEN 0 ELSE tries END
            FROM node LEFT JOIN note ON note.num = node.num LEFT JOIN asked ON asked.node = node.num AND asked.kind = 'PRESENCE'
            ${if (withErased) "" else "WHERE gone = 0"}
            ORDER BY heard IS NULL, heard DESC, node.num""",
    ) {
        NodeFacts(
            getInt(0), longOrNull(1), getString(2), getString(3), getString(4), getString(5),
            doubleOrNull(6), doubleOrNull(7), intOrNull(8), intOrNull(9),
            doubleOrNull(10)?.toFloat(), doubleOrNull(11)?.toFloat(), intOrNull(12), getInt(13) == 1,
            longOrNull(14), getInt(15) == 1, getString(16), getInt(17) == 1, longOrNull(18), getInt(19),
        )
    }

    /** The links that worked from [since] on, the latest first. */
    fun links(since: Long): List<SeenLink> = query("SELECT a, b, kind, snr, seen, times FROM link WHERE seen >= $since ORDER BY seen DESC") {
        Link.of(getInt(0), getInt(1), LinkKind.valueOf(getString(2)), doubleOrNull(3)?.toFloat())?.let { SeenLink(it, getLong(4), getInt(5)) }
    }.filterNotNull()

    /** The latest [limit] packets, the newest first. */
    fun packets(limit: Int): List<HeardPacket> = query(
        """SELECT id, time, raw, sender IN ($BLOCKED) OR packet_id <> 0 AND packet_id IN (SELECT packet_id FROM message WHERE sender IN ($BLOCKED))
            FROM packet ORDER BY id DESC LIMIT $limit""",
    ) {
        val packet = MeshPacket.ADAPTER.decode(getBlob(2))
        HeardPacket(getLong(0), getLong(1), packet, getInt(3) == 1 && packet.decoded?.portnum in written)
    }

    /** What [node] told of itself and how it was heard from [since] on, as long as its packets are kept. */
    fun vitals(node: Int, own: Int, since: Long): Map<Vital, List<Pair<Long, Float>>> =
        query("SELECT time, raw FROM packet WHERE sender = $node AND time >= $since ORDER BY time") { getLong(0) to vitalsIn(MeshPacket.ADAPTER.decode(getBlob(1)), own) }
            .flatMap { (time, told) -> told.map { (vital, value) -> vital to (time to value) } }.groupBy({ it.first }, { it.second })

    /** How this radio has heard [node], with nobody in between, from [since] on: the middle of what was heard, as long as its packets are kept. */
    fun heardLink(node: Int, since: Long): HeardLink {
        val signals = query("SELECT raw FROM packet WHERE sender = $node AND time >= $since ORDER BY id DESC LIMIT $MAX_HEARD") { directSignal(MeshPacket.ADAPTER.decode(getBlob(0))) }.filterNotNull()
        if (signals.isEmpty()) return HeardLink(0, 0f, 0)
        return HeardLink(signals.size, signals.map { it.first }.sorted()[signals.size / 2], signals.map { it.second }.sorted()[signals.size / 2])
    }

    /** How the repeaters have done from [since] on. */
    fun repeaters(since: Long): List<RepeaterHealth> {
        val signs = query("SELECT num, hour FROM sign WHERE hour >= ${since / HOUR_MS}") { getInt(0) to getLong(1) }.groupBy({ it.first }, { it.second })
        val firsts = query("SELECT num, MIN(hour) FROM sign GROUP BY num") { getInt(0) to getLong(1) }.toMap()
        val middles = routes(since).map { route -> route.hops.flatMap { listOf(it.first, it.second) }.toSet() - route.from - route.to }
        return repeatersIn(nodes(), signs.mapValues { it.value.toSet() }, firsts, middles)
    }

    /** Forgets the signs of life from before [before]. */
    fun forgetSigns(before: Long) = change { execSQL("DELETE FROM sign WHERE hour < ${before / HOUR_MS}") }

    /** The packet stored in the row [id], while it is kept. */
    fun packet(id: Long): HeardPacket? = query("SELECT id, time, raw FROM packet WHERE id = $id") {
        HeardPacket(getLong(0), getLong(1), MeshPacket.ADAPTER.decode(getBlob(2)))
    }.firstOrNull()

    /** The packet that brought [message], or the answer to it. */
    fun packetOf(message: Message): HeardPacket? = if (message.delivery != Delivery.RECEIVED) message.receipt?.let(::packet) else {
        query("SELECT id FROM packet WHERE sender = ${(message.talk as? Talk.Private)?.node ?: message.from} AND packet_id = ${message.packetId} AND packet_id <> 0") { getLong(0) }.firstOrNull()?.let(::packet)
    }

    /**
     * The latest [limit] messages of a conversation, or more to reach the message [from], the oldest first. A reaction to one
     * that is still here is not among them, but in [reactions].
     */
    fun messages(radio: Int, talk: Talk, limit: Int, from: Long? = null): List<Message> {
        val where = "radio = $radio AND ${talk.condition()} AND $SHOWN AND (target IS NULL OR target NOT IN (SELECT id FROM message))"
        val latest = "SELECT id FROM message WHERE $where ORDER BY id DESC LIMIT $limit"
        val older = from?.let { " OR id >= $it" }.orEmpty()
        return query("SELECT $MESSAGE FROM message WHERE $where AND (id IN ($latest)$older) ORDER BY id") { message() }
    }

    /** The reactions in a conversation, by the message each is to. */
    fun reactions(radio: Int, talk: Talk): Map<Long, List<Message>> =
        query("SELECT $MESSAGE FROM message WHERE radio = $radio AND ${talk.condition()} AND $SHOWN AND target IS NOT NULL ORDER BY id") { message() }.groupBy { it.target!! }

    fun message(id: Long): Message? = query("SELECT $MESSAGE FROM message WHERE id = $id") { message() }.firstOrNull()

    /** The latest messages of [radio] since [since] that [matches] accepts, the newest first. */
    fun search(radio: Int, since: Long, limit: Int, matches: (Message) -> Boolean): List<Message> =
        readableDatabase.rawQuery("SELECT $MESSAGE FROM message WHERE radio = $radio AND time >= $since AND reaction = 0 AND $SHOWN ORDER BY id DESC", null).use { c ->
            buildList { while (size < limit && c.moveToNext()) c.message().takeIf(matches)?.let(::add) }
        }

    /** The conversations of [radio] that have messages, the latest first. */
    fun conversations(radio: Int): List<Conversation> = query(
        """SELECT $MESSAGE, (SELECT SUM(unread) FROM message AS other
                WHERE other.radio = message.radio AND other.peer IS message.peer AND other.channel = message.channel AND other.sender NOT IN ($BLOCKED))
            FROM message WHERE id IN (SELECT MAX(id) FROM message WHERE radio = $radio AND $SHOWN GROUP BY peer, channel) ORDER BY id DESC""",
    ) { Conversation(message(), getInt(14)) }

    fun setSeen(radio: Int, talk: Talk) {
        // Without a change nobody is told, or reading a conversation would read it again for ever.
        if (query("SELECT 1 FROM message WHERE radio = $radio AND unread = 1 AND ${talk.condition()} LIMIT 1") { }.isEmpty()) return
        change { execSQL("UPDATE message SET unread = 0 WHERE radio = $radio AND ${talk.condition()}") }
    }

    /** Forgets the whole network, except the names and stars the person gave, and whom they blocked. */
    fun clear() = change {
        for (kept in Kept.entries) delete(kept.table, null, null)
        for (table in listOf("sent", "asked", "sign", "room", "removal")) delete(table, null, null)
    }

    /** Forgets what is older than [before]; everything of the kind when it is null. A favorite node only goes with everything. */
    fun clear(kept: Kept, before: Long?) = change {
        val old = before?.let { "${kept.time} < $it" + if (kept == Kept.NODES) " AND num NOT IN (SELECT num FROM note WHERE favorite = 1)" else "" }
        delete(kept.table, old, null)
        if (kept == Kept.MESSAGES) delete("sent", "message NOT IN (SELECT id FROM message)", null)
        if (kept == Kept.PACKETS) delete("sign", before?.let { "hour < ${it / HOUR_MS}" }, null)
        if (kept == Kept.NODES) delete("asked", "node NOT IN (SELECT num FROM node)", null)
    }

    /** How many of each kind are stored. */
    fun counts(): Map<Kept, Long> = Kept.entries.associateWith { query("SELECT COUNT(*) FROM ${it.table}" + if (it == Kept.NODES) " WHERE gone = 0" else "") { getLong(0) }.single() }

    /** The space all of it takes, in bytes. */
    fun size(): Long = context.getDatabasePath(databaseName).let { file -> file.length() + java.io.File("${file.path}-wal").length() }

    /** Gives back the space of what was erased. */
    fun shrink() = writableDatabase.execSQL("VACUUM")

    private fun Talk.condition() = when (this) {
        is Talk.Channel -> "peer IS NULL AND channel = $index"
        is Talk.Private -> "peer = $node"
    }

    /** The message in the current row, read by [MESSAGE]. */
    private fun Cursor.message() = Message(
        getLong(0), getLong(1), intOrNull(3)?.let(Talk::Private) ?: Talk.Channel(getInt(2)), getInt(4), getString(5),
        getInt(6) == 1, Delivery.valueOf(getString(7)), getInt(8), longOrNull(9), getInt(10), longOrNull(11),
        longOrNull(12), longOrNull(13),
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

    companion object {
        const val VERSION = 7

        /** In a MeshCore channel only the name tells who writes, so there whoever has the name of someone blocked is blocked too. */
        private const val BLOCKED = "SELECT num FROM blocked UNION SELECT node.num FROM node JOIN blocked ON core = 1 AND long_name = name WHERE hardware LIKE 'MeshCore%'"
        private const val SHOWN = "sender NOT IN ($BLOCKED) AND (peer IS NULL OR peer NOT IN ($BLOCKED))"

        /** The kinds of packets with what a person wrote. */
        private val written = setOf(PortNum.TEXT_MESSAGE_APP, PortNum.TEXT_MESSAGE_COMPRESSED_APP, PortNum.WAYPOINT_APP)
        private const val MESSAGE = "id, time, channel, peer, sender, text, reaction, delivery, packet_id, receipt, tries + chances, due, stamp, target"
    }
}

private fun Cursor.intOrNull(column: Int) = if (isNull(column)) null else getInt(column)
private fun Cursor.longOrNull(column: Int) = if (isNull(column)) null else getLong(column)
private fun Cursor.doubleOrNull(column: Int) = if (isNull(column)) null else getDouble(column)
