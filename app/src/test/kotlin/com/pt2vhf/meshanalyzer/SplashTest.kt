package com.pt2vhf.meshanalyzer

import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class SplashTest {
    @Test
    fun `the opening picture has the size that places the bar and the version on it`() {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        app.resources.openRawResource(R.drawable.splash_art).use { BitmapFactory.decodeStream(it, null, size) }
        assertEquals(ART_WIDTH to ART_HEIGHT, size.outWidth.toFloat() to size.outHeight.toFloat())
    }
}
