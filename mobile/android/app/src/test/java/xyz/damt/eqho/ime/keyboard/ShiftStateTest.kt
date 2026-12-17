package xyz.damt.eqho.ime.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShiftStateTest {

    @Test
    fun tapCyclesOffOneShotCapsLockOff() {
        val state = ShiftState()
        assertEquals(ShiftMode.OFF, state.mode)

        assertEquals(ShiftMode.ONE_SHOT, state.onShiftTap())
        assertTrue(state.isShifted)
        assertFalse(state.isCapsLocked)

        assertEquals(ShiftMode.CAPS_LOCK, state.onShiftTap())
        assertTrue(state.isCapsLocked)

        assertEquals(ShiftMode.OFF, state.onShiftTap())
        assertFalse(state.isShifted)
    }

    @Test
    fun longPressReachesCapsLockFromOff() {
        val state = ShiftState()
        assertEquals(ShiftMode.CAPS_LOCK, state.onShiftLongPress())
        assertTrue(state.isCapsLocked)
    }

    @Test
    fun longPressReachesCapsLockFromOneShot() {
        val state = ShiftState()
        state.onShiftTap()
        assertEquals(ShiftMode.CAPS_LOCK, state.onShiftLongPress())
    }

    @Test
    fun longPressKeepsCapsLock() {
        val state = ShiftState()
        state.onShiftLongPress()
        assertEquals(ShiftMode.CAPS_LOCK, state.onShiftLongPress())
    }

    @Test
    fun oneShotAutoReturnsToOffAfterOneCharacter() {
        val state = ShiftState()
        state.onShiftTap()
        assertEquals(ShiftMode.OFF, state.onCharacterCommitted())
        assertFalse(state.isShifted)
    }

    @Test
    fun capsLockSurvivesCharacterCommit() {
        val state = ShiftState()
        state.onShiftLongPress()
        state.onCharacterCommitted()
        assertEquals(ShiftMode.CAPS_LOCK, state.mode)
        state.onCharacterCommitted()
        assertEquals(ShiftMode.CAPS_LOCK, state.mode)
    }

    @Test
    fun characterCommitIsANoOpWhenOff() {
        val state = ShiftState()
        assertEquals(ShiftMode.OFF, state.onCharacterCommitted())
    }

    @Test
    fun autoCapitalizeArmsOneShotFromOff() {
        val state = ShiftState()
        assertEquals(ShiftMode.ONE_SHOT, state.autoCapitalize(true))
        assertTrue(state.isShifted)
        // Behaves like a normal one-shot: consumed by the next character.
        assertEquals(ShiftMode.OFF, state.onCharacterCommitted())
    }

    @Test
    fun autoCapitalizeFalseNeverArmsShift() {
        val state = ShiftState()
        assertEquals(ShiftMode.OFF, state.autoCapitalize(false))
        assertFalse(state.isShifted)
    }

    @Test
    fun autoCapitalizeNeverDowngradesExplicitShift() {
        val state = ShiftState()
        state.onShiftTap()
        assertEquals(ShiftMode.ONE_SHOT, state.autoCapitalize(false))
        assertEquals(ShiftMode.ONE_SHOT, state.autoCapitalize(true))
    }

    @Test
    fun autoCapitalizeNeverTouchesCapsLock() {
        val state = ShiftState()
        state.onShiftLongPress()
        assertEquals(ShiftMode.CAPS_LOCK, state.autoCapitalize(false))
        assertEquals(ShiftMode.CAPS_LOCK, state.autoCapitalize(true))
    }

    @Test
    fun resetReturnsToOff() {
        val state = ShiftState()
        state.onShiftLongPress()
        state.reset()
        assertEquals(ShiftMode.OFF, state.mode)
    }
}
