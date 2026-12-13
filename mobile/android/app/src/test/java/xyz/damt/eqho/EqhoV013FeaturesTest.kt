package xyz.damt.eqho

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.accessibility.isSensitiveInputType
import xyz.damt.eqho.accessibility.spliceTextAtSelection
import xyz.damt.eqho.audio.Pcm16AutoGain
import xyz.damt.eqho.diagnostics.analyzePcm16Signal
import xyz.damt.eqho.ime.DictationSessionController
import kotlin.math.PI
import kotlin.math.sin

class EqhoV013FeaturesTest {

    private fun sineChunk(amplitude: Double, samples: Int = 800): ShortArray =
        ShortArray(samples) { i ->
            val v = amplitude * sin(2.0 * PI * 300.0 * i / 16_000.0)
            (v.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
        }

    @Test
    fun pcm16AutoGain_boostsQuietOnePlusSpeechWithoutBoostingSilenceOrClipping() {
        val agc = Pcm16AutoGain()

        // 1. Dead silence below noise gate stays unboosted
        val silence = sineChunk(amplitude = 0.0005, samples = 800)
        val beforeSilencePeak = analyzePcm16Signal(silence).peakAbs
        agc.processInPlace(silence)
        val afterSilencePeak = analyzePcm16Signal(silence).peakAbs
        assertEquals(beforeSilencePeak, afterSilencePeak)

        // 2. Quiet speech (~3.8% peak, matching OnePlus VOICE_RECOGNITION telemetry) lifts cleanly
        val boostedChunks = mutableListOf<Short>()
        repeat(20) { // 1 second of quiet speech
            val chunk = sineChunk(amplitude = 0.038, samples = 800)
            agc.processInPlace(chunk)
            chunk.forEach { boostedChunks.add(it) }
        }
        val boostedAnalysis = analyzePcm16Signal(boostedChunks.toShortArray())
        assertTrue(
            "Expected quiet 3.8% voice to boost above 15% peak, got ${boostedAnalysis.peakPercent}%",
            boostedAnalysis.peakPercent >= 15f
        )
        assertTrue(
            "Expected 0% hard clipping after soft limiter, got ${boostedAnalysis.clippedPercent}%",
            boostedAnalysis.clippedPercent == 0f
        )

        // 3. Loud transient stays free of hard clipping
        val loud = sineChunk(amplitude = 0.92, samples = 800)
        agc.processInPlace(loud)
        val loudAnalysis = analyzePcm16Signal(loud)
        assertEquals(0f, loudAnalysis.clippedPercent, 1e-4f)
    }

    @Test
    fun joinClauses_fixesMidSentenceCapitalizationWhilePreservingProperNouns() {
        val joined = DictationSessionController.joinClauses(
            listOf(
                "Please send the updated file",
                "Before 3 p.m.",
                "And let me know if everything",
                "Is working."
            )
        )
        assertEquals(
            "Please send the updated file before 3 p.m. And let me know if everything is working.",
            joined
        )

        // Preserve proper nouns, pronouns like "I", and acronyms
        val properNouns = DictationSessionController.joinClauses(
            listOf(
                "Talk to",
                "Daniel about",
                "API keys",
                "And",
                "I'm ready."
            )
        )
        assertEquals("Talk to Daniel about API keys and I'm ready.", properNouns)
    }

    @Test
    fun spliceTextAtSelection_handlesHintAppendMidCursorAndReplacement() {
        // Hint text is ignored cleanly
        val fromHint = spliceTextAtSelection(
            existingText = "Message",
            isShowingHint = true,
            selectionStart = 0,
            selectionEnd = 0,
            insertText = "Hello world"
        )
        assertEquals("Hello world", fromHint.text)
        assertEquals(11, fromHint.cursorIndex)

        // Appending after existing text inserts a single space
        val appended = spliceTextAtSelection(
            existingText = "Hello",
            isShowingHint = false,
            selectionStart = -1,
            selectionEnd = -1,
            insertText = "there"
        )
        assertEquals("Hello there", appended.text)
        assertEquals(11, appended.cursorIndex)

        // Mid-sentence insertion inserts leading & trailing spaces around cursor
        val mid = spliceTextAtSelection(
            existingText = "Hello world",
            isShowingHint = false,
            selectionStart = 5,
            selectionEnd = 5,
            insertText = "offline"
        )
        assertEquals("Hello offline world", mid.text)
        assertEquals(13, mid.cursorIndex)
    }

    @Test
    fun isSensitiveInputType_blocksPasswordAndPinFieldsOnly() {
        assertTrue(isSensitiveInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertTrue(isSensitiveInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(isSensitiveInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(isSensitiveInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))

        assertFalse(isSensitiveInputType(InputType.TYPE_CLASS_TEXT))
        assertFalse(isSensitiveInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertFalse(isSensitiveInputType(InputType.TYPE_CLASS_NUMBER))
    }
}
