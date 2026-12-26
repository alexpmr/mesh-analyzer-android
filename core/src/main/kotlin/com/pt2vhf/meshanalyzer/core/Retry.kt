package com.pt2vhf.meshanalyzer.core

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS

/** How long a message that did not arrive keeps being sent. In a channel, what is said is soon out of place. */
const val KEEP_PRIVATE_MS = 24 * HOUR_MS
const val KEEP_CHANNEL_MS = 2 * HOUR_MS

// From a moment ago to most of a day, so that a short silence costs little and a long one is waited for.
private val waits = listOf(2 * MINUTE_MS, 5 * MINUTE_MS, 15 * MINUTE_MS, 45 * MINUTE_MS, 2 * HOUR_MS, 4 * HOUR_MS, 8 * HOUR_MS)

/** How many times a message is sent at most, the first one included. */
val MAX_TRIES = waits.size + 1

/** How long to wait before sending again what has been sent [tries] times. Hearing the one it is for makes it sooner. */
fun resendAfter(tries: Int): Long = waits[(tries - 1).coerceIn(waits.indices)]
