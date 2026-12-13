package xyz.damt.eqho.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class EqhoDiagnosticsTest {

    private fun sineWave(freqHz: Double, amplitude: Double, numSamples: Int, sampleRate: Int = 16_000): ShortArray {
        return ShortArray(numSamples) { i ->
            val v = amplitude * sin(2.0 * PI * freqHz * i / sampleRate)
            (v.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
        }
    }

    @Test
    fun analyzePcm16Signal_detectsEmptyAndDigitalSilence() {
        val empty = analyzePcm16Signal(ShortArray(0))
        assertEquals(0, empty.sampleCount)
        assertEquals(0L, empty.durationMs)
        assertTrue(empty.verdict.contains("Zero audio", ignoreCase = true))

        val zeros = analyzePcm16Signal(ShortArray(16_000))
        assertEquals(1000L, zeros.durationMs)
        assertEquals(0, zeros.peakAbs)
        assertEquals(0f, zeros.avgRms, 1e-6f)
        assertTrue(zeros.verdict.contains("Zero audio", ignoreCase = true))
    }

    @Test
    fun analyzePcm16Signal_detectsQuietGoodAndClippedSignals() {
        // Very quiet below 0.0045 RMS VAD gate
        val quiet = analyzePcm16Signal(sineWave(300.0, 0.002, 16_000))
        assertTrue(quiet.peakBlockRms < 0.0045f)
        assertTrue(quiet.verdict.contains("Below VAD", ignoreCase = true))

        // Healthy voice signal
        val good = analyzePcm16Signal(sineWave(300.0, 0.25, 16_000))
        assertTrue(good.peakPercent in 20f..30f)
        assertTrue(good.speechFramePercent >= 95f)
        assertEquals(0f, good.clippedPercent, 1e-4f)
        assertTrue(good.verdict.contains("Good voice", ignoreCase = true))

        // Clipped signal (square-wave full scale)
        val clipped = ShortArray(16_000) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        val clippedAnalysis = analyzePcm16Signal(clipped)
        assertTrue(clippedAnalysis.clippedPercent >= 99f)
        assertTrue(clippedAnalysis.verdict.contains("clipping", ignoreCase = true))
    }

    @Test
    fun diagnosticRingBuffer_capsAt200AndClearsCleanly() {
        EqhoDiagnostics.clearLogs()
        repeat(240) { idx ->
            EqhoDiagnostics.record("Test", "event-$idx", DiagnosticLevel.INFO, timestampMs = 1000L + idx)
        }
        val list = EqhoDiagnostics.events.value
        assertEquals(200, list.size)
        assertEquals("event-40", list.first().message)
        assertEquals("event-239", list.last().message)

        EqhoDiagnostics.clearLogs()
        assertTrue(EqhoDiagnostics.events.value.isEmpty())
    }
}
