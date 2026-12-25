package xyz.damt.eqho.engine

import xyz.damt.eqho.models.SherpaModelFiles
import java.io.File

/** The native calls behind [TinyAsrEngine], so tests can run without the library. */
interface TinyAsrNative {
    fun load(packDir: String, threads: Int)
    fun unload()

    /** The sentences that were said, in order. */
    fun transcribe(pcm16Le: ByteArray, language: String): List<String>
}

/**
 * Runs a TinyASR language pack through the shared Rust engine. Everything runs on the processor.
 *
 * It never throws: failures come back as `Result.failure`, like those of [SherpaEqhoEngine]. One lock
 * guards loading, unloading and transcribing, so a pack is never closed while it is being used.
 */
class TinyAsrEngine(
    private val postProcessor: EqhoNativeEngine,
    private val native: TinyAsrNative
) {
    companion object {
        const val BACKEND_LABEL = "TinyASR (CPU)"
        private const val DEFAULT_NUM_THREADS = 4
        private val NO_SPACE_LANGUAGES = setOf("zh", "ja")
    }

    private val nativeLock = Any()

    /** Written only while holding [nativeLock]; volatile so the main thread can read it without waiting. */
    @Volatile
    private var loadedKey: String = ""

    fun isLoaded(): Boolean = loadedKey.isNotEmpty()

    fun load(packDirPath: String, threads: Int = 0): Result<Unit> = synchronized(nativeLock) {
        unload()
        val dir = File(packDirPath)
        val files = FolderModels.filesForKey(dir.name)
            ?: return Result.failure(IllegalStateException("Unknown language pack: ${dir.name}"))
        if (!SherpaModelFiles.isComplete(dir, files) || !SherpaModelFiles.isVerified(dir)) {
            return Result.failure(IllegalStateException("The language pack ${dir.name} is not complete; download it again."))
        }
        return runNative("Failed to load the language pack ${dir.name}") {
            native.load(dir.absolutePath, if (threads > 0) threads else DEFAULT_NUM_THREADS)
            loadedKey = dir.name
        }
    }

    fun unload() = synchronized(nativeLock) {
        if (loadedKey.isEmpty()) return
        loadedKey = ""
        runNative("Failed to unload the language pack") { native.unload() }
        Unit
    }

    fun transcribePcm16Le(
        pcm16Le: ByteArray,
        language: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<TranscriptResult> {
        // Silence never reaches the model: it would answer with a made-up "thank you".
        if (isNearSilence(pcm16LeToShortArray(pcm16Le))) return Result.success(TranscriptResult("", 0L, language))
        val startMs = System.currentTimeMillis()
        val sentences = synchronized(nativeLock) {
            if (!isLoaded()) return Result.failure(IllegalStateException("No language pack is loaded"))
            runNative("Transcription failed") {
                native.transcribe(pcm16Le, TinyAsrCatalog.languageFor(loadedKey, language, language))
            }
        }
        val inferenceMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
        return sentences.map { heard ->
            TranscriptResult(
                text = postProcessor.formatTranscript(
                    rawText = heard.joinToString(if (language.trim().lowercase() in NO_SPACE_LANGUAGES) "" else " "),
                    language = language,
                    removeFillers = removeFillers,
                    voiceCommands = voiceCommands
                ),
                durationMs = inferenceMs,
                language = language
            )
        }
    }

    private fun <T> runNative(what: String, block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (t: Throwable) {
        Result.failure(IllegalStateException("$what: ${t.message ?: t.javaClass.simpleName}", t))
    }
}
