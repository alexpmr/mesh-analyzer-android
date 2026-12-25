package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshanalyzer.core.BROADCAST
import com.pt2vhf.meshanalyzer.core.Message
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class MessageStoreTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val heard = Message(42, 0x22222222, BROADCAST, 0, "olá, rede", 1_800_000_000_000, mine = false, rssi = -101, snr = -3.5f)

    @Test
    fun `messages come back in the order they were heard`() {
        val sent = Message(7, 0x11111111, 0x22222222, 0, "indo", heard.timeMillis - 60_000, mine = true, rssi = null, snr = null)
        val before = app.messages.version.value
        assertTrue(app.messages.add(heard))
        assertTrue(app.messages.add(sent))
        assertNotEquals(before, app.messages.version.value)
        assertEquals(listOf(sent, heard), app.messages.all())
    }

    @Test
    fun `the same message heard again through another node is kept once`() {
        assertTrue(app.messages.add(heard))
        val version = app.messages.version.value
        assertFalse(app.messages.add(heard.copy(rssi = -80, timeMillis = heard.timeMillis + 3_000)))
        assertEquals(version, app.messages.version.value)
        assertEquals(listOf(heard), app.messages.all())
    }
}
