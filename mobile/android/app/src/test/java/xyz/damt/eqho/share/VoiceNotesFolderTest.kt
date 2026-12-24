package xyz.damt.eqho.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.accessibility.isWhatsAppChatScreen
import xyz.damt.eqho.data.TranscribedFileEntry
import java.time.LocalDateTime
import java.time.ZoneId

class VoiceNotesFolderTest {
    private val zone: ZoneId = ZoneId.of("Europe/Berlin")
    private fun at(day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun looksIntoTheNewestWeekFirstAcrossTheYear() {
        assertEquals(
            listOf("202701", "202652", "202648"),
            newestWeekFolders(listOf("202648", ".nomedia", "202701", "Sent", "202652", "2026520"))
        )
    }

    @Test
    fun takesOnlyVoiceNotes() {
        assertTrue(isVoiceNoteName("PTT-20261224-WA0003.opus"))
        assertFalse(isVoiceNoteName("AUD-20261224-WA0003.m4a"))
        assertFalse(isVoiceNoteName(".nomedia"))
    }

    @Test
    fun waitsForADayUnlessItIsWrittenDownOrPutOff() {
        val now = at(24, 12, 0)
        val anHourAgo = at(24, 11, 0)
        assertTrue(isWaiting(anHourAgo, "a.opus", emptySet(), hiddenUntilMs = 0L, nowMs = now))
        assertTrue(isWaiting(at(23, 12, 1), "a.opus", emptySet(), hiddenUntilMs = 0L, nowMs = now))
        assertFalse(isWaiting(at(23, 11, 59), "a.opus", emptySet(), hiddenUntilMs = 0L, nowMs = now))
        assertFalse(isWaiting(anHourAgo, "a.opus", setOf("a.opus"), hiddenUntilMs = 0L, nowMs = now))
        assertFalse(isWaiting(anHourAgo, "a.opus", emptySet(), hiddenUntilMs = at(24, 11, 30), nowMs = now))
        assertTrue(isWaiting(at(24, 11, 45), "a.opus", emptySet(), hiddenUntilMs = at(24, 11, 30), nowMs = now))
    }

    @Test
    fun saysWhenItCame() {
        val now = at(24, 1, 0)
        assertEquals("Today, 00:05", voiceNoteTime(at(24, 0, 5), now, use24Hours = true, zone = zone))
        assertEquals("Yesterday, 23:59", voiceNoteTime(at(23, 23, 59), now, use24Hours = true, zone = zone))
        assertEquals("Dec 18, 20:14", voiceNoteTime(at(18, 20, 14), now, use24Hours = true, zone = zone))
        assertEquals("Today, 12:05 AM", voiceNoteTime(at(24, 0, 5), now, use24Hours = false, zone = zone))
    }

    @Test
    fun findsATextItWroteBefore() {
        val saved = TranscribedFileEntry("1", 0L, "", "PTT-1.opus", "OPUS", 3.0, "m", "de", "Bis morgen.")
        assertEquals("Bis morgen.", savedVoiceNote("PTT-1.opus", listOf(saved))?.text)
        assertNull(savedVoiceNote("PTT-2.opus", listOf(saved)))
    }

    @Test
    fun knowsAChatOnlyByTheNamesOfTheAppAndTheScreen() {
        assertTrue(isWhatsAppChatScreen("com.whatsapp", "com.whatsapp.Conversation"))
        assertFalse(isWhatsAppChatScreen("com.whatsapp", "com.whatsapp.home.ui.HomeActivity"))
        assertFalse(isWhatsAppChatScreen("com.whatsapp", null))
        assertFalse(isWhatsAppChatScreen("xyz.damt.eqho", "com.whatsapp.Conversation"))
    }
}
