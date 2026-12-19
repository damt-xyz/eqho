package xyz.damt.eqho.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.audio.AndroidPcm16AudioRecorder
import xyz.damt.eqho.audio.shortArrayToPcm16Le
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.diagnostics.DiagnosticLevel
import xyz.damt.eqho.diagnostics.EqhoDiagnostics
import xyz.damt.eqho.diagnostics.VoiceSelfTestResult
import xyz.damt.eqho.diagnostics.analyzePcm16Signal
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.entitlement.BillingOfferState
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.WeeklyQuotaStore
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.models.UsableModelPath
import xyz.damt.eqho.theme.EqhoSectionCard
import xyz.damt.eqho.theme.EqhoSeverity
import xyz.damt.eqho.theme.EqhoStatusPill
import xyz.damt.eqho.theme.LocalEqhoColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class VoiceTestPhase {
    IDLE,
    RECORDING,
    TRANSCRIBING
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiagnosticsDialog(
    settings: EqhoSettings,
    deviceRamMb: Long,
    coreVersion: String,
    models: List<MobileModelInfo>,
    entitlementProvider: EntitlementProvider? = null,
    quotaStore: WeeklyQuotaStore? = null,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val telemetry by EngineRuntimeManager.telemetry.collectAsState()
    val events by EqhoDiagnostics.events.collectAsState()
    val lastVoiceTest by EqhoDiagnostics.lastVoiceTest.collectAsState()
    val lastCrash by EqhoDiagnostics.lastCrash.collectAsState()

    var copiedFeedback by remember { mutableStateOf(false) }
    var engineCheckRunning by remember { mutableStateOf(false) }
    var engineCheckSummary by remember { mutableStateOf<String?>(null) }

    var voiceTestPhase by remember { mutableStateOf(VoiceTestPhase.IDLE) }
    var voiceTestCountdownMs by remember { mutableStateOf(3000L) }
    var voiceTestLiveLevel by remember { mutableFloatStateOf(0f) }
    var voiceTestError by remember { mutableStateOf<String?>(null) }

    val activeRecorder = remember { AndroidPcm16AudioRecorder(context.applicationContext) }
    val nativeProbes = remember(context) { EqhoDiagnostics.inspectNativeLibraries(context) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { activeRecorder.cancel() }
        }
    }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1800)
            copiedFeedback = false
        }
    }

    fun copyReportToClipboard() {
        val report = EqhoDiagnostics.buildDiagnosticReport(
            context = context,
            settings = settings,
            models = models,
            coreVersion = coreVersion
        )
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Eqho Diagnostic Report", report))
        copiedFeedback = true
    }

    fun runEngineCheck() {
        if (engineCheckRunning || voiceTestPhase != VoiceTestPhase.IDLE) return
        engineCheckRunning = true
        engineCheckSummary = null
        scope.launch {
            val (modelKey, modelPath) = EngineRuntimeManager.resolveActiveModelPath(
                context = context,
                activeModelKey = settings.activeModelKey,
                deviceRamMb = deviceRamMb
            )
            if (!UsableModelPath.isUsable(modelPath)) {
                engineCheckSummary = "This quality is not downloaded yet. Open Language to download it."
                engineCheckRunning = false
                return@launch
            }
            val result = withContext(Dispatchers.Default) {
                EngineRuntimeManager.ensureLoadedMeasured(
                    modelPath = modelPath,
                    modelKey = modelKey,
                    useGpu = settings.useGpuAcceleration
                )
            }
            engineCheckSummary = if (result.isSuccess) {
                val out = result.getOrThrow()
                val warmNote = if (out.wasWarm) "already warm (0 ms)" else "loaded in ${out.loadMs} ms"
                "OK · ${qualityForModel(modelKey)} ($warmNote)"
            } else {
                "FAILED · ${result.exceptionOrNull()?.message ?: "Unknown load error"}"
            }
            engineCheckRunning = false
        }
    }

    fun runThreeSecondVoiceTest() {
        if (voiceTestPhase != VoiceTestPhase.IDLE || engineCheckRunning) return
        voiceTestError = null

        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            voiceTestError = "Microphone permission is not granted yet."
            return
        }

        val (modelKey, modelPath) = EngineRuntimeManager.resolveActiveModelPath(
            context = context,
            activeModelKey = settings.activeModelKey,
            deviceRamMb = deviceRamMb
        )
        if (!UsableModelPath.isUsable(modelPath)) {
            voiceTestError = "This quality is not installed. Download it in Language first."
            return
        }

        voiceTestPhase = VoiceTestPhase.RECORDING
        voiceTestCountdownMs = 3000L
        voiceTestLiveLevel = 0f

        scope.launch {
            var captureError: String? = null
            val started = activeRecorder.start(
                onChunk = { chunk ->
                    val rms = runCatching {
                        EngineRuntimeManager.engine.computeRmsLevels(chunk)
                    }.getOrDefault(0f)
                    voiceTestLiveLevel = rms.coerceIn(0f, 1f)
                },
                onError = { err ->
                    captureError = err
                }
            )

            if (!started) {
                voiceTestError = captureError ?: "Failed to start AudioRecord"
                voiceTestPhase = VoiceTestPhase.IDLE
                return@launch
            }

            // Record for 3.0 seconds with smooth 100 ms countdown updates
            val totalMs = 3000L
            val stepMs = 100L
            var elapsed = 0L
            while (elapsed < totalMs && captureError == null) {
                delay(stepMs)
                elapsed += stepMs
                voiceTestCountdownMs = (totalMs - elapsed).coerceAtLeast(0L)
            }

            val samples = activeRecorder.stop()
            voiceTestLiveLevel = 0f

            if (captureError != null) {
                voiceTestError = captureError
                voiceTestPhase = VoiceTestPhase.IDLE
                return@launch
            }

            voiceTestPhase = VoiceTestPhase.TRANSCRIBING
            val testResult = withContext(Dispatchers.Default) {
                val analysis = analyzePcm16Signal(samples)
                val loadResult = EngineRuntimeManager.ensureLoadedMeasured(
                    modelPath = modelPath,
                    modelKey = modelKey,
                    useGpu = settings.useGpuAcceleration
                )
                if (loadResult.isFailure) {
                    return@withContext VoiceSelfTestResult(
                        timestampMs = System.currentTimeMillis(),
                        modelKey = modelKey,
                        languageCode = settings.selectedLanguageCode,
                        activeBackend = EngineRuntimeManager.telemetry.value.activeBackend,
                        loadMs = 0L,
                        inferMs = 0L,
                        rtf = 0f,
                        audio = analysis,
                        transcribedText = "",
                        errorMessage = loadResult.exceptionOrNull()?.message ?: "Engine load failed"
                    )
                }

                val loadOutcome = loadResult.getOrThrow()
                val pcmBytes = shortArrayToPcm16Le(samples)
                val inferRes = EngineRuntimeManager.engine.transcribePcm16Le(
                    pcm16Le = pcmBytes,
                    language = settings.selectedLanguageCode,
                    initialPrompt = "",
                    removeFillers = false,
                    voiceCommands = false
                )
                if (inferRes.isFailure) {
                    VoiceSelfTestResult(
                        timestampMs = System.currentTimeMillis(),
                        modelKey = modelKey,
                        languageCode = settings.selectedLanguageCode,
                        activeBackend = loadOutcome.activeBackend,
                        loadMs = loadOutcome.loadMs,
                        inferMs = 0L,
                        rtf = 0f,
                        audio = analysis,
                        transcribedText = "",
                        errorMessage = inferRes.exceptionOrNull()?.message ?: "Transcription failed"
                    )
                } else {
                    val transcript = inferRes.getOrThrow()
                    val rtf = if (analysis.durationMs > 0L) {
                        transcript.durationMs.toFloat() / analysis.durationMs.toFloat()
                    } else {
                        0f
                    }
                    VoiceSelfTestResult(
                        timestampMs = System.currentTimeMillis(),
                        modelKey = modelKey,
                        languageCode = settings.selectedLanguageCode,
                        activeBackend = loadOutcome.activeBackend,
                        loadMs = loadOutcome.loadMs,
                        inferMs = transcript.durationMs,
                        rtf = rtf,
                        audio = analysis,
                        transcribedText = transcript.text.trim(),
                        errorMessage = null
                    )
                }
            }

            EqhoDiagnostics.recordVoiceTestResult(testResult)
            voiceTestPhase = VoiceTestPhase.IDLE
        }
    }

    Dialog(
        onDismissRequest = {
            if (voiceTestPhase == VoiceTestPhase.IDLE) onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 20.dp),
            shape = RoundedCornerShape(16.dp),
            color = colors.canvas,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Diagnostics & Self-Test",
                            color = colors.text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "100% local · v${BuildConfig.VERSION_NAME} · ${Build.MODEL}",
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = onDismiss,
                        enabled = voiceTestPhase == VoiceTestPhase.IDLE
                    ) {
                        Text("Close", color = colors.textMuted, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Top Action Bar
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EqhoPrimaryButton(
                        text = if (copiedFeedback) "Report Copied" else "Copy Diagnostic Report",
                        onClick = { copyReportToClipboard() },
                        leadingIcon = {
                            if (copiedFeedback) {
                                EqhoCheckIcon(tint = Color.White, modifier = Modifier.size(14.dp))
                            } else {
                                EqhoCopyIcon(tint = Color.White, modifier = Modifier.size(14.dp))
                            }
                        }
                    )
                    EqhoSecondaryButton(
                        text = if (engineCheckRunning) "Checking…" else "Run Engine Check",
                        enabled = !engineCheckRunning && voiceTestPhase == VoiceTestPhase.IDLE,
                        onClick = { runEngineCheck() }
                    )
                    EqhoSecondaryButton(
                        text = "Clear Logs",
                        enabled = voiceTestPhase == VoiceTestPhase.IDLE,
                        onClick = { EqhoDiagnostics.clearLogs() }
                    )
                }

                if (!engineCheckSummary.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (engineCheckSummary!!.startsWith("OK")) "Speech recognition is ready." else "Speech recognition could not start. See the support report for details.",
                        color = if (engineCheckSummary!!.startsWith("OK")) colors.success else colors.error,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(thickness = 1.dp, color = colors.borderSubtle)
                Spacer(modifier = Modifier.height(12.dp))

                // Scrollable Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Debug-only QA helper for verifying 60 min/week quota & Unlimited unlock live
                    if (BuildConfig.DEBUG && entitlementProvider != null && quotaStore != null) {
                        val debugIsPro by entitlementProvider.isPro.collectAsState()
                        val debugOffer by entitlementProvider.offerState.collectAsState()
                        val debugQuota by quotaStore.snapshot.collectAsState()
                        EqhoSectionCard(title = "Debug QA · Plan & 60m Quota") {
                            val offerLine = if (debugOffer.hasActiveDiscount) {
                                "${debugOffer.formattedPrice} (was ${debugOffer.formattedFullPrice}, ${debugOffer.discountPercent ?: 0}% off)"
                            } else {
                                debugOffer.formattedPrice
                            }
                            Text(
                                text = "Plan: ${if (debugIsPro) "Unlimited (Pro)" else "Free (60 min / 7d)"} · $offerLine · ${debugQuota.formatUsageSummary()}",
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                EqhoSecondaryButton(
                                    text = "+15 min",
                                    onClick = { quotaStore.recordDictationDuration(15L * 60L * 1000L) }
                                )
                                EqhoSecondaryButton(
                                    text = "Hit 60m",
                                    onClick = { quotaStore.recordDictationDuration(60L * 60L * 1000L) }
                                )
                                EqhoSecondaryButton(
                                    text = "Reset 0m",
                                    onClick = { quotaStore.resetForDebug() }
                                )
                                EqhoSecondaryButton(
                                    text = if (debugIsPro) "Simulate Free" else "Simulate Pro",
                                    onClick = {
                                        val nextOverride = !debugIsPro
                                        entitlementProvider.setDebugProOverride(nextOverride)
                                    }
                                )
                                EqhoSecondaryButton(
                                    text = if (debugOffer.hasActiveDiscount) "Clear Offer Sim" else "Sim Launch Offer",
                                    onClick = {
                                        if (debugOffer.hasActiveDiscount) {
                                            entitlementProvider.setDebugOfferOverride(null)
                                        } else {
                                            entitlementProvider.setDebugOfferOverride(
                                                BillingOfferState(
                                                    formattedPrice = "135,00 CZK",
                                                    formattedFullPrice = "189,99 CZK",
                                                    discountPercent = 29,
                                                    offerId = "launch-discount",
                                                    isStoreProductReady = true
                                                )
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // 1. 3-Second Voice & Accuracy Test Card
                    EqhoSectionCard(title = "3-Second Mic & Transcription Test") {
                        Text(
                            text = "Speak a short word or phrase (e.g. \"yes\", \"hello\", or \"testing one two\"). Measures mic gain, clipping, VAD floor, and exact transcription output.",
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        val testBtnText = when (voiceTestPhase) {
                            VoiceTestPhase.IDLE -> "Run 3s Voice Test"
                            VoiceTestPhase.RECORDING -> "Speak now… ${"%.1f".format(Locale.US, voiceTestCountdownMs / 1000f)}s"
                            VoiceTestPhase.TRANSCRIBING -> "Transcribing…"
                        }
                        EqhoPrimaryButton(
                            text = testBtnText,
                            enabled = voiceTestPhase == VoiceTestPhase.IDLE && !engineCheckRunning,
                            onClick = { runThreeSecondVoiceTest() },
                            leadingIcon = { EqhoMicIcon(tint = Color.White, modifier = Modifier.size(14.dp)) }
                        )

                        if (voiceTestPhase == VoiceTestPhase.RECORDING) {
                            Spacer(modifier = Modifier.height(10.dp))
                            EqhoLinearProgressBar(progressFraction = voiceTestLiveLevel.coerceIn(0.05f, 1f))
                        }

                        if (!voiceTestError.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Voice check could not finish. See the support report for details.",
                                color = colors.error,
                                fontSize = 12.sp
                            )
                        }

                        lastVoiceTest?.let { res ->
                            Spacer(modifier = Modifier.height(10.dp))
                            HorizontalDivider(thickness = 1.dp, color = colors.borderSubtle)
                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = res.audio.verdict,
                                color = if (res.audio.peakBlockRms >= 0.0045f && res.audio.clippedPercent < 2f) {
                                    colors.success
                                } else {
                                    colors.warning
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Signal: peak ${"%.1f".format(Locale.US, res.audio.peakPercent)}% · " +
                                    "peak RMS ${"%.4f".format(Locale.US, res.audio.peakBlockRms)} · " +
                                    "clip ${"%.1f".format(Locale.US, res.audio.clippedPercent)}% · " +
                                    "speech ${"%.0f".format(Locale.US, res.audio.speechFramePercent)}%",
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "ASR: ${qualityForModel(res.modelKey)} (${res.languageCode}) · ${res.activeBackend} · " +
                                    "load ${res.loadMs}ms · infer ${res.inferMs}ms (${"%.2f".format(Locale.US, res.rtf)}× RTF)",
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.surfaceTertiary)
                                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                                    .padding(10.dp)
                            ) {
                                val outputDisplay = when {
                                    !res.errorMessage.isNullOrBlank() -> "Voice check could not finish. See the support report for details."
                                    res.transcribedText.isBlank() -> "(empty: filtered as silence or hallucination)"
                                    else -> "\"${res.transcribedText}\""
                                }
                                Text(
                                    text = outputDisplay,
                                    color = if (!res.errorMessage.isNullOrBlank()) colors.error else colors.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    // 2. Last Uncaught Crash (only shown if present)
                    if (!lastCrash.isNullOrBlank()) {
                        EqhoSectionCard(title = "Last Uncaught Crash") {
                            EqhoStatusPill(severity = EqhoSeverity.ERROR, label = "Crash trace captured")
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = lastCrash!!.take(900),
                                color = colors.error,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    // 3. Engine & Native Libraries Snapshot
                    EqhoSectionCard(title = "Engine & Native Libraries") {
                        Text(
                            text = "Backend: ${telemetry.activeBackend} · Warm: ${telemetry.isWarm} · RSS: ${telemetry.rssMb} MB (Peak ${telemetry.peakRssMb} MB)",
                            color = colors.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (!telemetry.lastError.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "A speech recognition notice was recorded in the support report.",
                                color = colors.warning,
                                fontSize = 11.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        val foundCount = nativeProbes.count { it.resolvedPath != null }
                        Text(
                            text = "Packaged native libraries resolved: $foundCount / ${nativeProbes.size}",
                            color = colors.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        nativeProbes.forEach { probe ->
                            val shortStatus = when {
                                probe.resolvedPath == null -> "missing"
                                probe.resolvedPath.contains("!/") -> "APK-mapped"
                                else -> "on-disk"
                            }
                            Text(
                                text = "${probe.name}: $shortStatus",
                                color = if (probe.resolvedPath != null) colors.textMuted else colors.textSubtle,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    // 4. Recent Event Timeline
                    EqhoSectionCard(title = "Recent Event Log (${events.size})") {
                        val recent = events.asReversed().take(30)
                        if (recent.isEmpty()) {
                            Text(
                                text = "No events logged yet. Run a check or dictation to populate.",
                                color = colors.textSubtle,
                                fontSize = 12.sp
                            )
                        } else {
                            val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                recent.forEach { ev ->
                                    val tagColor = when (ev.level) {
                                        DiagnosticLevel.ERROR -> colors.error
                                        DiagnosticLevel.WARN -> colors.warning
                                        DiagnosticLevel.INFO -> colors.accentLine
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = "${timeFmt.format(Date(ev.timestampMs))} [${ev.tag}]",
                                            color = tagColor,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Diagnostic event recorded in the support report.",
                                            color = colors.textMuted,
                                            fontSize = 10.sp,
                                            lineHeight = 14.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
