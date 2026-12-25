package xyz.damt.eqho.script

import java.lang.Character.UnicodeBlock
import java.lang.Character.UnicodeScript

/** Chinese and Japanese are written without spaces between words and sentences. Korean has them. */
private fun isWrittenWithoutSpaces(codePoint: Int): Boolean =
    UnicodeScript.of(codePoint) == UnicodeScript.HAN || when (UnicodeBlock.of(codePoint)) {
        UnicodeBlock.HIRAGANA, UnicodeBlock.KATAKANA,
        UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION, UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS -> true
        else -> false
    }

/** True when a space has to go between [before] and [after], the end and the start of two texts. */
internal fun needsSpaceBetween(before: CharSequence, after: CharSequence): Boolean =
    before.isNotEmpty() && after.isNotEmpty() &&
        !before.last().isWhitespace() && !after.first().isWhitespace() &&
        !isWrittenWithoutSpaces(Character.codePointBefore(before, before.length)) &&
        !isWrittenWithoutSpaces(Character.codePointAt(after, 0))

/** Phrases one after another as one text. */
internal fun joinPhrases(phrases: List<String>): String = buildString {
    for (phrase in phrases.map { it.trim() }) {
        if (needsSpaceBetween(this, phrase)) append(' ')
        append(phrase)
    }
}
