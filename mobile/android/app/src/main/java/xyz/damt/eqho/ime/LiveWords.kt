package xyz.damt.eqho.ime

import java.io.ByteArrayOutputStream
import kotlinx.coroutines.delay

/**
 * Shows the words of a phrase while it is still being spoken.
 *
 * The final text of a phrase only comes at a pause. Until then its audio so far is read again about
 * twice a second and shown as pending words, which the final text replaces. The final text never
 * depends on this class, so live words cannot change what ends up in the field.
 *
 * @param read turns the phrase so far into the words to show, or "" for nothing to show
 * @param show puts pending words at the cursor in place of the previous ones; "" removes them
 * @param onTooSlow this phone is too slow for live words; gets the time a reading took
 */
internal class LiveWords(
    private val read: (ByteArray) -> String,
    private val show: (String) -> Unit,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val onTooSlow: (Long) -> Unit = {}
) {
    companion object {
        /** Shortest pause between two readings. */
        const val MIN_GAP_MS = 500L

        /** The pause is this many times the last reading, so readings use at most a quarter of the time. */
        private const val GAP_PER_READ_MS = 3L

        /** A longer reading would hold up the final text, so the rest of the phrase goes unread. */
        const val MAX_READ_MS = 700L
        private const val MAX_SLOW_IN_A_ROW = 2

        /** 16 kHz mono PCM16: 32 bytes per millisecond. */
        private const val MIN_READ_BYTES = 400 * 32
        private const val LEAD_IN_BYTES = 300 * 32

        /** 4 s of speech. */
        const val SHORT_PHRASE_BYTES = 4_000 * 32
    }

    private class Reading(val phraseId: Int, val audio: ByteArray)

    private val lock = Any()
    private val phrase = ByteArrayOutputStream()
    private var phraseId = 0
    private var heardSpeech = false
    private var readBytes = 0
    private var awaitingFinal = 0
    private var skippedPhraseId = -1
    private var closed = false

    /** Every recorded chunk, before a finished phrase is queued for its final text. */
    fun onAudio(pcm16Le: ByteArray, isSpeech: Boolean, phraseEnded: Boolean) {
        synchronized(lock) {
            if (closed) return
            if (phraseEnded) {
                awaitingFinal++
                phraseId++
                heardSpeech = false
                readBytes = 0
                phrase.reset()
                return
            }
            heardSpeech = heardSpeech || isSpeech
            if (!heardSpeech && phrase.size() >= LEAD_IN_BYTES) phrase.reset()
            phrase.write(pcm16Le, 0, pcm16Le.size)
        }
    }

    /** The final text of a finished phrase is in the field: removes pending words it did not replace. */
    fun onFinalText() {
        synchronized(lock) {
            awaitingFinal--
            show("")
        }
    }

    /** Reads and shows until closed or cancelled. */
    suspend fun run() {
        var gapMs = MIN_GAP_MS
        var slowInARow = 0
        while (!isClosed()) {
            delay(gapMs)
            val reading = nextReading() ?: continue
            val startMs = nowMs()
            val words = read(reading.audio)
            val tookMs = nowMs() - startMs
            when {
                tookMs <= MAX_READ_MS -> slowInARow = 0
                reading.audio.size > SHORT_PHRASE_BYTES -> skipRestOf(reading.phraseId)
                // The first reading is often slow; a second one means the phone is.
                ++slowInARow == MAX_SLOW_IN_A_ROW -> {
                    onTooSlow(tookMs)
                    takeBack()
                    return
                }
            }
            if (words.isNotEmpty()) {
                synchronized(lock) {
                    // A phrase that ended meanwhile gets its final text instead.
                    if (!closed && awaitingFinal == 0 && reading.phraseId == phraseId) show(words)
                }
            }
            gapMs = maxOf(MIN_GAP_MS, tookMs * GAP_PER_READ_MS)
        }
    }

    /** No new pending words from here on; the ones on screen stay until the final text. */
    fun close() {
        synchronized(lock) {
            closed = true
            phrase.reset()
        }
    }

    /** The session ends without a final text: takes the pending words back out. */
    fun discard() {
        synchronized(lock) {
            closed = true
            phrase.reset()
            show("")
        }
    }

    /** Words that would never change again look broken. */
    private fun takeBack() = synchronized(lock) { if (awaitingFinal == 0) show("") }

    private fun skipRestOf(phraseId: Int) = synchronized(lock) { skippedPhraseId = phraseId }

    private fun isClosed(): Boolean = synchronized(lock) { closed }

    private fun nextReading(): Reading? = synchronized(lock) {
        val size = phrase.size()
        val waiting = closed || !heardSpeech || awaitingFinal > 0 || phraseId == skippedPhraseId
        if (waiting || size < MIN_READ_BYTES || size == readBytes) {
            null
        } else {
            readBytes = size
            Reading(phraseId, phrase.toByteArray())
        }
    }
}
