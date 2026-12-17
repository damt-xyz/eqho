package xyz.damt.eqho.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import java.io.File
import java.io.RandomAccessFile

class UsableModelPathTest {

    private val tmpRoot = File(System.getProperty("java.io.tmpdir"), "eqho_usable_path_${System.nanoTime()}")

    @Test
    fun whisperModelFileThatExistsIsUsable() {
        val ggml = File(tmpRoot, "models/whispercpp").apply { mkdirs() }
            .let { File(it, "small-q5_1.bin") }
        ggml.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(UsableModelPath.isUsable(ggml.absolutePath))
    }

    @Test
    fun missingWhisperFileIsNotUsable() {
        assertFalse(UsableModelPath.isUsable(File(tmpRoot, "models/whispercpp/missing-q5_1.bin").absolutePath))
    }

    @Test
    fun completeVerifiedSherpaDirectoryIsUsable() {
        val dir = buildSherpaDir(verified = true, label = "good")
        assertTrue(UsableModelPath.isUsable(dir.absolutePath))
    }

    @Test
    fun unverifiedSherpaDirectoryIsNotUsable() {
        // Every file present with the exact size, but no `.verified` marker
        // (download interrupted between last file and marker write).
        val dir = buildSherpaDir(verified = false, label = "unverified")
        assertFalse(UsableModelPath.isUsable(dir.absolutePath))
    }

    @Test
    fun incompleteSherpaDirectoryIsNotUsable() {
        // Marker present but one file of the set is missing (deleted after install).
        val dir = buildSherpaDir(verified = true, label = "incomplete")
        assertTrue(File(dir, "tokens.txt").delete())
        assertFalse(UsableModelPath.isUsable(dir.absolutePath))
    }

    @Test
    fun directoryThatIsNotASherpaModelIsNotUsable() {
        val dir = File(tmpRoot, "not-a-model").apply { mkdirs() }
        dir.resolve("whatever.onnx").writeBytes(byteArrayOf(1))
        assertFalse(UsableModelPath.isUsable(dir.absolutePath))
    }

    @Test
    fun blankPathIsNotUsable() {
        assertFalse(UsableModelPath.isUsable(""))
        assertFalse(UsableModelPath.isUsable("   "))
    }

    @Test
    fun ruleMatchesDownloadManagerInstalledRule() {
        // The helper must accept exactly what ModelDownloadManager.isModelInstalled
        // accepts for a sherpa model: complete file set + `.verified` marker.
        val specs = SherpaOnnxCatalog.filesForKey(SherpaOnnxCatalog.PARAKEET_110M_EN)
        assertEquals(4, specs?.size)
        val good = buildSherpaDir(verified = true, label = "rule-good")
        val bad = buildSherpaDir(verified = false, label = "rule-bad")
        assertTrue(UsableModelPath.isUsable(good.absolutePath))
        assertFalse(UsableModelPath.isUsable(bad.absolutePath))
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
