package xyz.damt.eqho.ime

import java.io.ByteArrayOutputStream

/**
 * Puts speech back together that was cut without a pause.
 *
 * The segmenter hands over a phrase at every pause, but also after a few seconds of steady speech,
 * often in the middle of a word. Transcribing those pieces one by one garbles the words at each
 * cut, so they are held until the speaker pauses or enough speech has come together.
 */
internal class PhraseJoiner {
    companion object {
        /** A phrase that ends with less silence than this was cut in the middle of speech. */
        const val PAUSE_MS = 400L

        /**
         * The segmenter notices a pause within this time. If it has nothing to hand over by then,
         * the speaker went quiet right after a cut.
         */
        const val QUIET_MS = 900L

        /** 16 kHz mono PCM16: 32 bytes per millisecond. A held phrase ends up at 12 s at most. */
        const val ENOUGH_BYTES = 10_000 * 32
    }

    private val held = ByteArrayOutputStream()

    /**
     * Call for every recorded chunk.
     *
     * @param cut what the segmenter handed over with this chunk, often nothing
     * @param silenceMs how long the speaker has been quiet
     * @return the speech to transcribe now, empty while there is none
     */
    fun add(cut: ByteArray, silenceMs: Long): ByteArray {
        held.write(cut, 0, cut.size)
        val ready = when {
            held.size() == 0 -> false
            held.size() >= ENOUGH_BYTES -> true
            cut.isNotEmpty() -> silenceMs >= PAUSE_MS
            else -> silenceMs >= QUIET_MS
        }
        return if (ready) flush() else ByteArray(0)
    }

    /** Everything still held. */
    fun flush(): ByteArray = held.toByteArray().also { held.reset() }
}
