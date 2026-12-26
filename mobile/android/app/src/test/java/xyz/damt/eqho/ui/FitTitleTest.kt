package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FitTitleTest {
    private val tenPerLetter: (String) -> Int = { it.length * 10 }

    @Test
    fun titleThatFitsStaysAsItIs() {
        val fitted = fitTitle(listOf("Read your voice\u00A0notes"), 110, canBreakAnywhere = false, tenPerLetter)
        assertEquals(listOf("Read your voice\u00A0notes"), fitted.sentences)
        assertEquals(1f, fitted.scale)
    }

    @Test
    fun tiedWordsPartBeforeTheTitleGetsSmaller() {
        val fitted = fitTitle(listOf("Читайте голосові\u00A0повідомлення"), 130, canBreakAnywhere = false, tenPerLetter)
        assertEquals(listOf("Читайте голосові повідомлення"), fitted.sentences)
        assertEquals(1f, fitted.scale)
    }

    @Test
    fun oneLongWordMakesAllSentencesSmaller() {
        val fitted = fitTitle(listOf("Lies deine", "Sprachnachrichten"), 100, canBreakAnywhere = false, tenPerLetter)
        assertEquals(100 * 0.99f / 170, fitted.scale)
    }

    @Test
    fun chineseAndJapaneseBreakAnywhere() {
        assertEquals(1f, fitTitle(listOf("ボイスメッセージを読む"), 50, canBreakAnywhere = true, tenPerLetter).scale)
    }
}
