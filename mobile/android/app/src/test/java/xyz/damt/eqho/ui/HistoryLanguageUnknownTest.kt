package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.damt.eqho.data.HistoryEntry

/**
 * EQ-H5: History never shows a wrong language. Explicit or engine-detected
 * languages keep their label; [HistoryEntry.UNKNOWN_LANG] (Auto-detect found
 * nothing) shows no language at all and is never offered or matched by the
 * History language filter.
 */
class HistoryLanguageUnknownTest {

    private fun entry(lang: String): HistoryEntry = HistoryEntry(
        ts = 100.0,
        text = "Hallo Welt",
        durationSeconds = 11.0,
        model = "small-q5",
        lang = lang,
        pasteFailed = false,
        deletedAt = null,
        formattedTime = "Dec 17, 14:32"
    )

    @Test
    fun explicitLanguageKeepsItsLabel() {
        assertEquals("German", historyEntryLanguageLabel("de"))
        assertEquals("English", historyEntryLanguageLabel("en"))
    }

    @Test
    fun unknownCodeFallsBackToTheRawTag() {
        assertEquals("XX", historyEntryLanguageLabel("xx"))
    }

    @Test
    fun unknownAutoDetectLanguageShowsNoLabelAtAll() {
        assertNull(historyEntryLanguageLabel(HistoryEntry.UNKNOWN_LANG))
        assertNull(historyEntryLanguageLabel(" UNKNOWN "))
    }

    @Test
    fun blankLanguageShowsNoLabel() {
        assertNull(historyEntryLanguageLabel(""))
        assertNull(historyEntryLanguageLabel("   "))
    }

    @Test
    fun languageFilterNeverOffersUnknown() {
        val options = extractHistoryLanguageOptions(
            entries = listOf(entry("de"), entry("de"), entry(HistoryEntry.UNKNOWN_LANG))
        )
        assertEquals(listOf("de"), options.map { it.code })
    }

    @Test
    fun unknownLanguageEntriesNeverMatchALanguageFilter() {
        val entries = listOf(entry("en"), entry(HistoryEntry.UNKNOWN_LANG))
        val englishOnly = filterHistoryEntries(
            entries = entries,
            query = "",
            filter = HistoryFilterState(languages = setOf("en")),
            sourceOf = { HistorySourceFilter.DICTATION }
        )
        assertEquals(listOf("Hallo Welt"), englishOnly.map { it.text })

        // "All languages" (no language criterion) still shows them.
        val all = filterHistoryEntries(entries, "", HistoryFilterState()) { HistorySourceFilter.DICTATION }
        assertEquals(2, all.size)
    }
}
