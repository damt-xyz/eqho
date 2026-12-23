package xyz.damt.eqho.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TextStyleFontTest {

    /**
     * `style = TextStyle(...)` replaces the theme's text style, so the text silently falls back
     * to the phone's own font. UI code must build on [EqhoTextStyles] instead. EqhoIcons is
     * exempt: it sets the icon font itself.
     */
    @Test
    fun uiCodeNeverDropsTheAppFont() {
        val bareTextStyle = Regex("""(?<![\w.])TextStyle\(""")
        val offenders = findLines { file, line ->
            file.name != "EqhoIcons.kt" && file.name != "EqhoTheme.kt" && bareTextStyle.containsMatchIn(line)
        }
        assertEquals("Use EqhoTextStyles instead of TextStyle(...)", emptyList<String>(), offenders)
    }

    /** One small type scale keeps screens calm. 30 is the wordmark and 32 the price. */
    @Test
    fun uiCodeUsesOnlyTheSharedTextSizes() {
        val allowed = setOf("11", "12", "13", "14", "16", "18", "24", "30", "32")
        val fontSize = Regex("""fontSize = ([0-9.]+)\.sp""")
        val offenders = findLines { _, line ->
            fontSize.findAll(line).any { it.groupValues[1] !in allowed }
        }
        assertEquals("Use a size from the shared scale", emptyList<String>(), offenders)
    }

    private fun findLines(isOffender: (File, String) -> Boolean): List<String> {
        val root = listOf(File("."), File("app"), File("mobile/android/app"))
            .map { File(it, "src/main/java/xyz/damt/eqho") }
            .first { it.isDirectory }
        val files = root.walkTopDown()
            .filter { it.extension == "kt" && !it.path.contains("/ffi/") }
            .toList()
        assertTrue("Expected to scan the UI sources", files.size > 30)
        return files.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                "${file.name}:${index + 1}".takeIf { isOffender(file, line) }
            }
        }
    }
}
