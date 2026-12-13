package com.habitminer.analytics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BedtimeModeTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    // Monday 2026-12-14 is a weeknight; Friday 2026-12-18 is not.
    private fun at(day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private val mondayBed = at(14, 23, 0)

    @Test
    fun beforeBedtimeIsNotActive() {
        assertFalse(BedtimeMode.active(mondayBed, at(14, 22, 0), zone, weeknightsOnly = false))
    }

    @Test
    fun afterBedtimeIsActive() {
        assertTrue(BedtimeMode.active(mondayBed, at(14, 23, 30), zone, weeknightsOnly = false))
    }

    @Test
    fun at0459IsStillActive() {
        assertTrue(BedtimeMode.active(mondayBed, at(15, 4, 59), zone, weeknightsOnly = false))
    }

    @Test
    fun at0500IsNotActive() {
        assertFalse(BedtimeMode.active(mondayBed, at(15, 5, 0), zone, weeknightsOnly = false))
    }

    @Test
    fun fridayNightIsSkippedWithWeeknightsOnly() {
        val fridayBed = at(18, 23, 0)
        assertTrue(BedtimeMode.active(fridayBed, at(19, 1, 0), zone, weeknightsOnly = false))
        assertFalse(BedtimeMode.active(fridayBed, at(19, 1, 0), zone, weeknightsOnly = true))
    }

    @Test
    fun nullBedtimeIsNotActive() {
        assertFalse(BedtimeMode.active(null, at(14, 23, 30), zone, weeknightsOnly = false))
    }
}
