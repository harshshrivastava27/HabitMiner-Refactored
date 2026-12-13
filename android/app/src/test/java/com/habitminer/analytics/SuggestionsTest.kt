package com.habitminer.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SuggestionsTest {
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val min = TimeUtil.MINUTE
    private val hr = TimeUtil.HOUR

    private fun ist(h: Int, mi: Int = 0): Long =
        ZonedDateTime.of(2026, 12, 13, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    private fun base(
        hour: Int = 20,
        patterns: List<Pattern> = emptyList(),
        pausedPackages: Set<String> = emptySet(),
        useLess: Set<String> = emptySet(),
        pauseWorks: Boolean = true,
        currentApp: Pair<String, String>? = null,
        currentSessionMin: Int = 0,
        sleepGoalOn: Boolean = false,
        bedtimeReminderOn: Boolean = false,
        shortNightsThisWeek: Int = 0,
        debt: SleepGoal.Debt? = null,
        goalMin: Int = 480,
        tonightBedtimeMs: Long? = null,
        now: Long = ist(hour),
    ) = SuggestionInputs(
        now = now,
        zone = zone,
        patterns = patterns,
        pausedPackages = pausedPackages,
        useLess = useLess,
        pauseWorks = pauseWorks,
        currentApp = currentApp,
        currentSessionMin = currentSessionMin,
        sleepGoalOn = sleepGoalOn,
        bedtimeReminderOn = bedtimeReminderOn,
        shortNightsThisWeek = shortNightsThisWeek,
        debt = debt,
        goalMin = goalMin,
        tonightBedtimeMs = tonightBedtimeMs,
    )

    private fun pattern(
        pkg: String?,
        name: String?,
        action: PatternAction,
        strength: Float = 0.5f,
        nightFrom: Int? = null,
    ) = Pattern(
        kind = PatternKind.LONG_SESSIONS,
        key = "key|$pkg|$action",
        title = "title",
        detail = "detail",
        packageName = pkg,
        appName = name,
        action = action,
        nightFromMinute = nightFrom,
        strength = strength,
    )

    private fun debt(debtMs: Long, catchUpMs: Long = 15 * min) =
        SleepGoal.Debt(nights = 5, debtMs = debtMs, avgShortfallMs = debtMs / 5, catchUpPerNightMs = catchUpMs)

    private fun List<Suggestion>.kind(k: SuggestionKind): Suggestion? = firstOrNull { it.kind == k }

    private fun assertRel(expected: Double, actual: Double) = assertEquals(expected, actual, 1e-9)

    // --- Empty ---

    @Test
    fun emptyInputsGiveNothing() {
        assertTrue(Suggestions.possible(base()).isEmpty())
    }

    // --- NIGHT_PAUSE ---

    @Test
    fun nightPauseShownWithExactTextAndRelevance() {
        val p = pattern("pkg.reels", "Reels", PatternAction.PAUSE_APP_AT_NIGHT, strength = 0.8f, nightFrom = 23 * 60 + 20)
        val s = Suggestions.possible(base(hour = 23, patterns = listOf(p))).kind(SuggestionKind.NIGHT_PAUSE)!!
        assertRel(0.5 + 0.5 * 0.8f.toDouble(), s.relevance)
        assertEquals("Pause Reels late at night?", s.title)
        assertEquals(
            "You often use Reels after 23:20 on weeknights. A short pause before it opens late at night makes it easier to stop.",
            s.body,
        )
        assertEquals("Pause after 23:20", s.doIt)
        assertEquals("pkg.reels", s.packageName)
        assertEquals(23 * 60 + 20, s.nightFromMinute)
        assertTrue(s.weeknightsOnly)
    }

    @Test
    fun nightPauseClockDefaultsToTwentyThreeHundred() {
        val p = pattern("pkg.reels", "Reels", PatternAction.PAUSE_APP_AT_NIGHT, strength = 0.2f)
        val s = Suggestions.possible(base(hour = 22, patterns = listOf(p))).kind(SuggestionKind.NIGHT_PAUSE)!!
        assertEquals("Pause after 23:00", s.doIt)
        assertEquals(23 * 60, s.nightFromMinute)
        assertRel(0.5 + 0.5 * 0.2f.toDouble(), s.relevance)
    }

    @Test
    fun nightPauseHourWindowIsTwelveToMidnight() {
        val p = pattern("pkg.reels", "Reels", PatternAction.PAUSE_APP_AT_NIGHT)
        assertTrue(Suggestions.possible(base(hour = 11, patterns = listOf(p))).none { it.kind == SuggestionKind.NIGHT_PAUSE })
        assertTrue(Suggestions.possible(base(hour = 12, patterns = listOf(p))).any { it.kind == SuggestionKind.NIGHT_PAUSE })
        assertTrue(Suggestions.possible(base(hour = 23, patterns = listOf(p))).any { it.kind == SuggestionKind.NIGHT_PAUSE })
    }

    @Test
    fun nightPauseSkipsAlreadyPausedAppAndUsesNext() {
        val reels = pattern("pkg.reels", "Reels", PatternAction.PAUSE_APP_AT_NIGHT, strength = 0.9f)
        val tiktok = pattern("pkg.tiktok", "TikTok", PatternAction.PAUSE_APP_AT_NIGHT, strength = 0.3f)
        val s = Suggestions.possible(base(hour = 23, patterns = listOf(reels, tiktok), pausedPackages = setOf("pkg.reels")))
            .kind(SuggestionKind.NIGHT_PAUSE)!!
        assertEquals("pkg.tiktok", s.packageName)
        assertRel(0.5 + 0.5 * 0.3f.toDouble(), s.relevance)
        val none = Suggestions.possible(base(hour = 23, patterns = listOf(reels), pausedPackages = setOf("pkg.reels")))
        assertTrue(none.none { it.kind == SuggestionKind.NIGHT_PAUSE })
    }

    @Test
    fun nightPausePicksStrongestAndIgnoresOtherActions() {
        val weak = pattern("pkg.a", "A", PatternAction.PAUSE_APP_AT_NIGHT, strength = 0.4f)
        val strong = pattern("pkg.b", "B", PatternAction.PAUSE_APP_AT_NIGHT, strength = 0.9f)
        val other = pattern("pkg.c", "C", PatternAction.PAUSE_APP, strength = 1.0f)
        val s = Suggestions.possible(base(hour = 23, patterns = listOf(weak, strong, other))).kind(SuggestionKind.NIGHT_PAUSE)!!
        assertEquals("pkg.b", s.packageName)
        assertEquals("Pause B late at night?", s.title)
    }

    // --- NOTIFICATION_SETTINGS ---

    @Test
    fun notificationSettingsShownWithExactTextAndRelevance() {
        val p = pattern("pkg.insta", "Instagram", PatternAction.APP_NOTIFICATIONS, strength = 0.6f)
        val s = Suggestions.possible(base(hour = 10, patterns = listOf(p))).kind(SuggestionKind.NOTIFICATION_SETTINGS)!!
        assertRel(0.4 + 0.5 * 0.6f.toDouble(), s.relevance)
        assertEquals("Quieter Instagram notifications?", s.title)
        assertEquals("Instagram's notifications often pull you into the app. You can turn off the ones you don't need.", s.body)
        assertEquals("Open notification settings", s.doIt)
        assertEquals("pkg.insta", s.packageName)
        assertEquals(null, s.nightFromMinute)
        assertTrue(!s.weeknightsOnly)
    }

    @Test
    fun notificationSettingsHourWindowIsNineToTwentyOne() {
        val p = pattern("pkg.insta", "Instagram", PatternAction.APP_NOTIFICATIONS)
        fun has(h: Int) = Suggestions.possible(base(hour = h, patterns = listOf(p))).any { it.kind == SuggestionKind.NOTIFICATION_SETTINGS }
        assertTrue(!has(8))
        assertTrue(has(9))
        assertTrue(has(21))
        assertTrue(!has(22))
    }

    @Test
    fun notificationSettingsSkipsAppOnUseLess() {
        val p = pattern("pkg.insta", "Instagram", PatternAction.APP_NOTIFICATIONS)
        val out = Suggestions.possible(base(hour = 10, patterns = listOf(p), useLess = setOf("pkg.insta")))
        assertTrue(out.none { it.kind == SuggestionKind.NOTIFICATION_SETTINGS })
    }

    // --- TAKE_A_BREAK ---

    @Test
    fun takeABreakShownAtFortyFiveMinutesWithExactText() {
        val s =
            Suggestions.possible(
                base(
                    hour = 3,
                    useLess = setOf("pkg.reels"),
                    currentApp = "pkg.reels" to "Reels",
                    currentSessionMin = 45,
                ),
            ).kind(SuggestionKind.TAKE_A_BREAK)!!
        assertRel(0.5, s.relevance)
        assertEquals("Time for a short break?", s.title)
        assertEquals("You've been on Reels for 45m. A 15-minute focus break puts your Use less apps behind the pause.", s.body)
        assertEquals("Start a 15-min break", s.doIt)
    }

    @Test
    fun takeABreakNotShownAtFortyFourMinutes() {
        val out =
            Suggestions.possible(
                base(useLess = setOf("pkg.reels"), currentApp = "pkg.reels" to "Reels", currentSessionMin = 44),
            )
        assertTrue(out.none { it.kind == SuggestionKind.TAKE_A_BREAK })
    }

    @Test
    fun takeABreakNeedsUseLessAndPauseWorks() {
        val notUseLess = base(currentApp = "pkg.maps" to "Maps", currentSessionMin = 60, useLess = setOf("pkg.reels"))
        assertTrue(Suggestions.possible(notUseLess).none { it.kind == SuggestionKind.TAKE_A_BREAK })
        val pauseOff =
            base(useLess = setOf("pkg.reels"), currentApp = "pkg.reels" to "Reels", currentSessionMin = 60, pauseWorks = false)
        assertTrue(Suggestions.possible(pauseOff).none { it.kind == SuggestionKind.TAKE_A_BREAK })
        val noApp = base(useLess = setOf("pkg.reels"), currentSessionMin = 60)
        assertTrue(Suggestions.possible(noApp).none { it.kind == SuggestionKind.TAKE_A_BREAK })
    }

    @Test
    fun takeABreakRelevanceGrowsAndCapsAtOne() {
        fun rel(min: Int) =
            Suggestions.possible(
                base(useLess = setOf("pkg.reels"), currentApp = "pkg.reels" to "Reels", currentSessionMin = min),
            ).kind(SuggestionKind.TAKE_A_BREAK)!!.relevance
        assertRel(60.0 / 90.0, rel(60))
        assertRel(1.0, rel(90))
        assertRel(1.0, rel(120))
        assertEquals("You've been on Reels for 2h. A 15-minute focus break puts your Use less apps behind the pause.",
            Suggestions.possible(
                base(useLess = setOf("pkg.reels"), currentApp = "pkg.reels" to "Reels", currentSessionMin = 120),
            ).kind(SuggestionKind.TAKE_A_BREAK)!!.body)
    }

    // --- BEDTIME_REMINDER ---

    @Test
    fun bedtimeReminderShownWithExactText() {
        val s = Suggestions.possible(base(hour = 20, shortNightsThisWeek = 2)).kind(SuggestionKind.BEDTIME_REMINDER)!!
        assertRel(0.4 + 0.15 * 2, s.relevance)
        assertEquals("A reminder before bed?", s.title)
        assertEquals(
            "2 of your last 7 nights were under 6 hours. A reminder before bedtime can help you wind down in time.",
            s.body,
        )
        assertEquals("Turn on bedtime reminder", s.doIt)
    }

    @Test
    fun bedtimeReminderNeedsTwoShortNights() {
        assertTrue(Suggestions.possible(base(hour = 20, shortNightsThisWeek = 1)).none { it.kind == SuggestionKind.BEDTIME_REMINDER })
    }

    @Test
    fun bedtimeReminderHourWindowIsSeventeenToTwentyTwo() {
        fun has(h: Int) = Suggestions.possible(base(hour = h, shortNightsThisWeek = 2)).any { it.kind == SuggestionKind.BEDTIME_REMINDER }
        assertTrue(!has(16))
        assertTrue(has(17))
        assertTrue(has(22))
        assertTrue(!has(23))
    }

    @Test
    fun bedtimeReminderOffWhenSleepGoalAndReminderAlreadyOn() {
        val out = Suggestions.possible(base(hour = 20, shortNightsThisWeek = 2, sleepGoalOn = true, bedtimeReminderOn = true))
        assertTrue(out.none { it.kind == SuggestionKind.BEDTIME_REMINDER })
        val reminderOff = Suggestions.possible(base(hour = 20, shortNightsThisWeek = 2, sleepGoalOn = true, bedtimeReminderOn = false))
        assertTrue(reminderOff.any { it.kind == SuggestionKind.BEDTIME_REMINDER })
    }

    @Test
    fun bedtimeReminderRelevanceCapsAtOne() {
        val s = Suggestions.possible(base(hour = 20, shortNightsThisWeek = 5)).kind(SuggestionKind.BEDTIME_REMINDER)!!
        assertRel(1.0, s.relevance)
    }

    // --- SLEEP_EARLIER ---

    /** Debt 90 min, bedtime 23:00, 15 min catch-up: "Remind me at 22:45". Asked at 20:00. */
    private fun sleepInputs(
        debtMs: Long = 90 * min,
        hour: Int = 20,
        bedMs: Long? = ist(23),
        sleepGoalOn: Boolean = true,
    ) = base(
        hour = hour,
        sleepGoalOn = sleepGoalOn,
        debt = debt(debtMs),
        tonightBedtimeMs = bedMs,
    )

    @Test
    fun sleepEarlierShownWithExactTextAndRelevance() {
        val s = Suggestions.possible(sleepInputs()).kind(SuggestionKind.SLEEP_EARLIER)!!
        assertRel(0.4 + 90.0 / 300.0, s.relevance)
        assertEquals("Go to bed a bit earlier tonight?", s.title)
        assertEquals(
            "You're 1h 30m behind your 8h goal this week. Being in bed by 22:45 tonight would help you catch up.",
            s.body,
        )
        assertEquals("Remind me at 22:45", s.doIt)
    }

    @Test
    fun sleepEarlierNeedsSixtyMinutesOfDebt() {
        assertTrue(Suggestions.possible(sleepInputs(debtMs = 59 * min)).none { it.kind == SuggestionKind.SLEEP_EARLIER })
        val s = Suggestions.possible(sleepInputs(debtMs = 60 * min)).kind(SuggestionKind.SLEEP_EARLIER)!!
        assertRel(0.4 + 60.0 / 300.0, s.relevance)
    }

    @Test
    fun sleepEarlierNeedsBedtimeWithinSixHoursAhead() {
        assertTrue(Suggestions.possible(sleepInputs(bedMs = ist(20))).none { it.kind == SuggestionKind.SLEEP_EARLIER })
        assertTrue(Suggestions.possible(sleepInputs(bedMs = ist(20) + 6 * hr)).any { it.kind == SuggestionKind.SLEEP_EARLIER })
        assertTrue(Suggestions.possible(sleepInputs(bedMs = ist(20) + 6 * hr + min)).none { it.kind == SuggestionKind.SLEEP_EARLIER })
        assertTrue(Suggestions.possible(sleepInputs(bedMs = null)).none { it.kind == SuggestionKind.SLEEP_EARLIER })
    }

    @Test
    fun sleepEarlierHourWindowIsSeventeenToTwentyTwo() {
        fun has(h: Int) = Suggestions.possible(sleepInputs(hour = h)).any { it.kind == SuggestionKind.SLEEP_EARLIER }
        assertTrue(!has(16))
        assertTrue(has(17))
        assertTrue(has(22))
        assertTrue(!has(23))
    }

    @Test
    fun sleepEarlierNeedsGoalOnAndDebt() {
        assertTrue(Suggestions.possible(sleepInputs(sleepGoalOn = false)).none { it.kind == SuggestionKind.SLEEP_EARLIER })
        val noDebt = base(hour = 20, sleepGoalOn = true, debt = null, tonightBedtimeMs = ist(23))
        assertTrue(Suggestions.possible(noDebt).none { it.kind == SuggestionKind.SLEEP_EARLIER })
    }

    @Test
    fun sleepEarlierRelevanceCapsAtOne() {
        val s = Suggestions.possible(sleepInputs(debtMs = 5 * hr)).kind(SuggestionKind.SLEEP_EARLIER)!!
        assertRel(1.0, s.relevance)
    }

    // --- Ordering ---

    @Test
    fun resultsAreSortedByRelevanceHighestFirst() {
        val pause = pattern("pkg.tiktok", "TikTok", PatternAction.PAUSE_APP_AT_NIGHT, strength = 0.2f)
        val out =
            Suggestions.possible(
                base(
                    hour = 20,
                    patterns = listOf(pause),
                    useLess = setOf("pkg.reels"),
                    currentApp = "pkg.reels" to "Reels",
                    currentSessionMin = 90,
                    shortNightsThisWeek = 2,
                ),
            )
        assertEquals(
            listOf(SuggestionKind.TAKE_A_BREAK, SuggestionKind.BEDTIME_REMINDER, SuggestionKind.NIGHT_PAUSE),
            out.map { it.kind },
        )
        assertTrue(out.zipWithNext().all { (a, b) -> a.relevance >= b.relevance })
    }

    @Test
    fun noisyNotificationsGetTheirOwnLine() {
        val p = pattern("pkg.bhim", "BHIM", PatternAction.APP_NOTIFICATIONS).copy(kind = PatternKind.NOTIFICATION_NOISE)
        val s = Suggestions.possible(base(hour = 12, patterns = listOf(p))).kind(SuggestionKind.NOTIFICATION_SETTINGS)!!
        assertEquals("You clear most of BHIM's notifications without opening them. You can turn off the ones you don't need.", s.body)
    }
}
