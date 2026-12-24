package xyz.damt.eqho.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscribeCardStateTest {
    private val first = SharedNote(text = "Bis morgen.", durationSeconds = 3.4, languageName = "German", done = true)
    private val second = SharedNote(text = "Vidimo se.", durationSeconds = 72.0, languageName = "Croatian", done = true)

    @Test
    fun picksTheAudioTabModelThenDictationThenRecommendedThenAnyInstalledOne() {
        val installed = listOf("light", "high")
        assertEquals("high", sharedAudioModelKey(listOf("high", "light", "x"), installed))
        assertEquals("light", sharedAudioModelKey(listOf("deleted", "light", "x"), installed))
        assertEquals("high", sharedAudioModelKey(listOf("", " ", "high"), installed))
        assertEquals("light", sharedAudioModelKey(listOf("", "", "missing"), installed))
        assertNull(sharedAudioModelKey(listOf("light"), emptyList()))
    }

    @Test
    fun countsThroughSeveralNotes() {
        val card = TranscribeCardState(notes = listOf(first, SharedNote(text = "Vid"), SharedNote()))
        assertTrue(card.working)
        assertEquals("Transcribing 2 of 3", cardTitle(card))
        assertEquals("Transcribing", cardTitle(TranscribeCardState(notes = listOf(SharedNote()))))
    }

    @Test
    fun copiesEveryFinishedTextInOrderAndNothingElse() {
        val failed = SharedNote(error = "No speech detected in a.opus.", done = true)
        val card = TranscribeCardState(notes = listOf(first, failed, second))
        assertFalse(card.working)
        assertEquals("Transcript", cardTitle(card))
        assertEquals("Bis morgen.\n\nVidimo se.", card.finishedText)
        assertEquals("Bis morgen.", TranscribeCardState(notes = listOf(first, SharedNote(text = "Vid"))).finishedText)
    }

    @Test
    fun saysHowLongAndInWhichLanguage() {
        assertEquals("0:03 · German", noteDetails(first))
        assertEquals("1:12 · Croatian", noteDetails(second))
        assertEquals("0:03", noteDetails(first.copy(languageName = null)))
        assertNull(noteDetails(SharedNote(text = "Vid")))
    }

    @Test
    fun aBlockedCardStopsWorkingAndSaysWhy() {
        val quota = TranscribeCardState(notes = listOf(first, SharedNote()), blocked = CardBlock.QUOTA)
        assertFalse(quota.working)
        assertEquals("Free minutes used up", cardTitle(quota))
        assertEquals("Finish setup first", cardTitle(quota.copy(blocked = CardBlock.NO_MODEL)))
    }
}
