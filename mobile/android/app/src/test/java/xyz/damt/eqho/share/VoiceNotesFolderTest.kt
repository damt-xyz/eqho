package xyz.damt.eqho.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.accessibility.TextPlace
import xyz.damt.eqho.accessibility.minutesApart
import xyz.damt.eqho.accessibility.parseLength
import xyz.damt.eqho.accessibility.parseMinuteOfDay
import xyz.damt.eqho.accessibility.pickByOrder
import xyz.damt.eqho.accessibility.pinnedPlace
import xyz.damt.eqho.accessibility.textPlace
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
        assertEquals(0, minutesApart(14 * 60 + 5, 2 * 60 + 5))
        assertEquals(2, minutesApart(14 * 60 + 5, 14 * 60 + 7))
        assertEquals(3, minutesApart(14 * 60 + 8, 14 * 60 + 5))
        assertEquals(1, minutesApart(0, 23 * 60 + 59))
        assertEquals(20 * 60 + 14, minuteOfDayOf(at(18, 20, 14), zone))
    }

    @Test
    fun allowsForRoundedSeconds() {
        assertTrue(isSameLength(31.6, 32))
        assertTrue(isSameLength(32.9, 32))
        assertFalse(isSameLength(33.4, 32))
        assertFalse(isSameLength(null, 32))
    }

    private fun match(name: String, seconds: Double?, minute: Int) = VoiceNoteMatch(name, seconds, minute)

    @Test
    fun prefersTheRightLengthAndMinute() {
        val files = listOf(match("next", 5.9, 843), match("this", 5.2, 842), match("long", 9.0, 842), match("broken", null, 842))
        assertEquals(listOf("this"), bestMatches(files, lengthSeconds = 5, minuteOfDay = 842))
        assertEquals(listOf("late"), bestMatches(listOf(match("late", 12.4, 844)), 12, 842))
        assertEquals(emptyList<String>(), bestMatches(listOf(match("later", 12.4, 845)), 12, 842))
        assertEquals(listOf("off"), bestMatches(listOf(match("off", 13.0, 842)), 12, 842))
    }

    @Test
    fun keepsAllWhenNothingTellsThemApart() {
        val twins = listOf(match("second", 5.1, 842), match("first", 5.3, 842))
        assertEquals(listOf("second", "first"), bestMatches(twins, 5, 842))
    }

    @Test
    fun twinsFollowTheChatOnlyWhenAllAreInView() {
        val newestFirst = listOf("second", "first")
        assertEquals("second", pickByOrder(newestFirst, fromBottom = 0, sameInView = 2))
        assertEquals("first", pickByOrder(newestFirst, fromBottom = 1, sameInView = 2))
        assertNull(pickByOrder(newestFirst, fromBottom = 0, sameInView = 1))
        assertEquals("only", pickByOrder(listOf("only"), fromBottom = 0, sameInView = 1))
        assertNull(pickByOrder(listOf("only"), fromBottom = 1, sameInView = 2))
        assertNull(pickByOrder(emptyList<String>(), fromBottom = 0, sameInView = 1))
    }

    @Test
    fun theTextGoesWhereThereIsRoom() {
        assertEquals(TextPlace(below = true, maxHeight = 900), textPlace(500, 700, 250, 2100, enough = 450, most = 900))
        assertEquals(TextPlace(below = true, maxHeight = 600), textPlace(1300, 1500, 250, 2100, enough = 450, most = 900))
        assertEquals(TextPlace(below = false, maxHeight = 900), textPlace(1700, 1900, 250, 2100, enough = 450, most = 900))
    }

    @Test
    fun putsTheButtonIntoTheFreeStrip() {
        assertEquals(84, voiceNoteButtonCenterX(rowLeft = 0, rowRight = 1080, playerLeft = 352, playerRight = 1005, insetPx = 84))
        assertEquals(996, voiceNoteButtonCenterX(rowLeft = 0, rowRight = 1080, playerLeft = 75, playerRight = 728, insetPx = 84))
    }

    @Test
    fun aPinnedTextStaysWholeOnTheScreenAndAboveTheKeyboard() {
        fun place(x: Int, y: Int, bottom: Int = 2300) =
            pinnedPlace(x, y, width = 880, height = 500, screenWidth = 1080, freeTop = 80, freeBottom = bottom)

        assertEquals(30 to 900, place(30, 900))
        assertEquals(0 to 80, place(-400, -50))
        assertEquals(200 to 1800, place(900, 2200))
        assertEquals("the keyboard opens", 30 to 700, place(30, 900, bottom = 1200))
        assertEquals("no room at all", 30 to 80, place(30, 900, bottom = 300))
    }
}
