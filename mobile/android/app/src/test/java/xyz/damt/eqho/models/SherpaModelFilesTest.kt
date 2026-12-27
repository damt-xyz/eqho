package xyz.damt.eqho.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.ModelFileSpec
import java.io.File
import java.nio.file.Files

class SherpaModelFilesTest {

    private val tempDir: File = Files.createTempDirectory("sherpa-files-test-").toFile()
    private val modelDir = File(tempDir, "parakeet-test")

    private fun spec(name: String, content: ByteArray): ModelFileSpec {
        val file = File(modelDir, name)
        file.parentFile.mkdirs()
        file.writeBytes(content)
        return ModelFileSpec(
            filename = name,
            bytes = content.size.toLong(),
            sha256 = SherpaModelFiles.sha256Of(file),
            url = "https://huggingface.co/example/resolve/main/$name"
        )
    }

    @Test
    fun encodeDecodeRoundTrips() {
        val files = listOf(
            ModelFileSpec("encoder.int8.onnx", 131113202L, "aa", "https://huggingface.co/a/encoder"),
            ModelFileSpec("tokens.txt", 9953L, "bb", "https://huggingface.co/a/tokens")
        )
        val decoded = SherpaModelFiles.decode(SherpaModelFiles.encode(files))
        assertNotNull(decoded)
        assertEquals(files, decoded)
    }

    @Test
    fun encodeDecodeRoundTripsOrderedFallbackUrls() {
        val github = "https://github.com/damt-xyz/eqho-models/releases/download/english-flash-v1/encoder.int8.onnx"
        val huggingFace = "https://huggingface.co/example/sherpa-onnx-parakeet/resolve/66a4fa70643dc7ce25c9b38b2f87e1b35ddad33d/encoder.int8.onnx"
        val files = listOf(
            ModelFileSpec("encoder.int8.onnx", 131113202L, "aa", github, fallbackUrls = listOf(huggingFace))
        )
        val decoded = SherpaModelFiles.decode(SherpaModelFiles.encode(files))
        assertNotNull(decoded)
        assertEquals(files, decoded)
        assertEquals(listOf(github, huggingFace), decoded!!.single().orderedUrls)
    }

    @Test
    fun decodeAcceptsLegacyFourFieldLinesWithoutFallback() {
        val decoded = SherpaModelFiles.decode("tokens.txt|9953|bb|https://huggingface.co/a/tokens")
        assertNotNull(decoded)
        assertEquals(
            ModelFileSpec("tokens.txt", 9953L, "bb", "https://huggingface.co/a/tokens"),
            decoded!!.single()
        )
    }

    @Test
    fun decodeRejectsMoreThanFiveFields() {
        assertNull(SherpaModelFiles.decode("name.bin|10|sha|url|extra|toomany"))
    }

    @Test
    fun decodeRejectsMalformedInput() {
        assertNull(SherpaModelFiles.decode(""))
        assertNull(SherpaModelFiles.decode("only-one-field"))
        assertNull(SherpaModelFiles.decode("name|notanumber|sha|url"))
        // path traversal in filenames is rejected
        assertNull(SherpaModelFiles.decode("../evil.bin|10|sha|https://huggingface.co/a"))
    }

    @Test
    fun verificationPassesForGoodFileSet() {
        val files = listOf(
            spec("encoder.bin", "hello parakeet".toByteArray()),
            spec("decoder.bin", "transducer weights".toByteArray())
        )
        assertTrue(SherpaModelFiles.isComplete(modelDir, files))
        assertTrue(SherpaModelFiles.verifyAll(modelDir, files))
    }

    @Test
    fun verificationFailsForWrongHash() {
        val file = File(modelDir, "weights.bin")
        file.parentFile.mkdirs()
        file.writeBytes("good content".toByteArray())
        val wrongHash = "0".repeat(64)
        val files = listOf(
            ModelFileSpec(file.name, file.length(), wrongHash, "https://huggingface.co/a/weights")
        )
        // Size matches, so the fast check passes…
        assertTrue(SherpaModelFiles.isComplete(modelDir, files))
        // …but the full SHA-256 verification catches the corruption.
        assertFalse(SherpaModelFiles.verifyAll(modelDir, files))
    }

    @Test
    fun verificationFailsForMissingFile() {
        val present = spec("present.bin", "present".toByteArray())
        val missing = ModelFileSpec(
            "absent.int8.onnx",
            42L,
            "cc",
            "https://huggingface.co/a/absent"
        )
        val files = listOf(present, missing)
        assertFalse(SherpaModelFiles.isComplete(modelDir, files))
        assertFalse(SherpaModelFiles.verifyAll(modelDir, files))
    }

    @Test
    fun installedBytesSkipsPartFiles() {
        val done = spec("done.bin", "done".toByteArray())
        File(modelDir, "partial.bin.part").writeBytes(ByteArray(2048))
        assertEquals(done.bytes, SherpaModelFiles.installedBytes(modelDir))
    }

    @Test
    fun deletePartialFilesKeepsVerifiedFiles() {
        val done = spec("keepme.bin", "keepme".toByteArray())
        val part = File(modelDir, "keepme.bin.part")
        part.writeBytes(ByteArray(64))
        SherpaModelFiles.deletePartialFiles(modelDir)
        assertFalse(part.exists())
        assertTrue(File(modelDir, done.filename).isFile)
    }

    @Test
    fun verifiedMarkerRoundTrips() {
        val files = listOf(spec("marker-a.bin", "aaa".toByteArray()))
        assertFalse(SherpaModelFiles.isVerified(modelDir))
        assertTrue(SherpaModelFiles.markVerified(modelDir))
        assertTrue(SherpaModelFiles.isVerified(modelDir))
        SherpaModelFiles.clearVerified(modelDir)
        assertFalse(SherpaModelFiles.isVerified(modelDir))
        // Marker bytes never count as installed model bytes
        SherpaModelFiles.markVerified(modelDir)
        assertEquals(files.sumOf { it.bytes }, SherpaModelFiles.installedBytes(modelDir))
    }

    @Test
    fun verifiedCompletedFilesHashesSameSizeFilesAndDeletesMismatches() {
        // A good, verified file: kept and reported as completed.
        val good = spec("good.bin", "good bytes".toByteArray())
        // A same-size file with a wrong hash: corrupt, must be deleted and excluded.
        val corrupt = File(modelDir, "corrupt.bin")
        corrupt.writeBytes(ByteArray(32) { 0x5A.toByte() })
        val corruptSpec = ModelFileSpec(
            filename = "corrupt.bin",
            bytes = 32L,
            sha256 = "1".repeat(64),
            url = "https://huggingface.co/a/corrupt"
        )
        // A marker from an earlier verification run must be cleared when corruption is found.
        SherpaModelFiles.markVerified(modelDir)

        val completed = SherpaModelFiles.verifiedCompletedFiles(modelDir, listOf(good, corruptSpec))

        assertEquals(setOf(good), completed)
        assertFalse("Corrupt same-size file must be deleted", corrupt.exists())
        assertFalse("Stale marker must be cleared", SherpaModelFiles.isVerified(modelDir))
        assertTrue(File(modelDir, good.filename).isFile)
    }

    @Test
    fun verifiedCompletedFilesKeepsVerifiedMarkerWhenWholeSetIsIntact() {
        val a = spec("a.bin", "aaa".toByteArray())
        val b = spec("b.bin", "bbb".toByteArray())
        SherpaModelFiles.markVerified(modelDir)
        val completed = SherpaModelFiles.verifiedCompletedFiles(modelDir, listOf(a, b))
        assertEquals(setOf(a, b), completed)
        assertTrue(SherpaModelFiles.isVerified(modelDir))
    }
}
