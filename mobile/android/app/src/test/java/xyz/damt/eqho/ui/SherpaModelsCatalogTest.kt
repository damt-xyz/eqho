package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.FallbackEqhoEngine
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import java.util.Locale

class SherpaModelsCatalogTest {

    private val engine = FallbackEqhoEngine()
    private val languages: List<LanguageInfo> = engine.listLanguages()

    private fun models() = curateVerifiedMobileModels(engine.listMobileModels(6144L), 6144L, includeSherpaModels = true)

    @Test
    fun catalogContainsTheFourSherpaModelsNextToWhisper() {
        val models = models()
        val keys = models.map { it.key }
        // Whisper models stay untouched and first
        assertTrue(keys.containsAll(listOf("small.en-q5", "base.en-q5", "small-q5", "large-v3-turbo-q5")))
        assertTrue(keys.containsAll(SherpaOnnxCatalog.SHERPA_MODEL_KEYS))
        assertEquals(8, models.size)
    }

    @Test
    fun sherpaModelsAreHiddenWhenTheNativeLibraryIsNotPackaged() {
        // --no-sherpa builds (F-Droid) package no libsherpa-onnx-jni.so: the four sherpa
        // models disappear from the curated list, the Whisper catalog is untouched.
        val curated = curateVerifiedMobileModels(engine.listMobileModels(6144L), 6144L, includeSherpaModels = false)
        assertEquals(
            listOf("small.en-q5", "base.en-q5", "small-q5", "large-v3-turbo-q5"),
            curated.map { it.key }
        )
    }

    @Test
    fun downloadUrlsArePinnedToAnExactCommitNeverResolveMain() {
        SherpaOnnxCatalog.SHERPA_MODEL_KEYS.forEach { key ->
            SherpaOnnxCatalog.specForKey(key)!!.onnxFiles.forEach { file ->
                assertTrue(file.url.startsWith("https://huggingface.co/"))
                assertFalse("URL must not use resolve/main: ${file.url}", file.url.contains("/resolve/main/"))
                val commit = file.url.substringAfter("/resolve/", "").substringBefore('/')
                assertTrue("URL must pin a 40-hex commit: ${file.url}", commit.length == 40 && commit.all { it.isDigit() || it in 'a'..'f' })
            }
        }
    }

    @Test
    fun englishOnlyComesFromTheCatalogNotOnlyFromDotEnKeys() {
        // Parakeet 110M/v2 carry no ".en" in their keys but are English-only in the catalog.
        assertTrue(EqhoVerifiedCatalog.isEnglishOnlyModelKey(SherpaOnnxCatalog.PARAKEET_110M_EN))
        assertTrue(EqhoVerifiedCatalog.isEnglishOnlyModelKey(SherpaOnnxCatalog.PARAKEET_TDT_V2))
        assertTrue(EqhoVerifiedCatalog.isEnglishOnlyModelKey(SherpaOnnxCatalog.MOONSHINE_BASE_EN))
        // Parakeet v3 is multilingual
        assertFalse(EqhoVerifiedCatalog.isEnglishOnlyModelKey(SherpaOnnxCatalog.PARAKEET_TDT_V3))
        // Whisper rules unchanged
        assertTrue(EqhoVerifiedCatalog.isEnglishOnlyModelKey("small.en-q5"))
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
        // v3 outside its 13 languages, same rule.
        assertFalse(isModelVisibleForLanguage(v3, "zh"))
        assertTrue(isModelListedInUi(v3, "zh", installed = true, isActive = false))
        assertTrue(isModelListedInUi(v3, "zh", installed = false, isActive = true))
        // Visible-for-language models stay listed regardless.
        val englishMini = byKey.getValue("small.en-q5")
        assertTrue(isModelListedInUi(englishMini, "en", installed = false, isActive = false))
    }

    @Test
    fun sherpaModelsUseDesktopNamingAndAreNeverRecommended() {
        val byKey = models().associateBy { it.key }
        assertEquals("Compact · Parakeet 110M", byKey.getValue("parakeet-110m-en").name)
        assertEquals("Fast · Moonshine Base", byKey.getValue("moonshine-base.en").name)
        assertEquals("Best · Parakeet v2", byKey.getValue("parakeet-tdt-v2").name)
        assertEquals("Best · Parakeet v3", byKey.getValue("parakeet-tdt-v3").name)
        assertEquals("Very fast English with punctuation.", byKey.getValue("parakeet-110m-en").description)
        assertEquals("Light and snappy English.", byKey.getValue("moonshine-base.en").description)
        assertEquals("Top English accuracy.", byKey.getValue("parakeet-tdt-v2").description)
        assertEquals("Fast dictation in 13 European languages.", byKey.getValue("parakeet-tdt-v3").description)
        // Whisper stays the recommended model; no sherpa model ever takes that role.
        models().filter { SherpaOnnxCatalog.isSherpaModelKey(it.key) }.forEach {
            assertFalse(it.recommended)
        }
        assertTrue(models().first { it.recommended }.let { !SherpaOnnxCatalog.isSherpaModelKey(it.key) })
    }

    @Test
    fun bigParakeetModelsRequire6GbRamLikeTheExistingGatingStyle() {
        val byKey = models().associateBy { it.key }
        assertEquals(6144L, byKey.getValue("parakeet-tdt-v2").ramRequirementMb)
        assertEquals(6144L, byKey.getValue("parakeet-tdt-v3").ramRequirementMb)
        // File sets are complete, sizes match the sum of verified files, URLs are HF-only
        SherpaOnnxCatalog.SHERPA_MODEL_KEYS.forEach { key ->
            val spec = SherpaOnnxCatalog.specForKey(key)!!
            assertTrue(spec.onnxFiles.isNotEmpty())
            spec.onnxFiles.forEach { file ->
                assertTrue(file.url.startsWith("https://huggingface.co/"))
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
        val moonshine = byKey.getValue("moonshine-base.en")
        val v2 = byKey.getValue("parakeet-tdt-v2")
        listOf(parakeet, moonshine, v2).forEach { model ->
            assertTrue(isModelVisibleForLanguage(model, "en"))
            assertFalse(isModelVisibleForLanguage(model, "de"))
            assertFalse(isModelVisibleForLanguage(model, "es"))
        }
    }

    @Test
    fun parakeetV3ShowsOnlyForIts13EuropeanLanguages() {
        val v3 = models().first { it.key == SherpaOnnxCatalog.PARAKEET_TDT_V3 }
        assertEquals(13, v3.languages.size)
        SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.forEach { code ->
            assertTrue("v3 must be visible for $code", isModelVisibleForLanguage(v3, code))
        }
        // Outside the 13: hidden
        listOf("zh", "ja", "ko", "vi", "id", "ar", "tr", "ms").forEach { code ->
            assertFalse("v3 must be hidden for $code", isModelVisibleForLanguage(v3, code))
        }
    }

    @Test
    fun whisperModelVisibilityIsUnchanged() {
        val byKey = models().associateBy { it.key }
        // English-only Whisper models show for English, hide for other languages (existing rule)
        val englishMini = byKey.getValue("small.en-q5")
        assertTrue(isModelVisibleForLanguage(englishMini, "en"))
        assertFalse(isModelVisibleForLanguage(englishMini, "de"))
        // Multilingual Whisper models always show
        val globalCompact = byKey.getValue("small-q5")
        val globalTurbo = byKey.getValue("large-v3-turbo-q5")
        listOf("en", "de", "zh", "ru").forEach { code ->
            assertTrue(isModelVisibleForLanguage(globalCompact, code))
            assertTrue(isModelVisibleForLanguage(globalTurbo, code))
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
            SherpaOnnxCatalog.MOONSHINE_BASE_EN,
            SherpaOnnxCatalog.PARAKEET_TDT_V2
        ).forEach { key ->
            assertEquals(listOf("en"), supportedLanguagesForModel(key, languages).map { it.code })
        }
    }

    @Test
    fun languageLabelsCoverSherpaModels() {
        assertEquals("EN", modelCompactLanguageLabel("parakeet-110m-en"))
        assertEquals("EN", modelCompactLanguageLabel("moonshine-base.en"))
        assertEquals("13 lang", modelCompactLanguageLabel("parakeet-tdt-v3"))
        assertEquals("English only", modelLanguageCountLabel("parakeet-110m-en"))
        assertEquals("13 European languages", modelLanguageCountLabel("parakeet-tdt-v3"))
        assertEquals("Compact · Parakeet 110M", friendlyModelNameForKey("parakeet-110m-en"))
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
        assertFalse(SherpaOnnxCatalog.isSherpaModelKey("small.en-q5"))
        assertFalse(SherpaOnnxCatalog.isSherpaModelKey("parakeet-999m"))
    }
}
