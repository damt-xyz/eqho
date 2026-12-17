package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.damt.eqho.engine.SherpaOnnxCatalog

class ModelsTabCopyTest {

    @Test
    fun installStateSuffixMatchesTheDesign() {
        assertNull(modelRowInstallStateSuffix(installed = false, active = false, failed = false))
        assertEquals("Installed", modelRowInstallStateSuffix(installed = true, active = false, failed = false))
        assertEquals("Installed, active", modelRowInstallStateSuffix(installed = true, active = true, failed = false))
        assertEquals("Download failed", modelRowInstallStateSuffix(installed = false, active = false, failed = true))
    }

    @Test
    fun tagsAndDescriptionsMatchTheDesign() {
        assertEquals("EN", modelRowTag("small.en-q5"))
        assertEquals("11 languages", modelRowTag("small-q5"))
        assertEquals("21 languages", modelRowTag("large-v3-turbo-q5"))
        assertEquals("Fast, great everyday accuracy", modelRowDescription("small.en-q5"))
        assertEquals("Best accuracy, needs a newer phone", modelRowDescription("large-v3-turbo-q5"))
    }

    @Test
    fun detailsPanelShowsTheSizeRowForAllEightModels() {
        val models = curateVerifiedMobileModels(
            rawModels = emptyList(),
            deviceRamMb = 8192,
            includeSherpaModels = false
        ) + SherpaOnnxCatalog.modelSpecs()
        assertEquals(8, models.size)
        models.forEach { model ->
            assertEquals("${model.sizeMb} MB", modelDetailSizeLabel(model.sizeMb))
        }
        assertEquals("181 MB", modelDetailSizeLabel(181))
    }

    @Test
    fun detailsPanelFileRowShowsOnlyTheFileNameOrCount() {
        val whisperModels = curateVerifiedMobileModels(
            rawModels = emptyList(),
            deviceRamMb = 8192,
            includeSherpaModels = false
        )
        whisperModels.forEach { model ->
            val file = modelDetailFileLabel(model)
            assertEquals(model.ggmlFilename, file)
            assertFalse(file.contains('/'))
            assertFalse(file.contains("MB"))
        }

        val expectedCounts = mapOf(
            SherpaOnnxCatalog.PARAKEET_110M_EN to "4 files",
            SherpaOnnxCatalog.MOONSHINE_BASE_EN to "3 files",
            SherpaOnnxCatalog.PARAKEET_TDT_V2 to "4 files",
            SherpaOnnxCatalog.PARAKEET_TDT_V3 to "4 files"
        )
        SherpaOnnxCatalog.modelSpecs().forEach { model ->
            val file = modelDetailFileLabel(model)
            assertEquals(expectedCounts[model.key], file)
            assertFalse(file.contains('/'))
            assertFalse(file.contains("MB"))
        }
    }
}
