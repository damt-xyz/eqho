package xyz.damt.eqho.ime

import android.content.ComponentCallbacks2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.damt.eqho.engine.EngineBackendInfo
import xyz.damt.eqho.engine.EqhoNativeEngine
import xyz.damt.eqho.engine.FallbackEqhoEngine

/** Memory rules of the shared engine: free it when nobody dictates, never while somebody does. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineRuntimeManagerTest {

    private class CountingEngine : EqhoNativeEngine by FallbackEqhoEngine() {
        var loaded = false
        val loadedPaths = mutableListOf<String>()

        override fun initEngineEx(
            modelPath: String,
            threads: Int,
            useGpu: Boolean
        ): Result<EngineBackendInfo> {
            loaded = true
            loadedPaths += modelPath
            return Result.success(EngineBackendInfo("mock", "CPU (Mock)", "", false, 1L, 0L))
        }

        override fun isEngineLoaded(): Boolean = loaded

        override fun unloadEngine() {
            loaded = false
        }
    }

    private lateinit var engine: CountingEngine

    @Before
    fun setUp() {
        releaseGate()
        engine = CountingEngine()
        EngineRuntimeManager.engine = engine
        EngineRuntimeManager.unloadNow()
    }

    @After
    fun tearDown() {
        releaseGate()
        EngineRuntimeManager.unloadNow()
        EngineRuntimeManager.idleTimerDispatcher = Dispatchers.Default
        EngineRuntimeManager.scheduleIdleUnload(idleMinutes = 5)
    }

    private fun releaseGate() {
        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        DictationSessionGate.release(DictationSessionGate.Owner.OVERLAY)
    }

    /**
     * runTest plays out all pending virtual time when the body ends. A held gate would keep the
     * idle countdown repeating forever there, so always let go of the engine first.
     */
    private fun managerTest(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            releaseGate()
            EngineRuntimeManager.unloadNow()
        }
    }

    private fun TestScope.useVirtualTime(idleMinutes: Int): TestDispatcher {
        val dispatcher = StandardTestDispatcher(testScheduler)
        EngineRuntimeManager.idleTimerDispatcher = dispatcher
        EngineRuntimeManager.scheduleIdleUnload(idleMinutes)
        return dispatcher
    }

    private fun TestScope.advanceMinutes(minutes: Int) {
        advanceTimeBy(minutes * 60_000L)
        runCurrent()
    }

    @Test
    fun modelWarmedButNeverUsedIsFreed() = managerTest {
        val dispatcher = useVirtualTime(idleMinutes = 3)
        EngineRuntimeManager.launchPrewarm(MODEL_A, "a", useGpu = false, dispatcher = dispatcher)
        runCurrent()
        assertTrue(engine.loaded)

        advanceMinutes(2)
        assertTrue("Still inside the idle time", engine.loaded)
        advanceMinutes(1)
        assertFalse("A warmed model nobody used must be freed", engine.loaded)
        assertNull(EngineRuntimeManager.loadedModelPath)
    }

    @Test
    fun repeatedPrewarmRestartsTheCountdownWithoutLoadingAgain() = managerTest {
        val dispatcher = useVirtualTime(idleMinutes = 3)
        EngineRuntimeManager.launchPrewarm(MODEL_A, "a", useGpu = false, dispatcher = dispatcher)
        advanceMinutes(2)
        EngineRuntimeManager.launchPrewarm(MODEL_A, "a", useGpu = false, dispatcher = dispatcher)
        advanceMinutes(2)

        assertTrue(engine.loaded)
        assertEquals(listOf(MODEL_A), engine.loadedPaths)
    }

    @Test
    fun idleUnloadWaitsForARunningDictation() = managerTest {
        useVirtualTime(idleMinutes = 1)
        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.IME))
        EngineRuntimeManager.ensureLoaded(MODEL_A)

        advanceMinutes(10)
        assertTrue("A long dictation must keep its model", engine.loaded)

        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        advanceMinutes(1)
        assertFalse(engine.loaded)
    }

    private suspend fun filePiece(text: String): String? = EngineRuntimeManager.withFileModel(
        modelPath = MODEL_A,
        modelKey = "a",
        languageCode = "lv",
        useGpu = false
    ) { Result.success("$text with ${engine.loadedPaths.last()}") }.getOrNull()

    @Test
    fun audioFileGetsItsOwnModelBackAfterADictationWithAnother() = managerTest {
        assertEquals("one with $MODEL_A", filePiece("one"))
        assertEquals("two with $MODEL_A", filePiece("two"))
        assertEquals("Loaded once for both pieces", listOf(MODEL_A), engine.loadedPaths)

        EngineRuntimeManager.ensureLoaded(MODEL_B)
        assertEquals("three with $MODEL_A", filePiece("three"))
    }

    @Test
    fun audioFileWaitsWhileSomebodyDictates() = managerTest {
        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.OVERLAY))
        EngineRuntimeManager.ensureLoaded(MODEL_B)
        var text: String? = null
        val piece = launch { text = filePiece("one") }
        advanceTimeBy(60_000L)
        assertNull("The dictation keeps its model", text)
        assertEquals(listOf(MODEL_B), engine.loadedPaths)

        DictationSessionGate.release(DictationSessionGate.Owner.OVERLAY)
        piece.join()
        assertEquals("one with $MODEL_A", text)
    }

    @Test
    fun audioFileTriesAPieceAgainWhenADictationTookTheModel() = managerTest {
        var tries = 0
        val piece = async {
            EngineRuntimeManager.withFileModel(MODEL_A, "a", "lv", useGpu = false) {
                tries++
                if (tries == 1) {
                    DictationSessionGate.tryAcquire(DictationSessionGate.Owner.IME)
                    Result.failure(IllegalStateException("No model"))
                } else {
                    Result.success("done")
                }
            }
        }
        advanceTimeBy(1_000L)
        assertEquals(1, tries)
        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        assertEquals("done", piece.await().getOrNull())
    }

    @Test
    fun idleUnloadWaitsForAnAudioFile() = managerTest {
        useVirtualTime(idleMinutes = 1)
        EngineRuntimeManager.beginUse()
        try {
            EngineRuntimeManager.ensureLoaded(MODEL_A)
            advanceMinutes(10)
            assertTrue("A long audio file must keep its model", engine.loaded)
        } finally {
            EngineRuntimeManager.endUse()
        }
        advanceMinutes(1)
        assertFalse(engine.loaded)
    }

    @Suppress("DEPRECATION")
    @Test
    fun lowMemoryNeverInterruptsADictation() = managerTest {
        EngineRuntimeManager.ensureLoaded(MODEL_A)
        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.IME))

        EngineRuntimeManager.onTrimMemory(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            Dispatchers.Unconfined
        )
        assertTrue(engine.loaded)

        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        EngineRuntimeManager.onTrimMemory(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            Dispatchers.Unconfined
        )
        assertFalse(engine.loaded)
    }

    @Test
    fun prewarmForAnotherModelReplacesTheOneStillWaiting() = managerTest {
        val dispatcher = useVirtualTime(idleMinutes = 5)
        EngineRuntimeManager.launchPrewarm(MODEL_A, "a", useGpu = false, dispatcher = dispatcher)
        EngineRuntimeManager.launchPrewarm(MODEL_B, "b", useGpu = false, dispatcher = dispatcher)
        runCurrent()

        assertEquals("Only the model asked for last is loaded", listOf(MODEL_B), engine.loadedPaths)
        assertEquals(MODEL_B, EngineRuntimeManager.loadedModelPath)
    }

    @Test
    fun prewarmNeverSwapsTheModelUnderARunningDictation() = managerTest {
        val dispatcher = useVirtualTime(idleMinutes = 5)
        EngineRuntimeManager.ensureLoaded(MODEL_A)
        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.OVERLAY))

        EngineRuntimeManager.launchPrewarm(MODEL_B, "b", useGpu = false, dispatcher = dispatcher)
        runCurrent()

        assertEquals(MODEL_A, EngineRuntimeManager.loadedModelPath)
    }

    private companion object {
        const val MODEL_A = "/models/a"
        const val MODEL_B = "/models/b"
    }
}
