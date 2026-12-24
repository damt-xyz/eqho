package xyz.damt.eqho.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.damt.eqho.ui.formatStatsTime
import xyz.damt.eqho.ui.formatStatsWords
import java.time.LocalDate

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
        assertEquals("every day is kept", 11, counts.days.size)
    }

    @Test
    fun everyPeriodEndsTodayAndAddsUpItsDays() {
        val today = LocalDate.of(2026, 12, 24).toEpochDay()
        var counts = DictationCounts()
        for (day in today - 399..today) counts = counts.add(DictationAmount(minute, 10), day)
        val stats = counts.stats(today)
        val expected = mapOf(
            StatsPeriod.WEEK to (7 to 7L),
            StatsPeriod.MONTH to (30 to 30L),
            StatsPeriod.QUARTER to (13 to 91L),
            // January to 24 December 2026
            StatsPeriod.YEAR to (12 to 358L)
        )
        for ((period, size) in expected) {
            val bars = stats.bars(period)
            assertEquals("$period bars", size.first, bars.size)
            assertEquals("$period ends today", today, bars.last().lastDay)
            assertEquals("$period total", DictationAmount(size.second * minute, size.second * 10), stats.total(period))
            bars.zipWithNext { a, b -> assertEquals("$period has no gap or overlap", a.lastDay + 1, b.firstDay) }
        }
    }

    @Test
    fun aYearIsCutIntoCalendarMonths() {
        val today = LocalDate.of(2027, 2, 10).toEpochDay()
        val counts = DictationCounts()
            .add(DictationAmount(minute, 1), LocalDate.of(2026, 2, 28).toEpochDay())
            .add(DictationAmount(minute, 2), LocalDate.of(2026, 3, 1).toEpochDay())
            .add(DictationAmount(minute, 4), LocalDate.of(2027, 1, 31).toEpochDay())
            .add(DictationAmount(minute, 8), today)
        val bars = counts.stats(today).bars(StatsPeriod.YEAR)
        assertEquals(listOf(2L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 4L, 8L), bars.map { it.amount.words })
    }

    @Test
    fun olderUseWithoutDaysIsPointedOut() {
        val old = DictationCounts(allTime = DictationAmount(9 * minute, 900), days = mapOf(50L to DictationAmount(minute, 100)))
        assertEquals(50L, old.stats(52).daysKnownSince)
        assertEquals(50L, old.add(DictationAmount(minute, 5), 52).stats(52).daysKnownSince)
        assertNull(DictationCounts().add(DictationAmount(minute, 5), 52).stats(52).daysKnownSince)
        assertNull(DictationStats().daysKnownSince)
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
        assertEquals("12 h 30 min", formatStatsTime(750 * minute))
        assertEquals("101 h", formatStatsTime(100 * 60 * minute + 40 * minute))
        assertEquals("24,310", formatStatsWords(24_310))
    }
}
