package xyz.damt.eqho.entitlement

import xyz.damt.eqho.i18n.tr
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.ceil

/**
 * Pure-Kotlin snapshot of a user's personal 7-day free transcription allowance.
 *
 * Semantics (matching AI weekly quota cycles):
 * - Free tier includes [WEEKLY_FREE_LIMIT_MS] (60 minutes) of transcribed speech per 7-day cycle,
 *   with unlimited number of individual dictations.
 * - Each user's 7-day cycle starts on their first dictation (`cycleStartMs`) and automatically
 *   resets 7 days later (`resetsAtMs = cycleStartMs + 7 days`), starting a fresh cycle on their
 *   next dictation.
 * - Dictations in progress are NEVER cut off mid-sentence: if remainingMs > 0 when tapping mic,
 *   the user finishes speaking cleanly and the limit applies to the next tap.
 */
data class WeeklyQuotaState(
    val cycleStartMs: Long = 0L,
    val usedMs: Long = 0L,
    val lastRecordedAtMs: Long = 0L
)

data class WeeklyQuotaSnapshot(
    val cycleActive: Boolean,
    val cycleStartMs: Long,
    val resetsAtMs: Long,
    val usedMs: Long,
    val limitMs: Long = WeeklyQuotaCalculator.WEEKLY_FREE_LIMIT_MS
) {
    val remainingMs: Long
        get() = (limitMs - usedMs).coerceAtLeast(0L)

    val isLimitReached: Boolean
        get() = usedMs >= limitMs

    val usedFraction: Float
        get() = if (limitMs <= 0L) 1f else (usedMs.toFloat() / limitMs.toFloat()).coerceIn(0f, 1f)

    val usedMinutesRounded: Int
        get() = if (usedMs <= 0L) 0 else ((usedMs + 30_000L) / 60_000L).toInt().coerceAtMost((limitMs / 60_000L).toInt())

    val remainingMinutesCeil: Int
        get() = if (remainingMs <= 0L) 0 else ceil(remainingMs / 60_000.0).toInt().coerceAtMost((limitMs / 60_000L).toInt())

    val limitMinutes: Int
        get() = (limitMs / 60_000L).toInt()

    fun formatUsageSummary(): String {
        val shownMinutes = when {
            usedMs <= 0L -> 0
            else -> usedMinutesRounded.coerceAtLeast(1)
        }
        return tr("{0} / {1} min used", shownMinutes, limitMinutes)
    }

    fun formatRemainingLabel(): String = when {
        isLimitReached -> tr("Weekly limit reached")
        !cycleActive -> tr("{0} min free / 7 days", limitMinutes)
        else -> tr("{0} min left", remainingMinutesCeil)
    }

    fun formatResetLabel(nowMs: Long): String {
        if (!cycleActive || resetsAtMs <= 0L) {
            return tr("Starts on first use")
        }
        val diffMs = (resetsAtMs - nowMs).coerceAtLeast(0L)
        if (diffMs <= 0L) return tr("Resets now")
        val totalMinutes = ceil(diffMs / 60_000.0).toLong()
        val days = totalMinutes / (24L * 60L)
        val hours = (totalMinutes % (24L * 60L)) / 60L
        val mins = totalMinutes % 60L
        return when {
            days > 0L && hours > 0L -> tr("Resets in {0}d {1}h", days, hours)
            days > 0L -> tr("Resets in {0}d", days)
            hours > 0L && mins > 0L -> tr("Resets in {0}h {1}m", hours, mins)
            hours > 0L -> tr("Resets in {0}h", hours)
            else -> tr("Resets in {0}m", mins.coerceAtLeast(1L))
        }
    }
}

object WeeklyQuotaCalculator {
    const val WEEKLY_FREE_LIMIT_MS: Long = 60L * 60L * 1000L // 60 minutes = 3,600,000 ms
    const val CYCLE_DURATION_MS: Long = 7L * 24L * 60L * 60L * 1000L // 7 days = 604,800,000 ms

    fun evaluate(
        state: WeeklyQuotaState,
        nowMs: Long,
        limitMs: Long = WEEKLY_FREE_LIMIT_MS,
        cycleDurationMs: Long = CYCLE_DURATION_MS
    ): WeeklyQuotaSnapshot {
        // Lightweight backwards clock guard: never allow setting system clock backwards to clear usage
        val effectiveNow = maxOf(nowMs, state.lastRecordedAtMs)
        if (state.cycleStartMs <= 0L) {
            return WeeklyQuotaSnapshot(
                cycleActive = false,
                cycleStartMs = 0L,
                resetsAtMs = 0L,
                usedMs = 0L,
                limitMs = limitMs
            )
        }
        val resetsAt = state.cycleStartMs + cycleDurationMs
        if (effectiveNow >= resetsAt) {
            return WeeklyQuotaSnapshot(
                cycleActive = false,
                cycleStartMs = 0L,
                resetsAtMs = 0L,
                usedMs = 0L,
                limitMs = limitMs
            )
        }
        return WeeklyQuotaSnapshot(
            cycleActive = true,
            cycleStartMs = state.cycleStartMs,
            resetsAtMs = resetsAt,
            usedMs = state.usedMs.coerceAtLeast(0L),
            limitMs = limitMs
        )
    }

    fun recordUsage(
        state: WeeklyQuotaState,
        durationMs: Long,
        nowMs: Long,
        cycleDurationMs: Long = CYCLE_DURATION_MS
    ): WeeklyQuotaState {
        if (durationMs <= 0L) return state
        val effectiveNow = maxOf(nowMs, state.lastRecordedAtMs)
        val hasActiveCycle = state.cycleStartMs > 0L && effectiveNow < (state.cycleStartMs + cycleDurationMs)
        return if (hasActiveCycle) {
            WeeklyQuotaState(
                cycleStartMs = state.cycleStartMs,
                usedMs = (state.usedMs.coerceAtLeast(0L) + durationMs),
                lastRecordedAtMs = effectiveNow
            )
        } else {
            WeeklyQuotaState(
                cycleStartMs = effectiveNow,
                usedMs = durationMs,
                lastRecordedAtMs = effectiveNow
            )
        }
    }
}

/**
 * Local offline SharedPreferences-backed weekly quota store shared across MainActivity,
 * EqhoOverlayService, and EqhoInputMethodService via reactive StateFlow.
 */
class WeeklyQuotaStore(
    context: Context,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _snapshot = MutableStateFlow(readSnapshot())
    val snapshot: StateFlow<WeeklyQuotaSnapshot> = _snapshot.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _snapshot.value = readSnapshot()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun currentSnapshot(): WeeklyQuotaSnapshot {
        val evaluated = readSnapshot()
        if (_snapshot.value != evaluated) {
            _snapshot.value = evaluated
        }
        return evaluated
    }

    @Synchronized
    fun recordDictationDuration(durationMs: Long): WeeklyQuotaSnapshot {
        val cleanDuration = durationMs.coerceAtLeast(0L)
        if (cleanDuration == 0L) return currentSnapshot()
        val now = clock()
        val updated = WeeklyQuotaCalculator.recordUsage(
            state = readRawState(),
            durationMs = cleanDuration,
            nowMs = now
        )
        writeRawState(updated)
        val snap = WeeklyQuotaCalculator.evaluate(updated, now)
        _snapshot.value = snap
        return snap
    }

    @Synchronized
    fun resetForDebug(): WeeklyQuotaSnapshot {
        val cleared = WeeklyQuotaState()
        writeRawState(cleared)
        val snap = WeeklyQuotaCalculator.evaluate(cleared, clock())
        _snapshot.value = snap
        return snap
    }

    fun close() {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun readRawState(): WeeklyQuotaState = WeeklyQuotaState(
        cycleStartMs = prefs.getLong(KEY_CYCLE_START_MS, 0L),
        usedMs = prefs.getLong(KEY_USED_MS, 0L),
        lastRecordedAtMs = prefs.getLong(KEY_LAST_RECORDED_MS, 0L)
    )

    private fun writeRawState(state: WeeklyQuotaState) {
        prefs.edit()
            .putLong(KEY_CYCLE_START_MS, state.cycleStartMs)
            .putLong(KEY_USED_MS, state.usedMs)
            .putLong(KEY_LAST_RECORDED_MS, state.lastRecordedAtMs)
            .apply()
    }

    private fun readSnapshot(): WeeklyQuotaSnapshot =
        WeeklyQuotaCalculator.evaluate(readRawState(), clock())

    companion object {
        private const val PREFS_NAME = "eqho_weekly_quota"
        private const val KEY_CYCLE_START_MS = "cycle_start_ms"
        private const val KEY_USED_MS = "used_ms"
        private const val KEY_LAST_RECORDED_MS = "last_recorded_ms"
    }
}
