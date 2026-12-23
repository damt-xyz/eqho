package xyz.damt.eqho.ime

import java.util.concurrent.atomic.AtomicReference

/**
 * Process-wide gate that ensures the IME keyboard and the floating overlay
 * never run dictation sessions at the same time. Both surfaces live in the
 * same process and build their own [DictationSessionController] around one
 * shared speech engine and microphone, so single-session ownership has to be
 * coordinated outside of them.
 */
object DictationSessionGate {

    /** Who currently owns dictation; [NONE] means no session is recording. */
    enum class Owner { NONE, IME, OVERLAY }

    private val activeOwner = AtomicReference(Owner.NONE)

    /** True when no surface is dictating. */
    fun isFree(): Boolean = activeOwner.get() == Owner.NONE

    /** True when [owner] currently holds the gate. */
    fun isHeldBy(owner: Owner): Boolean = activeOwner.get() == owner

    /**
     * Tries to acquire the gate for [owner]. Succeeds when the gate is free or
     * already held by the same owner (retry on the same surface); fails while
     * the other surface is dictating, so the second session never starts.
     */
    fun tryAcquire(owner: Owner): Boolean {
        if (owner == Owner.NONE) return false
        while (true) {
            val current = activeOwner.get()
            if (current == owner) return true
            if (current != Owner.NONE) return false
            if (activeOwner.compareAndSet(current, owner)) return true
        }
    }

    /** Releases the gate only when [owner] holds it; never drops the other owner. */
    fun release(owner: Owner) {
        activeOwner.compareAndSet(owner, Owner.NONE)
    }
}
