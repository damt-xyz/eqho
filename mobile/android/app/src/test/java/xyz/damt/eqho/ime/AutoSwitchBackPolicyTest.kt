package xyz.damt.eqho.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSwitchBackPolicyTest {

    @Test
    fun switchesBackOnlyWhenEnabledAndNoKeyWasTyped() {
        assertTrue(AutoSwitchBackPolicy.shouldSwitchBack(autoSwitchBackEnabled = true, keysTypedInSession = 0))
        // Upgrading users with the setting on are never thrown out mid-message.
        assertFalse(AutoSwitchBackPolicy.shouldSwitchBack(autoSwitchBackEnabled = true, keysTypedInSession = 1))
        assertFalse(AutoSwitchBackPolicy.shouldSwitchBack(autoSwitchBackEnabled = true, keysTypedInSession = 42))
        // Setting off: never switch back.
        assertFalse(AutoSwitchBackPolicy.shouldSwitchBack(autoSwitchBackEnabled = false, keysTypedInSession = 0))
    }
}
