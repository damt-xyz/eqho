package xyz.damt.eqho.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RetiredDownloadsTest {
    @Test fun onlyCompletedRetiredFilesAreOfferedAndRemovalIsBounded() {
        val root = Files.createTempDirectory("retired-test").toFile()
        try {
            val whisper = File(root, "whispercpp").apply { mkdirs() }
            File(whisper, "ggml-active.bin").writeText("active")
            File(whisper, "ggml-old.bin").writeText("retired")
            File(whisper, "ggml-pending.bin.part").writeText("partial")
            val verified = File(root, "onnx/old").apply { mkdirs() }
            File(verified, ".verified").writeText("yes")
            File(verified, "weights.onnx").writeText("weights")
            File(root, "onnx/partial").mkdirs()
            val files = retiredDownloads(root, setOf("ggml-active.bin"), emptySet())
            assertEquals(2, files.size)
            assertTrue(files.all { it.bytes > 0 })
            val old = files.first { it.file.isFile }
            assertTrue(removeRetiredDownload(root, old, setOf("ggml-active.bin"), emptySet()))
            assertTrue(File(whisper, "ggml-active.bin").exists())
            assertFalse(removeRetiredDownload(root, RetiredDownload(requireNotNull(root.parentFile), 0), emptySet(), emptySet()))
        } finally { root.deleteRecursively() }
    }
    @Test fun symlinksAreNeverOffered() {
        val root = Files.createTempDirectory("retired-links").toFile()
        val target = Files.createTempFile("retired-outside", ".bin").toFile().apply { writeText("outside") }
        try {
            val whisper = File(root, "whispercpp").apply { mkdirs() }
            Files.createSymbolicLink(File(whisper, "ggml-link.bin").toPath(), target.toPath())
            assertTrue(retiredDownloads(root, emptySet(), emptySet()).isEmpty())
        } finally { root.deleteRecursively(); target.delete() }
    }
}
