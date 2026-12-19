package xyz.damt.eqho.ui

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class VisibleQualityCopyTest {
    @Test fun languageDictateAudioAndOnboardingLabelsHideTechnicalNames() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val forbidden = Regex("\\b(Turbo|Flash|Mini|Global|European)\\b", RegexOption.IGNORE_CASE)
        val files = listOf("LanguageTab.kt", "DictateTab.kt", "TranscribeTab.kt", "OnboardingFlow.kt", "DiagnosticsDialog.kt")
        files.forEach { name ->
            File(main, "java/xyz/damt/eqho/ui/$name").readLines().filter {
                !it.trimStart().startsWith("//") && Regex("(text|title|label|value) = \\\"").containsMatchIn(it)
            }.forEach { line -> assertFalse("$name: $line", forbidden.containsMatchIn(line)) }
        }
        File(main, "res/values/strings.xml").readLines().filter { it.contains("<string ") }
            .map { it.substringAfter('>').substringBefore("</string>") }
            .forEach { assertFalse(it, forbidden.containsMatchIn(it)) }
    }
}
