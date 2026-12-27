package com.pt2vhf.meshanalyzer.core

// With less than this, the share of the hours says nothing.
private const val MIN_HOURS = 2

/**
 * How a repeater has done. [hours] is in how many of the [listened] ones it gave a sign, and [routes] how many of the
 * traceroutes heard went through it.
 */
data class RepeaterHealth(val node: NodeFacts, val hours: Int, val listened: Int, val routes: Int) {
    /** From 0 to 1; null while the app has not listened for long enough. */
    val availability: Float? get() = if (listened < MIN_HOURS) null else hours.toFloat() / listened
}

/**
 * The repeaters among [nodes], the ones that need care first. [signs] has the hours in which each node gave a sign of life,
 * with those in which the app heard anything at all under 0: a silence counts only while someone was listening. [firsts] is
 * the hour in which each was first known, as nothing can be said of the ones before. [routes] has the nodes in the middle of each traceroute.
 */
fun repeatersIn(nodes: List<NodeFacts>, signs: Map<Int, Set<Long>>, firsts: Map<Int, Long>, routes: List<Set<Int>>): List<RepeaterHealth> {
    val listening = signs[0].orEmpty()
    return nodes.filter { it.isRepeater }.map { node ->
        val heard = signs[node.num].orEmpty() intersect listening
        RepeaterHealth(node, heard.size, listening.count { it >= (firsts[node.num] ?: 0) }, routes.count { node.num in it })
    }.sortedWith(compareBy({ it.availability == null }, { it.availability }, { -(it.node.heardAt ?: 0) }))
}
