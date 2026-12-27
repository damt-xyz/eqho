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
import java.util.Locale

class SherpaModelsCatalogTest {

    private val engine = FallbackEqhoEngine()
    private val languages: List<LanguageInfo> = engine.listLanguages()

    private fun models() = curateVerifiedMobileModels(engine.listMobileModels(6144L), 6144L, includeSherpaModels = true)

    @Test
    fun catalogContainsTheThreeSherpaModelsNextToWhisper() {
        val models = models()
        val keys = models.map { it.key }
        // Global Mini (Whisper), the three sherpa Parakeet models and the TinyASR packs
        assertTrue(keys.contains("small-q5"))
        assertTrue(keys.containsAll(SherpaOnnxCatalog.SHERPA_MODEL_KEYS))
        assertEquals(4 + TinyAsrCatalog.PACKS.size, models.size)
        assertEquals(3, SherpaOnnxCatalog.SHERPA_MODEL_KEYS.size)
    }

    @Test
    fun sherpaModelsAreHiddenWhenTheNativeLibraryIsNotPackaged() {
        // --no-sherpa builds package no libsherpa-onnx-jni.so: the four sherpa
        // models disappear from the curated list, the Whisper catalog is untouched.
        val curated = curateVerifiedMobileModels(engine.listMobileModels(6144L), 6144L, includeSherpaModels = false)
        assertEquals(
            listOf("small-q5"),
            curated.map { it.key }
        )
    }

    @Test
    fun downloadUrlsAreGitHubFirstThenHuggingFacePinnedToAnExactCommitNeverResolveMain() {
        val releaseTags = mapOf(
            SherpaOnnxCatalog.PARAKEET_110M_EN to "english-flash-v1",
            SherpaOnnxCatalog.PARAKEET_TDT_V2 to "english-turbo-v1",
            SherpaOnnxCatalog.PARAKEET_TDT_V3 to "european-turbo-v1"
        )
        SherpaOnnxCatalog.SHERPA_MODEL_KEYS.forEach { key ->
            SherpaOnnxCatalog.specForKey(key)!!.onnxFiles.forEach { file ->
                // Primary host: our own GitHub release, one tag per model.
                assertTrue(
                    "GitHub release URL expected: ${file.url}",
                    file.url.startsWith("https://github.com/damt-xyz/eqho-models/releases/download/${releaseTags[key]}/")
                )
                // Fallback host: Hugging Face, exactly one URL per file. English Light has none,
                // because its only copy there belongs to a private user.
                if (key == SherpaOnnxCatalog.PARAKEET_110M_EN) {
                    assertTrue(file.fallbackUrls.isEmpty())
                    return@forEach
                }
                assertEquals(1, file.fallbackUrls.size)
                val hfUrl = file.fallbackUrls.single()
                assertTrue(hfUrl.startsWith("https://huggingface.co/csukuangfj/"))
                assertFalse("URL must not use resolve/main: $hfUrl", hfUrl.contains("/resolve/main/"))
                val commit = hfUrl.substringAfter("/resolve/", "").substringBefore('/')
                assertTrue("URL must pin a 40-hex commit: $hfUrl", commit.length == 40 && commit.all { it.isDigit() || it in 'a'..'f' })
                // Same file name on both hosts; the SHA-256 pins are host-independent.
                assertEquals(file.url.substringAfterLast('/'), hfUrl.substringAfterLast('/'))
            }
        }
    }

    @Test
    fun englishOnlyComesFromTheCatalogNotOnlyFromDotEnKeys() {
        // Parakeet 110M/v2 carry no ".en" in their keys but are English-only in the catalog.
        assertTrue(EqhoVerifiedCatalog.isEnglishOnlyModelKey(SherpaOnnxCatalog.PARAKEET_110M_EN))
        assertTrue(EqhoVerifiedCatalog.isEnglishOnlyModelKey(SherpaOnnxCatalog.PARAKEET_TDT_V2))
        // Parakeet v3 is multilingual
        assertFalse(EqhoVerifiedCatalog.isEnglishOnlyModelKey(SherpaOnnxCatalog.PARAKEET_TDT_V3))
        // Whisper rules unchanged
        assertTrue(EqhoVerifiedCatalog.isEnglishOnlyModelKey("tiny.en-q5"))
        assertFalse(EqhoVerifiedCatalog.isEnglishOnlyModelKey("small-q5"))
    }

    @Test
    fun installedOrActiveModelsAreAlwaysListedWhateverTheLanguage() {
        val byKey = models().associateBy { it.key }
        val parakeetEn = byKey.getValue(SherpaOnnxCatalog.PARAKEET_110M_EN)
        val v3 = byKey.getValue(SherpaOnnxCatalog.PARAKEET_TDT_V3)
        // Hidden for German by language, but listed once installed or active.
        assertFalse(isModelVisibleForLanguage(parakeetEn, "de"))
        assertFalse(isModelListedInUi(parakeetEn, "de", installed = false, isActive = false))
        assertTrue(isModelListedInUi(parakeetEn, "de", installed = true, isActive = false))
        assertTrue(isModelListedInUi(parakeetEn, "de", installed = false, isActive = true))
        // v3 outside its 16 languages, same rule.
        assertFalse(isModelVisibleForLanguage(v3, "zh"))
        assertTrue(isModelListedInUi(v3, "zh", installed = true, isActive = false))
        assertTrue(isModelListedInUi(v3, "zh", installed = false, isActive = true))
        // Visible-for-language models stay listed regardless.
        val globalMini = byKey.getValue("small-q5")
        assertTrue(isModelListedInUi(globalMini, "zh", installed = false, isActive = false))
    }

    @Test
    fun sherpaModelsUseQualityNamingAndOnlyTheRamBasedDefaultIsRecommended() {
        val byKey = models().associateBy { it.key }
        assertEquals("English Flash", byKey.getValue("parakeet-110m-en").name)
        assertEquals("English Turbo", byKey.getValue("parakeet-tdt-v2").name)
        assertEquals("European Turbo", byKey.getValue("parakeet-tdt-v3").name)
        assertEquals("Very fast English with punctuation.", byKey.getValue("parakeet-110m-en").description)
        assertEquals("Top English accuracy.", byKey.getValue("parakeet-tdt-v2").description)
        assertEquals(
            "Fast, accurate dictation for European languages.",
            byKey.getValue("parakeet-tdt-v3").description
        )
        // The default-recommended model depends on the sold memory (EQ-H7): English Turbo from
        // 6 GB (this catalog is built for 6144 MB), English Flash below. Global Mini never is.
        assertFalse(byKey.getValue("parakeet-110m-en").recommended)
        assertTrue(byKey.getValue("parakeet-tdt-v2").recommended)
        assertFalse(byKey.getValue("parakeet-tdt-v3").recommended)
        assertFalse(byKey.getValue("small-q5").recommended)
        assertEquals("parakeet-tdt-v2", models().single { it.recommended }.key)
        val onFourGb = curateVerifiedMobileModels(engine.listMobileModels(4096L), 4096L, includeSherpaModels = true)
        assertEquals("parakeet-110m-en", onFourGb.single { it.recommended }.key)
    }

    @Test
    fun bigParakeetModelsRequire6GbRamLikeTheExistingGatingStyle() {
        val byKey = models().associateBy { it.key }
        assertEquals(6144L, byKey.getValue("parakeet-tdt-v2").ramRequirementMb)
        assertEquals(6144L, byKey.getValue("parakeet-tdt-v3").ramRequirementMb)
        // File sets are complete, sizes match the sum of verified files, URLs are
        // GitHub-first
        SherpaOnnxCatalog.SHERPA_MODEL_KEYS.forEach { key ->
            val spec = SherpaOnnxCatalog.specForKey(key)!!
            assertTrue(spec.onnxFiles.isNotEmpty())
            spec.onnxFiles.forEach { file ->
                assertTrue(file.url.startsWith("https://github.com/damt-xyz/eqho-models/releases/download/"))
                assertTrue(file.fallbackUrls.all { it.startsWith("https://huggingface.co/") })
                assertTrue(file.bytes > 0L)
                assertEquals(64, file.sha256.length)
            }
            val expectedMb = Math.round(spec.onnxFiles.sumOf { it.bytes }.toDouble() / (1024.0 * 1024.0))
            assertEquals(expectedMb.toLong(), spec.sizeMb)
        }
    }

    @Test
    fun englishOnlySherpaModelsShowOnlyForEnglish() {
        val byKey = models().associateBy { it.key }
        val parakeet = byKey.getValue("parakeet-110m-en")
        val v2 = byKey.getValue("parakeet-tdt-v2")
        listOf(parakeet, v2).forEach { model ->
            assertTrue(isModelVisibleForLanguage(model, "en"))
            assertFalse(isModelVisibleForLanguage(model, "de"))
            assertFalse(isModelVisibleForLanguage(model, "es"))
        }
    }

    @Test
    fun parakeetV3ShowsOnlyForItsEnglishPlus15EuropeanLanguages() {
        val v3 = models().first { it.key == SherpaOnnxCatalog.PARAKEET_TDT_V3 }
        assertEquals(16, v3.languages.size)
        SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.forEach { code ->
            assertTrue("v3 must be visible for $code", isModelVisibleForLanguage(v3, code))
        }
        // Outside the 16: hidden
        listOf("zh", "ja", "ko", "vi", "id", "ar", "xx").forEach { code ->
            assertFalse("v3 must be hidden for $code", isModelVisibleForLanguage(v3, code))
        }
    }

    @Test
    fun whisperModelVisibilityIsUnchanged() {
        val byKey = models().associateBy { it.key }
        // The multilingual Whisper model always shows
        val globalMini = byKey.getValue("small-q5")
        listOf("en", "de", "zh", "ru", "fi").forEach { code ->
            assertTrue(isModelVisibleForLanguage(globalMini, code))
        }
    }

    @Test
    fun supportedLanguagesForSherpaModelsMatchTheirCatalog() {
        val v3Langs = supportedLanguagesForModel(SherpaOnnxCatalog.PARAKEET_TDT_V3, languages)
        assertEquals(SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.size, v3Langs.size)
        assertEquals(
            SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.toSet(),
            v3Langs.map { it.code }.toSet()
        )
        // English-only sherpa models list exactly English
        listOf(
            SherpaOnnxCatalog.PARAKEET_110M_EN,
            SherpaOnnxCatalog.PARAKEET_TDT_V2
        ).forEach { key ->
            assertEquals(listOf("en"), supportedLanguagesForModel(key, languages).map { it.code })
        }
        // Global Mini lists every one of the 18 verified languages
        val miniLangs = supportedLanguagesForModel("small-q5", languages)
        assertEquals(EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES, miniLangs.map { it.code })
    }

    @Test
    fun languageLabelsCoverEveryCatalogModel() {
        assertEquals("EN", modelCompactLanguageLabel("parakeet-110m-en"))
        assertEquals("EN", modelCompactLanguageLabel("parakeet-tdt-v2"))
        assertEquals("16 lang", modelCompactLanguageLabel("parakeet-tdt-v3"))
        assertEquals("FA", modelCompactLanguageLabel("tinyasr-fa"))
        assertEquals("2 lang", modelCompactLanguageLabel("tinyasr-tr-az"))
        assertEquals("2 lang", modelCompactLanguageLabel("tinyasr-lt-lv"))
        assertEquals("18 lang", modelCompactLanguageLabel("small-q5"))
        assertEquals("English only", modelLanguageCountLabel("parakeet-110m-en"))
        assertEquals("16 languages", modelLanguageCountLabel("parakeet-tdt-v3"))
        assertEquals("18 languages", modelLanguageCountLabel("small-q5"))
        assertEquals("English Flash", friendlyModelNameForKey("parakeet-110m-en"))
        assertEquals("Global Mini", friendlyModelNameForKey("small-q5"))
        assertEquals("European Turbo", friendlyModelNameForKey("parakeet-tdt-v3"))
    }

    @Test
    fun suitabilityWarnsWhenParakeetV3PairedWithUnsupportedLanguage() {
        val v3 = models().first { it.key == SherpaOnnxCatalog.PARAKEET_TDT_V3 }
        val german = languages.first { it.code == "de" }
        val mandarin = languages.first { it.code == "zh" }
        assertNull(evaluateModelLanguageSuitability(german, v3))
        val warning = evaluateModelLanguageSuitability(mandarin, v3)
        assertTrue(warning != null && warning.suggestSwitchModel)
    }

    @Test
    fun isSherpaModelKeyMatchesExactKeysOnly() {
        assertTrue(SherpaOnnxCatalog.isSherpaModelKey("parakeet-110m-en"))
        assertTrue(SherpaOnnxCatalog.isSherpaModelKey(" Parakeet-TDT-V3 ".lowercase(Locale.ROOT).trim()))
        assertFalse(SherpaOnnxCatalog.isSherpaModelKey("tiny.en-q5"))
        assertFalse(SherpaOnnxCatalog.isSherpaModelKey("parakeet-999m"))
    }
}
