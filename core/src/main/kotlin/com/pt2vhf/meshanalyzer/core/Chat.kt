package com.pt2vhf.meshanalyzer.core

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
