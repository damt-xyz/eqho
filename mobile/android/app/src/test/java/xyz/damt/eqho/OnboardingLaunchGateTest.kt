package xyz.damt.eqho

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EQ-H3: the onboarding guide opens automatically only on the very first launch.
 * `onboardingDone` is marked the moment the guide is first shown, so it doubles as
 * "the guide has been shown once" — leaving halfway never replays it.
 */
class OnboardingLaunchGateTest {

    @Test
    fun firstLaunchShowsTheGuide() {
        assertTrue(
            shouldShowOnboarding(onboardingShownOnce = false, forceOnboarding = false)
        )
    }

    @Test
    fun secondLaunchAfterLeavingHalfwayGoesStraightToTheApp() {
        assertFalse(
            shouldShowOnboarding(onboardingShownOnce = true, forceOnboarding = false)
        )
    }

    @Test
    fun forceOnboardingStillShowsTheGuide() {
        assertTrue(
            shouldShowOnboarding(onboardingShownOnce = true, forceOnboarding = true)
        )
    }

    @Test
    fun forceOnboardingWinsEvenOnAFreshInstall() {
        assertTrue(
            shouldShowOnboarding(onboardingShownOnce = false, forceOnboarding = true)
        )
    }
}
