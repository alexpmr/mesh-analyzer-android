package com.pt2vhf.meshanalyzer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.PrivateArea
import com.pt2vhf.meshanalyzer.core.Sample
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val OWN = 0x10
private const val ANA = 0x21

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class BackupTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun fill() {
        app.mesh.addNodes(listOf(NodeFacts(ANA, 1_000, "Ana")))
        app.mesh.addOutgoing(OWN, Talk.Private(ANA), 1, "oi", 1_000)
        app.mesh.setNickname(ANA, "Ana da serra")
        app.store.add(Sample(1_000, -15.0, -47.0, 5f, "LONG_FAST", null), queue = true)
        app.settings.setOwnNode(OWN)
        app.settings.showNames.set(false)
        app.settings.setPrivateAreas(listOf(PrivateArea(-15.0, -47.0, 100)))
    }

    private fun backup() = ByteArrayOutputStream().also { app.writeBackup(it) }.toByteArray()

    /** What the app does between the choice of the person and its next start. */
    private fun restore(copy: ByteArray) {
        app.stageBackup(ByteArrayInputStream(copy))
        app.mesh.close()
        app.store.close()
        assertTrue(File(app.filesDir, "restore.new").renameTo(File(app.filesDir, "restore")))
        app.finishRestore()
    }

    private fun changed(copy: ByteArray, name: String, content: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            ZipInputStream(ByteArrayInputStream(copy)).use { old ->
                while (true) {
                    val entry = old.nextEntry ?: break
                    zip.putNextEntry(ZipEntry(entry.name))
                    zip.write(if (entry.name == name) content else old.readBytes())
                }
            }
        }
    }.toByteArray()

    private fun refusalOf(copy: ByteArray) = assertThrows(BackupException::class.java) { app.stageBackup(ByteArrayInputStream(copy)) }.refusal

    @Test
    fun `a copy brings everything back and sends nothing by itself`() {
        fill()
        val copy = backup()
        app.mesh.clear()
        app.mesh.setNickname(ANA, null)
        app.settings.showNames.set(true)
        val phone = app.settings.installId
        app.settings.setPrivateAreas(listOf(PrivateArea(-16.0, -48.0, 200)))
        restore(copy)

        val mesh = MeshStore(app)
        assertEquals("Ana da serra", mesh.nodes().find { it.num == ANA }?.nickname)
        // It was on its way when the copy was made, and that moment is gone.
        assertEquals(Delivery.UNCONFIRMED, mesh.delivery(1))
        assertEquals(0, SampleStore(app).counts().queued)
        val settings = Settings(app)
        assertFalse(settings.showNames.on.value)
        assertEquals(OWN, settings.ownNode.value)
        assertEquals(phone, settings.installId)
        assertEquals(2, settings.privateAreas.value.size)
        assertFalse(File(app.filesDir, "restore").exists())
    }

    @Test
    fun `a copy can turn a permission off but never on`() {
        app.settings.setShare(false)
        app.settings.autoReply.set(true)
        val on = changed(backup(), "settings.json", """{"share":true,"active_mode":true,"auto_reply":false,"accepted":true}""".toByteArray())
        restore(on)
        val settings = Settings(app)
        assertFalse(settings.share.value)
        assertFalse(settings.activeAnswered)
        assertFalse(settings.autoReply.on.value)
        assertFalse(settings.accepted.value)
    }

    @Test
    fun `what is not a good copy is refused and changes nothing`() {
        fill()
        val copy = backup()
        assertEquals(Refusal.NOT_A_COPY, refusalOf("nada".toByteArray()))
        assertEquals(Refusal.DAMAGED, refusalOf(changed(copy, "mesh.db", "nada".toByteArray())))
        assertEquals(Refusal.DAMAGED, refusalOf(changed(copy, "settings.json", """{"own_node":"texto"}""".toByteArray())))
        assertEquals(Refusal.DAMAGED, refusalOf(changed(copy, "settings.json", """{"private_areas":"1"}""".toByteArray())))
        assertEquals(Refusal.NEWER, refusalOf(changed(copy, "manifest.json", """{"app":"com.pt2vhf.meshanalyzer","format":2}""".toByteArray())))
        assertFalse(File(app.filesDir, "restore.new").exists())
        assertEquals("Ana da serra", app.mesh.nodes().find { it.num == ANA }?.nickname)
        assertNull(app.getSharedPreferences("settings_probe", Context.MODE_PRIVATE).all["own_node"])
        assertTrue(prefs.contains("own_node"))
    }

    @Test
    fun `a copy with a trigger is refused`() {
        fill()
        val file = File.createTempFile("evil", ".db")
        ZipInputStream(ByteArrayInputStream(backup())).use { zip ->
            while (zip.nextEntry?.name != "mesh.db") Unit
            file.writeBytes(zip.readBytes())
        }
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, 0).use {
            it.execSQL("CREATE TRIGGER t AFTER INSERT ON message BEGIN DELETE FROM node; END")
        }
        assertEquals(Refusal.DAMAGED, refusalOf(changed(backup(), "mesh.db", file.readBytes())))
    }
}
