package xyz.damt.eqho.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationSessionGateTest {

    @Test
    fun gateStartsFreeAndAcceptsTheIme() {
        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.IME))
        assertTrue(DictationSessionGate.isHeldBy(DictationSessionGate.Owner.IME))
        assertFalse(DictationSessionGate.isFree())

        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        assertTrue(DictationSessionGate.isFree())
    }

    @Test
    fun secondSurfaceIsRejectedWhileTheFirstIsDictating() {
        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        DictationSessionGate.release(DictationSessionGate.Owner.OVERLAY)

        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.IME))
        // The overlay must never start a second session on top of the IME one.
        assertFalse(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.OVERLAY))

        // And symmetrically the other way around.
        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.OVERLAY))
        assertFalse(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.IME))

        DictationSessionGate.release(DictationSessionGate.Owner.OVERLAY)
    }

    @Test
    fun sameOwnerCanRetryAndReleaseNeverDropsTheOtherOwner() {
        DictationSessionGate.release(DictationSessionGate.Owner.OVERLAY)
        DictationSessionGate.release(DictationSessionGate.Owner.IME)

        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.OVERLAY))
        // Retrying on the same surface (e.g. tapping the bubble again) is allowed.
        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.OVERLAY))

        // Releasing the IME must not free the gate held by the overlay.
        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        assertFalse(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.IME))

        DictationSessionGate.release(DictationSessionGate.Owner.OVERLAY)
        assertTrue(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.IME))
        DictationSessionGate.release(DictationSessionGate.Owner.IME)
    }

    @Test
    fun noneNeverAcquires() {
        DictationSessionGate.release(DictationSessionGate.Owner.IME)
        DictationSessionGate.release(DictationSessionGate.Owner.OVERLAY)
        assertFalse(DictationSessionGate.tryAcquire(DictationSessionGate.Owner.NONE))
    }
}
