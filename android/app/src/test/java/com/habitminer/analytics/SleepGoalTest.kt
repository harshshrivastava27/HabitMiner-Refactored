package com.habitminer.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class SleepGoalTest {
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val min = TimeUtil.MINUTE

    private fun ist(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    private fun date(mo: Int, d: Int): LocalDate = LocalDate.of(2026, mo, d)

    // --- asleepBy / inBedBy ---

    @Test
    fun asleepByAndInBedByWorkBackFromTheAlarm() {
        val alarm = ist(2026, 12, 14, 7, 0)
        assertEquals(ist(2026, 12, 13, 23, 0), SleepGoal.asleepBy(alarm, 480))
        assertEquals(ist(2026, 12, 13, 22, 45), SleepGoal.inBedBy(alarm, 480))
        assertEquals(ist(2026, 12, 13, 21, 45), SleepGoal.inBedBy(alarm, 540))
    }

    // --- tonightsBedtime ---

    @Test
    fun manualBedtimeComingTonight() {
        val s = SleepGoal.Settings(manualBedtimeMin = 23 * 60 + 30)
        assertEquals(ist(2026, 12, 13, 23, 30), SleepGoal.tonightsBedtime(s, null, ist(2026, 12, 13, 20, 0), zone))
    }

    @Test
    fun manualBedtimeJustPassedIsStillTonight() {
        val s = SleepGoal.Settings(manualBedtimeMin = 23 * 60 + 30)
        assertEquals(ist(2026, 12, 13, 23, 30), SleepGoal.tonightsBedtime(s, null, ist(2026, 12, 14, 1, 0), zone))
    }

    @Test
    fun manualBedtimePassedThreeHoursAgoIsNotTonight() {
        val s = SleepGoal.Settings(manualBedtimeMin = 23 * 60 + 30)
        // 23:30 on the 13th passed 4.5 h ago, so it is no longer tonight: the coming 23:30 is the 14th.
        assertEquals(ist(2026, 12, 14, 23, 30), SleepGoal.tonightsBedtime(s, null, ist(2026, 12, 14, 4, 0), zone))
    }

    @Test
    fun manualAfterMidnightInTheEveningMeansTheComingNight() {
        val s = SleepGoal.Settings(manualBedtimeMin = 30)
        assertEquals(ist(2026, 12, 14, 0, 30), SleepGoal.tonightsBedtime(s, null, ist(2026, 12, 13, 21, 0), zone))
    }

    @Test
    fun alarmDerivedBedtimeWithinADay() {
        val alarm = ist(2026, 12, 14, 7, 0)
        assertEquals(
            ist(2026, 12, 13, 22, 45),
            SleepGoal.tonightsBedtime(SleepGoal.Settings(), alarm, ist(2026, 12, 13, 20, 0), zone),
        )
    }

    @Test
    fun noBedtimeWhenNoManualAndNoAlarmSoon() {
        val now = ist(2026, 12, 13, 20, 0)
        assertNull(SleepGoal.tonightsBedtime(SleepGoal.Settings(), null, now, zone))
        // Alarm 35 h away: outside the next 24 h.
        assertNull(SleepGoal.tonightsBedtime(SleepGoal.Settings(), ist(2026, 12, 15, 7, 0), now, zone))
    }

    // --- debt ---

    @Test
    fun debtCountsWindowSkipsEmptyNightsAndNetsSurplus() {
        val nights = listOf(
            date(12, 13) to 450 * min, // 30 min short
            date(12, 12) to 360 * min, // 120 min short
            date(12, 11) to 540 * min, // 60 min surplus
            date(12, 10) to 0L, // no data, skipped
            date(12, 7) to 480 * min, // inside the window, exactly on goal
            date(12, 6) to 100 * min, // 8 days back, outside
            date(12, 14) to 100 * min, // after today, outside
        )
        val d = SleepGoal.debt(nights, 480, date(12, 13))
        // Net 30 + 120 - 60 + 0 = 90 min over 4 nights; 90 / 7 = 12.9 min, rounded up to 15 min.
        assertEquals(SleepGoal.Debt(4, 90 * min, 90 * min / 4, 15 * min, 27_450_000), d)
    }

    @Test
    fun allSurplusMeansNoDebt() {
        val nights = listOf(date(12, 13) to 600 * min, date(12, 12) to 540 * min)
        assertEquals(SleepGoal.Debt(2, 0, 0, 0, 34_200_000), SleepGoal.debt(nights, 480, date(12, 13)))
    }

    @Test
    fun noNightsGivesEmptyDebt() {
        assertEquals(SleepGoal.Debt(0, 0, 0, 0), SleepGoal.debt(emptyList(), 480, date(12, 13)))
    }

    @Test
    fun catchUpRoundsUpToFiveMinutes() {
        // 200 min / 7 = 28.57 min -> 30 min.
        assertEquals(SleepGoal.Debt(1, 200 * min, 200 * min, 30 * min, 16_800_000),
            SleepGoal.debt(listOf(date(12, 13) to 280 * min), 480, date(12, 13)))
        // 35 min / 7 = 5 min exactly -> 5 min.
        assertEquals(SleepGoal.Debt(1, 35 * min, 35 * min, 5 * min, 26_700_000),
            SleepGoal.debt(listOf(date(12, 13) to 445 * min), 480, date(12, 13)))
        // 36 min / 7 = 5.14 min -> 10 min.
        assertEquals(SleepGoal.Debt(1, 36 * min, 36 * min, 10 * min, 26_640_000),
            SleepGoal.debt(listOf(date(12, 13) to 444 * min), 480, date(12, 13)))
    }

    @Test
    fun catchUpIsCappedAtSixtyMinutes() {
        // 479 min / 7 = 68 min, capped at 60.
        assertEquals(SleepGoal.Debt(1, 479 * min, 479 * min, 60 * min, 60_000),
            SleepGoal.debt(listOf(date(12, 13) to 1 * min), 480, date(12, 13)))
    }

    // --- shortNightSuggestion ---

    @Test
    fun shortNightWithAlarmAndUsual() {
        val alarm = ist(2026, 12, 14, 7, 0)
        val text = SleepGoal.shortNightSuggestion(310 * min, 410 * min, null, alarm, zone)
        assertEquals(
            "You slept 5h 10m, about 1h 40m less than usual. Aim for at least 7h tonight: be in bed by 23:45 for your 07:00 alarm.",
            text,
        )
    }

    @Test
    fun shortNightWithUsualButNoAlarm() {
        val text = SleepGoal.shortNightSuggestion(310 * min, 410 * min, null, null, zone)
        assertEquals("You slept 5h 10m, about 1h 40m less than usual. Aim for at least 7h tonight.", text)
    }

    @Test
    fun shortNightWithoutUsualOrAlarm() {
        assertEquals("You slept 5h 10m. Aim for at least 7h tonight.",
            SleepGoal.shortNightSuggestion(310 * min, null, null, null, zone))
    }

    @Test
    fun shortNightWithoutUsualButWithAlarm() {
        val alarm = ist(2026, 12, 14, 7, 0)
        assertEquals(
            "You slept 5h 10m. Aim for at least 7h tonight: be in bed by 23:45 for your 07:00 alarm.",
            SleepGoal.shortNightSuggestion(310 * min, null, null, alarm, zone),
        )
    }

    @Test
    fun goalAboveSevenHoursRaisesTheTarget() {
        val alarm = ist(2026, 12, 14, 7, 0)
        val s = SleepGoal.Settings(goalMin = 510)
        assertEquals(
            "You slept 5h 10m, about 1h 40m less than usual. Aim for at least 8h 30m tonight: be in bed by 22:15 for your 07:00 alarm.",
            SleepGoal.shortNightSuggestion(310 * min, 410 * min, s, alarm, zone),
        )
    }

    @Test
    fun goalBelowSevenHoursKeepsSevenHourTarget() {
        val s = SleepGoal.Settings(goalMin = 360)
        assertEquals("You slept 5h 10m. Aim for at least 7h tonight.",
            SleepGoal.shortNightSuggestion(310 * min, null, s, null, zone))
    }

    @Test
    fun usualAboveSevenHoursRaisesTheTarget() {
        assertEquals(
            "You slept 7h 30m, about 1h 30m less than usual. Aim for at least 9h tonight.",
            SleepGoal.shortNightSuggestion(450 * min, 540 * min, null, null, zone),
        )
    }

    @Test
    fun noSuggestionForANormalNight() {
        // Not under 6 h, and not an hour short of a usual 7 h.
        assertNull(SleepGoal.shortNightSuggestion(420 * min, 420 * min, null, null, zone))
        assertNull(SleepGoal.shortNightSuggestion(390 * min, null, null, null, zone))
    }

    // --- debtText ---

    @Test
    fun debtTextWithBedtime() {
        val d = SleepGoal.Debt(5, 200 * min, 40 * min, 30 * min)
        assertEquals(
            "You're 3h 20m behind your 8h goal this week. Sleep about 30m more each night to catch up: aim to be asleep by 22:30.",
            SleepGoal.debtText(d, 480, ist(2026, 12, 13, 23, 0), zone),
        )
    }

    @Test
    fun debtTextWithoutBedtime() {
        val d = SleepGoal.Debt(5, 200 * min, 40 * min, 30 * min)
        assertEquals(
            "You're 3h 20m behind your 8h goal this week. Sleep about 30m more each night to catch up.",
            SleepGoal.debtText(d, 480, null, zone),
        )
    }

    @Test
    fun debtTextOnTrack() {
        assertEquals("Well done, you're meeting your 8h goal: 8h 33m a day on average this week. Keep it up.",
            SleepGoal.debtText(SleepGoal.Debt(7, 0, 0, 0, 513 * min), 480, null, zone))
    }

    @Test
    fun napsCountTowardsTheGoal() {
        // Night minutes and nap minutes of a real week: short on nights alone, over goal with naps.
        val nights = listOf(381L, 385, 500, 401, 397, 585, 470)
        val naps = listOf(0L, 299, 130, 0, 0, 46, 0)
        val today = date(12, 26)
        val days = nights.indices.map { today.minusDays(6L - it) to (nights[it] + naps[it]) * min }
        val d = SleepGoal.debt(days, 480, today)
        assertEquals(0L, d.debtMs)
        assertEquals(7, d.nights)
        assertEquals((nights.sum() + naps.sum()) * min / 7, d.avgSleptMs)
    }

    @Test
    fun debtTextWithNoNights() {
        assertEquals("Not enough nights yet to compare with your 8h goal.",
            SleepGoal.debtText(SleepGoal.Debt(0, 0, 0, 0), 480, null, zone))
    }

    @Test
    fun anEveningAlarmIsNotAWakeUpAlarm() {
        // 13 Dec, 13:45: the next alarm is a 22:30 reminder. It must not make 14:15 "bedtime".
        val now = ist(2026, 12, 13, 13, 45)
        assertNull(SleepGoal.tonightsBedtime(SleepGoal.Settings(), ist(2026, 12, 13, 22, 30), now, zone))
        assertFalse(SleepGoal.isWakeAlarm(ist(2026, 12, 13, 22, 30), zone))
        assertFalse(SleepGoal.isWakeAlarm(ist(2026, 12, 14, 2, 59), zone))
        assertTrue(SleepGoal.isWakeAlarm(ist(2026, 12, 14, 3, 0), zone))
        assertTrue(SleepGoal.isWakeAlarm(ist(2026, 12, 14, 12, 59), zone))
        assertFalse(SleepGoal.isWakeAlarm(ist(2026, 12, 14, 13, 0), zone))
        // A morning alarm still works.
        assertEquals(ist(2026, 12, 13, 22, 45), SleepGoal.tonightsBedtime(SleepGoal.Settings(), ist(2026, 12, 14, 7, 0), now, zone))
        // And the short-night tip leaves an evening alarm out.
        assertEquals(
            "You slept 5h 10m. Aim for at least 7h tonight.",
            SleepGoal.shortNightSuggestion(5 * 60 * min + 10 * min, null, null, ist(2026, 12, 13, 22, 30), zone),
        )
    }
}
