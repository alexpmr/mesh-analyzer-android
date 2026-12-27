package com.pt2vhf.meshanalyzer.core

private const val HOUR_MS = 60 * 60_000L

/** A favorite this quiet is told of, unless it has been gone for so long that it is no news. */
const val SILENT_MS = 6 * HOUR_MS
private const val FORGOTTEN_MS = 30 * 24 * HOUR_MS
private const val BATTERY_NEWS_MS = 24 * HOUR_MS
private const val LOW_BATTERY = 20
private const val BUSY_CHANNEL = 30f

// A problem already told of is over only some way past the limit, or it would come and go with each reading.
private const val BATTERY_SLACK = 5
private const val CHANNEL_SLACK = 5f

private val repeaterRoles = setOf("ROUTER", "ROUTER_CLIENT", "REPEATER", "ROUTER_LATE")

val NodeFacts.isRepeater get() = role in repeaterRoles

enum class Trouble { SILENT, BATTERY, BUSY }

/** Something wrong with [node], or with the channel when it is 0. */
data class Problem(val trouble: Trouble, val node: Int = 0) {
    override fun toString() = "$trouble:$node"

    companion object {
        fun of(text: String): Problem? {
            val (trouble, node) = text.split(':').takeIf { it.size == 2 } ?: return null
            return Problem(Trouble.entries.find { it.name == trouble } ?: return null, node.toIntOrNull() ?: return null)
        }
    }
}

/**
 * What is wrong with the network now, by the same limits as in the version for computers. [told] is what the person already
 * knows of, and [channelUse] what the radio [own] last said, in percent, or null when that is old.
 */
fun problemsIn(nodes: List<NodeFacts>, channelUse: Float?, own: Int, told: Set<Problem>, now: Long): Set<Problem> = buildSet {
    for (node in nodes) {
        val age = now - (node.heardAt ?: continue)
        if (node.num == own) continue
        // A MeshCore node may tell of itself only twice a day.
        if (node.isFavorite && !node.isMeshCore && age in SILENT_MS..FORGOTTEN_MS) add(Problem(Trouble.SILENT, node.num))
        val low = Problem(Trouble.BATTERY, node.num)
        val limit = if (low in told) LOW_BATTERY + BATTERY_SLACK else LOW_BATTERY
        // A radio without a battery says 0.
        if ((node.isFavorite || node.isRepeater) && age < BATTERY_NEWS_MS && node.battery in 1..<limit) add(low)
        // Not heard lately, it says nothing about the battery being well again.
        else if (low in told && age >= BATTERY_NEWS_MS) add(low)
    }
    val busy = Problem(Trouble.BUSY)
    if (if (channelUse == null) busy in told else channelUse > BUSY_CHANNEL - if (busy in told) CHANNEL_SLACK else 0f) add(busy)
}

/** Whether [text] calls one of [names], as a word of its own: a short name may be part of any other word. */
fun isCalled(text: String, names: List<String?>): Boolean {
    val plain = text.plain()
    return names.mapNotNull { it?.plain()?.trim() }.filter { it.length >= 2 }.any { name ->
        generateSequence(plain.indexOf(name)) { plain.indexOf(name, it + 1) }.takeWhile { it >= 0 }.any { at ->
            plain.getOrNull(at - 1)?.isLetterOrDigit() != true && plain.getOrNull(at + name.length)?.isLetterOrDigit() != true
        }
    }
}
