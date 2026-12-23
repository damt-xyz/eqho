package xyz.damt.eqho.ime

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.audio.EqhoAudioCapture
import xyz.damt.eqho.engine.EqhoNativeEngine
import xyz.damt.eqho.engine.EqhoStreamingSegmenter
import xyz.damt.eqho.engine.FallbackEqhoEngine
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.engine.StreamingChunkResult
import xyz.damt.eqho.engine.TranscriptResult
import xyz.damt.eqho.engine.pcm16LeToShortArray

/** Whole dictations into a field that shows pending words the way a text box shows composing text. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveWordsSessionTest {

    private class Field(var text: String = "", val showsPending: Boolean = true) : DictationTextSink {
        var pending = ""
        val screen get() = text + pending

        private fun put(value: String) = true.also {
            pending = ""
            text += value
        }

        override fun commitText(text: String) = put(text)
        override fun deleteLastCommitted(charCount: Int) = true.also { text = text.dropLast(charCount) }
        override fun copyToClipboard(text: String) = true
        override fun textBeforeCursor() = text
        override fun supportsLiveStreamingInsert() = true
        override fun commitLiveClause(text: String, prependSpace: Boolean) =
            put(if (prependSpace) " $text" else text)
        override fun supportsPendingWords() = showsPending
        override fun showPendingWords(text: String) {
            pending = text
        }
    }

    private class Microphone : EqhoAudioCapture {
        lateinit var onChunk: (ShortArray) -> Unit
        override var isRecording = false
        override fun start(onChunk: (ShortArray) -> Unit, onError: (String) -> Unit): Boolean {
            this.onChunk = onChunk
            isRecording = true
            return true
        }
        override fun stop(): ShortArray = ShortArray(0).also { isRecording = false }
        override fun cancel() {
            isRecording = false
        }
    }

    /** Hears one word per 300 ms of speech and, like the real models, always ends with a full stop. */
    private class CountingEngine : EqhoNativeEngine by FallbackEqhoEngine() {
        var reads = 0
        var cutsEveryMs = 0
        override fun isEngineLoaded() = true

        override fun createStreamingSegmenter(
            sensitivity: Float,
            autoStopSilenceMs: Long,
            liveClauses: Boolean
        ): EqhoStreamingSegmenter {
            val pauses = FallbackEqhoEngine().createStreamingSegmenter(sensitivity, autoStopSilenceMs, liveClauses)
            return if (cutsEveryMs == 0) pauses else SteadySpeechSegmenter(pauses, cutsEveryMs * 32)
        }

        override fun transcribePcm16Le(
            pcm16Le: ByteArray,
            language: String,
            initialPrompt: String,
            removeFillers: Boolean,
            voiceCommands: Boolean
        ): Result<TranscriptResult> {
            reads++
            val spokenMs = pcm16LeToShortArray(pcm16Le).count { it != 0.toShort() } / 16
            val words = listOf("One", "two", "three", "four", "five", "six").take(spokenMs / 300)
            val text = if (words.isEmpty()) "" else words.joinToString(" ") + "."
            return Result.success(TranscriptResult(text, 20L, language))
        }
    }

    /** Cuts speech after [maxBytes] wherever that falls, like the real segmenter without a pause. */
    private class SteadySpeechSegmenter(
        private val levels: EqhoStreamingSegmenter,
        private val maxBytes: Int
    ) : EqhoStreamingSegmenter by levels {
        private var speech = ByteArray(0)
        override fun pushPcm16Le(pcm16Le: ByteArray): StreamingChunkResult {
            speech += pcm16Le
            val cut = if (speech.size >= maxBytes) flushFinalPcm16Le() else ByteArray(0)
            return levels.pushPcm16Le(pcm16Le).copy(readyClausePcm16Le = cut)
        }
        override fun flushFinalPcm16Le() = speech.also { speech = ByteArray(0) }
    }

    private val microphone = Microphone()
    private val engine = CountingEngine()

    private fun TestScope.dictateInto(
        field: Field,
        modelKey: String = SherpaOnnxCatalog.PARAKEET_110M_EN
    ): DictationSessionController {
        val controller = DictationSessionController(
            audioCapture = microphone,
            engine = engine,
            textSink = field,
            coroutineScope = this,
            dispatcher = StandardTestDispatcher(testScheduler),
            ensureModelLoaded = { Result.success(Unit) },
            modelFileExists = { true },
            timeProvider = { testScheduler.currentTime },
            onPerfRecorded = null
        )
        controller.startListening(
            modelPath = "/models/$modelKey",
            modelKey = modelKey,
            languageCode = "en",
            hasMicPermission = true
        )
        runCurrent()
        return controller
    }

    private fun TestScope.hear(ms: Int, sample: Short) = repeat(ms / 100) {
        microphone.onChunk(ShortArray(1_600) { sample })
        advanceTimeBy(100)
        runCurrent()
    }

    private fun TestScope.speak(ms: Int) = hear(ms, 3_000)
    private fun TestScope.pause(ms: Int) = hear(ms, 0)

    @Test
    fun wordsShowBeforeThePauseAndTheFinalTextReplacesThem() = runTest {
        val field = Field()
        val controller = dictateInto(field)
        speak(1_100)
        assertEquals("", field.text)
        assertEquals("One two three", field.pending)

        pause(600)
        assertEquals("One two three.", field.screen)
        assertEquals("", field.pending)

        speak(700)
        assertTrue("pending: ${field.pending}", field.pending.startsWith(" One"))
        controller.stopAndTranscribe()
        advanceUntilIdle()
        assertEquals("One two three. One two.", field.screen)
        assertEquals("", field.pending)
    }

    @Test
    fun steadySpeechThatIsCutBecomesOneSentence() = runTest {
        engine.cutsEveryMs = 700
        val field = Field()
        val controller = dictateInto(field)
        speak(1_600)
        assertEquals("", field.text)
        assertTrue("pending: ${field.pending}", field.pending.startsWith("One two three"))

        controller.stopAndTranscribe()
        advanceUntilIdle()
        assertEquals("One two three four five.", field.screen)
        assertEquals("", field.pending)
    }

    @Test
    fun theFinalTextIsTheSameWithAndWithoutPendingWords() {
        fun finalText(showsPending: Boolean): String {
            val field = Field(text = "Hi", showsPending = showsPending)
            runTest {
                val controller = dictateInto(field)
                speak(900)
                pause(700)
                speak(1_300)
                controller.stopAndTranscribe()
                advanceUntilIdle()
            }
            return field.screen
        }
        assertEquals("Hi One two three. One two three four.", finalText(showsPending = false))
        assertEquals(finalText(showsPending = false), finalText(showsPending = true))
    }

    @Test
    fun cancelTakesPendingWordsBackOut() = runTest {
        val field = Field(text = "Hi")
        val controller = dictateInto(field)
        speak(1_100)
        assertEquals("Hi One two three", field.screen)
        controller.cancelListening()
        advanceUntilIdle()
        assertEquals("Hi", field.screen)
    }

    @Test
    fun undoRemovesExactlyWhatWasDictated() = runTest {
        val field = Field(text = "Hi")
        val controller = dictateInto(field)
        speak(1_100)
        controller.stopAndTranscribe()
        advanceUntilIdle()
        controller.undoLastInsert()
        assertEquals("Hi", field.screen)
    }

    @Test
    fun noExtraReadingWithoutAFieldForItOrWithASlowModel() {
        for ((field, model) in listOf(
            Field(showsPending = false) to SherpaOnnxCatalog.PARAKEET_110M_EN,
            Field() to "small-q5",
            Field() to SherpaOnnxCatalog.PARAKEET_TDT_V3
        )) {
            engine.reads = 0
            runTest {
                val controller = dictateInto(field, model)
                speak(2_000)
                assertEquals("$model while speaking", 0, engine.reads)
                controller.stopAndTranscribe()
                advanceUntilIdle()
            }
            assertEquals("$model in total", 1, engine.reads)
        }
    }

    /** Counts the seconds it is given and drops audio after 120 s, like the real segmenter. */
    private class SecondsEngine : EqhoNativeEngine by FallbackEqhoEngine() {
        override fun isEngineLoaded() = true

        override fun createStreamingSegmenter(
            sensitivity: Float,
            autoStopSilenceMs: Long,
            liveClauses: Boolean
        ): EqhoStreamingSegmenter {
            val levels = FallbackEqhoEngine().createStreamingSegmenter(sensitivity, autoStopSilenceMs, liveClauses)
            return object : EqhoStreamingSegmenter by levels {
                override fun flushFinalPcm16Le() =
                    levels.flushFinalPcm16Le().let { it.copyOf(minOf(it.size, 120 * 32_000)) }
            }
        }

        override fun transcribePcm16Le(
            pcm16Le: ByteArray,
            language: String,
            initialPrompt: String,
            removeFillers: Boolean,
            voiceCommands: Boolean
        ) = Result.success(TranscriptResult("${pcm16Le.size / 32_000}", 20L, language))
    }

    private fun multilingualDictation(vararg speech: Pair<Int, Short>): String {
        val field = Field()
        runTest {
            val controller = DictationSessionController(
                audioCapture = microphone,
                engine = SecondsEngine(),
                textSink = field,
                coroutineScope = this,
                dispatcher = StandardTestDispatcher(testScheduler),
                ensureModelLoaded = { Result.success(Unit) },
                modelFileExists = { true },
                timeProvider = { testScheduler.currentTime },
                onPerfRecorded = null
            )
            controller.startListening(
                modelPath = "/models/v3",
                modelKey = SherpaOnnxCatalog.PARAKEET_TDT_V3,
                languageCode = "cs",
                hasMicPermission = true
            )
            runCurrent()
            speech.forEach { (ms, sample) -> hear(ms, sample) }
            assertEquals("", field.screen)
            controller.stopAndTranscribe()
            advanceUntilIdle()
        }
        return field.screen
    }

    @Test
    fun aMultilingualDictationStaysInOnePieceUpToAMinuteAndAHalf() {
        assertEquals("80", multilingualDictation(40_000 to 3_000, 1_000 to 0, 39_000 to 3_000))
    }

    @Test
    fun aLongMultilingualDictationLosesNothing() {
        assertEquals("100 80", multilingualDictation(99_600 to 3_000, 400 to 0, 80_000 to 3_000))
        assertEquals("115 65", multilingualDictation(180_000 to 3_000))
    }
}
