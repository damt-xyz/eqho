package xyz.damt.eqho.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.BreakIterator
import java.time.LocalDate
import java.util.Locale

/** How much was transcribed: the length of the audio and the number of words, never the words. */
data class DictationAmount(val audioMs: Long = 0L, val words: Long = 0L) {
    operator fun plus(other: DictationAmount) = DictationAmount(audioMs + other.audioMs, words + other.words)

    /** What typing the same words would have taken longer than speaking them. */
    val savedMs: Long
        get() = (words * 60_000L / TYPED_WORDS_PER_MINUTE - audioMs).coerceAtLeast(0L)

    companion object {
        /** Average on phones, 37,000 people: Palin et al., "How do People Type on Mobile Devices?", 2019. */
        const val TYPED_WORDS_PER_MINUTE = 36
    }
}

data class DictationStats(
    val lastSevenDays: DictationAmount = DictationAmount(),
    val allTime: DictationAmount = DictationAmount()
)

/** The totals, plus one amount per day (as days since 1970) for the days that still count. */
internal data class DictationCounts(
    val allTime: DictationAmount = DictationAmount(),
    val days: Map<Long, DictationAmount> = emptyMap()
) {
    fun add(amount: DictationAmount, today: Long) = DictationCounts(
        allTime = allTime + amount,
        days = days.filterKeys { it > today - DAYS } + (today to (days[today] ?: DictationAmount()) + amount)
    )

    fun stats(today: Long) = DictationStats(
        lastSevenDays = days.filterKeys { it in (today - DAYS + 1)..today }.values
            .fold(DictationAmount(), DictationAmount::plus),
        allTime = allTime
    )

    fun encodeDays(): String =
        days.entries.joinToString(",") { (day, amount) -> "$day:${amount.audioMs}:${amount.words}" }

    companion object {
        private const val DAYS = 7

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

    /** Drops the days that are over. Call when the numbers come into view. */
    @Synchronized
    fun refresh() {
        _stats.value = read().stats(today())
    }

    private fun read() = DictationCounts(
        allTime = DictationAmount(prefs.getLong(KEY_AUDIO_MS, 0L), prefs.getLong(KEY_WORDS, 0L)),
        days = DictationCounts.decodeDays(prefs.getString(KEY_DAYS, null).orEmpty())
    )

    private fun today(): Long = LocalDate.now().toEpochDay()

    companion object {
        private const val PREFS_NAME = "eqho_dictation_stats"
        private const val KEY_AUDIO_MS = "audio_ms"
        private const val KEY_WORDS = "words"
        private const val KEY_DAYS = "days"

        @Volatile
        private var instance: DictationStatsStore? = null

        fun get(context: Context): DictationStatsStore = instance ?: synchronized(this) {
            instance ?: DictationStatsStore(context.applicationContext).also { instance = it }
        }
    }
}
