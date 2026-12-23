package xyz.damt.eqho.ime

import xyz.damt.eqho.engine.SpeechPart
import java.io.ByteArrayOutputStream

/**
 * Cuts a dictation into parts for a model that guesses the language.
 *
 * On two or three seconds of sound such a model often guesses wrong and writes nonsense in another
 * language. It also makes up a last word when the sound ends mid-sentence. So every part is
 * transcribed together with [BEFORE_MS] of earlier speech and [AFTER_MS] of what came next.
 */
internal class SpeechParts {
    companion object {
        /** A part is at least this long, and at most [MOST_MS] when the speaker never pauses. */
        const val LEAST_MS = 8_000
        const val MOST_MS = 16_000
        const val BEFORE_MS = 4_000
        const val AFTER_MS = 1_500

        /** The segmenter notices a pause after this much silence. The cut goes into the middle of it. */
        private const val PAUSE_MS = 400L
        private const val HALF_PAUSE_MS = 200

        /** Longer silence is left out, so a pause to think does not fill up a part. */
        private const val KEPT_SILENCE_MS = 1_000L

        /** Kept from the silence before speech, which starts a little before it is noticed. */
        private const val LEAD_IN_MS = 300

        private const val BYTES_PER_MS = SpeechPart.BYTES_PER_MS
    }

    /**
     * @property sound what was added to the speech so far with this chunk, often the chunk itself
     * @property finished a part that is ready for its final text
     * @property unfinished the speech so far after [finished] was cut off
     */
    class Added(val sound: ByteArray, val finished: SpeechPart? = null, val unfinished: SpeechPart? = null)

    private var sound = ByteArrayOutputStream()
    private var skipped = ByteArray(0)
    private var heardSpeech = false
    private var fromMs = 0
    private var cutMs = -1
    private var quietestMs = -1
    private var quietestRms = Float.MAX_VALUE

    private val endMs get() = sound.size() / BYTES_PER_MS

    /** Call for every recorded chunk. */
    fun add(chunk: ByteArray, rms: Float, isSpeech: Boolean, silenceMs: Long): Added {
        if (!isSpeech && (!heardSpeech || silenceMs > KEPT_SILENCE_MS)) {
            skipped = (skipped + chunk).let { it.copyOfRange(maxOf(0, it.size - LEAD_IN_MS * BYTES_PER_MS), it.size) }
            return Added(ByteArray(0))
        }
        heardSpeech = true
        val added = skipped + chunk
        skipped = ByteArray(0)
        val chunkStartMs = endMs
        sound.write(added, 0, added.size)

        if (cutMs < 0) {
            val partMs = chunkStartMs - fromMs
            if (partMs in LEAST_MS..MOST_MS && rms < quietestRms) {
                quietestRms = rms
                quietestMs = (chunkStartMs + endMs) / 2
            }
            val pauseMs = endMs - HALF_PAUSE_MS
            if (silenceMs >= PAUSE_MS && pauseMs - fromMs >= LEAST_MS) {
                cutMs = pauseMs
            } else if (partMs >= MOST_MS) {
                cutMs = quietestMs
            }
        }
        if (cutMs < 0 || endMs - cutMs < AFTER_MS) return Added(added)

        val finished = SpeechPart(sound.toByteArray(), fromMs = fromMs, untilMs = cutMs)
        startNextPart(finished.pcm16Le)
        return Added(added, finished, unfinished())
    }

    /** The speech that has no final text yet, or null when nothing was said. */
    fun unfinished(): SpeechPart? =
        if (heardSpeech) SpeechPart(sound.toByteArray(), fromMs = fromMs) else null

    private fun startNextPart(soFar: ByteArray) {
        val keptFromMs = maxOf(0, cutMs - BEFORE_MS)
        sound = ByteArrayOutputStream()
        val keptFrom = keptFromMs * BYTES_PER_MS
        sound.write(soFar, keptFrom, soFar.size - keptFrom)
        fromMs = cutMs - keptFromMs
        cutMs = -1
        quietestMs = -1
        quietestRms = Float.MAX_VALUE
    }
}
