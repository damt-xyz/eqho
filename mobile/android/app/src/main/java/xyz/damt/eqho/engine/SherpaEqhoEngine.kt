package xyz.damt.eqho.engine

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineStream
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File

/**
 * Offline recognizer engine backed by sherpa-onnx (`libsherpa-onnx-jni.so` + `libonnxruntime.so`),
 * running fully on CPU with greedy search decoding.
 *
 * Text post-processing (voice commands, filler removal, punctuation/capitalization) reuses the
 * exact Whisper pipeline via [EqhoNativeEngine.formatTranscript] on the delegate engine, so
 * sherpa results get the same cleanup Whisper results get.
 *
 * All failures (missing native libraries, broken model files) are returned as
 * `Result.failure` — never thrown — so a sherpa load failure is reported exactly like a
 * Whisper load failure by [xyz.damt.eqho.ime.EngineRuntimeManager].
 */
class SherpaEqhoEngine(
    private val postProcessor: EqhoNativeEngine
) : AutoCloseable {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val DEFAULT_NUM_THREADS = 4

        /** VAD/hallucination-free CPU backend label surfaced in telemetry and diagnostics. */
        const val BACKEND_LABEL = "Sherpa ONNX (CPU)"
    }

    private var recognizer: OfflineRecognizer? = null
    private var loadedModelKey: String = ""
    private var numThreads: Int = DEFAULT_NUM_THREADS

    fun isLoaded(): Boolean = recognizer != null

    fun loadedKey(): String = loadedModelKey

    /**
     * Load a sherpa-onnx model directory (e.g. `filesDir/models/onnx/<key>/`).
     * Returns a failure instead of throwing when the JNI library or model files cannot load.
     */
    fun load(modelDirPath: String, threads: Int = 0): Result<Unit> {
        unload()
        val modelDir = File(modelDirPath)
        if (!modelDir.isDirectory) {
            return Result.failure(IllegalStateException("Sherpa model directory missing: $modelDirPath"))
        }
        val modelKey = modelDir.name
        val spec = SherpaOnnxCatalog.filesForKey(modelKey)
        if (spec.isNullOrEmpty()) {
            return Result.failure(IllegalStateException("Unknown sherpa model key: $modelKey"))
        }
        val missing = spec.filter { !File(modelDir, it.filename).isFile }
        if (missing.isNotEmpty()) {
            return Result.failure(
                IllegalStateException(
                    "Sherpa model incomplete: missing ${missing.joinToString(",") { it.filename }}"
                )
            )
        }
        numThreads = if (threads > 0) threads else DEFAULT_NUM_THREADS

        return try {
            val config = buildRecognizerConfig(modelDir, modelKey, spec)
            val newRecognizer = OfflineRecognizer(assetManager = null, config = config)
            recognizer = newRecognizer
            loadedModelKey = modelKey
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(
                IllegalStateException(
                    "Failed to initialize sherpa-onnx engine for $modelKey: ${t.message ?: t.javaClass.simpleName}",
                    t
                )
            )
        }
    }

    private fun buildRecognizerConfig(
        modelDir: File,
        modelKey: String,
        spec: List<ModelFileSpec>
    ): OfflineRecognizerConfig {
        val path = { name: String -> File(modelDir, name).absolutePath }
        val modelConfig = when (modelKey) {
            SherpaOnnxCatalog.MOONSHINE_BASE_EN -> OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    encoder = path("encoder_model.ort"),
                    mergedDecoder = path("decoder_model_merged.ort")
                ),
                numThreads = numThreads,
                provider = "cpu",
                modelType = "moonshine",
                tokens = path("tokens.txt")
            )
            else -> OfflineModelConfig(
                // Parakeet TDT transducers (110M / v2 / v3)
                transducer = OfflineTransducerModelConfig(
                    encoder = path("encoder.int8.onnx"),
                    decoder = path("decoder.int8.onnx"),
                    joiner = path("joiner.int8.onnx")
                ),
                numThreads = numThreads,
                provider = "cpu",
                modelType = "nemo_transducer",
                tokens = path("tokens.txt")
            )
        }
        return OfflineRecognizerConfig(
            modelConfig = modelConfig,
            decodingMethod = "greedy_search"
        )
    }

    /**
     * Transcribe 16 kHz PCM16 samples. The raw sherpa text runs through the same
     * [EqhoNativeEngine.formatTranscript] post-processing (voice commands, filler removal,
     * punctuation/capitalization) that Whisper results get.
     */
    fun transcribePcm16(
        samples: ShortArray,
        language: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<TranscriptResult> {
        val activeRecognizer = recognizer
            ?: return Result.failure(IllegalStateException("Sherpa engine not initialized"))
        if (samples.isEmpty()) {
            return Result.success(TranscriptResult("", 0L, language))
        }
        return try {
            var stream: OfflineStream? = null
            val result: String = try {
                stream = activeRecognizer.createStream()
                stream.acceptWaveform(samplesToF32(samples), SAMPLE_RATE)
                activeRecognizer.decode(stream)
                activeRecognizer.getResult(stream).text
            } finally {
                runCatching { stream?.release() }
            }
            val formatted = postProcessor.formatTranscript(
                rawText = result,
                language = language,
                removeFillers = removeFillers,
                voiceCommands = voiceCommands
            )
            Result.success(
                TranscriptResult(
                    text = formatted,
                    durationMs = (samples.size.toLong() * 1000L) / SAMPLE_RATE,
                    language = language
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun transcribePcm16Le(
        pcm16Le: ByteArray,
        language: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<TranscriptResult> =
        transcribePcm16(pcm16LeToShortArray(pcm16Le), language, removeFillers, voiceCommands)

    override fun close() {
        unload()
    }

    /** Release the native recognizer (called on unload, idle unload and trim memory). */
    fun unload() {
        val current = recognizer
        recognizer = null
        loadedModelKey = ""
        if (current != null) {
            runCatching { current.release() }
        }
    }

    private fun samplesToF32(samples: ShortArray): FloatArray {
        val floats = FloatArray(samples.size)
        for (i in samples.indices) {
            val normalized = samples[i] / 32768.0f
            floats[i] = normalized.coerceIn(-1.0f, 1.0f)
        }
        return floats
    }
}
