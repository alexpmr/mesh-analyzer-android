package com.pt2vhf.meshanalyzer

import android.app.Application
import org.maplibre.android.MapLibre

open class MeshAnalyzerApp : Application() {
    open val uploadUrl: String = BuildConfig.UPLOAD_URL
    val store by lazy { SampleStore(this) }
    val messages by lazy { MessageStore(this) }
    val settings by lazy { Settings(this) }
    val offlineMaps by lazy { OfflineMaps(this) }

    override fun onCreate() {
        super.onCreate()
        startMap()
    }

    protected open fun startMap() {
        MapLibre.getInstance(this)
    }
}
