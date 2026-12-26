package com.pt2vhf.meshanalyzer

import android.app.Application
import org.maplibre.android.MapLibre

private const val DAY_MS = 24 * 60 * 60_000L

open class AnalyzerApp : Application() {
    open val uploadUrl: String = BuildConfig.UPLOAD_URL
    val store by lazy { SampleStore(this) }
    val mesh by lazy {
        MeshStore(this, settings.keptPackets.value.value).apply { keepsUndelivered = settings.keepUndelivered.on.value }
    }
    val settings by lazy { Settings(this) }
    val offlineMaps by lazy { OfflineMaps(this) }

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
