package com.pt2vhf.meshanalyzer

import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshanalyzer.core.LoraSettings
import com.pt2vhf.meshanalyzer.core.PrivateArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class SettingsTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val settings = Settings(app)
    private val car = Radio("AA:00:00:00:00:01", "Carro PT2")
    private val home = Radio("AA:00:00:00:00:02", null)

    @Test
    fun `radios that worked are tried from the latest to the oldest`() {
        settings.rememberRadio(car)
        settings.rememberRadio(home)
        assertEquals(listOf(home, car), settings.radiosToTry())

        val reopened = Settings(app)
        assertEquals(listOf(home, car), reopened.radiosToTry())
        reopened.rememberRadio(car)
        assertEquals(listOf(car, home), reopened.radiosToTry())
    }

    @Test
    fun `a chosen radio comes first, and alone while it is new`() {
        settings.rememberRadio(car)
        settings.rememberRadio(home)
        settings.setRadio(car)
        assertEquals(listOf(car, home), settings.radiosToTry())

        val new = Radio("AA:00:00:00:00:03", "Novo")
        settings.setRadio(new)
        assertEquals(listOf(new), settings.radiosToTry())
    }

    @Test
    fun `a forgotten radio is not tried again`() {
        settings.rememberRadio(car)
        settings.rememberRadio(home)
        settings.setLogSetup(home.address, LogSetup(2, LoraSettings(11, "LONG_FAST")))
        settings.forgetRadio(home.address)
        assertEquals(car, settings.radio.value)
        assertNull(settings.logSetup(home.address))
        assertEquals(listOf(car), Settings(app).radiosToTry())

        settings.forgetRadio(car.address)
        assertNull(Settings(app).radio.value)
        assertEquals(emptyList<Radio>(), Settings(app).radiosToTry())
    }

    @Test
    fun `each radio keeps its own log setup`() {
        settings.setLogSetup(car.address, LogSetup(1, LoraSettings(9, "MEDIUM_FAST")))
        settings.setLogSetup(home.address, LogSetup(2, LoraSettings(11, "LONG_FAST")))
        settings.setLogSetup(home.address, null)
        assertEquals(LogSetup(1, LoraSettings(9, "MEDIUM_FAST")), settings.logSetup(car.address))
        assertNull(settings.logSetup(home.address))
    }

    @Test
    fun `private areas stay until removed`() {
        val areas = listOf(PrivateArea(-15.79, -47.88, 500), PrivateArea(1e-5, 0.0, 200))
        settings.setPrivateAreas(areas)
        assertEquals(areas, Settings(app).privateAreas.value)
        settings.setPrivateAreas(emptyList())
        assertEquals(emptyList<PrivateArea>(), Settings(app).privateAreas.value)
    }

    @Test
    fun `the options are off until turned on, and stay as they were left`() {
        assertEquals(false, settings.activeAnswered)
        settings.screenOn.set(true)
        assertEquals(listOf(false, true, false, false, false, false), Settings(app).run {
            listOf(active, screenOn, soundHeard, soundLost, checkPresence, fillIn).map { it.on.value }
        })
        settings.active.set(false)
        assertEquals(true, Settings(app).activeAnswered)
    }

    @Test
    fun `only who accepted the older notice is asked about telling where the radio was heard`() {
        settings.accept()
        settings.active.set(true)
        assertEquals(true, settings.shareHeard.on.value)
        assertEquals(false, settings.asksShareHeard)

        app.getSharedPreferences("settings", 0).edit().remove("share_heard").commit()
        val old = Settings(app)
        assertEquals(false, old.shareHeard.on.value)
        assertEquals(true, old.asksShareHeard)
        old.active.set(false)
        assertEquals(false, old.asksShareHeard)
        old.active.set(true)
        old.shareHeard.set(false)
        assertEquals(false, Settings(app).asksShareHeard)
    }

    @Test
    fun `whoever had the dark map keeps it, and others follow the phone`() {
        assertEquals(MapTheme.AUTO, settings.mapTheme.value.value)
        app.getSharedPreferences("settings", 0).edit().putBoolean("dark_map", true).commit()
        assertEquals(MapTheme.DARK, Settings(app).mapTheme.value.value)
        settings.mapTheme.set(MapTheme.LIGHT)
        assertEquals(MapTheme.LIGHT, Settings(app).mapTheme.value.value)
    }

    @Test
    fun `what is picked stays picked`() {
        val look = LineLook(-1, 5, LineKind.DASHED)
        settings.radioLinks.set(look)
        settings.nodeColumns.set(setOf(NodeColumn.ID, NodeColumn.SNR))
        settings.fillInWith.set(emptySet())
        settings.keptDays.getValue(Kept.PACKETS).set(30)
        Settings(app).run {
            assertEquals(look, radioLinks.value.value)
            assertEquals(setOf(NodeColumn.ID, NodeColumn.SNR), nodeColumns.value.value)
            assertEquals(emptySet<Any>(), fillInWith.value.value)
            assertEquals(listOf(0, 30), listOf(Kept.NODES, Kept.PACKETS).map { keptDays.getValue(it).value.value })
        }
    }

    @Test
    fun `what is on the cable is remembered, and was Meshtastic before`() {
        val cable = Radio("usb:10c4:ea60", "CP2102")
        assertEquals(null, settings.isCableMeshCore(cable.address))
        settings.rememberRadio(cable)
        assertEquals(false, settings.isCableMeshCore(cable.address))
        settings.setCableMeshCore(cable.address, true)
        assertEquals(true, Settings(app).isCableMeshCore(cable.address))
        // It did not answer as what it was.
        settings.setCableMeshCore(cable.address, null)
        assertEquals(null, settings.isCableMeshCore(cable.address))
    }
}
