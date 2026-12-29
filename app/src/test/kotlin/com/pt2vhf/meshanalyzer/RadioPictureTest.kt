package com.pt2vhf.meshanalyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.meshtastic.proto.HardwareModel

class RadioPictureTest {
    @Test
    fun `the models have the names that the nodes tell`() {
        assertEquals(R.drawable.radio_board_screen, radioPicture(HardwareModel.HELTEC_V3.name))
        val drawn = HardwareModel.entries.count { radioPicture(it.name) != R.drawable.radio_unknown }
        assertEquals("one is misspelled", 88, drawn)
        for (other in listOf(null, "MeshCore Repetidor", HardwareModel.PRIVATE_HW.name)) assertEquals(R.drawable.radio_unknown, radioPicture(other))
        assertNotEquals(radioPicture("T_DECK"), radioPicture("RAK4631"))
    }
}
