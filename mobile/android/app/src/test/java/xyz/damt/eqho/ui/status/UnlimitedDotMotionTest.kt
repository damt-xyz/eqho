package xyz.damt.eqho.ui.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class UnlimitedDotMotionTest {
    @Test
    fun startsAndEndsAsTheDotAndStandsAsTheSignInBetween() {
        assertEquals(0f, UnlimitedDotMotion.open(0f), 0f)
        assertEquals(0f, UnlimitedDotMotion.open(UnlimitedDotMotion.TOTAL_S), 0f)
        val middle = UnlimitedDotMotion.MELT_S + UnlimitedDotMotion.STAY_S / 2
        for (t in listOf(middle - UnlimitedDotMotion.STAY_S / 2.1f, middle, middle + UnlimitedDotMotion.STAY_S / 2.1f)) {
            // Exactly 1: while the sign stands still, the dot asks for fewer pictures.
            assertEquals("the whole sign at $t", 1f, UnlimitedDotMotion.open(t), 0f)
        }
    }

    @Test
    fun theDotIsAsBigAsTheOneEveryoneHas() {
        val unit = 22f / 2 / UnlimitedDotMotion.OPEN_REACH
        assertEquals(StatusPopupLayoutSpec.statusDotSize.value / 2, UnlimitedDotMotion.reach(0f) * unit, 0.2f)
        assertEquals("the sign fills its place", 11f, UnlimitedDotMotion.reach(1f) * unit, 0.0001f)
    }

    @Test
    fun theLeftSideOfTheShapeStaysInPlaceWhenTheDotOpens() {
        // `DOT_REST` in `sign_ffi.rs`: where the dot lies in the picture of the sign.
        assertEquals(-0.63f, UnlimitedDotMotion.reach(0f) - UnlimitedDotMotion.reach(0.01f), 0.0001f)
    }

    @Test
    fun nothingJumps() {
        var t = 0f
        while (t < UnlimitedDotMotion.TOTAL_S) {
            val change = UnlimitedDotMotion.open(t + 1f / 60f) - UnlimitedDotMotion.open(t)
            assertTrue("jumps at $t", abs(change) < 0.03f)
            t += 1f / 60f
        }
    }
}
