package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceMemoryTest {

    @Test
    fun realReadingsMapToTheSoldSize() {
        val expected = mapOf(
            1_700L to 2, 2_700L to 3, 3_300L to 3, 3_482L to 4, 3_700L to 4, 3_900L to 4,
            5_000L to 4, 5_222L to 6, 5_500L to 6, 5_900L to 6, 7_300L to 8, 7_700L to 8,
            11_510L to 12, 15_500L to 16
        )
        expected.forEach { (mb, gb) -> assertEquals("$mb MB", gb, soldMemoryGb(mb)) }
    }

    @Test
    fun unknownReadingFallsBackToFourGb() {
        assertEquals(4, soldMemoryGb(0L))
        assertEquals(4, soldMemoryGb(-1L))
        assertEquals(4096L, soldMemoryMb(0L))
    }

    @Test
    fun tinyReadingIsBelowTheSmallestSize() {
        assertEquals(0, soldMemoryGb(500L))
    }

    @Test
    fun soldMemoryMbIsGbTimes1024() {
        assertEquals(6144L, soldMemoryMb(5_500L))
        assertEquals(12288L, soldMemoryMb(11_510L))
    }

    @Test
    fun phoneReporting3700MbQualifiesForFourGbModelButNotSixGb() {
        val ram = soldMemoryMb(3_700L)
        assertEquals(4096L, ram)
        assertEquals("small-q5", recommendedModelKeyForLanguage("de", ram))
        // Build without sherpa models (F-Droid): Global Mini runs on a 4 GB phone.
        assertEquals("small-q5", resolveModelKey("de", null, ram, setOf("small-q5")))
        // Play build: Global Mini is gone and European Turbo needs 6 GB, so German has no model.
        assertNull(resolveModelKey("de", null, ram, setOf("small-q5", "parakeet-tdt-v3")))
        assertEquals("parakeet-110m-en", recommendedVerifiedModelKey(ram, sherpaAvailable = true))
        assertFalse(qualityOptionsForLanguage("en", ram, setOf("parakeet-110m-en", "parakeet-tdt-v2")).any { it.modelKey == "parakeet-tdt-v2" })
        assertTrue(isMultilingualRamEligible(ram))
    }

    @Test
    fun phoneReporting5500MbQualifiesForSixGbModels() {
        val ram = soldMemoryMb(5_500L)
        assertEquals(6144L, ram)
        assertEquals("parakeet-tdt-v3", recommendedModelKeyForLanguage("de", ram))
        assertTrue(qualityOptionsForLanguage("en", ram, setOf("parakeet-110m-en", "parakeet-tdt-v2")).any { it.modelKey == "parakeet-tdt-v2" })
    }
}
