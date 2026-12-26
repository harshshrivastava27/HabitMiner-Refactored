package com.habitminer.analytics

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

/**
 * Sleep goal maths: when to be in bed for a goal, how much sleep is owed over the week, and what
 * to suggest after a short night. Pure functions; every time is epoch millis read in [ZoneId].
 */
object SleepGoal {

    /** What the user set for their sleep goal. */
    data class Settings(
        /** Sleep wanted each night, in minutes. */
        val goalMin: Int = 480,
        /** Usual bedtime as minutes from midnight (e.g. 23 * 60 + 30). Null: work it out from the alarm. */
        val manualBedtimeMin: Int? = null,
        /** How long before bedtime to remind the user. */
        val reminderLeadMin: Int = 30,
        /** Only plan the goal for weeknights. */
        val weeknightsOnly: Boolean = false,
    )

    /** Time taken to fall asleep after getting into bed. */
    const val FALL_ASLEEP_MIN = 15

    /** Nights shorter than this are always worth a suggestion. */
    private const val SHORT_NIGHT_MS = 6 * TimeUtil.HOUR

    /** A night this much shorter than usual is worth a suggestion. */
    private const val SHORT_VERSUS_USUAL_MS = TimeUtil.HOUR

    /** A bedtime this recently passed still counts as tonight. */
    private const val STILL_TONIGHT_MS = 3 * TimeUtil.HOUR

    /** An alarm this far ahead (or less) is the one tonight's bedtime is worked out from. */
    private const val ALARM_HORIZON_MS = TimeUtil.DAY

    /** A wake-up alarm rings between 03:00 and 12:59. An evening alarm (a reminder) is not one. */
    private val WAKE_ALARM_HOURS = 3..12

    /** True when [alarmMs] looks like a wake-up alarm: it rings in the morning ([WAKE_ALARM_HOURS]). */
    fun isWakeAlarm(
        alarmMs: Long,
        zone: ZoneId,
    ): Boolean = java.time.Instant.ofEpochMilli(alarmMs).atZone(zone).hour in WAKE_ALARM_HOURS

    /** Suggested sleep target is never below this. */
    private const val MIN_TARGET_MS = 7 * TimeUtil.HOUR

    /** Nights in a week, the divisor for the catch-up amount. */
    private const val WEEK_NIGHTS = 7

    /** Catch-up amounts are rounded up to this step. */
    private const val CATCH_UP_STEP_MS = 5 * TimeUtil.MINUTE

    /** Catch-up is never more than this per night. */
    private const val CATCH_UP_CAP_MS = 60 * TimeUtil.MINUTE

    /** Sleep owed over recent nights. */
    data class Debt(
        /** Nights with data that were counted. */
        val nights: Int,
        /** Net shortfall over those nights, floored at 0. */
        val debtMs: Long,
        /** Debt divided by the nights counted (0 when none). */
        val avgShortfallMs: Long,
        /** Extra sleep per night to catch up over a week, rounded up to 5 min and capped at 60 min. */
        val catchUpPerNightMs: Long,
        /** Average sleep per counted day, naps included. */
        val avgSleptMs: Long = 0L,
    )

    /** The time to be asleep by if you wake at [alarmMs] after [goalMin] minutes of sleep. */
    fun asleepBy(alarmMs: Long, goalMin: Int): Long = alarmMs - goalMin * TimeUtil.MINUTE

    /** The time to get into bed for [alarmMs]: [asleepBy] less the time to fall asleep. */
    fun inBedBy(alarmMs: Long, goalMin: Int): Long =
        asleepBy(alarmMs, goalMin) - FALL_ASLEEP_MIN * TimeUtil.MINUTE

    /**
     * The bedtime for tonight, or null when there is none to work out.
     *
     * Rules:
     * - With a [Settings.manualBedtimeMin], the bedtime is that clock time. The coming occurrence is
     *   returned, except that a bedtime which passed less than 3 hours ago is still "tonight" and is
     *   returned instead. A clock time after midnight (e.g. 00:30) asked about in the evening means
     *   the coming night's occurrence.
     * - Otherwise, if [nextAlarmMs] is within the next 24 hours and is a morning alarm
     *   ([isWakeAlarm]), the bedtime is [inBedBy] that alarm with the goal from [s]. An evening
     *   alarm is ignored: a 22:30 reminder alarm must not make 14:15 "bedtime". The result is not
     *   clamped, so it can be earlier than now.
     * - Otherwise null.
     */
    fun tonightsBedtime(
        s: Settings,
        nextAlarmMs: Long?,
        now: Long,
        zone: ZoneId,
    ): Long? {
        val manual = s.manualBedtimeMin
        if (manual != null) {
            val hour = Math.floorDiv(manual, 60)
            val minute = Math.floorMod(manual, 60)
            val today = TimeUtil.dateOf(now, zone)
            fun atDate(d: LocalDate): Long = TimeUtil.at(d, hour, minute, zone)
            val yesterdays = atDate(today.minusDays(1))
            val todays = atDate(today)
            val justPassed = listOf(yesterdays, todays).filter { it <= now }.maxOrNull()
            if (justPassed != null && now - justPassed < STILL_TONIGHT_MS) return justPassed
            return if (todays > now) todays else atDate(today.plusDays(1))
        }
        if (nextAlarmMs != null && nextAlarmMs > now && nextAlarmMs - now <= ALARM_HORIZON_MS && isWakeAlarm(nextAlarmMs, zone)) {
            return inBedBy(nextAlarmMs, s.goalMin)
        }
        return null
    }

    /**
     * Sleep owed over the last [days] wake dates: nights dated after `today - days` up to and
     * including [today]. Nights with no sleep (0 or less) are skipped. Shortfall per night is
     * goal minus asleep, so a surplus night counts against debt.
     */
    fun debt(
        nights: List<Pair<LocalDate, Long>>,
        goalMin: Int,
        today: LocalDate,
        days: Int = 7,
    ): Debt {
        val windowStart = today.minusDays(days.toLong())
        val counted =
            nights.filter { (date, asleep) ->
                date.isAfter(windowStart) && !date.isAfter(today) && asleep > 0
            }
        val goalMs = goalMin * TimeUtil.MINUTE
        val net = counted.sumOf { (_, asleep) -> goalMs - asleep }
        val debtMs = max(0L, net)
        val count = counted.size
        val avg = if (count == 0) 0L else debtMs / count
        val catchUp = if (debtMs == 0L) 0L else roundUpCatchUp(debtMs)
        val avgSlept = if (count == 0) 0L else counted.sumOf { it.second } / count
        return Debt(count, debtMs, avg, catchUp, avgSlept)
    }

    /** [debtMs] / 7, rounded up to a multiple of 5 minutes, capped at 60 minutes. */
    private fun roundUpCatchUp(debtMs: Long): Long {
        val unit = WEEK_NIGHTS * CATCH_UP_STEP_MS
        val steps = (debtMs + unit - 1) / unit
        return min(steps * CATCH_UP_STEP_MS, CATCH_UP_CAP_MS)
    }

    /**
     * A short suggestion after a short night, or null when the night was not short.
     *
     * The night is short when it is under 6 hours, or, if [usualMs] is known, when it is at least
     * 60 minutes less than usual. The target is the usual sleep but never under 7 hours, and
     * the goal in [s] if that is higher. With [nextAlarmMs], the text also says when to be in bed.
     */
    fun shortNightSuggestion(
        asleepMs: Long,
        usualMs: Long?,
        s: Settings?,
        nextAlarmMs: Long?,
        zone: ZoneId,
    ): String? {
        val shortVersusUsual = usualMs != null && asleepMs <= usualMs - SHORT_VERSUS_USUAL_MS
        if (!(asleepMs < SHORT_NIGHT_MS || shortVersusUsual)) return null

        var target = max(usualMs ?: MIN_TARGET_MS, MIN_TARGET_MS)
        if (s != null) target = max(target, s.goalMin * TimeUtil.MINUTE)

        val slept = "You slept ${Format.duration(asleepMs)}"
        val lead =
            if (usualMs != null && usualMs > asleepMs) {
                "$slept, about ${Format.duration(usualMs - asleepMs)} less than usual."
            } else {
                "$slept."
            }
        val aim = "Aim for at least ${Format.duration(target)} tonight"
        val alarmPart =
            nextAlarmMs?.takeIf { isWakeAlarm(it, zone) }?.let { alarm ->
                val inBed = alarm - target - FALL_ASLEEP_MIN * TimeUtil.MINUTE
                ": be in bed by ${Format.clock(inBed, zone)} for your ${Format.clock(alarm, zone)} alarm."
            } ?: "."
        return "$lead $aim$alarmPart"
    }

    /**
     * One line about the week's sleep debt against the goal. [bedtimeMs] (tonight's bedtime, if
     * known) gives the time to be asleep by after the extra catch-up sleep.
     */
    fun debtText(
        d: Debt,
        goalMin: Int,
        bedtimeMs: Long?,
        zone: ZoneId,
    ): String {
        val goal = Format.duration(goalMin * TimeUtil.MINUTE)
        if (d.nights == 0) return "Not enough nights yet to compare with your $goal goal."
        if (d.debtMs == 0L) {
            return "Well done, you're meeting your $goal goal: ${Format.duration(d.avgSleptMs)} a day on average this week. Keep it up."
        }
        val tail =
            bedtimeMs?.let { bed ->
                ": aim to be asleep by ${Format.clock(bed - d.catchUpPerNightMs, zone)}."
            } ?: "."
        return "You're ${Format.duration(d.debtMs)} behind your $goal goal this week. " +
            "Sleep about ${Format.duration(d.catchUpPerNightMs)} more each night to catch up$tail"
    }
}
