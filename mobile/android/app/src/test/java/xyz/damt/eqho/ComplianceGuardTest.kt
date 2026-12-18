package xyz.damt.eqho

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.FallbackEqhoEngine
import java.io.File

class ComplianceGuardTest {

    @Test
    fun manifestContainsZeroAdsAndOnlyRequiredPermissions() {
        // Resolve AndroidManifest.xml relative to module root or working directory
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
            File("mobile/android/app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.exists() }

        assertTrue("AndroidManifest.xml must exist", manifestFile != null && manifestFile.exists())
        val content = manifestFile!!.readText()
        val lower = content.lowercase()

        assertFalse("Manifest must NOT declare AdMob / ads permissions", lower.contains("ad_id") || lower.contains("gms.ads"))
        assertTrue("Manifest must declare INTERNET permission", content.contains("android.permission.INTERNET"))
        assertTrue("Manifest must declare RECORD_AUDIO permission", content.contains("android.permission.RECORD_AUDIO"))
    }

    @Test
    fun fallbackEngineFunctionsCleanly() {
        val engine = FallbackEqhoEngine()
        assertEquals("0.1.0-jvm-mock", engine.coreVersion())
        assertTrue(engine.listLanguages().isNotEmpty())

        val rec2gb = engine.recommendedModelKey(2048)
        assertEquals("parakeet-110m-en", rec2gb)

        val rec4gb = engine.recommendedModelKey(4096)
        assertEquals("parakeet-110m-en", rec4gb)

        val rec8gb = engine.recommendedModelKey(8192)
        assertEquals("parakeet-110m-en", rec8gb)

        val rec16gb = engine.recommendedModelKey(16384)
        assertEquals("parakeet-110m-en", rec16gb)

        val formatted = engine.formatTranscript("hello world")
        assertEquals("Hello world", formatted)

        val pcm = ShortArray(160) { 1000 }
        val rms = engine.computeRmsLevels(pcm)
        assertTrue(rms > 0f)

        assertFalse(engine.isEngineLoaded())
        engine.initEngine("mock.bin")
        assertTrue(engine.isEngineLoaded())
        val result = engine.transcribePcm16(pcm)
        assertTrue(result.isSuccess)
        assertEquals("Transcribed text mock", result.getOrNull()?.text)
        engine.unloadEngine()
        assertFalse(engine.isEngineLoaded())
    }
}
