package xyz.damt.eqho.ui.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingDemoTimelineTest {
    @Test
    fun page1StepsFollowTapSpeakCheck() {
        assertEquals(0, page1Frame(0).step)
        assertEquals(0, page1Frame(2_000).step)
        assertEquals(1, page1Frame(4_000).step)
        assertEquals(2, page1Frame(7_500).step)
    }

    @Test
    fun page1StillFrameIsInsertedTextWithButtonBack() {
        val f = page1Frame(PAGE1_STILL_MS)
        assertEquals(DEMO_PHRASE.length, f.revealed)
        assertEquals(1f, f.committed, 0.001f)
        assertEquals(1f, f.keyboard, 0.001f)
        assertEquals(1f, f.tile, 0.001f)
        assertEquals(0f, f.cluster, 0.001f)
        assertEquals(1f, f.textAlpha, 0.001f)
    }

    @Test
    fun page1LoopStartsAndEndsEmpty() {
        val start = page1Frame(0)
        val end = page1Frame(PAGE1_CYCLE_MS)
        assertEquals(0, start.revealed)
        assertEquals(0f, start.keyboard, 0.001f)
        assertEquals(0f, end.keyboard, 0.001f)
        assertEquals(0f, end.textAlpha, 0.001f)
    }

    @Test
    fun page1TextRevealIsMonotonic() {
        var last = 0
        for (t in 0L..PAGE1_CYCLE_MS step 50L) {
            val r = page1Frame(t).revealed
            assertTrue(r >= last)
            last = r
        }
    }

    @Test
    fun page2StepsAndStillFrame() {
        assertNotEquals(DEMO_PHRASE, PAGE2_DEMO_PHRASE)
        assertEquals(0, page2Frame(500).step)
        assertEquals(1, page2Frame(3_000).step)
        assertEquals(2, page2Frame(6_500).step)
        val still = page2Frame(PAGE2_STILL_MS)
        assertEquals(PAGE2_DEMO_PHRASE.length, still.revealed)
        assertEquals(0f, still.listening, 0.001f)
        assertEquals(1f, still.committed, 0.001f)
    }

    @Test
    fun page3SharesTheVoiceNoteAndShowsItsText() {
        assertEquals(0, page3Frame(1_500).step)
        assertEquals(1, page3Frame(3_500).step)
        assertEquals(1f, page3Frame(3_500).shareSheet, 0.001f)
        assertEquals(2, page3Frame(6_500).step)
        val still = page3Frame(PAGE3_STILL_MS)
        assertEquals(PAGE3_DEMO_PHRASE.length, still.revealed)
        assertEquals(1f, still.eqhoSheet, 0.001f)
        assertEquals(1f, still.committed, 0.001f)
        assertEquals(0f, still.shareSheet, 0.001f)
        val end = page3Frame(PAGE3_CYCLE_MS)
        assertEquals(0f, end.chat, 0.001f)
        assertEquals(0f, end.eqhoSheet, 0.001f)
    }

    @Test
    fun easeIsClampedSmoothstep() {
        assertEquals(0f, ease(0, 100, 200), 0f)
        assertEquals(0.5f, ease(150, 100, 200), 0.001f)
        assertEquals(1f, ease(300, 100, 200), 0f)
        assertEquals(-1f, pulse(50, 100, 200), 0f)
    }
}
