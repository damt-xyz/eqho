package xyz.damt.eqho.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the rule: every onboarding string is one sentence (split at natural places, never two sentences). */
class OnboardingStringsTest {
    @Test
    fun everyOnboardingStringIsOneSentence() {
        val code = File("src/main/java/xyz/damt/eqho/ui/OnboardingFlow.kt").readText()
        val lines = Regex("""(?:title|subtitle) = listOf\((.*?)\n\s*\)\n?""", RegexOption.DOT_MATCHES_ALL).findAll(code)
            .flatMap { list -> Regex("""\btr\("((?:[^"\\]|\\.)*)"\)""").findAll(list.groupValues[1]) }
            .map { it.groupValues[1] }
            .toList()
        assertTrue("Only ${lines.size} onboarding lines found", lines.size >= 15)
        val twoSentences = Regex("""\.\s+[A-Za-z]""")
        for (line in lines) assertFalse("Two sentences: \"$line\"", twoSentences.containsMatchIn(line))
    }
}
