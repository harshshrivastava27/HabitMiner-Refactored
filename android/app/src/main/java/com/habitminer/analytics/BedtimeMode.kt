package com.habitminer.analytics

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Bedtime mode: from tonight's bedtime until 05:00, the apps you want to use less get the mindful
 * pause. Pure; times are epoch millis read in [zone].
 */
object BedtimeMode {

    /** The pause ends at this clock time. */
    private val END: LocalTime = LocalTime.of(5, 0)

    /**
     * True when [now] is inside the bedtime window that starts at [bedtimeMs] and ends at the next
     * 05:00. A bedtime after midnight (before 05:00) belongs to the night before, so
     * [weeknightsOnly] skips Friday and Saturday nights by that night's date.
     */
    fun active(
        bedtimeMs: Long?,
        now: Long,
        zone: ZoneId,
        weeknightsOnly: Boolean,
    ): Boolean {
        if (bedtimeMs == null || now < bedtimeMs) return false
        val bed = Instant.ofEpochMilli(bedtimeMs).atZone(zone)
        var end = bed.toLocalDate().atTime(END).atZone(zone)
        if (!end.isAfter(bed)) end = end.plusDays(1)
        if (now >= end.toInstant().toEpochMilli()) return false
        val night = if (bed.toLocalTime() < END) bed.toLocalDate().minusDays(1) else bed.toLocalDate()
        if (weeknightsOnly && night.dayOfWeek in setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)) return false
        return true
    }
}
