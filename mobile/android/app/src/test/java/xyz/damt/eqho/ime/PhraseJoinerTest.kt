package xyz.damt.eqho.ime

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PhraseJoinerTest {

    private val joiner = PhraseJoiner()
    private val nothing = ByteArray(0)

    private fun speech(seconds: Int, fill: Int) = ByteArray(seconds * 32_000) { fill.toByte() }

    @Test
    fun aPhraseThatEndedInAPauseGoesOutAtOnce() {
        assertArrayEquals(speech(2, 1), joiner.add(speech(2, 1), silenceMs = 450))
        assertEquals(0, joiner.flush().size)
    }

    @Test
    fun aCutInTheMiddleOfSpeechWaitsForTheRest() {
        assertEquals(0, joiner.add(speech(6, 1), silenceMs = 0).size)
        assertEquals(0, joiner.add(nothing, silenceMs = 0).size)
        assertArrayEquals(speech(6, 1) + speech(2, 2), joiner.add(speech(2, 2), silenceMs = 500))
    }

    @Test
    fun steadySpeechGoesOutOnceThereIsEnough() {
        assertEquals(0, joiner.add(speech(6, 1), silenceMs = 0).size)
        assertArrayEquals(speech(6, 1) + speech(6, 2), joiner.add(speech(6, 2), silenceMs = 0))
        assertEquals(0, joiner.add(speech(6, 3), silenceMs = 0).size)
    }

    @Test
    fun aSpeakerWhoGoesQuietRightAfterACutIsNotLeftWaiting() {
        joiner.add(speech(6, 1), silenceMs = 0)
        assertEquals(0, joiner.add(nothing, silenceMs = 700).size)
        assertArrayEquals(speech(6, 1), joiner.add(nothing, silenceMs = 900))
        assertEquals(0, joiner.add(nothing, silenceMs = 950).size)
    }

    @Test
    fun stoppingHandsOverWhatIsHeld() {
        joiner.add(speech(6, 1), silenceMs = 0)
        assertArrayEquals(speech(6, 1), joiner.flush())
        assertEquals(0, joiner.flush().size)
    }
}
