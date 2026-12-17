package xyz.damt.eqho.ime.keyboard

/** Shift modes of the keyboard. */
enum class ShiftMode {
    OFF,
    /** Armed by a shift tap or auto-capitalize; returns to OFF after one character. */
    ONE_SHOT,
    /** Armed by a second tap or a long press; stays on. */
    CAPS_LOCK
}

/**
 * Pure shift / caps-lock state machine.
 *
 * Transitions:
 * - tap: OFF -> ONE_SHOT -> CAPS_LOCK -> OFF (double tap reaches CAPS_LOCK)
 * - long press: OFF or ONE_SHOT -> CAPS_LOCK
 * - one committed character: ONE_SHOT -> OFF (CAPS_LOCK stays)
 * - [autoCapitalize] hook: arms ONE_SHOT when the caller says the next
 *   character should be capitalized; never downgrades CAPS_LOCK.
 *
 * Holds no typed text, only the mode.
 */
class ShiftState {

    var mode: ShiftMode = ShiftMode.OFF
        private set

    val isShifted: Boolean
        get() = mode != ShiftMode.OFF

    val isCapsLocked: Boolean
        get() = mode == ShiftMode.CAPS_LOCK

    /** Handles a tap on the shift key; returns the new mode. */
    fun onShiftTap(): ShiftMode {
        mode = when (mode) {
            ShiftMode.OFF -> ShiftMode.ONE_SHOT
            ShiftMode.ONE_SHOT -> ShiftMode.CAPS_LOCK
            ShiftMode.CAPS_LOCK -> ShiftMode.OFF
        }
        return mode
    }

    /** Handles a long press on the shift key; always ends in CAPS_LOCK. */
    fun onShiftLongPress(): ShiftMode {
        mode = ShiftMode.CAPS_LOCK
        return mode
    }

    /**
     * Called after exactly one character was committed. ONE_SHOT auto-returns
     * to OFF; CAPS_LOCK stays armed.
     */
    fun onCharacterCommitted(): ShiftMode {
        if (mode == ShiftMode.ONE_SHOT) {
            mode = ShiftMode.OFF
        }
        return mode
    }

    /**
     * Auto-capitalize hook. When [shouldCapitalize] is true and no shift is
     * armed, arms ONE_SHOT so the next character is capitalized. A user's
     * explicit shift or caps lock is never downgraded or extended.
     */
    fun autoCapitalize(shouldCapitalize: Boolean): ShiftMode {
        if (shouldCapitalize && mode == ShiftMode.OFF) {
            mode = ShiftMode.ONE_SHOT
        }
        return mode
    }

    fun reset() {
        mode = ShiftMode.OFF
    }
}
