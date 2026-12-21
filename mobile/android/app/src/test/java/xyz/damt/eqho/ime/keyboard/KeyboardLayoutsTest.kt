package xyz.damt.eqho.ime.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLayoutsTest {

    private val allLayers = listOf(
        KeyboardLayouts.letters,
        KeyboardLayouts.lettersEmail,
        KeyboardLayouts.symbols1,
        KeyboardLayouts.symbols2
    )

    @Test
    fun everyLayerHasFourRows() {
        allLayers.forEach { layer ->
            assertEquals("layer ${layer.id} must have 4 rows", 4, layer.rows.size)
        }
    }

    @Test
    fun layerForReturnsMatchingLayer() {
        assertEquals(KeyboardLayouts.letters, KeyboardLayouts.layerFor(KeyboardLayerId.LETTERS))
        assertEquals(KeyboardLayouts.lettersEmail, KeyboardLayouts.layerFor(KeyboardLayerId.LETTERS_EMAIL))
        assertEquals(KeyboardLayouts.symbols1, KeyboardLayouts.layerFor(KeyboardLayerId.SYMBOLS_1))
        assertEquals(KeyboardLayouts.symbols2, KeyboardLayouts.layerFor(KeyboardLayerId.SYMBOLS_2))
    }

    @Test
    fun emailLettersLayerSwapsCommaForAtSign() {
        val bottom = KeyboardLayouts.lettersEmail.rows[3].keys
        val atKey = bottom[1]
        assertEquals("letter_at", atKey.id)
        assertEquals("@", atKey.label)
        assertEquals("@", atKey.output)
        assertEquals(KeyType.TEXT, atKey.type)

        // Everything else matches the plain letters layer.
        assertEquals(
            KeyboardLayouts.letters.rows.mapIndexed { index, row ->
                row.keys.filterNot { it.id == "letter_comma" }.map { it.id }
            },
            KeyboardLayouts.lettersEmail.rows.mapIndexed { index, row ->
                row.keys.filterNot { it.id == "letter_at" }.map { it.id }
            }
        )
    }

    @Test
    fun shiftOnlyUppercasesLatinLetters() {
        assertEquals("Q", KeyboardLayouts.applyShiftToLabel("q"))
        assertEquals("ABC", KeyboardLayouts.applyShiftToLabel("abc"))
        // Symbol keys keep their glyph under shift.
        assertEquals("π", KeyboardLayouts.applyShiftToLabel("π"))
        assertEquals("5", KeyboardLayouts.applyShiftToLabel("5"))
        assertEquals("@", KeyboardLayouts.applyShiftToLabel("@"))
    }

    @Test
    fun qwertyRow1IsQToP() {
        val row = KeyboardLayouts.letters.rows[0]
        assertEquals("qwertyuiop", row.keys.map { it.output }.joinToString(""))
        row.keys.forEach { key ->
            assertEquals(KeyType.TEXT, key.type)
            assertEquals(1f, key.widthWeight, 0f)
            assertEquals(key.output, key.label)
        }
    }

    @Test
    fun qwertyRow2IsAToL() {
        val row = KeyboardLayouts.letters.rows[1]
        assertEquals("asdfghjkl", row.keys.map { it.output }.joinToString(""))
        // Half-width spacers offset the row like on Gboard.
        assertEquals(KeyType.SPACER, row.keys.first().type)
        assertEquals(KeyType.SPACER, row.keys.last().type)
        assertEquals(0.5f, row.keys.first().widthWeight, 0f)
    }

    @Test
    fun qwertyRow3IsShiftZxmBackspace() {
        val row = KeyboardLayouts.letters.rows[2]
        val shiftKey = row.keys.first()
        assertEquals(KeyboardLayouts.KEY_ID_SHIFT, shiftKey.id)
        assertEquals(KeyType.SHIFT, shiftKey.type)
        assertEquals(1.5f, shiftKey.widthWeight, 0f)

        val letters = row.keys.subList(1, row.keys.size - 1)
        assertEquals("zxcvbnm", letters.map { it.output }.joinToString(""))

        val backspace = row.keys.last()
        assertEquals(KeyboardLayouts.KEY_ID_BACKSPACE, backspace.id)
        assertEquals(KeyType.BACKSPACE, backspace.type)
        assertEquals(1.5f, backspace.widthWeight, 0f)
    }

    @Test
    fun qwertyBottomRowIsSymbolsToggleCommaGlobeSpacePeriodEnter() {
        val row = KeyboardLayouts.letters.rows[3]
        val ids = row.keys.map { it.id }
        assertEquals(
            listOf(
                KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1,
                "letter_comma",
                KeyboardLayouts.KEY_ID_GLOBE,
                KeyboardLayouts.KEY_ID_SPACE,
                "letter_period",
                KeyboardLayouts.KEY_ID_ENTER
            ),
            ids
        )
        val types = row.keys.map { it.type }
        assertEquals(
            listOf(
                KeyType.LAYER_SWITCH,
                KeyType.TEXT,
                KeyType.GLOBE,
                KeyType.SPACE,
                KeyType.TEXT,
                KeyType.ENTER
            ),
            types
        )
        assertEquals(" ", row.keys[3].output)
        assertEquals(4.5f, row.keys[3].widthWeight, 0f)
    }

    @Test
    fun symbols1RowsMatchGboardLayout() {
        val layer = KeyboardLayouts.symbols1
        assertEquals("1234567890", layer.rows[0].keys.map { it.output }.joinToString(""))
        assertEquals("-/:;()$&@\"", layer.rows[1].keys.map { it.output }.joinToString(""))

        val row3 = layer.rows[2]
        assertEquals(KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_2, row3.keys.first().id)
        assertEquals("=\\<", row3.keys.first().label)
        assertEquals(KeyType.LAYER_SWITCH, row3.keys.first().type)
        assertEquals(".,?!'", row3.keys.subList(1, row3.keys.size - 1).map { it.output }.joinToString(""))
        assertEquals(KeyboardLayouts.KEY_ID_BACKSPACE, row3.keys.last().id)
    }

    @Test
    fun symbols2RowsMatchGboardLayout() {
        val layer = KeyboardLayouts.symbols2
        assertEquals("~`|·√π÷×¶∆", layer.rows[0].keys.map { it.output }.joinToString(""))
        assertEquals("£€¥¢^°={}\\", layer.rows[1].keys.map { it.output }.joinToString(""))

        val row3 = layer.rows[2]
        assertEquals(KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1, row3.keys.first().id)
        assertEquals("?123", row3.keys.first().label)
        assertEquals("<>_#%", row3.keys.subList(1, row3.keys.size - 1).map { it.output }.joinToString(""))
        assertEquals(KeyboardLayouts.KEY_ID_BACKSPACE, row3.keys.last().id)
    }

    @Test
    fun symbolLayersHaveAbcToggleGlobeAndSpaceInBottomRow() {
        listOf(KeyboardLayouts.symbols1, KeyboardLayouts.symbols2).forEach { layer ->
            val bottom = layer.rows[3].keys
            assertEquals(KeyboardLayouts.KEY_ID_LAYER_LETTERS, bottom.first().id)
            assertEquals("ABC", bottom.first().label)
            assertEquals(KeyType.LAYER_SWITCH, bottom.first().type)
            assertEquals(KeyboardLayouts.KEY_ID_GLOBE, bottom[2].id)
            assertEquals(KeyType.GLOBE, bottom[2].type)
            assertEquals(4.5f, bottom[3].widthWeight, 0f)
            assertEquals(KeyType.ENTER, bottom.last().type)
        }
    }

    @Test
    fun keyIdsAreUniqueWithinEachLayer() {
        allLayers.forEach { layer ->
            val allIds = layer.rows.flatMap { row -> row.keys.map { it.id } }
            assertEquals(
                "duplicate ids in layer ${layer.id}",
                allIds.size,
                allIds.toSet().size
            )
        }
    }

    @Test
    fun everyKeyHasNonBlankLabelAndPositiveWeight() {
        allLayers.forEach { layer ->
            layer.rows.flatMap { it.keys }.forEach { key ->
                if (key.type != KeyType.SPACER) {
                    assertTrue("blank label on ${key.id}", key.label.isNotBlank())
                }
                assertTrue("non-positive weight on ${key.id}", key.widthWeight > 0f)
            }
        }
    }

    @Test
    fun textKeysCommitTheirLabelAndSpecialKeysCommitNothing() {
        allLayers.forEach { layer ->
            layer.rows.flatMap { it.keys }.forEach { key ->
                when (key.type) {
                    KeyType.TEXT -> assertEquals(key.label, key.output)
                    KeyType.SPACE -> assertEquals(" ", key.output)
                    KeyType.SHIFT, KeyType.BACKSPACE, KeyType.ENTER, KeyType.LAYER_SWITCH,
                    KeyType.EMOJI, KeyType.GLOBE, KeyType.SPACER ->
                        assertEquals("", key.output)
                }
            }
        }
    }

    @Test
    fun longPressHintsMatchGboardAcrossLettersAndEmailLayers() {
        val expectedRows = listOf(
            "1234567890",
            "@#\$_&-+()",
            "*\"':;!?"
        )
        listOf(KeyboardLayerId.LETTERS, KeyboardLayerId.LETTERS_EMAIL).forEach { layer ->
            expectedRows.forEachIndexed { rowIndex, expected ->
                expected.forEachIndexed { letterIndex, ch ->
                    assertEquals(
                        "layer=$layer row=$rowIndex col=$letterIndex",
                        ch.toString(),
                        KeyboardLayouts.longPressHintFor(layer, rowIndex, letterIndex)
                    )
                }
                // Extra non-English letter keys beyond Gboard's hint map get no superscript hint.
                assertNull(KeyboardLayouts.longPressHintFor(layer, rowIndex, expected.length))
                assertNull(KeyboardLayouts.longPressHintFor(layer, rowIndex, expected.length + 1))
                assertNull(KeyboardLayouts.longPressHintFor(layer, rowIndex, -1))
            }
            // Bottom row has no superscript hints.
            assertNull(KeyboardLayouts.longPressHintFor(layer, 3, 0))
            assertNull(KeyboardLayouts.longPressHintFor(layer, 3, 1))
        }
    }

    @Test
    fun longPressHintsAreNullOnSymbolLayers() {
        listOf(KeyboardLayerId.SYMBOLS_1, KeyboardLayerId.SYMBOLS_2).forEach { layer ->
            for (rowIndex in 0..3) {
                for (letterIndex in 0..9) {
                    assertNull(KeyboardLayouts.longPressHintFor(layer, rowIndex, letterIndex))
                }
            }
        }
    }

    @Test
    fun longPressOptionsCombinesHintFirstThenDeduplicatedVariants() {
        assertEquals("1", KeyboardLayouts.longPressOptions("q", "1"))
        assertEquals("_", KeyboardLayouts.longPressOptions("f", "_"))
        assertEquals("3éèêëěę", KeyboardLayouts.longPressOptions("e", "3"))
        assertEquals("@áàâäãåąăæ", KeyboardLayouts.longPressOptions("a", "@"))
        assertEquals("?!…:;", KeyboardLayouts.longPressOptions(".", null))
        assertEquals("", KeyboardLayouts.longPressOptions("w", null))
        // Hint already present in variants is kept first without duplication.
        assertEquals("!?…:;", KeyboardLayouts.longPressOptions(".", "!"))
    }

    @Test
    fun formatSpaceBarLabelHandlesSingleAndMultipleLanguages() {
        assertEquals("English", formatSpaceBarLabel("en", listOf("en"), "English"))
        assertEquals("English", formatSpaceBarLabel("en", emptyList(), "English"))
        assertEquals("English", formatSpaceBarLabel("en", listOf("en", "en"), "English"))

        assertEquals("EN • CS", formatSpaceBarLabel("en", listOf("en", "cs"), "English"))
        assertEquals("CS • EN", formatSpaceBarLabel("cs", listOf("en", "cs"), "Čeština"))
        assertEquals("EN • CS • DE", formatSpaceBarLabel("en", listOf("en", "cs", "de"), "English"))
        // Capped at 3 codes with the active language always first.
        assertEquals(
            "DE • EN • CS",
            formatSpaceBarLabel("de", listOf("en", "cs", "de", "fr", "es"), "Deutsch")
        )
    }
}
