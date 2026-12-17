package xyz.damt.eqho.ime.keyboard

/**
 * Pure keyboard layout data for the Eqho typing keyboard (phase 1).
 *
 * Layouts are plain data: the Compose UI maps [KeyDef] to visuals (46 dp keys,
 * Phosphor icons for shift/backspace, labels for the rest). No Android or UI
 * types are referenced here. Layer structure follows the Gboard layout decided
 * in the Android redesign: 4 rows for every layer, letters QWERTY, two symbol
 * layers (`?123` and `=\<`).
 *
 * Widths are relative weights: the UI normalizes each row's weights to the
 * available width, so a row with fewer keys automatically gets wider keys.
 */

/** What a key does when pressed. */
enum class KeyType {
    /** Commits [KeyDef.output] as text. */
    TEXT,
    /** Shift / caps lock toggle. */
    SHIFT,
    /** Deletes backwards; the host drives repeat timing. */
    BACKSPACE,
    /** Inserts a space. */
    SPACE,
    /** Editor action or newline, decided per field by [EditorActionMapper]. */
    ENTER,
    /** Switches to another keyboard layer. */
    LAYER_SWITCH,
    /** Emoji slot: a disabled placeholder; no emoji picker in phase 1. */
    EMOJI,
    /** Invisible spacing element used to offset a row (no key is drawn). */
    SPACER
}

/** One key on a keyboard layer. */
data class KeyDef(
    /** Stable unique id within a layer (e.g. "letter_q", "shift"). */
    val id: String,
    /** Display label. The UI may replace it with an icon (shift, backspace). */
    val label: String,
    /** Text committed on press; empty for non-text keys. */
    val output: String,
    /** Relative width; 1.0 is a standard key. */
    val widthWeight: Float,
    val type: KeyType
)

/** One row of keys. */
data class KeyRow(val keys: List<KeyDef>)

/** Identifies the phase-1 layers. */
enum class KeyboardLayerId { LETTERS, LETTERS_EMAIL, SYMBOLS_1, SYMBOLS_2 }

/** A full keyboard layer: 4 rows of keys. */
data class KeyboardLayer(
    val id: KeyboardLayerId,
    val rows: List<KeyRow>
)

object KeyboardLayouts {

    // Stable key ids shared across layers and used by KeyboardController.
    const val KEY_ID_SHIFT = "shift"
    const val KEY_ID_BACKSPACE = "backspace"
    const val KEY_ID_SPACE = "space"
    const val KEY_ID_ENTER = "enter"
    const val KEY_ID_EMOJI = "emoji_slot"
    const val KEY_ID_LAYER_LETTERS = "layer_letters"
    const val KEY_ID_LAYER_SYMBOLS_1 = "layer_symbols_1"
    const val KEY_ID_LAYER_SYMBOLS_2 = "layer_symbols_2"

    /** Letters layer: qwertyuiop / asdfghjkl / shift + zxcvbnm + backspace. */
    val letters: KeyboardLayer = KeyboardLayer(
        id = KeyboardLayerId.LETTERS,
        rows = listOf(
            KeyRow("qwertyuiop".map { ch -> letterKey(ch) }),
            KeyRow(
                listOf(rowSpacer("spacer_start")) +
                    "asdfghjkl".map { ch -> letterKey(ch) } +
                    listOf(rowSpacer("spacer_end"))
            ),
            KeyRow(
                listOf(
                    KeyDef(
                        id = KEY_ID_SHIFT,
                        label = "shift",
                        output = "",
                        widthWeight = 1.5f,
                        type = KeyType.SHIFT
                    )
                ) + "zxcvbnm".map { ch -> letterKey(ch) } + listOf(
                    KeyDef(
                        id = KEY_ID_BACKSPACE,
                        label = "backspace",
                        output = "",
                        widthWeight = 1.5f,
                        type = KeyType.BACKSPACE
                    )
                )
            ),
            KeyRow(
                listOf(
                    KeyDef(
                        id = KEY_ID_LAYER_SYMBOLS_1,
                        label = "?123",
                        output = "",
                        widthWeight = 1.5f,
                        type = KeyType.LAYER_SWITCH
                    ),
                    KeyDef(
                        id = "letter_comma",
                        label = ",",
                        output = ",",
                        widthWeight = 1f,
                        type = KeyType.TEXT
                    ),
                    emojiKey(),
                    KeyDef(
                        id = KEY_ID_SPACE,
                        label = "space",
                        output = " ",
                        widthWeight = 5f,
                        type = KeyType.SPACE
                    ),
                    KeyDef(
                        id = "letter_period",
                        label = ".",
                        output = ".",
                        widthWeight = 1f,
                        type = KeyType.TEXT
                    ),
                    KeyDef(
                        id = KEY_ID_ENTER,
                        label = "enter",
                        output = "",
                        widthWeight = 1.5f,
                        type = KeyType.ENTER
                    )
                )
            )
        )
    )

    /**
     * Letters layer variant for e-mail fields: the comma slot becomes "@" so
     * the most-needed key for an address sits on the main layer.
     */
    val lettersEmail: KeyboardLayer = KeyboardLayer(
        id = KeyboardLayerId.LETTERS_EMAIL,
        rows = letters.rows.map { row ->
            KeyRow(
                row.keys.map { key ->
                    if (key.id == "letter_comma") {
                        KeyDef(
                            id = "letter_at",
                            label = "@",
                            output = "@",
                            widthWeight = 1f,
                            type = KeyType.TEXT
                        )
                    } else {
                        key
                    }
                }
            )
        }
    )

    /** First symbols layer, opened by the `?123` key. */
    val symbols1: KeyboardLayer = KeyboardLayer(
        id = KeyboardLayerId.SYMBOLS_1,
        rows = listOf(
            KeyRow("1234567890".map { ch -> symbolKey(KeyboardLayerId.SYMBOLS_1, ch) }),
            KeyRow("-/:;()$&@\"".map { ch -> symbolKey(KeyboardLayerId.SYMBOLS_1, ch) }),
            KeyRow(
                listOf(
                    KeyDef(
                        id = KEY_ID_LAYER_SYMBOLS_2,
                        label = "=\\<",
                        output = "",
                        widthWeight = 1.5f,
                        type = KeyType.LAYER_SWITCH
                    )
                ) + ".,?!'".map { ch -> symbolKey(KeyboardLayerId.SYMBOLS_1, ch) } + listOf(
                    KeyDef(
                        id = KEY_ID_BACKSPACE,
                        label = "backspace",
                        output = "",
                        widthWeight = 1.5f,
                        type = KeyType.BACKSPACE
                    )
                )
            ),
            KeyRow(bottomRow())
        )
    )

    /** Second symbols layer, opened by the `=\<` key. */
    val symbols2: KeyboardLayer = KeyboardLayer(
        id = KeyboardLayerId.SYMBOLS_2,
        rows = listOf(
            KeyRow("~`|·√π÷×¶∆".map { ch -> symbolKey(KeyboardLayerId.SYMBOLS_2, ch) }),
            KeyRow("£€¥¢^°={}\\".map { ch -> symbolKey(KeyboardLayerId.SYMBOLS_2, ch) }),
            KeyRow(
                listOf(
                    KeyDef(
                        id = KEY_ID_LAYER_SYMBOLS_1,
                        label = "?123",
                        output = "",
                        widthWeight = 1.5f,
                        type = KeyType.LAYER_SWITCH
                    )
                ) + "<>_#%".map { ch -> symbolKey(KeyboardLayerId.SYMBOLS_2, ch) } + listOf(
                    KeyDef(
                        id = KEY_ID_BACKSPACE,
                        label = "backspace",
                        output = "",
                        widthWeight = 1.5f,
                        type = KeyType.BACKSPACE
                    )
                )
            ),
            KeyRow(bottomRow())
        )
    )

    /** Returns the layer for [layerId]. */
    fun layerFor(layerId: KeyboardLayerId): KeyboardLayer = when (layerId) {
        KeyboardLayerId.LETTERS -> letters
        KeyboardLayerId.LETTERS_EMAIL -> lettersEmail
        KeyboardLayerId.SYMBOLS_1 -> symbols1
        KeyboardLayerId.SYMBOLS_2 -> symbols2
    }

    /**
     * Shift only uppercases basic Latin letters: "q" becomes "Q", but symbol
     * keys keep their glyph ("π" stays "π", digits stay digits).
     */
    fun applyShiftToLabel(label: String): String =
        label.map { ch -> if (ch in 'a'..'z') ch.uppercaseChar() else ch }
            .joinToString(separator = "")

    /**
     * Bottom row shared by both symbol layers: ABC, comma, emoji placeholder,
     * space, period, enter.
     */
    private fun bottomRow(): List<KeyDef> = listOf(
        KeyDef(
            id = KEY_ID_LAYER_LETTERS,
            label = "ABC",
            output = "",
            widthWeight = 1.5f,
            type = KeyType.LAYER_SWITCH
        ),
        KeyDef(
            id = "symbols_comma",
            label = ",",
            output = ",",
            widthWeight = 1f,
            type = KeyType.TEXT
        ),
        emojiKey(),
        KeyDef(
            id = KEY_ID_SPACE,
            label = "space",
            output = " ",
            widthWeight = 5f,
            type = KeyType.SPACE
        ),
        KeyDef(
            id = "symbols_period",
            label = ".",
            output = ".",
            widthWeight = 1f,
            type = KeyType.TEXT
        ),
        KeyDef(
            id = KEY_ID_ENTER,
            label = "enter",
            output = "",
            widthWeight = 1.5f,
            type = KeyType.ENTER
        )
    )

    private fun letterKey(ch: Char): KeyDef = KeyDef(
        id = "letter_$ch",
        label = ch.toString(),
        output = ch.toString(),
        widthWeight = 1f,
        type = KeyType.TEXT
    )

    private fun symbolKey(layer: KeyboardLayerId, ch: Char): KeyDef = KeyDef(
        id = "${layer.name.lowercase()}_$ch",
        label = ch.toString(),
        output = ch.toString(),
        widthWeight = 1f,
        type = KeyType.TEXT
    )

    /** Disabled emoji placeholder shown between comma and space on every layer. */
    private fun emojiKey(): KeyDef = KeyDef(
        id = KEY_ID_EMOJI,
        label = "smiley",
        output = "",
        widthWeight = 1f,
        type = KeyType.EMOJI
    )

    /** Half-width invisible element used to offset the middle letter row. */
    private fun rowSpacer(id: String): KeyDef = KeyDef(
        id = id,
        label = "",
        output = "",
        widthWeight = 0.5f,
        type = KeyType.SPACER
    )
}
