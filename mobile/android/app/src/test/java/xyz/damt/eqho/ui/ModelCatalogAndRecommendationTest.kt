package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.FallbackEqhoEngine
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.engine.TinyAsrCatalog

/**
 * EQ-H1 catalog contract: exactly 4 models, exactly 18 languages, and the
 * recommendation-by-language table (including low-RAM and unknown-RAM phones),
 * plus the safe fallback for settings saved by older dev builds.
 */
class ModelCatalogAndRecommendationTest {

    private val catalogKeys: List<String> =
        curateVerifiedMobileModels(emptyList(), deviceRamMb = 8192, includeSherpaModels = true)
            .map { it.key }

    private fun packFor(code: String): String = requireNotNull(TinyAsrCatalog.packForLanguage(code)).key

    @Test
    fun catalogOffersExactlyTheVerifiedModels() {
        assertEquals(
            listOf("parakeet-110m-en", "parakeet-tdt-v2", "small-q5", "parakeet-tdt-v3"),
            EqhoVerifiedCatalog.VERIFIED_MODEL_KEYS
        )
        val packs = TinyAsrCatalog.PACKS.map { it.key }
        assertEquals(4 + packs.size, catalogKeys.size)
        assertEquals((EqhoVerifiedCatalog.VERIFIED_MODEL_KEYS + packs).toSet(), catalogKeys.toSet())

        val byKey = curateVerifiedMobileModels(emptyList(), deviceRamMb = 8192, includeSherpaModels = true)
            .associateBy { it.key }
        assertEquals(2048L, byKey.getValue("parakeet-110m-en").ramRequirementMb)
        assertEquals(6144L, byKey.getValue("parakeet-tdt-v2").ramRequirementMb)
        assertEquals(4096L, byKey.getValue("small-q5").ramRequirementMb)
        assertEquals(6144L, byKey.getValue("parakeet-tdt-v3").ramRequirementMb)
        assertEquals("English Flash", byKey.getValue("parakeet-110m-en").name)
        assertEquals("English Turbo", byKey.getValue("parakeet-tdt-v2").name)
        assertEquals("Global Mini", byKey.getValue("small-q5").name)
        assertEquals("European Turbo", byKey.getValue("parakeet-tdt-v3").name)
    }

    @Test
    fun languagesAreExactlyThe18VerifiedOnes() {
        assertEquals(
            listOf(
                "en", "es", "de", "it", "pt", "fr", "nl", "pl", "ru", "uk",
                "bg", "sk", "fi", "zh", "ja", "ko", "vi", "id"
            ),
            EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES
        )
        assertEquals(18, EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES.size)

        // Curated: the 18, the Parakeet-only cs, hr, ro and the six with a small pack only (pickers drop those without a model).
        val curated = curateUltraCleanLanguages(FallbackEqhoEngine().listLanguages())
        assertEquals(EqhoVerifiedCatalog.OFFERED_LANGUAGE_CODES, curated.map { it.code })
        assertEquals(
            EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES + listOf(
                "cs", "hr", "ro", "mk", "sr", "sl", "lt", "lv", "tr", "hu", "et", "sq", "bs", "az", "th", "lo", "fa", "ur"
            ),
            curated.map { it.code }
        )
        // Removed languages are gone everywhere and never offered again.
        listOf("ar", "he", "ms").forEach { removed ->
            assertFalse(curated.any { it.code == removed })
            assertEquals("en", normalizeToVerifiedLanguageCode(removed))
        }
    }

    // The old table below is the build WITHOUT sherpa models (F-Droid): no available keys are
    // passed, so Global Mini stays the fallback. The Play build is covered further down.
    @Test
    fun recommendationTable_withoutSherpaModels_matchesEveryLanguageRow() {
        val european = listOf("es", "de", "it", "pt", "fr", "nl", "pl", "ru", "uk", "bg", "sk", "fi")
        val global = listOf("zh", "ja", "ko", "vi", "id")
        assertEquals(12, european.size)
        assertEquals(5, global.size)

        // English -> English Flash on every phone, whatever the RAM.
        listOf(0L, 2048L, 3072L, 4096L, 6144L, 16384L).forEach { ram ->
            assertEquals(
                "parakeet-110m-en",
                recommendedModelKeyForLanguage("en", ram)
            )
        }

        // The 12 European languages -> European Turbo on 6 GB+ or unknown RAM.
        european.forEach { code ->
            listOf(0L, 6144L, 8192L, 16384L).forEach { ram ->
                assertEquals(
                    "parakeet-tdt-v3 for $code at ${ram}MB",
                    "parakeet-tdt-v3",
                    recommendedModelKeyForLanguage(code, ram)
                )
            }
            // Low-memory phones (3 GB and 5 GB) -> Global Mini.
            listOf(3072L, 5120L, 4096L).forEach { ram ->
                assertEquals(
                    "small-q5 for $code at ${ram}MB",
                    "small-q5",
                    recommendedModelKeyForLanguage(code, ram)
                )
            }
        }

        // The 5 global languages and anything unknown -> Global Mini at any RAM.
        (global + listOf("xx", "hr", "AUTO")).forEach { code ->
            listOf(0L, 2048L, 3072L, 4096L, 5120L, 6144L, 16384L).forEach { ram ->
                assertEquals(
                    "small-q5 for $code at ${ram}MB",
                    "small-q5",
                    recommendedModelKeyForLanguage(code, ram)
                )
            }
        }

        // No language chosen -> English Flash, whatever the RAM.
        listOf(0L, 2048L, 3072L, 4096L, 6144L, 16384L).forEach { ram ->
            assertEquals("parakeet-110m-en", recommendedVerifiedModelKey(ram, sherpaAvailable = false))
        }

        // English Turbo is never "recommended": no table row and no RAM level selects it.
        val allRows = EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES + listOf("xx", "AUTO", "")
        val allRam = listOf(0L, 2048L, 3072L, 4096L, 5120L, 6144L, 8192L, 16384L)
        allRows.forEach { code ->
            allRam.forEach { ram ->
                val recommended = recommendedModelKeyForLanguage(code, ram)
                assertTrue(
                    "English Turbo must never be recommended ($code/$ram -> $recommended)",
                    recommended != SherpaOnnxCatalog.PARAKEET_TDT_V2
                )
            }
        }
    }

    @Test
    fun multilingualEligibilityAndEuropeanRecommendationFollowThe4GbRule() {
        // 4 GB phones can dictate in all 18 languages; known-RAM phones below 4 GB
        // stay English-only; unknown RAM is treated as eligible.
        listOf(0L, 4096L, 5000L, 6144L, 16384L).forEach { ram ->
            assertTrue("multilingual must be eligible at ${ram}MB", isMultilingualRamEligible(ram))
        }
        listOf(2048L, 3000L).forEach { ram ->
            assertFalse("multilingual must not be eligible at ${ram}MB", isMultilingualRamEligible(ram))
        }

        // Build without sherpa models: German on a 4 GB phone -> Global Mini; from 6 GB and on
        // unknown-RAM phones -> European Turbo. (The Play build has a small pack for the 4 GB phone.)
        assertEquals("small-q5", recommendedModelKeyForLanguage("de", 4096L))
        assertEquals("parakeet-tdt-v3", recommendedModelKeyForLanguage("de", 6144L))
        assertEquals("parakeet-tdt-v3", recommendedModelKeyForLanguage("de", 0L))
        assertEquals(packFor("de"), recommendedModelKeyForLanguage("de", 4096L, catalogKeys))
    }

    @Test
    fun savedRemovedModelKeyFallsBackToTheRecommendedModelForTheSavedLanguage() {
        // Saved "English Tiny" + German on a modern phone -> European Turbo.
        assertEquals(
            "parakeet-tdt-v3",
            migrateSavedModelKey("base.en-q5", catalogKeys, "de", 8192)
        )
        // Saved "English Mini" + English -> English Flash.
        assertEquals(
            "parakeet-110m-en",
            migrateSavedModelKey("small.en-q5", catalogKeys, "en", 4096)
        )
        // Play build: Global Mini is never the answer. Mandarin and Korean land on their pack.
        assertEquals(
            packFor("zh"),
            migrateSavedModelKey("large-v3-turbo-q5", catalogKeys, "zh", 8192)
        )
        assertEquals(
            packFor("ko"),
            migrateSavedModelKey("moonshine-base.en", catalogKeys, "ko", 3072)
        )
        // A saved European language on a 3 GB phone gets the pack, because European Turbo needs 6 GB.
        assertEquals(
            packFor("fr"),
            migrateSavedModelKey("large-v3-turbo-q5", catalogKeys, "fr", 3072)
        )
        // Build without sherpa models: the old answers stay.
        assertEquals("small-q5", migrateSavedModelKey("large-v3-turbo-q5", listOf("small-q5"), "zh", 8192))
        assertEquals("small-q5", migrateSavedModelKey("large-v3-turbo-q5", listOf("small-q5"), "fr", 3072))
        // A saved Global Mini stays in the Play catalog (the startup switch moves it, not this).
        assertEquals("small-q5", migrateSavedModelKey("small-q5", catalogKeys, "en", 8192))
        // Keys still in the catalog are kept as-is (including English Turbo).
        assertEquals(
            "parakeet-tdt-v2",
            migrateSavedModelKey("parakeet-tdt-v2", catalogKeys, "en", 8192)
        )
        // Blank key -> the recommended model for the language (Turbo from 6 GB).
        assertEquals(
            "parakeet-tdt-v2",
            migrateSavedModelKey("", catalogKeys, "en", 8192)
        )
        // When the recommended model is not available (F-Droid --no-sherpa build),
        // fall back to the first available model instead of an impossible key.
        assertEquals(
            "small-q5",
            migrateSavedModelKey("parakeet-tdt-v3", listOf("small-q5"), "de", 8192)
        )
    }

    @Test
    fun savedRemovedLanguageFallsBackToEnglishAndNeverCrashes() {
        // A removed language migrates to English, and then the model migration
        // recommends English Flash — exactly what MainActivity composes.
        val savedLanguage = "ar"
        val normalized = normalizeToVerifiedLanguageCode(savedLanguage)
        assertEquals("en", normalized)
        assertEquals(
            "parakeet-tdt-v2",
            migrateSavedModelKey("large-v3-turbo-q5", catalogKeys, normalized, 8192)
        )
        assertEquals(
            "parakeet-110m-en",
            migrateSavedModelKey("large-v3-turbo-q5", catalogKeys, normalized, 4096)
        )
        listOf("he", "ms", "", "unknown-code").forEach { code ->
            assertEquals("en", normalizeToVerifiedLanguageCode(code))
        }
        // Never crashes on odd inputs.
        assertEquals("small-q5", migrateSavedModelKey("  ", emptyList(), "  ", 0L))
    }

    // ------------------------------------------------------------------ EQ-H7 (Play build)

    private val euroKeys = listOf("es", "de", "it", "pt", "fr", "nl", "pl", "ru", "uk", "bg", "sk", "fi", "cs", "hr", "ro")
    private val globalMiniOnly = listOf("zh", "ja", "ko", "vi", "id")

    @Test
    fun playBuildRecommendsFlashUnderSixGbAndTurboFromSixGb() {
        // 4 GB phone: English Flash. 8 GB phone: English Turbo. Unknown memory counts as 4 GB.
        assertEquals("parakeet-110m-en", recommendedVerifiedModelKey(4096L, sherpaAvailable = true))
        assertEquals("parakeet-tdt-v2", recommendedVerifiedModelKey(8192L, sherpaAvailable = true))
        assertEquals("parakeet-110m-en", recommendedVerifiedModelKey(0L, sherpaAvailable = true))
        assertEquals("parakeet-110m-en", recommendedVerifiedModelKey(3072L, sherpaAvailable = true))
        // A "6 GB" phone reports about 5,300 MB: still a 6 GB phone.
        assertEquals("parakeet-tdt-v2", recommendedVerifiedModelKey(5300L, sherpaAvailable = true))
        assertEquals("parakeet-tdt-v2", recommendedVerifiedModelKey(6144L, sherpaAvailable = true))
        assertEquals("parakeet-110m-en", recommendedModelKeyForLanguage("en", 4096L, catalogKeys))
        assertEquals("parakeet-tdt-v2", recommendedModelKeyForLanguage("en", 8192L, catalogKeys))
        // Never Global Mini, for any language and any memory.
        val allRam = listOf(0L, 2048L, 3072L, 4096L, 5120L, 6144L, 8192L, 16384L)
        (EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES + listOf("xx", "AUTO", "")).forEach { code ->
            allRam.forEach { ram ->
                assertTrue(
                    "$code/$ram",
                    recommendedModelKeyForLanguage(code, ram, catalogKeys) != "small-q5"
                )
            }
        }
        euroKeys.forEach { code ->
            allRam.forEach { ram ->
                // European Turbo only where it is the better one and the phone is sold with 6 GB (unknown counts as 4).
                val turbo = !TinyAsrCatalog.isFirstChoice(code) && soldMemoryGb(ram) >= 6
                val expected = if (turbo) "parakeet-tdt-v3" else packFor(code)
                assertEquals("$code/$ram", expected, recommendedModelKeyForLanguage(code, ram, catalogKeys))
            }
        }
    }

    @Test
    fun catalogRecommendedFlagFollowsThePlayRecommendation() {
        val on4Gb = curateVerifiedMobileModels(emptyList(), 4096L, includeSherpaModels = true)
        val on8Gb = curateVerifiedMobileModels(emptyList(), 8192L, includeSherpaModels = true)
        assertEquals(listOf("parakeet-110m-en"), on4Gb.filter { it.recommended }.map { it.key })
        assertEquals(listOf("parakeet-tdt-v2"), on8Gb.filter { it.recommended }.map { it.key })
        // The F-Droid catalog has Global Mini only and no recommended flag, as before.
        val foss = curateVerifiedMobileModels(emptyList(), 8192L, includeSherpaModels = false)
        assertEquals(listOf("small-q5"), foss.map { it.key })
        assertFalse(foss.any { it.recommended })
    }

    @Test
    fun playLanguageListHasEveryLanguageThatHasAModel() {
        val languages = FallbackEqhoEngine().listLanguages()
        val tinyOnly = listOf("mk", "sr", "sl", "lt", "lv", "tr", "hu", "et", "sq", "bs", "az", "th", "lo", "fa", "ur")
        assertEquals(tinyOnly, EqhoVerifiedCatalog.TINY_ONLY_LANGUAGE_CODES)
        val play = filterLanguagesForPicker(languages, "", 8192L, catalogKeys).map { it.code }
        assertEquals(EqhoVerifiedCatalog.OFFERED_LANGUAGE_CODES, play)
        assertEquals((listOf("en") + euroKeys + globalMiniOnly + tinyOnly).toSet(), play.toSet())
        // The packs need 2 GB, so a 3 GB phone gets every language too.
        assertEquals(play, filterLanguagesForPicker(languages, "", 3000L, catalogKeys).map { it.code })
        // Without the packs the old rules stay: no Asian languages, none of the six, and below 6 GB only English.
        val noPacks = catalogKeys.filterNot(TinyAsrCatalog::isTinyModelKey)
        assertEquals(play - globalMiniOnly.toSet() - tinyOnly.toSet(), filterLanguagesForPicker(languages, "", 8192L, noPacks).map { it.code })
        assertEquals(listOf("en"), filterLanguagesForPicker(languages, "", 3000L, noPacks).map { it.code })
        // A build without sherpa models, or no keys given, lists all 18 as before.
        assertEquals(18, filterLanguagesForPicker(languages, "", 8192L, listOf("small-q5")).size)
        assertEquals(18, filterLanguagesForPicker(languages, "", 8192L).size)
    }

    @Test
    fun globalMiniIsNeverListedInThePlayPickersUnlessItIsActive() {
        val models = curateVerifiedMobileModels(emptyList(), 8192L, includeSherpaModels = true)
        val mini = models.first { it.key == "small-q5" }
        val offered = isGlobalMiniOffered(catalogKeys)
        assertFalse(offered)
        assertFalse(isModelListedInUi(mini, "en", installed = true, isActive = false, globalMiniOffered = offered))
        assertFalse(isModelListedInUi(mini, "de", installed = false, isActive = false, globalMiniOffered = offered))
        // Active: never orphaned.
        assertTrue(isModelListedInUi(mini, "en", installed = true, isActive = true, globalMiniOffered = offered))
        // The F-Droid build still lists it, and the old default stays.
        assertTrue(isGlobalMiniOffered(listOf("small-q5")))
        assertTrue(isModelListedInUi(mini, "ko", installed = false, isActive = false, globalMiniOffered = true))
        assertTrue(isModelListedInUi(mini, "ko", installed = false, isActive = false))

        assertEquals(
            listOf("parakeet-110m-en", "parakeet-tdt-v2", "parakeet-tdt-v3") + TinyAsrCatalog.PACKS.map { it.key },
            offeredModels(models, "parakeet-110m-en").map { it.key }
        )
        assertEquals(4 + TinyAsrCatalog.PACKS.size, offeredModels(models, "small-q5").size)
        assertEquals(1, offeredModels(curateVerifiedMobileModels(emptyList(), 8192L, false), "").size)
    }

    @Test
    fun suitabilityAdviceNeverPointsToGlobalMiniInThePlayBuild() {
        val models = curateVerifiedMobileModels(emptyList(), 8192L, includeSherpaModels = true).associateBy { it.key }
        val french = LanguageInfo("fr", "French", "Turbo best")
        val korean = LanguageInfo("ko", "Korean", "Verified")
        // English-only model with French: European Turbo is named by its quality label (High quality).
        val frWarning = evaluateModelLanguageSuitability(french, models.getValue("parakeet-110m-en"), catalogKeys)!!
        assertTrue(frWarning.body.contains("High quality"))
        assertFalse(frWarning.body.contains("Global Mini"))
        assertTrue(frWarning.suggestSwitchModel)
        // Korean has its pack, and European Turbo does not know Korean.
        val koWarning = evaluateModelLanguageSuitability(korean, models.getValue("parakeet-tdt-v3"), catalogKeys)!!
        assertFalse(koWarning.body.contains("Global Mini"))
        assertTrue(koWarning.body.contains("Light"))
        assertTrue(koWarning.suggestSwitchModel)
        // A pack warns for a language outside of it, and is quiet for its own.
        val koreanPack = models.getValue(packFor("ko"))
        assertTrue(evaluateModelLanguageSuitability(french, koreanPack, catalogKeys)!!.body.contains("High quality"))
        assertNull(evaluateModelLanguageSuitability(korean, koreanPack, catalogKeys))
        // The old advice stays in a build without sherpa models.
        val old = evaluateModelLanguageSuitability(french, models.getValue("parakeet-110m-en"))!!
        assertTrue(old.body.contains("Light"))
    }

    @Test
    fun blankModelKeyIsNamedAfterTheRecommendedModelNotGlobalMini() {
        assertEquals("English Flash", friendlyModelNameForKey("  "))
    }

    // ------------------------------------------------------------------ startup switch

    private val twoInstalled = listOf("small-q5", "parakeet-110m-en", "parakeet-tdt-v2", "parakeet-tdt-v3")

    @Test
    fun startupSwitchMovesGlobalMiniToTheBestInstalledParakeetModelForTheLanguage() {
        // English: English Turbo beats English Flash when both are installed (8 GB phone).
        assertEquals(
            ActiveModelSwitch("parakeet-tdt-v2", DictationQuality.HIGH),
            startupSwitchFromGlobalMini("small-q5", "en", twoInstalled, catalogKeys, 8192L)
        )
        // Only Flash installed: Flash.
        assertEquals(
            ActiveModelSwitch("parakeet-110m-en", DictationQuality.STANDARD),
            startupSwitchFromGlobalMini("small-q5", "en", listOf("small-q5", "parakeet-110m-en"), catalogKeys, 8192L)
        )
        // A 4 GB phone cannot hold English Turbo even when it is somehow installed.
        assertEquals(
            ActiveModelSwitch("parakeet-110m-en", DictationQuality.STANDARD),
            startupSwitchFromGlobalMini("small-q5", "en", twoInstalled, catalogKeys, 4096L)
        )
        // A phone too slow for the Turbo models keeps to Flash.
        assertEquals(
            ActiveModelSwitch("parakeet-110m-en", DictationQuality.STANDARD),
            startupSwitchFromGlobalMini("small-q5", "en", twoInstalled, catalogKeys, 8192L, PhoneProfile(8, 4, 1500))
        )
        // German: European Turbo (High quality).
        assertEquals(
            ActiveModelSwitch("parakeet-tdt-v3", DictationQuality.HIGH),
            startupSwitchFromGlobalMini(" SMALL-Q5 ", "de", twoInstalled, catalogKeys, 8192L)
        )
    }

    @Test
    fun startupSwitchLeavesTheSettingAloneInEveryOtherCase() {
        // No Parakeet model installed: keep Global Mini until one is downloaded.
        assertNull(startupSwitchFromGlobalMini("small-q5", "en", listOf("small-q5"), catalogKeys, 8192L))
        // Installed model is for another language (English Flash while the language is German).
        assertNull(startupSwitchFromGlobalMini("small-q5", "de", listOf("parakeet-110m-en"), catalogKeys, 8192L))
        // A language without a model in the Play build.
        assertNull(startupSwitchFromGlobalMini("small-q5", "ko", twoInstalled, catalogKeys, 8192L))
        // The active model is not Global Mini.
        assertNull(startupSwitchFromGlobalMini("parakeet-110m-en", "en", twoInstalled, catalogKeys, 8192L))
        assertNull(startupSwitchFromGlobalMini("", "en", twoInstalled, catalogKeys, 8192L))
        // A build without sherpa models never switches.
        assertNull(startupSwitchFromGlobalMini("small-q5", "en", twoInstalled, listOf("small-q5"), 8192L))
    }
}
