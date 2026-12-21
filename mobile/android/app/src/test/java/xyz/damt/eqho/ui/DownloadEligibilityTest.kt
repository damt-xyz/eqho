package xyz.damt.eqho.ui

import org.junit.Assert.*
import org.junit.Test
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog

class DownloadEligibilityTest {
    private val play = SherpaOnnxCatalog.modelSpecs()
    private val light = play.single { it.key == SherpaOnnxCatalog.PARAKEET_110M_EN }
    private val high = play.single { it.key == SherpaOnnxCatalog.PARAKEET_TDT_V2 }
    private val european = play.single { it.key == SherpaOnnxCatalog.PARAKEET_TDT_V3 }
    private val mini = MobileModelInfo(GLOBAL_MINI_KEY, "", 181, EqhoVerifiedCatalog.MULTILINGUAL_MIN_RAM_MB, false, "")

    @Test fun fourGbAndUnknownUseThePhoneFallbackEvenWithStaleKeys() {
        for (ram in listOf(3700L, 4096L, 0L, -1L)) {
            val english = downloadChoices("en", high.key, ram, play)
            assertEquals(light, english.selected)
            assertTrue(english.alternatives.isEmpty())
            val german = downloadChoices("de", light.key, ram, play + mini)
            assertNull(german.selected)
            assertEquals(6, german.minimumGb)
            assertFalse(canEnqueueDownload(european, play, ram))
            assertFalse(canEnqueueDownload(high, play, ram))
            assertTrue(canEnqueueDownload(light, play, ram))
        }
    }

    @Test fun sixGbAllowsBothEnglishChoicesAndEuropeanLanguages() {
        val english = downloadChoices("en", light.key, 5222, play)
        assertEquals(light, english.selected)
        assertEquals(listOf(high), english.alternatives)
        assertEquals(high, downloadChoices("en", european.key, 6144, play).selected)
        assertEquals(european, downloadChoices("de", high.key, 5222, play).selected)
        assertTrue(canEnqueueDownload(european, play, 5222))
        assertFalse(canEnqueueDownload(high.copy(ramRequirementMb = 0), play, 4096))
    }

    @Test fun fossUsesOnlyItsCatalogAndHonorsTheMinimum() {
        val foss = listOf(mini)
        for (language in listOf("en", "de")) {
            assertEquals(mini, downloadChoices(language, high.key, 4096, foss).selected)
            assertNull(downloadChoices(language, mini.key, 3072, foss).selected)
        }
        assertFalse(canEnqueueDownload(mini, foss, 3072))
        assertTrue(canEnqueueDownload(mini, foss, 4096))
        assertFalse(canEnqueueDownload(light, foss, 6144))
    }

    @Test fun setupIgnoresUnrelatedProgressAndAnInstalledStaleChoice() {
        val states = mapOf(
            high.key to ModelDownloadProgress(high.key, ModelDownloadStatus.INSTALLED),
            european.key to ModelDownloadProgress(european.key, ModelDownloadStatus.DOWNLOADING, 70)
        )
        val blocked = downloadChoices("de", high.key, 4096, play)
        assertEquals(SetupDownload(false, null, null, 6), blocked.setupDownload(states))
        val english = downloadChoices("en", high.key, 4096, play)
        val setup = english.setupDownload(states)
        assertFalse(setup.installed)
        assertNull(setup.percent)
        assertEquals(light.sizeMb, setup.sizeMb)
        val german = downloadChoices("de", high.key, 6144, play)
        assertEquals(70, german.setupDownload(states).percent)
        assertTrue(downloadChoices("en", high.key, 6144, play).setupDownload(states).installed)
    }
}
