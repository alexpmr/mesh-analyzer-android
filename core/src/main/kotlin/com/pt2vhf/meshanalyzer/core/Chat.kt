package com.pt2vhf.meshanalyzer.core

import java.text.BreakIterator
import java.text.Normalizer

private const val EXCERPT = 60
private val quote = Regex("""^↪ ([^:\n]{1,80}): ([^\n]*)\n([\s\S]*)$""")
private val typed = Regex("""(?:^|\s)(\S{2,3})$""")
private val wanted = Regex("""(?:^|\s)@([^\s@]{0,20})$""")

private val emoticons = mapOf(
    ":)" to "🙂", ":-)" to "🙂", ":(" to "🙁", ":-(" to "🙁", ";)" to "😉", ";-)" to "😉", ":D" to "😄", ":-D" to "😄",
    ":P" to "😛", ":p" to "😛", ":-P" to "😛", ":-p" to "😛", "<3" to "❤️",
)

private val accents = Regex("\\p{Mn}+")

/** Without accents or capitals, for searching. */
fun String.plain() = Normalizer.normalize(this, Normalizer.Form.NFD).replace(accents, "").lowercase()

/** A text that answers another one, which the version for computers writes in the same way. */
data class Reply(val author: String, val excerpt: String, val body: String)

fun replyIn(text: String): Reply? = quote.find(text)?.destructured?.let { (author, excerpt, body) -> Reply(author, excerpt, body) }

/** What goes before the answer to [text], by [author]. An answer to an answer quotes only its last part. */
fun quoteOf(author: String, text: String): String {
    val said = (replyIn(text)?.body ?: text).replace(Regex("""\s+"""), " ").trim()
    val name = author.replace(':', ' ').replace('\n', ' ').take(80)
    // Not cut in the middle of an emoji, which takes two places.
    val cut = if (said.length > EXCERPT && said[EXCERPT - 1].isHighSurrogate()) EXCERPT - 1 else EXCERPT
    return "↪ $name: ${said.take(cut)}\n"
}

/** In how many messages a long text goes at most, as each takes its time on the air. */
const val MAX_PIECES = 9

/** What the number at the start of each piece takes, as in "1/3 ". */
private const val MARK_BYTES = 4

/** Less than this is no room for a piece. */
private const val MIN_PIECE_BYTES = 30

/**
 * [text] in the messages it takes for none to be over [maxBytes]: as it is when it fits, or cut between words, each piece
 * beginning with its number. What it quotes stays at the start of the first. Null when it takes more than [MAX_PIECES].
 */
fun piecesOf(text: String, maxBytes: Int): List<String>? {
    if (text.encodeToByteArray().size <= maxBytes) return listOf(text)
    val body = replyIn(text)?.body ?: text
    val quote = text.dropLast(body.length)
    val pieces = mutableListOf<String>()
    var rest = body.trim()
    while (rest.isNotEmpty()) {
        val room = maxBytes - MARK_BYTES - if (pieces.isEmpty()) quote.encodeToByteArray().size else 0
        if (pieces.size == MAX_PIECES || room < MIN_PIECE_BYTES) return null
        val end = cutIn(rest, room)
        pieces += rest.take(end).trimEnd()
        rest = rest.drop(end).trimStart()
    }
    return pieces.mapIndexed { i, piece -> "${if (i == 0) quote else ""}${i + 1}/${pieces.size} $piece" }
}

/** Where to cut [text] for its start to take [room] bytes at most: after a word or, in one that is too long, after a whole character. */
private fun cutIn(text: String, room: Int): Int {
    val characters = BreakIterator.getCharacterInstance().apply { setText(text) }
    var end = 0
    var afterWord = 0
    var left = room
    while (true) {
        val next = characters.next()
        if (next == BreakIterator.DONE) return text.length
        left -= text.substring(end, next).encodeToByteArray().size
        if (left < 0) break
        end = next
        if (text[next - 1].isWhitespace()) afterWord = next
    }
    if (text[end].isWhitespace()) return end
    if (afterWord > 0) return afterWord
    if (end > 0) return end
    // A single character made of so many that it does not fit whole.
    left = room
    while (true) {
        val code = text.codePointAt(end)
        left -= String(Character.toChars(code)).encodeToByteArray().size
        if (left < 0) return end
        end += Character.charCount(code)
    }
}

/** [text], up to where it was being typed, with an emoticon at its end turned into an emoji. */
fun withEmoji(text: String): String {
    val face = typed.find(text)?.groupValues?.get(1) ?: return text
    return emoticons[face]?.let { text.dropLast(face.length) + it } ?: text
}

/** What was typed of a name after an @ at the end of [text]; null when no name is being typed. */
fun mentionIn(text: String): String? = wanted.find(text)?.groupValues?.get(1)

/** [text] with the name being typed made whole. */
fun withMention(text: String, name: String): String = text.dropLast(mentionIn(text)?.length ?: 0) + name + " "

/** The colour a name always has, from 0 to 359, as in the version for computers. */
fun hueOf(name: String): Int = (name.fold(0L) { hash, char -> (hash * 31 + char.code) and 0xFFFFFFFFL } % 360).toInt()
