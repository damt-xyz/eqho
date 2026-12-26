package xyz.damt.eqho.ui.status

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlimitedDotMotionTest {
    @Test
    fun startsAndEndsAsThePlainDot() {
        for (t in listOf(0f, UnlimitedDotMotion.TOTAL_S)) {
            assertEquals("no line at $t", UnlimitedDotMotion.head(t), UnlimitedDotMotion.tail(t), 0.0001f)
            assertEquals("full dot at $t", 1f, UnlimitedDotMotion.dot(t), 0.0001f)
        }
    }

    @Test
    fun theWholeSignStandsForAMoment() {
        for (t in listOf(UnlimitedDotMotion.DRAW_S, UnlimitedDotMotion.DRAW_S + UnlimitedDotMotion.HOLD_S)) {
            assertEquals(1f, UnlimitedDotMotion.head(t), 0.0001f)
            assertEquals(0f, UnlimitedDotMotion.tail(t), 0.0001f)
            assertEquals("the pen is as thin as the line", 0f, UnlimitedDotMotion.dot(t), 0.0001f)
        }
    }

    @Test
    fun nothingJumps() {
        val curves = listOf("head" to UnlimitedDotMotion::head, "tail" to UnlimitedDotMotion::tail, "dot" to UnlimitedDotMotion::dot)
        for ((name, curve) in curves) {
            var t = 0f
            while (t < UnlimitedDotMotion.TOTAL_S) {
                assertTrue("$name jumps at $t", abs(curve(t + 1f / 60f) - curve(t)) < 0.08f)
                assertTrue("$name leaves its range at $t", curve(t) in -0.0001f..1.0001f)
                t += 1f / 60f
            }
        }
    }
}
