package com.pt2vhf.meshanalyzer

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.pt2vhf.meshanalyzer.core.Message
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The text messages heard and sent. They never leave the phone. Calls block; keep them off the main thread. */
class MessageStore(context: Context) : SQLiteOpenHelper(context, "messages.db", null, 1) {
    private val _version = MutableStateFlow(0)

    /** Changes whenever a message is added. */
    val version: StateFlow<Int> = _version.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        // A message keeps its sender's id wherever it is heard again, so the pair tells a repetition.
        db.execSQL(
            """CREATE TABLE message (
                sender INTEGER NOT NULL, id INTEGER NOT NULL, dest INTEGER NOT NULL, channel INTEGER NOT NULL,
                text TEXT NOT NULL, time INTEGER NOT NULL, mine INTEGER NOT NULL, rssi INTEGER, snr REAL,
                PRIMARY KEY (sender, id))""",
        )
        db.execSQL("CREATE INDEX message_time ON message(time)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** False when it was already stored. */
    fun add(message: Message): Boolean {
        val row = ContentValues().apply {
            put("sender", message.from)
            put("id", message.id)
            put("dest", message.to)
            put("channel", message.channel)
            put("text", message.text)
            put("time", message.timeMillis)
            put("mine", if (message.mine) 1 else 0)
            put("rssi", message.rssi)
            put("snr", message.snr)
        }
        val added = writableDatabase.insertWithOnConflict("message", null, row, SQLiteDatabase.CONFLICT_IGNORE) != -1L
        if (added) _version.update { it + 1 }
        return added
    }

    fun all(): List<Message> = readableDatabase.rawQuery(
        "SELECT sender, id, dest, channel, text, time, mine, rssi, snr FROM message ORDER BY time, rowid",
        null,
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    Message(
                        id = c.getInt(1),
                        from = c.getInt(0),
                        to = c.getInt(2),
                        channel = c.getInt(3),
                        text = c.getString(4),
                        timeMillis = c.getLong(5),
                        mine = c.getInt(6) == 1,
                        rssi = if (c.isNull(7)) null else c.getInt(7),
                        snr = if (c.isNull(8)) null else c.getFloat(8),
                    ),
                )
            }
        }
    }
}
