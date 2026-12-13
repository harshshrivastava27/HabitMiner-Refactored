package com.habitminer.analytics

/** Small pure rules for insights that have to wait for a day to settle. */
object InsightRules {
    /** A night only counts once you've been up for this long; before that it may still change. */
    const val SLEEP_SETTLE_MS = 2 * TimeUtil.HOUR

    /** Whether the night that ended at [wakeTime] has settled by [now]. */
    fun sleepSettled(
        wakeTime: Long,
        now: Long,
    ): Boolean = now - wakeTime >= SLEEP_SETTLE_MS

    /** What to do with the insight already saved for today. */
    sealed class Decision {
        /** Keep the saved text as it is. */
        object Keep : Decision()

        /** Show and save this fresh text instead. */
        data class Replace(val insight: Insight) : Decision()

        /** Nothing matches any more: show nothing for today. */
        object Drop : Decision()
    }

    /**
     * Only sleep insights are refreshed; other topics are kept as saved. A sleep insight is
     * matched by its key: the same text is kept, changed text is replaced, and a missing key
     * is dropped so stale sleep text is never shown.
     */
    fun refreshSaved(
        savedKey: String,
        savedTitle: String,
        savedBody: String,
        isSleep: Boolean,
        candidates: List<Insight>,
    ): Decision {
        if (!isSleep) return Decision.Keep
        val match = candidates.firstOrNull { it.key == savedKey } ?: return Decision.Drop
        return if (match.title == savedTitle && match.body == savedBody) Decision.Keep else Decision.Replace(match)
    }
}
