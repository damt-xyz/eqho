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
        // One file and several files, each as audio and as application/ogg.
        assertEquals(4, shareFilters.size)
        shareFilters.forEach { assertTrue(it, "android:label=\"@string/share_target_label\"" in it) }
        assertTrue(source("res/values/strings.xml").contains("<string name=\"share_target_label\">Transcribe</string>"))
    }

    @Test
    fun sharedAudioOpensTheCardAndNotTheWholeApp() {
        val card = source("AndroidManifest.xml").substringAfter(".share.TranscribeCardActivity").substringBefore("</activity>")
        assertEquals(2, Regex("action.SEND\"").findAll(card).count())
        assertEquals(2, Regex("action.SEND_MULTIPLE\"").findAll(card).count())
        assertTrue(source("res/xml/shortcuts.xml").contains("android:targetClass=\"xyz.damt.eqho.share.TranscribeCardActivity\""))
        val category = Regex("category android:name=\"([^\"]+)\"").find(source("res/xml/shortcuts.xml"))!!.groupValues[1]
        assertTrue(source("java/xyz/damt/eqho/share/ShareShortcut.kt").contains("\"$category\""))
    }
}
