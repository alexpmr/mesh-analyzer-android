package com.pt2vhf.meshanalyzer

import android.app.Application
import kotlinx.coroutines.MainScope
import org.maplibre.android.MapLibre
import java.io.File

private const val DAY_MS = 24 * 60 * 60_000L

open class AnalyzerApp : Application() {
    open val uploadUrl: String = BuildConfig.UPLOAD_URL
    val store by lazy { SampleStore(this) }
    val mesh by lazy {
        MeshStore(this, settings.keptPackets.value.value).apply { keepsUndelivered = settings.keepUndelivered.on.value }
    }
    val settings by lazy { Settings(this) }
    val offlineMaps by lazy { OfflineMaps(this) }
    val terrain by lazy { TerrainTiles(File(cacheDir, "terrain")) }

    /** Here, so that what is drawn on the map outlives a turn of the phone. */
    val tools by lazy { Tools(MainScope(), { settings.terrainTold.on.value }, terrain::heights) }

    /** Drops what is older than the person wants to keep. Blocks. */
    fun dropOld(nowMillis: Long = System.currentTimeMillis()) {
        mesh.forgetSigns(nowMillis - 90 * DAY_MS)
        for ((kept, days) in settings.keptDays) if (days.value.value > 0) mesh.clear(kept, nowMillis - days.value.value * DAY_MS)
    }

    override fun onCreate() {
        super.onCreate()
        finishRestore()
        startMap()
    }

    protected open fun startMap() {
        MapLibre.getInstance(this)
    }
}
