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

    @Test
    fun theRestingDotGoesThroughAllItsPicturesInOrder() {
        // It can start anywhere, also exactly between two pictures and after hours.
        for (start in listOf(1.2f, 10.5f * UnlimitedDotMotion.REST_STEP_S, 3.7f, 20_000f)) {
            var clock = start
            var step = UnlimitedDotMotion.restStep(clock)
            val seen = mutableSetOf(step)
            repeat(UnlimitedDotMotion.REST_STEPS * 3) {
                clock = UnlimitedDotMotion.afterRest(clock)
                val next = UnlimitedDotMotion.restStep(clock)
                assertEquals("skips or repeats a picture", (step + 1) % UnlimitedDotMotion.REST_STEPS, next)
                step = next
                seen += next
            }
            assertEquals(UnlimitedDotMotion.REST_STEPS, seen.size)
        }
        assertEquals("one round in about seven seconds", 7f, UnlimitedDotMotion.LOOP_S, 0.05f)
    }
}
