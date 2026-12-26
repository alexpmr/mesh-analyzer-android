package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class SplashTest {
    @Test
    fun `the opening picture has the size that places the bar and the version on it`() {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        // Read from the file itself, because Robolectric does not tell the size of a WebP picture.
        val header = app.resources.openRawResource(R.drawable.splash_art).use { it.readBytes() }.copyOf(30)
        assertEquals("VP8 ", String(header, 12, 4))
        val size = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(ART_WIDTH to ART_HEIGHT, size.getShort(26).toFloat() to size.getShort(28).toFloat())
    }
}
