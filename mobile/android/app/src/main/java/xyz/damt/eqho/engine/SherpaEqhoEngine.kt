package xyz.damt.eqho.engine

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineStream
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import xyz.damt.eqho.models.SherpaModelFiles
import java.io.File
import kotlin.math.sqrt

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
 *
 * Threading: one lock ([nativeLock]) guards the bodies of [load] and [unload] and the native
 * decode section of [transcribePcm16]. Without it, `unload()` (idle timer, `onTrimMemory`,
 * model delete, the Audio tab loading another model) could release the recognizer while
 * another thread is decoding through it — a native use-after-free. Callers that keep routing
 * state in step with the recognizer lifecycle (e.g. [RoutingEqhoEngine]) use
 * [withNativeLock] so their state changes are consistent with it.
 */
class SherpaEqhoEngine(
    private val postProcessor: EqhoNativeEngine
) : AutoCloseable {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val DEFAULT_NUM_THREADS = 4

        /**
         * Near-silence gate before decoding, mirroring `eqho-core`'s
         * `SILENCE_THRESHOLD * NEAR_SILENCE_FACTOR` (0.003 * 1.5): a buffer whose loudest
         * 100 ms block stays under this RMS produces no text, so silence and pure noise
         * never reach Parakeet/Moonshine (Whisper filters this on its own path).
         */
        private const val NEAR_SILENCE_RMS_GATE = 0.0045f
        private const val SILENCE_GATE_BLOCK_SAMPLES = 1600 // 100 ms at 16 kHz

        /** VAD/hallucination-free CPU backend label surfaced in telemetry and diagnostics. */
        const val BACKEND_LABEL = "Sherpa ONNX (CPU)"
    }

    private val nativeLock = Any()
    private var recognizer: OfflineRecognizer? = null
    private var loadedModelKey: String = ""
    private var numThreads: Int = DEFAULT_NUM_THREADS

    /**
     * Runs [block] while holding the single lock that also guards [load], [unload] and the
     * native decode in [transcribePcm16]. `synchronized` is reentrant, so calling the
     * locked methods from inside [withNativeLock] is safe.
     */
    internal fun <T> withNativeLock(block: () -> T): T = synchronized(nativeLock, block)

    fun isLoaded(): Boolean = synchronized(nativeLock) { recognizer != null }

    fun loadedKey(): String = synchronized(nativeLock) { loadedModelKey }

    /**
     * Load a sherpa-onnx model directory (e.g. `filesDir/models/onnx/<key>/`). The directory
     * must carry the `.verified` marker written by the download worker after every file of
     * the set passed SHA-256 verification. Returns a failure instead of throwing when the
     * JNI library or model files cannot load.
     */
    fun load(modelDirPath: String, threads: Int = 0): Result<Unit> = synchronized(nativeLock) {
        unloadLocked()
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
        if (!SherpaModelFiles.isVerified(modelDir)) {
            return Result.failure(
                IllegalStateException(
                    "Sherpa model files for $modelKey are not verified " +
                        "(missing ${SherpaModelFiles.VERIFIED_MARKER} marker); re-download the model."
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
     * Transcribe 16 kHz PCM16 samples. Near-silent input returns empty text without decoding.
     * The raw sherpa text runs through the same [EqhoNativeEngine.formatTranscript]
     * post-processing (voice commands, filler removal, punctuation/capitalization) that
     * Whisper results get, and `durationMs` reports inference time like the Whisper path.
     */
    fun transcribePcm16(
        samples: ShortArray,
        language: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<TranscriptResult> {
        if (samples.isEmpty()) {
            return Result.success(TranscriptResult("", 0L, language))
        }
        if (peakBlockRms(samples) < NEAR_SILENCE_RMS_GATE) {
            return Result.success(TranscriptResult("", 0L, language))
        }
        val startMs = System.currentTimeMillis()
        val result: String = synchronized(nativeLock) {
            val activeRecognizer = recognizer
                ?: return Result.failure(IllegalStateException("Sherpa engine not initialized"))
            var stream: OfflineStream? = null
            try {
                stream = activeRecognizer.createStream()
                stream.acceptWaveform(samplesToF32(samples), SAMPLE_RATE)
                activeRecognizer.decode(stream)
                activeRecognizer.getResult(stream).text
            } finally {
                runCatching { stream?.release() }
            }
        }
        val inferenceMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
        val formatted = postProcessor.formatTranscript(
            rawText = result,
            language = language,
            removeFillers = removeFillers,
            voiceCommands = voiceCommands
        )
        return Result.success(
            TranscriptResult(
                text = formatted,
                durationMs = inferenceMs,
                language = language
            )
        )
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
        synchronized(nativeLock) { unloadLocked() }
    }

    /** Caller must hold [nativeLock]. */
    private fun unloadLocked() {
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

    /** Loudest RMS over 100 ms blocks of 16 kHz PCM16, normalized to [-1, 1]. */
    private fun peakBlockRms(samples: ShortArray): Float {
        var peak = 0.0
        var i = 0
        while (i < samples.size) {
            val end = minOf(i + SILENCE_GATE_BLOCK_SAMPLES, samples.size)
            var sum = 0.0
            for (j in i until end) {
                val normalized = samples[j] / 32768.0
                sum += normalized * normalized
            }
            val rms = sqrt(sum / (end - i))
            if (rms > peak) peak = rms
            i = end
        }
        return peak.toFloat()
    }
}
