package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.damt.eqho.engine.SherpaOnnxCatalog

/**
 * Speed / accuracy meter ratings, measured on a Snapdragon 865, 2026-12-17.
 * (speed, accuracy) on a 1..5 scale; unknown keys hide the bars.
 */
class ModelSpeedAccuracyTest {

    @Test
    fun ratingsMatchTheMeasuredTable() {
        // English flash: Parakeet 110M — very fast, high accuracy.
        assertEquals(5 to 4, modelSpeedAccuracyRating(SherpaOnnxCatalog.PARAKEET_110M_EN))
        assertEquals(5 to 4, modelSpeedAccuracyRating(SherpaOnnxCatalog.MOONSHINE_BASE_EN))
        assertEquals(4 to 5, modelSpeedAccuracyRating(SherpaOnnxCatalog.PARAKEET_TDT_V2))
        assertEquals(4 to 5, modelSpeedAccuracyRating(SherpaOnnxCatalog.PARAKEET_TDT_V3))
        assertEquals(3 to 3, modelSpeedAccuracyRating("base.en-q5"))
        assertEquals(2 to 4, modelSpeedAccuracyRating("small.en-q5"))
        assertEquals(2 to 3, modelSpeedAccuracyRating("small-q5"))
        assertEquals(1 to 5, modelSpeedAccuracyRating("large-v3-turbo-q5"))
    }

    @Test
    fun unknownKeysHideTheBars() {
        assertNull(modelSpeedAccuracyRating("tiny-q5_1.1"))
        assertNull(modelSpeedAccuracyRating("some-unknown-model"))
        assertNull(modelSpeedAccuracyRating(""))
    }

    @Test
    fun meterWordsMatchTheScale() {
        assertEquals("Very slow", modelSpeedWord(1))
        assertEquals("Slow", modelSpeedWord(2))
        assertEquals("Medium", modelSpeedWord(3))
        assertEquals("Fast", modelSpeedWord(4))
        assertEquals("Very fast", modelSpeedWord(5))

        assertEquals("Basic", modelAccuracyWord(1))
        assertEquals("Fair", modelAccuracyWord(2))
        assertEquals("Good", modelAccuracyWord(3))
        assertEquals("High", modelAccuracyWord(4))
        assertEquals("Very high", modelAccuracyWord(5))
    }

    @Test
    fun onlyParakeetV3CarriesTheLanguageNote() {
        assertEquals(
            "Accuracy depends on the language.",
            modelAccuracyLanguageNote(SherpaOnnxCatalog.PARAKEET_TDT_V3)
        )
        assertNull(modelAccuracyLanguageNote(SherpaOnnxCatalog.PARAKEET_TDT_V2))
        assertNull(modelAccuracyLanguageNote("small.en-q5"))
        assertNull(modelAccuracyLanguageNote("large-v3-turbo-q5"))
    }
}
