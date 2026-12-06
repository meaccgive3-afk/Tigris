package com.leslie.tvhome

import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PrayerTimesTest {
    private val riyadh = ZoneId.of("Asia/Riyadh")
    private fun minutes(h: Int, m: Int) = h * 60 + m

    private fun check(date: LocalDate, expected: Map<Prayer, Int>) {
        val d = PrayerTimes.compute(date, 24.7136, 46.6753, riyadh, PrayerMethod.UMM_AL_QURA)
        for ((p, want) in expected) {
            val t = d.times.getValue(p)
            val got = t.hour * 60 + t.minute
            assertTrue("$date $p got ${t.toLocalTime()} want ${want / 60}:${want % 60}", abs(got - want) <= 2)
        }
    }
    private fun abs(i: Int) = if (i < 0) -i else i

    /** Reference: Aladhan API, method 4 (Umm al-Qura), 24.7136N 46.6753E, fetched Dec 6 2026. */
    @Test fun december() = check(LocalDate.of(2026, 12, 6), mapOf(
        Prayer.FAJR to minutes(5, 1), Prayer.DHUHR to minutes(11, 44), Prayer.ASR to minutes(14, 45),
        Prayer.MAGHRIB to minutes(17, 4), Prayer.ISHA to minutes(18, 34)))

    /** Ramadan 2026: Isha is 120 minutes after Maghrib. */
    @Test fun ramadan() = check(LocalDate.of(2026, 3, 1), mapOf(
        Prayer.FAJR to minutes(4, 58), Prayer.DHUHR to minutes(12, 6), Prayer.ASR to minutes(15, 25),
        Prayer.MAGHRIB to minutes(17, 56), Prayer.ISHA to minutes(19, 56)))
}
