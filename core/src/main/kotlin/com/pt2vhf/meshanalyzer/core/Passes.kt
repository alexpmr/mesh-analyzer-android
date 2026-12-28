package com.pt2vhf.meshanalyzer.core

/** Coming back to a place from farther than this is passing through it again. */
const val AWAY_M = 500.0

/** Tells one pass through a place from the next, so that a parked phone does not confirm the same place over and over. */
class PassWatch(recent: Map<Cell, Pair<Double, Double>> = emptyMap()) {
    // Where in each place something was heard since the phone was last away from it.
    private val here = HashMap(recent)

    @Synchronized
    fun onFix(fix: Fix) {
        here.values.removeIf { (lat, lon) -> distanceM(lat, lon, fix.lat, fix.lon) > AWAY_M }
    }

    /** Whether something heard at this place is the first of a pass through it. */
    @Synchronized
    fun begins(lat: Double, lon: Double): Boolean = here.putIfAbsent(testPlaceOf(lat, lon), lat to lon) == null
}

private const val MOST_PASSES = 5

private val Quality.weight
    get() = when (this) {
        Quality.STRONG -> 1f
        Quality.FAIR -> 0.65f
        Quality.WEAK -> 0.3f
        Quality.SILENT -> 0f
    }

/** The passes through a place with something heard there, by the clearest of each. */
class Passes {
    var count = 0
        private set
    private var before = 0f
    private var latest = 0f
    private var day = 0L

    /** [begins] is null for a reading from before the passes were told apart, when each day counts as one. */
    fun add(quality: Quality, begins: Boolean?, onDay: Long) {
        if (count == 0 || (begins ?: (onDay != day))) {
            count++
            before += latest
            latest = 0f
        }
        latest = maxOf(latest, quality.weight)
        day = onDay
    }

    /** How good the signal was on average, from 0 to 1. */
    val signal get() = if (count == 0) 0f else (before + latest) / count

    /** From 0 to 1: how many times the coverage was confirmed, and with how good a signal. */
    val intensity get() = count.coerceAtMost(MOST_PASSES) * signal / MOST_PASSES
}
