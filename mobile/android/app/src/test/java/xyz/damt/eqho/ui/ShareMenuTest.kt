package xyz.damt.eqho.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Eqho's place in Android's share menu: audio comes in under the name "Transcribe". */
class ShareMenuTest {

    private fun source(path: String): String =
        listOf(File("src/main/$path"), File("app/src/main/$path"), File("mobile/android/app/src/main/$path"))
            .first { it.exists() }
            .readText()

    @Test
    fun everyShareFilterSaysWhatEqhoDoesWithTheFile() {
        val shareFilters = Regex("<intent-filter[^>]*>.*?</intent-filter>", RegexOption.DOT_MATCHES_ALL)
            .findAll(source("AndroidManifest.xml"))
            .map { it.value }
            .filter { "android.intent.action.SEND" in it }
            .toList()
        assertEquals(2, shareFilters.size)
        shareFilters.forEach { assertTrue(it, "android:label=\"@string/share_target_label\"" in it) }
        assertTrue(source("res/values/strings.xml").contains("<string name=\"share_target_label\">Transcribe</string>"))
    }
}
