package xyz.damt.eqho.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.BreakIterator
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** How much was transcribed: the length of the audio and the number of words, never the words. */
data class DictationAmount(val audioMs: Long = 0L, val words: Long = 0L) {
    operator fun plus(other: DictationAmount) = DictationAmount(audioMs + other.audioMs, words + other.words)

    /** How long typing the same words takes. */
    val typedMs: Long get() = words * 60_000L / TYPED_WORDS_PER_MINUTE

    /** What typing the same words would have taken longer than speaking them. */
    val savedMs: Long get() = (typedMs - audioMs).coerceAtLeast(0L)

    companion object {
        /** Average on phones, 37,000 people: Palin et al., "How do People Type on Mobile Devices?", 2019. */
        const val TYPED_WORDS_PER_MINUTE = 36
    }
}

/** The stretch "Your numbers" shows. It always ends today. */
enum class StatsPeriod { WEEK, MONTH, QUARTER, YEAR }

/** One bar in a chart: everything from [firstDay] to [lastDay], both included, as days since 1970. */
data class StatsBar(val firstDay: Long, val lastDay: Long, val amount: DictationAmount)

data class DictationStats(
    val allTime: DictationAmount = DictationAmount(),
    val days: Map<Long, DictationAmount> = emptyMap(),
    val today: Long = 0L,
    val voiceNotes: Long = 0L
) {
    val lastSevenDays: DictationAmount get() = total(StatsPeriod.WEEK)

    fun total(period: StatsPeriod): DictationAmount = bars(period).map { it.amount }.sum()

    /** Days for a week or a month, weeks for a quarter, calendar months for a year. Oldest first. */
    fun bars(period: StatsPeriod): List<StatsBar> = when (period) {
        StatsPeriod.WEEK -> steps(count = 7, length = 1)
        StatsPeriod.MONTH -> steps(count = 30, length = 1)
        StatsPeriod.QUARTER -> steps(count = 13, length = 7)
        StatsPeriod.YEAR -> {
            val thisMonth = YearMonth.from(LocalDate.ofEpochDay(today))
            (11L downTo 0L).map { back ->
                val month = thisMonth.minusMonths(back)
                bar(month.atDay(1).toEpochDay(), minOf(month.atEndOfMonth().toEpochDay(), today))
            }
        }
    }

    /**
     * The first day with a number of its own, when there is older use without one: up to 0.2.0
     * (code 45) only the last seven days were kept. Null when every day is known.
     */
    val daysKnownSince: Long?
        get() = if (allTime == days.values.sum()) null else days.keys.minOrNull()

    private fun steps(count: Int, length: Long): List<StatsBar> = (count - 1 downTo 0).map { back ->
        val last = today - back * length
        bar(last - length + 1, last)
    }

    private fun bar(first: Long, last: Long) =
        StatsBar(first, last, days.filterKeys { it in first..last }.values.sum())
}

private fun Collection<DictationAmount>.sum(): DictationAmount = fold(DictationAmount(), DictationAmount::plus)

/** The totals, plus one amount per day (as days since 1970). Days are kept: a year is about 8 KB. */
internal data class DictationCounts(
    val allTime: DictationAmount = DictationAmount(),
    val days: Map<Long, DictationAmount> = emptyMap(),
    val voiceNotes: Long = 0L
) {
    fun add(amount: DictationAmount, today: Long) = copy(
        allTime = allTime + amount,
        days = days + (today to (days[today] ?: DictationAmount()) + amount)
    )

    fun stats(today: Long) = DictationStats(allTime = allTime, days = days, today = today, voiceNotes = voiceNotes)

    fun encodeDays(): String =
        days.entries.joinToString(",") { (day, amount) -> "$day:${amount.audioMs}:${amount.words}" }

    companion object {
        fun decodeDays(text: String): Map<Long, DictationAmount> = text.split(',').mapNotNull { entry ->
            val numbers = entry.split(':').mapNotNull { it.toLongOrNull() }
            if (numbers.size == 3) numbers[0] to DictationAmount(numbers[1], numbers[2]) else null
        }.toMap()
    }
}

/** Also finds the words in languages written without spaces, such as Japanese. */
internal fun countWords(text: String): Long {
    val boundaries = BreakIterator.getWordInstance(Locale.ROOT).apply { setText(text) }
    var words = 0L
    var start = boundaries.first()
    var end = boundaries.next()
    while (end != BreakIterator.DONE) {
        if ((start until end).any { text[it].isLetterOrDigit() }) words++
        start = end
        end = boundaries.next()
    }
    return words
}

/**
 * The numbers on the Dictate tab. They stay on the phone, and deleting History does not change
 * them. One instance is shared by the app, the keyboard and the floating button.
 */
class DictationStatsStore private constructor(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _stats = MutableStateFlow(read().stats(today()))
    val stats: StateFlow<DictationStats> = _stats.asStateFlow()

    @Synchronized
    fun record(text: String, audioMs: Long) {
        val counts = read().add(DictationAmount(audioMs.coerceAtLeast(0L), countWords(text)), today())
        prefs.edit {
            putLong(KEY_AUDIO_MS, counts.allTime.audioMs)
            putLong(KEY_WORDS, counts.allTime.words)
            putString(KEY_DAYS, counts.encodeDays())
        }
        _stats.value = counts.stats(today())
    }

    /** Counts a voice note that was turned into text. */
    @Synchronized
    fun recordVoiceNote() {
        prefs.edit { putLong(KEY_VOICE_NOTES, prefs.getLong(KEY_VOICE_NOTES, 0L) + 1L) }
        refresh()
    }

    /** Moves on to the current day. Call when the numbers come into view. */
    @Synchronized
    fun refresh() {
        _stats.value = read().stats(today())
    }

    private fun read() = DictationCounts(
        allTime = DictationAmount(prefs.getLong(KEY_AUDIO_MS, 0L), prefs.getLong(KEY_WORDS, 0L)),
        days = DictationCounts.decodeDays(prefs.getString(KEY_DAYS, null).orEmpty()),
        voiceNotes = prefs.getLong(KEY_VOICE_NOTES, 0L)
    )

    private fun today(): Long = LocalDate.now().toEpochDay()

    companion object {
        private const val PREFS_NAME = "eqho_dictation_stats"
        private const val KEY_AUDIO_MS = "audio_ms"
        private const val KEY_WORDS = "words"
        private const val KEY_DAYS = "days"
        private const val KEY_VOICE_NOTES = "voice_notes"

        @Volatile
        private var instance: DictationStatsStore? = null

        fun get(context: Context): DictationStatsStore = instance ?: synchronized(this) {
            instance ?: DictationStatsStore(context.applicationContext).also { instance = it }
        }
    }
}
