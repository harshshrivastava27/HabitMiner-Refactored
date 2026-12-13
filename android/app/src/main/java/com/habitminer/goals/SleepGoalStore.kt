package com.habitminer.goals

import android.content.Context
import com.habitminer.analytics.SleepGoal
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Your sleep goal and what HabitMiner does with it. Everything is off until you turn it on. */
data class SleepGoalPrefs(
    /** The sleep goal is on: the Sleep tab shows sleep debt and the reminders below can run. */
    val on: Boolean = false,
    /** Goal, bedtime, reminder lead and weeknights-only (see [SleepGoal.Settings]). */
    val settings: SleepGoal.Settings = SleepGoal.Settings(),
    /** A wind-down reminder [SleepGoal.Settings.reminderLeadMin] minutes before bedtime. */
    val bedtimeReminder: Boolean = true,
    /** Bedtime mode: your Use less apps get the mindful pause from bedtime until 05:00. */
    val bedtimeMode: Boolean = false,
    /** A suggestion the morning after a short night. */
    val shortNightTip: Boolean = true,
)

@Singleton
class SleepGoalStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) {
        private val prefs = context.getSharedPreferences("sleep_goal", Context.MODE_PRIVATE)
        private val _prefs = MutableStateFlow(read())
        val state: StateFlow<SleepGoalPrefs> = _prefs.asStateFlow()

        fun update(change: (SleepGoalPrefs) -> SleepGoalPrefs) {
            val next = change(_prefs.value)
            prefs.edit()
                .putBoolean(KEY_ON, next.on)
                .putInt(KEY_GOAL, next.settings.goalMin)
                .putInt(KEY_BEDTIME, next.settings.manualBedtimeMin ?: -1)
                .putInt(KEY_LEAD, next.settings.reminderLeadMin)
                .putBoolean(KEY_WEEKNIGHTS, next.settings.weeknightsOnly)
                .putBoolean(KEY_REMINDER, next.bedtimeReminder)
                .putBoolean(KEY_MODE, next.bedtimeMode)
                .putBoolean(KEY_TIP, next.shortNightTip)
                .apply()
            _prefs.value = next
        }

        private fun read(): SleepGoalPrefs =
            SleepGoalPrefs(
                on = prefs.getBoolean(KEY_ON, false),
                settings =
                    SleepGoal.Settings(
                        goalMin = prefs.getInt(KEY_GOAL, 480),
                        manualBedtimeMin = prefs.getInt(KEY_BEDTIME, -1).takeIf { it >= 0 },
                        reminderLeadMin = prefs.getInt(KEY_LEAD, 30),
                        weeknightsOnly = prefs.getBoolean(KEY_WEEKNIGHTS, false),
                    ),
                bedtimeReminder = prefs.getBoolean(KEY_REMINDER, true),
                bedtimeMode = prefs.getBoolean(KEY_MODE, false),
                shortNightTip = prefs.getBoolean(KEY_TIP, true),
            )

        /** The phone's next alarm (any clock app), or null. */
        fun nextAlarm(context: Context): Long? =
            (context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager).nextAlarmClock?.triggerTime

        companion object {
            private const val KEY_ON = "on"
            private const val KEY_GOAL = "goal_min"
            private const val KEY_BEDTIME = "bedtime_min"
            private const val KEY_LEAD = "lead_min"
            private const val KEY_WEEKNIGHTS = "weeknights_only"
            private const val KEY_REMINDER = "bedtime_reminder"
            private const val KEY_MODE = "bedtime_mode"
            private const val KEY_TIP = "short_night_tip"
        }
    }
