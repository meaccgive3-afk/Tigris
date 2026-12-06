package com.leslie.tvhome

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoUnit
import kotlin.math.*

/**
 * Offline prayer times from standard solar-position formulas (Meeus-style low-precision
 * sun, accurate to about a minute). No network, no Google services. Method angles follow the
 * published definitions of each authority; Umm al-Qura is the default (Saudi Arabia).
 */
enum class PrayerMethod(val fajrAngle: Double, val ishaAngle: Double, val ishaMinutes: Int?, val label: String) {
    UMM_AL_QURA(18.5, 0.0, 90, "Umm al-Qura"),
    MWL(18.0, 17.0, null, "Muslim World League"),
    EGYPT(19.5, 17.5, null, "Egyptian General Authority"),
    KARACHI(18.0, 18.0, null, "Karachi"),
    ISNA(15.0, 15.0, null, "ISNA"),
}

enum class Prayer { FAJR, DHUHR, ASR, MAGHRIB, ISHA }

data class PrayerDay(val date: LocalDate, val sunrise: ZonedDateTime, val times: Map<Prayer, ZonedDateTime>)

object PrayerTimes {
    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)
    private fun fix(a: Double, b: Double) = a - b * floor(a / b)

    private class Sun(val declination: Double, val equation: Double)

    private fun julian(date: LocalDate): Double {
        var y = date.year; var m = date.monthValue
        if (m <= 2) { y -= 1; m += 12 }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + date.dayOfMonth + b - 1524.5
    }

    /** Sun position at 12:00 UT of the given Julian day (declination in degrees, equation of time in hours). */
    private fun sun(jd: Double): Sun {
        val d = jd - 2451545.0
        val g = fix(357.529 + 0.98560028 * d, 360.0)
        val q = fix(280.459 + 0.98564736 * d, 360.0)
        val l = fix(q + 1.915 * sin(rad(g)) + 0.020 * sin(rad(2 * g)), 360.0)
        val e = 23.439 - 0.00000036 * d
        val ra = deg(atan2(cos(rad(e)) * sin(rad(l)), cos(rad(l)))) / 15.0
        val eqt = q / 15.0 - fix(ra, 24.0)
        val decl = deg(asin(sin(rad(e)) * sin(rad(l))))
        return Sun(decl, if (eqt > 12) eqt - 24 else if (eqt < -12) eqt + 24 else eqt)
    }

    private fun angleTime(angle: Double, noon: Double, lat: Double, decl: Double, ccw: Boolean): Double {
        val cosH = (-sin(rad(angle)) - sin(rad(lat)) * sin(rad(decl))) / (cos(rad(lat)) * cos(rad(decl)))
        val h = deg(acos(cosH.coerceIn(-1.0, 1.0))) / 15.0
        return noon + if (ccw) -h else h
    }

    private fun asrTime(noon: Double, lat: Double, decl: Double, factor: Int): Double {
        val a = -deg(atan(1.0 / (factor + tan(rad(abs(lat - decl))))))
        return angleTime(a, noon, lat, decl, false)
    }

    private fun isRamadan(date: LocalDate): Boolean = HijrahDate.from(date).get(java.time.temporal.ChronoField.MONTH_OF_YEAR) == 9

    fun compute(date: LocalDate, lat: Double, lon: Double, zone: ZoneId, method: PrayerMethod = PrayerMethod.UMM_AL_QURA): PrayerDay {
        val start = date.atStartOfDay(zone)
        val tz = zone.rules.getOffset(start.toInstant()).totalSeconds / 3600.0
        val s = sun(julian(date) + 0.5 - tz / 24.0 + 0.0)
        val noon = 12 + tz - lon / 15.0 - s.equation
        val sunrise = angleTime(0.833, noon, lat, s.declination, true)
        val sunset = angleTime(0.833, noon, lat, s.declination, false)
        val fajr = angleTime(method.fajrAngle, noon, lat, s.declination, true)
        val asr = asrTime(noon, lat, s.declination, 1)
        val isha = if (method.ishaMinutes != null) sunset + (if (isRamadan(date)) 120 else method.ishaMinutes) / 60.0
        else angleTime(method.ishaAngle, noon, lat, s.declination, false)
        fun at(h: Double): ZonedDateTime = start.plus(((h + 1.0 / 60.0 * 0) * 3600.0).roundToLong(), ChronoUnit.SECONDS)
            .truncatedTo(ChronoUnit.MINUTES).let { if (h.isNaN()) start else it }
        // Round to the next minute for the safe side, as most published timetables do.
        fun safe(h: Double) = at(h).plusMinutes(1)
        return PrayerDay(
            date, at(sunrise),
            mapOf(
                Prayer.FAJR to safe(fajr), Prayer.DHUHR to safe(noon + 1.0 / 60.0),
                Prayer.ASR to safe(asr), Prayer.MAGHRIB to safe(sunset),
                Prayer.ISHA to safe(isha),
            ),
        )
    }

    /** The next prayer strictly after [now], looking into tomorrow if today's are over. */
    fun next(now: ZonedDateTime, lat: Double, lon: Double, method: PrayerMethod): Pair<Prayer, ZonedDateTime> {
        for (offset in 0L..1L) {
            val day = compute(now.toLocalDate().plusDays(offset), lat, lon, now.zone, method)
            day.times.entries.sortedBy { it.value }.firstOrNull { it.value.isAfter(now) }?.let { return it.key to it.value }
        }
        error("unreachable")
    }
}
