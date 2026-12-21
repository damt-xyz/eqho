package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog

/**
 * EQ-H2A contract: the language-and-quality selection logic behind the
 * Language tab — which quality options exist per language and RAM, the
 * default quality, model resolution with fallbacks, active-model handover,
 * download detection and the "On this phone" labels.
 *
 * EQ-H7: a build with sherpa models (Play, [allFourKeys]) never offers Global
 * Mini; a build without them (F-Droid, [fossKeys]) keeps the old options.
 */
class DictationSelectionTest {

    private val allFourKeys: Set<String> = setOf(
        "parakeet-110m-en", "parakeet-tdt-v2", "small-q5", "parakeet-tdt-v3"
    )
    /** The F-Droid `--no-sherpa` build: Global Mini is the only model. */
    private val fossKeys: Set<String> = setOf("small-q5")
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
    fun englishNeverOffersGlobalMiniInTheSherpaBuild() {
        ramSizes.forEach { ram ->
            assertFalse(optionsFor("en", ram).any { it.modelKey == "small-q5" })
        }
    }

    @Test
    fun europeanLanguagesOfferEuropeanTurboAsTheOneHighOption() {
        assertEquals(15, EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES.size)
        for (code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES) {
            // Unknown RAM (0) fits everything, like 6 GB+.
            listOf(0L, 6144L, 8000L).forEach { ram ->
                assertEquals(
                    listOf(QualityOption(DictationQuality.HIGH, "parakeet-tdt-v3", 640)),
                    optionsFor(code, ram)
                )
            }
            // Below 6 GB European Turbo does not fit and Global Mini is gone: nothing.
            listOf(3000L, 4096L, 5000L).forEach { ram ->
                assertEquals(emptyList<QualityOption>(), optionsFor(code, ram))
            }
        }
    }

    @Test
    fun czechCroatianAndRomanianAreOfferedOnlyInTheSherpaBuild() {
        val extras = listOf("cs", "hr", "ro")
        assertEquals(extras, EqhoVerifiedCatalog.PARAKEET_ONLY_LANGUAGE_CODES)
        val languages = extras.map { LanguageInfo(it, EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES.getValue(it), "") }
        for (code in extras) {
            // Exactly one High quality option, European Turbo, with the same RAM rule as the others.
            listOf(0L, 6144L, 8000L).forEach { ram ->
                assertEquals(
                    listOf(QualityOption(DictationQuality.HIGH, "parakeet-tdt-v3", 640)),
                    optionsFor(code, ram)
                )
                assertEquals("parakeet-tdt-v3", recommendedModelKeyForLanguage(code, ram, allFourKeys))
                assertEquals(DictationQuality.HIGH, defaultQualityForLanguage(code, ram, allFourKeys))
            }
            listOf(3000L, 4096L, 5000L).forEach { ram ->
                assertEquals(emptyList<QualityOption>(), optionsFor(code, ram))
            }
            // A build without sherpa models offers nothing for them.
            listOf(0L, 4096L, 8000L).forEach { ram ->
                assertEquals(emptyList<QualityOption>(), optionsFor(code, ram, fossKeys))
                assertEquals("small-q5", recommendedModelKeyForLanguage(code, ram))
            }
        }
        // The picker curates the raw list itself, so every offered language is checked, not only the input.
        val play = filterLanguagesForPicker(languages, "", 8192L, allFourKeys).map { it.code }
        assertEquals(extras, play.takeLast(3))
        assertTrue(play.containsAll(extras))
        val foss = filterLanguagesForPicker(languages, "", 8192L, fossKeys).map { it.code }
        assertEquals(EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES, foss)
        assertTrue(extras.none { it in foss })
        val noKeys = filterLanguagesForPicker(languages, "", 8192L).map { it.code }
        assertEquals(EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES, noKeys)
    }

    @Test
    fun globalMiniOnlyLanguagesHaveNoOptionInTheSherpaBuild() {
        listOf("zh", "ja", "ko", "vi", "id").forEach { code ->
            ramSizes.forEach { ram ->
                assertEquals("$code at $ram", emptyList<QualityOption>(), optionsFor(code, ram))
            }
        }
    }

    @Test
    fun buildWithoutSherpaModelsKeepsTheOldGlobalMiniOptions() {
        // EN, the European languages and the global languages all get Global Mini on 4 GB+.
        EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES.forEach { code ->
            listOf(0L, 4096L, 5000L, 6144L, 8000L).forEach { ram ->
                assertEquals(
                    "$code at $ram",
                    listOf(QualityOption(DictationQuality.STANDARD, "small-q5", 181)),
                    optionsFor(code, ram, fossKeys)
                )
            }
            // 3 GB: Global Mini needs 4 GB.
            assertEquals(emptyList<QualityOption>(), optionsFor(code, 3000L, fossKeys))
        }
    }

    @Test
    fun buildHasSherpaModelsLooksAtTheParakeetKeysOnly() {
        assertTrue(buildHasSherpaModels(allFourKeys))
        assertTrue(buildHasSherpaModels(setOf("PARAKEET-TDT-V3")))
        assertFalse(buildHasSherpaModels(fossKeys))
        assertFalse(buildHasSherpaModels(emptySet()))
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
            listOf(QualityOption(DictationQuality.HIGH, "parakeet-tdt-v3", 640)),
            optionsFor("ES", 8000L, available = setOf("SMALL-Q5", "PARAKEET-TDT-V3"))
        )
    }

    @Test
    fun onlyAvailableModelKeysAreOffered() {
        // Turbo models absent from the build: no HIGH card anywhere, and a sherpa build has no
        // Global Mini to fall back to, so a European language has no option.
        val whisperPlusFlash = setOf("parakeet-110m-en", "small-q5")
        assertEquals(
            listOf(QualityOption(DictationQuality.STANDARD, "parakeet-110m-en", 130)),
            optionsFor("en", 8192L, whisperPlusFlash)
        )
        assertEquals(emptyList<QualityOption>(), optionsFor("de", 8192L, whisperPlusFlash))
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
        // English follows the recommendation: Flash (STANDARD) under 6 GB, Turbo (HIGH) from 6 GB.
        listOf(0L, 3000L, 4096L, 5000L).forEach { ram ->
            assertEquals(DictationQuality.STANDARD, defaultQualityForLanguage("en", ram, allFourKeys))
        }
        listOf(6144L, 8000L).forEach { ram ->
            assertEquals(DictationQuality.HIGH, defaultQualityForLanguage("en", ram, allFourKeys))
        }
        // Without sherpa models English falls back to STANDARD (Global Mini).
        assertEquals(DictationQuality.STANDARD, defaultQualityForLanguage("en", 8000L, fossKeys))
        // The 15 European languages: European Turbo is their one HIGH option when it fits.
        for (code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES) {
            listOf(0L, 6144L, 8000L).forEach { ram ->
                assertEquals(DictationQuality.HIGH, defaultQualityForLanguage(code, ram, allFourKeys))
            }
            listOf(3000L, 4096L, 5000L).forEach { ram ->
                assertNull(defaultQualityForLanguage(code, ram, allFourKeys))
            }
        }
        // Global-Mini-only languages: nothing in the sherpa build, STANDARD without sherpa models.
        listOf("zh", "ja", "ko", "vi", "id").forEach { code ->
            ramSizes.forEach { ram ->
                assertNull(defaultQualityForLanguage(code, ram, allFourKeys))
            }
            listOf(0L, 4096L, 5000L, 6144L, 8000L).forEach { ram ->
                assertEquals(DictationQuality.STANDARD, defaultQualityForLanguage(code, ram, fossKeys))
            }
        }
        assertNull(defaultQualityForLanguage("xx", 8192L, allFourKeys))
    }

    @Test
    fun defaultQualityResolvesToTheRecommendedModelForEveryOfferedLanguageAndRam() {
        for (code in EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES) {
            for (ram in ramSizes) {
                val options = qualityOptionsForLanguage(code, ram, allFourKeys)
                if (options.isNotEmpty()) {
                    // The default quality must resolve to exactly the recommended model, English included.
                    val resolved = resolveModelKey(code, defaultQualityForLanguage(code, ram, allFourKeys), ram, allFourKeys)
                    assertEquals(
                        "language=$code ram=$ram",
                        recommendedModelKeyForLanguage(code, ram, allFourKeys),
                        resolved
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------------- resolve

    @Test
    fun resolveModelKeyUsesTheDefaultWhenQualityIsNull() {
        assertEquals("parakeet-tdt-v2", resolveModelKey("en", null, 8192L, allFourKeys))
        assertEquals("parakeet-110m-en", resolveModelKey("en", null, 4096L, allFourKeys))
        assertEquals("parakeet-tdt-v3", resolveModelKey("de", null, 8192L, allFourKeys))
        assertNull(resolveModelKey("de", null, 5000L, allFourKeys))
        assertNull(resolveModelKey("zh", null, 8192L, allFourKeys))
        // Without sherpa models Global Mini is still the model.
        assertEquals("small-q5", resolveModelKey("de", null, 5000L, fossKeys))
        assertEquals("small-q5", resolveModelKey("zh", null, 8192L, fossKeys))
    }

    @Test
    fun resolveModelKeyFallsBackToTheOtherOptionWhenTheAskedOneIsUnavailable() {
        // STANDARD asked for German: there is only European Turbo (HIGH) -> that one.
        assertEquals("parakeet-tdt-v3", resolveModelKey("de", DictationQuality.STANDARD, 8192L, allFourKeys))
        assertEquals("parakeet-tdt-v3", resolveModelKey("de", DictationQuality.HIGH, 8192L, allFourKeys))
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
    fun nextActiveModelNeverReturnsAModelThatIsNotInstalled() {
        val germanOptions = qualityOptionsForLanguage("de", 0L, allFourKeys)
        // The current model is not installed either: the first installed option wins.
        assertEquals(
            "parakeet-tdt-v3",
            nextActiveModelKey("parakeet-110m-en", "parakeet-110m-en", setOf("parakeet-tdt-v3"), germanOptions)
        )
        // Nothing installed at all: null, never the stale current key.
        assertNull(nextActiveModelKey("parakeet-110m-en", "parakeet-tdt-v3", emptySet(), germanOptions))
        assertNull(nextActiveModelKey("parakeet-110m-en", null, emptySet()))
        // Installed models that are not options of the language are not returned.
        assertNull(
            nextActiveModelKey("", "parakeet-tdt-v3", setOf("parakeet-110m-en"), germanOptions)
        )
        // A blank current key is never "installed".
        assertNull(nextActiveModelKey("", null, setOf("small-q5")))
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

    // -------------------------------------------------------- installed labels

    @Test
    fun installedModelLabelUsesPlainWordsForCatalogKeys() {
        assertEquals(INSTALLED_MODEL_LABEL_ENGLISH_STANDARD, "English, Light")
        assertEquals(INSTALLED_MODEL_LABEL_ENGLISH_HIGH, "English, High quality")
        assertEquals(INSTALLED_MODEL_LABEL_MANY_STANDARD, "Many languages, Light")
        assertEquals(INSTALLED_MODEL_LABEL_EUROPEAN_HIGH, "European languages, High quality")
        assertEquals("English, Light", installedModelLabel("parakeet-110m-en"))
        assertEquals("English, High quality", installedModelLabel("parakeet-tdt-v2"))
        assertEquals("Many languages, Light", installedModelLabel("small-q5"))
        assertEquals("European languages, High quality", installedModelLabel("parakeet-tdt-v3"))
        // Unknown keys are returned as-is.
        assertEquals("legacy-tiny", installedModelLabel("legacy-tiny"))
        // Case-insensitive lookup.
        assertEquals("English, Light", installedModelLabel("PARAKEET-110M-EN"))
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
