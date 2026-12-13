package com.habitminer.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

private val SP_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

// 2026-12-13 is a Sunday; 12-14 Monday, 12-17 Thursday, 12-18 Friday, 12-19 Saturday, 12-20 Sunday.
private val SP_SUN: LocalDate = LocalDate.of(2026, 12, 13)

private fun sp(
    date: LocalDate,
    h: Int,
    m: Int = 0,
): Long = TimeUtil.at(date, h, m, SP_ZONE)

private fun sent(
    kind: PromptKind,
    time: Long,
) = SentPrompt(kind, time)

private val SP_HOUR = TimeUtil.HOUR
private val SP_MIN = TimeUtil.MINUTE

class SleepPromptsTest {

    // ---- Bedtime reminder -------------------------------------------------------------------

    private fun bedDue(
        bedtime: Long?,
        now: Long,
        on: Boolean = true,
        reminderOn: Boolean = true,
        lead: Int = 30,
        weeknightsOnly: Boolean = false,
        sentList: List<SentPrompt> = emptyList(),
    ) = SleepPrompts.bedtimeReminderDue(on, reminderOn, lead, weeknightsOnly, bedtime, now, SP_ZONE, sentList)

    @Test
    fun bedtimeReminderStartsExactlyAtTheLead() {
        val bed = sp(SP_SUN, 23, 15)
        assertTrue(bedDue(bed, bed - 30 * SP_MIN))
        assertFalse(bedDue(bed, bed - 30 * SP_MIN - 1))
    }

    @Test
    fun bedtimeReminderStopsThirtyMinutesAfterBedtime() {
        val bed = sp(SP_SUN, 23, 15)
        assertTrue(bedDue(bed, bed + 30 * SP_MIN - 1))
        assertFalse(bedDue(bed, bed + 30 * SP_MIN))
    }

    @Test
    fun bedtimeReminderNeedsEverySwitchAndAKnownBedtime() {
        val bed = sp(SP_SUN, 23, 15)
        val now = bed - 10 * SP_MIN
        assertFalse(bedDue(bed, now, on = false))
        assertFalse(bedDue(bed, now, reminderOn = false))
        assertFalse(bedDue(null, now))
        assertTrue(bedDue(bed, now))
    }

    @Test
    fun bedtimeReminderNotAgainWithinTwelveHours() {
        val bed = sp(SP_SUN, 23, 15)
        val now = bed - 10 * SP_MIN
        assertFalse(bedDue(bed, now, sentList = listOf(sent(PromptKind.BEDTIME, now - 12 * SP_HOUR + 1))))
        assertTrue(bedDue(bed, now, sentList = listOf(sent(PromptKind.BEDTIME, now - 12 * SP_HOUR))))
    }

    @Test
    fun bedtimeReminderWeeknightsOnlySkipsFridayAndSaturdayNights() {
        // Thursday night: due. Friday and Saturday nights: skipped. Sunday night: due.
        assertTrue(bedDue(sp(LocalDate.of(2026, 12, 17), 23, 0), sp(LocalDate.of(2026, 12, 17), 22, 30), weeknightsOnly = true))
        assertFalse(bedDue(sp(LocalDate.of(2026, 12, 18), 23, 0), sp(LocalDate.of(2026, 12, 18), 22, 30), weeknightsOnly = true))
        assertFalse(bedDue(sp(LocalDate.of(2026, 12, 19), 23, 30), sp(LocalDate.of(2026, 12, 19), 23, 0), weeknightsOnly = true))
        assertTrue(bedDue(sp(SP_SUN, 23, 0), sp(SP_SUN, 22, 30), weeknightsOnly = true))
        // Friday still due when weeknights-only is off.
        assertTrue(bedDue(sp(LocalDate.of(2026, 12, 18), 23, 0), sp(LocalDate.of(2026, 12, 18), 22, 30), weeknightsOnly = false))
    }

    @Test
    fun bedtimeReminderAfterMidnightBelongsToThePreviousNight() {
        // 01:00 on Saturday is Friday night: skipped with weeknights only.
        val friNight = sp(LocalDate.of(2026, 12, 19), 1, 0)
        assertFalse(bedDue(friNight, friNight - 10 * SP_MIN, weeknightsOnly = true))
        // 02:00 on Sunday is Saturday night: skipped.
        val satNight = sp(LocalDate.of(2026, 12, 20), 2, 0)
        assertFalse(bedDue(satNight, satNight - 10 * SP_MIN, weeknightsOnly = true))
        // 00:30 on Monday is Sunday night: due.
        val sunNight = sp(LocalDate.of(2026, 12, 14), 0, 30)
        assertTrue(bedDue(sunNight, sunNight - 10 * SP_MIN, weeknightsOnly = true))
    }

    // ---- Short-night tip --------------------------------------------------------------------

    private fun tipDue(
        wake: Long?,
        now: Long,
        tipOn: Boolean = true,
        sentList: List<SentPrompt> = emptyList(),
    ) = SleepPrompts.shortNightTipDue(tipOn, wake, now, SP_ZONE, sentList)

    @Test
    fun tipNeedsTheSwitchAndAWakeTime() {
        val wake = sp(SP_SUN, 6, 0)
        assertFalse(tipDue(wake, sp(SP_SUN, 9, 0), tipOn = false))
        assertFalse(tipDue(null, sp(SP_SUN, 9, 0)))
        assertTrue(tipDue(wake, sp(SP_SUN, 9, 0)))
    }

    @Test
    fun tipOnlyForAWakeUpToday() {
        val yesterdayWake = sp(LocalDate.of(2026, 12, 12), 7, 0)
        assertFalse(tipDue(yesterdayWake, sp(SP_SUN, 9, 0)))
    }

    @Test
    fun tipWaitsTwoHoursAfterWaking() {
        val wake = sp(SP_SUN, 6, 0)
        assertFalse(tipDue(wake, sp(SP_SUN, 7, 59)))
        assertTrue(tipDue(wake, sp(SP_SUN, 8, 0)))
    }

    @Test
    fun tipOnlyBeforeOnePm() {
        val wake = sp(SP_SUN, 6, 0)
        assertTrue(tipDue(wake, sp(SP_SUN, 12, 59)))
        assertFalse(tipDue(wake, sp(SP_SUN, 13, 0)))
    }

    @Test
    fun tipOncePerDay() {
        val wake = sp(SP_SUN, 6, 0)
        val now = sp(SP_SUN, 10, 0)
        assertFalse(tipDue(wake, now, sentList = listOf(sent(PromptKind.SLEEP_TIP, sp(SP_SUN, 8, 30)))))
        // A tip yesterday doesn't count.
        assertTrue(tipDue(wake, now, sentList = listOf(sent(PromptKind.SLEEP_TIP, sp(LocalDate.of(2026, 12, 12), 8, 30)))))
    }

    @Test
    fun tipRespectsTheDailyLimit() {
        val wake = sp(SP_SUN, 6, 0)
        val now = sp(SP_SUN, 10, 0)
        val three = listOf(1, 2, 3).map { sent(PromptKind.NUDGE, sp(SP_SUN, it, 0)) }
        assertFalse(tipDue(wake, now, sentList = three))
        assertTrue(tipDue(wake, now, sentList = three.drop(1)))
    }

    @Test
    fun bedtimeRemindersDoNotUseUpTheDailyLimitForTheTip() {
        val wake = sp(SP_SUN, 6, 0)
        val now = sp(SP_SUN, 10, 0)
        val bedtimes = listOf(1, 2, 3).map { sent(PromptKind.BEDTIME, sp(SP_SUN, it, 0)) }
        assertTrue(tipDue(wake, now, sentList = bedtimes))
    }

    @Test
    fun tipNotWithinThirtyMinutesOfAnotherPrompt() {
        val wake = sp(SP_SUN, 6, 0)
        val now = sp(SP_SUN, 10, 0)
        assertFalse(tipDue(wake, now, sentList = listOf(sent(PromptKind.CHECK_IN, now - 29 * SP_MIN))))
        assertTrue(tipDue(wake, now, sentList = listOf(sent(PromptKind.CHECK_IN, now - 30 * SP_MIN))))
    }

    // ---- Usual sleep ------------------------------------------------------------------------

    @Test
    fun usualNeedsFiveNights() {
        assertNull(SleepPrompts.usualSleepMs(emptyList()))
        assertNull(SleepPrompts.usualSleepMs(listOf(7 * SP_HOUR, 7 * SP_HOUR, 7 * SP_HOUR, 7 * SP_HOUR)))
        assertEquals(7 * SP_HOUR, SleepPrompts.usualSleepMs(listOf(7 * SP_HOUR, 7 * SP_HOUR, 7 * SP_HOUR, 7 * SP_HOUR, 7 * SP_HOUR)))
    }

    @Test
    fun usualIsTheMedianAndIgnoresEmptyNights() {
        // Odd count: the middle one, whatever the outliers.
        assertEquals(6 * SP_HOUR, SleepPrompts.usualSleepMs(listOf(2 * SP_HOUR, 6 * SP_HOUR, 9 * SP_HOUR, 5 * SP_HOUR, 10 * SP_HOUR)))
        // Even count: the middle two (7h and 9h) averaged.
        assertEquals(8 * SP_HOUR, SleepPrompts.usualSleepMs(listOf(4 * SP_HOUR, 6 * SP_HOUR, 7 * SP_HOUR, 9 * SP_HOUR, 10 * SP_HOUR, 11 * SP_HOUR)))
        // Zero nights are not nights: four real ones aren't enough.
        assertNull(SleepPrompts.usualSleepMs(listOf(0L, 0L, 7 * SP_HOUR, 7 * SP_HOUR, 7 * SP_HOUR, 7 * SP_HOUR)))
        assertEquals(3 * SP_HOUR, SleepPrompts.usualSleepMs(listOf(0L, 1 * SP_HOUR, 2 * SP_HOUR, 3 * SP_HOUR, 4 * SP_HOUR, 5 * SP_HOUR)))
    }

    // ---- Smart suggestion -------------------------------------------------------------------

    private fun suggestOk(
        now: Long,
        enabled: Boolean = true,
        screenOn: Boolean = true,
        sentList: List<SentPrompt> = emptyList(),
    ) = SleepPrompts.canSendSuggestion(enabled, screenOn, now, SP_ZONE, sentList)

    @Test
    fun suggestionNeedsEnabledAndScreenOn() {
        assertFalse(suggestOk(sp(SP_SUN, 12, 0), enabled = false))
        assertFalse(suggestOk(sp(SP_SUN, 12, 0), screenOn = false))
        assertTrue(suggestOk(sp(SP_SUN, 12, 0)))
    }

    @Test
    fun suggestionBetweenNineAndEleven() {
        assertFalse(suggestOk(sp(SP_SUN, 8, 59)))
        assertTrue(suggestOk(sp(SP_SUN, 9, 0)))
        assertTrue(suggestOk(sp(SP_SUN, 22, 59)))
        assertFalse(suggestOk(sp(SP_SUN, 23, 0)))
    }

    @Test
    fun suggestionRespectsTheDailyLimit() {
        val now = sp(SP_SUN, 12, 0)
        val two = listOf(sent(PromptKind.CHECK_IN, sp(SP_SUN, 9, 0)), sent(PromptKind.NUDGE, sp(SP_SUN, 10, 0)))
        assertTrue(suggestOk(now, sentList = two))
        assertFalse(suggestOk(now, sentList = two + sent(PromptKind.INSIGHT, sp(SP_SUN, 11, 0))))
    }

    @Test
    fun suggestionOncePerDay() {
        val now = sp(SP_SUN, 12, 0)
        assertFalse(suggestOk(now, sentList = listOf(sent(PromptKind.SUGGESTION, sp(SP_SUN, 9, 30)))))
        assertTrue(suggestOk(now, sentList = listOf(sent(PromptKind.SUGGESTION, sp(LocalDate.of(2026, 12, 12), 19, 30)))))
    }

    @Test
    fun suggestionNotWithinThirtyMinutesOfAnotherPrompt() {
        val now = sp(SP_SUN, 12, 0)
        assertFalse(suggestOk(now, sentList = listOf(sent(PromptKind.CHECK_IN, now - 29 * SP_MIN))))
        assertTrue(suggestOk(now, sentList = listOf(sent(PromptKind.CHECK_IN, now - 30 * SP_MIN))))
    }

    @Test
    fun suggestionIgnoresBedtimeRemindersForTheDailyLimit() {
        val now = sp(SP_SUN, 12, 0)
        val bedtimes = listOf(9, 10, 11).map { sent(PromptKind.BEDTIME, sp(SP_SUN, it, 0)) }
        assertTrue(suggestOk(now, sentList = bedtimes))
    }
}
