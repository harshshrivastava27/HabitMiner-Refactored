package com.habitminer.analytics

import java.time.ZoneId

/** Everything needed to decide what could be suggested right now. */
data class SuggestionInputs(
    val now: Long,
    val zone: ZoneId,
    /** Current patterns (good ones and acted-on ones are filtered out by the caller). */
    val patterns: List<Pattern>,
    /** Apps already on Use less with a night pause. */
    val pausedPackages: Set<String>,
    /** Apps on Use less. */
    val useLess: Set<String>,
    /** The mindful pause is on and its service is running. */
    val pauseWorks: Boolean,
    /** (package, name) in front right now, or null. */
    val currentApp: Pair<String, String>?,
    /** Minutes in [currentApp] so far. */
    val currentSessionMin: Int,
    val sleepGoalOn: Boolean,
    val bedtimeReminderOn: Boolean,
    /** Nights under 6 h in the last 7. */
    val shortNightsThisWeek: Int,
    /** Null when the sleep goal is off. */
    val debt: SleepGoal.Debt?,
    val goalMin: Int,
    /** [SleepGoal.tonightsBedtime], if known. */
    val tonightBedtimeMs: Long?,
)

/** One suggestion ready to send: the text and what "Do it" does. */
data class Suggestion(
    val kind: SuggestionKind,
    val relevance: Double,
    val title: String,
    val body: String,
    /** The button text, the action in 2–5 words. */
    val doIt: String,
    val packageName: String? = null,
    val nightFromMinute: Int? = null,
    val weeknightsOnly: Boolean = false,
    /** For SLEEP_EARLIER: when to remind ("Remind me at …"), epoch millis. */
    val atMs: Long? = null,
)

/**
 * Which suggestions are possible right now, with their relevance (0..1) and wording. The learner
 * ([SuggestionLearner]) decides which one, if any, is actually sent.
 */
object Suggestions {
    private const val NIGHT_PAUSE_FROM_HOUR = 12
    private const val NIGHT_PAUSE_DEFAULT_MIN = 23 * 60
    private const val NOTIFICATIONS_FROM_HOUR = 9
    private const val NOTIFICATIONS_UNTIL_HOUR = 22
    private const val BREAK_MIN_SESSION_MIN = 45
    private const val BREAK_FULL_RELEVANCE_MIN = 90.0
    private const val BEDTIME_FROM_HOUR = 17
    private const val BEDTIME_UNTIL_HOUR = 23
    private const val SHORT_NIGHTS_NEEDED = 2
    private const val SLEEP_EARLIER_MIN_DEBT_MS = 60 * TimeUtil.MINUTE
    private const val SLEEP_EARLIER_WINDOW_MS = 6 * TimeUtil.HOUR
    private const val SLEEP_EARLIER_FULL_DEBT_MS = 5 * TimeUtil.HOUR

    /** The suggestions possible now, highest relevance first. */
    fun possible(inputs: SuggestionInputs): List<Suggestion> {
        val hour = TimeUtil.zoned(inputs.now, inputs.zone).hour
        return listOfNotNull(
            nightPause(inputs, hour),
            notificationSettings(inputs, hour),
            takeABreak(inputs),
            bedtimeReminder(inputs, hour),
            sleepEarlier(inputs, hour),
        ).sortedByDescending { it.relevance }
    }

    private fun nightPause(
        i: SuggestionInputs,
        hour: Int,
    ): Suggestion? {
        if (hour < NIGHT_PAUSE_FROM_HOUR) return null
        val pattern =
            i.patterns
                .filter { it.action == PatternAction.PAUSE_APP_AT_NIGHT }
                .filter { p -> p.packageName != null && p.packageName !in i.pausedPackages }
                .maxByOrNull { it.strength }
                ?: return null
        val pkg = pattern.packageName ?: return null
        val app = pattern.appName ?: pkg
        val fromMin = pattern.nightFromMinute ?: NIGHT_PAUSE_DEFAULT_MIN
        val clock = Format.clockFromMinutes(fromMin)
        return Suggestion(
            kind = SuggestionKind.NIGHT_PAUSE,
            relevance = 0.5 + 0.5 * pattern.strength,
            title = "Pause $app late at night?",
            body =
                "You often use $app after $clock on weeknights. " +
                    "A short pause before it opens late at night makes it easier to stop.",
            doIt = "Pause after $clock",
            packageName = pkg,
            nightFromMinute = fromMin,
            weeknightsOnly = true,
        )
    }

    private fun notificationSettings(
        i: SuggestionInputs,
        hour: Int,
    ): Suggestion? {
        if (hour < NOTIFICATIONS_FROM_HOUR || hour >= NOTIFICATIONS_UNTIL_HOUR) return null
        val pattern =
            i.patterns
                .filter { it.action == PatternAction.APP_NOTIFICATIONS }
                .filter { p -> p.packageName != null && p.packageName !in i.useLess }
                .maxByOrNull { it.strength }
                ?: return null
        val pkg = pattern.packageName ?: return null
        val app = pattern.appName ?: pkg
        return Suggestion(
            kind = SuggestionKind.NOTIFICATION_SETTINGS,
            relevance = 0.4 + 0.5 * pattern.strength,
            title = "Quieter $app notifications?",
            body =
                if (pattern.kind == PatternKind.NOTIFICATION_NOISE) {
                    "You clear most of $app's notifications without opening them. You can turn off the ones you don't need."
                } else {
                    "$app's notifications often pull you into the app. You can turn off the ones you don't need."
                },
            doIt = "Open notification settings",
            packageName = pkg,
        )
    }

    private fun takeABreak(i: SuggestionInputs): Suggestion? {
        val (pkg, app) = i.currentApp ?: return null
        if (pkg !in i.useLess || i.currentSessionMin < BREAK_MIN_SESSION_MIN || !i.pauseWorks) return null
        val spent = Format.duration(i.currentSessionMin.toLong() * TimeUtil.MINUTE)
        return Suggestion(
            kind = SuggestionKind.TAKE_A_BREAK,
            relevance = minOf(1.0, i.currentSessionMin / BREAK_FULL_RELEVANCE_MIN),
            title = "Time for a short break?",
            body = "You've been on $app for $spent. A 15-minute focus break puts your Use less apps behind the pause.",
            doIt = "Start a 15-min break",
        )
    }

    private fun bedtimeReminder(
        i: SuggestionInputs,
        hour: Int,
    ): Suggestion? {
        if (i.sleepGoalOn && i.bedtimeReminderOn) return null
        if (i.shortNightsThisWeek < SHORT_NIGHTS_NEEDED) return null
        if (hour < BEDTIME_FROM_HOUR || hour >= BEDTIME_UNTIL_HOUR) return null
        val n = i.shortNightsThisWeek
        return Suggestion(
            kind = SuggestionKind.BEDTIME_REMINDER,
            relevance = minOf(1.0, 0.4 + 0.15 * n),
            title = "A reminder before bed?",
            body = "$n of your last 7 nights were under 6 hours. A reminder before bedtime can help you wind down in time.",
            doIt = "Turn on bedtime reminder",
        )
    }

    private fun sleepEarlier(
        i: SuggestionInputs,
        hour: Int,
    ): Suggestion? {
        if (!i.sleepGoalOn) return null
        val debt = i.debt ?: return null
        if (debt.debtMs < SLEEP_EARLIER_MIN_DEBT_MS) return null
        val bed = i.tonightBedtimeMs ?: return null
        if (!(bed > i.now && bed <= i.now + SLEEP_EARLIER_WINDOW_MS)) return null
        if (hour < BEDTIME_FROM_HOUR || hour >= BEDTIME_UNTIL_HOUR) return null
        val catchUpClock = Format.clock(bed - debt.catchUpPerNightMs, i.zone)
        val behind = Format.duration(debt.debtMs)
        val goal = Format.duration(i.goalMin.toLong() * TimeUtil.MINUTE)
        return Suggestion(
            kind = SuggestionKind.SLEEP_EARLIER,
            relevance = minOf(1.0, 0.4 + debt.debtMs.toDouble() / SLEEP_EARLIER_FULL_DEBT_MS),
            title = "Go to bed a bit earlier tonight?",
            body = "You're $behind behind your $goal goal this week. Being in bed by $catchUpClock tonight would help you catch up.",
            doIt = "Remind me at $catchUpClock",
            atMs = bed - debt.catchUpPerNightMs,
        )
    }
}
