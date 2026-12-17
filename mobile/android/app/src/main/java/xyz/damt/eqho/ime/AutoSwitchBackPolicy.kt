package xyz.damt.eqho.ime

/**
 * Pure decision for "switch back after dictating". Upgrading users may still
 * have the voice-era setting enabled; never yank them out of a message they
 * are actively typing in — switch back only when not a single key was typed
 * in this input session.
 */
object AutoSwitchBackPolicy {

    /**
     * True when the keyboard should switch back to the previous input method
     * after a committed dictation: the setting is on AND no key was typed
     * since the input view was last shown.
     */
    fun shouldSwitchBack(autoSwitchBackEnabled: Boolean, keysTypedInSession: Int): Boolean =
        autoSwitchBackEnabled && keysTypedInSession == 0
}
