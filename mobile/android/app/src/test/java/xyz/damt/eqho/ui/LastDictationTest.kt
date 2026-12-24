package xyz.damt.eqho.ui

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.damt.eqho.data.HistoryEntry

class LastDictationTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 24)
    private val noon = today.atTime(12, 5).atZone(zone).toEpochSecond().toDouble()

    private fun entry(ts: Double, text: String) = HistoryEntry(
        ts = ts, text = text, durationSeconds = 3.0, model = "m", lang = "en",
        pasteFailed = false, deletedAt = null, formattedTime = ""
    )

    @Test
    fun picksTheNewestEntryWithText() {
        assertNull(lastDictation(emptyList(), emptyList()))
        val entries = listOf(entry(noon - 60, "older"), entry(noon, "newest"), entry(noon + 5, "  "))
        assertEquals("newest", lastDictation(entries, emptyList())?.text)
    }

    @Test
    fun saysTheTimeTodayAndTheDayBefore() {
        val day = 86_400.0
        assertEquals("12:05", lastDictationTime(noon, today, zone, Locale.ENGLISH))
        assertEquals("Yesterday", lastDictationTime(noon - day, today, zone, Locale.ENGLISH))
        assertEquals("Dec 14", lastDictationTime(noon - 10 * day, today, zone, Locale.ENGLISH))
    }
}
