package xyz.damt.eqho.ime

import android.content.ComponentCallbacks2
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.damt.eqho.audio.EqhoAudioCapture
import xyz.damt.eqho.audio.shortArrayToPcm16Le
import xyz.damt.eqho.engine.EngineBackendInfo
import xyz.damt.eqho.engine.EqhoNativeEngine
import xyz.damt.eqho.engine.FallbackEqhoEngine
import xyz.damt.eqho.engine.ProcessMemorySnapshot
import xyz.damt.eqho.engine.TranscriptResult
import xyz.damt.eqho.engine.pcm16LeToShortArray

@OptIn(ExperimentalCoroutinesApi::class)
class PerformanceTelemetryTest {

    private class FakeAudioCapture : EqhoAudioCapture {
        var startCalled = false
        var stopCalled = false
        var cancelCalled = false
        var onChunkCallback: ((ShortArray) -> Unit)? = null
        var samplesToReturn = ShortArray(0)

        private var _isRecording = false
        override val isRecording: Boolean
            get() = _isRecording

        override fun start(onChunk: (ShortArray) -> Unit, onError: (String) -> Unit): Boolean {
            startCalled = true
            onChunkCallback = onChunk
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

    private class FakeTextSink : DictationTextSink {
        var committedText: String? = null
        var clipboardText: String? = null
        var beforeCursorText: String = ""

        override fun commitText(text: String): Boolean {
            committedText = text
            return true
        }

        override fun deleteLastCommitted(charCount: Int): Boolean = true

        override fun copyToClipboard(text: String): Boolean {
            clipboardText = text
            return true
        }

        override fun textBeforeCursor(): String = beforeCursorText
    }

    private class InstrumentedEngine(
        private val delegate: FallbackEqhoEngine = FallbackEqhoEngine()
    ) : EqhoNativeEngine by delegate {
        var loaded = false
        var initCount = 0
        var lastUseGpu = false
        var transcribeLeCalls = 0
        val capturedPrompts = mutableListOf<String>()
        var simulatedRssMb = 140L
        var simulatedPeakRssMb = 185L
        var clauseOutputs: ArrayDeque<Pair<String, Long>> = ArrayDeque()

        override fun initEngine(modelPath: String, threads: Int, useGpu: Boolean): Boolean {
            initCount++
            lastUseGpu = useGpu
            loaded = true
            return true
        }

        override fun initEngineEx(
            modelPath: String,
            threads: Int,
            useGpu: Boolean
        ): Result<EngineBackendInfo> {
            initEngine(modelPath, threads, useGpu)
            val backend = if (useGpu) "Vulkan GPU" else "CPU (ARMv8.2 DotProd)"
            return Result.success(
                EngineBackendInfo(
                    version = "1.8.4",
                    activeBackend = backend,
                    cpuVariant = if (useGpu) "" else "android_armv8.2_dotprod",
                    gpuActive = useGpu,
                    loadMs = 42L,
                    rssMb = simulatedRssMb
                )
            )
        }

        override fun getEngineInfo(): EngineBackendInfo? = if (loaded) {
            EngineBackendInfo(
                version = "1.8.4",
                activeBackend = if (lastUseGpu) "Vulkan GPU" else "CPU (ARMv8.2 DotProd)",
                cpuVariant = if (lastUseGpu) "" else "android_armv8.2_dotprod",
                gpuActive = lastUseGpu,
                loadMs = 42L,
                rssMb = simulatedRssMb
            )
        } else {
            null
        }

        override fun getProcessMemoryMb(): ProcessMemorySnapshot =
            ProcessMemorySnapshot(rssMb = simulatedRssMb, peakRssMb = simulatedPeakRssMb)

        override fun isEngineLoaded(): Boolean = loaded

        override fun unloadEngine() {
            loaded = false
        }

        override fun transcribePcm16(
            samples: ShortArray,
            language: String,
            initialPrompt: String,
            removeFillers: Boolean,
            voiceCommands: Boolean
        ): Result<TranscriptResult> = transcribePcm16Le(
            pcm16Le = shortArrayToPcm16Le(samples),
            language = language,
            initialPrompt = initialPrompt,
            removeFillers = removeFillers,
            voiceCommands = voiceCommands
        )

        override fun transcribePcm16Le(
            pcm16Le: ByteArray,
            language: String,
            initialPrompt: String,
            removeFillers: Boolean,
            voiceCommands: Boolean
        ): Result<TranscriptResult> {
            transcribeLeCalls++
            capturedPrompts.add(initialPrompt)
            if (!loaded) {
                return Result.failure(IllegalStateException("Engine not initialized"))
            }
            val next = if (clauseOutputs.isNotEmpty()) {
                clauseOutputs.removeFirst()
            } else {
                "Mock clause $transcribeLeCalls" to 80L
            }
            return Result.success(TranscriptResult(next.first, next.second, language))
        }
    }

    private lateinit var audioCapture: FakeAudioCapture
    private lateinit var textSink: FakeTextSink
    private lateinit var engine: InstrumentedEngine

    @Before
    fun setUp() {
        audioCapture = FakeAudioCapture()
        textSink = FakeTextSink()
        engine = InstrumentedEngine()
        EngineRuntimeManager.engine = engine
        EngineRuntimeManager.unloadNow()
    }

    @Test
    fun test1_zeroWaitStartCapturesAudioImmediatelyWhileColdModelLoads() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val loadGate = CompletableDeferred<Result<EngineLoadOutcome>>()
        var fakeClockMs = 5_000L

        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = dispatcher,
            modelFileExists = { true },
            timeProvider = { fakeClockMs },
            onPerfRecorded = null,
            ensureModelLoadedMeasured = { path, _, useGpu ->
                val result = loadGate.await()
                if (result.isSuccess) {
                    engine.initEngineEx(path, 0, useGpu)
                }
                result
            }
        )

        controller.startListening(
            modelPath = "/models/ggml-base-q5_1.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true,
            useGpu = true
        )

        // Immediately active BEFORE model load coroutine finishes!
        assertTrue("Capture must start synchronously without waiting for model load", audioCapture.startCalled)
        assertTrue(audioCapture.isRecording)
        val initialListening = controller.uiState.value as? DictationUiState.Listening
        assertNotNull("Expected Listening state immediately", initialListening)
        assertTrue("Expected isModelWarming = true while cold loading", initialListening!!.isModelWarming)

        // Advance scheduler while loadGate is still suspended; audio chunks still stream cleanly
        runCurrent()
        assertTrue(audioCapture.isRecording)
        fakeClockMs += 50L
        audioCapture.onChunkCallback?.invoke(ShortArray(800) { 4500 })
        val whileWarmingState = controller.uiState.value as DictationUiState.Listening
        assertTrue(whileWarmingState.isModelWarming)
        assertEquals(50L, whileWarmingState.elapsedMs)

        // Finish cold model load -> warming indicator clears while remaining in Listening
        loadGate.complete(
            Result.success(
                EngineLoadOutcome(
                    wasWarm = false,
                    loadMs = 310L,
                    activeBackend = "Vulkan GPU",
                    gpuActive = true
                )
            )
        )
        advanceUntilIdle()

        val warmListening = controller.uiState.value as DictationUiState.Listening
        assertFalse("isModelWarming should clear once load completes", warmListening.isModelWarming)

        controller.cancelListening()
    }

    @Test
    fun test2_concurrentStreamingClausesUpdateLivePreviewAndMergeTrailingTail() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var fakeClockMs = 1_000L
        engine.clauseOutputs.addLast("First clause." to 95L)
        engine.clauseOutputs.addLast("Second clause." to 65L)

        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = dispatcher,
            modelFileExists = { true },
            timeProvider = { fakeClockMs },
            onPerfRecorded = null,
            ensureModelLoadedMeasured = { path, _, useGpu ->
                engine.initEngineEx(path, 0, useGpu).map { info ->
                    EngineLoadOutcome(wasWarm = false, loadMs = info.loadMs, activeBackend = info.activeBackend, gpuActive = info.gpuActive)
                }
            }
        )

        controller.startListening(
            modelPath = "/models/ggml-base-q5_1.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true,
            vadAutoStopEnabled = true,
            streamingClausesEnabled = true,
            vadSilenceTimeoutMs = 950L
        )
        advanceUntilIdle()

        // Speak Clause 1 (4 x 50ms = 200ms) followed by 450ms pause (9 x 50ms) -> emits clause mid-speech!
        val speechChunk = ShortArray(800) { 6000 }
        val silentChunk = ShortArray(800) { 0 }
        repeat(4) {
            fakeClockMs += 50L
            audioCapture.onChunkCallback?.invoke(speechChunk)
        }
        repeat(9) {
            fakeClockMs += 50L
            audioCapture.onChunkCallback?.invoke(silentChunk)
        }

        // Process background clause worker while user is STILL listening
        advanceUntilIdle()
        assertTrue("User is still actively recording after 450ms pause (< 950ms auto-stop)", audioCapture.isRecording)
        assertEquals("First clause should already be transcribed mid-speech", 1, engine.transcribeLeCalls)
        val listeningWithPreview = controller.uiState.value as DictationUiState.Listening
        assertEquals("First clause.", listeningWithPreview.livePreviewText)

        // Speak Clause 2 (4 x 50ms) and stop immediately without waiting for another pause
        repeat(4) {
            fakeClockMs += 50L
            audioCapture.onChunkCallback?.invoke(speechChunk)
        }
        controller.stopAndTranscribe()
        advanceUntilIdle()

        assertEquals("Only trailing tail should be transcribed on stop", 2, engine.transcribeLeCalls)
        assertEquals("", engine.capturedPrompts[0])
        assertEquals("First clause.", engine.capturedPrompts[1])
        assertEquals("First clause. Second clause.", textSink.committedText)
        assertEquals(DictationUiState.Idle, controller.uiState.value)
    }

    @Test
    fun test3_accurateDictationPerfMetricsRecordedOnWarmHit() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var fakeClockMs = 10_000L
        var recordedMetrics: DictationPerfMetrics? = null

        engine.initEngineEx("/models/ggml-base-q5_1.bin", 0, useGpu = true)
        engine.clauseOutputs.addLast("First sentence." to 110L)
        engine.clauseOutputs.addLast("Tail words." to 90L)

        val controller = DictationSessionController(
            audioCapture = audioCapture,
            engine = engine,
            textSink = textSink,
            coroutineScope = this,
            dispatcher = dispatcher,
            modelFileExists = { true },
            timeProvider = { fakeClockMs },
            onPerfRecorded = { recordedMetrics = it },
            ensureModelLoadedMeasured = { _, _, _ ->
                Result.success(
                    EngineLoadOutcome(
                        wasWarm = true,
                        loadMs = 0L,
                        activeBackend = "Vulkan GPU",
                        gpuActive = true
                    )
                )
            }
        )

        controller.startListening(
            modelPath = "/models/ggml-base-q5_1.bin",
            modelKey = "base-q5",
            languageCode = "en",
            hasMicPermission = true,
            vadAutoStopEnabled = false,
            streamingClausesEnabled = true
        )
        advanceUntilIdle()

        // 20 frames = 1000ms total audio (5 speech + 9 silence -> clause 1, then 6 speech -> tail)
        val speechChunk = ShortArray(800) { 6500 }
        val silentChunk = ShortArray(800) { 0 }
        repeat(5) {
            fakeClockMs += 50L
            audioCapture.onChunkCallback?.invoke(speechChunk)
        }
        repeat(9) {
            fakeClockMs += 50L
            audioCapture.onChunkCallback?.invoke(silentChunk)
        }
        advanceUntilIdle()

        repeat(6) {
            fakeClockMs += 50L
            audioCapture.onChunkCallback?.invoke(speechChunk)
        }

        // Simulate 45ms stop-to-final turnaround
        controller.stopAndTranscribe()
        fakeClockMs += 45L
        advanceUntilIdle()

        val metrics = recordedMetrics
        assertNotNull("Expected DictationPerfMetrics callback", metrics)
        metrics!!
        assertEquals("base-q5", metrics.modelKey)
        assertEquals("Vulkan GPU", metrics.activeBackend)
        assertEquals(0L, metrics.modelLoadMs)
        assertEquals(45L, metrics.stopToFinalMs)
        assertEquals(200L, metrics.totalInferMs) // 110 + 90
        assertEquals(1000L, metrics.audioDurationMs) // 20 * 50ms
        assertEquals(0.20f, metrics.rtf, 0.001f)
        assertEquals(2, metrics.streamedClauseCount)
        assertEquals(185L, metrics.peakRssMb)
    }

    @Test
    fun test4_shortArrayToPcm16LeExactLittleEndianRoundTrip() {
        val original = shortArrayOf(
            Short.MIN_VALUE,
            Short.MAX_VALUE,
            0,
            -1,
            1234,
            -1234,
            42
        )
        val encoded = shortArrayToPcm16Le(original)
        assertEquals(original.size * 2, encoded.size)

        // Spot check exact little-endian bytes for boundary values
        assertEquals(0x00.toByte(), encoded[0])
        assertEquals(0x80.toByte(), encoded[1]) // Short.MIN_VALUE (-32768)
        assertEquals(0xFF.toByte(), encoded[2])
        assertEquals(0x7F.toByte(), encoded[3]) // Short.MAX_VALUE (32767)
        assertEquals(0x00.toByte(), encoded[4])
        assertEquals(0x00.toByte(), encoded[5]) // 0
        assertEquals(0xFF.toByte(), encoded[6])
        assertEquals(0xFF.toByte(), encoded[7]) // -1

        val decoded = pcm16LeToShortArray(encoded)
        assertArrayEquals(original, decoded)

        // Verify partial count slice support
        val partial = shortArrayToPcm16Le(original, count = 3)
        assertEquals(6, partial.size)
        assertArrayEquals(shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE, 0), pcm16LeToShortArray(partial))
    }

    @Suppress("DEPRECATION")
    @Test
    fun test5_engineRuntimeManagerWarmHitGpuSwitchAndTrimMemoryPolicy() = runTest {
        EngineRuntimeManager.engine = engine

        // 1. Cold load with GPU = true
        val firstLoad = EngineRuntimeManager.ensureLoadedMeasured(
            modelPath = "/models/ggml-base-q5_1.bin",
            modelKey = "base-q5",
            useGpu = true
        )
        assertTrue(firstLoad.isSuccess)
        assertFalse(firstLoad.getOrThrow().wasWarm)
        assertEquals(1, engine.initCount)
        assertTrue(EngineRuntimeManager.telemetry.value.isWarm)
        assertTrue(EngineRuntimeManager.telemetry.value.gpuActive)

        // 2. Warm hit with matching path and useGpu = true -> zero reload
        val secondLoad = EngineRuntimeManager.ensureLoadedMeasured(
            modelPath = "/models/ggml-base-q5_1.bin",
            modelKey = "base-q5",
            useGpu = true
        )
        assertTrue(secondLoad.isSuccess)
        assertTrue(secondLoad.getOrThrow().wasWarm)
        assertEquals(0L, secondLoad.getOrThrow().loadMs)
        assertEquals(1, engine.initCount)

        // 3. TRIM_MEMORY_UI_HIDDEN (20) MUST preserve warm engine cache across app switches
        EngineRuntimeManager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, Dispatchers.Unconfined)
        assertTrue("Engine must stay warm on TRIM_MEMORY_UI_HIDDEN", engine.loaded)
        assertTrue(EngineRuntimeManager.telemetry.value.isWarm)
        assertEquals("/models/ggml-base-q5_1.bin", EngineRuntimeManager.loadedModelPath)

        // 4. Changing useGpu flag forces clean reload with new backend
        val gpuToggleLoad = EngineRuntimeManager.ensureLoadedMeasured(
            modelPath = "/models/ggml-base-q5_1.bin",
            modelKey = "base-q5",
            useGpu = false
        )
        assertTrue(gpuToggleLoad.isSuccess)
        assertFalse(gpuToggleLoad.getOrThrow().wasWarm)
        assertFalse(gpuToggleLoad.getOrThrow().gpuActive)
        assertEquals(2, engine.initCount)
        assertFalse(EngineRuntimeManager.telemetry.value.gpuActive)

        // 5. Genuine memory pressure (TRIM_MEMORY_RUNNING_LOW) unloads cleanly
        EngineRuntimeManager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, Dispatchers.Unconfined)
        assertFalse("Engine must unload on TRIM_MEMORY_RUNNING_LOW", engine.loaded)
        assertNull(EngineRuntimeManager.loadedModelPath)
        assertFalse(EngineRuntimeManager.telemetry.value.isWarm)
    }
}
