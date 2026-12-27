package xyz.damt.eqho.engine

import java.io.ByteArrayOutputStream
import kotlin.math.sqrt
import xyz.damt.eqho.ui.recommendedVerifiedModelKey

/**
 * One file of a multi-file offline model download set (sherpa-onnx models):
 * exact size + SHA-256, verified after download for "installed" status.
 *
 * [url] is the primary host; [fallbackUrls] are tried in order only when the
 * primary host fails (HTTP error, network error, hash mismatch, stalled
 * transfer). The files are byte-identical on every host, so the pinned
 * [sha256] is enforced whichever host serves the bytes.
 */
data class ModelFileSpec(
    val filename: String,
    val bytes: Long,
    val sha256: String,
    val url: String,
    val fallbackUrls: List<String> = emptyList()
) {
    /** Download hosts in try-order: the primary [url] first, then [fallbackUrls]. */
    val orderedUrls: List<String> get() = listOf(url) + fallbackUrls
}

data class MobileModelInfo(
    val key: String,
    val name: String,
    val sizeMb: Long,
    val ramRequirementMb: Long,
    val recommended: Boolean,
    val description: String,
    val ggmlFilename: String = "ggml-$key.bin",
    val downloadUrl: String = "",
    val englishOnly: Boolean = false,
    /** Non-empty for folder models (sherpa-onnx, TinyASR): the exact file set stored under models/onnx/&lt;key&gt;/. */
    val onnxFiles: List<ModelFileSpec> = emptyList(),
    /** Non-empty when the model supports an explicit language list (e.g. Parakeet v3's 16 languages). */
    val languages: List<String> = emptyList()
) {
    val isOnnxModel: Boolean get() = onnxFiles.isNotEmpty()
}

data class LanguageInfo(
    val code: String,
    val name: String,
    val tier: String
)

data class TranscriptResult(
    val text: String,
    val durationMs: Long,
    val language: String
)

data class VadEvaluation(
    val rms: Float,
    val level: Float,
    val threshold: Float,
    val isSpeech: Boolean,
    val silenceMs: Long,
    val speechDetected: Boolean,
    val shouldAutoStop: Boolean
)

data class EngineBackendInfo(
    val version: String,
    val activeBackend: String,
    val cpuVariant: String,
    val gpuActive: Boolean,
    val loadMs: Long,
    val rssMb: Long
)

data class ProcessMemorySnapshot(
    val rssMb: Long,
    val peakRssMb: Long
)

data class StreamingChunkResult(
    val rms: Float,
    val level: Float,
    val isSpeech: Boolean,
    val speechDetected: Boolean,
    val silenceMs: Long,
    val shouldAutoStop: Boolean,
    val readyClausePcm16Le: ByteArray,
    val loud: Float = level,
    val tone: Float = 0.5f
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StreamingChunkResult) return false
        return rms == other.rms &&
            level == other.level &&
            loud == other.loud &&
            tone == other.tone &&
            isSpeech == other.isSpeech &&
            speechDetected == other.speechDetected &&
            silenceMs == other.silenceMs &&
            shouldAutoStop == other.shouldAutoStop &&
            readyClausePcm16Le.contentEquals(other.readyClausePcm16Le)
    }

    override fun hashCode(): Int {
        var result = rms.hashCode()
        result = 31 * result + level.hashCode()
        result = 31 * result + loud.hashCode()
        result = 31 * result + tone.hashCode()
        result = 31 * result + isSpeech.hashCode()
        result = 31 * result + speechDetected.hashCode()
        result = 31 * result + silenceMs.hashCode()
        result = 31 * result + shouldAutoStop.hashCode()
        result = 31 * result + readyClausePcm16Le.contentHashCode()
        return result
    }
}

/**
 * Stateful adaptive VAD endpointing monitor backed by `eqho_core::vad::AdaptiveVad`.
 */
interface EqhoVadMonitor : AutoCloseable {
    fun processPcm16(samples: ShortArray): VadEvaluation
    fun reset()
    fun setSensitivity(sensitivity: Float)
}

/**
 * Real-time streaming VAD + live clause segmenter backed by `MobileStreamingSegmenter`.
 */
interface EqhoStreamingSegmenter : AutoCloseable {
    fun pushPcm16Le(pcm16Le: ByteArray): StreamingChunkResult
    fun flushFinalPcm16Le(): ByteArray
    fun reset()
}

internal fun pcm16LeToShortArray(pcm16Le: ByteArray): ShortArray {
    val sampleCount = pcm16Le.size / 2
    val samples = ShortArray(sampleCount)
    for (i in 0 until sampleCount) {
        val lo = pcm16Le[i * 2].toInt() and 0xFF
        val hi = pcm16Le[i * 2 + 1].toInt() shl 8
        samples[i] = (lo or hi).toShort()
    }
    return samples
}

internal fun shortArrayToPcm16Le(samples: ShortArray): ByteArray {
    val bytes = ByteArray(samples.size * 2)
    for (i in samples.indices) {
        bytes[i * 2] = samples[i].toByte()
        bytes[i * 2 + 1] = (samples[i].toInt() shr 8).toByte()
    }
    return bytes
}

/**
 * Native bridge contract for whisper.cpp & eqho-core via UniFFI.
 */
interface EqhoNativeEngine {
    fun coreVersion(): String
    fun listLanguages(): List<LanguageInfo>
    fun listMobileModels(deviceRamMb: Long): List<MobileModelInfo>
    fun recommendedModelKey(deviceRamMb: Long): String
    fun resolveModelFilename(modelKey: String, deviceRamMb: Long = 4096L): String =
        listMobileModels(deviceRamMb).firstOrNull { it.key == modelKey }?.ggmlFilename
            ?: when (modelKey) {
                "tiny.en-q5" -> "ggml-tiny.en-q5_1.bin"
                "tiny-q5" -> "ggml-tiny-q5_1.bin"
                "base-q5" -> "ggml-base-q5_1.bin"
                "small-q5" -> "ggml-small-q5_1.bin"
                else -> "ggml-$modelKey.bin"
            }
    fun formatTranscript(
        rawText: String,
        language: String = "en",
        removeFillers: Boolean = false,
        voiceCommands: Boolean = false,
        replacements: Map<String, String> = emptyMap()
    ): String
    fun computeRmsLevels(samples: ShortArray): Float
    fun createVadMonitor(sensitivity: Float = 1.0f, silenceTimeoutMs: Long = 1500L): EqhoVadMonitor
    fun decodeWavPcm16(wavBytes: ByteArray): Result<ShortArray>
    fun initEngine(modelPath: String, threads: Int = 4, useGpu: Boolean = false): Boolean
    fun isEngineLoaded(): Boolean
    fun unloadEngine()
    fun transcribePcm16(
        samples: ShortArray,
        language: String = "auto",
        initialPrompt: String = "",
        removeFillers: Boolean = false,
        voiceCommands: Boolean = false
    ): Result<TranscriptResult>

    fun initEngineEx(modelPath: String, threads: Int = 0, useGpu: Boolean = true): Result<EngineBackendInfo> {
        val startMs = System.currentTimeMillis()
        val ok = try {
            initEngine(modelPath = modelPath, threads = threads, useGpu = useGpu)
        } catch (t: Throwable) {
            return Result.failure(t)
        }
        return if (ok && isEngineLoaded()) {
            val loadMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
            val mem = getProcessMemoryMb()
            Result.success(
                EngineBackendInfo(
                    version = coreVersion(),
                    activeBackend = if (useGpu) "Vulkan GPU" else "CPU",
                    cpuVariant = "",
                    gpuActive = useGpu,
                    loadMs = loadMs,
                    rssMb = mem.rssMb
                )
            )
        } else {
            Result.failure(IllegalStateException("Failed to initialize Whisper engine with model at $modelPath"))
        }
    }

    fun getEngineInfo(): EngineBackendInfo? = null

    fun getProcessMemoryMb(): ProcessMemorySnapshot = ProcessMemorySnapshot(0L, 0L)

    fun createStreamingSegmenter(
        sensitivity: Float = 1.0f,
        autoStopSilenceMs: Long = 950L,
        liveClauses: Boolean = true
    ): EqhoStreamingSegmenter = FallbackStreamingSegmenter(
        sensitivity = sensitivity,
        autoStopSilenceMs = autoStopSilenceMs,
        liveClauses = liveClauses
    )

    fun transcribePcm16Le(
        pcm16Le: ByteArray,
        language: String = "auto",
        initialPrompt: String = "",
        removeFillers: Boolean = false,
        voiceCommands: Boolean = false
    ): Result<TranscriptResult> = transcribePcm16(
        samples = pcm16LeToShortArray(pcm16Le),
        language = language,
        initialPrompt = initialPrompt,
        removeFillers = removeFillers,
        voiceCommands = voiceCommands
    )

    /**
     * Prepares for speech in [language]. A model that has to be loaded differently for it is
     * unloaded, so call this before making sure that the model is loaded.
     */
    fun chooseLanguage(language: String) {}

    fun computeRmsLevelsLe(pcm16Le: ByteArray): Float =
        computeRmsLevels(pcm16LeToShortArray(pcm16Le))
}

/**
 * Deterministic pure JVM fallback stub used for unit testing, previews,
 * and environments before native .so binaries are loaded.
 */
class FallbackEqhoEngine : EqhoNativeEngine {
    private var loaded = false
    private var backendInfo: EngineBackendInfo? = null

    override fun coreVersion(): String = "0.1.0-jvm-mock"

    override fun listLanguages(): List<LanguageInfo> = listOf(
        LanguageInfo("en", "English", "Verified"),
        LanguageInfo("es", "Spanish", "Verified"),
        LanguageInfo("de", "German", "Verified"),
        LanguageInfo("it", "Italian", "Verified"),
        LanguageInfo("pt", "Portuguese", "Verified"),
        LanguageInfo("fr", "French", "Turbo best"),
        LanguageInfo("nl", "Dutch", "Turbo best"),
        LanguageInfo("pl", "Polish", "Turbo best"),
        LanguageInfo("ru", "Russian", "Verified"),
        LanguageInfo("uk", "Ukrainian", "Turbo best"),
        LanguageInfo("bg", "Bulgarian", "Turbo best"),
        LanguageInfo("sk", "Slovak", "Turbo best"),
        LanguageInfo("zh", "Mandarin", "Verified"),
        LanguageInfo("ja", "Japanese", "Verified"),
        LanguageInfo("ko", "Korean", "Verified"),
        LanguageInfo("vi", "Vietnamese", "Verified"),
        LanguageInfo("id", "Indonesian", "Verified"),
        LanguageInfo("fi", "Finnish", "Turbo best"),
        LanguageInfo("cs", "Czech", "Turbo best"),
        LanguageInfo("hr", "Croatian", "Turbo best"),
        LanguageInfo("ro", "Romanian", "Turbo best"),
        LanguageInfo("mk", "Macedonian", "Verified"),
        LanguageInfo("sr", "Serbian", "Verified"),
        LanguageInfo("sl", "Slovenian", "Verified"),
        LanguageInfo("lt", "Lithuanian", "Verified"),
        LanguageInfo("lv", "Latvian", "Verified"),
        LanguageInfo("tr", "Turkish", "Verified"),
        LanguageInfo("hu", "Hungarian", "Verified"),
        LanguageInfo("et", "Estonian", "Verified"),
        LanguageInfo("sq", "Albanian", "Verified"),
        LanguageInfo("bs", "Bosnian", "Verified"),
        LanguageInfo("az", "Azerbaijani", "Verified"),
        LanguageInfo("th", "Thai", "Verified"),
        LanguageInfo("lo", "Lao", "Verified"),
        LanguageInfo("fa", "Persian", "Verified"),
        LanguageInfo("ur", "Urdu", "Verified")
    )

    override fun listMobileModels(deviceRamMb: Long): List<MobileModelInfo> {
        val recKey = recommendedModelKey(deviceRamMb)
        return listOf(
            MobileModelInfo(
                key = "small-q5",
                name = "Global Mini",
                sizeMb = 181,
                ramRequirementMb = 4096,
                recommended = recKey == "small-q5",
                description = "Fast everyday dictation across many languages.",
                ggmlFilename = "ggml-small-q5_1.bin",
                downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
                englishOnly = false
            )
        ) + if (SherpaOnnxCatalog.isNativeLibraryPackaged()) {
            FolderModels.modelSpecs().map { it.copy(recommended = it.key == recKey) }
        } else {
            emptyList()
        }
    }

    override fun recommendedModelKey(deviceRamMb: Long): String =
        recommendedVerifiedModelKey(deviceRamMb, SherpaOnnxCatalog.isNativeLibraryPackaged())

    override fun formatTranscript(
        rawText: String,
        language: String,
        removeFillers: Boolean,
        voiceCommands: Boolean,
        replacements: Map<String, String>
    ): String {
        var trimmed = rawText.trim()
        if (trimmed.isNotEmpty()) {
            trimmed = trimmed.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        return trimmed
    }

    override fun computeRmsLevels(samples: ShortArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (s in samples) {
            val normalized = s / 32768.0
            sum += normalized * normalized
        }
        return sqrt(sum / samples.size).toFloat()
    }

    override fun createVadMonitor(sensitivity: Float, silenceTimeoutMs: Long): EqhoVadMonitor =
        FallbackVadMonitor(sensitivity, silenceTimeoutMs)

    override fun createStreamingSegmenter(
        sensitivity: Float,
        autoStopSilenceMs: Long,
        liveClauses: Boolean
    ): EqhoStreamingSegmenter = FallbackStreamingSegmenter(
        sensitivity = sensitivity,
        autoStopSilenceMs = autoStopSilenceMs,
        liveClauses = liveClauses
    )

    override fun decodeWavPcm16(wavBytes: ByteArray): Result<ShortArray> {
        if (wavBytes.size < 44) {
            return Result.failure(IllegalArgumentException("WAV buffer too short"))
        }
        return Result.success(ShortArray(0))
    }

    override fun initEngine(modelPath: String, threads: Int, useGpu: Boolean): Boolean {
        loaded = true
        backendInfo = EngineBackendInfo(
            version = coreVersion(),
            activeBackend = if (useGpu) "Vulkan GPU (Mock)" else "CPU (Mock)",
            cpuVariant = "jvm-mock",
            gpuActive = useGpu,
            loadMs = 1L,
            rssMb = 0L
        )
        return true
    }

    override fun initEngineEx(
        modelPath: String,
        threads: Int,
        useGpu: Boolean
    ): Result<EngineBackendInfo> {
        initEngine(modelPath = modelPath, threads = threads, useGpu = useGpu)
        return Result.success(backendInfo!!)
    }

    override fun getEngineInfo(): EngineBackendInfo? = if (loaded) backendInfo else null

    override fun isEngineLoaded(): Boolean = loaded

    override fun unloadEngine() {
        loaded = false
        backendInfo = null
    }

    override fun transcribePcm16(
        samples: ShortArray,
        language: String,
        initialPrompt: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<TranscriptResult> {
        return if (loaded) {
            Result.success(TranscriptResult("Transcribed text mock", 120L, language))
        } else {
            Result.failure(IllegalStateException("Engine not initialized"))
        }
    }
}

private class FallbackVadMonitor(
    initialSensitivity: Float,
    silenceTimeoutMs: Long
) : EqhoVadMonitor {
    private var sensitivity: Float = initialSensitivity.coerceIn(0.5f, 2.0f)
    private val timeoutMs: Long = if (silenceTimeoutMs <= 0L) 1500L else silenceTimeoutMs
    private var speechDetected: Boolean = false
    private var silenceMs: Long = 0L

    override fun processPcm16(samples: ShortArray): VadEvaluation {
        val threshold = 0.01f / sensitivity
        if (samples.isEmpty()) {
            val shouldStop = speechDetected && silenceMs >= timeoutMs
            return VadEvaluation(0f, 0f, threshold, false, silenceMs, speechDetected, shouldStop)
        }
        var sum = 0.0
        for (s in samples) {
            val normalized = s / 32768.0
            sum += normalized * normalized
        }
        val rms = sqrt(sum / samples.size).toFloat()
        val level = (rms * 4f).coerceIn(0f, 1f)
        val isSpeech = rms > threshold
        if (isSpeech) {
            speechDetected = true
            silenceMs = 0L
        } else if (speechDetected) {
            val frameMs = (samples.size.toLong() * 1000L) / 16000L
            silenceMs += frameMs
        }
        val shouldStop = !isSpeech && speechDetected && silenceMs >= timeoutMs
        return VadEvaluation(rms, level, threshold, isSpeech, silenceMs, speechDetected, shouldStop)
    }

    override fun reset() {
        speechDetected = false
        silenceMs = 0L
    }

    override fun setSensitivity(sensitivity: Float) {
        this.sensitivity = sensitivity.coerceIn(0.5f, 2.0f)
    }

    override fun close() = Unit
}

private class FallbackStreamingSegmenter(
    sensitivity: Float,
    autoStopSilenceMs: Long,
    private val liveClauses: Boolean
) : EqhoStreamingSegmenter {
    companion object {
        private const val CLAUSE_PAUSE_MS = 450L
    }

    private val clampedSensitivity: Float = sensitivity.coerceIn(0.5f, 2.0f)
    private val timeoutMs: Long = if (autoStopSilenceMs <= 0L) 950L else autoStopSilenceMs
    private var speechDetected: Boolean = false
    private var clauseHasSpeech: Boolean = false
    private var silenceMs: Long = 0L
    private val clauseBuffer = ByteArrayOutputStream()

    override fun pushPcm16Le(pcm16Le: ByteArray): StreamingChunkResult {
        val sampleCount = pcm16Le.size / 2
        if (sampleCount == 0) {
            val shouldStop = speechDetected && silenceMs >= timeoutMs
            return StreamingChunkResult(
                rms = 0f,
                level = 0f,
                isSpeech = false,
                speechDetected = speechDetected,
                silenceMs = silenceMs,
                shouldAutoStop = shouldStop,
                readyClausePcm16Le = ByteArray(0)
            )
        }

        val samples = pcm16LeToShortArray(pcm16Le)
        var sum = 0.0
        for (s in samples) {
            val normalized = s / 32768.0
            sum += normalized * normalized
        }
        val rms = sqrt(sum / samples.size).toFloat()
        val level = (rms * 4f).coerceIn(0f, 1f)
        val threshold = 0.01f / clampedSensitivity
        val isSpeech = rms > threshold
        val frameMs = (sampleCount.toLong() * 1000L) / 16000L
        val validByteLen = sampleCount * 2

        if (isSpeech) {
            speechDetected = true
            clauseHasSpeech = true
            silenceMs = 0L
            clauseBuffer.write(pcm16Le, 0, validByteLen)
        } else {
            if (speechDetected) {
                silenceMs += frameMs
            }
            if (!liveClauses || clauseHasSpeech) {
                clauseBuffer.write(pcm16Le, 0, validByteLen)
            }
        }

        val readyClause = if (liveClauses && clauseHasSpeech && !isSpeech && silenceMs >= CLAUSE_PAUSE_MS) {
            val bytes = clauseBuffer.toByteArray()
            clauseBuffer.reset()
            clauseHasSpeech = false
            bytes
        } else {
            ByteArray(0)
        }

        val shouldStop = !isSpeech && speechDetected && silenceMs >= timeoutMs
        return StreamingChunkResult(
            rms = rms,
            level = level,
            isSpeech = isSpeech,
            speechDetected = speechDetected,
            silenceMs = silenceMs,
            shouldAutoStop = shouldStop,
            readyClausePcm16Le = readyClause
        )
    }

    override fun flushFinalPcm16Le(): ByteArray {
        val remaining = clauseBuffer.toByteArray()
        clauseBuffer.reset()
        clauseHasSpeech = false
        return remaining
    }

    override fun reset() {
        speechDetected = false
        clauseHasSpeech = false
        silenceMs = 0L
        clauseBuffer.reset()
    }

    override fun close() = Unit
}
