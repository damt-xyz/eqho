package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.engine.SherpaOnnxCatalog

class ModelsTabCopyTest {

    @Test
    fun tagsMatchTheDesign() {
        assertEquals("EN", modelRowTag(SherpaOnnxCatalog.PARAKEET_110M_EN))
        assertEquals("EN", modelRowTag(SherpaOnnxCatalog.PARAKEET_TDT_V2))
        assertNull(modelRowTag("small-q5"))
        assertNull(modelRowTag(SherpaOnnxCatalog.PARAKEET_TDT_V3))
    }

    @Test
    fun languageCountsMoveToTheMetaLine() {
        assertEquals("18 languages", modelRowLanguageCount("small-q5"))
        assertEquals("13 languages", modelRowLanguageCount(SherpaOnnxCatalog.PARAKEET_TDT_V3))
        assertNull(modelRowLanguageCount(SherpaOnnxCatalog.PARAKEET_110M_EN))
        assertNull(modelRowLanguageCount(SherpaOnnxCatalog.PARAKEET_TDT_V2))
    }

    @Test
    fun descriptionsMatchTheDesign() {
        assertEquals("Fast everyday dictation across many languages.", modelRowDescription("small-q5"))
        assertEquals(
            "Fast, accurate dictation for European languages.",
            modelRowDescription(SherpaOnnxCatalog.PARAKEET_TDT_V3)
        )
        assertEquals(
            "Very fast English with punctuation.",
            modelRowDescription(SherpaOnnxCatalog.PARAKEET_110M_EN)
        )
    }

    @Test
    fun detailsPanelShowsTheSizeLineForAllFourModels() {
        val models = curateVerifiedMobileModels(
            rawModels = emptyList(),
            deviceRamMb = 8192,
            includeSherpaModels = false
        ) + SherpaOnnxCatalog.modelSpecs()
        assertEquals(4, models.size)
        models.forEach { model ->
            assertEquals("${model.sizeMb} MB", modelDetailSizeLabel(model.sizeMb))
        }
        assertEquals("181 MB", modelDetailSizeLabel(181))
    }

    @Test
    fun everyCuratedModelCarriesAMeterRating() {
        val models = curateVerifiedMobileModels(
            rawModels = emptyList(),
            deviceRamMb = 8192,
            includeSherpaModels = false
        ) + SherpaOnnxCatalog.modelSpecs()
        assertEquals(4, models.size)
        models.forEach { model ->
            val rating = modelSpeedAccuracyRating(model.key)
            requireNotNull(rating) { "No rating for ${model.key}" }
            assertTrue(rating.first in 1..5)
            assertTrue(rating.second in 1..5)
        }
    }

    @Test
    fun activeRowsKeepTheirStateBesideTheInUseMeta() {
        assertEquals("In use · 42%", modelRowMetaText(isActiveRow = true, stateText = "42%"))
        assertEquals("In use · Queued…", modelRowMetaText(isActiveRow = true, stateText = "Queued…"))
        assertEquals(
            "In use · Download failed",
            modelRowMetaText(isActiveRow = true, stateText = "Download failed")
        )
        assertEquals("42%", modelRowMetaText(isActiveRow = false, stateText = "42%"))
        assertEquals("Download failed", modelRowMetaText(isActiveRow = false, stateText = "Download failed"))
    }
}
