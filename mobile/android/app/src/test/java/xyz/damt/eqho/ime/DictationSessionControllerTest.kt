package xyz.damt.eqho.ime

import android.content.ComponentCallbacks2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.damt.eqho.audio.EqhoAudioCapture
import xyz.damt.eqho.engine.EngineBackendInfo
import xyz.damt.eqho.engine.EqhoNativeEngine
import xyz.damt.eqho.engine.FallbackEqhoEngine
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.TranscriptResult
import xyz.damt.eqho.engine.pcm16LeToShortArray

@OptIn(ExperimentalCoroutinesApi::class)
class DictationSessionControllerTest {

    private class MockAudioCapture : EqhoAudioCapture {
        var startCalled = false
        var stopCalled = false
        var cancelCalled = false
        var samplesToReturn = shortArrayOf(100, 200, 300)
        var shouldFailStart = false
        var onChunkCallback: ((ShortArray) -> Unit)? = null
        var onErrorCallback: ((String) -> Unit)? = null

        private var _isRecording = false
        override val isRecording: Boolean
            get() = _isRecording

        override fun start(onChunk: (ShortArray) -> Unit, onError: (String) -> Unit): Boolean {
            startCalled = true
            onChunkCallback = onChunk
            onErrorCallback = onError
            if (shouldFailStart) {
                onError("Failed to start audio capture")
                return false
            }
            _isRecording = true
            return true
        }

        override fun stop(): ShortArray {
            stopCalled = true
            _isRecording = false
            return samplesToReturn
        }

        override fun cancel() {
            cancelCalled = true
            _isRecording = false
        }
    }

    private class MockTextSink : DictationTextSink {
        var committedText: String? = null
        var lastDeletedCount: Int = 0
        var clipboardText: String? = null
        var shouldCommitSucceed: Boolean = true
        var beforeCursorText: String = ""

        override fun commitText(text: String): Boolean {
            if (shouldCommitSucceed) {
                committedText = text
                return true
            }
            return false
        }

        override fun deleteLastCommitted(charCount: Int): Boolean {
            lastDeletedCount = charCount
            return true
        }

        override fun copyToClipboard(text: String): Boolean {
            clipboardText = text
            return true
        }

        override fun textBeforeCursor(): String = beforeCursorText
    }

    private class ControllableEngine : EqhoNativeEngine by FallbackEqhoEngine() {
        var isLoaded = false
        var lastTranscribedLanguage = ""
        var transcriptToReturn = "hello world"
        var transcribeDelayMs = 0L

        override fun initEngine(modelPath: String, threads: Int, useGpu: Boolean): Boolean {
            isLoaded = true
            return true
        }

        override fun initEngineEx(
            modelPath: String,
            threads: Int,
            useGpu: Boolean
        ): Result<EngineBackendInfo> {
            initEngine(modelPath, threads, useGpu)
            return Result.success(
                EngineBackendInfo(
                    version = coreVersion(),
                    activeBackend = if (useGpu) "Vulkan GPU (Mock)" else "CPU (Mock)",
                    cpuVariant = "jvm-mock",
                    gpuActive = useGpu,
                    loadMs = 1L,
                    rssMb = 0L
                )
            )
        }

        override fun getEngineInfo(): EngineBackendInfo? = if (isLoaded) {
            EngineBackendInfo(coreVersion(), "CPU (Mock)", "jvm-mock", false, 1L, 0L)
        } else {
            null
        }

        override fun isEngineLoaded(): Boolean = isLoaded

        override fun unloadEngine() {
            isLoaded = false
        }

        override fun transcribePcm16(
            samples: ShortArray,
            language: String,
            initialPrompt: String,
            removeFillers: Boolean,
            voiceCommands: Boolean
        ): Result<TranscriptResult> {
            lastTranscribedLanguage = language
            return if (isLoaded) {
                Result.success(TranscriptResult(transcriptToReturn, 150L, language))
            } else {
                Result.failure(IllegalStateException("Engine not initialized"))
            }
        }

        override fun transcribePcm16Le(
            pcm16Le: ByteArray,
            language: String,
            initialPrompt: String,
            removeFillers: Boolean,
            voiceCommands: Boolean
        ): Result<TranscriptResult> = transcribePcm16(
            samples = pcm16LeToShortArray(pcm16Le),
            language = language,
            initialPrompt = initialPrompt,
            removeFillers = removeFillers,
            voiceCommands = voiceCommands
        )
    }

    private lateinit var audioCapture: MockAudioCapture
    private lateinit var textSink: MockTextSink
    private lateinit var engine: ControllableEngine

    @Before
    fun setup() {
        audioCapture = MockAudioCapture()
        textSink = MockTextSink()
        engine = ControllableEngine()
        EngineRuntimeManager.engine = engine
        EngineRuntimeManager.unloadNow()
    }

    @Test
    fun test1_fullDictationFlowWithContextAwareLeadingSpace() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { path ->
                engine.initEngine(path)
                Result.success(Unit)
            },
            modelFileExists = { true }
        )

        textSink.beforeCursorText = "Hello" // Has trailing non-whitespace character

        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()

        assertTrue(audioCapture.startCalled)
        assertTrue(audioCapture.isRecording)
        val listeningState = controller.uiState.value
        assertTrue("Expected Listening state, got $listeningState", listeningState is DictationUiState.Listening)

        // Stop and transcribe
        controller.stopAndTranscribe()
        assertTrue("Immediate stop called", audioCapture.stopCalled)
        assertFalse("Capture released immediately", audioCapture.isRecording)

        advanceUntilIdle()

        // Context-aware leading space inserted because cursor was after "Hello"
        assertEquals(" hello world", textSink.committedText)
        assertEquals(" hello world".length, controller.lastCommittedLength)
        assertTrue(controller.canUndo.value)
        assertEquals(DictationUiState.Idle, controller.uiState.value)
    }

    @Test
    fun test2_immediateCaptureReleaseOnStopCancelAndError() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { Result.success(Unit) },
            modelFileExists = { true }
        )

        // 1. Cancel releases capture immediately
        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()
        assertTrue(audioCapture.isRecording)

        controller.cancelListening()
        assertTrue(audioCapture.cancelCalled)
        assertFalse(audioCapture.isRecording)
        assertEquals(DictationUiState.Idle, controller.uiState.value)

        // 2. Stop releases capture immediately
        audioCapture.stopCalled = false
        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()
        assertTrue(audioCapture.isRecording)

        controller.stopAndTranscribe()
        assertTrue(audioCapture.stopCalled)
        assertFalse(audioCapture.isRecording)
        advanceUntilIdle()

        // 3. Error releases capture immediately
        audioCapture.cancelCalled = false
        audioCapture.shouldFailStart = true
        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()
        assertTrue(controller.uiState.value is DictationUiState.Error)
        assertFalse(audioCapture.isRecording)
    }

    @Test
    fun test3_staleResultProtectionWhenCancelledMidTranscription() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)

        // Delayed engine to simulate long transcription
        val slowEngine = object : EqhoNativeEngine by engine {
            override fun transcribePcm16(
                samples: ShortArray,
                language: String,
                initialPrompt: String,
                removeFillers: Boolean,
                voiceCommands: Boolean
            ): Result<TranscriptResult> {
                return Result.success(TranscriptResult("Stale text", 500L, language))
            }

            override fun transcribePcm16Le(
                pcm16Le: ByteArray,
                language: String,
                initialPrompt: String,
                removeFillers: Boolean,
                voiceCommands: Boolean
            ): Result<TranscriptResult> = transcribePcm16(
                samples = pcm16LeToShortArray(pcm16Le),
                language = language,
                initialPrompt = initialPrompt,
                removeFillers = removeFillers,
                voiceCommands = voiceCommands
            )
        }

        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = slowEngine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { Result.success(Unit) },
            modelFileExists = { true }
        )

        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()

        // User stops dictation -> triggers transcription coroutine
        controller.stopAndTranscribe()
        assertEquals(DictationUiState.Transcribing, controller.uiState.value)

        // User cancels before transcription completes
        controller.cancelListening()
        assertEquals(DictationUiState.Idle, controller.uiState.value)

        // Allow any background jobs to complete
        advanceUntilIdle()

        // Stale result MUST NOT be committed
        assertNull("Stale result was committed!", textSink.committedText)
        assertEquals(DictationUiState.Idle, controller.uiState.value)
    }

    @Test
    fun scriptIsAppliedBeforeInsertionAndHistory() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { path ->
                engine.initEngine(path)
                Result.success(Unit)
            },
            modelFileExists = { true }
        )

        engine.transcriptToReturn = "Што?"
        var history = ""
        controller.onTranscriptCommitted = { text, _, _, _, _ -> history = text }
        textSink.beforeCursorText = ""
        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "mk",
            scriptChoices = mapOf("mk" to "latin-casual"),
            streamingClausesEnabled = false,
            hasMicPermission = true
        )
        advanceUntilIdle()

        controller.stopAndTranscribe()
        advanceUntilIdle()

        assertEquals("Shto?", textSink.committedText)
        assertEquals(textSink.committedText, history)
    }

    /** The engine reports 150 ms of computing for these 3 s; only the 3 s may use up free minutes. */
    private fun assertRecordingLengthIsReported(insertWorks: Boolean) = runTest {
        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = StandardTestDispatcher(testScheduler),
            ensureModelLoaded = { path ->
                engine.initEngine(path)
                Result.success(Unit)
            },
            modelFileExists = { true }
        )
        textSink.shouldCommitSucceed = insertWorks
        val reportedMs = mutableListOf<Long>()
        controller.onTranscriptCommitted = { _, durationMs, _, _, _ -> reportedMs += durationMs }
        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            streamingClausesEnabled = false,
            hasMicPermission = true
        )
        advanceUntilIdle()
        repeat(60) { audioCapture.onChunkCallback?.invoke(ShortArray(800) { 4000 }) }

        controller.stopAndTranscribe()
        advanceUntilIdle()

        assertEquals(listOf(3_000L), reportedMs)
    }

    @Test
    fun aDictationReportsHowLongItWasRecorded() = assertRecordingLengthIsReported(insertWorks = true)

    @Test
    fun aDictationThatWasOnlyCopiedReportsItsLengthToo() = assertRecordingLengthIsReported(insertWorks = false)

    @Test
    fun test4_undoLastInsertDeletesExactCountAndDisables() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { path ->
                engine.initEngine(path)
                Result.success(Unit)
            },
            modelFileExists = { true }
        )

        textSink.beforeCursorText = "" // No leading space
        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()

        controller.stopAndTranscribe()
        advanceUntilIdle()

        assertEquals("hello world", textSink.committedText)
        assertTrue(controller.canUndo.value)

        // Undo
        val undoSuccess = controller.undoLastInsert()
        assertTrue(undoSuccess)
        assertEquals("hello world".length, textSink.lastDeletedCount)
        assertEquals(0, controller.lastCommittedLength)
        assertFalse(controller.canUndo.value)

        // Second undo does nothing
        val secondUndo = controller.undoLastInsert()
        assertFalse(secondUndo)
    }

    @Test
    fun test5_clipboardFallbackSetsRecoveryCopiedWhenCommitFails() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        textSink.shouldCommitSucceed = false // commitText rejects

        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { path ->
                engine.initEngine(path)
                Result.success(Unit)
            },
            modelFileExists = { true }
        )

        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()

        controller.stopAndTranscribe()
        advanceUntilIdle()

        assertEquals("hello world", textSink.clipboardText)
        val state = controller.uiState.value
        assertTrue("Expected RecoveryCopied, got $state", state is DictationUiState.RecoveryCopied)
        assertEquals("hello world", (state as DictationUiState.RecoveryCopied).text)

        // Dismiss notice resets to Idle
        controller.dismissNotice()
        assertEquals(DictationUiState.Idle, controller.uiState.value)
    }

    @Test
    fun test6_needsSetupEmittedWhenMicOrModelMissing() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { Result.success(Unit) },
            modelFileExists = { path -> path == "/existing/model.bin" }
        )

        // 1. Missing Mic Permission
        controller.startListening(
            modelPath = "/existing/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = false
        )
        advanceUntilIdle()
        assertEquals(
            DictationUiState.NeedsSetup(SetupRequirement.MIC_PERMISSION),
            controller.uiState.value
        )

        // 2. Missing Model File
        controller.startListening(
            modelPath = "/missing/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()
        assertEquals(
            DictationUiState.NeedsSetup(SetupRequirement.MODEL_MISSING),
            controller.uiState.value
        )
    }

    @Suppress("DEPRECATION")
    @Test
    fun test7_engineRuntimeManagerUnloadOnTrimMemoryAndIdle() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        EngineRuntimeManager.engine = engine

        // 1. Ensure loaded
        val loadResult = EngineRuntimeManager.ensureLoaded("/test/model.bin")
        assertTrue(loadResult.isSuccess)
        assertTrue(engine.isLoaded)
        assertEquals("/test/model.bin", EngineRuntimeManager.loadedModelPath)

        // 2. onTrimMemory(TRIM_MEMORY_RUNNING_LOW) unloads engine immediately
        EngineRuntimeManager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, Dispatchers.Unconfined)
        assertFalse(engine.isLoaded)
        assertNull(EngineRuntimeManager.loadedModelPath)

        // 3. Reload and test idle unload
        EngineRuntimeManager.ensureLoaded("/test/model.bin")
        assertTrue(engine.isLoaded)

        EngineRuntimeManager.scheduleIdleUnload(idleMinutes = 3, dispatcher = testDispatcher)
        assertTrue(engine.isLoaded) // Still loaded before timer

        testDispatcher.scheduler.advanceTimeBy(3 * 60_000L)
        testDispatcher.scheduler.runCurrent()

        assertFalse("Engine should unload after idle timeout", engine.isLoaded)
        assertNull(EngineRuntimeManager.loadedModelPath)
    }

    @Test
    fun test8_resolveModelFilenameMapsQuantizedKeysAccurately() {
        val fallback = FallbackEqhoEngine()
        assertEquals("ggml-tiny-q5_1.bin", fallback.resolveModelFilename("tiny-q5"))
        assertEquals("ggml-base-q5_1.bin", fallback.resolveModelFilename("base-q5"))
        assertEquals("ggml-tiny.en-q5_1.bin", fallback.resolveModelFilename("tiny.en-q5"))
        assertEquals("ggml-small-q5_1.bin", fallback.resolveModelFilename("small-q5"))
    }

    @Test
    fun test9_vadAutoStopTriggersAfterSustainedSilenceFollowingSpeech() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        var fakeClockMs = 1000L
        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { path ->
                engine.initEngine(path)
                Result.success(Unit)
            },
            modelFileExists = { true },
            timeProvider = { fakeClockMs }
        )

        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true,
            vadAutoStopEnabled = true,
            vadSensitivity = 1.0f
        )
        advanceUntilIdle()
        assertTrue(audioCapture.isRecording)

        // Loud speech frame (50ms @ 16kHz = 800 samples)
        val speechChunk = ShortArray(800) { 6000 }
        audioCapture.onChunkCallback?.invoke(speechChunk)

        // 10 silent frames = 500ms -> still recording
        val silentChunk = ShortArray(800) { 0 }
        repeat(10) {
            fakeClockMs += 50L
            audioCapture.onChunkCallback?.invoke(silentChunk)
        }
        advanceUntilIdle()
        assertTrue("Should still record before 1500ms silence", audioCapture.isRecording)

        // 20 more silent frames = 1500ms total sustained silence -> triggers VAD auto-stop
        repeat(20) {
            fakeClockMs += 50L
            audioCapture.onChunkCallback?.invoke(silentChunk)
        }
        advanceUntilIdle()

        assertFalse("VAD auto-stop should have stopped recording", audioCapture.isRecording)
        assertEquals("hello world", textSink.committedText)
        assertEquals(DictationUiState.Idle, controller.uiState.value)
    }

    @Test
    fun test10_resetUndoStateClearsUndoStateAcrossFieldSwitches() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { path ->
                engine.initEngine(path)
                Result.success(Unit)
            },
            modelFileExists = { true }
        )

        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()

        controller.stopAndTranscribe()
        advanceUntilIdle()

        assertTrue(controller.canUndo.first())
        assertEquals("hello world".length, controller.lastCommittedLength)

        // Reset undo state on field switch
        controller.resetUndoState()

        assertFalse(controller.canUndo.first())
        assertEquals(0, controller.lastCommittedLength)
        assertFalse(controller.undoLastInsert())
        assertEquals(0, textSink.lastDeletedCount)
    }

    @Test
    fun test11_liveStreamingInsertsCompletedClausesWithoutDuplicatingOnStop() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val liveInserted = mutableListOf<String>()
        var finalCommitCalled = false
        var historyRecorded: String? = null

        val streamingSink = object : DictationTextSink {
            override fun commitText(text: String): Boolean {
                finalCommitCalled = true
                return true
            }

            override fun deleteLastCommitted(charCount: Int): Boolean = true
            override fun copyToClipboard(text: String): Boolean = true
            override fun textBeforeCursor(): String = ""
            override fun supportsLiveStreamingInsert(): Boolean = true
            override fun commitLiveClause(text: String, prependSpace: Boolean): Boolean {
                liveInserted.add(if (prependSpace) " $text" else text)
                return true
            }
        }

        val responses = ArrayDeque(listOf("Move the meeting to Thursday.", "And send me the updated slides."))
        val multiClauseEngine = object : EqhoNativeEngine by engine {
            override fun isEngineLoaded(): Boolean = true
            override fun transcribePcm16(
                samples: ShortArray,
                language: String,
                initialPrompt: String,
                removeFillers: Boolean,
                voiceCommands: Boolean
            ): Result<TranscriptResult> {
                val next = responses.removeFirstOrNull() ?: ""
                return Result.success(TranscriptResult(next, 120L, language))
            }

            override fun transcribePcm16Le(
                pcm16Le: ByteArray,
                language: String,
                initialPrompt: String,
                removeFillers: Boolean,
                voiceCommands: Boolean
            ): Result<TranscriptResult> = transcribePcm16(
                samples = pcm16LeToShortArray(pcm16Le),
                language = language,
                initialPrompt = initialPrompt,
                removeFillers = removeFillers,
                voiceCommands = voiceCommands
            )

            override fun createStreamingSegmenter(
                sensitivity: Float,
                autoStopSilenceMs: Long,
                liveClauses: Boolean
            ): xyz.damt.eqho.engine.EqhoStreamingSegmenter = object : xyz.damt.eqho.engine.EqhoStreamingSegmenter {
                private var chunks = 0
                override fun pushPcm16Le(pcm16Le: ByteArray): xyz.damt.eqho.engine.StreamingChunkResult {
                    chunks++
                    // Emit first completed clause live on chunk #2 while still listening
                    val ready = if (chunks == 2) ByteArray(3200) { 1 } else ByteArray(0)
                    return xyz.damt.eqho.engine.StreamingChunkResult(
                        rms = 0.2f,
                        level = 0.5f,
                        isSpeech = true,
                        speechDetected = true,
                        silenceMs = if (chunks == 2) 500L else 0L,
                        shouldAutoStop = false,
                        readyClausePcm16Le = ready
                    )
                }

                override fun flushFinalPcm16Le(): ByteArray = ByteArray(3200) { 2 }
                override fun reset() = Unit
                override fun close() = Unit
            }
        }

        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = multiClauseEngine,
            textSink = streamingSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { Result.success(Unit) },
            modelFileExists = { true }
        ).apply {
            onTranscriptCommitted = { text, _, _, _, _ -> historyRecorded = text }
        }

        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "small-q5",
            languageCode = "en",
            hasMicPermission = true,
            streamingClausesEnabled = true
        )
        advanceUntilIdle()

        // Feed 2 audio chunks -> clause #1 should stream straight into the text box BEFORE Stop!
        audioCapture.onChunkCallback?.invoke(ShortArray(800) { 4000 })
        audioCapture.onChunkCallback?.invoke(ShortArray(800) { 4000 })
        advanceUntilIdle()

        assertEquals(listOf("Move the meeting to Thursday."), liveInserted)
        assertFalse("Should NOT call final commitText while still listening", finalCommitCalled)

        // Now tap Stop -> flushes tail clause #2 live with leading space, NO duplicate commitText!
        controller.stopAndTranscribe()
        advanceUntilIdle()

        assertEquals(
            listOf("Move the meeting to Thursday.", " And send me the updated slides."),
            liveInserted
        )
        assertFalse("Must NOT duplicate already-streamed text via commitText", finalCommitCalled)
        assertEquals(
            "Move the meeting to Thursday. And send me the updated slides.",
            historyRecorded
        )
        assertEquals(DictationUiState.Idle, controller.uiState.value)
    }

    @Test
    fun test12_weeklyQuotaReachedBlocksAudioCaptureAndSignalsUnlock() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { Result.success(Unit) },
            modelFileExists = { true }
        )

        controller.startListening(
            modelPath = "/path/to/model.bin",
            modelKey = "small-q5",
            languageCode = "en",
            hasMicPermission = true,
            quotaReached = true
        )
        advanceUntilIdle()

        assertFalse("Audio capture MUST NOT start when weekly free quota is exhausted", audioCapture.startCalled)
        assertEquals(
            DictationUiState.NeedsSetup(SetupRequirement.WEEKLY_QUOTA_REACHED),
            controller.uiState.value
        )
    }

    @Test
    fun test13_supportsLiveClauseStreamingDisablesOnlyMultilingualParakeetV3() {
        assertFalse(supportsLiveClauseStreaming("parakeet-tdt-v3"))
        assertFalse(supportsLiveClauseStreaming("PARAKEET-TDT-V3"))
        assertFalse(supportsLiveClauseStreaming("  Parakeet-Tdt-V3  "))
        assertTrue(supportsLiveClauseStreaming("parakeet-110m-en"))
        assertTrue(supportsLiveClauseStreaming("parakeet-tdt-v2"))
        assertTrue(supportsLiveClauseStreaming("small-q5"))
        assertTrue(supportsLiveClauseStreaming(""))
    }

    @Test
    fun test14_multilingualParakeetV3DisablesLiveClausesInSegmenterAndLiveInsert() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        var capturedLiveClauses: Boolean? = null
        var liveClauseCommitted = false
        var finalCommittedText: String? = null

        val streamingSink = object : DictationTextSink {
            override fun commitText(text: String): Boolean {
                finalCommittedText = text
                return true
            }

            override fun deleteLastCommitted(charCount: Int): Boolean = true
            override fun copyToClipboard(text: String): Boolean = true
            override fun textBeforeCursor(): String = ""
            override fun supportsLiveStreamingInsert(): Boolean = true
            override fun commitLiveClause(text: String, prependSpace: Boolean): Boolean {
                liveClauseCommitted = true
                return true
            }
        }

        val recordingSegmenterEngine = object : EqhoNativeEngine by engine {
            override fun isEngineLoaded(): Boolean = true
            override fun transcribePcm16(
                samples: ShortArray,
                language: String,
                initialPrompt: String,
                removeFillers: Boolean,
                voiceCommands: Boolean
            ): Result<TranscriptResult> = Result.success(TranscriptResult("Dobrý den světe.", 100L, language))

            override fun transcribePcm16Le(
                pcm16Le: ByteArray,
                language: String,
                initialPrompt: String,
                removeFillers: Boolean,
                voiceCommands: Boolean
            ): Result<TranscriptResult> = transcribePcm16(
                samples = pcm16LeToShortArray(pcm16Le),
                language = language,
                initialPrompt = initialPrompt,
                removeFillers = removeFillers,
                voiceCommands = voiceCommands
            )

            override fun createStreamingSegmenter(
                sensitivity: Float,
                autoStopSilenceMs: Long,
                liveClauses: Boolean
            ): xyz.damt.eqho.engine.EqhoStreamingSegmenter {
                capturedLiveClauses = liveClauses
                return object : xyz.damt.eqho.engine.EqhoStreamingSegmenter {
                    override fun pushPcm16Le(pcm16Le: ByteArray): xyz.damt.eqho.engine.StreamingChunkResult =
                        xyz.damt.eqho.engine.StreamingChunkResult(
                            rms = 0.2f,
                            level = 0.5f,
                            isSpeech = true,
                            speechDetected = true,
                            silenceMs = 0L,
                            shouldAutoStop = false,
                            readyClausePcm16Le = ByteArray(0)
                        )

                    override fun flushFinalPcm16Le(): ByteArray = ByteArray(3200) { 1 }
                    override fun reset() = Unit
                    override fun close() = Unit
                }
            }
        }

        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = recordingSegmenterEngine,
            textSink = streamingSink,
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoaded = { Result.success(Unit) },
            modelFileExists = { true }
        )

        controller.startListening(
            modelPath = "/path/to/parakeet-tdt-v3",
            modelKey = "parakeet-tdt-v3",
            languageCode = "cs",
            hasMicPermission = true,
            streamingClausesEnabled = true
        )
        advanceUntilIdle()

        assertEquals(false, capturedLiveClauses)
        audioCapture.onChunkCallback?.invoke(ShortArray(800) { 3000 })
        advanceUntilIdle()
        assertFalse("Multilingual Parakeet v3 must not insert live clauses mid-session", liveClauseCommitted)

        controller.stopAndTranscribe()
        advanceUntilIdle()

        assertFalse("Multilingual Parakeet v3 must commit once on stop", liveClauseCommitted)
        assertEquals("Dobrý den světe.", finalCommittedText)
    }
}
