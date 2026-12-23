package xyz.damt.eqho.ui.onboarding

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingDemoCaptionsTest {
    private val twoSentences = Regex("[.?!]\\s+[A-Za-z]")

    @Test
    fun everyCaptionLineIsOneSentence() {
        for (step in PAGE1_CAPTIONS + PAGE2_CAPTIONS + PAGE3_CAPTIONS) {
            for (line in step) {
                assertFalse("Caption holds two sentences: $line", twoSentences.containsMatchIn(line))
            }
        }
    }

    @Test
    fun everyCaptionStepHasText() {
        for (step in PAGE1_CAPTIONS + PAGE2_CAPTIONS + PAGE3_CAPTIONS) {
            assertTrue(step.isNotEmpty())
            for (line in step) assertTrue(line.isNotBlank())
        }
    }
}
