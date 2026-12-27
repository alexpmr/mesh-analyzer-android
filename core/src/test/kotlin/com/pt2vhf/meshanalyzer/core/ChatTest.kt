package com.pt2vhf.meshanalyzer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `a long text goes in numbered pieces cut between words`() {
        assertEquals(listOf("Bom dia"), piecesOf("Bom dia", 220))
        val text = (1..80).joinToString(" ") { "ação$it" }
        val pieces = piecesOf(text, 220)!!
        assertTrue(pieces.size > 1 && pieces.all { it.encodeToByteArray().size <= 220 })
        assertEquals(pieces.indices.map { "${it + 1}/${pieces.size}" }, pieces.map { it.substringBefore(' ') })
        assertEquals(text, pieces.joinToString(" ") { it.substringAfter(' ') })
    }

    @Test
    fun `a piece never breaks a character, and only the first has the quote`() {
        val family = "👨‍👩‍👧"
        val pieces = piecesOf(family.repeat(20), 100)!!
        assertEquals(family.repeat(20), pieces.joinToString("") { it.substringAfter(' ') })
        assertTrue(pieces.all { it.encodeToByteArray().size <= 100 && it.substringAfter(' ').length % family.length == 0 })
        val answer = piecesOf(quoteOf("Ana", "Tudo bem?") + "sim ".repeat(100).trim(), 160)!!
        assertEquals("Ana", replyIn(answer.first())!!.author)
        assertTrue(answer.drop(1).all { replyIn(it) == null } && answer.all { it.encodeToByteArray().size <= 160 })
    }

    @Test
    fun `there is a limit to how many pieces a text goes in`() {
        assertEquals(MAX_PIECES, piecesOf("a".repeat(MAX_PIECES * 216), 220)!!.size)
        assertNull(piecesOf("a".repeat(MAX_PIECES * 216 + 1), 220))
        // The quote leaves no room.
        assertNull(piecesOf(quoteOf("Ana", "b".repeat(60)) + "c".repeat(100), 90))
        assertTrue(piecesOf("e" + "\u0301".repeat(200), 100)!!.all { it.encodeToByteArray().size <= 100 })
    }
}
