package xyz.damt.eqho.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.R
import xyz.damt.eqho.analytics.DeletionRequest
import xyz.damt.eqho.data.DictationTriggerMode
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.entitlement.EntitlementProvider
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.ime.EngineRuntimeManager
import xyz.damt.eqho.theme.LocalEqhoColors
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Desktop-guided categorized Settings (`General` · `Dictation` · `Data` · `About`) with crisp
 * short labels and minimal copy, modeled directly on Desktop `settings_modal.slint`.
 */
@Composable
fun SettingsTab(
    settings: EqhoSettings,
    weeklyQuota: WeeklyQuotaSnapshot = WeeklyQuotaSnapshot(
        cycleActive = false,
        cycleStartMs = 0L,
        resetsAtMs = 0L,
        usedMs = 0L
    ),
    coreVersion: String,
    offlineStorageBytes: Long,
    entitlementProvider: EntitlementProvider,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
    onAnalyticsOptInChanged: (Boolean) -> Unit,
    onRetentionChanged: (Int) -> Unit,
    onOpenModelsTab: () -> Unit,
    onOpenUpgrade: () -> Unit = {},
    onRestorePurchase: () -> Unit = {},
    onRerunOnboarding: () -> Unit,
    onOpenDiagnostics: () -> Unit = {}
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val (readiness, _) = rememberSystemReadiness()
    val isPro by entitlementProvider.isPro.collectAsState()
    val offerState by entitlementProvider.offerState.collectAsState()
    val telemetry by EngineRuntimeManager.telemetry.collectAsState()

    var sectionIndex by rememberSaveable { mutableIntStateOf(0) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    var systemHapticsEnabled by remember { mutableStateOf(EqhoHaptics.isSystemHapticsEnabled(context)) }
    var aboutVersionTapCount by rememberSaveable { mutableIntStateOf(0) }
    var diagnosticsUnlocked by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                systemHapticsEnabled = EqhoHaptics.isSystemHapticsEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val idleTimerOptions = listOf(1, 3, 5, 15, 30)
    val pauseOptions = listOf(650 to "0.65s", 950 to "0.95s", 1500 to "1.5s")
    val trashRetentionOptions = listOf(7 to "7d", 14 to "14d", 30 to "30d", 90 to "90d", 0 to "Never")

    val vadPct = (settings.vadSensitivity * 100f).roundToInt()
    val vadLabel = when {
        vadPct <= 80 -> "Low ($vadPct%)"
        vadPct >= 140 -> "High ($vadPct%)"
        else -> "Normal ($vadPct%)"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Capsule pill category nav matching the Main floating bottom navigation bar
        EqhoCapsuleTabBar(
            options = listOf("General", "Dictation", "Data", "About"),
            selectedIndex = sectionIndex,
            onSelected = { sectionIndex = it },
            modifier = Modifier.fillMaxWidth()
        )

        when (sectionIndex) {
            // 0: GENERAL (Theme, Haptics, Keyboard & Auto-Insert)
            0 -> {
                SettingsGroupCard {
                    Text(
                        text = "Theme",
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    EqhoSegmentedTrack(
                        options = listOf("Light", "Dark", "System"),
                        selectedIndex = when (settings.themeMode) {
                            ThemeMode.LIGHT -> 0
                            ThemeMode.DARK -> 1
                            ThemeMode.SYSTEM -> 2
                        },
                        onSelected = { idx ->
                            val mode = when (idx) {
                                0 -> ThemeMode.LIGHT
                                1 -> ThemeMode.DARK
                                else -> ThemeMode.SYSTEM
                            }
                            onUpdateSettings { it.copy(themeMode = mode) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    SettingDivider()

                    val showSystemHapticsWarning = settings.hapticsEnabled && !systemHapticsEnabled
                    CompactToggleRow(
                        title = "Haptics",
                        hint = "Tactile tap feedback",
                        checked = settings.hapticsEnabled,
                        warningOutline = showSystemHapticsWarning,
                        onCheckedChange = { enabled ->
                            systemHapticsEnabled = EqhoHaptics.isSystemHapticsEnabled(context)
                            onUpdateSettings { it.copy(hapticsEnabled = enabled) }
                        }
                    )
                    if (showSystemHapticsWarning) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .border(0.8.dp, colors.warning.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                .clickable {
                                    EqhoHaptics.openSoundAndVibrationSettings(context)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            EqhoWarningTriangleIcon(tint = colors.warning, size = 15.dp)
                            Text(
                                text = "System haptics are off in Android Settings · Tap to enable",
                                color = colors.warning,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                SettingsGroupCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "Auto-Insert",
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Keyboard trigger & direct typing",
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        EqhoSecondaryButton(
                            text = if (readiness.isAccessibilityEnabled) "Settings" else "Enable",
                            onClick = {
                                if (readiness.isAccessibilityEnabled) {
                                    openAccessibilitySettings(context)
                                } else {
                                    showAccessibilityDisclosure = true
                                }
                            }
                        )
                    }

                    SettingDivider()

                    Text(
                        text = "Voice Keyboard",
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    EqhoSegmentedTrack(
                        options = listOf("Tap", "Hold"),
                        selectedIndex = if (settings.triggerMode == DictationTriggerMode.TAP) 0 else 1,
                        onSelected = { idx ->
                            onUpdateSettings {
                                it.copy(
                                    triggerMode = if (idx == 0) DictationTriggerMode.TAP else DictationTriggerMode.HOLD
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    CompactToggleRow(
                        title = "Auto-switch back",
                        hint = "Return to previous keyboard",
                        checked = settings.autoSwitchBack,
                        onCheckedChange = { enabled ->
                            onUpdateSettings { it.copy(autoSwitchBack = enabled) }
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EqhoSecondaryButton(
                            text = "Input Settings",
                            onClick = { openInputMethodSettings(context) }
                        )
                        EqhoSecondaryButton(
                            text = "Switch Keyboard",
                            onClick = { showInputMethodPicker(context) }
                        )
                    }
                }
            }

            // 1: DICTATION (Streaming, VAD, Sensitivity, Fillers, Commands, Engine)
            1 -> {
                SettingsGroupCard {
                    CompactToggleRow(
                        title = "Live Streaming",
                        hint = "Words appear as you speak",
                        checked = settings.streamingClausesEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings { it.copy(streamingClausesEnabled = enabled) }
                        }
                    )

                    SettingDivider()

                    CompactToggleRow(
                        title = "Auto-stop",
                        hint = "Stop on silence",
                        checked = settings.vadAutoStopEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings { it.copy(vadAutoStopEnabled = enabled) }
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Pause Speed",
                        color = colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    EqhoSegmentedTrack(
                        options = pauseOptions.map { it.second },
                        selectedIndex = pauseOptions.indexOfFirst { it.first == settings.effectiveVadSilenceTimeoutMs }
                            .coerceAtLeast(1),
                        onSelected = { idx ->
                            onUpdateSettings { it.copy(vadSilenceTimeoutMs = pauseOptions[idx].first) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    SettingDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Mic Sensitivity",
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = vadLabel,
                            color = colors.accentLine,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Slider(
                        value = settings.vadSensitivity.coerceIn(0.5f, 2.0f),
                        onValueChange = { raw ->
                            val stepped = ((raw * 10f).roundToInt() / 10f).coerceIn(0.5f, 2.0f)
                            onUpdateSettings { it.copy(vadSensitivity = stepped) }
                        },
                        valueRange = 0.5f..2.0f,
                        steps = 14,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.accentLine,
                            activeTrackColor = colors.accentLine,
                            inactiveTrackColor = colors.surfaceTertiary
                        )
                    )
                }

                SettingsGroupCard {
                    CompactToggleRow(
                        title = "Remove Fillers",
                        hint = "\"um\", \"uh\"",
                        checked = settings.removeFillers,
                        onCheckedChange = { enabled ->
                            onUpdateSettings { it.copy(removeFillers = enabled) }
                        }
                    )

                    SettingDivider()

                    CompactToggleRow(
                        title = "Voice Commands",
                        hint = "\"new paragraph\", \"period\"",
                        checked = settings.voiceCommands,
                        onCheckedChange = { enabled ->
                            onUpdateSettings { it.copy(voiceCommands = enabled) }
                        }
                    )

                    SettingDivider()

                    Text(
                        text = "Idle Unload",
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    EqhoSegmentedTrack(
                        options = idleTimerOptions.map { "${it}m" },
                        selectedIndex = idleTimerOptions.indexOf(settings.effectiveIdleUnloadMinutes).coerceAtLeast(0),
                        onSelected = { idx ->
                            onUpdateSettings { it.copy(idleUnloadMinutes = idleTimerOptions[idx]) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    SettingDivider()

                    CompactToggleRow(
                        title = "Vulkan GPU",
                        hint = "Experimental",
                        checked = settings.useGpuAcceleration,
                        onCheckedChange = { enabled ->
                            onUpdateSettings { it.copy(useGpuAcceleration = enabled) }
                        }
                    )
                }
            }

            // 2: DATA & DIAGNOSTICS
            2 -> {
                SettingsGroupCard {
                    Text(
                        text = "Trash Auto-clear",
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    EqhoSegmentedTrack(
                        options = trashRetentionOptions.map { it.second },
                        selectedIndex = trashRetentionOptions.indexOfFirst { it.first == settings.historyTrashDays }
                            .coerceAtLeast(2),
                        onSelected = { idx -> onRetentionChanged(trashRetentionOptions[idx].first) },
                        modifier = Modifier.fillMaxWidth()
                    )

                    SettingDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Offline Models",
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = formatBytesMb(offlineStorageBytes),
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        EqhoSecondaryButton(text = "Manage", onClick = onOpenModelsTab)
                    }
                }

                SettingsGroupCard {
                    if (diagnosticsUnlocked) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Diagnostics",
                                    color = colors.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                val engineSummary = buildString {
                                    append(telemetry.activeBackend.ifBlank { "Standby" })
                                    telemetry.lastPerf?.let {
                                        append(" · ${"%.2f".format(Locale.US, it.rtf)}×")
                                    }
                                }
                                Text(
                                    text = engineSummary,
                                    color = colors.textMuted,
                                    fontSize = 12.sp
                                )
                            }
                            EqhoSecondaryButton(text = "Voice Test", onClick = onOpenDiagnostics)
                        }

                        SettingDivider()
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "Setup Guide",
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Re-run onboarding & permissions",
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        EqhoSecondaryButton(text = "Open", onClick = onRerunOnboarding)
                    }

                    if (!BuildConfig.IS_FOSS) {
                        SettingDivider()

                        CompactToggleRow(
                            title = "Anonymous Analytics",
                            hint = "Anonymous usage stats · zero audio or text",
                            checked = settings.analyticsEnabled,
                            onCheckedChange = onAnalyticsOptInChanged
                        )

                        if (settings.analyticsEnabled && settings.analyticsDistinctId.isNotBlank()) {
                            val anonymousId = settings.analyticsDistinctId
                            var idCopied by remember { mutableStateOf(false) }
                            LaunchedEffect(idCopied) {
                                if (idCopied) {
                                    delay(2000)
                                    idCopied = false
                                }
                            }
                            val copyIdToClipboard = {
                                runCatching {
                                    val clipboard =
                                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(
                                        ClipData.newPlainText("Eqho anonymous ID", anonymousId)
                                    )
                                }.isSuccess.also { if (it) idCopied = true }
                            }

                            Spacer(modifier = Modifier.height(11.dp))
                            Text(
                                text = "Your anonymous ID",
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = anonymousId,
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                EqhoSecondaryButton(
                                    text = if (idCopied) "Copied" else "Copy",
                                    onClick = { copyIdToClipboard() },
                                    modifier = Modifier.weight(1f)
                                )
                                EqhoSecondaryButton(
                                    text = "Request deletion",
                                    onClick = {
                                        val mailto = DeletionRequest.mailtoUri(anonymousId)
                                        val launched = mailto != null && runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_SENDTO, mailto.toUri()).apply {
                                                    putExtra(Intent.EXTRA_EMAIL, arrayOf(DeletionRequest.SUPPORT_EMAIL))
                                                    putExtra(Intent.EXTRA_SUBJECT, DeletionRequest.subject())
                                                    putExtra(Intent.EXTRA_TEXT, DeletionRequest.body(anonymousId))
                                                }
                                            )
                                        }.isSuccess
                                        if (!launched) {
                                            val copied = copyIdToClipboard()
                                            Toast.makeText(
                                                context,
                                                if (copied) "No email app found. ID copied." else "No email app found.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Turning sharing off clears this ID, so request deletion first.",
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Text(
                            text = stringResource(R.string.privacy_policy),
                            color = colors.accentLine,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier
                                .clickable {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, BuildConfig.PRIVACY_URL.toUri())
                                        )
                                    }
                                }
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            }

            // 3: ABOUT (Clean, minimal Desktop-style About card)
            else -> {
                val hapticsEnabled = LocalEqhoHapticsEnabled.current
                SettingsGroupCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (diagnosticsUnlocked) {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    onOpenDiagnostics()
                                } else {
                                    aboutVersionTapCount += 1
                                    if (aboutVersionTapCount >= 5) {
                                        diagnosticsUnlocked = true
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CONFIRM)
                                        onOpenDiagnostics()
                                    } else {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    }
                                }
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        EqhoBrandMark(
                            modifier = Modifier.size(34.dp),
                            contentDescription = "Eqho"
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Eqho · v${BuildConfig.VERSION_NAME.substringBefore("-")}",
                                color = colors.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            val remaining = (5 - aboutVersionTapCount).coerceAtLeast(0)
                            Text(
                                text = when {
                                    diagnosticsUnlocked -> "Diagnostics unlocked · tap to open"
                                    aboutVersionTapCount >= 3 -> "$remaining more ${if (remaining == 1) "tap" else "taps"} for Diagnostics"
                                    else -> "100% offline speech · core $coreVersion"
                                },
                                color = if (diagnosticsUnlocked) colors.accentLine else colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }

                    SettingDivider()

                    // Plan & One-Time Unlock status row
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = when {
                                            BuildConfig.IS_FOSS -> "Open Source (FOSS)"
                                            isPro -> "Eqho Unlimited"
                                            else -> "Free Plan"
                                        },
                                        color = colors.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    if (isPro || BuildConfig.IS_FOSS) {
                                        EqhoCheckIcon(tint = colors.accentLine, size = 14.dp)
                                    }
                                }
                                Text(
                                    text = when {
                                        BuildConfig.IS_FOSS -> "Free & unlimited · GNU AGPL-3.0"
                                        isPro -> "One-time purchase · unlimited dictation"
                                        else -> "${weeklyQuota.formatUsageSummary()}\n${weeklyQuota.formatResetLabel(System.currentTimeMillis())}"
                                    },
                                    color = colors.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                            if (!isPro && !BuildConfig.IS_FOSS) {
                                EqhoSecondaryButton(
                                    text = "Unlock · ${offerState.formattedPrice}",
                                    onClick = onOpenUpgrade
                                )
                            }
                        }

                        if (!isPro && !BuildConfig.IS_FOSS) {
                            Text(
                                text = "Restore purchase",
                                color = colors.accentLine,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        onRestorePurchase()
                                        entitlementProvider.refreshPurchases(userInitiated = true)
                                    }
                                    .padding(vertical = 4.dp)
                            )
                            if (!offerState.statusMessage.isNullOrBlank()) {
                                Text(
                                    text = offerState.statusMessage!!,
                                    color = colors.textMuted,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }

                    SettingDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.privacy_policy),
                            color = colors.accentLine,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier
                                .clickable {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, BuildConfig.PRIVACY_URL.toUri())
                                        context.startActivity(intent)
                                    }
                                }
                                .padding(vertical = 8.dp)
                        )
                        Text(
                            text = stringResource(R.string.made_by),
                            color = colors.textMuted,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }

        // Scroll clearance so settings cards clear the floating bottom nav pill
        Spacer(modifier = Modifier.navigationBarsPadding().height(92.dp))
    }

    if (showAccessibilityDisclosure) {
        AccessibilityDisclosureDialog(
            onConfirmOpenSettings = {
                showAccessibilityDisclosure = false
                openAccessibilitySettings(context)
            },
            onDismiss = { showAccessibilityDisclosure = false }
        )
    }
}

@Composable
private fun SettingsGroupCard(
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(10.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, shape),
        shape = shape,
        color = colors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            content = content
        )
    }
}

@Composable
private fun CompactToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    warningOutline: Boolean = false,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            if (hint.isNotBlank()) {
                Text(
                    text = hint,
                    color = colors.textMuted,
                    fontSize = 12.sp
                )
            }
        }
        EqhoSwitchControl(
            checked = checked,
            onCheckedChange = onCheckedChange,
            warningOutline = warningOutline
        )
    }
}

@Composable
private fun SettingDivider() {
    val colors = LocalEqhoColors.current
    Spacer(modifier = Modifier.height(11.dp))
    HorizontalDivider(thickness = 1.dp, color = colors.borderSubtle)
    Spacer(modifier = Modifier.height(11.dp))
}
