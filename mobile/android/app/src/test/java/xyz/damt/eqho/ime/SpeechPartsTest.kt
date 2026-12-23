package xyz.damt.eqho.ime

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.SpeechPart
import java.io.ByteArrayOutputStream

class SpeechPartsTest {
    private val parts = SpeechParts()
    private val finished = mutableListOf<SpeechPart>()
    private val given = ByteArrayOutputStream()
    private var number = 0
    private var silenceMs = 0L

    /** Feeds 100 ms chunks that all differ, so a lost or doubled one shows. */
    private fun hear(ms: Int, speech: Boolean, rms: Float = if (speech) 0.2f else 0.001f) = repeat(ms / 100) {
        number++
        val chunk = ByteArray(3_200) { if (it % 2 == 0) number.toByte() else (number shr 8).toByte() }
        silenceMs = if (speech) 0L else silenceMs + 100
        val added = parts.add(chunk, rms, speech, silenceMs)
        given.write(added.sound)
        added.finished?.let { finished += it }
        assertEquals(added.finished == null, added.unfinished == null)
    }

    private fun wantedSound() = (finished + listOfNotNull(parts.unfinished()))
        .fold(ByteArray(0)) { all, part -> all + part.wantedPcm16Le() }

    private fun SpeechPart.wantedMs() = wantedPcm16Le().size / 32

    @Test
    fun aShortDictationStaysInOnePiece() {
        hear(3_000, speech = true)
        hear(600, speech = false)
        hear(3_000, speech = true)
        assertEquals(0, finished.size)
        assertEquals(6_600, parts.unfinished()!!.wantedMs())
        assertEquals(0, parts.unfinished()!!.fromMs)
    }

    @Test
    fun aPartEndsInTheMiddleOfAPauseWithSoundOnBothSides() {
        hear(9_000, speech = true)
        hear(600, speech = false)
        hear(1_000, speech = true)
        assertEquals("waits for what comes next", 0, finished.size)
        hear(1_000, speech = true)
        val part = finished.single()
        assertEquals(9_200, part.untilMs)
        assertTrue(part.pcm16Le.size / 32 - part.untilMs >= SpeechParts.AFTER_MS)
        assertEquals(SpeechParts.BEFORE_MS, parts.unfinished()!!.fromMs)
        assertArrayEquals(given.toByteArray(), wantedSound())
    }

    @Test
    fun speechWithoutAPauseIsCutWhereItIsQuietest() {
        hear(10_000, speech = true)
        hear(100, speech = true, rms = 0.05f)
        hear(20_000, speech = true)
        assertEquals(10_050, finished.first().untilMs)
        assertArrayEquals(given.toByteArray(), wantedSound())
    }

    @Test
    fun nothingIsLostOrDoubledInALongDictation() {
        repeat(12) { round ->
            hear(1_500 + 700 * round, speech = true)
            hear(300 + 200 * (round % 5), speech = false)
        }
        hear(40_000, speech = true)
        assertTrue("parts: ${finished.size}", finished.size >= 6)
        assertArrayEquals(given.toByteArray(), wantedSound())
        for (part in finished) {
            assertTrue("${part.wantedMs()} ms", part.wantedMs() in SpeechParts.LEAST_MS..SpeechParts.MOST_MS)
            assertTrue(part.fromMs <= SpeechParts.BEFORE_MS)
        }
    }

    @Test
    fun longSilenceIsLeftOutButTheStartOfSpeechIsKept() {
        hear(5_000, speech = false)
        assertNull(parts.unfinished())
        hear(2_000, speech = true)
        assertEquals("300 ms before it is kept", 2_300, parts.unfinished()!!.wantedMs())
        hear(30_000, speech = false)
        hear(1_000, speech = true)
        assertEquals(2_300 + 1_000 + 300 + 1_000, parts.unfinished()!!.wantedMs())
        assertEquals(0, finished.size)
        assertNotNull(parts.unfinished())
    }
}
