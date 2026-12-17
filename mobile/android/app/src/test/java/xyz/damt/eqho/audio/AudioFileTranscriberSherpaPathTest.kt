package xyz.damt.eqho.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.models.SherpaModelFiles
import java.io.File
import java.io.RandomAccessFile

/**
 * EQ-F6 regression: the Audio tab refused every sherpa-onnx model with
 * "Download a local speech model in the Models tab first." because the gate
 * tested `File(modelPath).isFile` while sherpa models resolve to a DIRECTORY.
 *
 * JVM unit tests cannot construct an android Uri (abstract class, stubbed
 * android.jar), so this pins the transcriber's model gate — the exact check
 * [AudioFileTranscriber.transcribeUri] evaluates before decoding — against
 * real on-disk model paths.
 */
class AudioFileTranscriberSherpaPathTest {

    private val tmpRoot =
        File(System.getProperty("java.io.tmpdir"), "eqho_aft_sherpa_${System.nanoTime()}")

    @Test
    fun verifiedSherpaDirectoryIsAccepted() {
        val dir = buildSherpaDir(verified = true, label = "accepted")
        assertNull(AudioFileTranscriber.modelGateError(dir.absolutePath))
    }

    @Test
    fun unverifiedSherpaDirectoryIsRejected() {
        // Every file present with the exact size, but no `.verified` marker
        // (download interrupted between last file and marker write).
        val dir = buildSherpaDir(verified = false, label = "unverified")
        assertEquals(
            "Download a local speech model in the Models tab first.",
            AudioFileTranscriber.modelGateError(dir.absolutePath)
        )
    }

    @Test
    fun missingWhisperFileIsStillRejected() {
        val missing = File(tmpRoot, "models/whispercpp/ggml-small-q5_1.bin")
        assertEquals(
            "Download a local speech model in the Models tab first.",
            AudioFileTranscriber.modelGateError(missing.absolutePath)
        )
    }

    /** Sparse files with the exact catalog sizes under a dir named after a real sherpa key. */
    private fun buildSherpaDir(verified: Boolean, label: String): File {
        val key = SherpaOnnxCatalog.PARAKEET_110M_EN
        val files = requireNotNull(SherpaOnnxCatalog.filesForKey(key)) { key }
        val dir = File(tmpRoot, "onnx/$label/$key").apply { mkdirs() }
        for (spec in files) {
            RandomAccessFile(File(dir, spec.filename), "rw").use { it.setLength(spec.bytes) }
        }
        if (verified) {
            File(dir, SherpaModelFiles.VERIFIED_MARKER).writeText("verified\n")
        }
        return dir
    }
}
