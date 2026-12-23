package xyz.damt.eqho.ime

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveWordsTest {

    private val shown = mutableListOf<String>()
    private val tooSlow = mutableListOf<Long>()
    private var words = "hello"
    private var reads = 0
    private var readTakesMs = 50L
    private var clockMs = 0L
    private var duringRead: () -> Unit = {}

    private val live = LiveWords(
        read = {
            reads++
            clockMs += readTakesMs
            duringRead()
            words
        },
        show = { shown += it },
        nowMs = { clockMs },
        onTooSlow = { tooSlow += it }
    )

    private fun speak(ms: Int) = live.onAudio(ByteArray(ms * 32), isSpeech = true, phraseEnded = false)
    private fun endPhrase() = live.onAudio(ByteArray(3_200), isSpeech = false, phraseEnded = true)

    /** Runs [block] with the reader going, and always closes it so virtual time can end. */
    private fun reading(block: TestScope.() -> Unit) = runTest {
        val job = launch { live.run() }
        runCurrent()
        try {
            block()
        } finally {
            live.close()
            job.cancel()
        }
    }

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun showsThePhraseWhileItGrows() = reading {
        speak(600)
        pass(500)
        words = "hello there"
        speak(600)
        pass(500)
        assertEquals(listOf("hello", "hello there"), shown)
    }

    @Test
    fun staysQuietWithoutSpeechOrNewAudio() = reading {
        repeat(20) { live.onAudio(ByteArray(3_200), isSpeech = false, phraseEnded = false) }
        pass(2_000)
        assertEquals(0, reads)

        speak(600)
        pass(5_000)
        assertEquals(1, reads)
    }

    @Test
    fun aPhraseThatEndedWhileItWasReadIsNotShown() = reading {
        duringRead = { endPhrase() }
        speak(600)
        pass(500)
        assertEquals(1, reads)
        assertEquals(emptyList<String>(), shown)
    }

    @Test
    fun theNextPhraseWaitsForTheFinalTextOfTheOneBefore() = reading {
        speak(600)
        endPhrase()
        speak(600)
        pass(2_000)
        assertEquals(0, reads)

        live.onFinalText()
        pass(2_000)
        assertEquals(listOf("", "hello"), shown)
    }

    @Test
    fun nothingAppearsAfterStopAndDiscardTakesPendingWordsBack() = reading {
        speak(600)
        pass(500)
        live.close()
        speak(600)
        pass(2_000)
        assertEquals(listOf("hello"), shown)

        live.discard()
        assertEquals(listOf("hello", ""), shown)
    }

    @Test
    fun aSlowPhoneGivesUpInsteadOfHoldingUpTheFinalText() = reading {
        readTakesMs = LiveWords.MAX_READ_MS + 1
        repeat(20) {
            speak(100)
            pass(3_000)
        }
        assertEquals(2, reads)
        assertEquals("", shown.last())
        assertEquals(listOf(LiveWords.MAX_READ_MS + 1), tooSlow)
    }

    @Test
    fun oneSlowReadingAtTheStartIsForgiven() = reading {
        readTakesMs = LiveWords.MAX_READ_MS + 1
        speak(600)
        pass(500)
        readTakesMs = 50L
        words = "hello there"
        speak(600)
        pass(5_000)
        assertEquals(listOf("hello", "hello there"), shown)
        assertEquals(emptyList<Long>(), tooSlow)
    }

    @Test
    fun aLongPhraseThatGetsSlowKeepsItsWordsAndTheNextPhraseIsReadAgain() = reading {
        readTakesMs = LiveWords.MAX_READ_MS + 1
        speak(5_000)
        pass(500)
        speak(600)
        pass(10_000)
        assertEquals(1, reads)
        assertEquals(listOf("hello"), shown)

        readTakesMs = 50L
        endPhrase()
        live.onFinalText()
        words = "next"
        speak(600)
        pass(10_000)
        assertEquals(listOf("hello", "", "next"), shown)
    }

    @Test
    fun readingUsesAtMostAQuarterOfTheTime() = reading {
        readTakesMs = 400L
        repeat(60) {
            speak(100)
            pass(100)
        }
        assertTrue("reads=$reads", reads <= 5)
    }
}
