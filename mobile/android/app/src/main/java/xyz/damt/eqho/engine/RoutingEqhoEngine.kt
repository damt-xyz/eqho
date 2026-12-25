package xyz.damt.eqho.engine

import xyz.damt.eqho.audio.shortArrayToPcm16Le
import java.io.File

/**
 * Routing engine: picks Whisper (ggml file path, delegated to the wrapped engine), TinyASR (folder
 * of a language pack) or sherpa-onnx (any other model folder) purely from the model path being loaded, so the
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
    private val whisperEngine: EqhoNativeEngine,
    tinyNative: TinyAsrNative = UniFfiTinyAsr
) : EqhoNativeEngine by whisperEngine, SpeechPartEngine {

    private enum class ActiveBackend { NONE, WHISPER, SHERPA, TINY }

    @Volatile
    private var active = ActiveBackend.NONE

    /**
     * Mirrors the Whisper engine's loaded state while [active] is WHISPER. Asking the native
     * engine directly takes its global lock, which is held for a whole load or decode.
     */
    @Volatile
    private var whisperLoaded = false
    private val sherpaEngine = SherpaEqhoEngine(whisperEngine)
    private var sherpaLoadMs: Long = 0L
    private val tinyEngine = TinyAsrEngine(whisperEngine, tinyNative)
    private var tinyLoadMs: Long = 0L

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

        /** Also true when the folder is gone, so the user gets a clear message about the pack. */
        fun isTinyModelPath(modelPath: String): Boolean =
            modelPath.isNotBlank() && TinyAsrCatalog.isTinyModelKey(File(modelPath).name)
    }

    /** Loads a language pack; the engine used before gives its memory back first. */
    private fun loadTiny(packDirPath: String, threads: Int): Result<EngineBackendInfo> = sherpaEngine.withNativeLock {
        unloadEngine()
        active = ActiveBackend.TINY
        val startMs = System.currentTimeMillis()
        val result = tinyEngine.load(packDirPath, threads)
        tinyLoadMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
        if (result.isFailure) active = ActiveBackend.NONE
        result.map { tinyInfo() }
    }

    private fun tinyInfo() = EngineBackendInfo(
        version = "TinyASR ${TinyAsrCatalog.REVISION.take(7)}",
        activeBackend = TinyAsrEngine.BACKEND_LABEL,
        cpuVariant = "",
        gpuActive = false,
        loadMs = tinyLoadMs,
        rssMb = runCatching { whisperEngine.getProcessMemoryMb() }.getOrDefault(ProcessMemorySnapshot(0L, 0L)).rssMb
    )

    private fun routesToSherpa(modelPath: String): Boolean =
        isSherpaModelPath(modelPath) || isMissingSherpaModelPath(modelPath)

    override fun initEngine(modelPath: String, threads: Int, useGpu: Boolean): Boolean {
        if (isTinyModelPath(modelPath)) return loadTiny(modelPath, threads).isSuccess
        tinyEngine.unload()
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
        return loadWhisper {
            whisperEngine.initEngine(modelPath = modelPath, threads = threads, useGpu = useGpu)
        }
    }

    private fun <T> loadWhisper(load: () -> T): T {
        whisperLoaded = false
        active = ActiveBackend.WHISPER
        try {
            return load()
        } finally {
            whisperLoaded = whisperEngine.isEngineLoaded()
        }
    }

    override fun initEngineEx(
        modelPath: String,
        threads: Int,
        useGpu: Boolean
    ): Result<EngineBackendInfo> {
        if (isTinyModelPath(modelPath)) return loadTiny(modelPath, threads)
        tinyEngine.unload()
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
        return loadWhisper {
            whisperEngine.initEngineEx(
                modelPath = modelPath,
                threads = threads,
                useGpu = useGpu
            )
        }
    }

    /** Safe on the main thread: never waits for a running load or decode. */
    override fun isEngineLoaded(): Boolean = when (active) {
        ActiveBackend.SHERPA -> sherpaEngine.isLoaded()
        ActiveBackend.TINY -> tinyEngine.isLoaded()
        ActiveBackend.WHISPER -> whisperLoaded
        ActiveBackend.NONE -> whisperEngine.isEngineLoaded()
    }

    override fun unloadEngine() {
        when (active) {
            ActiveBackend.SHERPA -> sherpaEngine.withNativeLock {
                sherpaEngine.unload()
                active = ActiveBackend.NONE
            }
            ActiveBackend.TINY -> {
                tinyEngine.unload()
                active = ActiveBackend.NONE
            }
            else -> {
                whisperLoaded = false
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
        ActiveBackend.TINY -> tinyInfo()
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
        ActiveBackend.TINY ->
            tinyEngine.transcribePcm16Le(
                pcm16Le = shortArrayToPcm16Le(samples),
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

    override fun chooseLanguage(language: String) = sherpaEngine.chooseLanguage(language)

    override fun transcribePart(
        part: SpeechPart,
        language: String,
        initialPrompt: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<PartTranscript>? = when (active) {
        ActiveBackend.SHERPA ->
            sherpaEngine.transcribePart(
                part = part,
                language = language,
                removeFillers = removeFillers,
                voiceCommands = voiceCommands
            )
        else -> null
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
        ActiveBackend.TINY ->
            tinyEngine.transcribePcm16Le(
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
