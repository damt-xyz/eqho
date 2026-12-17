package xyz.damt.eqho.engine

import java.io.File

/**
 * Routing engine: picks Whisper (ggml file path, delegated to the wrapped engine) or
 * sherpa-onnx (model directory path) purely from the model path being loaded, so the
 * keyboard, floating button, scratchpad and Audio tab keep working unchanged through
 * [xyz.damt.eqho.ime.EngineRuntimeManager].
 *
 * Everything else (catalog, languages, VAD, streaming segmenter, WAV decode, RMS,
 * formatTranscript post-processing) is delegated to the wrapped Whisper-capable engine.
 *
 * The [active] backend state is only ever written while holding the sherpa engine's single
 * native lock (via [SherpaEqhoEngine.withNativeLock]), so a backend switch can never be
 * observed half-applied while another thread is decoding.
 */
class RoutingEqhoEngine(
    private val whisperEngine: EqhoNativeEngine
) : EqhoNativeEngine by whisperEngine {

    private enum class ActiveBackend { NONE, WHISPER, SHERPA }

    @Volatile
    private var active = ActiveBackend.NONE
    private val sherpaEngine = SherpaEqhoEngine(whisperEngine)
    private var sherpaLoadMs: Long = 0L

    companion object {
        fun isSherpaModelPath(modelPath: String): Boolean =
            modelPath.isNotBlank() && File(modelPath).isDirectory

        /**
         * A path that no longer exists but whose directory name is a sherpa model key (e.g.
         * the model folder was deleted while still selected): it must still route to the
         * sherpa engine, which reports a clear "directory missing" load failure instead of
         * falling through to a confusing Whisper load error.
         */
        fun isMissingSherpaModelPath(modelPath: String): Boolean {
            if (modelPath.isBlank() || File(modelPath).exists()) return false
            return SherpaOnnxCatalog.isSherpaModelKey(File(modelPath).name)
        }
    }

    private fun routesToSherpa(modelPath: String): Boolean =
        isSherpaModelPath(modelPath) || isMissingSherpaModelPath(modelPath)

    override fun initEngine(modelPath: String, threads: Int, useGpu: Boolean): Boolean {
        if (routesToSherpa(modelPath)) {
            return sherpaEngine.withNativeLock {
                active = ActiveBackend.SHERPA
                val startMs = System.currentTimeMillis()
                val result = sherpaEngine.load(modelDirPath = modelPath, threads = threads)
                if (result.isSuccess && sherpaEngine.isLoaded()) {
                    sherpaLoadMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
                    true
                } else {
                    active = ActiveBackend.NONE
                    false
                }
            }
        }
        active = ActiveBackend.WHISPER
        return whisperEngine.initEngine(modelPath = modelPath, threads = threads, useGpu = useGpu)
    }

    override fun initEngineEx(
        modelPath: String,
        threads: Int,
        useGpu: Boolean
    ): Result<EngineBackendInfo> {
        if (routesToSherpa(modelPath)) {
            return sherpaEngine.withNativeLock {
                active = ActiveBackend.SHERPA
                val startMs = System.currentTimeMillis()
                val result = sherpaEngine.load(modelDirPath = modelPath, threads = threads)
                return@withNativeLock if (result.isSuccess && sherpaEngine.isLoaded()) {
                    sherpaLoadMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
                    val mem = runCatching { whisperEngine.getProcessMemoryMb() }
                        .getOrDefault(ProcessMemorySnapshot(0L, 0L))
                    Result.success(
                        EngineBackendInfo(
                            version = "sherpa-onnx ${SherpaOnnxCatalog.SHERPA_ONNX_VERSION}",
                            activeBackend = SherpaEqhoEngine.BACKEND_LABEL,
                            cpuVariant = "",
                            gpuActive = false,
                            loadMs = sherpaLoadMs,
                            rssMb = mem.rssMb
                        )
                    )
                } else {
                    active = ActiveBackend.NONE
                    Result.failure(
                        IllegalStateException(
                            "Failed to initialize sherpa engine with model at $modelPath: " +
                                (result.exceptionOrNull()?.message ?: "unknown error"),
                            result.exceptionOrNull()
                        )
                    )
                }
            }
        }
        active = ActiveBackend.WHISPER
        return whisperEngine.initEngineEx(
            modelPath = modelPath,
            threads = threads,
            useGpu = useGpu
        )
    }

    override fun isEngineLoaded(): Boolean = when (active) {
        ActiveBackend.SHERPA -> sherpaEngine.isLoaded()
        else -> whisperEngine.isEngineLoaded()
    }

    override fun unloadEngine() {
        when (active) {
            ActiveBackend.SHERPA -> sherpaEngine.withNativeLock {
                sherpaEngine.unload()
                active = ActiveBackend.NONE
            }
            else -> {
                if (whisperEngine.isEngineLoaded()) {
                    whisperEngine.unloadEngine()
                }
                active = ActiveBackend.NONE
            }
        }
    }

    override fun getEngineInfo(): EngineBackendInfo? = when (active) {
        ActiveBackend.SHERPA -> EngineBackendInfo(
            version = "sherpa-onnx ${SherpaOnnxCatalog.SHERPA_ONNX_VERSION}",
            activeBackend = SherpaEqhoEngine.BACKEND_LABEL,
            cpuVariant = "",
            gpuActive = false,
            loadMs = sherpaLoadMs,
            rssMb = whisperEngine.getProcessMemoryMb().rssMb
        )
        else -> whisperEngine.getEngineInfo()
    }

    override fun transcribePcm16(
        samples: ShortArray,
        language: String,
        initialPrompt: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<TranscriptResult> = when (active) {
        ActiveBackend.SHERPA ->
            sherpaEngine.transcribePcm16(
                samples = samples,
                language = language,
                removeFillers = removeFillers,
                voiceCommands = voiceCommands
            )
        else -> whisperEngine.transcribePcm16(
            samples = samples,
            language = language,
            initialPrompt = initialPrompt,
            removeFillers = removeFillers,
            voiceCommands = voiceCommands
        )
    }

    override fun transcribePcm16Le(
        pcm16Le: ByteArray,
        language: String,
        initialPrompt: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<TranscriptResult> = when (active) {
        ActiveBackend.SHERPA ->
            sherpaEngine.transcribePcm16Le(
                pcm16Le = pcm16Le,
                language = language,
                removeFillers = removeFillers,
                voiceCommands = voiceCommands
            )
        else -> whisperEngine.transcribePcm16Le(
            pcm16Le = pcm16Le,
            language = language,
            initialPrompt = initialPrompt,
            removeFillers = removeFillers,
            voiceCommands = voiceCommands
        )
    }
}
