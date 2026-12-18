package xyz.damt.eqho.ui

import xyz.damt.eqho.data.HistoryEntry
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Date/period filter matching the Android redesign History sheet (section 6):
 * `Any time`, `Today`, `This week`, `This month`, plus a custom `Pick dates` range
 * backed by [HistoryFilterState.dateRangeStartMs]/[HistoryFilterState.dateRangeEndMs].
 */
enum class HistoryDateFilter(val label: String) {
    ANY_TIME("Any time"),
    TODAY("Today"),
    THIS_WEEK("This week"),
    THIS_MONTH("This month"),
    PICK_DATES("Pick dates")
}

/**
 * Delivery outcome filter for transcript history entries (kept from the pre-redesign
 * History dialog; the redesign sheet surfaces Source instead, but the pure criterion stays).
 */
enum class HistoryDeliveryFilter(val label: String) {
    ALL("All"),
    INSERTED("Auto-inserted"),
    COPIED("Copied only")
}

/**
 * Dictation source filter matching the Android redesign History sheet (section 6).
 * `HistoryEntry` does not persist a source yet, so matching goes through an injected
 * classifier (see [filterHistoryEntries]); entries with an unknown source (`null`)
 * only match [ALL].
 */
enum class HistorySourceFilter(val label: String) {
    ALL("All"),
    FLOATING_BUTTON("Floating button"),
    KEYBOARD("Keyboard"),
    AUDIO_FILES("Audio files")
}

/**
 * Recording duration bucket filter matching the Android redesign History sheet:
 * `Any`, `Under 10 s`, `10 s to 1 min`, `Over 1 min`.
 */
enum class HistoryLengthFilter(val label: String) {
    ANY("Any"),
    UNDER_10_S("Under 10 s"),
    FROM_10_S_TO_1_MIN("10 s to 1 min"),
    OVER_1_MIN("Over 1 min")
}

/**
 * Sort order for the History list matching the Android redesign History sheet:
 * `Newest`, `Oldest`, `Longest`.
 */
enum class HistorySortOrder(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    LONGEST("Longest")
}

data class HistoryLanguageOption(
    val code: String,
    val displayName: String,
    val count: Int
)

data class HistoryFilterState(
    val date: HistoryDateFilter = HistoryDateFilter.ANY_TIME,
    val dateRangeStartMs: Long? = null,
    val dateRangeEndMs: Long? = null,
    val languages: Set<String> = emptySet(),
    val delivery: HistoryDeliveryFilter = HistoryDeliveryFilter.ALL,
    val source: HistorySourceFilter = HistorySourceFilter.ALL,
    val length: HistoryLengthFilter = HistoryLengthFilter.ANY,
    val sort: HistorySortOrder = HistorySortOrder.NEWEST
) {
    /** Number of active narrowing criteria (sort order is not a filter and never counts). */
    val activeFilterCount: Int
        get() = (if (date != HistoryDateFilter.ANY_TIME) 1 else 0) +
            (if (languages.isNotEmpty()) 1 else 0) +
            (if (delivery != HistoryDeliveryFilter.ALL) 1 else 0) +
            (if (source != HistorySourceFilter.ALL) 1 else 0) +
            (if (length != HistoryLengthFilter.ANY) 1 else 0)

    val hasActiveFilters: Boolean
        get() = activeFilterCount > 0
}

/** Pure sort for History entries: Newest/Oldest by timestamp, Longest by duration (ties by newest). */
fun sortHistoryEntries(
    entries: List<HistoryEntry>,
    order: HistorySortOrder
): List<HistoryEntry> = when (order) {
    HistorySortOrder.NEWEST -> entries.sortedByDescending { it.ts }
    HistorySortOrder.OLDEST -> entries.sortedBy { it.ts }
    HistorySortOrder.LONGEST -> entries.sortedWith(
        compareByDescending<HistoryEntry> { it.durationSeconds }.thenByDescending { it.ts }
    )
}

/**
 * Extract distinct language options present in [entries] (plus any currently selected codes),
 * ordered by frequency descending then alphabetically. [HistoryEntry.UNKNOWN_LANG] is never
 * offered: it means Auto-detect found no language, not a language the user can filter by.
 */
fun extractHistoryLanguageOptions(
    entries: List<HistoryEntry>,
    selectedLanguages: Set<String> = emptySet()
): List<HistoryLanguageOption> {
    val counts = LinkedHashMap<String, Int>()
    for (entry in entries) {
        val code = entry.lang.trim().lowercase(Locale.ROOT)
        if (code.isNotEmpty() && !HistoryEntry.isUnknownLang(code)) {
            counts[code] = (counts[code] ?: 0) + 1
        }
    }
    for (selected in selectedLanguages) {
        val code = selected.trim().lowercase(Locale.ROOT)
        if (code.isNotEmpty() && code !in counts) {
            counts[code] = 0
        }
    }
    return counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { (code, count) ->
            HistoryLanguageOption(
                code = code,
                displayName = EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[code]
                    ?: code.uppercase(Locale.ROOT),
                count = count
            )
        }
}

/**
 * Compute local calendar day ordinal (days since epoch in [timeZone]) so `Today`,
 * `This week`, `This month`, and `Pick dates` ranges match Desktop Eqho's
 * `local_day_ordinal` semantics cleanly across daylight saving time transitions.
 */
internal fun localDayOrdinal(epochMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): Long {
    val cal = Calendar.getInstance(timeZone, Locale.US).apply {
        timeInMillis = epochMillis
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    // At local noon, dividing adjusted millis by 86,400,000 gives an exact DST-safe calendar day index.
    val localOffsetMs = timeZone.getOffset(cal.timeInMillis).toLong()
    return Math.floorDiv(cal.timeInMillis + localOffsetMs, 86_400_000L)
}

/**
 * Day ordinal for a timestamp produced by the material date picker. The picker reports the
 * UTC-midnight millis of the chosen calendar day, so its day index must be computed in UTC:
 * interpreting picker millis in the local zone is off by one day west of UTC.
 */
internal fun pickerDayOrdinal(pickerMillis: Long): Long =
    Math.floorDiv(pickerMillis, 86_400_000L)

private fun dateWindowMatches(
    entry: HistoryEntry,
    filter: HistoryFilterState,
    nowDay: Long,
    timeZone: TimeZone
): Boolean {
    val entryMillis = (entry.ts * 1000.0).toLong()
    if (entryMillis <= 0L) return false
    val dayDelta = nowDay - localDayOrdinal(entryMillis, timeZone)
    return when (filter.date) {
        HistoryDateFilter.ANY_TIME -> true
        HistoryDateFilter.TODAY -> dayDelta == 0L
        HistoryDateFilter.THIS_WEEK -> dayDelta in 0L..6L
        HistoryDateFilter.THIS_MONTH -> dayDelta in 0L..29L
        HistoryDateFilter.PICK_DATES -> {
            val start = filter.dateRangeStartMs
            val end = filter.dateRangeEndMs
            if (start == null || end == null) {
                // Incomplete range narrows nothing until both dates are picked.
                true
            } else {
                // Range bounds come from the date picker (UTC-midnight millis), so their day
                // ordinals are computed in UTC; entry days stay local calendar days.
                val fromDay = pickerDayOrdinal(minOf(start, end))
                val toDay = pickerDayOrdinal(maxOf(start, end))
                val entryDay = localDayOrdinal(entryMillis, timeZone)
                entryDay in fromDay..toDay
            }
        }
    }
}

/**
 * Filter history entries by search query (transcript text or formatted timestamp) plus
 * multi-category [filter] criteria (date period or custom range, languages, delivery
 * status, dictation source, and duration). [sourceOf] classifies each entry's dictation
 * source; entries with an unrecorded source (`null`) only match [HistorySourceFilter.ALL].
 */
fun filterHistoryEntries(
    entries: List<HistoryEntry>,
    query: String,
    filter: HistoryFilterState,
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault(),
    sourceOf: (HistoryEntry) -> HistorySourceFilter? = { null }
): List<HistoryEntry> {
    val normalizedQuery = query.trim().lowercase(Locale.ROOT)
    val normalizedLangs = filter.languages
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .toSet()
    val nowDay = if (filter.date != HistoryDateFilter.ANY_TIME) localDayOrdinal(nowMillis, timeZone) else 0L

    val shortDateFormatter = if (normalizedQuery.isNotEmpty()) {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).apply { this.timeZone = timeZone }
    } else {
        null
    }

    return entries.filter { entry ->
        if (filter.date != HistoryDateFilter.ANY_TIME) {
            if (!dateWindowMatches(entry, filter, nowDay, timeZone)) return@filter false
        }

        if (normalizedLangs.isNotEmpty()) {
            val entryLang = entry.lang.trim().lowercase(Locale.ROOT)
            if (entryLang !in normalizedLangs) return@filter false
        }

        when (filter.delivery) {
            HistoryDeliveryFilter.ALL -> Unit
            HistoryDeliveryFilter.INSERTED -> if (entry.pasteFailed) return@filter false
            HistoryDeliveryFilter.COPIED -> if (!entry.pasteFailed) return@filter false
        }

        if (filter.source != HistorySourceFilter.ALL) {
            if (sourceOf(entry) != filter.source) return@filter false
        }

        when (filter.length) {
            HistoryLengthFilter.ANY -> Unit
            HistoryLengthFilter.UNDER_10_S -> if (entry.durationSeconds >= 10.0) return@filter false
            HistoryLengthFilter.FROM_10_S_TO_1_MIN ->
                if (entry.durationSeconds < 10.0 || entry.durationSeconds >= 60.0) return@filter false
            HistoryLengthFilter.OVER_1_MIN -> if (entry.durationSeconds < 60.0) return@filter false
        }

        if (normalizedQuery.isNotEmpty()) {
            val textHit = entry.text.lowercase(Locale.ROOT).contains(normalizedQuery)
            val formattedHit = entry.formattedTime.lowercase(Locale.ROOT).contains(normalizedQuery)
            val shortClockHit = if (!textHit && !formattedHit && shortDateFormatter != null && entry.ts > 0.0) {
                runCatching {
                    shortDateFormatter.format(Date((entry.ts * 1000.0).toLong()))
                        .lowercase(Locale.ROOT)
                        .contains(normalizedQuery)
                }.getOrDefault(false)
            } else {
                false
            }
            if (!textHit && !formattedHit && !shortClockHit) return@filter false
        }

        true
    }
}
