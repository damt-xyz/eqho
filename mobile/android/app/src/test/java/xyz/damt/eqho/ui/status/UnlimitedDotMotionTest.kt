package xyz.damt.eqho.ui.status

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlimitedDotMotionTest {
    @Test
    fun startsAndEndsAsTheDotAndStandsAsTheSignInBetween() {
        assertEquals(0f, UnlimitedDotMotion.morph(0f), 0.0001f)
        assertEquals(0f, UnlimitedDotMotion.morph(UnlimitedDotMotion.TOTAL_S), 0.0001f)
        for (t in listOf(UnlimitedDotMotion.OPEN_S, UnlimitedDotMotion.OPEN_S + UnlimitedDotMotion.STAY_S)) {
            assertEquals("the whole sign at $t", 1f, UnlimitedDotMotion.morph(t), 0.0001f)
        }
    }

    @Test
    fun theDotIsAsBigAsTheOneEveryoneHas() {
        val unit = 22f / 2 / UnlimitedDotMotion.OPEN_REACH
        assertEquals(StatusPopupLayoutSpec.statusDotSize.value / 2, UnlimitedDotMotion.reach(0f) * unit, 0.2f)
        assertEquals("the sign fills its place", 11f, UnlimitedDotMotion.reach(1f) * unit, 0.0001f)
    }

    @Test
    fun nothingJumps() {
        var t = 0f
        while (t < UnlimitedDotMotion.TOTAL_S) {
            val here = UnlimitedDotMotion.morph(t)
            assertTrue("jumps at $t", abs(UnlimitedDotMotion.morph(t + 1f / 60f) - here) < 0.08f)
            assertTrue("leaves its range at $t", here in -0.0001f..1.06f)
            t += 1f / 60f
        }
    }
}
