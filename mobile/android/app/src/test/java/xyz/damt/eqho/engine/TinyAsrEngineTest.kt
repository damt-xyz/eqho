package xyz.damt.eqho.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.damt.eqho.audio.shortArrayToPcm16Le
import xyz.damt.eqho.models.SherpaModelFiles
import java.io.File
import java.io.RandomAccessFile

class TinyAsrEngineTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class FakeNative : TinyAsrNative {
        var loadedDir: String? = null
        val heardIn = mutableListOf<String>()
        var fails = false

        override fun load(packDir: String, threads: Int) {
            if (fails) throw UnsatisfiedLinkError("no library")
            loadedDir = packDir
        }

        override fun unload() {
            loadedDir = null
        }

        override fun transcribe(pcm16Le: ByteArray, language: String): List<String> {
            heardIn += language
            return if (language == "zh") listOf("你好。", "你好吗？") else listOf("Dobar dan.", "Kako ste?")
        }
    }

    private val native = FakeNative()
    private val engine = RoutingEqhoEngine(FallbackEqhoEngine(), native)
    private val speech = ShortArray(16_000) { if (it % 40 < 20) 8_000 else -8_000 }

    /** A folder with files of the right size; their content is only checked by the download. */
    private fun pack(language: String, verified: Boolean = true): File {
        val key = requireNotNull(TinyAsrCatalog.packForLanguage(language)).key
        val dir = File(folder.root, key).apply { mkdirs() }
        for (file in requireNotNull(FolderModels.filesForKey(key))) {
            RandomAccessFile(File(dir, file.filename), "rw").use { it.setLength(file.bytes) }
        }
        if (verified) SherpaModelFiles.markVerified(dir)
        return dir
    }

    @Test
    fun aPackLoadsTranscribesAndUnloads() {
        val dir = pack("hr")
        val info = engine.initEngineEx(dir.path, 4, false).getOrThrow()
        assertEquals(TinyAsrEngine.BACKEND_LABEL, info.activeBackend)
        assertTrue(engine.isEngineLoaded())
        assertEquals("Dobar dan. Kako ste?", engine.transcribePcm16(speech, "hr").getOrThrow().text)
        assertEquals("Dobar dan. Kako ste?", engine.transcribePcm16Le(shortArrayToPcm16Le(speech), "bg").getOrThrow().text)
        assertEquals(listOf("hr", "bg"), native.heardIn)
        engine.unloadEngine()
        assertFalse(engine.isEngineLoaded())
        assertEquals(null, native.loadedDir)
    }

    @Test
    fun silenceNeverReachesTheModel() {
        engine.initEngine(pack("hr").path)
        assertEquals("", engine.transcribePcm16(ShortArray(16_000), "hr").getOrThrow().text)
        assertEquals("", engine.transcribePcm16(ShortArray(0), "hr").getOrThrow().text)
        assertTrue(native.heardIn.isEmpty())
    }

    /** Quiet voice notes used to end as "No speech detected" before any model heard them. */
    @Test
    fun quietSpeechReachesTheModel() {
        engine.initEngine(pack("hr").path)
        val quiet = ShortArray(16_000) { if (it % 40 < 20) 30 else -30 } // RMS 0.0009
        assertEquals("Dobar dan. Kako ste?", engine.transcribePcm16(quiet, "hr").getOrThrow().text)
    }

    @Test
    fun aBrokenOrMissingPackIsAnErrorAndNotACrash() {
        assertTrue(engine.initEngineEx(pack("cs", verified = false).path, 4, false).isFailure)
        assertTrue(engine.initEngineEx(File(folder.root, "gone/tinyasr-ko").path, 4, false).isFailure)
        native.fails = true
        assertTrue(engine.initEngineEx(pack("fi").path, 4, false).isFailure)
        assertFalse(engine.isEngineLoaded())
        assertTrue(engine.transcribePcm16(speech, "fi").isFailure || engine.transcribePcm16(speech, "fi").getOrThrow().text.isEmpty())
    }

    @Test
    fun anotherModelTakesThePlaceOfThePack() {
        engine.initEngine(pack("hr").path)
        engine.initEngineEx(File(folder.root, "parakeet-tdt-v3").path, 4, false)
        assertEquals(null, native.loadedDir)
    }

    @Test
    fun chineseSentencesHaveNoSpaceBetweenThem() {
        engine.initEngine(pack("zh").path)
        assertEquals("你好。你好吗？", engine.transcribePcm16(speech, "zh").getOrThrow().text)
    }
}
