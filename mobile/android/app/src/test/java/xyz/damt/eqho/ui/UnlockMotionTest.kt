package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockMotionTest {
    private companion object {
        const val FROM = 0.48f
    }

    @Test
    fun openingLeadsFromTheSheetToTheFullScreen() {
        assertEquals(1f, UnlockMotion.buyAlpha(0f), 0f)
        assertEquals(0f, UnlockMotion.growth(0f), 0f)
        assertEquals("as big as on the buy screen", FROM, UnlockMotion.signScale(0f, 0f, FROM), 0.0001f)
        assertEquals(0f, UnlockMotion.rise(0f), 0f)

        val end = UnlockMotion.OPENING_S
        assertEquals(0f, UnlockMotion.buyAlpha(end), 0f)
        assertEquals(1f, UnlockMotion.growth(end), 0f)
        assertEquals(1f, UnlockMotion.rise(end), 0f)
        assertTrue("still small while Google asks", UnlockMotion.signScale(end, 0f, FROM) < 0.7f)
    }

    @Test
    fun endingSpringsTheSignUpAndBringsTheTexts() {
        val end = UnlockMotion.ENDING_S
        fun scale(ending: Float, clock: Float = 0f) = UnlockMotion.signScale(UnlockMotion.OPENING_S, ending, FROM, clock)
        val biggest = generateSequence(0f) { it + 0.01f }.takeWhile { it <= end }.maxBy { scale(it) }
        assertEquals("the phone buzzes when the sign is at its biggest", UnlockMotion.SIGN_LANDS_S, biggest, 0.03f)
        assertTrue("one clear swing, not a cartoon: ${scale(biggest)}", scale(biggest) in 1.05f..1.12f)
        assertTrue("it ducks before it jumps", scale(0.07f) < scale(0f))
        assertEquals(1f, scale(end), 0.0001f)
        assertEquals("then it only breathes", 1f, scale(end, clock = 0.9f), 0.02f)
        assertEquals("the light is calm again", UnlockMotion.energy(0f), UnlockMotion.energy(end), 0.0001f)
        assertEquals(1f, UnlockMotion.lightSpeed(end), 0.0001f)
        for (step in 0..2) {
            assertEquals("no text before the sign has landed", 0f, UnlockMotion.textIn(UnlockMotion.SIGN_LANDS_S, step), 0f)
            assertEquals("text $step is there at the end", 1f, UnlockMotion.textIn(end, step), 0.0001f)
        }
    }

    @Test
    fun nothingJumpsFromOneFrameToTheNext() {
        val frame = 1f / 60f
        val curves: List<Pair<String, (Float) -> Float>> = listOf(
            "growth" to UnlockMotion::growth,
            "rise" to UnlockMotion::rise,
            "buyAlpha" to UnlockMotion::buyAlpha,
            "scale while opening" to { t -> UnlockMotion.signScale(t, 0f, FROM) },
            "scale while ending" to { t -> UnlockMotion.signScale(UnlockMotion.OPENING_S, t, FROM) },
            "energy" to UnlockMotion::energy
        )
        for ((name, curve) in curves) {
            var t = 0f
            while (t < 2f) {
                val step = kotlin.math.abs(curve(t + frame) - curve(t))
                assertTrue("$name jumps by $step at $t", step < 0.18f)
                t += frame
            }
        }
    }
}
