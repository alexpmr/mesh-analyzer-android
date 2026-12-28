package com.pt2vhf.meshanalyzer

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONException
import org.json.JSONObject

private const val FORMAT = 1
private const val MANIFEST = "manifest.json"
private const val SETTINGS = "settings.json"
private const val MESH = "mesh.db"
private const val SAMPLES = "samples.db"
private const val MAX_TEXT = 4L * 1024 * 1024
private const val MAX_DATABASE = 2L * 1024 * 1024 * 1024
private const val PREFS = "settings"
private const val PROBE = "settings_probe"

/** They belong to this installation: who it is, and that its owner accepted what it does. */
private val ownKeys = setOf("install_id", "accepted", "rules_accepted")

/** What makes the phone or the radio send something. A copy may turn these off, but only the person turns them on. */
private val consents = setOf("share", "share_heard", "active_mode", "check_presence", "fill_in", "auto_reply")

private fun isCopied(key: String) = key !in ownKeys && !key.startsWith("log_") && !key.startsWith("cable_")

/** What a copy has, for the person to know which one it is. */
data class BackupFacts(val madeAt: Long, val version: String, val messages: Long, val readings: Int)

enum class Refusal { NOT_A_COPY, NEWER, DAMAGED }

class BackupException(val refusal: Refusal, cause: Throwable? = null) : IOException(refusal.name, cause)

/** Writes everything the app keeps to [out], which has messages and places in the clear. Blocks. */
fun AnalyzerApp.writeBackup(out: OutputStream, nowMillis: Long = System.currentTimeMillis()) = ZipOutputStream(out).use { zip ->
    val manifest = JSONObject().put("app", BuildConfig.APPLICATION_ID).put("format", FORMAT).put("version", BuildConfig.VERSION_NAME).put("time", nowMillis)
    zip.putNextEntry(ZipEntry(MANIFEST))
    zip.write(manifest.toString().toByteArray())
    for ((name, store) in listOf(MESH to mesh, SAMPLES to store)) {
        val copy = File.createTempFile("backup", ".db", cacheDir)
        try {
            store.copyTo(getDatabasePath(name), copy)
            zip.putNextEntry(ZipEntry(name))
            copy.inputStream().use { it.copyTo(zip) }
        } finally {
            copy.delete()
        }
    }
    zip.putNextEntry(ZipEntry(SETTINGS))
    zip.write(getSharedPreferences(PREFS, Context.MODE_PRIVATE).toJson().toString().toByteArray())
}

/** Copies the whole database while nothing can be written to it. */
private fun SQLiteOpenHelper.copyTo(from: File, to: File) {
    val db = writableDatabase
    repeat(10) {
        // What was written lately may be in a file aside.
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        db.beginTransaction()
        try {
            if (File("${from.path}-wal").length() == 0L) {
                from.copyTo(to, overwrite = true)
                return
            }
        } finally {
            db.endTransaction()
        }
    }
    throw IOException("The database is too busy to copy")
}

private fun SharedPreferences.toJson() = JSONObject().also { json ->
    for ((key, value) in all) if (isCopied(key) && (value is Boolean || value is Int || value is String)) json.put(key, value)
}

private val Context.staging get() = File(filesDir, "restore.new")
private val Context.staged get() = File(filesDir, "restore")

/**
 * Checks the copy in [input] and leaves it ready beside what the app has, which does not change yet. Blocks. Throws
 * [BackupException] when it cannot be used.
 */
fun AnalyzerApp.stageBackup(input: InputStream): BackupFacts {
    dropStaged()
    staging.mkdirs()
    try {
        val names = mutableSetOf<String>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                // Only these, so that no name can lead elsewhere.
                val most = when (entry.name) {
                    MANIFEST, SETTINGS -> MAX_TEXT
                    MESH, SAMPLES -> MAX_DATABASE
                    else -> throw BackupException(Refusal.NOT_A_COPY)
                }
                if (!names.add(entry.name)) throw BackupException(Refusal.NOT_A_COPY)
                File(staging, entry.name).outputStream().use { zip.copyAtMost(it, most) }
            }
        }
        if (names != setOf(MANIFEST, SETTINGS, MESH, SAMPLES)) throw BackupException(Refusal.NOT_A_COPY)
        val manifest = JSONObject(File(staging, MANIFEST).readText())
        if (manifest.getString("app") != BuildConfig.APPLICATION_ID) throw BackupException(Refusal.NOT_A_COPY)
        if (manifest.getInt("format") > FORMAT) throw BackupException(Refusal.NEWER)
        probeSettings(JSONObject(File(staging, SETTINGS).readText()))
        val messages = MeshStore(this, name = check(MESH, "UPDATE message SET delivery = 'UNCONFIRMED' WHERE delivery IN ('WAITING', 'SENDING')")).use { store ->
            store.nodes()
            store.vitals(0, 0, 0)
            store.repeaters(0)
            store.counts().getValue(Kept.MESSAGES)
        }
        // They were sent, or not, by the phone they come from.
        val readings = SampleStore(this, check(SAMPLES, "UPDATE sample SET queued = 0")).use { store ->
            store.latest(1)
            store.stats()
            store.counts().total
        }
        for (name in listOf(MESH, SAMPLES)) dropAside(File(staging, name))
        return BackupFacts(manifest.getLong("time"), manifest.getString("version"), messages, readings)
    } catch (e: BackupException) {
        dropStaged()
        throw e
    } catch (e: Exception) {
        dropStaged()
        when (e) {
            is JSONException, is SQLiteException, is ClassCastException, is IllegalArgumentException, is IllegalStateException, is java.util.zip.ZipException ->
                throw BackupException(Refusal.DAMAGED, e)
            else -> throw e
        }
    }
}

/** Runs [change] on the staged database [name] once it looks whole, and returns its path. */
private fun Context.check(name: String, change: String): String {
    val file = File(staging, name)
    if (file.inputStream().use { String(it.readNBytesUpTo(15)) } != "SQLite format 3") throw BackupException(Refusal.DAMAGED)
    // Without the usual handler, which would delete a damaged file by itself.
    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE) { }.use { db ->
        if (db.version > (if (name == MESH) MeshStore.VERSION else SampleStore.VERSION)) throw BackupException(Refusal.NEWER)
        if (db.version < 1) throw BackupException(Refusal.DAMAGED)
        val isWhole = db.rawQuery("PRAGMA quick_check", null).use { it.moveToFirst() && it.getString(0) == "ok" }
        // The app makes neither, and they would run on their own.
        val hasOthers = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type IN ('trigger', 'view')", null).use { it.moveToFirst() }
        if (!isWhole || hasOthers) throw BackupException(Refusal.DAMAGED)
        db.execSQL(change)
    }
    return file.path
}

private fun InputStream.readNBytesUpTo(count: Int): ByteArray {
    val bytes = ByteArray(count)
    var got = 0
    while (got < count) got += read(bytes, got, count - got).takeIf { it > 0 } ?: break
    return bytes.copyOf(got)
}

private fun InputStream.copyAtMost(out: OutputStream, most: Long) {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val got = read(buffer)
        if (got < 0) return
        total += got
        if (total > most) throw BackupException(Refusal.DAMAGED)
        out.write(buffer, 0, got)
    }
}

/** Opens [json] as the app would, because one wrong value there would keep it from ever opening again. */
private fun Context.probeSettings(json: JSONObject) {
    val probe = getSharedPreferences(PROBE, Context.MODE_PRIVATE)
    try {
        probe.edit(commit = true) {
            clear()
            putAll(json)
        }
        Settings(this, PROBE)
    } catch (e: RuntimeException) {
        throw BackupException(Refusal.DAMAGED, e)
    } finally {
        probe.edit(commit = true) { clear() }
        deleteSharedPreferences(PROBE)
    }
}

private fun SharedPreferences.Editor.putAll(json: JSONObject) {
    for (key in json.keys()) if (isCopied(key)) when (val value = json.get(key)) {
        is Boolean -> putBoolean(key, value)
        is Int -> putInt(key, value)
        is String -> putString(key, value)
        else -> throw BackupException(Refusal.DAMAGED)
    }
}

private fun dropAside(database: File) {
    for (end in listOf("-wal", "-shm", "-journal")) File(database.path + end).delete()
}

fun Context.dropStaged() {
    staging.deleteRecursively()
}

/** Has the staged copy take the place of what the app has the next time it opens, which is now. */
fun Activity.restoreStaged() {
    staged.deleteRecursively()
    if (!staging.renameTo(staged)) throw IOException("Not staged")
    RecorderService.stop(this)
    startActivity(Intent.makeRestartActivityTask(ComponentName(this, MainActivity::class.java)))
    Runtime.getRuntime().exit(0)
}

/** Puts in place the copy left by [restoreStaged]. Before anything opens the databases; cut halfway, it goes on the next time. */
fun Context.finishRestore() {
    dropStaged()
    val from = staged
    if (!from.exists()) return
    for (name in listOf(MESH, SAMPLES)) {
        val new = File(from, name)
        if (!new.exists()) continue
        val old = getDatabasePath(name)
        old.parentFile?.mkdirs()
        dropAside(old)
        if (!new.renameTo(old)) return Unit.also { Log.e("Backup", "$name stayed where it was") }
    }
    val file = File(from, SETTINGS)
    if (file.exists()) restoreSettings(JSONObject(file.readText()))
    from.deleteRecursively()
}

private fun Context.restoreSettings(json: JSONObject) {
    val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    // A place where nothing may be recorded stays so, whatever the copy says.
    val private = listOf(prefs.getString("private_areas", null), json.optString("private_areas")).flatMap { it.orEmpty().lines() }.filter { it.isNotEmpty() }.distinct()
    prefs.edit(commit = true) {
        for (key in prefs.all.keys) if (isCopied(key) && key !in consents) remove(key)
        for (consent in consents) if (json.opt(consent) == true) json.remove(consent)
        putAll(json)
        putString("private_areas", private.joinToString("\n"))
    }
}
