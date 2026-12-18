package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.engine.SherpaOnnxCatalog

/**
 * EQ-H2A contract: the language-and-quality selection logic behind the
 * Language tab — which quality options exist per language and RAM, the
 * default quality (agreeing with `recommendedModelKeyForLanguage`), model
 * resolution with fallbacks, active-model handover, download detection, the
 * quality words from the measured FLEURS numbers, and the "On this phone"
 * labels.
 */
class DictationSelectionTest {

    private val allFourKeys: Set<String> = setOf(
        "parakeet-110m-en", "parakeet-tdt-v2", "small-q5", "parakeet-tdt-v3"
    )
    private val ramSizes: List<Long> = listOf(0L, 3000L, 4096L, 5000L, 6144L, 8000L)

    private fun optionsFor(
        code: String,
        ram: Long,
        available: Collection<String> = allFourKeys
    ): List<QualityOption> = qualityOptionsForLanguage(code, ram, available)

    // ---------------------------------------------------------------- options

    @Test
    fun englishOffersFlashBelowSixGbAndAddsTurboFromSixGbOrUnknownRam() {
        listOf(3000L, 4096L, 5000L).forEach { ram ->
            assertEquals(
                listOf(QualityOption(DictationQuality.STANDARD, "parakeet-110m-en", 130)),
                optionsFor("en", ram)
            )
        }
        listOf(0L, 6144L, 8000L).forEach { ram ->
            assertEquals(
                listOf(
                    QualityOption(DictationQuality.STANDARD, "parakeet-110m-en", 130),
                    QualityOption(DictationQuality.HIGH, "parakeet-tdt-v2", 631)
                ),
                optionsFor("en", ram)
            )
        }
    }

    @Test
    fun europeanLanguagesOfferGlobalMiniAndEuropeanTurbo() {
        for (code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES) {
            assertEquals(12, EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES.size)
            // Unknown RAM (0) fits everything, like 6 GB+.
            listOf(0L, 6144L, 8000L).forEach { ram ->
                assertEquals(
                    listOf(
                        QualityOption(DictationQuality.STANDARD, "small-q5", 181),
                        QualityOption(DictationQuality.HIGH, "parakeet-tdt-v3", 640)
                    ),
                    optionsFor(code, ram)
                )
            }
            // 4-5 GB: Global Mini only; the single option is returned alone.
            listOf(4096L, 5000L).forEach { ram ->
                assertEquals(
                    listOf(QualityOption(DictationQuality.STANDARD, "small-q5", 181)),
                    optionsFor(code, ram)
                )
            }
            // 3 GB: Global Mini needs 4 GB, European Turbo needs 6 GB — nothing fits.
            assertEquals(emptyList<QualityOption>(), optionsFor(code, 3000L))
        }
    }

    @Test
    fun globalLanguagesGetGlobalMiniOnlyAndNothingOnThreeGb() {
        listOf("zh", "ja", "ko", "vi", "id").forEach { code ->
            listOf(0L, 4096L, 5000L, 6144L, 8000L).forEach { ram ->
                assertEquals(
                    listOf(QualityOption(DictationQuality.STANDARD, "small-q5", 181)),
                    optionsFor(code, ram)
                )
            }
            assertEquals(emptyList<QualityOption>(), optionsFor(code, 3000L))
        }
    }

    @Test
    fun englishOnThreeGbStillGetsFlashAndEverythingElseIsEmpty() {
        // The 3 GB phone: English only (Flash needs 2 GB), every other language empty.
        assertTrue(optionsFor("en", 3000L).isNotEmpty())
        (EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES - "en").forEach { code ->
            assertEquals(emptyList<QualityOption>(), optionsFor(code, 3000L))
        }
    }

    @Test
    fun unverifiedLanguagesHaveNoOptions() {
        listOf("xx", "ar", "tr", "ms", "", "EN-US").forEach { code ->
            assertEquals(emptyList<QualityOption>(), optionsFor(code, 8192L))
        }
    }

    @Test
    fun languageCodesAndModelKeysAreCaseInsensitive() {
        assertEquals(optionsFor("en", 8192L), optionsFor(" EN ", 8192L))
        assertEquals(
            listOf(QualityOption(DictationQuality.STANDARD, "small-q5", 181)),
            optionsFor("ES", 5000L, available = setOf("SMALL-Q5", "PARAKEET-TDT-V3"))
        )
    }

    @Test
    fun onlyAvailableModelKeysAreOffered() {
        // Turbo models absent from the build: no HIGH card anywhere.
        val whisperPlusFlash = setOf("parakeet-110m-en", "small-q5")
        assertEquals(
            listOf(QualityOption(DictationQuality.STANDARD, "parakeet-110m-en", 130)),
            optionsFor("en", 8192L, whisperPlusFlash)
        )
        assertEquals(
            listOf(QualityOption(DictationQuality.STANDARD, "small-q5", 181)),
            optionsFor("de", 8192L, whisperPlusFlash)
        )
    }

    @Test
    fun buildWithoutSherpaModelsGivesEnglishGlobalMiniLikeMigrationDoes() {
        // FOSS --no-sherpa build: only Global Mini exists. English falls back to
        // Global Mini (verified clean for English), matching migrateSavedModelKey,
        // which lands English users on small-q5 when Flash is unavailable.
        val whisperOnly = setOf("small-q5")
        listOf("en", "es", "de", "zh").forEach { code ->
            assertEquals(
                listOf(QualityOption(DictationQuality.STANDARD, "small-q5", 181)),
                optionsFor(code, 8192L, whisperOnly)
            )
        }
        assertEquals(
            emptyList<QualityOption>(),
            optionsFor("de", 3000L, whisperOnly)
        )
    }

    // ---------------------------------------------------------------- default

    @Test
    fun defaultQualityFollowsTheLanguageAndRam() {
        // English always defaults to STANDARD, even when HIGH exists.
        ramSizes.forEach { ram ->
            assertEquals(DictationQuality.STANDARD, defaultQualityForLanguage("en", ram, allFourKeys))
        }
        // The 12 European languages: HIGH only when the HIGH option exists.
        for (code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES) {
            listOf(0L, 6144L, 8000L).forEach { ram ->
                assertEquals(DictationQuality.HIGH, defaultQualityForLanguage(code, ram, allFourKeys))
            }
            listOf(4096L, 5000L).forEach { ram ->
                assertEquals(DictationQuality.STANDARD, defaultQualityForLanguage(code, ram, allFourKeys))
            }
            assertNull(defaultQualityForLanguage(code, 3000L, allFourKeys))
        }
        // Global languages: always STANDARD when something fits.
        listOf("zh", "ja", "ko", "vi", "id").forEach { code ->
            listOf(0L, 4096L, 5000L, 6144L, 8000L).forEach { ram ->
                assertEquals(DictationQuality.STANDARD, defaultQualityForLanguage(code, ram, allFourKeys))
            }
            assertNull(defaultQualityForLanguage(code, 3000L, allFourKeys))
        }
        assertNull(defaultQualityForLanguage("xx", 8192L, allFourKeys))
    }

    @Test
    fun defaultQualityAgreesWithRecommendedModelForEveryVerifiedLanguageAndRam() {
        for (code in EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES) {
            for (ram in ramSizes) {
                val options = qualityOptionsForLanguage(code, ram, allFourKeys)
                val defaultQuality = defaultQualityForLanguage(code, ram, allFourKeys)
                if (options.isNotEmpty()) {
                    // With the full catalog offered, the default quality must resolve
                    // to exactly the model the recommendation table names.
                    val resolved = resolveModelKey(code, defaultQuality, ram, allFourKeys)
                    assertEquals(
                        "language=$code ram=$ram",
                        recommendedModelKeyForLanguage(code, ram),
                        resolved
                    )
                } else {
                    // Options empty only when the recommended model itself does not fit.
                    assertEquals("language=$code ram=$ram", 3000L, ram)
                    assertFalse(code == "en")
                    val recommended = recommendedModelKeyForLanguage(code, ram)
                    assertTrue(recommended == "small-q5")
                    assertTrue(modelRamNeedMb(recommended) > ram)
                }
            }
        }
    }

    private fun modelRamNeedMb(modelKey: String): Long =
        if (modelKey == "small-q5") 4096L
        else SherpaOnnxCatalog.specForKey(modelKey)?.ramRequirementMb ?: 0L

    // ---------------------------------------------------------------- resolve

    @Test
    fun resolveModelKeyUsesTheDefaultWhenQualityIsNull() {
        assertEquals("parakeet-110m-en", resolveModelKey("en", null, 8192L, allFourKeys))
        assertEquals("parakeet-tdt-v3", resolveModelKey("de", null, 8192L, allFourKeys))
        assertEquals("small-q5", resolveModelKey("de", null, 5000L, allFourKeys))
        assertEquals("small-q5", resolveModelKey("zh", null, 8192L, allFourKeys))
    }

    @Test
    fun resolveModelKeyFallsBackToTheOtherOptionWhenTheAskedOneIsUnavailable() {
        // HIGH asked on a 4 GB phone: European Turbo does not fit -> Global Mini.
        assertEquals("small-q5", resolveModelKey("de", DictationQuality.HIGH, 5000L, allFourKeys))
        // HIGH asked on a 3 GB English phone: English Turbo does not fit -> Flash.
        assertEquals("parakeet-110m-en", resolveModelKey("en", DictationQuality.HIGH, 3000L, allFourKeys))
        // STANDARD asked with Flash missing from the build -> the remaining option.
        assertEquals(
            "parakeet-tdt-v2",
            resolveModelKey("en", DictationQuality.STANDARD, 8192L, setOf("parakeet-tdt-v2"))
        )
    }

    @Test
    fun resolveModelKeyReturnsNullWhenNothingFitsOrLanguageIsUnverified() {
        assertNull(resolveModelKey("de", null, 3000L, allFourKeys))
        assertNull(resolveModelKey("de", DictationQuality.HIGH, 3000L, allFourKeys))
        assertNull(resolveModelKey("xx", null, 8192L, allFourKeys))
        assertNull(resolveModelKey("de", null, 8192L, emptySet()))
    }

    // ------------------------------------------------------- handover/download

    @Test
    fun nextActiveModelSwitchesOnlyWhenTheResolvedModelIsInstalled() {
        val installed = setOf("parakeet-110m-en", "small-q5")
        // Resolved and installed: switch to it.
        assertEquals(
            "small-q5",
            nextActiveModelKey("parakeet-110m-en", "small-q5", installed)
        )
        // Resolved but still downloading: dictation keeps the current model.
        assertEquals(
            "parakeet-110m-en",
            nextActiveModelKey("parakeet-110m-en", "parakeet-tdt-v3", installed)
        )
        // Nothing resolved: keep the current model.
        assertEquals("parakeet-110m-en", nextActiveModelKey("parakeet-110m-en", null, installed))
        // Matching is case-insensitive.
        assertEquals(
            "small-q5",
            nextActiveModelKey("", "SMALL-Q5", setOf("Small-Q5"))
        )
    }

    @Test
    fun needsDownloadIsTrueOnlyForUninstalledResolvedModels() {
        val installed = setOf("small-q5")
        assertFalse(needsDownload(null, installed))
        assertFalse(needsDownload("small-q5", installed))
        assertTrue(needsDownload("parakeet-tdt-v3", installed))
        assertTrue(needsDownload("small-q5", emptySet()))
        assertFalse(needsDownload("SMALL-Q5", setOf("small-q5")))
    }

    // -------------------------------------------------------- quality words

    @Test
    fun everyVerifiedLanguageHasTheQualityWordAgreeingWithItsMeasuredNumber() {
        // Clean word error rates, FLEURS 60 clips, 2026-12-18 (EQ-H2A table).
        val measured: List<Triple<String, Double, LanguageQualityWord>> = listOf(
            Triple("en", 4.8, LanguageQualityWord.EXCELLENT),
            Triple("es", 3.7, LanguageQualityWord.EXCELLENT),
            Triple("de", 5.3, LanguageQualityWord.EXCELLENT),
            Triple("it", 2.5, LanguageQualityWord.EXCELLENT),
            Triple("pt", 4.7, LanguageQualityWord.EXCELLENT),
            Triple("fr", 5.3, LanguageQualityWord.EXCELLENT),
            Triple("ru", 6.7, LanguageQualityWord.VERY_GOOD),
            Triple("nl", 8.1, LanguageQualityWord.VERY_GOOD),
            Triple("pl", 9.6, LanguageQualityWord.VERY_GOOD),
            Triple("uk", 6.7, LanguageQualityWord.VERY_GOOD),
            Triple("sk", 10.0, LanguageQualityWord.VERY_GOOD),
            Triple("bg", 12.0, LanguageQualityWord.VERY_GOOD),
            Triple("ko", 7.1, LanguageQualityWord.VERY_GOOD),
            Triple("fi", 13.3, LanguageQualityWord.GOOD),
            Triple("zh", 12.7, LanguageQualityWord.GOOD),
            Triple("ja", 14.8, LanguageQualityWord.GOOD),
            Triple("vi", 24.5, LanguageQualityWord.BASIC),
            Triple("id", 19.1, LanguageQualityWord.BASIC)
        )
        assertEquals(EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_SET, measured.map { it.first }.toSet())
        for ((code, wer, expectedWord) in measured) {
            // The word must be the one the bands give the measured number.
            assertEquals("code=$code wer=$wer", expectedWord, wordForWer(wer))
            // And the app must return exactly that word for the language.
            assertEquals("code=$code", expectedWord, languageQualityWord(code))
        }
    }

    /** The bands: Excellent up to 6%, Very good up to 12%, Good up to 16%, Basic above. */
    private fun wordForWer(wer: Double): LanguageQualityWord = when {
        wer <= 6.0 -> LanguageQualityWord.EXCELLENT
        wer <= 12.0 -> LanguageQualityWord.VERY_GOOD
        wer <= 16.0 -> LanguageQualityWord.GOOD
        else -> LanguageQualityWord.BASIC
    }

    @Test
    fun unverifiedLanguagesHaveNoQualityWord() {
        listOf("xx", "ar", "tr", "").forEach { code ->
            assertNull(languageQualityWord(code))
        }
        assertEquals(LanguageQualityWord.EXCELLENT, languageQualityWord(" EN "))
    }

    // -------------------------------------------------------- installed labels

    @Test
    fun installedModelLabelUsesPlainWordsForCatalogKeys() {
        assertEquals(INSTALLED_MODEL_LABEL_ENGLISH_STANDARD, "English, standard")
        assertEquals(INSTALLED_MODEL_LABEL_ENGLISH_HIGH, "English, high quality")
        assertEquals(INSTALLED_MODEL_LABEL_MANY_STANDARD, "Many languages, standard")
        assertEquals(INSTALLED_MODEL_LABEL_EUROPEAN_HIGH, "European languages, high quality")
        assertEquals("English, standard", installedModelLabel("parakeet-110m-en"))
        assertEquals("English, high quality", installedModelLabel("parakeet-tdt-v2"))
        assertEquals("Many languages, standard", installedModelLabel("small-q5"))
        assertEquals("European languages, high quality", installedModelLabel("parakeet-tdt-v3"))
        // Unknown keys are returned as-is.
        assertEquals("legacy-tiny", installedModelLabel("legacy-tiny"))
        // Case-insensitive lookup.
        assertEquals("English, standard", installedModelLabel("PARAKEET-110M-EN"))
    }

    // -------------------------------------------------------- preferences

    @Test
    fun dictationQualityPreferenceDefaultsToBlank() {
        assertEquals("", EqhoSettings().dictationQuality)
        assertEquals("HIGH", EqhoSettings().copy(dictationQuality = "HIGH").dictationQuality)
        // Blank means "use the default", so the rest of the settings are untouched.
        assertEquals(
            EqhoSettings().copy(transcribeModelKey = "small-q5"),
            EqhoSettings().copy(transcribeModelKey = "small-q5")
        )
    }
}
