package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.damt.eqho.data.DictationAmount
import xyz.damt.eqho.data.DictationStats
import xyz.damt.eqho.data.StatsPeriod
import xyz.damt.eqho.i18n.AppLanguage
import xyz.damt.eqho.i18n.Translations
import java.time.LocalDate

class UsageLabelsTest {
    private val today = LocalDate.of(2026, 12, 24).toEpochDay()
    private val stats = DictationStats(today = today)

    private fun labels(period: StatsPeriod) = barLabels(period, stats.bars(period))
    private fun time(period: StatsPeriod, index: Int) = barTime(period, stats.bars(period)[index], today)

    @Test
    fun barsAreNamedSparinglyAndEndWithToday() {
        assertEquals(listOf("Fri", "Sat", "Sun", "Mon", "Tue", "Wed", "Today"), labels(StatsPeriod.WEEK))
        assertEquals(listOf("26 Nov", "3 Dec", "10 Dec", "17 Dec", "Today"), labels(StatsPeriod.MONTH).filter { it.isNotEmpty() })
        assertEquals(listOf("1 Oct", "29 Oct", "26 Nov", "Today"), labels(StatsPeriod.QUARTER).filter { it.isNotEmpty() })
        assertEquals("Jan", labels(StatsPeriod.YEAR).first())
        assertEquals("Dec", labels(StatsPeriod.YEAR).last())
    }

    @Test
    fun aPickedBarSaysWhichTimeItStandsFor() {
        assertEquals("on Wednesday", time(StatsPeriod.WEEK, 5))
        assertEquals("today", time(StatsPeriod.WEEK, 6))
        assertEquals("on 10 December", time(StatsPeriod.MONTH, 15))
        assertEquals("from 18 to 24 December", time(StatsPeriod.QUARTER, 12))
        assertEquals("from 27 November to 3 December", time(StatsPeriod.QUARTER, 9))
        assertEquals("in December", time(StatsPeriod.YEAR, 11))
    }

    @Test
    fun theSentenceUnderTheNumberFits() {
        assertEquals("1 word", UsageMetric.WORDS.run { "${format(1)} ${unit(1)}" })
        assertEquals("2,990 words", UsageMetric.WORDS.run { "${format(2_990)} ${unit(2_990)}" })
        assertEquals("1 h 1 min saved", UsageMetric.SAVED.run { "${format(61 * 60_000L)} ${unit(61)}" })
        assertEquals(60_000L, UsageMetric.SPOKEN.of(DictationAmount(60_000L, 100)))
    }

    @Test
    fun unitsStayWithTheirNumber() {
        assertEquals("3\u00A0h 53\u00A0min", bigFigure("3 h 53 min").text)
        assertEquals("11,400", bigFigure("11,400").text)
    }

    @Test
    fun everyDayInTheSmallChartHasOneLetterInItsOwnScript() {
        val sunday = LocalDate.of(2026, 12, 20).toEpochDay()
        fun week(code: String): String {
            AppLanguage.useForTest(Translations.parse(code, ""))
            return (0L..6L).joinToString("") { weekdayLetter(sunday + it) }
        }
        try {
            assertEquals("BBÇÇCCŞ", week("az"))
            assertEquals("اپمبججہ", week("ur"))
            for (code in listOf("hu", "sq", "th", "lo")) assertEquals(code, 7, week(code).length)
        } finally {
            AppLanguage.useForTest(Translations.ENGLISH)
        }
    }
}
