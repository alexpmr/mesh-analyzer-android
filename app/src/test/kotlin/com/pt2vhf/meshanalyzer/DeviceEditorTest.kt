package com.pt2vhf.meshanalyzer

import com.pt2vhf.meshanalyzer.core.RadioSetup
import com.pt2vhf.meshanalyzer.core.SettingGroup
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Config
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.User

class DeviceEditorTest {
    private class Memory(var setup: RadioSetup)

    /** One connection to the radio that keeps [memory]. */
    private inner class FakeRadio(private val memory: Memory, private val onWrite: (RadioSetup, Set<SettingGroup>) -> Boolean) : Configurable {
        override val ownNode = 7
        override suspend fun readSetup(known: RadioSetup?, groups: Set<SettingGroup>, onStep: (Float) -> Unit): RadioSetup {
            if (radio.value !== this) throw IOException("Gone")
            return memory.setup
        }

        override suspend fun writeSetup(setup: RadioSetup, groups: Set<SettingGroup>) = onWrite(setup, groups)
    }

    private val radio = MutableStateFlow<Configurable?>(null)
    private val editor = DeviceEditor(radio, restartMs = 200, returnMs = 300)
    private val memory = Memory(
        RadioSetup(
            User.Builder().long_name("Antes").short_name("AN").build(),
            LocalConfig.Builder().lora(Config.LoRaConfig.Builder().hop_limit(3).use_preset(true).build()).build(),
            LocalModuleConfig.Builder().build(),
            List(8) { Channel.Builder().index(it).role(if (it == 0) Channel.Role.PRIMARY else Channel.Role.DISABLED).build() },
        ),
    )

    private fun idle() = runBlocking { withTimeout(5_000) { editor.state.first { it.work == null && it.setup != null } } }

    private fun save(onWrite: (RadioSetup, Set<SettingGroup>) -> Boolean): DeviceState {
        radio.value = FakeRadio(memory, onWrite)
        editor.read()
        idle()
        editor.type("owner.long_name", "Depois")
        editor.type("lora.hop_limit", "5")
        editor.save()
        return idle()
    }

    @Test
    fun `it is saved only once the radio comes back with it`() {
        val state = save { setup, groups ->
            assertEquals(setOf(SettingGroup.OWNER, SettingGroup.LORA), groups)
            memory.setup = setup
            radio.value = FakeRadio(memory) { _, _ -> true }
            true
        }
        assertTrue(state.result!!.missing.isEmpty())
        assertEquals(2, state.result!!.written.size)
        assertTrue(state.draft.isEmpty())
    }

    @Test
    fun `a write cut halfway tells what stayed out`() {
        val state = save { setup, _ ->
            memory.setup = memory.setup.copy(owner = setup.owner)
            false
        }
        assertEquals(listOf("owner.long_name"), state.result!!.written.map { it.setting.id })
        assertEquals(listOf("lora.hop_limit"), state.result!!.missing.map { it.setting.id })
        assertEquals(mapOf("lora.hop_limit" to "5"), state.draft)
    }

    @Test
    fun `a radio that does not come back is not taken as saved`() {
        val state = save { _, _ ->
            radio.value = null
            true
        }
        assertFalse(state.result!!.isKnown)
        assertEquals(2, state.draft.size)
        assertNull(state.work)
    }
}
