package com.habitminer.analytics

import com.habitminer.analytics.SuggestionLearner.REST_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Random

private val ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

/** Epoch millis of a local Kolkata wall-clock time. */
private fun ms(
    y: Int,
    mo: Int,
    d: Int,
    h: Int,
    min: Int = 0,
): Long = LocalDateTime.of(y, mo, d, h, min).atZone(ZONE).toInstant().toEpochMilli()

private val ALL_KINDS: List<Candidate> = SuggestionKind.entries.map { Candidate(it, 0.8) }

private val MORNING_WEEKDAY = Bucket(DayPart.MORNING, weekend = false)
private val EVENING_WEEKDAY = Bucket(DayPart.EVENING, weekend = false)

/** Weekdays only, starting from a Monday in 2027. */
private fun weekdays(count: Int): List<LocalDate> {
    val out = mutableListOf<LocalDate>()
    var d = LocalDate.of(2027, 1, 4)
    check(d.dayOfWeek == DayOfWeek.MONDAY)
    while (out.size < count) {
        if (d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY) out += d
        d = d.plusDays(1)
    }
    return out
}

/** Probability the simulated user accepts [kind] in [b]. */
private fun acceptProb(
    kind: SuggestionKind,
    b: Bucket,
): Double =
    when {
        kind == SuggestionKind.NIGHT_PAUSE && b.part == DayPart.EVENING && !b.weekend -> 0.7
        kind == SuggestionKind.SLEEP_EARLIER && b.part == DayPart.MORNING && !b.weekend -> 0.7
        else -> 0.1
    }

private data class Round(val kind: SuggestionKind?, val bucket: Bucket, val accepted: Boolean)

/**
 * 2 rounds per weekday: even rounds at 09:00 (morning), odd rounds at 19:00 (evening).
 * Rejections are answered DISMISSED. The learner uses chooseIgnoringCap (simulation).
 */
private fun simulate(
    seed: Long,
    rounds: Int,
    useLearner: Boolean,
): List<Round> {
    var state = LearnerState()
    val rng = Random(seed)
    val userRng = Random(seed * 31 + 7)
    val days = weekdays(rounds / 2 + 1)
    return (0 until rounds).map { i ->
        val day = days[i / 2]
        val now = ms(day.year, day.monthValue, day.dayOfMonth, if (i % 2 == 0) 9 else 19)
        val b = SuggestionLearner.bucket(now, ZONE)
        val pick =
            if (useLearner) {
                SuggestionLearner.chooseIgnoringCap(state, ALL_KINDS, now, ZONE, rng)
            } else {
                ALL_KINDS[rng.nextInt(ALL_KINDS.size)]
            }
        if (pick == null) return@map Round(null, b, false)
        val accepted = userRng.nextDouble() < acceptProb(pick.kind, b)
        if (useLearner) {
            val answer = if (accepted) Answer.ACCEPTED else Answer.DISMISSED
            state = SuggestionLearner.recordSent(state, pick.kind, now)
            state = SuggestionLearner.recordAnswer(state, pick.kind, b, answer, now)
        }
        Round(pick.kind, b, accepted)
    }
}

class SuggestionLearnerTest {
    @Test
    fun stateRoundTripsThroughText() {
        var s = LearnerState()
        s = SuggestionLearner.recordSent(s, SuggestionKind.NIGHT_PAUSE, ms(2027, 1, 4, 19))
        s = SuggestionLearner.recordAnswer(s, SuggestionKind.NIGHT_PAUSE, EVENING_WEEKDAY, Answer.ACCEPTED, ms(2027, 1, 4, 19))
        s = SuggestionLearner.recordAnswer(s, SuggestionKind.TAKE_A_BREAK, MORNING_WEEKDAY, Answer.IGNORED, ms(2027, 1, 4, 9))
        s = SuggestionLearner.recordAnswer(s, SuggestionKind.TAKE_A_BREAK, MORNING_WEEKDAY, Answer.DISMISSED, ms(2027, 1, 5, 9))
        s = SuggestionLearner.recordAnswer(s, SuggestionKind.TAKE_A_BREAK, MORNING_WEEKDAY, Answer.DISMISSED, ms(2027, 1, 6, 9))
        assertNotNull(s.restUntilMs[SuggestionKind.TAKE_A_BREAK])

        val text = s.toText()
        val garbage = "bogus line\nkind|NOT_A_KIND|1.0|2.0\nbucket|TAKE_A_BREAK|NIGHT|x|1|1\nrest|SLEEP_EARLIER|notanumber"
        val restored = LearnerState.fromText("$garbage\n$text")

        assertEquals(s, restored)
        assertEquals(text, restored.toText())
        assertEquals(LearnerState(), LearnerState.fromText(""))
    }

    @Test
    fun bucketsByLocalTimeAndWeekend() {
        assertEquals(Bucket(DayPart.NIGHT, false), SuggestionLearner.bucket(ms(2027, 1, 4, 4, 30), ZONE))
        assertEquals(Bucket(DayPart.NIGHT, false), SuggestionLearner.bucket(ms(2027, 1, 4, 22, 0), ZONE))
        assertEquals(Bucket(DayPart.AFTERNOON, false), SuggestionLearner.bucket(ms(2027, 1, 4, 12, 0), ZONE))
        assertEquals(Bucket(DayPart.MORNING, false), SuggestionLearner.bucket(ms(2027, 1, 4, 5, 0), ZONE))
        assertEquals(Bucket(DayPart.EVENING, false), SuggestionLearner.bucket(ms(2027, 1, 4, 17, 0), ZONE))
        val saturday = LocalDate.of(2027, 1, 9)
        assertEquals(DayOfWeek.SATURDAY, saturday.dayOfWeek)
        assertEquals(Bucket(DayPart.MORNING, true), SuggestionLearner.bucket(ms(2027, 1, 9, 10, 0), ZONE))
    }

    @Test
    fun dailyCapAllowsOneSuggestionPerDay() {
        val sent = ms(2027, 1, 4, 9)
        // Warm history so the score is near 1 and only the cap can stop a send.
        var s = warm(LearnerState(), SuggestionKind.NIGHT_PAUSE, EVENING_WEEKDAY, 20)
        s = SuggestionLearner.recordSent(s, SuggestionKind.NIGHT_PAUSE, sent)
        val one = listOf(Candidate(SuggestionKind.NIGHT_PAUSE, 1.0))
        assertNull(SuggestionLearner.choose(s, one, ms(2027, 1, 4, 20), ZONE, Random(1)))
        assertNotNull(SuggestionLearner.choose(s, one, ms(2027, 1, 5, 20), ZONE, Random(1)))
    }

    @Test
    fun twoDismissalsRestTheKindForThreeDays() {
        val t0 = ms(2027, 1, 4, 19)
        var s = warm(LearnerState(), SuggestionKind.NIGHT_PAUSE, EVENING_WEEKDAY, 20)
        s = SuggestionLearner.recordAnswer(s, SuggestionKind.NIGHT_PAUSE, EVENING_WEEKDAY, Answer.DISMISSED, t0)
        s = SuggestionLearner.recordAnswer(s, SuggestionKind.NIGHT_PAUSE, EVENING_WEEKDAY, Answer.DISMISSED, t0 + 1_000)
        val only = listOf(Candidate(SuggestionKind.NIGHT_PAUSE, 1.0))
        val rng = Random(2)
        assertNull(SuggestionLearner.chooseIgnoringCap(s, only, t0 + 2 * 3600_000L, ZONE, rng))
        assertNull(SuggestionLearner.chooseIgnoringCap(s, only, t0 + REST_MS - 60_000L, ZONE, rng))
        assertNotNull(SuggestionLearner.chooseIgnoringCap(s, only, t0 + 1_000 + REST_MS, ZONE, rng))
    }

    @Test
    fun belowThresholdSendsNothing() {
        val low = ALL_KINDS.map { it.copy(relevance = 0.05) }
        val rng = Random(3)
        repeat(200) {
            assertNull(SuggestionLearner.chooseIgnoringCap(LearnerState(), low, ms(2027, 1, 4, 19), ZONE, rng))
        }
    }

    @Test
    fun coldStartFollowsRelevanceOrder() {
        val cands = listOf(Candidate(SuggestionKind.NIGHT_PAUSE, 0.9), Candidate(SuggestionKind.TAKE_A_BREAK, 0.3))
        val rng = Random(42)
        val now = ms(2027, 1, 4, 19)
        var picksA = 0
        var picksB = 0
        // 10,000 draws: the exact chance of sending A is about 72%, so 1,000 draws sit too close to 70%.
        repeat(10_000) {
            val c = SuggestionLearner.chooseIgnoringCap(LearnerState(), cands, now, ZONE, rng)
            if (c?.kind == SuggestionKind.NIGHT_PAUSE) picksA++
            if (c?.kind == SuggestionKind.TAKE_A_BREAK) picksB++
        }
        val pct = picksA / 100.0
        println("Cold start: NIGHT_PAUSE (relevance 0.9) picked $pct% of 10000 draws, TAKE_A_BREAK ${picksB / 100.0}%")
        assertTrue("expected >= 70%, got $pct%", pct >= 70.0)
        assertTrue("the more relevant kind should win far more often", picksA >= 5 * picksB)
    }

    @Test
    fun simulationA_learnsTheRightKindPerBucket() {
        val perBucket = mutableMapOf(MORNING_WEEKDAY to mutableListOf<Double>(), EVENING_WEEKDAY to mutableListOf<Double>())
        for (seed in 1L..20L) {
            val rounds = simulate(seed, 400, useLearner = true)
            val last = rounds.takeLast(100)
            for (b in listOf(MORNING_WEEKDAY, EVENING_WEEKDAY)) {
                val inBucket = last.filter { it.bucket == b }
                val right = if (b == MORNING_WEEKDAY) SuggestionKind.SLEEP_EARLIER else SuggestionKind.NIGHT_PAUSE
                perBucket.getValue(b) += inBucket.count { it.kind == right }.toDouble() / inBucket.size
            }
        }
        val morning = perBucket.getValue(MORNING_WEEKDAY).average() * 100
        val evening = perBucket.getValue(EVENING_WEEKDAY).average() * 100
        println("Simulation A: right kind chosen in last 100 rounds: morning (SLEEP_EARLIER) %.1f%%, evening (NIGHT_PAUSE) %.1f%%".format(morning, evening))
        assertTrue("morning $morning%", morning >= 80.0)
        assertTrue("evening $evening%", evening >= 80.0)
    }

    @Test
    fun simulationB_beatsUniformRandomOnAccepts() {
        var learnerTotal = 0
        var uniformTotal = 0
        for (seed in 1L..20L) {
            learnerTotal += simulate(seed, 300, useLearner = true).count { it.accepted }
            uniformTotal += simulate(seed, 300, useLearner = false).count { it.accepted }
        }
        val ratio = learnerTotal.toDouble() / uniformTotal
        println("Simulation B: learner accepts $learnerTotal vs uniform $uniformTotal (ratio %.2f)".format(ratio))
        assertTrue("ratio $ratio < 1.3", ratio >= 1.3)
    }

    /** Records [n] ACCEPTED answers in one (kind, bucket) so the posterior is confident. */
    private fun warm(
        state: LearnerState,
        kind: SuggestionKind,
        bucket: Bucket,
        n: Int,
    ): LearnerState {
        var s = state
        repeat(n) { s = SuggestionLearner.recordAnswer(s, kind, bucket, Answer.ACCEPTED, ms(2027, 1, 4, 19)) }
        return s
    }
}
