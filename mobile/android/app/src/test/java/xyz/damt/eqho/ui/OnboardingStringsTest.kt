package xyz.damt.eqho.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the rule: every onboarding string is one sentence (split at natural places, never two sentences). */
class OnboardingStringsTest {
    @Test
    fun everyOnboardingStringIsOneSentence() {
        val file = File("src/main/res/values/strings.xml")
        assertTrue("strings.xml not found at ${file.absolutePath}", file.exists())
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val strings = document.getElementsByTagName("string")
        val twoSentences = Regex("""\.\s+[A-Za-z]""")
        val onboardingKeys = (0 until strings.length)
            .map { strings.item(it) }
            .filter { it.attributes.getNamedItem("name").nodeValue.startsWith("onboarding_") }
        assertTrue("No onboarding string keys found", onboardingKeys.isNotEmpty())
        for (node in onboardingKeys) {
            val key = node.attributes.getNamedItem("name").nodeValue
            assertFalse(
                "$key contains two sentences: \"${node.textContent}\"",
                twoSentences.containsMatchIn(node.textContent)
            )
        }
    }
}
