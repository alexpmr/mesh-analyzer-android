package com.pt2vhf.meshanalyzer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatTest {
    @Test
    fun `a reply is told from its quote`() {
        val text = quoteOf("Ana: base", "Bom\ndia") + "Bom dia!"
        assertEquals("↪ Ana  base: Bom dia\nBom dia!", text)
        assertEquals(Reply("Ana  base", "Bom dia", "Bom dia!"), replyIn(text))
        assertEquals("↪ Bob: Bom dia!\n", quoteOf("Bob", text))
        assertNull(replyIn("Bom dia"))
        assertEquals("↪ Bob: ${"a".repeat(59)}\n", quoteOf("Bob", "a".repeat(59) + "😀"))
    }

    @Test
    fun `the latest picture of the rain is found`() {
        val news = """{"host":"https://tilecache.rainviewer.com","radar":{"past":[{"time":1,"path":"/v2/radar/1"},{"time":2,"path":"/v2/radar/2"}],"nowcast":[]}}"""
        assertEquals("https://tilecache.rainviewer.com/v2/radar/2/256/{z}/{x}/{y}/2/1_1.png", radarTiles(news))
        assertNull(radarTiles("""{"host":"https://a","radar":{"past":[]}}"""))
        assertNull(radarTiles("busy"))
    }

    @Test
    fun `emoticons and names are finished while typing`() {
        assertEquals("Oi 🙂", withEmoji("Oi :)"))
        assertEquals("http:)", withEmoji("http:)"))
        assertEquals("an", mentionIn("Oi @an"))
        assertEquals("", mentionIn("@"))
        assertNull(mentionIn("eu@pt2vhf"))
        assertEquals("Oi @Ana ", withMention("Oi @an", "Ana"))
    }
}
