package xyz.damt.eqho.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class RoutingEqhoEngineTest {

    /** Records Whisper-side calls; behaves like FallbackEqhoEngine otherwise. */
    private class RecordingWhisperEngine(
        private val base: FallbackEqhoEngine = FallbackEqhoEngine()
    ) : EqhoNativeEngine by base {
        var initEngineCalls = 0
        var unloadCalls = 0
        var transcribeCalls = 0

        override fun initEngine(modelPath: String, threads: Int, useGpu: Boolean): Boolean {
            initEngineCalls++
            return base.initEngine(modelPath, threads, useGpu)
        }

        override fun initEngineEx(
            modelPath: String,
            threads: Int,
            useGpu: Boolean
        ): Result<EngineBackendInfo> {
            initEngineCalls++
            return base.initEngineEx(modelPath, threads, useGpu)
        }

        override fun unloadEngine() {
            if (base.isEngineLoaded()) unloadCalls++
            base.unloadEngine()
        }

        override fun transcribePcm16Le(
            pcm16Le: ByteArray,
            language: String,
            initialPrompt: String,
            removeFillers: Boolean,
            voiceCommands: Boolean
        ): Result<TranscriptResult> {
            transcribeCalls++
            return base.transcribePcm16Le(pcm16Le, language, initialPrompt, removeFillers, voiceCommands)
        }
    }

    private fun tempFile(name: String): File {
        val dir = Files.createTempDirectory("routing-test-").toFile()
        return File(dir, name).apply { writeBytes(ByteArray(64)) }
    }

    /** A model directory whose files exist (empty) so sherpa config building is reached. */
    private fun sherpaModelDir(key: String, complete: Boolean = true, verified: Boolean = true): File {
        val dir = Files.createTempDirectory("onnx-root-").toFile()
        val modelDir = File(dir, key)
        modelDir.mkdirs()
        if (complete) {
            SherpaOnnxCatalog.filesForKey(key)!!.forEach { spec ->
                File(modelDir, spec.filename).writeBytes(ByteArray(16))
            }
        }
        if (verified) {
            xyz.damt.eqho.models.SherpaModelFiles.markVerified(modelDir)
        }
        return modelDir
    }

    @Test
    fun ggmlFilePathRoutesToWhisperEngine() {
        val whisper = RecordingWhisperEngine()
        val router = RoutingEqhoEngine(whisper)
        val modelFile = tempFile("ggml-small-q5_1.bin")

        val initResult = router.initEngineEx(modelPath = modelFile.absolutePath, threads = 0, useGpu = false)

        assertTrue(initResult.isSuccess)
        assertEquals(1, whisper.initEngineCalls)
        assertTrue(router.isEngineLoaded())
        // Transcription goes through the Whisper path
        val result = router.transcribePcm16Le("mock".toByteArray(Charsets.UTF_16LE), "en")
        assertTrue(result.isSuccess)
        assertEquals(1, whisper.transcribeCalls)
        // Engine info comes from Whisper
        assertEquals("0.1.0-jvm-mock", router.getEngineInfo()!!.version)
    }

    @Test
    fun modelDirectoryRoutesToSherpaEngineAndFailsGracefullyWithoutNativeLib() {
        val whisper = RecordingWhisperEngine()
        val router = RoutingEqhoEngine(whisper)
        val modelDir = sherpaModelDir(SherpaOnnxCatalog.PARAKEET_110M_EN)

        // No libsherpa-onnx-jni.so on the JVM: the load must fail like a Whisper load
        // failure (Result.failure), never crash the app.
        val initResult = router.initEngineEx(modelPath = modelDir.absolutePath, threads = 0, useGpu = false)

        assertTrue(initResult.isFailure)
        assertTrue(
            initResult.exceptionOrNull()?.message!!.contains("sherpa-onnx") ||
                initResult.exceptionOrNull()?.message!!.contains("sherpa engine")
        )
        assertFalse(router.isEngineLoaded())
        // Whisper engine was never touched
        assertEquals(0, whisper.initEngineCalls)
        // Unload is safe after a sherpa failure
        router.unloadEngine()
        assertFalse(router.isEngineLoaded())
    }

    @Test
    fun incompleteSherpaModelDirectoryFailsWithMissingFileName() {
        val router = RoutingEqhoEngine(FallbackEqhoEngine())
        val modelDir = sherpaModelDir(SherpaOnnxCatalog.PARAKEET_110M_EN, complete = false)

        val initResult = router.initEngineEx(modelPath = modelDir.absolutePath, threads = 0, useGpu = false)

        assertTrue(initResult.isFailure)
        assertTrue(initResult.exceptionOrNull()?.message!!.contains("incomplete"))
    }

    @Test
    fun unverifiedSherpaModelDirectoryIsRejectedBeforeTheRecognizerLoads() {
        val router = RoutingEqhoEngine(FallbackEqhoEngine())
        val modelDir = sherpaModelDir(SherpaOnnxCatalog.PARAKEET_110M_EN, verified = false)

        val initResult = router.initEngineEx(modelPath = modelDir.absolutePath, threads = 0, useGpu = false)

        assertTrue(initResult.isFailure)
        val message = initResult.exceptionOrNull()?.message.orEmpty()
        assertTrue(message.contains("not verified"))
        assertTrue(message.contains(xyz.damt.eqho.models.SherpaModelFiles.VERIFIED_MARKER))
        assertFalse(router.isEngineLoaded())
    }

    @Test
    fun missingSherpaModelFolderFailsWithSherpaErrorNotAWhisperError() {
        val whisper = RecordingWhisperEngine()
        val router = RoutingEqhoEngine(whisper)
        // The model folder was deleted while the model was still selected: the path is gone
        // but the directory name is a sherpa model key.
        val dir = File(Files.createTempDirectory("onnx-root-").toFile(), SherpaOnnxCatalog.PARAKEET_TDT_V3)

        val initResult = router.initEngineEx(modelPath = dir.absolutePath, threads = 0, useGpu = false)

        assertTrue(initResult.isFailure)
        val message = initResult.exceptionOrNull()?.message.orEmpty()
        assertTrue(message.contains("directory missing"))
        // Never fell through to the Whisper engine
        assertEquals(0, whisper.initEngineCalls)
        assertFalse(router.isEngineLoaded())
    }

    @Test
    fun unknownDirectoryNameFailsLikeAWhisperLoadFailure() {
        val router = RoutingEqhoEngine(FallbackEqhoEngine())
        val dir = Files.createTempDirectory("not-a-model-").toFile()

        val initResult = router.initEngine(modelPath = dir.absolutePath, threads = 4, useGpu = false)

        assertFalse(initResult)
        assertFalse(router.isEngineLoaded())
    }

    @Test
    fun whisperTranscribeAfterSherpaFailureStillWorks() {
        val whisper = RecordingWhisperEngine()
        val router = RoutingEqhoEngine(whisper)

        // Failed sherpa load
        val sherpaDir = sherpaModelDir(SherpaOnnxCatalog.PARAKEET_TDT_V2)
        assertTrue(router.initEngineEx(sherpaDir.absolutePath, 0, false).isFailure)
        assertFalse(router.isEngineLoaded())

        // Fall back to Whisper: loads and transcribes normally
        val modelFile = tempFile("ggml-small-q5_1.bin")
        assertTrue(router.initEngineEx(modelFile.absolutePath, 0, false).isSuccess)
        assertTrue(router.isEngineLoaded())
        assertEquals(1, whisper.initEngineCalls)
        assertTrue(router.transcribePcm16Le(ByteArray(0), "de").isSuccess)
    }

    /** Like the native Whisper engine: one lock is held for the whole load, and by the loaded check. */
    private class LockingWhisperEngine(
        private val base: FallbackEqhoEngine = FallbackEqhoEngine()
    ) : EqhoNativeEngine by base {
        val loadStarted = CountDownLatch(1)
        val finishLoad = CountDownLatch(1)

        @Synchronized
        override fun initEngine(modelPath: String, threads: Int, useGpu: Boolean): Boolean {
            loadStarted.countDown()
            finishLoad.await(10, TimeUnit.SECONDS)
            return base.initEngine(modelPath, threads, useGpu)
        }

        @Synchronized
        override fun isEngineLoaded(): Boolean = base.isEngineLoaded()
    }

    /** The mic tap asks this on the main thread, so waiting for a load freezes the app. */
    @Test(timeout = 5_000)
    fun loadedCheckNeverWaitsForAWhisperLoad() {
        val whisper = LockingWhisperEngine()
        val router = RoutingEqhoEngine(whisper)
        val modelPath = tempFile("ggml-small-q5_1.bin").absolutePath
        val loader = thread { router.initEngine(modelPath, 0, false) }
        assertTrue(whisper.loadStarted.await(2, TimeUnit.SECONDS))

        assertFalse(router.isEngineLoaded())

        whisper.finishLoad.countDown()
        loader.join()
        assertTrue(router.isEngineLoaded())
        router.unloadEngine()
        assertFalse(router.isEngineLoaded())
    }

    @Test(timeout = 5_000)
    fun loadedCheckNeverWaitsForTheSherpaLock() {
        val sherpa = SherpaEqhoEngine(FallbackEqhoEngine())
        val lockHeld = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            sherpa.withNativeLock {
                lockHeld.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        assertTrue(lockHeld.await(2, TimeUnit.SECONDS))

        assertFalse(sherpa.isLoaded())

        release.countDown()
        holder.join()
    }

    @Test
    fun isSherpaModelPathDetectsDirectoriesOnly() {
        val file = tempFile("ggml-base.bin")
        assertFalse(RoutingEqhoEngine.isSherpaModelPath(file.absolutePath))
        val dir = sherpaModelDir(SherpaOnnxCatalog.PARAKEET_TDT_V3)
        assertTrue(RoutingEqhoEngine.isSherpaModelPath(dir.absolutePath))
        assertFalse(RoutingEqhoEngine.isSherpaModelPath(""))
    }

    @Test
    fun unloadedRouterKeepsFallbackTranscriptionRoute() {
        val whisper = RecordingWhisperEngine()
        val router = RoutingEqhoEngine(whisper)
        // Before any load, transcribe delegates to the (unloaded) whisper engine
        val result = router.transcribePcm16Le(ByteArray(0), "en")
        assertTrue(result.isFailure)
        assertEquals(1, whisper.transcribeCalls)
    }
}
