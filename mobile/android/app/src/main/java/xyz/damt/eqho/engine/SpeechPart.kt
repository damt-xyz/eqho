package xyz.damt.eqho.engine

/**
 * A stretch of speech in which only the words that start from [fromMs] on and before [untilMs] are
 * wanted. The sound around them lets a model that guesses the language hear enough to get it right.
 */
class SpeechPart(
    /** 16 kHz mono PCM16, little endian: 32 bytes per millisecond. */
    val pcm16Le: ByteArray,
    val fromMs: Int = 0,
    val untilMs: Int = Int.MAX_VALUE,
    /** Something was said before, so this may start in the middle of a sentence. */
    val goesOn: Boolean = fromMs > 0
) {
    /** Only the wanted stretch, for engines that cannot tell when a word was said. */
    fun wantedPcm16Le(): ByteArray {
        val from = (fromMs * BYTES_PER_MS).coerceAtMost(pcm16Le.size)
        val until = if (untilMs == Int.MAX_VALUE) pcm16Le.size else (untilMs * BYTES_PER_MS).coerceIn(from, pcm16Le.size)
        return if (from == 0 && until == pcm16Le.size) pcm16Le else pcm16Le.copyOfRange(from, until)
    }

    companion object {
        const val BYTES_PER_MS = 32
    }
}

/** What was said in a [SpeechPart]: the wanted words, and those that come after them. */
data class PartTranscript(val text: String, val after: String, val durationMs: Long)

/** An engine that may know when each word was said. */
interface SpeechPartEngine {
    /** Null when the loaded model cannot tell. */
    fun transcribePart(
        part: SpeechPart,
        language: String,
        initialPrompt: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<PartTranscript>?
}

/** Transcribes the wanted words of [part], and the ones after them if the engine can tell. */
fun EqhoNativeEngine.transcribe(
    part: SpeechPart,
    language: String,
    initialPrompt: String,
    removeFillers: Boolean,
    voiceCommands: Boolean
): Result<PartTranscript> =
    (this as? SpeechPartEngine)?.transcribePart(part, language, initialPrompt, removeFillers, voiceCommands)
        ?: transcribePcm16Le(
            pcm16Le = part.wantedPcm16Le(),
            language = language,
            initialPrompt = initialPrompt,
            removeFillers = removeFillers,
            voiceCommands = voiceCommands
        ).map { PartTranscript(text = it.text, after = "", durationMs = it.durationMs) }

/**
 * Splits a transcript at the times of a [SpeechPart]. A word belongs where it starts, so it is
 * never torn apart and never lands on both sides.
 *
 * @param pieces word pieces; a new word starts with a space (or the "▁" the model uses for it)
 * @param startsS when each piece was said, in seconds
 * @return the words between the two times, and the words after them
 */
internal fun splitByTime(pieces: Array<String>, startsS: FloatArray, fromMs: Int, untilMs: Int): Pair<String, String> {
    val wanted = StringBuilder()
    val after = StringBuilder()
    var target: StringBuilder? = null
    for (i in pieces.indices) {
        val piece = pieces[i]
        if (i == 0 || piece.startsWith(' ') || piece.startsWith('▁')) {
            val ms = startsS.getOrElse(i) { 0f } * 1000f
            target = when {
                ms < fromMs -> null
                ms < untilMs -> wanted
                else -> after
            }
        }
        target?.append(piece)
    }
    fun StringBuilder.words() = toString().replace('▁', ' ').trim()
    return wanted.words() to after.words()
}
