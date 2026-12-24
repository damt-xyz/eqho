package xyz.damt.eqho.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.accessibility.isNearMinute
import xyz.damt.eqho.accessibility.parseLength
import xyz.damt.eqho.accessibility.parseMinuteOfDay
import xyz.damt.eqho.accessibility.voiceNoteButtonCenterX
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
    fun readsLengthAndTimeInAnyClock() {
        assertEquals(32, parseLength("0:32"))
        assertEquals(3723, parseLength("1:02:03"))
        assertEquals(32, parseLength("\u200e٠:٣٢"))
        assertNull(parseLength("Voice message"))
        assertEquals(14 * 60 + 5, parseMinuteOfDay("14:05"))
        assertEquals(2 * 60 + 5, parseMinuteOfDay("2:05\u202fPM"))
        assertEquals(9 * 60 + 41, parseMinuteOfDay("9.41"))
        assertNull(parseMinuteOfDay("Yesterday"))
    }

    @Test
    fun matchesTheTimeOnBothClocksAndAcrossMidnight() {
        assertTrue(isNearMinute(14 * 60 + 5, 2 * 60 + 5))
        assertTrue(isNearMinute(14 * 60 + 5, 14 * 60 + 7))
        assertFalse(isNearMinute(14 * 60 + 5, 14 * 60 + 8))
        assertTrue(isNearMinute(0, 23 * 60 + 59))
        assertEquals(20 * 60 + 14, minuteOfDayOf(at(18, 20, 14), zone))
    }

    @Test
    fun allowsForRoundedSeconds() {
        assertTrue(isSameLength(31.6, 32))
        assertTrue(isSameLength(32.9, 32))
        assertFalse(isSameLength(33.4, 32))
        assertFalse(isSameLength(null, 32))
    }

    @Test
    fun putsTheButtonIntoTheFreeStrip() {
        assertEquals(84, voiceNoteButtonCenterX(rowLeft = 0, rowRight = 1080, playerLeft = 352, playerRight = 1005, insetPx = 84))
        assertEquals(996, voiceNoteButtonCenterX(rowLeft = 0, rowRight = 1080, playerLeft = 75, playerRight = 728, insetPx = 84))
    }
}
