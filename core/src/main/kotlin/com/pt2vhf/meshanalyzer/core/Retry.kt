package com.pt2vhf.meshanalyzer.core

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS

/** How long a message that did not arrive keeps being sent. The time without the radio does not count, up to [KEEP_AWAY_MS]. */
const val KEEP_MS = 24 * HOUR_MS

/** The same in a channel, where what is said is soon out of place. */
const val KEEP_CHANNEL_MS = 6 * HOUR_MS

/** How long a message goes on after it was written, or last sent by hand, whatever happens. After that it would be too old. */
const val KEEP_AWAY_MS = 72 * HOUR_MS

// From a moment ago to most of a day, so that a short silence costs little and a long one is waited for.
private val waits = listOf(2 * MINUTE_MS, 5 * MINUTE_MS, 15 * MINUTE_MS, 45 * MINUTE_MS, 2 * HOUR_MS, 4 * HOUR_MS, 8 * HOUR_MS)

// They all fit in [KEEP_CHANNEL_MS]. Each send may be three transmissions, which others repeat.
private val channelWaits = listOf(2, 5, 15, 30, 60, 60, 90, 90).map { it * MINUTE_MS }

/** How many times a message is sent at most, the first one included. Those because the one it is for was heard do not count. */
val MAX_TRIES = waits.size + 1
val MAX_CHANNEL_TRIES = channelWaits.size + 1

private const val CHANCE_REST_MS = 5 * MINUTE_MS

/** Between sends because someone was heard, after [failures] of them in a row came to nothing. */
fun chanceRest(failures: Int): Long = CHANCE_REST_MS shl (failures - 1).coerceIn(0, 4)

/** How long after no neighbour was heard one that is heard makes a chance for what waits in the channels. */
const val NEW_NEIGHBOUR_MS = 10 * MINUTE_MS

/** How long to wait before sending again what has been sent [tries] times. Hearing the one it is for makes it sooner. */
fun resendAfter(tries: Int, inChannel: Boolean = false): Long = (if (inChannel) channelWaits else waits).let { it[(tries - 1).coerceIn(it.indices)] }
