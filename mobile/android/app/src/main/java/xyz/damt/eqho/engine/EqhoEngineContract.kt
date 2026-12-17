package xyz.damt.eqho.engine

import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * One file of a multi-file offline model download set (sherpa-onnx models):
 * exact size + SHA-256, verified after download for "installed" status.
 */
data class ModelFileSpec(
    val filename: String,
    val bytes: Long,
    val sha256: String,
    val url: String
)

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
    /** Non-empty for sherpa-onnx models: the exact file set stored under models/onnx/&lt;key&gt;/. */
    val onnxFiles: List<ModelFileSpec> = emptyList(),
    /** Non-empty when the model supports an explicit language list (e.g. Parakeet v3's 13 languages). */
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
                "base.en-q5" -> "ggml-base.en-q5_1.bin"
                "base-q5" -> "ggml-base-q5_1.bin"
                "small.en-q5" -> "ggml-small.en-q5_1.bin"
                "small-q5" -> "ggml-small-q5_1.bin"
                "large-v3-turbo-q5" -> "ggml-large-v3-turbo-q5_0.bin"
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
        LanguageInfo("ar", "Arabic", "Turbo best"),
        LanguageInfo("tr", "Turkish", "Turbo best"),
        LanguageInfo("ms", "Malay", "Turbo best"),
        LanguageInfo("fi", "Finnish", "Turbo best")
    )

    override fun listMobileModels(deviceRamMb: Long): List<MobileModelInfo> {
        val recKey = recommendedModelKey(deviceRamMb)
        return listOf(            MobileModelInfo(
                key = "small.en-q5",
                name = "English Mini",
                sizeMb = 181,
                ramRequirementMb = 3584,
                recommended = recKey == "small.en-q5",
                description = "Fast everyday English accuracy on any phone CPU.",
                ggmlFilename = "ggml-small.en-q5_1.bin",
                downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.en-q5_1.bin",
                englishOnly = true
            ),
            MobileModelInfo(
                key = "base.en-q5",
                name = "English Tiny",
                sizeMb = 56,
                ramRequirementMb = 2048,
                recommended = recKey == "base.en-q5",
                description = "Ultra-light English download for lower-RAM or low-storage phones.",
                ggmlFilename = "ggml-base.en-q5_1.bin",
                downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin",
                englishOnly = true
            ),
            MobileModelInfo(
                key = "small-q5",
                name = "Global Mini",
                sizeMb = 181,
                ramRequirementMb = 4096,
                recommended = recKey == "small-q5",
                description = "Fast everyday multilingual dictation across 11 core languages.",
                ggmlFilename = "ggml-small-q5_1.bin",
                downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
                englishOnly = false
            ),
            MobileModelInfo(
                key = "large-v3-turbo-q5",
                name = "Global Balanced",
                sizeMb = 547,
                ramRequirementMb = 6144,
                recommended = recKey == "large-v3-turbo-q5",
                description = "Highest accuracy across all 21 verified languages (6 GB+ RAM recommended).",
                ggmlFilename = "ggml-large-v3-turbo-q5_0.bin",
                downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
                englishOnly = false
            )
        ) + if (SherpaOnnxCatalog.isNativeLibraryPackaged()) {
            SherpaOnnxCatalog.modelSpecs()
        } else {
            emptyList()
        }
    }

    override fun recommendedModelKey(deviceRamMb: Long): String = when {
        deviceRamMb in 1L until 3072L -> "base.en-q5"
        deviceRamMb < 6144L -> "small.en-q5"
        else -> "small-q5"
    }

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
