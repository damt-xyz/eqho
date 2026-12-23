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
        val root = listOf(File("."), File("app"), File("mobile/android/app"))
            .map { File(it, "src/main/java/xyz/damt/eqho") }
            .first { it.isDirectory }
        val bareTextStyle = Regex("""(?<![\w.])TextStyle\(""")
        val files = root.walkTopDown()
            .filter { it.extension == "kt" }
            .filterNot { it.path.contains("/ffi/") }
            .filterNot { it.name == "EqhoIcons.kt" || it.name == "EqhoTheme.kt" }
            .toList()
        assertTrue("Expected to scan the UI sources", files.size > 30)

        val offenders = files.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                "${file.name}:${index + 1}".takeIf { bareTextStyle.containsMatchIn(line) }
            }
        }
        assertEquals("Use EqhoTextStyles instead of TextStyle(...)", emptyList<String>(), offenders)
    }
}
