package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingPagesTest {
    @Test
    fun playFlavorHasSixPagesEndingWithStats() {
        val pages = onboardingPages(isFoss = false)
        assertEquals(6, pages.size)
        assertEquals(OnboardingPage.HOW, pages.first())
        assertEquals(OnboardingPage.KEYBOARD, pages[1])
        assertEquals(OnboardingPage.PERMISSIONS, pages[2])
        assertEquals(OnboardingPage.MODEL, pages[3])
        assertEquals(OnboardingPage.TRY, pages[4])
        assertEquals(OnboardingPage.STATS, pages.last())
    }

    @Test
    fun fossFlavorHasNoStatsPage() {
        val pages = onboardingPages(isFoss = true)
        assertEquals(5, pages.size)
        assertEquals(OnboardingPage.TRY, pages.last())
    }
}
