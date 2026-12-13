package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.data.HistoryEntry
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class HistoryFilterTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private fun epochSecondsUtc(year: Int, monthOneBased: Int, day: Int, hour: Int, minute: Int = 0): Double {
        val cal = Calendar.getInstance(utc, Locale.US).apply {
            clear()
            set(year, monthOneBased - 1, day, hour, minute, 0)
        }
        return cal.timeInMillis / 1000.0
    }

    private fun entry(
        ts: Double,
        text: String,
        lang: String = "en",
        durationSeconds: Double = 8.0,
        pasteFailed: Boolean = false,
        formattedTime: String = "2026-12-13 10:00"
    ): HistoryEntry = HistoryEntry(
        ts = ts,
        text = text,
        durationSeconds = durationSeconds,
        model = "small.en-q5",
        lang = lang,
        pasteFailed = pasteFailed,
        deletedAt = null,
        formattedTime = formattedTime
    )

    @Test
    fun dateFiltersMatchDesktopCalendarDayWindows() {
        val nowMillis = (epochSecondsUtc(2026, 12, 13, 18, 0) * 1000.0).toLong()
        val todayEarly = entry(epochSecondsUtc(2026, 12, 13, 0, 5), "today early")
        val yesterdayLate = entry(epochSecondsUtc(2026, 12, 12, 23, 55), "yesterday late")
        val sixDaysAgo = entry(epochSecondsUtc(2026, 12, 7, 12, 0), "day 6")
        val sevenDaysAgo = entry(epochSecondsUtc(2026, 12, 6, 12, 0), "day 7")
        val twentyNineDaysAgo = entry(epochSecondsUtc(2026, 11, 14, 12, 0), "day 29")
        val thirtyDaysAgo = entry(epochSecondsUtc(2026, 11, 13, 12, 0), "day 30")
        val all = listOf(todayEarly, yesterdayLate, sixDaysAgo, sevenDaysAgo, twentyNineDaysAgo, thirtyDaysAgo)

        assertEquals(
            listOf("today early"),
            filterHistoryEntries(all, "", HistoryFilterState(date = HistoryDateFilter.TODAY), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("yesterday late"),
            filterHistoryEntries(all, "", HistoryFilterState(date = HistoryDateFilter.YESTERDAY), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("today early", "yesterday late", "day 6"),
            filterHistoryEntries(all, "", HistoryFilterState(date = HistoryDateFilter.LAST_7_DAYS), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("today early", "yesterday late", "day 6", "day 7", "day 29"),
            filterHistoryEntries(all, "", HistoryFilterState(date = HistoryDateFilter.LAST_30_DAYS), nowMillis, utc).map { it.text }
        )
        assertEquals(
            6,
            filterHistoryEntries(all, "", HistoryFilterState(date = HistoryDateFilter.ALL), nowMillis, utc).size
        )
    }

    @Test
    fun multiSelectLanguageFilterAndLanguageOptionExtraction() {
        val ts = epochSecondsUtc(2026, 12, 13, 12, 0)
        val entries = listOf(
            entry(ts + 1, "Hello world", lang = "EN"),
            entry(ts + 2, "Another English note", lang = "en"),
            entry(ts + 3, "Hola mundo", lang = "es"),
            entry(ts + 4, "Hallo Welt", lang = "de")
        )

        val options = extractHistoryLanguageOptions(entries, selectedLanguages = setOf("fr"))
        assertEquals(listOf("en", "de", "es", "fr"), options.map { it.code })
        assertEquals(2, options.first().count)
        assertEquals("English", options.first().displayName)
        assertEquals(0, options.last().count)

        val filtered = filterHistoryEntries(
            entries = entries,
            query = "",
            filter = HistoryFilterState(languages = setOf("es", "de"))
        )
        assertEquals(listOf("Hola mundo", "Hallo Welt"), filtered.map { it.text })
    }

    @Test
    fun deliveryAndLengthFiltersCombineWithSearchQuery() {
        val nowMillis = (epochSecondsUtc(2026, 12, 13, 18, 0) * 1000.0).toLong()
        val tsToday = epochSecondsUtc(2026, 12, 13, 11, 0)
        val entries = listOf(
            entry(tsToday + 1, "Quick reply", durationSeconds = 6.2, pasteFailed = false),
            entry(tsToday + 2, "Medium copied note", durationSeconds = 25.0, pasteFailed = true),
            entry(tsToday + 3, "Long meeting summary", durationSeconds = 74.5, pasteFailed = false),
            entry(tsToday + 4, "Long copied draft", durationSeconds = 95.0, pasteFailed = true)
        )

        assertEquals(
            listOf("Quick reply", "Long meeting summary"),
            filterHistoryEntries(entries, "", HistoryFilterState(delivery = HistoryDeliveryFilter.INSERTED), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("Medium copied note", "Long copied draft"),
            filterHistoryEntries(entries, "", HistoryFilterState(delivery = HistoryDeliveryFilter.COPIED), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("Quick reply"),
            filterHistoryEntries(entries, "", HistoryFilterState(length = HistoryLengthFilter.SHORT), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("Medium copied note"),
            filterHistoryEntries(entries, "", HistoryFilterState(length = HistoryLengthFilter.MEDIUM), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("Long meeting summary", "Long copied draft"),
            filterHistoryEntries(entries, "", HistoryFilterState(length = HistoryLengthFilter.LONG), nowMillis, utc).map { it.text }
        )

        val combined = HistoryFilterState(
            date = HistoryDateFilter.TODAY,
            languages = setOf("en"),
            delivery = HistoryDeliveryFilter.COPIED,
            length = HistoryLengthFilter.LONG
        )
        assertTrue(combined.hasActiveFilters)
        assertEquals(4, combined.activeFilterCount)
        assertFalse(HistoryFilterState().hasActiveFilters)

        assertEquals(
            listOf("Long copied draft"),
            filterHistoryEntries(entries, "draft", combined, nowMillis, utc).map { it.text }
        )
    }
}
