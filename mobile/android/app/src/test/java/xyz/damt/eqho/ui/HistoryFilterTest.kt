package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.data.TranscribedFileEntry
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

    private fun epochMillisUtc(year: Int, monthOneBased: Int, day: Int, hour: Int = 12): Long {
        val cal = Calendar.getInstance(utc, Locale.US).apply {
            clear()
            set(year, monthOneBased - 1, day, hour, 0, 0)
        }
        return cal.timeInMillis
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
        model = "small-q5",
        lang = lang,
        pasteFailed = pasteFailed,
        deletedAt = null,
        formattedTime = formattedTime
    )

    @Test
    fun dateFiltersMatchCalendarDayWindows() {
        val nowMillis = epochMillisUtc(2026, 12, 13, 18)
        val todayEarly = entry(epochSecondsUtc(2026, 12, 13, 0, 5), "today early")
        val yesterdayLate = entry(epochSecondsUtc(2026, 12, 12, 23, 55), "yesterday late")
        val sixDaysAgo = entry(epochSecondsUtc(2026, 12, 7, 12, 0), "day 6")
        val sevenDaysAgo = entry(epochSecondsUtc(2026, 12, 6, 12, 0), "day 7")
        val twentyNineDaysAgo = entry(epochSecondsUtc(2026, 11, 14, 12, 0), "day 29")
        val thirtyDaysAgo = entry(epochSecondsUtc(2026, 11, 13, 12, 0), "day 30")
        val all = listOf(todayEarly, yesterdayLate, sixDaysAgo, sevenDaysAgo, twentyNineDaysAgo, thirtyDaysAgo)

        assertEquals(
            listOf("today early"),
            filtered(all, "", HistoryFilterState(date = HistoryDateFilter.TODAY), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("today early", "yesterday late", "day 6"),
            filtered(all, "", HistoryFilterState(date = HistoryDateFilter.THIS_WEEK), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("today early", "yesterday late", "day 6", "day 7", "day 29"),
            filtered(all, "", HistoryFilterState(date = HistoryDateFilter.THIS_MONTH), nowMillis, utc).map { it.text }
        )
        assertEquals(
            6,
            filtered(all, "", HistoryFilterState(date = HistoryDateFilter.ANY_TIME), nowMillis, utc).size
        )
    }

    @Test
    fun pickDatesFilterMatchesInclusiveCustomRange() {
        val nowMillis = epochMillisUtc(2026, 12, 13, 18)
        val inRange = listOf(
            entry(epochSecondsUtc(2026, 12, 10, 0, 1), "range start day"),
            entry(epochSecondsUtc(2026, 12, 12, 23, 59), "range end day")
        )
        val before = entry(epochSecondsUtc(2026, 12, 9, 23, 59), "before range")
        val after = entry(epochSecondsUtc(2026, 12, 13, 0, 1), "after range")
        val all = inRange + before + after

        val filter = HistoryFilterState(
            date = HistoryDateFilter.PICK_DATES,
            dateRangeStartMs = epochMillisUtc(2026, 12, 10),
            dateRangeEndMs = epochMillisUtc(2026, 12, 12)
        )
        assertEquals(
            inRange.map { it.text },
            filtered(all, "", filter, nowMillis, utc).map { it.text }
        )

        // Reversed bounds are normalized, and an incomplete range narrows nothing.
        val reversed = filter.copy(dateRangeStartMs = filter.dateRangeEndMs, dateRangeEndMs = filter.dateRangeStartMs)
        assertEquals(
            inRange.map { it.text },
            filtered(all, "", reversed, nowMillis, utc).map { it.text }
        )
        assertEquals(
            4,
            filtered(all, "", filter.copy(dateRangeStartMs = null, dateRangeEndMs = null), nowMillis, utc).size
        )
    }

    @Test
    fun pickDatesFilterMatchesPickedCalendarDaysWestOfUtc() {
        // The material date picker reports UTC-midnight millis for the chosen day; west of
        // UTC those must not slip to the previous local day (regression: off-by-one range).
        val newYork = TimeZone.getTimeZone("America/New_York")
        val nowMillis = epochMillisUtc(2026, 12, 13, 18)

        fun localEntry(text: String, day: Int) = entry(
            Calendar.getInstance(newYork, Locale.US).apply {
                clear()
                set(2026, Calendar.DECEMBER, day, 12, 0, 0)
            }.timeInMillis / 1000.0,
            text
        )

        val dec9 = localEntry("dec 9", 9)
        val dec10 = localEntry("dec 10", 10)
        val dec12 = localEntry("dec 12", 12)
        val dec13 = localEntry("dec 13", 13)
        val all = listOf(dec9, dec10, dec12, dec13)

        val filter = HistoryFilterState(
            date = HistoryDateFilter.PICK_DATES,
            dateRangeStartMs = epochMillisUtc(2026, 12, 10, 0),
            dateRangeEndMs = epochMillisUtc(2026, 12, 12, 0)
        )
        assertEquals(
            listOf("dec 10", "dec 12"),
            filtered(all, "", filter, nowMillis, newYork).map { it.text }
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

        val filtered = filtered(
            entries = entries,
            query = "",
            filter = HistoryFilterState(languages = setOf("es", "de"))
        )
        assertEquals(listOf("Hola mundo", "Hallo Welt"), filtered.map { it.text })
    }

    @Test
    fun deliveryFilterKeepsPreRedesignSemantics() {
        val nowMillis = epochMillisUtc(2026, 12, 13, 18)
        val tsToday = epochSecondsUtc(2026, 12, 13, 11, 0)
        val entries = listOf(
            entry(tsToday + 1, "Quick reply", pasteFailed = false),
            entry(tsToday + 2, "Medium copied note", pasteFailed = true)
        )

        assertEquals(
            listOf("Quick reply"),
            filtered(entries, "", HistoryFilterState(delivery = HistoryDeliveryFilter.INSERTED), nowMillis, utc).map { it.text }
        )
        assertEquals(
            listOf("Medium copied note"),
            filtered(entries, "", HistoryFilterState(delivery = HistoryDeliveryFilter.COPIED), nowMillis, utc).map { it.text }
        )
    }

    @Test
    fun dictationAndAudioFiltersFindWhatTheAudioTabKnows() {
        val ts = epochSecondsUtc(2026, 12, 13, 11, 0)
        val entries = listOf(
            entry(ts + 1, "Said it myself", durationSeconds = 6.0),
            entry(ts + 2, "From a voice note", durationSeconds = 12.4)
        )
        val archive = listOf(
            TranscribedFileEntry(
                id = "1",
                createdAtMs = 0L,
                formattedTime = "",
                fileName = "PTT-20261224-WA0003.opus",
                formatBadge = "OPUS",
                durationSeconds = 12.4,
                modelKey = entries[1].model,
                languageCode = "en",
                text = "From a voice note"
            )
        )

        fun run(source: HistorySourceFilter) = filterHistoryEntries(
            entries, "", HistoryFilterState(source = source), sourceOf = { historyEntrySource(it, archive) }
        ).map { it.text }

        assertEquals(listOf("Said it myself"), run(HistorySourceFilter.DICTATION))
        assertEquals(listOf("From a voice note"), run(HistorySourceFilter.AUDIO_FILES))
        assertEquals(2, run(HistorySourceFilter.ALL).size)
    }

    @Test
    fun lengthFilterMatchesRedesignBuckets() {
        val nowMillis = epochMillisUtc(2026, 12, 13, 18)
        val tsToday = epochSecondsUtc(2026, 12, 13, 11, 0)
        val entries = listOf(
            entry(tsToday + 1, "Nine seconds", durationSeconds = 9.4),
            entry(tsToday + 2, "Ten seconds sharp", durationSeconds = 10.0),
            entry(tsToday + 3, "Fifty nine", durationSeconds = 59.9),
            entry(tsToday + 4, "One minute sharp", durationSeconds = 60.0)
        )

        fun run(length: HistoryLengthFilter) = filtered(
            entries, "", HistoryFilterState(length = length), nowMillis, utc
        ).map { it.text }

        assertEquals(listOf("Nine seconds"), run(HistoryLengthFilter.UNDER_10_S))
        assertEquals(listOf("Ten seconds sharp", "Fifty nine"), run(HistoryLengthFilter.FROM_10_S_TO_1_MIN))
        assertEquals(listOf("One minute sharp"), run(HistoryLengthFilter.OVER_1_MIN))
        assertEquals(4, run(HistoryLengthFilter.ANY).size)
    }

    @Test
    fun sortOrderNewestOldestAndLongest() {
        val entries = listOf(
            entry(100.0, "first", durationSeconds = 5.0),
            entry(300.0, "third", durationSeconds = 61.0),
            entry(200.0, "second", durationSeconds = 12.0)
        )

        assertEquals(
            listOf("third", "second", "first"),
            sortHistoryEntries(entries, HistorySortOrder.NEWEST).map { it.text }
        )
        assertEquals(
            listOf("first", "second", "third"),
            sortHistoryEntries(entries, HistorySortOrder.OLDEST).map { it.text }
        )
        assertEquals(
            listOf("third", "second", "first"),
            sortHistoryEntries(entries, HistorySortOrder.LONGEST).map { it.text }
        )
    }

    @Test
    fun combinedCriteriaAndActiveFilterCount() {
        val nowMillis = epochMillisUtc(2026, 12, 13, 18)
        val tsToday = epochSecondsUtc(2026, 12, 13, 11, 0)
        val entries = listOf(
            entry(tsToday + 1, "Quick reply", durationSeconds = 6.2, pasteFailed = false),
            entry(tsToday + 2, "Medium copied note", durationSeconds = 25.0, pasteFailed = true),
            entry(tsToday + 3, "Long meeting summary", durationSeconds = 74.5, pasteFailed = false),
            entry(tsToday + 4, "Long copied draft", durationSeconds = 95.0, pasteFailed = true)
        )

        val combined = HistoryFilterState(
            date = HistoryDateFilter.TODAY,
            languages = setOf("en"),
            delivery = HistoryDeliveryFilter.COPIED,
            length = HistoryLengthFilter.OVER_1_MIN
        )
        assertTrue(combined.hasActiveFilters)
        assertEquals(4, combined.activeFilterCount)
        assertEquals(HistorySortOrder.NEWEST, combined.sort)
        assertFalse(HistoryFilterState().hasActiveFilters)

        assertEquals(
            listOf("Long copied draft"),
            filtered(entries, "draft", combined, nowMillis, utc).map { it.text }
        )

        assertEquals(
            1,
            HistoryFilterState(source = HistorySourceFilter.AUDIO_FILES).activeFilterCount
        )
        assertEquals(
            5,
            HistoryFilterState(
                date = HistoryDateFilter.PICK_DATES,
                dateRangeStartMs = 1L,
                dateRangeEndMs = 2L,
                languages = setOf("en"),
                delivery = HistoryDeliveryFilter.COPIED,
                source = HistorySourceFilter.DICTATION,
                length = HistoryLengthFilter.UNDER_10_S
            ).activeFilterCount
        )
    }

    private fun filtered(
        entries: List<HistoryEntry>,
        query: String,
        filter: HistoryFilterState,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ) = filterHistoryEntries(entries, query, filter, nowMillis, timeZone) { HistorySourceFilter.DICTATION }
}
