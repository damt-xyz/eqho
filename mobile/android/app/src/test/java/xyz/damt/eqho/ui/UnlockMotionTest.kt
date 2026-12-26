package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockMotionTest {

    @Test
    fun openingLeadsFromTheSheetToTheFullScreen() {
        assertEquals(1f, UnlockMotion.buyAlpha(0f), 0f)
        assertEquals(0f, UnlockMotion.growth(0f), 0f)
        assertEquals(0f, UnlockMotion.signAlpha(0f), 0f)
        assertEquals(0f, UnlockMotion.rise(0f), 0f)

        val end = UnlockMotion.OPENING_S
        assertEquals(0f, UnlockMotion.buyAlpha(end), 0f)
        assertEquals(1f, UnlockMotion.growth(end), 0f)
        assertEquals(1f, UnlockMotion.signAlpha(end), 0f)
        assertEquals(1f, UnlockMotion.rise(end), 0f)
        assertEquals(1f, UnlockMotion.signScale(end, 0f), 0.0001f)
    }

    @Test
    fun endingTurnsThePillIntoTheSignAndBringsTheTexts() {
        assertEquals(0f, UnlockMotion.morph(0f), 0f)
        val end = UnlockMotion.ENDING_S
        assertEquals(1f, UnlockMotion.morph(end), 0.0001f)
        assertEquals(1f, UnlockMotion.signScale(UnlockMotion.OPENING_S, end), 0.0001f)
        assertEquals("the light is calm again", UnlockMotion.energy(0f), UnlockMotion.energy(end), 0.0001f)
        assertEquals(1f, UnlockMotion.lightSpeed(end), 0.0001f)
        for (step in 0..2) {
            assertEquals("no text before the sign is open", 0f, UnlockMotion.textIn(UnlockMotion.SIGN_OPEN_S, step), 0f)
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
            "signAlpha" to UnlockMotion::signAlpha,
            "scale while opening" to { t -> UnlockMotion.signScale(t, 0f) },
            "scale while ending" to { t -> UnlockMotion.signScale(UnlockMotion.OPENING_S, t) },
            "morph" to UnlockMotion::morph,
            "energy" to UnlockMotion::energy
        )
        for ((name, curve) in curves) {
            var t = 0f
            while (t < 2f) {
                val step = kotlin.math.abs(curve(t + frame) - curve(t))
                assertTrue("$name jumps by $step at $t", step < 0.12f)
                t += frame
            }
        }
    }
}
