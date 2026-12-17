package xyz.damt.eqho.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class EqhoSliderFormatTest {

    @Test
    fun pauseLengthFormatsAsOneDecimalSeconds() {
        assertEquals("0.5 s", formatSliderSeconds(0.5f))
        assertEquals("0.9 s", formatSliderSeconds(0.95f))
        assertEquals("1.0 s", formatSliderSeconds(1.0f))
        assertEquals("1.5 s", formatSliderSeconds(1.5f))
        assertEquals("2.5 s", formatSliderSeconds(2.5f))
    }

    @Test
    fun percentLabelHasNoDecimals() {
        assertEquals("50%", formatSliderPercent(50))
        assertEquals("60%", formatSliderPercent(60))
        assertEquals("100%", formatSliderPercent(100))
        assertEquals("200%", formatSliderPercent(200))
    }

    @Test
    fun micSensitivityMapsToWholePercent() {
        assertEquals(50, micSensitivityPercent(0.5f))
        assertEquals(60, micSensitivityPercent(0.6f))
        assertEquals(100, micSensitivityPercent(1.0f))
        assertEquals(140, micSensitivityPercent(1.4f))
        assertEquals(200, micSensitivityPercent(2.0f))
    }
}
