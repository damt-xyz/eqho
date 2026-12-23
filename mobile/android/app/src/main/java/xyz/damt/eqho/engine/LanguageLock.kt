package xyz.damt.eqho.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Keeps the multilingual Parakeet model to the letters of the chosen language.
 *
 * The model guesses the language from the sound and has no setting for it, so Croatian could come
 * out in Cyrillic. The last step of the model (the joiner) gives every word piece a score. The lock
 * adds one more step that makes pieces with letters the language does not have unselectable.
 *
 * It cannot tell languages with the same letters apart; [xyz.damt.eqho.ime.SpeechParts] helps there.
 */
internal object LanguageLock {
    /** Letters besides a-z, which stay allowed everywhere because of names like "WhatsApp". */
    private val LETTERS: Map<String, String> = mapOf(
        "en" to "éï",
        "de" to "äöüßé",
        "it" to "àèéìíîòóùú",
        "es" to "áéíñóúü",
        "pt" to "ãçéáíêóõúâàôü",
        "ru" to "абвгдеёжзийклмнопрстуфхцчшщъыьэюя",
        "nl" to "áâèéêëíïóôöúü",
        "pl" to "ąćęłńóśźż",
        "fr" to "àâæçèéêëîïôœùûüÿ",
        "uk" to "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя",
        "bg" to "абвгдежзийклмнопрстуфхцчшщъьюя",
        "sk" to "áäčďéíĺľňóôŕšťúýž",
        "fi" to "äöåšž",
        "cs" to "áčďéěíňóřšťúůýž",
        "hr" to "čćđšž",
        "ro" to "ăâîșşțţ"
    )

    private const val EVERYWHERE = "ºª"
    private const val PENALTY = -10_000f
    private const val FILE_PREFIX = "joiner.only-"

    /** The model's own name for its scores, and a name of the same length for them before the lock. */
    private val SCORES = "outputs".toByteArray()
    private val UNLOCKED_SCORES = "outputz".toByteArray()

    /** The languages a lock exists for; anything else, such as "auto", stays unlocked. */
    fun languageFor(modelKey: String, language: String): String? =
        language.trim().lowercase().takeIf { modelKey == SherpaOnnxCatalog.PARAKEET_TDT_V3 && it in LETTERS }

    /** The joiner with the lock for [language], written next to the original, or null if that fails. */
    fun lockedJoiner(modelDir: File, joiner: File, tokens: File, language: String): File? {
        val target = File(modelDir, "$FILE_PREFIX$language.onnx")
        return runCatching {
            modelDir.listFiles { file -> file.name.startsWith(FILE_PREFIX) }?.forEach { it.delete() }
            val locked = addLock(joiner.readBytes(), penalties(tokens.readLines(), language)) ?: return null
            target.writeBytes(locked)
            target
        }.onFailure { target.delete() }.getOrNull()
    }

    fun isAllowed(piece: String, language: String): Boolean {
        val letters = LETTERS.getValue(language)
        return piece.all { char ->
            val lower = char.lowercaseChar()
            !char.isLetter() || lower in 'a'..'z' || lower in letters || lower in EVERYWHERE
        }
    }

    /** One number per word piece, in the order of the model's `tokens.txt` ("piece number" per line). */
    fun penalties(tokenLines: List<String>, language: String): FloatArray {
        val pieces = tokenLines.filter { it.isNotBlank() }
        val result = FloatArray(pieces.size)
        for (line in pieces) {
            val piece = line.substringBeforeLast(' ')
            val isControl = piece.startsWith("<") && piece.endsWith(">")
            if (!isControl && !isAllowed(piece, language)) {
                result[line.substringAfterLast(' ').trim().toInt()] = PENALTY
            }
        }
        return result
    }

    /**
     * Adds the lock as one "Add" step at the end of the ONNX file. ONNX is a protobuf, where a part
     * appended to the file is merged into it, so nothing but one name has to change inside.
     *
     * @return null when the file does not look like the joiner this was made for
     */
    fun addLock(joiner: ByteArray, penalties: FloatArray): ByteArray? {
        val writesScores = byteArrayOf(0x12, SCORES.size.toByte()) + SCORES
        val at = joiner.indexOf(writesScores, 0)
        if (at < 0 || joiner.indexOf(writesScores, at + 1) >= 0) return null
        val size = scoreCount(joiner) ?: return null
        if (size < penalties.size) return null

        // After the word pieces come a few scores for how far to move on; they stay as they are.
        val values = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN)
        penalties.forEach { values.putFloat(it) }

        val name = "language_lock".toByteArray()
        val add = field(1, UNLOCKED_SCORES) + field(1, name) + field(2, SCORES) + field(4, "Add".toByteArray())
        val lock = number(1, size) + number(2, 1) + field(8, name) + field(9, values.array())
        val patch = field(7, field(1, add) + field(5, lock))

        val renamed = joiner.copyOf()
        UNLOCKED_SCORES.copyInto(renamed, at + 2)
        return renamed + patch
    }

    /** The last dimension of the model's output, from its description at the end of the file. */
    private fun scoreCount(joiner: ByteArray): Int? {
        val describesScores = byteArrayOf(0x0A, SCORES.size.toByte()) + SCORES
        val from = joiner.indexOf(describesScores, 0)
        if (from < 0) return null
        val label = "Addoutputs_dim_2".toByteArray()
        val last = joiner.indexOf(label, from)
        if (last < 0) return null
        // dim { dim_value: n } follows directly: 0A <length> 08 <n as varint>
        var i = last + label.size
        if (joiner.getOrNull(i) != 0x0A.toByte() || joiner.getOrNull(i + 2) != 0x08.toByte()) return null
        i += 3
        var value = 0
        var shift = 0
        while (i < joiner.size && shift < 28) {
            val byte = joiner[i++].toInt()
            value = value or ((byte and 0x7F) shl shift)
            if (byte and 0x80 == 0) return value
            shift += 7
        }
        return null
    }

    private fun ByteArray.indexOf(part: ByteArray, from: Int): Int =
        (from..size - part.size).firstOrNull { i -> part.indices.all { this[i + it] == part[it] } } ?: -1

    private fun varint(value: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var rest = value
        while (rest > 0x7F) {
            out.write((rest and 0x7F) or 0x80)
            rest = rest ushr 7
        }
        out.write(rest)
        return out.toByteArray()
    }

    private fun number(field: Int, value: Int) = varint(field shl 3) + varint(value)

    private fun field(field: Int, content: ByteArray) =
        varint((field shl 3) or 2) + varint(content.size) + content
}
