package com.habitminer.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

private val TRIM_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
private const val TRIM_MIN = 60_000L

/** Same calendar as the other story tests: d(1) is 1 October 2026. */
private fun trimDay(day: Int): LocalDate = LocalDate.of(2026, 10, 1).plusDays((day - 1).toLong())

private fun trimAt(
    date: LocalDate,
    h: Int,
    m: Int = 0,
): Long = TimeUtil.at(date, h, m, TRIM_ZONE)

private fun trimSession(
    pkg: String,
    name: String,
    date: LocalDate,
    h: Int,
    minutes: Long,
): UsageSession {
    val start = trimAt(date, h)
    return UsageSession(pkg, name, AppCategory.SOCIAL, start, start + minutes * TRIM_MIN, minutes * TRIM_MIN)
}

class WeeklyStoryTrimTest {
    /** Inputs that used to produce nine slides: every kind of card has something to say. */
    private fun fullStory(): WeeklyStory {
        val sessions = mutableListOf<UsageSession>()
        for (day in 1..14) {
            sessions += trimSession("pkg.reels", "Reels", trimDay(day), 20, if (day <= 7) 90L else 40L)
            sessions += trimSession("pkg.chat", "Chat", trimDay(day), 9, 30L)
            sessions += trimSession("pkg.chat", "Chat", trimDay(day), 13, 30L)
        }
        val unlocks = (8..14).flatMap { day -> listOf(10, 15, 19).map { trimAt(trimDay(day), it) } }
        val nights =
            (8..14).map { day ->
                SleepEstimate(
                    wakeDate = trimDay(day),
                    sleepStart = trimAt(trimDay(day - 1), 23, 30),
                    wakeTime = trimAt(trimDay(day), 7, 0),
                    confidence = Confidence.HIGH,
                    preSleepUseMs = 0L,
                    preSleepDarkShare = null,
                    lastAppBeforeSleep = null,
                    firstAppAfterWake = null,
                )
            }
        val patterns =
            listOf(
                PatternGroup(
                    sequence = "Chat, then Reels",
                    apps = listOf("Chat", "Reels"),
                    whenText = "Weekday evenings",
                    evidenceText = "Seen on 5 of the last 5 weekday evenings",
                    bestConfidence = 0.8f,
                    totalOccurrences = 5,
                    lastSeen = trimAt(trimDay(14), 21),
                    slots = listOf("EVENING"),
                ),
            )
        val reels =
            Pattern(
                kind = PatternKind.LONG_SESSIONS,
                key = "long-reels",
                title = "Long sessions on Reels",
                detail = "Reels runs past 30 minutes most evenings.",
                packageName = "pkg.reels",
                appName = "Reels",
                action = PatternAction.PAUSE_APP_AT_NIGHT,
                nightFromMinute = 23 * 60,
                fresh = false,
            )
        val goals =
            listOf(
                "Reels" to
                    GoalImpact(
                        packageName = "pkg.reels",
                        since = trimAt(trimDay(1), 0),
                        days = 20,
                        pauses = 3,
                        closed = 2,
                        openedAnyway = 1,
                        afterPerDayMs = 20 * TRIM_MIN,
                        beforePerDayMs = 90 * TRIM_MIN,
                    ),
            )
        // d(15) is a Thursday; at noon the week shown is d(8)..d(14).
        return WeeklyStoryBuilder.build(
            sessions = sessions,
            unlocks = unlocks,
            nights = nights,
            naps = emptyList(),
            patterns = patterns,
            dailyTargetMinutes = 180,
            useLess = emptySet(),
            today = trimDay(15),
            now = trimAt(trimDay(15), 12),
            zone = TRIM_ZONE,
            found = listOf(reels),
            goals = goals,
        )!!
    }

    @Test
    fun `the story has at most six slides, the summary first and Try this week last`() {
        val story = fullStory()
        assertTrue(story.cards.size <= WeeklyStoryBuilder.MAX_SLIDES)
        assertEquals(WeeklyStoryBuilder.MAX_SLIDES, story.cards.size)
        assertEquals(StoryCard.Kind.WEEK, story.cards.first().kind)
        assertEquals("Try this week", story.cards.last().label)
        assertEquals(StoryCard.Kind.EXPERIMENT, story.cards.last().kind)
    }

    @Test
    fun `the lowest-priority slides are dropped first and the rest keep their order`() {
        val kinds = fullStory().cards.map { it.kind }
        assertEquals(
            listOf(
                StoryCard.Kind.WEEK,
                StoryCard.Kind.CHANGE,
                StoryCard.Kind.SLEEP,
                StoryCard.Kind.PATTERN,
                StoryCard.Kind.GOALS,
                StoryCard.Kind.EXPERIMENT,
            ),
            kinds,
        )
    }

    @Test
    fun `the Try this week button says the action and differs from the headline`() {
        val lever = fullStory().cards.last()
        assertEquals("Pause Reels after 23:00", lever.headline)
        val button = lever.buttonLabel
        assertNotNull(button)
        assertEquals("Pause after 23:00", button)
        assertNotEquals(lever.headline, button)
    }

    @Test
    fun `the story slides on Today carry the same button text`() {
        val slide = Explainer.week(fullStory()).last()
        assertEquals("Pause after 23:00", slide.buttonLabel)
        assertNotEquals(slide.headline, slide.buttonLabel)
    }
}
