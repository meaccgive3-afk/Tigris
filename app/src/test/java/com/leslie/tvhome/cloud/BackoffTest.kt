package com.leslie.tvhome.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BackoffTest {
    @Test fun delaysStayInsideTheCeilingAndGrow() {
        val b = Backoff(baseMs = 1_000, capMs = 300_000, random = Random(7))
        var maxSeen = 0L
        repeat(30) { i ->
            val ceiling = minOf(300_000L, 1_000L shl minOf(i, 20))
            val d = b.nextDelayMs()
            assertTrue("attempt $i delay $d above $ceiling", d <= maxOf(ceiling, 500L))
            assertTrue(d >= 500L)
            maxSeen = maxOf(maxSeen, d)
        }
        assertTrue("late attempts should reach tens of seconds", maxSeen > 30_000)
    }

    @Test fun resetStartsOver() {
        val b = Backoff(random = Random(1))
        repeat(10) { b.nextDelayMs() }
        b.reset()
        assertEquals(0, b.attempts)
        assertTrue(b.nextDelayMs() <= 1_000)
    }
}
