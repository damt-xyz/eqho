package xyz.damt.eqho

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.entitlement.EqhoFeature
import xyz.damt.eqho.entitlement.FreeEditionEntitlementProvider

class EntitlementProviderTest {

    @Test
    fun freeAndProEntitlementsGateOnlyUnlimitedWeeklyMinutes() {
        val proProvider = FreeEditionEntitlementProvider(initialPro = true)
        assertEquals(true, proProvider.isPro.value)
        for (feature in EqhoFeature.entries) {
            assertTrue("Expected $feature unlocked for Unlimited", proProvider.hasFeature(feature))
        }

        val freeProvider = FreeEditionEntitlementProvider(initialPro = false)
        assertEquals(false, freeProvider.isPro.value)
        assertTrue(freeProvider.hasFeature(EqhoFeature.OFFLINE_DICTATION))
        assertTrue(freeProvider.hasFeature(EqhoFeature.VOICE_KEYBOARD))
        assertTrue(freeProvider.hasFeature(EqhoFeature.MODEL_MANAGER))
        assertTrue(freeProvider.hasFeature(EqhoFeature.HISTORY))
        assertEquals(false, freeProvider.hasFeature(EqhoFeature.UNLIMITED_WEEKLY_MINUTES))
    }
}
