package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingPagesTest {
    @Test
    fun playFlavorHasSevenPagesEndingWithStats() {
        val pages = onboardingPages(isFoss = false)
        assertEquals(7, pages.size)
        assertEquals(OnboardingPage.HOW, pages.first())
        assertEquals(OnboardingPage.KEYBOARD, pages[1])
        assertEquals(OnboardingPage.AUDIO, pages[2])
        assertEquals(OnboardingPage.PERMISSIONS, pages[3])
        assertEquals(OnboardingPage.MODEL, pages[4])
        assertEquals(OnboardingPage.TRY, pages[5])
        assertEquals(OnboardingPage.STATS, pages.last())
    }

    @Test
    fun fossFlavorHasNoStatsPage() {
        val pages = onboardingPages(isFoss = true)
        assertEquals(6, pages.size)
        assertEquals(OnboardingPage.TRY, pages.last())
    }
}
