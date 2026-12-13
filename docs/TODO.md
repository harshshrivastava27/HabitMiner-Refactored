# To do / future work

Ideas agreed for after the code freeze (the one-week pause test). Not built yet.

## Done in 2.7

- **Sleep suggestion notification** after a short night (`analytics/SleepGoal.kt` `shortNightSuggestion`, sent by `ProactiveEngine`, rules in `analytics/SleepPrompts.kt`).
- **Sleep goal, bedtime reminder, bedtime mode and sleep debt** (`analytics/SleepGoal.kt`, `analytics/BedtimeMode.kt`, `goals/SleepGoalStore.kt`, Settings > Sleep goal, the Sleep tab card). Not done: a stronger block than the normal pause, and a second reminder at bedtime.
- **Smart suggestions** that learn from your answers (`analytics/SuggestionLearner.kt`, `analytics/Suggestions.kt`, `proactive/SuggestionStore.kt`).
- **Bugs fixed:** the stale short-night insight and its notification; the "Why this" text on sleep insights; the routine-change question blocked by the daily limit; "Try this week" repeating its headline; "Your week" cut from 9 slides to at most 6; the app name is now "HabitMiner"; a warning on Today when the mindful pause service is off (the 13 Dec export showed it had stopped after one day).

Below: the original notes, kept for reference.

## Sleep suggestion notification

After a short night, send a suggestion that says how much to sleep, not just how long you slept.

- **When:** last night's sleep (medium or high confidence) is clearly below the person's usual, for example at least 1 hour under their median of the last 4 weeks, or under 6 hours.
- **What it says:** how short the night was, how much sleep to aim for tonight, and a bedtime that makes that possible from the next alarm. For example: *"You slept 5 h 10 m, about 1 h 40 m less than usual. Aim for at least 7 h tonight: in bed by 23:30 for your 07:00 alarm."*
- **Timing:** once in the morning after waking (or in the evening, before the usual late-use block), at a receptive moment, and not on days the user labelled as travel or unwell.
- **Target:** the person's own usual sleep, but never below 7 h (the common adult recommendation).
- **Follow-up:** if several short nights come in a row, link it to the late-night patterns (late weekday nights, long sessions after midnight) and offer the weeknight pause.

## Sleep goal, bedtime reminder and bedtime mode

Let the user set a sleep goal and protect it.

- **Settings:** a sleep goal (for example 8 h) and a bedtime. The bedtime can be set by hand or worked out from the next alarm (07:00 alarm with an 8 h goal → asleep by 23:00).
- **Reminder:** a notification 30 minutes before bedtime ("Wind down: bedtime at 23:00") and one at bedtime ("Time to sleep").
- **Bedtime mode:** at bedtime, pause all the apps the user picked at once (instead of setting a night pause app by app), every night or weeknights only. Option for a stronger block that takes longer to get past than the normal 5-second pause.
- **Sleep debt:** each night, goal minus actual sleep (from the sleep detector), added up over the last 7 days. Shown on the Sleep tab: *"You're 3 h 20 m behind your 8 h goal this week. Sleep about 30 min more each night to catch up: aim to be asleep by 22:30."*
- **Links:** works with the sleep suggestion notification above, and with the late-weekday-nights pattern (offer bedtime mode when that pattern fires).

## Bugs to fix

- **Short-night insight shows an old number (found 5 Dec).** Today's insight is picked once a day and its text is saved (`InsightRepository.todaysInsight()`). It was picked early in the morning, when the night looked like 4 h 14 m; after going back to sleep the Sleep tab correctly showed 6 h 49 m, but the insight and its 2:48 pm notification still said "Short night: 4 h 14 m". Fix: don't pick a sleep insight until the night is settled (a couple of hours after getting up for good), and re-check an insight against the latest data before notifying; drop or replace it if it no longer holds.
- **Wrong "Why this" text on sleep insights.** Sleep deviations reuse the screen-time explanation ("compared with your usual weekend days… up to this time of day"). Give sleep its own: "compared with your nights over the last 4 weeks".
- **Fixed in 2.6.1: huge step counts on some phones (found 5 Dec on a Galaxy S20 FE, "212,171 steps today").** Android's step counter is a running total since the phone started. When the value drops, the app treats it as a reboot and counts on from 0. Some phones (older Samsungs especially) briefly report 0 or a stale value and then jump back to their running total, so that whole total was added as today's steps. Fix (`analytics/StepMath.kt`): a jump of more than 20,000 between two reports is treated as the counter re-syncing, not as steps; a drop to a large value is not counted as a reboot. The same guard applies to the steps-between-readings used by sleep and naps. Tests added. The wrong count on the day it happened stays until midnight.
