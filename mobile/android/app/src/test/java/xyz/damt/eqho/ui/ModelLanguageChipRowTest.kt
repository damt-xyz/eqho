package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure decision behind ModelLanguageChipRow (EQ-G4): side by side only when
 * both chips fit at their natural single-line widths plus the gap, otherwise
 * stacked — so the model name is never cut. The crash itself ("measure() may
 * not be called multiple times on the same Measurable") is a layout-time
 * invariant, guarded by the single-measure rewrite; this test pins the
 * geometry decision it drives.
 */
class ModelLanguageChipRowTest {

    private val spacing = 6

    @Test
    fun `both chips fit exactly - side by side`() {
        assertTrue(
            modelLanguageRowFitsSideBySide(
                modelIdealWidthPx = 200,
                languageIdealWidthPx = 100,
                spacingPx = spacing,
                availableWidthPx = 306
            )
        )
    }

    @Test
    fun `one pixel over - stacked`() {
        assertFalse(
            modelLanguageRowFitsSideBySide(
                modelIdealWidthPx = 200,
                languageIdealWidthPx = 100,
                spacingPx = spacing,
                availableWidthPx = 305
            )
        )
    }

    @Test
    fun `both chips tiny - side by side`() {
        assertTrue(
            modelLanguageRowFitsSideBySide(
                modelIdealWidthPx = 40,
                languageIdealWidthPx = 40,
                spacingPx = spacing,
                availableWidthPx = 360
            )
        )
    }

    @Test
    fun `long model name with english chip - stacked on narrow screens`() {
        // "Whisper Medium (F16)" style width plus "English" at 360 dp minus padding.
        assertFalse(
            modelLanguageRowFitsSideBySide(
                modelIdealWidthPx = 320,
                languageIdealWidthPx = 90,
                spacingPx = spacing,
                availableWidthPx = 330
            )
        )
    }

    @Test
    fun `zero width chips still honor the gap`() {
        assertFalse(
            modelLanguageRowFitsSideBySide(
                modelIdealWidthPx = 0,
                languageIdealWidthPx = 0,
                spacingPx = spacing,
                availableWidthPx = spacing - 1
            )
        )
        assertTrue(
            modelLanguageRowFitsSideBySide(
                modelIdealWidthPx = 0,
                languageIdealWidthPx = 0,
                spacingPx = spacing,
                availableWidthPx = spacing
            )
        )
    }

    @Test
    fun bothChipsAreEquallyWideUnlessOneNeedsMore() {
        assertEquals(147, languageChipWidth(100, 90, 6, 300))
        assertEquals(180, languageChipWidth(100, 180, 6, 300))
        assertEquals(94, languageChipWidth(200, 90, 6, 300))
    }
}
