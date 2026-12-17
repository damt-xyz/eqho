package xyz.damt.eqho.ime

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.audio.EqhoAudioCapture
import xyz.damt.eqho.engine.FallbackEqhoEngine
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.models.SherpaModelFiles
import java.io.File
import java.io.RandomAccessFile

/**
 * EQ-F6 regression: a selected sherpa-onnx model resolves to a DIRECTORY, not a
 * file. The controller's default model-path predicate must accept a complete,
 * verified sherpa model directory instead of reporting MODEL_MISSING.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DictationSessionControllerSherpaPathTest {

    private class RecordingAudioCapture : EqhoAudioCapture {
        var startCalled = false
        private var recording = false

        override val isRecording: Boolean get() = recording

        override fun start(onChunk: (ShortArray) -> Unit, onError: (String) -> Unit): Boolean {
            startCalled = true
            recording = true
            return true
        }

        override fun stop(): ShortArray {
            recording = false
            return shortArrayOf()
        }

        override fun cancel() {
            recording = false
        }
    }

    private class NullTextSink : DictationTextSink {
        override fun commitText(text: String): Boolean = true
        override fun deleteLastCommitted(charCount: Int): Boolean = true
        override fun copyToClipboard(text: String): Boolean = true
        override fun textBeforeCursor(): String = ""
    }

    private val tmpRoot =
        File(System.getProperty("java.io.tmpdir"), "eqho_dict_sherpa_${System.nanoTime()}")

    /** Sparse files with the exact catalog sizes under a dir named after a real sherpa key. */
    private fun buildSherpaDir(verified: Boolean): File {
        val key = SherpaOnnxCatalog.PARAKEET_110M_EN
        val files = requireNotNull(SherpaOnnxCatalog.filesForKey(key)) { key }
        val dir = File(tmpRoot, "onnx/$key").apply { mkdirs() }
        for (spec in files) {
            RandomAccessFile(File(dir, spec.filename), "rw").use { it.setLength(spec.bytes) }
        }
        if (verified) {
            File(dir, SherpaModelFiles.VERIFIED_MARKER).writeText("verified\n")
        }
        return dir
    }

    @Test
    fun verifiedSherpaDirectoryPassesDefaultModelGateAndStartsListening() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val capture = RecordingAudioCapture()
        val controller = DictationSessionController(
            audioCapture = capture,
            engine = FallbackEqhoEngine(),
            textSink = NullTextSink(),
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoadedMeasured = { _, _, _ ->
                Result.success(EngineLoadOutcome(wasWarm = false, loadMs = 1L, activeBackend = "CPU (Test)", gpuActive = false))
            }
            // modelFileExists intentionally NOT injected: exercise the production default
        )

        val sherpaDir = buildSherpaDir(verified = true)
        controller.startListening(
            modelPath = sherpaDir.absolutePath,
            modelKey = SherpaOnnxCatalog.PARAKEET_110M_EN,
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()

        val state = controller.uiState.value
        assertTrue(
            "Sherpa model dir should start listening, got $state",
            state is DictationUiState.Listening
        )
        assertTrue(capture.startCalled)

        controller.cancelListening()
    }

    @Test
    fun unverifiedSherpaDirectoryStillReportsModelMissing() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val capture = RecordingAudioCapture()
        val controller = DictationSessionController(
            audioCapture = capture,
            engine = FallbackEqhoEngine(),
            textSink = NullTextSink(),
            coroutineScope = this,
            dispatcher = testDispatcher,
            ensureModelLoadedMeasured = { _, _, _ ->
                Result.success(EngineLoadOutcome(wasWarm = false, loadMs = 1L, activeBackend = "CPU (Test)", gpuActive = false))
            }
        )

        val partialDir = buildSherpaDir(verified = false)
        controller.startListening(
            modelPath = partialDir.absolutePath,
            modelKey = SherpaOnnxCatalog.PARAKEET_110M_EN,
            languageCode = "en",
            hasMicPermission = true
        )
        advanceUntilIdle()

        assertEquals(
            DictationUiState.NeedsSetup(SetupRequirement.MODEL_MISSING),
            controller.uiState.value
        )
        assertEquals(false, capture.startCalled)
    }
}
