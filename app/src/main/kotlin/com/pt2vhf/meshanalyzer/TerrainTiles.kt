package com.pt2vhf.meshanalyzer

import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import com.pt2vhf.meshanalyzer.core.HEIGHTS_AT_ONCE
import com.pt2vhf.meshanalyzer.core.HeightsWanted
import com.pt2vhf.meshanalyzer.core.Spot
import com.pt2vhf.meshanalyzer.core.TILE_POINTS
import com.pt2vhf.meshanalyzer.core.TileId
import com.pt2vhf.meshanalyzer.core.elevationUrl
import com.pt2vhf.meshanalyzer.core.elevationsIn
import com.pt2vhf.meshanalyzer.core.heightsOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val AT_ONCE = 6
private const val MAX_STORED = 150L * 1024 * 1024
private const val MAX_DECODED = 40

// Without the pictures, the other service answers a few points at a time, and only for a link.
private const val MAX_ASKED = 300

/**
 * The heights of the ground, from the pictures that Amazon keeps for everyone (SRTM and others). They stay in [folder], so that the
 * same region needs no internet again. [bytesAt] gets what is at an address, or null.
 */
class TerrainTiles(private val folder: File, private val bytesAt: (String) -> ByteArray? = ::download) {
    private val decoded = LruCache<TileId, FloatArray>(MAX_DECODED)
    private val gate = Semaphore(AT_ONCE)

    /** Those of [wanted] that are known or can be had. */
    suspend fun get(wanted: Set<TileId>): Map<TileId, FloatArray> = coroutineScope {
        wanted.map { id -> async(Dispatchers.IO) { gate.withPermit { tile(id) }?.let { id to it } } }.awaitAll().filterNotNull().toMap()
    }

    /** The heights of [places] in metres, or null when they cannot be had. */
    suspend fun heights(places: List<Spot>): List<Double>? {
        val wanted = withContext(Dispatchers.Default) { HeightsWanted(places) }
        val known = get(wanted.tiles)
        withContext(Dispatchers.Default) { wanted.from(known) }?.let { return it }
        if (places.size > MAX_ASKED) return null
        return places.chunked(HEIGHTS_AT_ONCE).flatMap { some -> textAt(elevationUrl(some))?.let { elevationsIn(it, some.size) } ?: return null }
    }

    private fun tile(id: TileId): FloatArray? {
        decoded[id]?.let { return it }
        val file = File(folder, "${id.zoom}-${id.x}-${id.y}.png")
        val stored = file.takeIf { it.exists() }?.readBytes()?.let(::decode)
        if (stored != null) file.setLastModified(System.currentTimeMillis())
        val heights = stored ?: bytesAt(id.url)?.let { bytes -> decode(bytes)?.also { store(file, bytes) } } ?: return null
        return heights.also { decoded.put(id, it) }
    }

    private fun decode(bytes: ByteArray): FloatArray? {
        val options = BitmapFactory.Options().apply { inScaled = false }
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.takeIf { it.width == TILE_POINTS && it.height == TILE_POINTS } ?: return null
        val colors = IntArray(TILE_POINTS * TILE_POINTS).also { picture.getPixels(it, 0, TILE_POINTS, 0, 0, TILE_POINTS, TILE_POINTS) }
        return heightsOf(colors)
    }

    /** The system may also erase them when the phone runs out of space. */
    private fun store(file: File, bytes: ByteArray) = try {
        folder.mkdirs()
        val part = File.createTempFile("tile", null, folder)
        part.writeBytes(bytes)
        part.renameTo(file)
        trim()
    } catch (e: IOException) {
        Log.w("Terrain", "Not stored", e)
    }

    @Synchronized
    private fun trim() {
        val files = folder.listFiles().orEmpty()
        var size = files.sumOf { it.length() }
        if (size <= MAX_STORED) return
        // The ones not looked at for the longest go first, and enough of them not to come back here at once.
        for (file in files.sortedBy { it.lastModified() }) {
            if (size <= MAX_STORED * 9 / 10) break
            size -= file.length()
            file.delete()
        }
    }
}

private fun download(url: String): ByteArray? = try {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 15_000
    try {
        connection.inputStream.use { it.readBytes() }
    } finally {
        connection.disconnect()
    }
} catch (e: IOException) {
    Log.i("Terrain", "No answer", e)
    null
}
