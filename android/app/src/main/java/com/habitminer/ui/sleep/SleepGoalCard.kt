package com.habitminer.ui.sleep

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.habitminer.analytics.Format
import com.habitminer.analytics.SleepEstimate
import com.habitminer.analytics.SleepGoal
import com.habitminer.analytics.SleepPrompts
import com.habitminer.goals.SleepGoalPrefs
import com.habitminer.ui.components.CardHeader
import com.habitminer.ui.components.SurfaceCard
import com.habitminer.ui.theme.LocalDataColors
import java.time.LocalDate
import java.time.ZoneId

/**
 * The sleep goal on the Sleep tab, always there. Without a goal: what it does and a button to
 * set one. With a goal: this week's sleep debt, tonight's bedtime, a tip after a short night, and
 * a button to change it.
 */
@Composable
internal fun SleepGoalCard(
    prefs: SleepGoalPrefs,
    nights: List<SleepEstimate>,
    nightsByDay: List<Pair<LocalDate, Long>>,
    today: LocalDate,
    now: Long,
    nextAlarm: Long?,
    zone: ZoneId,
    onSetUp: () -> Unit,
    onChange: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hue = LocalDataColors.current.sleepHue.start
    SurfaceCard(modifier = modifier) {
        CardHeader("Sleep goal", icon = Icons.Rounded.Bedtime, tint = hue, trailing = if (prefs.on) Format.duration(prefs.settings.goalMin * 60_000L) else null)
        Spacer(Modifier.height(8.dp))
        if (!prefs.on) {
            Text(
                "Pick how much sleep you want each night. HabitMiner works out when to be in bed for your alarm, " +
                    "how far behind you are this week, and can remind you before bedtime.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = onSetUp) { Text("Set a sleep goal") }
        } else {
            val s = prefs.settings
            val debt = SleepGoal.debt(nightsByDay, s.goalMin, today)
            val alarm = nextAlarm?.takeIf { it > now && it - now <= 24 * 60 * 60_000L }
            val bedtime = SleepGoal.tonightsBedtime(s, alarm, now, zone)
            // After a short night, the same tip the morning notification gives; it already says when to be in bed,
            // so the debt line then leaves out its own "asleep by" time (two different times would confuse).
            val last = nights.lastOrNull()?.takeIf { it.wakeDate == today }
            val usual = SleepPrompts.usualSleepMs(nights.filter { it.wakeDate < today }.takeLast(28).map { it.durationMs })
            val tip = last?.let { SleepGoal.shortNightSuggestion(it.durationMs, usual, s, alarm, zone) }
            val debtBedtime = bedtime?.takeIf { it > now && tip == null }
            Text(SleepGoal.debtText(debt, s.goalMin, debtBedtime, zone), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            // Meeting the goal only thanks to naps: say so, without taking the praise back.
            val nightLengths = nights.filter { it.wakeDate > today.minusDays(7) && it.wakeDate <= today }.map { it.durationMs }
            val avgNight = if (nightLengths.isEmpty()) 0L else nightLengths.sum() / nightLengths.size
            if (debt.debtMs == 0L && avgNight > 0 && avgNight < s.goalMin * 60_000L) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Nights alone average ${Format.duration(avgNight)}; naps make up the rest.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            if (tip != null) {
                Text(tip, style = MaterialTheme.typography.bodyMedium, color = hue)
            } else {
                Text(
                    when {
                        bedtime == null -> "Set a morning alarm, or pick a bedtime under Change, to see when to be in bed tonight."
                        s.manualBedtimeMin == null && alarm != null -> "Tonight: in bed by ${Format.clock(bedtime, zone)} for your ${Format.clock(alarm, zone)} alarm."
                        else -> "Tonight: in bed by ${Format.clock(bedtime, zone)}."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onChange, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = hue)) { Text("Change goal and reminders") }
        }
    }
}

/** The sleep goal settings (the same rows as in Settings), in a sheet over the Sleep tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SleepGoalSheet(
    prefs: SleepGoalPrefs,
    onChange: ((SleepGoalPrefs) -> SleepGoalPrefs) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            com.habitminer.ui.SleepGoalSection(prefs, onChange)
        }
    }
}
