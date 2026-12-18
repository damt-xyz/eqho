package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.FallbackEqhoEngine
import xyz.damt.eqho.engine.SherpaOnnxCatalog

/**
 * EQ-H1 catalog contract: exactly 4 models, exactly 18 languages, and the
 * recommendation-by-language table (including low-RAM and unknown-RAM phones),
 * plus the safe fallback for settings saved by older dev builds.
 */
class ModelCatalogAndRecommendationTest {

    private val catalogKeys: List<String> =
        curateVerifiedMobileModels(emptyList(), deviceRamMb = 8192, includeSherpaModels = true)
            .map { it.key }

    @Test
    fun catalogOffersExactlyTheFourVerifiedModels() {
        assertEquals(
            listOf("parakeet-110m-en", "parakeet-tdt-v2", "small-q5", "parakeet-tdt-v3"),
            EqhoVerifiedCatalog.VERIFIED_MODEL_KEYS
        )
        assertEquals(4, catalogKeys.size)
        assertEquals(EqhoVerifiedCatalog.VERIFIED_MODEL_KEYS.toSet(), catalogKeys.toSet())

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

        val curated = curateUltraCleanLanguages(FallbackEqhoEngine().listLanguages())
        assertEquals(EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES, curated.map { it.code })
        // Removed languages are gone everywhere and never offered again.
        listOf("ar", "tr", "ms").forEach { removed ->
            assertFalse(curated.any { it.code == removed })
            assertEquals("en", normalizeToVerifiedLanguageCode(removed))
        }
    }

    @Test
    fun recommendationTable_matchesEveryLanguageRow() {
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
            assertEquals("parakeet-110m-en", recommendedVerifiedModelKey(ram))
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

        // German on a 4 GB phone -> Global Mini; from 6 GB and on unknown-RAM phones
        // -> European Turbo.
        assertEquals("small-q5", recommendedModelKeyForLanguage("de", 4096L))
        assertEquals("parakeet-tdt-v3", recommendedModelKeyForLanguage("de", 6144L))
        assertEquals("parakeet-tdt-v3", recommendedModelKeyForLanguage("de", 0L))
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
        // Saved "Global Balanced" + Mandarin -> Global Mini.
        assertEquals(
            "small-q5",
            migrateSavedModelKey("large-v3-turbo-q5", catalogKeys, "zh", 8192)
        )
        // Saved "English Light" + Korean on a low-RAM phone -> Global Mini.
        assertEquals(
            "small-q5",
            migrateSavedModelKey("moonshine-base.en", catalogKeys, "ko", 3072)
        )
        // A saved European language on a 3 GB phone recommends Global Mini, not European Turbo.
        assertEquals(
            "small-q5",
            migrateSavedModelKey("large-v3-turbo-q5", catalogKeys, "fr", 3072)
        )
        // Keys still in the catalog are kept as-is (including English Turbo).
        assertEquals(
            "parakeet-tdt-v2",
            migrateSavedModelKey("parakeet-tdt-v2", catalogKeys, "en", 8192)
        )
        // Blank key -> the recommended model for the language.
        assertEquals(
            "parakeet-110m-en",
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
            "parakeet-110m-en",
            migrateSavedModelKey("large-v3-turbo-q5", catalogKeys, normalized, 8192)
        )
        listOf("tr", "ms", "hr", "", "unknown-code").forEach { code ->
            assertEquals("en", normalizeToVerifiedLanguageCode(code))
        }
        // Never crashes on odd inputs.
        assertEquals("small-q5", migrateSavedModelKey("  ", emptyList(), "  ", 0L))
    }
}
