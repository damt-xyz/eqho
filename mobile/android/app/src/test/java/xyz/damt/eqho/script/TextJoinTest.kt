package xyz.damt.eqho.script

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.accessibility.spliceTextAtSelection
import xyz.damt.eqho.ime.DictationSessionController

class TextJoinTest {
    @Test
    fun phrasesGetASpaceOnlyInLanguagesThatUseThem() {
        assertEquals("Dobar dan. Kako ste?", joinPhrases(listOf("Dobar dan.", "Kako ste?")))
        assertEquals("안녕하세요. 반갑습니다.", joinPhrases(listOf("안녕하세요.", "반갑습니다.")))
        assertEquals("Xin chào. Bạn khỏe không?", joinPhrases(listOf("Xin chào.", "Bạn khỏe không?")))
        assertEquals("你好。今天很好。", joinPhrases(listOf("你好。", "今天很好。")))
        assertEquals("今日は晴れです。コーヒーを飲みます。", joinPhrases(listOf("今日は晴れです。", "コーヒーを飲みます。")))
    }

    @Test
    fun liveDictationJoinsPhrasesTheSameWay() {
        assertEquals("今天天气很好我们去公园。", DictationSessionController.joinClauses(listOf("今天天气很好", "我们去公园。")))
        assertEquals("Dobar dan. Kako ste?", DictationSessionController.joinClauses(listOf("Dobar dan.", "Kako ste?")))
    }

    @Test
    fun textAddedToAFieldFollowsTheRuleOnBothSides() {
        assertEquals("你好。今天很好。", spliceTextAtSelection("你好。", false, 3, 3, "今天很好。").text)
        assertEquals("你好。今天很好。再见。", spliceTextAtSelection("你好。再见。", false, 3, 3, "今天很好。").text)
        assertEquals("Dobar dan. Kako ste?", spliceTextAtSelection("Dobar dan.", false, 10, 10, "Kako ste?").text)
    }

    @Test
    fun nothingAndSpacesNeedNoSpace() {
        assertFalse(needsSpaceBetween("", "Dan"))
        assertFalse(needsSpaceBetween("Dan", ""))
        assertFalse(needsSpaceBetween("Dan ", "je"))
        assertFalse(needsSpaceBetween("Dan", " je"))
        assertTrue(needsSpaceBetween("Dan", "je"))
    }

    @Test
    fun theThaiAndLaoAmVowelIsOneSign() {
        // As the speech models write it: tone, ring, stroke.
        assertEquals("น้ำกะหล่ำปลี", joinAmVowel("น\u0E49\u0E4D\u0E32กะหล\u0E48\u0E4D\u0E32ปลี"))
        assertEquals("ทำ", joinAmVowel("ท\u0E4D\u0E32"))
        assertEquals("ແມ່ນ\u0EC9\u0EB3", joinAmVowel("ແມ່ນ\u0EC9\u0ECD\u0EB2"))
        assertEquals("ນ\u0EC9\u0EB3", joinAmVowel("ນ\u0ECD\u0EC9\u0EB2"))
        for (fine in listOf("น้ำตา", "Dobar dan.", "ບໍ່ດີ", "สวัสดี")) assertEquals(fine, joinAmVowel(fine))
    }
}
