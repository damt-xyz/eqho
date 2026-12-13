package xyz.damt.eqho.ui

import xyz.damt.eqho.data.HistoryEntry
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Date/period filter matching Desktop Eqho's History period selector
 * (`All time`, `Today`, `Yesterday`, `Last 7 days`, `Last 30 days`).
 */
enum class HistoryDateFilter(val label: String) {
    ALL("All time"),
    TODAY("Today"),
    YESTERDAY("Yesterday"),
    LAST_7_DAYS("Last 7 days"),
    LAST_30_DAYS("Last 30 days")
}

/**
 * Delivery outcome filter for transcript history entries.
 */
enum class HistoryDeliveryFilter(val label: String) {
    ALL("All"),
    INSERTED("Auto-inserted"),
    COPIED("Copied only")
}

/**
 * Recording duration bucket filter for transcript history entries.
 */
enum class HistoryLengthFilter(val label: String) {
    ALL("All"),
    SHORT("Short (<15s)"),
    MEDIUM("Medium (15-60s)"),
    LONG("Long (1m+)")
}

data class HistoryLanguageOption(
    val code: String,
    val displayName: String,
    val flagEmoji: String,
    val count: Int
)

data class HistoryFilterState(
    val date: HistoryDateFilter = HistoryDateFilter.ALL,
    val languages: Set<String> = emptySet(),
    val delivery: HistoryDeliveryFilter = HistoryDeliveryFilter.ALL,
    val length: HistoryLengthFilter = HistoryLengthFilter.ALL
) {
    val activeFilterCount: Int
        get() = (if (date != HistoryDateFilter.ALL) 1 else 0) +
            (if (languages.isNotEmpty()) 1 else 0) +
            (if (delivery != HistoryDeliveryFilter.ALL) 1 else 0) +
            (if (length != HistoryLengthFilter.ALL) 1 else 0)

    val hasActiveFilters: Boolean
        get() = activeFilterCount > 0
}

/**
 * Extract distinct language options present in [entries] (plus any currently selected codes),
 * ordered by frequency descending then alphabetically.
 */
fun extractHistoryLanguageOptions(
    entries: List<HistoryEntry>,
    selectedLanguages: Set<String> = emptySet()
): List<HistoryLanguageOption> {
    val counts = LinkedHashMap<String, Int>()
    for (entry in entries) {
        val code = entry.lang.trim().lowercase(Locale.ROOT)
        if (code.isNotEmpty()) {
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
                flagEmoji = languageFlagEmoji(code),
                count = count
            )
        }
}

/**
 * Compute local calendar day ordinal (days since epoch in [timeZone]) so `Today`, `Yesterday`,
 * `Last 7 days`, and `Last 30 days` match Desktop Eqho's `local_day_ordinal` semantics cleanly
 * across daylight saving time transitions.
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
 * Filter history entries by search query (transcript text or formatted timestamp) plus
 * multi-category [filter] criteria (date period, languages, delivery status, and duration).
 */
fun filterHistoryEntries(
    entries: List<HistoryEntry>,
    query: String,
    filter: HistoryFilterState,
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault()
): List<HistoryEntry> {
    val normalizedQuery = query.trim().lowercase(Locale.ROOT)
    val normalizedLangs = filter.languages
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .toSet()
    val nowDay = if (filter.date != HistoryDateFilter.ALL) localDayOrdinal(nowMillis, timeZone) else 0L

    val shortDateFormatter = if (normalizedQuery.isNotEmpty()) {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).apply { this.timeZone = timeZone }
    } else {
        null
    }

    return entries.filter { entry ->
        if (filter.date != HistoryDateFilter.ALL) {
            val entryMillis = (entry.ts * 1000.0).toLong()
            if (entryMillis <= 0L) return@filter false
            val dayDelta = nowDay - localDayOrdinal(entryMillis, timeZone)
            val dateMatches = when (filter.date) {
                HistoryDateFilter.ALL -> true
                HistoryDateFilter.TODAY -> dayDelta == 0L
                HistoryDateFilter.YESTERDAY -> dayDelta == 1L
                HistoryDateFilter.LAST_7_DAYS -> dayDelta in 0L..6L
                HistoryDateFilter.LAST_30_DAYS -> dayDelta in 0L..29L
            }
            if (!dateMatches) return@filter false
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

        when (filter.length) {
            HistoryLengthFilter.ALL -> Unit
            HistoryLengthFilter.SHORT -> if (entry.durationSeconds >= 15.0) return@filter false
            HistoryLengthFilter.MEDIUM -> if (entry.durationSeconds < 15.0 || entry.durationSeconds >= 60.0) return@filter false
            HistoryLengthFilter.LONG -> if (entry.durationSeconds < 60.0) return@filter false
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
