package xyz.damt.eqho.entitlement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeeklyQuotaAndBillingTest {

    private val dayMs = 24L * 60L * 60L * 1000L
    private val minuteMs = 60L * 1000L

    @Test
    fun freshUserStartsWithFull60MinutesAndNoActiveCycle() {
        val t0 = 1_760_000_000_000L
        val snap = WeeklyQuotaCalculator.evaluate(WeeklyQuotaState(), nowMs = t0)
        assertFalse(snap.cycleActive)
        assertFalse(snap.isLimitReached)
        assertEquals(0L, snap.usedMs)
        assertEquals(60L * minuteMs, snap.remainingMs)
        assertEquals("0 / 60 min used", snap.formatUsageSummary())
        assertEquals("Starts on first use", snap.formatResetLabel(t0))
    }

    @Test
    fun uniquePerUser7DayCycleStartsOnFirstDictationAndAccumulatesUnlimitedSessions() {
        val t0 = 1_760_000_000_000L
        var state = WeeklyQuotaState()

        // 120 short 30-second dictations = exactly 60 minutes across 5 days
        for (i in 0 until 119) {
            val now = t0 + (i * 30L * minuteMs) // spans ~2.5 days
            state = WeeklyQuotaCalculator.recordUsage(state, durationMs = 30_000L, nowMs = now)
        }

        val beforeFinalSnap = WeeklyQuotaCalculator.evaluate(state, nowMs = t0 + 3L * dayMs)
        assertTrue(beforeFinalSnap.cycleActive)
        assertEquals(t0, beforeFinalSnap.cycleStartMs)
        assertEquals(t0 + 7L * dayMs, beforeFinalSnap.resetsAtMs)
        assertEquals(59L * minuteMs + 30_000L, beforeFinalSnap.usedMs)
        assertEquals(30_000L, beforeFinalSnap.remainingMs)
        assertFalse("Mid-sentence protection: 30s remaining still allows starting next dictation", beforeFinalSnap.isLimitReached)

        // Final 45-second dictation finishes cleanly (pushing total to 60m 15s) -> next tap is gated
        state = WeeklyQuotaCalculator.recordUsage(state, durationMs = 45_000L, nowMs = t0 + 3L * dayMs + 5_000L)
        val afterFinalSnap = WeeklyQuotaCalculator.evaluate(state, nowMs = t0 + 3L * dayMs + 6_000L)
        assertTrue(afterFinalSnap.isLimitReached)
        assertEquals(0L, afterFinalSnap.remainingMs)
        assertEquals("60 / 60 min used", afterFinalSnap.formatUsageSummary())

        val freeProvider = FreeEditionEntitlementProvider(initialPro = false)
        assertFalse(freeProvider.canStartDictation(afterFinalSnap))

        // Paid one-time unlock bypasses the 60-minute weekly cap immediately
        val proProvider = FreeEditionEntitlementProvider(initialPro = true)
        assertTrue(proProvider.canStartDictation(afterFinalSnap))
    }

    @Test
    fun cycleResetsCleanlyAfterExact7DaysAndStartsFreshCycleOnNextDictation() {
        val t0 = 1_760_000_000_000L
        val exhausted = WeeklyQuotaCalculator.recordUsage(
            WeeklyQuotaState(),
            durationMs = 60L * minuteMs,
            nowMs = t0
        )

        // 1 millisecond before 7 days -> still exhausted
        val almostReset = WeeklyQuotaCalculator.evaluate(exhausted, nowMs = t0 + 7L * dayMs - 1L)
        assertTrue(almostReset.isLimitReached)

        // Exactly 7 days later -> allowance automatically resets to 0 / 60 min
        val afterReset = WeeklyQuotaCalculator.evaluate(exhausted, nowMs = t0 + 7L * dayMs)
        assertFalse(afterReset.cycleActive)
        assertFalse(afterReset.isLimitReached)
        assertEquals(0L, afterReset.usedMs)
        assertEquals(60L * minuteMs, afterReset.remainingMs)

        // User's next dictation at day 9 starts a fresh personal 7-day cycle anchored to day 9
        val tDay9 = t0 + 9L * dayMs
        val newCycleState = WeeklyQuotaCalculator.recordUsage(exhausted, durationMs = 2L * minuteMs, nowMs = tDay9)
        val newSnap = WeeklyQuotaCalculator.evaluate(newCycleState, nowMs = tDay9 + 1000L)
        assertTrue(newSnap.cycleActive)
        assertEquals(tDay9, newSnap.cycleStartMs)
        assertEquals(tDay9 + 7L * dayMs, newSnap.resetsAtMs)
        assertEquals(2L * minuteMs, newSnap.usedMs)
    }

    @Test
    fun backwardsSystemClockJumpCannotClearAccumulatedUsage() {
        val t0 = 1_760_000_000_000L
        val state = WeeklyQuotaCalculator.recordUsage(
            WeeklyQuotaState(),
            durationMs = 60L * minuteMs,
            nowMs = t0
        )

        // User sets device clock backwards by 3 days -> still exhausted, usage preserved
        val tamperedEval = WeeklyQuotaCalculator.evaluate(state, nowMs = t0 - 3L * dayMs)
        assertTrue(tamperedEval.isLimitReached)
        assertEquals(60L * minuteMs, tamperedEval.usedMs)
    }

    @Test
    fun billingConfigUsesSingleOneTimeProductAnd499LaunchFallback() {
        assertEquals("eqho_unlimited_unlock", EqhoBillingConfig.PRODUCT_ID_UNLIMITED)
        assertEquals("$4.99", EqhoBillingConfig.FALLBACK_PRICE_LABEL)
    }
}
