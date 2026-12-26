package xyz.damt.eqho.engine

import kotlin.math.sqrt

/**
 * A recording whose loudest 100 ms stay under this RMS is silence and produces no text, for Parakeet
 * and TinyASR (Whisper filters this on its own path). It is far below quiet speech on purpose: the
 * earlier 0.0045 threw away 165 of 1500 clear FLEURS recordings, this one none, and the models write
 * nothing for noise or hum at any level (`docs/ai/DECISIONS.md`, 2026-12-25).
 */
private const val NEAR_SILENCE_RMS_GATE = 0.0005f
private const val SILENCE_GATE_BLOCK_SAMPLES = 1600 // 100 ms at 16 kHz

/** True for 16 kHz PCM16 without anything loud enough to be speech, and for no samples at all. */
internal fun isNearSilence(samples: ShortArray): Boolean = peakBlockRms(samples) < NEAR_SILENCE_RMS_GATE

/** Loudest RMS over 100 ms blocks of 16 kHz PCM16, normalized to [-1, 1]. */
private fun peakBlockRms(samples: ShortArray): Float {
    var peak = 0.0
    var i = 0
    while (i < samples.size) {
        val end = minOf(i + SILENCE_GATE_BLOCK_SAMPLES, samples.size)
        var sum = 0.0
        for (j in i until end) {
            val normalized = samples[j] / 32768.0
            sum += normalized * normalized
        }
        val rms = sqrt(sum / (end - i))
        if (rms > peak) peak = rms
        i = end
    }
    return peak.toFloat()
}
