package com.habitminer.analytics

import java.time.DayOfWeek
import java.time.ZoneId

/**
 * When the sleep notifications go out: the bedtime reminder, the morning tip after a short night,
 * and the smart suggestion. Pure; times are epoch millis read in [ZoneId].
 */
object SleepPrompts {

    /** The bedtime reminder still goes out up to this long after bedtime. */
    private const val BEDTIME_AFTER_MS = 30 * TimeUtil.MINUTE

    /** One bedtime reminder per this long. */
    private const val BEDTIME_REPEAT_MS = 12 * TimeUtil.HOUR

    /** Gap after any prompt before a sleep tip or a suggestion. */
    private const val QUIET_AFTER_PROMPT_MS = 30 * TimeUtil.MINUTE

    /** The sleep tip is only for the morning: before this hour. */
    private const val TIP_BEFORE_HOUR = 13

    /** Fewest nights needed before "usual" sleep means anything. */
    private const val MIN_NIGHTS_FOR_USUAL = 5

    /** Suggestions go out from this hour, until (not including) [SUGGESTION_UNTIL_HOUR]. */
    private const val SUGGESTION_FROM_HOUR = 9
    private const val SUGGESTION_UNTIL_HOUR = 23

    /**
     * True when the bedtime reminder is due: from [leadMin] minutes before [bedtimeMs] until 30
     * minutes after it. Not when one was sent in the last 12 hours, and, with [weeknightsOnly],
     * not for a Friday or Saturday night. A bedtime before 05:00 belongs to the night before.
     */
    fun bedtimeReminderDue(
        on: Boolean,
        reminderOn: Boolean,
        leadMin: Int,
        weeknightsOnly: Boolean,
        bedtimeMs: Long?,
        now: Long,
        zone: ZoneId,
        sent: List<SentPrompt>,
    ): Boolean {
        if (!on || !reminderOn || bedtimeMs == null) return false
        val start = bedtimeMs - leadMin * TimeUtil.MINUTE
        if (now < start || now >= bedtimeMs + BEDTIME_AFTER_MS) return false
        if (sent.any { it.kind == PromptKind.BEDTIME && now - it.time < BEDTIME_REPEAT_MS }) return false
        if (weeknightsOnly && nightOf(bedtimeMs, zone).dayOfWeek in setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)) return false
        return true
    }

    /**
     * True when the morning tip after a short night is due: the wake time is today, the night has
     * settled, it is before 13:00, no tip went out today, the daily limit isn't reached and nothing
     * went out in the last 30 minutes.
     */
    fun shortNightTipDue(
        tipOn: Boolean,
        wakeTime: Long?,
        now: Long,
        zone: ZoneId,
        sent: List<SentPrompt>,
    ): Boolean {
        if (!tipOn || wakeTime == null) return false
        if (TimeUtil.dateOf(wakeTime, zone) != TimeUtil.dateOf(now, zone)) return false
        if (!InsightRules.sleepSettled(wakeTime, now)) return false
        if (TimeUtil.hourOf(now, zone) >= TIP_BEFORE_HOUR) return false
        val today = PromptPolicy.promptsToday(sent, now, zone)
        if (today.any { it.kind == PromptKind.SLEEP_TIP }) return false
        if (today.size >= PromptPolicy.MAX_PROMPTS_PER_DAY) return false
        return sent.none { now - it.time < QUIET_AFTER_PROMPT_MS }
    }

    /**
     * The usual night length: the median of the positive [nights] (in millis), or null when there
     * are fewer than 5 of them. With an even count, the middle two are averaged.
     */
    fun usualSleepMs(nights: List<Long>): Long? {
        val sorted = nights.filter { it > 0 }.sorted()
        if (sorted.size < MIN_NIGHTS_FOR_USUAL) return null
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }

    /**
     * True when a smart suggestion may go out: enabled, the screen is on, between 09:00 and 23:00,
     * under the daily limit, none sent today, and nothing sent in the last 30 minutes.
     */
    fun canSendSuggestion(
        enabled: Boolean,
        screenOn: Boolean,
        now: Long,
        zone: ZoneId,
        sent: List<SentPrompt>,
    ): Boolean {
        if (!enabled || !screenOn) return false
        val hour = TimeUtil.hourOf(now, zone)
        if (hour < SUGGESTION_FROM_HOUR || hour >= SUGGESTION_UNTIL_HOUR) return false
        val today = PromptPolicy.promptsToday(sent, now, zone)
        if (today.size >= PromptPolicy.MAX_PROMPTS_PER_DAY) return false
        if (today.any { it.kind == PromptKind.SUGGESTION }) return false
        return sent.none { now - it.time < QUIET_AFTER_PROMPT_MS }
    }

    /** The date of the night that a bedtime at [bedtimeMs] belongs to: before 05:00 it is the day before. */
    private fun nightOf(
        bedtimeMs: Long,
        zone: ZoneId,
    ): java.time.LocalDate {
        val bed = TimeUtil.zoned(bedtimeMs, zone)
        return if (bed.toLocalTime() < java.time.LocalTime.of(5, 0)) bed.toLocalDate().minusDays(1) else bed.toLocalDate()
    }
}
