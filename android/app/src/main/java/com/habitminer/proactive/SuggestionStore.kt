package com.habitminer.proactive

import android.content.Context
import com.habitminer.analytics.Answer
import com.habitminer.analytics.Bucket
import com.habitminer.analytics.LearnerState
import com.habitminer.analytics.SuggestionKind
import com.habitminer.analytics.SuggestionLearner
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the [SuggestionLearner]'s state on the phone, and the suggestion waiting for an answer.
 * Nothing leaves the phone. "Reset what it learned" clears it all.
 */
@Singleton
class SuggestionStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) {
        private val prefs = context.getSharedPreferences("suggestions", Context.MODE_PRIVATE)

        /** A suggestion that was sent and not answered yet. */
        data class Pending(val kind: SuggestionKind, val bucket: Bucket, val sentAt: Long, val pkg: String?)

        @Synchronized
        fun state(): LearnerState = LearnerState.fromText(prefs.getString(KEY_STATE, "").orEmpty())

        @Synchronized
        fun save(state: LearnerState) {
            prefs.edit().putString(KEY_STATE, state.toText()).apply()
        }

        /** Suggestions on (default) or off, from Settings. */
        fun enabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

        fun setEnabled(on: Boolean) = prefs.edit().putBoolean(KEY_ENABLED, on).apply()

        @Synchronized
        fun pending(): Pending? {
            val kind = prefs.getString(KEY_P_KIND, null)?.let { runCatching { SuggestionKind.valueOf(it) }.getOrNull() } ?: return null
            val part = prefs.getString(KEY_P_PART, null)?.let { runCatching { com.habitminer.analytics.DayPart.valueOf(it) }.getOrNull() } ?: return null
            return Pending(kind, Bucket(part, prefs.getBoolean(KEY_P_WEEKEND, false)), prefs.getLong(KEY_P_AT, 0L), prefs.getString(KEY_P_PKG, null))
        }

        /** Records that [kind] was sent now, about app [pkg] if any. */
        @Synchronized
        fun sent(
            kind: SuggestionKind,
            bucket: Bucket,
            now: Long,
            pkg: String?,
        ) {
            save(SuggestionLearner.recordSent(state(), kind, now))
            prefs.edit()
                .putString(KEY_P_KIND, kind.name)
                .putString(KEY_P_PART, bucket.part.name)
                .putBoolean(KEY_P_WEEKEND, bucket.weekend)
                .putLong(KEY_P_AT, now)
                .putString(KEY_P_PKG, pkg)
                .apply()
        }

        /** Learns from the answer to the pending suggestion and clears it. No pending one: nothing. */
        @Synchronized
        fun answer(
            answer: Answer,
            now: Long,
        ) {
            val p = pending() ?: return
            save(SuggestionLearner.recordAnswer(state(), p.kind, p.bucket, answer, now))
            prefs.edit().remove(KEY_P_KIND).remove(KEY_P_PART).remove(KEY_P_WEEKEND).remove(KEY_P_AT).remove(KEY_P_PKG).apply()
        }

        /** A pending suggestion left unanswered for [IGNORED_AFTER_MS] counts as ignored. */
        fun expireIfIgnored(now: Long) {
            val p = pending() ?: return
            if (now - p.sentAt >= IGNORED_AFTER_MS) answer(Answer.IGNORED, now)
        }

        /** Forgets what was learned; keeps the on/off switch. */
        /** A one-off "time for bed" reminder you asked for from a suggestion, or null. */
        fun remindAt(): Long? = prefs.getLong(KEY_REMIND_AT, -1L).takeIf { it > 0 }

        fun setRemindAt(ms: Long?) = prefs.edit().putLong(KEY_REMIND_AT, ms ?: -1L).apply()

        fun reset() {
            val on = enabled()
            prefs.edit().clear().putBoolean(KEY_ENABLED, on).apply()
        }

        companion object {
            const val IGNORED_AFTER_MS = 6 * 60 * 60_000L
            private const val KEY_STATE = "state"
            private const val KEY_ENABLED = "enabled"
            private const val KEY_P_KIND = "pending_kind"
            private const val KEY_P_PART = "pending_part"
            private const val KEY_P_WEEKEND = "pending_weekend"
            private const val KEY_P_AT = "pending_at"
            private const val KEY_P_PKG = "pending_pkg"
            private const val KEY_REMIND_AT = "remind_at"
        }
    }
