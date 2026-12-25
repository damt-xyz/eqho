package xyz.damt.eqho.engine

import xyz.damt.eqho.ffi.EngineInitInfo
import xyz.damt.eqho.ffi.MobileFfiException
import xyz.damt.eqho.ffi.MobileStreamingSegmenter
import xyz.damt.eqho.ffi.MobileVadMonitor
import xyz.damt.eqho.ffi.computeRmsLevels as ffiComputeRmsLevels
import xyz.damt.eqho.ffi.computeRmsLevelsLe as ffiComputeRmsLevelsLe
import xyz.damt.eqho.ffi.decodeWavPcm16 as ffiDecodeWavPcm16
import xyz.damt.eqho.ffi.eqhoCoreVersion as ffiEqhoCoreVersion
import xyz.damt.eqho.ffi.formatTranscript as ffiFormatTranscript
import xyz.damt.eqho.ffi.tinyLoad as ffiTinyLoad
import xyz.damt.eqho.ffi.tinyTranscribe as ffiTinyTranscribe
import xyz.damt.eqho.ffi.tinyUnload as ffiTinyUnload
import xyz.damt.eqho.ffi.getEngineInfo as ffiGetEngineInfo
import xyz.damt.eqho.ffi.getProcessMemoryMb as ffiGetProcessMemoryMb
import xyz.damt.eqho.ffi.initEngine as ffiInitEngine
import xyz.damt.eqho.ffi.initEngineEx as ffiInitEngineEx
import xyz.damt.eqho.ffi.isEngineLoaded as ffiIsEngineLoaded
import xyz.damt.eqho.ffi.listLanguages as ffiListLanguages
import xyz.damt.eqho.ffi.listMobileModels as ffiListMobileModels
import xyz.damt.eqho.ffi.recommendedMobileModelKey as ffiRecommendedMobileModelKey
import xyz.damt.eqho.ffi.transcribePcm16 as ffiTranscribePcm16
import xyz.damt.eqho.ffi.transcribePcm16Le as ffiTranscribePcm16Le
import xyz.damt.eqho.ffi.unloadEngine as ffiUnloadEngine
import xyz.damt.eqho.ui.curateUltraCleanLanguages
import xyz.damt.eqho.ui.curateVerifiedMobileModels
import xyz.damt.eqho.ui.recommendedVerifiedModelKey

/**
 * Production native engine backed by Rust `eqho-mobile-ffi` (`eqho-core` + `whisper.cpp v1.8.4`)
 * via UniFFI generated Kotlin bindings (`xyz.damt.eqho.ffi`).
 */
class UniFfiEqhoEngine(
    private val nativeLibDir: String = ""
) : EqhoNativeEngine {

    companion object {
        @Volatile
        private var nativeDepsPreloaded = false

        /**
         * Preload whisper.cpp and ggml shared libraries via Android's ClassLoader (`System.loadLibrary`)
         * in topological order. On Android 10+ with `useLegacyPackaging = false` (16 KB page-aligned
         * uncompressed `.so` inside the APK), `applicationInfo.nativeLibraryDir` is empty on disk,
         * whereas `System.loadLibrary` maps libraries directly from `base.apk!/lib/<abi>/` into the
         * process linker namespace so Rust `dlopen("libwhisper.so")` and dynamic GGML backend loads
         * (`libggml-cpu-android_armv8.*.so`, `libggml-vulkan.so`) succeed reliably on every OEM.
         */
        @Synchronized
        private fun ensureNativeWhisperLibrariesLoaded() {
            if (nativeDepsPreloaded) return
            for (lib in listOf("c++_shared", "ggml-base")) {
                runCatching { System.loadLibrary(lib) }
            }
            // Present on x86_64 emulator / static CPU builds; arm64 loads dynamic CPU variants via ggml_backend_load
            runCatching { System.loadLibrary("ggml-cpu") }
            for (lib in listOf("ggml", "whisper")) {
                runCatching { System.loadLibrary(lib) }
            }
            nativeDepsPreloaded = true
        }

        private fun displayNameForModel(key: String, ggmlName: String): String = when (key) {
            "tiny.en-q5" -> "Legacy English model"
            "tiny-q5" -> "Global Tiny"
            "base-q5" -> "Global Lite"
            "small-q5" -> "Global Mini"
            else -> ggmlName
        }

        private fun EngineInitInfo.toBackendInfo(): EngineBackendInfo = EngineBackendInfo(
            version = version,
            activeBackend = activeBackend,
            cpuVariant = cpuVariant,
            gpuActive = gpuActive,
            loadMs = loadMs.toLong(),
            rssMb = rssMb.toLong()
        )
    }

    private fun resolveEffectiveLibDir(): String {
        if (nativeLibDir.isNotBlank() && java.io.File(nativeLibDir, "libwhisper.so").isFile) {
            return nativeLibDir
        }
        // On Android 10+ with `useLegacyPackaging = false` (16 KB page-aligned uncompressed `.so`
        // inside `base.apk`), `nativeLibraryDir` is empty on disk, while `BaseDexClassLoader.findLibrary`
        // returns `/data/app/.../base.apk!/lib/arm64-v8a/libwhisper.so`. Passing the APK zip prefix
        // lets `ggml_backend_load()` dlopen sibling dynamic backends (`libggml-cpu-android_armv8.*.so`,
        // `libggml-vulkan.so`) reliably across all OEMs.
        val apkMappedWhisper = runCatching {
            (javaClass.classLoader as? dalvik.system.BaseDexClassLoader)?.findLibrary("whisper")
        }.getOrNull()
        if (!apkMappedWhisper.isNullOrBlank() && apkMappedWhisper.endsWith("/libwhisper.so")) {
            return apkMappedWhisper.removeSuffix("/libwhisper.so")
        }
        return ""
    }

    override fun coreVersion(): String = ffiEqhoCoreVersion()

    override fun listLanguages(): List<LanguageInfo> =
        curateUltraCleanLanguages(
            ffiListLanguages().map { lang ->
                LanguageInfo(
                    code = lang.code,
                    name = lang.name,
                    tier = lang.tier
                )
            }
        )

    override fun listMobileModels(deviceRamMb: Long): List<MobileModelInfo> =
        curateVerifiedMobileModels(
            rawModels = ffiListMobileModels(deviceRamMb.coerceAtLeast(0L).toULong()).map { spec ->
                MobileModelInfo(
                    key = spec.key,
                    name = displayNameForModel(spec.key, spec.ggmlName),
                    sizeMb = spec.sizeMb.toLong(),
                    ramRequirementMb = spec.minRamMb.toLong(),
                    recommended = spec.recommended,
                    description = spec.label,
                    ggmlFilename = spec.ggmlFilename,
                    downloadUrl = spec.downloadUrl,
                    englishOnly = spec.englishOnly
                )
            },
            deviceRamMb = deviceRamMb
        )

    override fun recommendedModelKey(deviceRamMb: Long): String =
        recommendedVerifiedModelKey(deviceRamMb)

    override fun formatTranscript(
        rawText: String,
        language: String,
        removeFillers: Boolean,
        voiceCommands: Boolean,
        replacements: Map<String, String>
    ): String = ffiFormatTranscript(
        // SpokenCleanup knows every language; the shared core only knows English fillers, and it
        // takes "mm" out of "5 mm".
        rawText = if (removeFillers) SpokenCleanup.clean(rawText, language) else rawText,
        language = language,
        removeFillers = false,
        voiceCommands = voiceCommands,
        replacements = replacements
    )

    override fun computeRmsLevels(samples: ShortArray): Float =
        ffiComputeRmsLevels(samples.asList())

    override fun computeRmsLevelsLe(pcm16Le: ByteArray): Float =
        ffiComputeRmsLevelsLe(pcm16Le)

    override fun createVadMonitor(sensitivity: Float, silenceTimeoutMs: Long): EqhoVadMonitor {
        val nativeMonitor = MobileVadMonitor(
            sensitivity = sensitivity,
            silenceTimeoutMs = silenceTimeoutMs.coerceAtLeast(0L).toULong()
        )
        return object : EqhoVadMonitor {
            override fun processPcm16(samples: ShortArray): VadEvaluation {
                val state = nativeMonitor.processPcm16(samples.asList())
                return VadEvaluation(
                    rms = state.rms,
                    level = state.level,
                    threshold = state.threshold,
                    isSpeech = state.isSpeech,
                    silenceMs = state.silenceMs.toLong(),
                    speechDetected = state.speechDetected,
                    shouldAutoStop = state.shouldAutoStop
                )
            }

            override fun reset() {
                nativeMonitor.reset()
            }

            override fun setSensitivity(sensitivity: Float) {
                nativeMonitor.setSensitivity(sensitivity)
            }

            override fun close() {
                nativeMonitor.close()
            }
        }
    }

    override fun createStreamingSegmenter(
        sensitivity: Float,
        autoStopSilenceMs: Long,
        liveClauses: Boolean
    ): EqhoStreamingSegmenter {
        val nativeSegmenter = MobileStreamingSegmenter(
            sensitivity = sensitivity,
            autoStopSilenceMs = autoStopSilenceMs.coerceAtLeast(0L).toULong(),
            liveClauses = liveClauses
        )
        return object : EqhoStreamingSegmenter {
            override fun pushPcm16Le(pcm16Le: ByteArray): StreamingChunkResult {
                val update = nativeSegmenter.pushPcm16Le(pcm16Le)
                return StreamingChunkResult(
                    rms = update.rms,
                    level = update.level,
                    isSpeech = update.isSpeech,
                    speechDetected = update.speechDetected,
                    silenceMs = update.silenceMs.toLong(),
                    shouldAutoStop = update.shouldAutoStop,
                    readyClausePcm16Le = update.readyClausePcm16Le,
                    loud = update.loud,
                    tone = update.tone
                )
            }

            override fun flushFinalPcm16Le(): ByteArray =
                nativeSegmenter.flushFinalPcm16Le()

            override fun reset() {
                nativeSegmenter.reset()
            }

            override fun close() {
                nativeSegmenter.close()
            }
        }
    }

    override fun decodeWavPcm16(wavBytes: ByteArray): Result<ShortArray> =
        try {
            Result.success(ffiDecodeWavPcm16(wavBytes).toShortArray())
        } catch (e: MobileFfiException) {
            Result.failure(e)
        }

    override fun initEngine(modelPath: String, threads: Int, useGpu: Boolean): Boolean {
        ensureNativeWhisperLibrariesLoaded()
        ffiInitEngine(
            libDir = resolveEffectiveLibDir(),
            modelPath = modelPath,
            threads = threads.coerceAtLeast(0).toUInt(),
            useGpu = useGpu
        )
        return true
    }

    override fun initEngineEx(
        modelPath: String,
        threads: Int,
        useGpu: Boolean
    ): Result<EngineBackendInfo> =
        try {
            ensureNativeWhisperLibrariesLoaded()
            val info = ffiInitEngineEx(
                libDir = resolveEffectiveLibDir(),
                modelPath = modelPath,
                threads = threads.coerceAtLeast(0).toUInt(),
                useGpu = useGpu
            )
            Result.success(info.toBackendInfo())
        } catch (e: MobileFfiException) {
            Result.failure(e)
        } catch (t: Throwable) {
            Result.failure(t)
        }

    override fun getEngineInfo(): EngineBackendInfo? =
        ffiGetEngineInfo()?.toBackendInfo()

    override fun getProcessMemoryMb(): ProcessMemorySnapshot {
        val snapshot = ffiGetProcessMemoryMb()
        return ProcessMemorySnapshot(
            rssMb = snapshot.rssMb.toLong(),
            peakRssMb = snapshot.peakRssMb.toLong()
        )
    }

    override fun isEngineLoaded(): Boolean = ffiIsEngineLoaded()

    override fun unloadEngine() {
        ffiUnloadEngine()
    }

    override fun transcribePcm16(
        samples: ShortArray,
        language: String,
        initialPrompt: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<TranscriptResult> =
        try {
            val out = ffiTranscribePcm16(
                samples = samples.asList(),
                language = language,
                initialPrompt = initialPrompt,
                removeFillers = false,
                voiceCommands = voiceCommands
            )
            Result.success(
                TranscriptResult(
                    text = if (removeFillers) SpokenCleanup.clean(out.formattedText, language) else out.formattedText,
                    durationMs = out.durationMs.toLong(),
                    language = language
                )
            )
        } catch (e: MobileFfiException) {
            Result.failure(e)
        }

    override fun transcribePcm16Le(
        pcm16Le: ByteArray,
        language: String,
        initialPrompt: String,
        removeFillers: Boolean,
        voiceCommands: Boolean
    ): Result<TranscriptResult> =
        try {
            val out = ffiTranscribePcm16Le(
                pcm16LeBytes = pcm16Le,
                language = language,
                initialPrompt = initialPrompt,
                removeFillers = false,
                voiceCommands = voiceCommands
            )
            Result.success(
                TranscriptResult(
                    text = if (removeFillers) SpokenCleanup.clean(out.formattedText, language) else out.formattedText,
                    durationMs = out.durationMs.toLong(),
                    language = language
                )
            )
        } catch (e: MobileFfiException) {
            Result.failure(e)
        }
}

/** The shared Rust engine for TinyASR language packs. */
object UniFfiTinyAsr : TinyAsrNative {
    override fun load(packDir: String, threads: Int) = ffiTinyLoad(packDir, threads.toUInt())
    override fun unload() = ffiTinyUnload()
    override fun transcribe(pcm16Le: ByteArray, language: String): List<String> =
        ffiTinyTranscribe(pcm16Le, language).map { it.text }
}

object EqhoEngineFactory {
    /**
     * Load the real Rust UniFFI engine when running on Android with native libraries packaged;
     * gracefully falls back to [FallbackEqhoEngine] in Compose previews or pure-JVM tests.
     * The engine is wrapped in [RoutingEqhoEngine] so model folders (sherpa-onnx, TinyASR) load
     * through the same [EqhoNativeEngine] contract as Whisper ggml files.
     */
    fun create(nativeLibDir: String = ""): EqhoNativeEngine {
        return try {
            val engine = RoutingEqhoEngine(UniFfiEqhoEngine(nativeLibDir))
            engine.coreVersion()
            engine
        } catch (_: UnsatisfiedLinkError) {
            RoutingEqhoEngine(FallbackEqhoEngine())
        } catch (_: NoClassDefFoundError) {
            RoutingEqhoEngine(FallbackEqhoEngine())
        } catch (_: ExceptionInInitializerError) {
            RoutingEqhoEngine(FallbackEqhoEngine())
        }
    }
}
