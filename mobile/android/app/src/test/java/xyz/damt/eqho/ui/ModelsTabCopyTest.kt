package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelsTabCopyTest {

    @Test
    fun sizeLineShowsInstallState() {
        assertEquals("181 MB", modelRowSizeLine(181, installed = false, active = false, failed = false))
        assertEquals("181 MB · Installed", modelRowSizeLine(181, installed = true, active = false, failed = false))
        assertEquals("181 MB · Installed, active", modelRowSizeLine(181, installed = true, active = true, failed = false))
        assertEquals("56 MB · Download failed", modelRowSizeLine(56, installed = false, active = false, failed = true))
    }

    @Test
    fun tagsAndDescriptionsMatchTheDesign() {
        assertEquals("EN", modelRowTag("small.en-q5"))
        assertEquals("11 languages", modelRowTag("small-q5"))
        assertEquals("21 languages", modelRowTag("large-v3-turbo-q5"))
        assertEquals("Fast, great everyday accuracy", modelRowDescription("small.en-q5"))
        assertEquals("Best accuracy, needs a newer phone", modelRowDescription("large-v3-turbo-q5"))
    }
}
