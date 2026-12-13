package xyz.damt.eqho.bench

import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import xyz.damt.eqho.audio.Pcm16AutoGain
import xyz.damt.eqho.audio.shortArrayToPcm16Le
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.ime.DictationUiState
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.overlay.EqhoOverlayUi
import xyz.damt.eqho.overlay.OverlayDisplayMode
import xyz.damt.eqho.theme.EqhoTheme
import xyz.damt.eqho.theme.LocalEqhoColors
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Debug-only on-device speech benchmark and overlay visual inspection harness.
 * Lives strictly under `src/debug/` so ZERO code or manifest entries are shipped in release AABs.
 */
class EqhoDebugBenchmarkActivity : ComponentActivity() {

    companion object {
        private const val TAG = "EqhoBench"
    }

    private var statusText by mutableStateOf("Idle")
    private var logLines by mutableStateOf(listOf<String>())
    private var previewMode by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        EngineRuntimeManager.bindAppContext(applicationContext)
        EngineRuntimeManager.initialize(applicationInfo.nativeLibraryDir)

        val preview = intent?.getStringExtra("preview_ui").orEmpty().trim()
        previewMode = preview

        setContent {
            if (previewMode.isNotEmpty()) {
                val isDark = previewMode != "light_pill"
                EqhoTheme(darkTheme = isDark) {
                    OverlayVisualShowcase(isDark = isDark)
                }
            } else {
                EqhoTheme(darkTheme = true) {
                    BenchmarkStatusScreen(status = statusText, lines = logLines)
                }
            }
        }

        if (preview.isEmpty()) {
            val modelFile = intent?.getStringExtra("model_file").orEmpty().trim()
            if (modelFile.isNotEmpty()) {
                val langsCsv = intent?.getStringExtra("langs").orEmpty().ifBlank { "en" }
                val clipsCsv = intent?.getStringExtra("clips").orEmpty().ifBlank { "all" }
                val useGpu = intent?.getBooleanExtra("use_gpu", false) ?: false
                val applyAgc = intent?.getBooleanExtra("apply_agc", true) ?: true
                val tag = intent?.getStringExtra("tag").orEmpty().ifBlank { "run" }
                runBenchmark(modelFile, langsCsv, clipsCsv, useGpu, applyAgc, tag)
            }
        }
    }

    private fun appendLog(msg: String) {
        Log.i(TAG, msg)
        runOnUiThread {
            logLines = (logLines + msg).takeLast(40)
        }
    }

    private fun runBenchmark(
        modelFilename: String,
        langsCsv: String,
        clipsCsv: String,
        useGpu: Boolean,
        applyAgc: Boolean,
        tag: String
    ) {
        lifecycleScope.launch(Dispatchers.Default) {
            val benchDir = getExternalFilesDir("bench") ?: File(filesDir, "bench")
            benchDir.mkdirs()
            val outFile = File(benchDir, "out_$tag.jsonl")
            val doneFile = File(benchDir, "out_$tag.done")
            outFile.delete()
            doneFile.delete()

            val modelFile = File(File(benchDir, "models"), modelFilename)
            if (!modelFile.isFile) {
                val err = "ERROR: model not found at ${modelFile.absolutePath}"
                statusText = err
                appendLog(err)
                doneFile.writeText("ERROR: missing model\n")
                return@launch
            }

            val langs = langsCsv.split(",").map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            val clipPrefixes = if (clipsCsv.equals("all", ignoreCase = true)) {
                emptyList()
            } else {
                clipsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            }

            statusText = "Loading $modelFilename (gpu=$useGpu)..."
            appendLog("INIT model=$modelFilename useGpu=$useGpu applyAgc=$applyAgc langs=${langs.joinToString(",")}")

            val engine = EngineRuntimeManager.engine
            engine.unloadEngine()
            val initResult = engine.initEngineEx(modelPath = modelFile.absolutePath, threads = 0, useGpu = useGpu)
            val backendInfo = initResult.getOrElse { err ->
                val msg = "INIT_FAILED: ${err.message}"
                statusText = msg
                appendLog(msg)
                val obj = JSONObject().apply {
                    put("event", "init_error")
                    put("model", modelFilename)
                    put("use_gpu", useGpu)
                    put("error", err.message ?: err.toString())
                }
                outFile.appendText(obj.toString() + "\n")
                doneFile.writeText("INIT_FAILED\n")
                return@launch
            }

            appendLog(
                "LOADED backend=${backendInfo.activeBackend} cpu=${backendInfo.cpuVariant} " +
                    "gpu=${backendInfo.gpuActive} loadMs=${backendInfo.loadMs} rssMb=${backendInfo.rssMb}"
            )
            FileOutputStream(outFile, true).bufferedWriter().use { writer ->
                val meta = JSONObject().apply {
                    put("event", "meta")
                    put("model", modelFilename)
                    put("requested_gpu", useGpu)
                    put("gpu_active", backendInfo.gpuActive)
                    put("backend", backendInfo.activeBackend)
                    put("cpu_variant", backendInfo.cpuVariant)
                    put("load_ms", backendInfo.loadMs)
                    put("rss_mb_after_load", backendInfo.rssMb)
                    put("apply_agc", applyAgc)
                }
                writer.appendLine(meta.toString())
                writer.flush()

                var completed = 0
                val audioRoot = File(benchDir, "audio")
                for (lang in langs) {
                    val langDir = File(audioRoot, lang)
                    val wavs = langDir.listFiles { f ->
                        f.isFile && f.extension.equals("wav", ignoreCase = true)
                    }?.sortedBy { it.name }.orEmpty().filter { wav ->
                        clipPrefixes.isEmpty() || clipPrefixes.any { prefix -> wav.name.startsWith(prefix) }
                    }

                    for (wav in wavs) {
                        statusText = "[$tag] $lang/${wav.name} ($completed done)"
                        val decoded = engine.decodeWavPcm16(wav.readBytes())
                        val rawSamples = decoded.getOrNull()
                        if (rawSamples == null) {
                            appendLog("DECODE_ERR $lang/${wav.name}: ${decoded.exceptionOrNull()?.message}")
                            continue
                        }
                        val samples = rawSamples.clone()
                        if (applyAgc) {
                            val agc = Pcm16AutoGain()
                            val chunkSize = 800
                            var off = 0
                            while (off < samples.size) {
                                val len = minOf(chunkSize, samples.size - off)
                                val slice = samples.copyOfRange(off, off + len)
                                agc.processInPlace(slice)
                                slice.copyInto(samples, destinationOffset = off)
                                off += len
                            }
                        }

                        val audioMs = (samples.size.toLong() * 1000L) / 16_000L
                        val pcmBytes = shortArrayToPcm16Le(samples)
                        val t0 = System.currentTimeMillis()
                        val res = engine.transcribePcm16Le(
                            pcm16Le = pcmBytes,
                            language = lang,
                            initialPrompt = "",
                            removeFillers = false,
                            voiceCommands = false
                        )
                        val inferMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                        val mem = engine.getProcessMemoryMb()
                        val rtf = if (audioMs > 0L) inferMs.toDouble() / audioMs.toDouble() else 0.0

                        val text = res.getOrNull()?.text.orEmpty()
                        val errMsg = res.exceptionOrNull()?.message.orEmpty()

                        val row = JSONObject().apply {
                            put("event", "clip")
                            put("lang", lang)
                            put("clip", wav.name)
                            put("audio_ms", audioMs)
                            put("infer_ms", inferMs)
                            put("rtf", String.format(Locale.US, "%.3f", rtf).toDouble())
                            put("rss_mb", mem.rssMb)
                            put("peak_rss_mb", mem.peakRssMb)
                            put("text", text)
                            if (errMsg.isNotEmpty()) put("error", errMsg)
                        }
                        writer.appendLine(row.toString())
                        writer.flush()
                        completed++
                        appendLog(
                            String.format(
                                Locale.US,
                                "%s/%s audio=%dms infer=%dms rtf=%.2fx rss=%dMB | %s",
                                lang,
                                wav.name,
                                audioMs,
                                inferMs,
                                rtf,
                                mem.rssMb,
                                text.take(48)
                            )
                        )
                    }
                }
            }

            engine.unloadEngine()
            statusText = "DONE ($tag)"
            appendLog("BENCHMARK_COMPLETE tag=$tag")
            doneFile.writeText("OK\n")
        }
    }
}

@Composable
private fun BenchmarkStatusScreen(status: String, lines: List<String>) {
    val colors = LocalEqhoColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Eqho On-Device Benchmark",
            color = colors.text,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = status,
            color = colors.accentLine,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        lines.forEach { line ->
            Text(
                text = line,
                color = colors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun OverlayVisualShowcase(isDark: Boolean) {
    val colors = LocalEqhoColors.current
    val sampleSettings = EqhoSettings(selectedLanguageCode = "en")
    val listeningState = DictationUiState.Listening(
        level = 0.65f,
        elapsedMs = 4_200L,
        waveformBars = listOf(0.25f, 0.45f, 0.72f, 0.90f, 0.68f, 0.55f, 0.82f, 0.62f, 0.40f, 0.50f, 0.75f, 0.35f),
        livePreviewText = "Meeting moved to Thursday afternoon"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(
            text = if (isDark) "Eqho Overlay · Dark Mode" else "Eqho Overlay · Light Mode (Dual Glow)",
            color = colors.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            EqhoOverlayUi(
                displayMode = OverlayDisplayMode.BUBBLE,
                uiState = DictationUiState.Idle,
                settings = sampleSettings,
                lastResultText = "",
                isAutoInsertConnected = true,
                onBubbleTap = {},
                onBubbleLongPress = {},
                onBubbleDragBy = { _, _ -> },
                onBubbleDragEnd = {},
                onStopAndCopy = {},
                onCancelDictation = {},
                onRetryDictation = {},
                onOpenEqho = {},
                onOpenModels = {},
                onHideBubble = {},
                onDismissMenu = {},
                onDismissResultToast = {}
            )

            EqhoOverlayUi(
                displayMode = OverlayDisplayMode.MENU,
                uiState = DictationUiState.Idle,
                settings = sampleSettings,
                lastResultText = "",
                isAutoInsertConnected = true,
                onBubbleTap = {},
                onBubbleLongPress = {},
                onBubbleDragBy = { _, _ -> },
                onBubbleDragEnd = {},
                onStopAndCopy = {},
                onCancelDictation = {},
                onRetryDictation = {},
                onOpenEqho = {},
                onOpenModels = {},
                onHideBubble = {},
                onDismissMenu = {},
                onDismissResultToast = {}
            )
        }

        EqhoOverlayUi(
            displayMode = OverlayDisplayMode.EXPANDED_PILL,
            uiState = listeningState,
            settings = sampleSettings,
            lastResultText = "",
            isAutoInsertConnected = true,
            onBubbleTap = {},
            onBubbleLongPress = {},
            onBubbleDragBy = { _, _ -> },
            onBubbleDragEnd = {},
            onPillDragBy = { _, _ -> },
            onStopAndCopy = {},
            onCancelDictation = {},
            onRetryDictation = {},
            onOpenEqho = {},
            onOpenModels = {},
            onHideBubble = {},
            onDismissMenu = {},
            onDismissResultToast = {}
        )

        EqhoOverlayUi(
            displayMode = OverlayDisplayMode.EXPANDED_PILL,
            uiState = DictationUiState.Transcribing,
            settings = sampleSettings,
            lastResultText = "",
            isAutoInsertConnected = true,
            onBubbleTap = {},
            onBubbleLongPress = {},
            onBubbleDragBy = { _, _ -> },
            onBubbleDragEnd = {},
            onPillDragBy = { _, _ -> },
            onStopAndCopy = {},
            onCancelDictation = {},
            onRetryDictation = {},
            onOpenEqho = {},
            onOpenModels = {},
            onHideBubble = {},
            onDismissMenu = {},
            onDismissResultToast = {}
        )

        EqhoOverlayUi(
            displayMode = OverlayDisplayMode.RESULT_TOAST,
            uiState = DictationUiState.Idle,
            settings = sampleSettings,
            lastResultText = "Meeting moved to Thursday afternoon.",
            lastInsertWasDirect = true,
            isAutoInsertConnected = true,
            onBubbleTap = {},
            onBubbleLongPress = {},
            onBubbleDragBy = { _, _ -> },
            onBubbleDragEnd = {},
            onPillDragBy = { _, _ -> },
            onStopAndCopy = {},
            onCancelDictation = {},
            onRetryDictation = {},
            onOpenEqho = {},
            onOpenModels = {},
            onHideBubble = {},
            onDismissMenu = {},
            onDismissResultToast = {}
        )
    }
}
