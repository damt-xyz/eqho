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
import xyz.damt.eqho.ui.defaultQualityForLanguage
import xyz.damt.eqho.ui.qualityDescription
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
    fun europeanLanguagesOfferTheSmallAndTheBigModel() {
        val smallFirst = listOf("bg", "cs", "fi", "hr", "pl", "ro", "ru", "sk", "uk")
        for (code in smallFirst + listOf("de", "es", "it", "pt", "fr", "nl")) {
            val (light, high) = qualityOptionsForLanguage(code, 0L, allKeys)
            assertEquals(DictationQuality.STANDARD, light.quality)
            assertTrue(code, light.modelKey in packKeys)
            assertEquals("Light", qualityForModel(light.modelKey))
            assertEquals(DictationQuality.HIGH, high.quality)
            assertEquals(SherpaOnnxCatalog.PARAKEET_TDT_V3, high.modelKey)
            // The big one is the default only where it made fewer mistakes, and only there it says so.
            val first = if (code in smallFirst) light else high
            assertEquals(code, first.modelKey, recommendedModelKeyForLanguage(code, 12_000L, allKeys))
            assertEquals(code, first.quality, defaultQualityForLanguage(code, 12_000L, allKeys))
            assertEquals(code, if (code in smallFirst) "Larger file" else "Most accurate", qualityDescription(true, code))
            assertEquals(code, "Smaller file", qualityDescription(false, code))
            // A phone with 4 GB cannot run European Turbo.
            assertEquals(code, light.modelKey, recommendedModelKeyForLanguage(code, 3_720L, allKeys))
        }
    }

    @Test
    fun languagesWithoutABigModelAndSmallPhonesGetSpeech() {
        val engine = FallbackEqhoEngine()
        for (code in listOf("zh", "ja", "ko", "vi", "id") + EqhoVerifiedCatalog.TINY_ONLY_LANGUAGE_CODES) {
            val option = qualityOptionsForLanguage(code, 0L, allKeys).single()
            assertTrue(code, option.modelKey in packKeys)
            assertEquals(code, DictationQuality.STANDARD, option.quality)
            assertEquals(code, "Fast and small", qualityDescription(false, code))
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
        assertTrue(TinyAsrCatalog.languageFor(balkan, "auto", "de") in listOf("bg", "sr", "hr", "bs", "sl", "mk"))
        assertEquals("auto", TinyAsrCatalog.languageFor(SherpaOnnxCatalog.PARAKEET_TDT_V3, "auto", "hr"))
        assertFalse(TinyAsrCatalog.isTinyModelKey("tiny-q5"))
    }

    @Test
    fun aPackIsNeverUsedForALanguageItDoesNotKnow() {
        val balkan = requireNotNull(TinyAsrCatalog.packForLanguage("bs")).key
        val albanian = requireNotNull(TinyAsrCatalog.packForLanguage("sq")).key
        assertEquals(albanian, TinyAsrCatalog.keyForLanguage(balkan, "sq"))
        assertEquals(balkan, TinyAsrCatalog.keyForLanguage(balkan, "hr"))
        assertEquals("no language known", balkan, TinyAsrCatalog.keyForLanguage(balkan, ""))
        val turbo = SherpaOnnxCatalog.PARAKEET_TDT_V3
        assertEquals(turbo, TinyAsrCatalog.keyForLanguage(turbo, "sq"))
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
