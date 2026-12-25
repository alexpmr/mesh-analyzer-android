package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class SplashTest {
    @Test
    fun `the opening banner is the one of the Windows version`() {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        val bytes = app.resources.openRawResource(R.drawable.welcome_banner).use { it.readBytes() }
        // The SHA-256 that mesh_analyzer/branding.py of PT2VHF Mesh Analyzer checks for its welcome-banner.jpg.
        assertEquals(
            "e32bbad39d666df8e6f58d007f431d8f1594b8710616807100a9d789a141e8f8",
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
        )
    }
}
