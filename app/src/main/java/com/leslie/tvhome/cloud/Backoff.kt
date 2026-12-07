package com.leslie.tvhome.cloud

import kotlin.random.Random

/** Exponential backoff with full jitter: delay is uniform in [0, min(cap, base * 2^attempt)]. */
class Backoff(private val baseMs: Long = 1_000, private val capMs: Long = 300_000, private val random: Random = Random.Default) {
    private var attempt = 0

    fun nextDelayMs(): Long {
        val ceiling = minOf(capMs, baseMs shl minOf(attempt, 20))
        attempt++
        // A floor keeps a tight loop from forming if the random draw is near zero.
        return maxOf(500L, random.nextLong(ceiling + 1))
    }

    fun reset() { attempt = 0 }
    val attempts: Int get() = attempt
}
