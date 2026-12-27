package xyz.damt.eqho.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechPartTest {
    private val pieces = arrayOf(" Do", "bar", " dan", ".", " Ka", "ko", " si", "?")
    private val starts = floatArrayOf(0.2f, 0.4f, 0.9f, 1.1f, 1.9f, 2.1f, 3.0f, 3.2f)

    private fun split(fromMs: Int, untilMs: Int) = splitByTime(pieces, starts, fromMs, untilMs)

    @Test
    fun aWordBelongsWhereItStarts() {
        assertEquals("Dobar dan. Kako si?" to "", split(0, Int.MAX_VALUE))
        assertEquals("Dobar dan. Kako" to "si?", split(0, 2_000))
        assertEquals("dan." to "Kako si?", split(300, 1_500))
        assertEquals("" to "", split(5_000, Int.MAX_VALUE))
    }

    @Test
    fun wordsMarkedWithAnUnderscoreAreSplitTheSameWay() {
        val marked = Array(pieces.size) { pieces[it].replace(' ', '▁') }
        assertEquals("dan. Kako" to "si?", splitByTime(marked, starts, 500, 2_500))
        assertEquals("" to "", splitByTime(emptyArray(), FloatArray(0), 0, 1_000))
    }

    @Test
    fun anEngineWithoutWordTimesGetsOnlyTheWantedSound() {
        var heard = 0
        val engine = object : EqhoNativeEngine by FallbackEqhoEngine() {
            override fun transcribePcm16Le(
                pcm16Le: ByteArray,
                language: String,
                initialPrompt: String,
                removeFillers: Boolean,
                voiceCommands: Boolean
            ): Result<TranscriptResult> {
                heard = pcm16Le.size
                return Result.success(TranscriptResult("words", 7L, language))
            }
        }
        fun read(part: SpeechPart) = engine.transcribe(part, "hr", "", removeFillers = false, voiceCommands = false)
        val sound = ByteArray(10_000 * 32)
        assertEquals(PartTranscript("words", "", 7L), read(SpeechPart(sound, 2_000, 9_000)).getOrThrow())
        assertEquals(7_000 * 32, heard)
        read(SpeechPart(sound))
        assertEquals(sound.size, heard)
    }

    @Test
    fun samplesSurviveTheWayIntoBytesAndBack() {
        val samples = shortArrayOf(0, 1, -1, 255, 256, -256, Short.MAX_VALUE, Short.MIN_VALUE)
        assertArrayEquals(samples, pcm16LeToShortArray(shortArrayToPcm16Le(samples)))
    }

    @Test
    fun onlyPartsAfterEarlierSpeechGoOn() {
        assertFalse(SpeechPart(ByteArray(64)).goesOn)
        assertTrue(SpeechPart(ByteArray(64), fromMs = 1).goesOn)
        assertTrue(SpeechPart(ByteArray(64), goesOn = true).goesOn)
    }
}
