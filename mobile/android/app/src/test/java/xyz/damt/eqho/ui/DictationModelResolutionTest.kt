package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.damt.eqho.engine.SherpaOnnxCatalog

class DictationModelResolutionTest {

    private val playCatalogKeys: List<String> = listOf(
        "small-q5",
        SherpaOnnxCatalog.PARAKEET_110M_EN,
        SherpaOnnxCatalog.PARAKEET_TDT_V2,
        SherpaOnnxCatalog.PARAKEET_TDT_V3
    )

    private val fossCatalogKeys: List<String> = listOf("small-q5")

    @Test
    fun englishSelectedWithLightInstalledUsesParakeet110mEn() {
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_110M_EN,
            resolveDictationModelKeyForLanguage(
                languageCode = "en",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_110M_EN,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(SherpaOnnxCatalog.PARAKEET_110M_EN),
                deviceRamMb = 8192L
            )
        )

        assertEquals(
            SherpaOnnxCatalog.PARAKEET_110M_EN,
            resolveDictationModelKeyForLanguage(
                languageCode = "en",
                activeModelKey = "",
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(SherpaOnnxCatalog.PARAKEET_110M_EN),
                deviceRamMb = 8192L
            )
        )
    }

    @Test
    fun englishSelectedWithHighQualityActiveAndInstalledUsesParakeetTdtV2() {
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_TDT_V2,
            resolveDictationModelKeyForLanguage(
                languageCode = "en",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_TDT_V2,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(
                    SherpaOnnxCatalog.PARAKEET_110M_EN,
                    SherpaOnnxCatalog.PARAKEET_TDT_V2
                ),
                deviceRamMb = 8192L
            )
        )
    }

    @Test
    fun englishSelectedFallsBackToInstalledEnglishOptionWhenActiveMissing() {
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_TDT_V2,
            resolveDictationModelKeyForLanguage(
                languageCode = "en",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_110M_EN,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(SherpaOnnxCatalog.PARAKEET_TDT_V2),
                deviceRamMb = 8192L
            )
        )
    }

    @Test
    fun croatianSelectedWithOnlyEnglishLightInstalledReturnsNull() {
        assertNull(
            resolveDictationModelKeyForLanguage(
                languageCode = "hr",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_110M_EN,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(SherpaOnnxCatalog.PARAKEET_110M_EN),
                deviceRamMb = 8192L
            )
        )
    }

    @Test
    fun germanSelectedWithOnlyEnglishHighQualityInstalledReturnsNull() {
        assertNull(
            resolveDictationModelKeyForLanguage(
                languageCode = "de",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_TDT_V2,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(SherpaOnnxCatalog.PARAKEET_TDT_V2),
                deviceRamMb = 8192L
            )
        )
    }

    @Test
    fun everyNonEnglishLanguageNeverFallsBackToEnglishOnlyModels() {
        val nonEnglish = EqhoVerifiedCatalog.OFFERED_LANGUAGE_CODES.filterNot { it == "en" }
        val englishOnlyInstalled = listOf(
            SherpaOnnxCatalog.PARAKEET_110M_EN,
            SherpaOnnxCatalog.PARAKEET_TDT_V2
        )
        for (code in nonEnglish) {
            assertNull(
                "Expected null for $code when only English-only models are installed",
                resolveDictationModelKeyForLanguage(
                    languageCode = code,
                    activeModelKey = SherpaOnnxCatalog.PARAKEET_110M_EN,
                    availableModelKeys = playCatalogKeys,
                    installedModelKeys = englishOnlyInstalled,
                    deviceRamMb = 8192L
                )
            )
        }
    }

    @Test
    fun croatianSelectedWithEnglishActiveAutoSelectsInstalledParakeetTdtV3() {
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_TDT_V3,
            resolveDictationModelKeyForLanguage(
                languageCode = "hr",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_110M_EN,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(
                    SherpaOnnxCatalog.PARAKEET_110M_EN,
                    SherpaOnnxCatalog.PARAKEET_TDT_V3
                ),
                deviceRamMb = 8192L
            )
        )
    }

    @Test
    fun croatianSelectedWithParakeetTdtV3ActiveAndInstalledKeepsParakeetTdtV3() {
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_TDT_V3,
            resolveDictationModelKeyForLanguage(
                languageCode = "hr",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_TDT_V3,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(SherpaOnnxCatalog.PARAKEET_TDT_V3),
                deviceRamMb = 8192L
            )
        )
    }

    @Test
    fun legacyAndFossSmallQ5KeptForSupportedLanguagesButRejectedForParakeetOnlyLanguages() {
        // German is in ULTRA_CLEAN_LANGUAGE_SET: legacy small-q5 stays usable on both Play and FOSS.
        assertEquals(
            "small-q5",
            resolveDictationModelKeyForLanguage(
                languageCode = "de",
                activeModelKey = "small-q5",
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf("small-q5"),
                deviceRamMb = 8192L
            )
        )
        assertEquals(
            "small-q5",
            resolveDictationModelKeyForLanguage(
                languageCode = "de",
                activeModelKey = "small-q5",
                availableModelKeys = fossCatalogKeys,
                installedModelKeys = listOf("small-q5"),
                deviceRamMb = 4096L
            )
        )
        assertEquals(
            "small-q5",
            resolveDictationModelKeyForLanguage(
                languageCode = "zh",
                activeModelKey = "small-q5",
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf("small-q5"),
                deviceRamMb = 8192L
            )
        )

        // Croatian, Czech, Romanian are NOT covered by small-q5: must return null on Play and FOSS.
        for (code in listOf("hr", "cs", "ro")) {
            assertNull(
                "Expected null for $code with only small-q5 installed (Play)",
                resolveDictationModelKeyForLanguage(
                    languageCode = code,
                    activeModelKey = "small-q5",
                    availableModelKeys = playCatalogKeys,
                    installedModelKeys = listOf("small-q5"),
                    deviceRamMb = 8192L
                )
            )
            assertNull(
                "Expected null for $code with only small-q5 installed (FOSS)",
                resolveDictationModelKeyForLanguage(
                    languageCode = code,
                    activeModelKey = "small-q5",
                    availableModelKeys = fossCatalogKeys,
                    installedModelKeys = listOf("small-q5"),
                    deviceRamMb = 8192L
                )
            )
        }
    }

    @Test
    fun nonEnglishAutoSelectionPrefersRecommendedCompatibleModelWhenActiveIncompatible() {
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_TDT_V3,
            resolveDictationModelKeyForLanguage(
                languageCode = "de",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_110M_EN,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(
                    SherpaOnnxCatalog.PARAKEET_110M_EN,
                    "small-q5",
                    SherpaOnnxCatalog.PARAKEET_TDT_V3
                ),
                deviceRamMb = 8192L
            )
        )
    }

    @Test
    fun blankAndAutoLanguageKeepInstalledActiveModelOrFallbackToInstalled() {
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_TDT_V2,
            resolveDictationModelKeyForLanguage(
                languageCode = "",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_TDT_V2,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(SherpaOnnxCatalog.PARAKEET_TDT_V2),
                deviceRamMb = 8192L
            )
        )
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_TDT_V3,
            resolveDictationModelKeyForLanguage(
                languageCode = "auto",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_TDT_V3,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(SherpaOnnxCatalog.PARAKEET_TDT_V3),
                deviceRamMb = 8192L
            )
        )
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_TDT_V3,
            resolveDictationModelKeyForLanguage(
                languageCode = "AUTO",
                activeModelKey = "",
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(SherpaOnnxCatalog.PARAKEET_TDT_V3),
                deviceRamMb = 8192L
            )
        )
        assertNull(
            resolveDictationModelKeyForLanguage(
                languageCode = "auto",
                activeModelKey = SherpaOnnxCatalog.PARAKEET_110M_EN,
                availableModelKeys = playCatalogKeys,
                installedModelKeys = emptyList(),
                deviceRamMb = 8192L
            )
        )
    }

    @Test
    fun normalizesCaseAndWhitespaceInCodesAndModelKeys() {
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_TDT_V3,
            resolveDictationModelKeyForLanguage(
                languageCode = "  HR ",
                activeModelKey = " Parakeet-110M-EN ",
                availableModelKeys = playCatalogKeys,
                installedModelKeys = listOf(" parakeet-tdt-v3 "),
                deviceRamMb = 8192L
            )
        )
    }
}
