package xyz.damt.eqho.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.models.ModelFileSetValidator
import xyz.damt.eqho.ui.DictationQuality
import xyz.damt.eqho.ui.EqhoVerifiedCatalog
import xyz.damt.eqho.ui.filterLanguagesForPicker
import xyz.damt.eqho.ui.qualityForModel
import xyz.damt.eqho.ui.qualityOptionsForLanguage
import xyz.damt.eqho.ui.recommendedModelKeyForLanguage
import xyz.damt.eqho.ui.resolveDictationModelKeyForLanguage
import java.io.File

class TinyAsrCatalogTest {
    private val allKeys = listOf("small-q5") + FolderModels.modelSpecs().map { it.key }
    private val packKeys = TinyAsrCatalog.PACKS.map { it.key }

    /** The desktop app and Android must download the same files. */
    @Test
    fun packsAreTheOnesInTheSharedRustList() {
        val rust = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "rust/apps/eqho/eqho-core/src/tinypacks.rs") }.first { it.isFile }.readText()
        assertTrue(rust.contains("TINY_REVISION: &str = \"${TinyAsrCatalog.REVISION}\""))
        for (spec in TinyAsrCatalog.modelSpecs()) {
            val pack = requireNotNull(TinyAsrCatalog.packForKey(spec.key))
            val entry = rust.substringAfter("tiny_pack!(\n        \"${pack.name}\",").substringBefore("\n    )").replace("_", "")
            for (language in pack.languages) assertTrue("${pack.name} $language", entry.contains("\"$language\""))
            assertTrue(pack.name, entry.contains("${pack.modelBytes},"))
            assertTrue(pack.name, entry.contains("\"${pack.sha256}\""))
            val (model, detector) = spec.onnxFiles
            assertEquals("${pack.name}.tzf.gz", model.filename)
            assertTrue(rust.contains("\"${detector.sha256}\""))
            assertNull(ModelFileSetValidator.validate(spec.key, spec.onnxFiles))
            assertTrue("${pack.name} is ${spec.sizeMb} MB", spec.sizeMb in 28..45)
        }
    }

    @Test
    fun everyOfferedLanguageButEnglishHasExactlyOnePack() {
        for (code in EqhoVerifiedCatalog.OFFERED_LANGUAGE_CODES - "en") {
            assertEquals(code, 1, TinyAsrCatalog.PACKS.count { code in it.languages })
        }
        assertNull(TinyAsrCatalog.packForLanguage("en"))
    }

    @Test
    fun betterPackIsHighQualityAndTheOnlyChoice() {
        for (code in listOf("hr", "cs", "sk", "bg", "fi", "ro", "pl")) {
            val option = qualityOptionsForLanguage(code, 0L, allKeys).single()
            assertEquals(code, DictationQuality.HIGH, option.quality)
            assertTrue(code, option.modelKey in packKeys)
            assertEquals("High quality", qualityForModel(option.modelKey))
            assertEquals(option.modelKey, recommendedModelKeyForLanguage(code, 12_000L, allKeys))
        }
    }

    @Test
    fun otherLanguagesChooseBetweenSmallAndEuropeanTurbo() {
        for (code in listOf("de", "es", "it", "pt", "fr", "nl", "ru", "uk")) {
            val (light, high) = qualityOptionsForLanguage(code, 0L, allKeys)
            assertEquals(DictationQuality.STANDARD, light.quality)
            assertTrue(code, light.modelKey in packKeys)
            assertEquals(SherpaOnnxCatalog.PARAKEET_TDT_V3, high.modelKey)
        }
        assertEquals(SherpaOnnxCatalog.PARAKEET_TDT_V3, recommendedModelKeyForLanguage("de", 12_000L, allKeys))
        // Equally good, so the small one.
        assertTrue(recommendedModelKeyForLanguage("uk", 12_000L, allKeys) in packKeys)
        // A phone with 4 GB cannot run European Turbo.
        assertTrue(recommendedModelKeyForLanguage("de", 3_720L, allKeys) in packKeys)
    }

    @Test
    fun asianLanguagesAndSmallPhonesGetSpeech() {
        val engine = FallbackEqhoEngine()
        for (code in listOf("zh", "ja", "ko", "vi", "id")) {
            val option = qualityOptionsForLanguage(code, 0L, allKeys).single()
            assertTrue(code, option.modelKey in packKeys)
            // The desktop app has something better for Chinese and Japanese, so it is Light there and here.
            val quality = if (code == "zh" || code == "ja") DictationQuality.STANDARD else DictationQuality.HIGH
            assertEquals(code, quality, option.quality)
        }
        val onSmallPhone = filterLanguagesForPicker(engine.listLanguages(), "", 2_800L, allKeys).map { it.code }
        assertEquals(EqhoVerifiedCatalog.OFFERED_LANGUAGE_CODES, onSmallPhone)
    }

    @Test
    fun aPhoneWithEuropeanTurboKeepsDictatingUntilThePackIsThere() {
        fun modelFor(vararg installed: String) = resolveDictationModelKeyForLanguage(
            "hr", SherpaOnnxCatalog.PARAKEET_TDT_V3, allKeys, installed.toList(), 12_000L
        )
        val pack = requireNotNull(TinyAsrCatalog.packForLanguage("hr")).key
        assertEquals(SherpaOnnxCatalog.PARAKEET_TDT_V3, modelFor(SherpaOnnxCatalog.PARAKEET_TDT_V3))
        assertEquals(pack, modelFor(pack))
        assertNull(modelFor(SherpaOnnxCatalog.PARAKEET_TDT_V2))
    }

    @Test
    fun aPackIsToldTheLanguage() {
        val balkan = requireNotNull(TinyAsrCatalog.packForLanguage("hr")).key
        assertEquals("bg", TinyAsrCatalog.languageFor(balkan, "bg", "hr"))
        assertEquals("hr", TinyAsrCatalog.languageFor(balkan, "auto", "hr"))
        assertTrue(TinyAsrCatalog.languageFor(balkan, "auto", "de") in listOf("bg", "hr"))
        assertEquals("auto", TinyAsrCatalog.languageFor(SherpaOnnxCatalog.PARAKEET_TDT_V3, "auto", "hr"))
        assertFalse(TinyAsrCatalog.isTinyModelKey("tiny-q5"))
    }

    @Test
    fun recordingsGoToTheModelThatRecognisesTheLanguage() {
        val pack = requireNotNull(TinyAsrCatalog.packForLanguage("hr")).key
        val turbo = SherpaOnnxCatalog.PARAKEET_TDT_V3
        val flash = SherpaOnnxCatalog.PARAKEET_110M_EN
        assertEquals(turbo, TinyAsrCatalog.recordingModelKey("", pack, listOf(pack, turbo)))
        assertEquals(pack, TinyAsrCatalog.recordingModelKey("", pack, listOf(pack, flash)))
        // The own choice on the Audio tab and an English dictation model stay as they are.
        assertEquals(pack, TinyAsrCatalog.recordingModelKey(pack, pack, listOf(pack, turbo)))
        assertEquals(flash, TinyAsrCatalog.recordingModelKey("", flash, listOf(flash, turbo)))
    }
}
