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

    @Test fun onboardingDefaultsEnglishToFastLightUnlessExplicitOrInstalled() {
        // Fresh onboarding on 8 GB / 6 GB phone: English starts on fast Light (130 MB), with High available.
        for (ram in listOf(6144L, 8192L, 12288L)) {
            val fresh = onboardingDownloadChoices("en", "", ram, play)
            assertEquals(light, fresh.selected)
            assertEquals(listOf(high), fresh.alternatives)

            // Even if a prior default saved High before install, fresh onboarding still picks Light.
            val unsavedInstall = onboardingDownloadChoices("en", high.key, ram, play)
            assertEquals(light, unsavedInstall.selected)
            assertEquals(listOf(high), unsavedInstall.alternatives)

            // Explicit user choice during onboarding keeps High quality selected.
            val explicit = onboardingDownloadChoices("en", high.key, ram, play, preferSavedKey = true)
            assertEquals(high, explicit.selected)
            assertEquals(listOf(light), explicit.alternatives)

            // Already installed High quality is preserved on rerun.
            val alreadyInstalled = onboardingDownloadChoices(
                "en",
                high.key,
                ram,
                play,
                installedKeys = setOf(high.key)
            )
            assertEquals(high, alreadyInstalled.selected)
            assertEquals(listOf(light), alreadyInstalled.alternatives)
        }

        // Non-English European languages pick the 640 MB High quality model on 6 GB+ phones.
        for (lang in listOf("cs", "de", "es")) {
            val euro = onboardingDownloadChoices(lang, "", 8192L, play)
            assertEquals(european, euro.selected)
            assertTrue(euro.alternatives.isEmpty())

            val lowRam = onboardingDownloadChoices(lang, "", 4096L, play)
            assertNull(lowRam.selected)
            assertEquals(6, lowRam.minimumGb)
        }

        // F-Droid catalog without sherpa models selects Global Mini cleanly.
        val foss = listOf(mini)
        assertEquals(mini, onboardingDownloadChoices("en", "", 4096L, foss).selected)
        assertEquals(mini, onboardingDownloadChoices("de", "", 4096L, foss).selected)
    }
}
