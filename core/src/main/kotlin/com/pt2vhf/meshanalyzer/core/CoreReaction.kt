package com.pt2vhf.meshanalyzer.core

import okio.Buffer
import okio.ByteString

// MeshCore has no reactions of its own, so the apps write them as texts. This is the way of MeshCore One, which the version for
// computers also uses: the emoji, whose message it is when more than two are talking, and in another line what names the message.

private const val HASH_LETTERS = "0123456789abcdefghjkmnpqrstvwxyz"
private const val HASH_BYTES = 5
private const val MAX_EMOJI_BYTES = 40
private val afterName = Regex("""^@\[(.+)]([^\n\[\]]+)\n(\w{8})$""")
private val beforeName = Regex("""^([^\n@\[\]]+)@\[(.+)]\n(\w{8})$""")
private val withoutName = Regex("""^([^\n@\[\]]+)\n(\w{8})$""")

/** A text that has the form of a reaction. [author] is whose message it is to: a name, or in a room the start of a key. */
data class CoreReaction(val emoji: String, val author: String?, val hash: String)

/** Null for any other text. Some of those have the form of one all the same, so only a message with that hash makes it one. */
fun coreReactionIn(text: String): CoreReaction? {
    val found = afterName.find(text)?.destructured?.let { (author, emoji, hash) -> CoreReaction(emoji, author, hash) }
        ?: beforeName.find(text)?.destructured?.let { (emoji, author, hash) -> CoreReaction(emoji, author, hash) }
        ?: withoutName.find(text)?.destructured?.let { (emoji, hash) -> CoreReaction(emoji, null, hash) }
        ?: return null
    // Letters that look like a number may have been taken for one.
    val hash = found.hash.lowercase().replace('o', '0').replace('i', '1').replace('l', '1')
    return found.copy(hash = hash).takeIf { isEmoji(found.emoji) && hash.all { it in HASH_LETTERS } }
}

private fun isEmoji(text: String) =
    text.encodeToByteArray().size <= MAX_EMOJI_BYTES && text.none { it.isLetter() || it.isWhitespace() } && text.any { it.code >= 0x2000 }

/** The text that reacts with [emoji]. In a channel [author] is the name of whose message it is to, and in a room what [roomAuthor] gives. */
fun coreReactionText(emoji: String, author: String?, hash: String) = (if (author == null) "" else "@[$author]") + "$emoji\n$hash"

fun roomAuthor(node: Int) = "%08X".format(node)

/** What names a message in private or in a channel, sent at [stamp] by the clock of who wrote it, without the name that goes before it. */
fun coreHash(text: String, stamp: Long) = hashText(Buffer().writeUtf8(text).writeIntLe(stamp.toInt()).sha256())

/** What names a message in a room, which has another time for each one who gets it. */
fun roomHash(text: String) = hashText(Buffer().writeByte(1).writeUtf8(text).sha256())

private fun hashText(hash: ByteString): String {
    val bits = (0..<HASH_BYTES).fold(0L) { all, i -> (all shl 8) or (hash[i].toLong() and 0xFF) }
    return (HASH_BYTES * 8 - 5 downTo 0 step 5).map { HASH_LETTERS[(bits shr it and 31).toInt()] }.joinToString("")
}
