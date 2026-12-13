package com.habitminer.analytics

import com.habitminer.analytics.InsightRules.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

private val FIX_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
private val FIX_TODAY: LocalDate = LocalDate.of(2026, 12, 13)
private const val FIX_KEY = "2026-12-13|SLEEP|SHORT_SLEEP|SLEEP"
private const val FIX_SLEEP_WHY = "Compared with your nights over the last four weeks."

private fun fixAt(
    h: Int,
    m: Int = 0,
): Long = TimeUtil.at(FIX_TODAY, h, m, FIX_ZONE)

private fun sleepInsight(
    body: String = "About 4h 14m of sleep, usually about 7h 10m.",
    key: String = FIX_KEY,
) = Insight(
    family = InsightFamily.SLEEP,
    key = key,
    date = FIX_TODAY,
    title = "Short night",
    body = body,
    why = FIX_SLEEP_WHY,
    effect = 2.5f,
    open = "sleep",
)

private fun shortNight(wakeTime: Long) =
    DayDeviation(
        date = FIX_TODAY,
        kind = DeviationKind.SHORT_SLEEP,
        title = "Short night",
        detail = "About 4h 14m of sleep, usually about 7h 10m.",
        subject = "SLEEP",
        score = 3f,
        occurredAt = wakeTime,
        partialDay = true,
    )

private fun nightEnding(wakeTime: Long) =
    SleepEstimate(
        wakeDate = FIX_TODAY,
        sleepStart = wakeTime - 4 * TimeUtil.HOUR,
        wakeTime = wakeTime,
        confidence = Confidence.HIGH,
        preSleepUseMs = 0L,
        preSleepDarkShare = null,
        lastAppBeforeSleep = null,
        firstAppAfterWake = null,
    )

private fun candidatesWithShortNight(
    wakeTime: Long,
    now: Long,
): List<Insight> =
    InsightEngine.candidates(
        report = DeviationReport(listOf(shortNight(wakeTime)), null),
        sessions = emptyList(),
        unlocks = emptyList(),
        nights = listOf(nightEnding(wakeTime)),
        naps = emptyList(),
        patterns = emptyList(),
        week = null,
        driftAt = null,
        coverage = emptyMap(),
        today = FIX_TODAY,
        now = now,
        zone = FIX_ZONE,
    )

private val FIX_SHIFT =
    RoutineShift(
        since = LocalDate.of(2026, 12, 1),
        days = 5,
        change = -0.4f,
        avgPerDayMs = 60 * TimeUtil.MINUTE,
        usualPerDayMs = 100 * TimeUtil.MINUTE,
        appChanges = emptyList(),
    )

private fun prompt(
    kind: PromptKind,
    h: Int,
    m: Int = 0,
) = SentPrompt(kind, fixAt(h, m))

class InsightFixesTest {
    @Test
    fun `a night settles once you have been up for two hours`() {
        val now = fixAt(9)
        assertTrue(InsightRules.sleepSettled(now - 2 * TimeUtil.HOUR, now))
        assertFalse(InsightRules.sleepSettled(now - 2 * TimeUtil.HOUR + TimeUtil.MINUTE, now))
        assertTrue(InsightRules.sleepSettled(now - 6 * TimeUtil.HOUR, now))
    }

    @Test
    fun `a short night is not a candidate until it has settled`() {
        val now = fixAt(9)
        assertTrue(candidatesWithShortNight(now - 1 * TimeUtil.HOUR, now).isEmpty())
        val settled = candidatesWithShortNight(now - 3 * TimeUtil.HOUR, now)
        assertEquals(listOf(FIX_KEY), settled.map { it.key })
    }

    @Test
    fun `sleep insight says it is compared with your nights`() {
        val settled = candidatesWithShortNight(fixAt(6), fixAt(9)).single()
        assertEquals(FIX_SLEEP_WHY, settled.why)
    }

    @Test
    fun `other topics keep their why text`() {
        val screen =
            DayDeviation(
                date = FIX_TODAY,
                kind = DeviationKind.LESS_USE,
                title = "Quieter day than usual",
                detail = "1h 35m by 09:00.",
                subject = "ALL",
                score = 3f,
                occurredAt = fixAt(9),
                partialDay = true,
            )
        val c =
            InsightEngine.candidates(
                report = DeviationReport(listOf(screen), null),
                sessions = emptyList(),
                unlocks = emptyList(),
                nights = emptyList(),
                naps = emptyList(),
                patterns = emptyList(),
                week = null,
                driftAt = null,
                coverage = emptyMap(),
                today = FIX_TODAY,
                now = fixAt(9),
                zone = FIX_ZONE,
            ).single()
        val usual = if (TimeUtil.isWeekend(FIX_TODAY)) "weekend days" else "weekdays"
        assertEquals("Compared with your usual $usual over the last four weeks, up to this time of day.", c.why)
    }

    @Test
    fun `saved sleep insight with the same text is kept`() {
        val c = sleepInsight()
        assertEquals(Decision.Keep, InsightRules.refreshSaved(FIX_KEY, c.title, c.body, true, listOf(c)))
    }

    @Test
    fun `saved sleep insight with changed text is replaced`() {
        val fresh = sleepInsight(body = "About 6h 49m of sleep, usually about 7h 10m.")
        val decision = InsightRules.refreshSaved(FIX_KEY, "Short night", "About 4h 14m of sleep, usually about 7h 10m.", true, listOf(fresh))
        assertEquals(Decision.Replace(fresh), decision)
    }

    @Test
    fun `saved sleep insight whose key is gone is dropped`() {
        val other = sleepInsight(key = "2026-12-13|SLEEP|LATE_WAKE|SLEEP_END")
        assertEquals(Decision.Drop, InsightRules.refreshSaved(FIX_KEY, "Short night", "x", true, listOf(other)))
        assertEquals(Decision.Drop, InsightRules.refreshSaved(FIX_KEY, "Short night", "x", true, emptyList()))
    }

    @Test
    fun `other topics are always kept as saved`() {
        assertEquals(Decision.Keep, InsightRules.refreshSaved("k", "t", "b", false, emptyList()))
    }

    @Test
    fun `routine question is allowed after three other prompts today`() {
        val sent = listOf(prompt(PromptKind.CHECK_IN, 9), prompt(PromptKind.NUDGE, 11), prompt(PromptKind.CHECK_IN, 13))
        assertTrue(PromptPolicy.canAskPeriod(true, true, FIX_SHIFT, emptySet(), sent, fixAt(16), FIX_ZONE))
    }

    @Test
    fun `routine question waits 30 minutes after another prompt`() {
        val sent = listOf(prompt(PromptKind.CHECK_IN, 9), prompt(PromptKind.NUDGE, 11), prompt(PromptKind.CHECK_IN, 15, 45))
        assertFalse(PromptPolicy.canAskPeriod(true, true, FIX_SHIFT, emptySet(), sent, fixAt(16), FIX_ZONE))
        assertTrue(PromptPolicy.canAskPeriod(true, true, FIX_SHIFT, emptySet(), sent, fixAt(16, 15), FIX_ZONE))
    }

    @Test
    fun `routine question is still asked only once per period`() {
        val sent = listOf(prompt(PromptKind.PERIOD, 9))
        assertFalse(PromptPolicy.canAskPeriod(true, true, FIX_SHIFT, emptySet(), sent, fixAt(16), FIX_ZONE))
    }
}
