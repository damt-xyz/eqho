package xyz.damt.eqho.data

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.damt.eqho.ui.allTimeText
import xyz.damt.eqho.ui.formatStatsTime
import xyz.damt.eqho.ui.formatStatsWords

class DictationStatsTest {
    private val minute = 60_000L

    @Test
    fun theWeekIsTodayAndTheSixDaysBefore() {
        var counts = DictationCounts()
        for (day in 100L..110L) counts = counts.add(DictationAmount(minute, 100), today = day)
        assertEquals(DictationAmount(7 * minute, 700), counts.stats(110).lastSevenDays)
        assertEquals(DictationAmount(6 * minute, 600), counts.stats(111).lastSevenDays)
        assertEquals(DictationAmount(), counts.stats(117).lastSevenDays)
        assertEquals("nothing is lost overall", DictationAmount(11 * minute, 1_100), counts.stats(200).allTime)
        assertEquals("old days are not kept", 7, counts.days.size)
    }

    @Test
    fun severalDictationsOnOneDayAddUp() {
        val counts = DictationCounts().add(DictationAmount(1_000, 3), 5).add(DictationAmount(2_000, 4), 5)
        assertEquals(DictationAmount(3_000, 7), counts.stats(5).lastSevenDays)
        assertEquals(counts.stats(5).lastSevenDays, counts.stats(5).allTime)
    }

    @Test
    fun aClockThatWasAheadDoesNotCountTheFuture() {
        val counts = DictationCounts().add(DictationAmount(1_000, 3), 50).add(DictationAmount(2_000, 4), 20)
        assertEquals(DictationAmount(2_000, 4), counts.stats(20).lastSevenDays)
        assertEquals(DictationAmount(3_000, 7), counts.stats(20).allTime)
    }

    @Test
    fun daysSurviveSavingAndDamagedEntriesAreSkipped() {
        val counts = DictationCounts().add(DictationAmount(1_000, 3), 5).add(DictationAmount(2_000, 4), 6)
        assertEquals(counts.days, DictationCounts.decodeDays(counts.encodeDays()))
        assertEquals(emptyMap<Long, DictationAmount>(), DictationCounts.decodeDays(""))
        assertEquals(mapOf(6L to DictationAmount(2, 3)), DictationCounts.decodeDays("5:x:1,6:2:3,7"))
    }

    @Test
    fun wordsAreCountedWithoutPunctuation() {
        assertEquals(0, countWords(""))
        assertEquals(0, countWords(" … – , "))
        assertEquals(4, countWords("Hello, world! It's fine."))
        assertEquals(6, countWords("Želim čašu vode, a ti\n12?"))
    }

    @Test
    fun timeSavedIsTypingMinusSpeakingAndNeverNegative() {
        assertEquals(9 * minute, DictationAmount(minute, 360).savedMs)
        assertEquals(0, DictationAmount(10 * minute, 36).savedMs)
        assertEquals(0, DictationAmount().savedMs)
    }

    @Test
    fun numbersAreShortAndReadable() {
        assertEquals("0 min", formatStatsTime(0))
        assertEquals("1 min", formatStatsTime(4_000))
        assertEquals("24 min", formatStatsTime(24 * minute + 10_000))
        assertEquals("1 h", formatStatsTime(59 * minute + 40_000))
        assertEquals("1 h 5 min", formatStatsTime(65 * minute))
        assertEquals("9 h 59 min", formatStatsTime(599 * minute))
        assertEquals("13 h", formatStatsTime(750 * minute))
        assertEquals("24,310", formatStatsWords(24_310))
        assertEquals("All time: 2 h, 1,200 words", allTimeText(DictationAmount(120 * minute, 1_200)))
        assertEquals("All time: 1 min, 1 word", allTimeText(DictationAmount(900, 1)))
    }
}
