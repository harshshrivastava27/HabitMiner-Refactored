package com.habitminer.analytics

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Random
import kotlin.math.ln
import kotlin.math.sqrt

/** The action suggestions the app can send. */
enum class SuggestionKind { NIGHT_PAUSE, BEDTIME_REMINDER, NOTIFICATION_SETTINGS, TAKE_A_BREAK, SLEEP_EARLIER }

/** Time of day. MORNING 05–12, AFTERNOON 12–17, EVENING 17–22, NIGHT 22–05 (local time). */
enum class DayPart { MORNING, AFTERNOON, EVENING, NIGHT }

/** The context an answer is learned in: time of day × weekday/weekend. */
data class Bucket(val part: DayPart, val weekend: Boolean)

/** A suggestion the app could send now. [relevance] is 0..1 from the app's patterns. */
data class Candidate(val kind: SuggestionKind, val relevance: Double)

/** The user's answer to a suggestion. IGNORED counts as half a rejection. */
enum class Answer { ACCEPTED, DISMISSED, IGNORED }

/**
 * Everything the learner remembers. Immutable: every update returns a new value, so the caller
 * stores the result (see [toText] / [fromText] for SharedPreferences).
 */
data class LearnerState(
    val kindCounts: Map<SuggestionKind, Counts> = emptyMap(),
    val bucketCounts: Map<ArmBucket, Counts> = emptyMap(),
    /** Dismissals in a row, per kind; reset at 2 (which starts a rest) and on ACCEPTED. */
    val dismissals: Map<SuggestionKind, Int> = emptyMap(),
    /** A kind is not chosen while now is before its rest end. */
    val restUntilMs: Map<SuggestionKind, Long> = emptyMap(),
    val lastSentMs: Long? = null,
) {
    data class Counts(val accepts: Double = 0.0, val rejects: Double = 0.0)

    data class ArmBucket(val kind: SuggestionKind, val bucket: Bucket)

    /**
     * One line per fact, fields separated by "|":
     * last|ms · kind|NAME|accepts|rejects · bucket|NAME|PART|weekend|accepts|rejects ·
     * dismiss|NAME|count · rest|NAME|ms. Lines that do not parse are skipped by [fromText].
     */
    fun toText(): String {
        val lines = mutableListOf<String>()
        lastSentMs?.let { lines += "last|$it" }
        for (k in SuggestionKind.entries) {
            kindCounts[k]?.let { lines += "kind|${k.name}|${it.accepts}|${it.rejects}" }
        }
        val sortedBuckets =
            bucketCounts.entries.sortedWith(
                compareBy<Map.Entry<ArmBucket, Counts>>({ it.key.kind.ordinal }, { it.key.bucket.part.ordinal }, { it.key.bucket.weekend }),
            )
        for ((key, c) in sortedBuckets) {
            lines += "bucket|${key.kind.name}|${key.bucket.part.name}|${key.bucket.weekend}|${c.accepts}|${c.rejects}"
        }
        for (k in SuggestionKind.entries) {
            dismissals[k]?.let { lines += "dismiss|${k.name}|$it" }
        }
        for (k in SuggestionKind.entries) {
            restUntilMs[k]?.let { lines += "rest|${k.name}|$it" }
        }
        return lines.joinToString("\n")
    }

    companion object {
        /** Parses [toText] output. Blank input gives an empty state; bad lines are skipped. */
        fun fromText(s: String): LearnerState {
            if (s.isBlank()) return LearnerState()
            var state = LearnerState()
            for (line in s.lines()) {
                val f = line.trim().split("|")
                state =
                    runCatching {
                        when (f[0]) {
                            "last" -> state.copy(lastSentMs = f[1].toLong())
                            "kind" ->
                                state.copy(kindCounts = state.kindCounts + (kindOf(f[1]) to Counts(f[2].toDouble(), f[3].toDouble())))
                            "bucket" -> {
                                val key =
                                    ArmBucket(kindOf(f[1]), Bucket(DayPart.valueOf(f[2]), f[3].toBooleanStrict()))
                                state.copy(bucketCounts = state.bucketCounts + (key to Counts(f[4].toDouble(), f[5].toDouble())))
                            }
                            "dismiss" -> state.copy(dismissals = state.dismissals + (kindOf(f[1]) to f[2].toInt()))
                            "rest" -> state.copy(restUntilMs = state.restUntilMs + (kindOf(f[1]) to f[2].toLong()))
                            else -> state
                        }
                    }.getOrDefault(state)
            }
            return state
        }

        private fun kindOf(name: String): SuggestionKind = SuggestionKind.valueOf(name)
    }
}

/**
 * Contextual Thompson sampling over suggestion kinds.
 *
 * Arms are [SuggestionKind]s; the context is a [Bucket]. For each (kind, bucket) the posterior is
 * Beta(a, b) with a = 1 + accepts in that bucket + 0.3 × accepts of that kind everywhere, and
 * b likewise for rejects. Each candidate scores relevance × θ, θ drawn from its posterior; the
 * best score is sent if it reaches [SEND_THRESHOLD].
 *
 * Safety: at most one suggestion per local day ([choose] only; [chooseIgnoringCap] is for
 * simulations), a kind that was dismissed twice in a row rests for [REST_MS], and nothing is
 * sent below the threshold.
 *
 * Usage: `choose`, then if a candidate comes back send it and call [recordSent]; when the user
 * answers call [recordAnswer]. Both return a new state.
 */
object SuggestionLearner {
    const val SEND_THRESHOLD = 0.25
    const val GLOBAL_WEIGHT = 0.3
    const val IGNORED_REJECT = 0.5
    const val DISMISSALS_BEFORE_REST = 2
    const val REST_MS = 3L * 24 * 60 * 60 * 1000

    /** Local-time bucket of [timeMs]. */
    fun bucket(
        timeMs: Long,
        zone: ZoneId,
    ): Bucket {
        val t = Instant.ofEpochMilli(timeMs).atZone(zone)
        val part =
            when (t.hour) {
                in 5..11 -> DayPart.MORNING
                in 12..16 -> DayPart.AFTERNOON
                in 17..21 -> DayPart.EVENING
                else -> DayPart.NIGHT
            }
        val weekend = t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY
        return Bucket(part, weekend)
    }

    /** The suggestion to send now, or null (already sent today, nothing above threshold). */
    fun choose(
        state: LearnerState,
        candidates: List<Candidate>,
        now: Long,
        zone: ZoneId,
        rng: Random,
    ): Candidate? {
        val last = state.lastSentMs
        if (last != null && localDate(last, zone) == localDate(now, zone)) return null
        return chooseIgnoringCap(state, candidates, now, zone, rng)
    }

    /** As [choose], without the once-a-day check. Used by simulations. */
    internal fun chooseIgnoringCap(
        state: LearnerState,
        candidates: List<Candidate>,
        now: Long,
        zone: ZoneId,
        rng: Random,
    ): Candidate? {
        val ctx = bucket(now, zone)
        var best: Candidate? = null
        var bestScore = -1.0
        for (c in candidates) {
            if (now < (state.restUntilMs[c.kind] ?: Long.MIN_VALUE)) continue
            val (a, b) = posterior(state, c.kind, ctx)
            val score = c.relevance * betaSample(a, b, rng)
            if (score > bestScore) {
                bestScore = score
                best = c
            }
        }
        return best?.takeIf { bestScore >= SEND_THRESHOLD }
    }

    fun recordSent(
        state: LearnerState,
        kind: SuggestionKind,
        now: Long,
    ): LearnerState = state.copy(lastSentMs = now)

    fun recordAnswer(
        state: LearnerState,
        kind: SuggestionKind,
        bucket: Bucket,
        answer: Answer,
        now: Long,
    ): LearnerState {
        val (acc, rej) =
            when (answer) {
                Answer.ACCEPTED -> 1.0 to 0.0
                Answer.DISMISSED -> 0.0 to 1.0
                Answer.IGNORED -> 0.0 to IGNORED_REJECT
            }
        val key = LearnerState.ArmBucket(kind, bucket)
        val bc = state.bucketCounts[key] ?: LearnerState.Counts()
        val kc = state.kindCounts[kind] ?: LearnerState.Counts()
        var next =
            state.copy(
                bucketCounts = state.bucketCounts + (key to LearnerState.Counts(bc.accepts + acc, bc.rejects + rej)),
                kindCounts = state.kindCounts + (kind to LearnerState.Counts(kc.accepts + acc, kc.rejects + rej)),
            )
        val inARow = state.dismissals[kind] ?: 0
        next =
            when (answer) {
                Answer.ACCEPTED -> next.copy(dismissals = next.dismissals + (kind to 0))
                Answer.IGNORED -> next
                Answer.DISMISSED -> {
                    val count = inARow + 1
                    if (count >= DISMISSALS_BEFORE_REST) {
                        next.copy(
                            dismissals = next.dismissals + (kind to 0),
                            restUntilMs = next.restUntilMs + (kind to now + REST_MS),
                        )
                    } else {
                        next.copy(dismissals = next.dismissals + (kind to count))
                    }
                }
            }
        return next
    }

    /** Pooled Beta(a, b) for [kind] in [bucket]. */
    internal fun posterior(
        state: LearnerState,
        kind: SuggestionKind,
        bucket: Bucket,
    ): Pair<Double, Double> {
        val local = state.bucketCounts[LearnerState.ArmBucket(kind, bucket)] ?: LearnerState.Counts()
        val global = state.kindCounts[kind] ?: LearnerState.Counts()
        val a = 1.0 + local.accepts + GLOBAL_WEIGHT * global.accepts
        val b = 1.0 + local.rejects + GLOBAL_WEIGHT * global.rejects
        return a to b
    }

    private fun localDate(
        ms: Long,
        zone: ZoneId,
    ): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /** Beta(a, b) from two Gamma draws. */
    private fun betaSample(
        a: Double,
        b: Double,
        rng: Random,
    ): Double {
        val x = gammaSample(a, rng)
        val y = gammaSample(b, rng)
        return if (x + y <= 0.0) 0.5 else x / (x + y)
    }

    /** Marsaglia–Tsang Gamma(shape, 1) sampler. */
    private fun gammaSample(
        shape: Double,
        rng: Random,
    ): Double {
        if (shape < 1.0) return gammaSample(shape + 1.0, rng) * Math.pow(rng.nextDouble(), 1.0 / shape)
        val d = shape - 1.0 / 3.0
        val c = 1.0 / sqrt(9.0 * d)
        while (true) {
            var x: Double
            var v: Double
            do {
                x = rng.nextGaussian()
                v = 1.0 + c * x
            } while (v <= 0.0)
            v = v * v * v
            val u = rng.nextDouble()
            if (u < 1.0 - 0.0331 * x * x * x * x) return d * v
            if (ln(u) < 0.5 * x * x + d * (1.0 - v + ln(v))) return d * v
        }
    }
}
