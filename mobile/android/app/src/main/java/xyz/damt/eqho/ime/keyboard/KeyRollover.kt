package xyz.damt.eqho.ime.keyboard

/**
 * Keeps fast two-thumb typing in order.
 *
 * Keys type on release so that a long press can do something else. When the next finger lands
 * before the previous one lifts, waiting for each release would type the letters in the order the
 * fingers left the glass ("teh" for "the"). So a new touch first finishes the key still held.
 *
 * Main thread only, like the touch events that drive it.
 */
class KeyRollover {

    /** One finger on one key, until it is finished (typed) or dropped (held, slid away). */
    class Press internal constructor(internal val onTap: () -> Unit)

    private var held: Press? = null

    /** A finger landed on a key: types the key still held, then tracks this one. */
    fun down(onTap: () -> Unit): Press {
        finishHeld()
        return Press(onTap).also { held = it }
    }

    /** Types the key still held, if any. For keys that act on touch, like backspace. */
    fun finishHeld() {
        held?.let(::finish)
    }

    /** The finger lifted: types the key unless a later touch or a long press already settled it. */
    fun finish(press: Press) {
        if (drop(press)) press.onTap()
    }

    /** Settles the key without typing it. Returns false when it was settled before. */
    fun drop(press: Press): Boolean {
        if (held !== press) return false
        held = null
        return true
    }
}
