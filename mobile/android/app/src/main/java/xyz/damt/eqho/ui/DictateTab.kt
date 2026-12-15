package xyz.damt.eqho.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import xyz.damt.eqho.data.DictationTriggerMode
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.entitlement.BillingOfferState
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.overlay.DesktopIridescentWavePill
import xyz.damt.eqho.overlay.EqhoOverlayService
import xyz.damt.eqho.overlay.PillSideActionCircle
import xyz.damt.eqho.theme.EqhoSegmentedControl
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.status.SetupChecklistCard
import java.util.Locale

@Composable
fun DictateTab(
    settings: EqhoSettings,
    isPro: Boolean = false,
    weeklyQuota: WeeklyQuotaSnapshot = WeeklyQuotaSnapshot(
        cycleActive = false,
        cycleStartMs = 0L,
        resetsAtMs = 0L,
        usedMs = 0L
    ),
    offerState: BillingOfferState = BillingOfferState(),
    deviceRamMb: Long = EqhoVerifiedCatalog.MULTILINGUAL_MIN_RAM_MB,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
    recommendedModelKey: String,
    downloadStates: Map<String, ModelDownloadProgress>,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onDownloadModel: (MobileModelInfo) -> Unit,
    onNavigateToTab: (DashboardTab) -> Unit,
    onOpenUpgrade: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {}
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val (readiness, refreshReadiness) = rememberSystemReadiness()
    val isOverlayRunning by EqhoOverlayService.isRunning.collectAsState()

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshReadiness()
        if (granted && settings.floatingPillEnabled && canDrawOverlays(context)) {
            EqhoOverlayService.startBubble(context)
        }
    }

    var scratchpadText by rememberSaveable { mutableStateOf("") }
    var copiedFeedback by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showModelDialog by remember { mutableStateOf(false) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1500)
            copiedFeedback = false
        }
    }

    val effectiveModelKey = settings.activeModelKey.ifBlank { recommendedModelKey }
    val activeModel = models.firstOrNull { it.key == effectiveModelKey } ?: models.firstOrNull()
    val anyModelInstalled = models.any {
        downloadStates[it.key]?.status == ModelDownloadStatus.INSTALLED
    }
    val downloadingPair = models.firstNotNullOfOrNull { model ->
        val progress = downloadStates[model.key]
        if (progress != null &&
            (progress.status == ModelDownloadStatus.DOWNLOADING ||
                progress.status == ModelDownloadStatus.QUEUED)
        ) {
            model to progress
        } else {
            null
        }
    }

    val selectedLanguage = remember(settings.selectedLanguageCode, languages) {
        languages.firstOrNull {
            it.code.equals(settings.selectedLanguageCode, ignoreCase = true)
        }
    }
    val selectedLanguageName = selectedLanguage?.name ?: settings.selectedLanguageCode.uppercase(Locale.ROOT)
    val suitabilityWarning = remember(selectedLanguage, activeModel) {
        evaluateModelLanguageSuitability(selectedLanguage, activeModel)
    }

    val floatingToggleChecked = isOverlayRunning ||
        (settings.floatingPillEnabled && readiness.canDrawOverlays && readiness.isAccessibilityEnabled)
    var showPillHint by remember { mutableStateOf(!settings.dictatePillHintDismissed) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val setupIncomplete = !readiness.hasMicPermission || !anyModelInstalled

        // 1. FINISH SETUP (replaces the old notice banners; gone once both steps are done)
        if (setupIncomplete) {
            val setupModel = activeModel ?: models.firstOrNull { it.recommended } ?: models.firstOrNull()
            val setupDownloadPercent = downloadingPair?.second?.let { progress ->
                if (progress.status == ModelDownloadStatus.QUEUED) 0 else progress.progressPercent
            }
            SetupChecklistCard(
                micAllowed = readiness.hasMicPermission,
                modelInstalled = anyModelInstalled,
                downloadingPercent = setupDownloadPercent,
                modelSizeMb = (setupModel?.sizeMb ?: 0L).toInt(),
                onAllowMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                onDownloadModel = { setupModel?.let(onDownloadModel) },
                onChooseAnotherModel = { showModelDialog = true }
            )
        }

        // 2. SCRATCHPAD (dimmed and read-only until setup is done)
        DictateCard(
            title = "Scratchpad",
            dimmed = setupIncomplete,
            trailing = {
                Text(
                    text = "Clear",
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { scratchpadText = "" }
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 78.dp)
                ) {
                    if (scratchpadText.isEmpty()) {
                        Text(
                            text = "Tap to test dictation...",
                            color = colors.textSubtle,
                            fontSize = 14.sp
                        )
                    }
                    BasicTextField(
                        value = scratchpadText,
                        onValueChange = { scratchpadText = it },
                        enabled = !setupIncomplete,
                        textStyle = TextStyle(
                            color = colors.text,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        ),
                        cursorBrush = SolidColor(colors.accentLine),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 78.dp)
                    )
                }
                if (setupIncomplete) {
                    Text(
                        text = "Available after setup.",
                        color = colors.textSubtle,
                        fontSize = 12.sp
                    )
                }
                if (scratchpadText.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EqhoSecondaryButton(
                            text = if (copiedFeedback) "Copied" else "Copy",
                            compact = true,
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("Eqho Scratchpad", scratchpadText))
                                copiedFeedback = true
                            },
                            leadingIcon = {
                                if (copiedFeedback) {
                                    EqhoCheckIcon(tint = colors.accentLine, size = 13.dp)
                                } else {
                                    EqhoCopyIcon(tint = colors.textMuted, size = 13.dp)
                                }
                            }
                        )
                    }
                }
            }
        }

        // 3. SPEECH
        DictateCard(title = "Speech") {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Language",
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.width(74.dp)
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceTertiary)
                            .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                            .clickable {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                showLanguageDialog = true
                            }
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            EqhoGlobeIcon(
                                tint = colors.textMuted,
                                size = 16.dp
                            )
                            Text(
                                text = selectedLanguageName,
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        EqhoChevronIcon(
                            tint = colors.textMuted,
                            size = 15.dp,
                            direction = ChevronDirection.DOWN
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Model",
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(74.dp)
                        )
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surfaceTertiary)
                                .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                                .clickable {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    showModelDialog = true
                                }
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = when {
                                    !anyModelInstalled -> "No model yet"
                                    else -> activeModel?.name ?: effectiveModelKey
                                },
                                color = if (anyModelInstalled) colors.text else colors.textMuted,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            EqhoChevronIcon(
                                tint = colors.textMuted,
                                size = 15.dp,
                                direction = ChevronDirection.DOWN
                            )
                        }
                    }
                    if (suitabilityWarning != null) {
                        Text(
                            text = suitabilityWarning.body,
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            style = TextStyle(lineBreak = LineBreak.Paragraph),
                            modifier = Modifier.padding(start = 84.dp)
                        )
                    }
                }

                HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)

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
                        Text(
                            text = "Live streaming",
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (settings.streamingClausesEnabled) {
                                "Words appear as you speak"
                            } else {
                                "Insert full text after tapping the check"
                            },
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            style = TextStyle(lineBreak = LineBreak.Paragraph)
                        )
                    }
                    EqhoSwitchControl(
                        checked = settings.streamingClausesEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings { it.copy(streamingClausesEnabled = enabled) }
                        }
                    )
                }
            }
        }

        // 4. FLOATING BUTTON
        DictateCard(
            title = "Floating button",
            trailing = if (!showPillHint) {
                {
                    Text(
                        text = "How it works",
                        color = colors.accentLine,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                showPillHint = true
                                onUpdateSettings { it.copy(dictatePillHintDismissed = false) }
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            } else {
                null
            }
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                DictateRow(
                    title = "Floating button",
                    helper = "Shows only while you type",
                    trailing = {
                        EqhoSwitchControl(
                            checked = floatingToggleChecked,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    when {
                                        !readiness.canDrawOverlays -> openOverlayPermissionSettings(context)
                                        !readiness.hasMicPermission -> micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        !readiness.isAccessibilityEnabled -> {
                                            onUpdateSettings { it.copy(floatingPillEnabled = true, floatingBubbleOnlyWhenTyping = true) }
                                            showAccessibilityDisclosure = true
                                        }
                                        else -> {
                                            onUpdateSettings { it.copy(floatingPillEnabled = true, floatingBubbleOnlyWhenTyping = true) }
                                            EqhoOverlayService.startBubble(context)
                                        }
                                    }
                                } else {
                                    onUpdateSettings { it.copy(floatingPillEnabled = false) }
                                    EqhoOverlayService.stop(context)
                                }
                            }
                        )
                    }
                )

                if (showPillHint) {
                    HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                    FloatingButtonHintBox(
                        onDismiss = {
                            showPillHint = false
                            onUpdateSettings { it.copy(dictatePillHintDismissed = true) }
                        },
                        onPreviewTap = {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CLICK)
                            when {
                                !readiness.canDrawOverlays -> openOverlayPermissionSettings(context)
                                !readiness.hasMicPermission -> micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                else -> EqhoOverlayService.startQuickDictation(context)
                            }
                        }
                    )
                }

                HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)

                DictateRow(
                    title = "Auto-Insert",
                    helper = "Types straight into the text box",
                    trailing = {
                        if (readiness.isAccessibilityEnabled) {
                            Text(
                                text = "On",
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            EqhoSecondaryButton(
                                text = "Enable",
                                compact = true,
                                onClick = { showAccessibilityDisclosure = true }
                            )
                        }
                    }
                )

                HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)

                DictateRow(
                    title = "Mic button",
                    helper = "Tap to start and stop, or hold to talk",
                    trailing = {
                        EqhoSegmentedControl(
                            options = listOf("Tap", "Hold"),
                            selectedIndex = if (settings.triggerMode == DictationTriggerMode.HOLD) 1 else 0,
                            onSelect = { index ->
                                onUpdateSettings {
                                    it.copy(
                                        triggerMode = if (index == 1) DictationTriggerMode.HOLD else DictationTriggerMode.TAP
                                    )
                                }
                            },
                            modifier = Modifier.width(132.dp)
                        )
                    }
                )
            }
        }

        // 5. FREE ALLOWANCE (slim card; hidden entirely once Unlimited is unlocked)
        if (!isPro) {
            val allowanceShape = RoundedCornerShape(12.dp)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.8.dp, colors.borderSubtle, allowanceShape),
                shape = allowanceShape,
                color = colors.surface
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Free this week",
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${weeklyQuota.usedMinutesRounded} of ${weeklyQuota.limitMinutes} min",
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        Text(
                            text = "Unlock · ${offerState.formattedPrice}",
                            color = colors.accentLine,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(start = 10.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onOpenUpgrade)
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.surfaceTertiary)
                    ) {
                        val usedFraction = weeklyQuota.usedFraction
                        if (usedFraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(usedFraction)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(colors.accentFill, colors.accentLine)
                                        )
                                    )
                            )
                        }
                    }
                }
            }
        }

        // Scroll clearance so content glides behind and scrolls clear above the floating nav pill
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

    if (showLanguageDialog) {
        LanguageSelectorDialog(
            currentCode = settings.selectedLanguageCode,
            deviceRamMb = deviceRamMb,
            languages = languages,
            onSelectLanguage = { code ->
                onSelectLanguage(code)
                showLanguageDialog = false
            },
            onDismiss = { showLanguageDialog = false }
        )
    }

    if (showModelDialog) {
        ModelSelectorDialog(
            currentModelKey = effectiveModelKey,
            selectedLanguageCode = settings.selectedLanguageCode,
            deviceRamMb = deviceRamMb,
            models = models,
            downloadStates = downloadStates,
            onSelectInstalledModel = { key ->
                onUpdateSettings { it.copy(activeModelKey = key) }
                showModelDialog = false
            },
            onDownloadAndSelectModel = { model ->
                onUpdateSettings { it.copy(activeModelKey = model.key) }
                onDownloadModel(model)
                showModelDialog = false
            },
            onManageModels = {
                showModelDialog = false
                onNavigateToTab(DashboardTab.MODELS)
            },
            onDismiss = { showModelDialog = false }
        )
    }
}

@Composable
private fun ModelSelectorDialog(
    currentModelKey: String,
    selectedLanguageCode: String,
    deviceRamMb: Long,
    models: List<MobileModelInfo>,
    downloadStates: Map<String, ModelDownloadProgress>,
    onSelectInstalledModel: (String) -> Unit,
    onDownloadAndSelectModel: (MobileModelInfo) -> Unit,
    onManageModels: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val isEnglish = selectedLanguageCode.equals("en", ignoreCase = true)
    val recommendedKey = remember(selectedLanguageCode, deviceRamMb) {
        recommendedModelKeyForLanguage(selectedLanguageCode, deviceRamMb)
    }
    val visibleModels = remember(models, isEnglish) {
        if (isEnglish) models else models.filter { !it.englishOnly }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(14.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Speech Model",
                    color = colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Offline models for ${EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[selectedLanguageCode] ?: selectedLanguageCode.uppercase(Locale.ROOT)}",
                    color = colors.textMuted,
                    fontSize = 12.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                visibleModels.forEach { model ->
                    val status = downloadStates[model.key]?.status ?: ModelDownloadStatus.NOT_INSTALLED
                    val isInstalled = status == ModelDownloadStatus.INSTALLED
                    val isDownloading = status == ModelDownloadStatus.DOWNLOADING || status == ModelDownloadStatus.QUEUED
                    val isSelected = model.key == currentModelKey
                    val isRec = model.key == recommendedKey
                    val rowShape = RoundedCornerShape(10.dp)
                    val borderCol = if (isSelected) colors.accentLine.copy(alpha = 0.55f) else colors.borderSubtle

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(if (isSelected) colors.surfaceTertiary else colors.canvas)
                            .border(0.8.dp, borderCol, rowShape)
                            .clickable {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                if (isInstalled) {
                                    onSelectInstalledModel(model.key)
                                } else if (!isDownloading) {
                                    onDownloadAndSelectModel(model)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = model.name,
                                    color = colors.text,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                )
                                if (isRec) {
                                    EqhoSealCheckIcon(tint = colors.accentLine, size = 14.dp)
                                }
                            }
                            Text(
                                text = "${modelCompactLanguageLabel(model.key)} · ${model.sizeMb} MB",
                                color = colors.textMuted,
                                fontSize = 11.sp
                            )
                        }

                        when {
                            isSelected && isInstalled -> EqhoCheckIcon(tint = colors.accentLine, size = 17.dp)
                            isInstalled -> Text("Use", color = colors.accentLine, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            isDownloading -> Text("Downloading…", color = colors.textMuted, fontSize = 11.sp)
                            else -> EqhoDownloadIcon(tint = colors.textMuted, size = 17.dp)
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onManageModels) {
                Text("Manage models", color = colors.accentLine, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.textMuted, fontSize = 13.sp)
            }
        }
    )
}

@Composable
private fun LanguageSelectorDialog(
    currentCode: String,
    deviceRamMb: Long,
    languages: List<LanguageInfo>,
    onSelectLanguage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    var query by remember { mutableStateOf("") }
    val multilingualEligible = remember(deviceRamMb) { isMultilingualRamEligible(deviceRamMb) }
    val filtered = remember(query, languages, deviceRamMb) {
        filterLanguagesForPicker(
            languages = languages,
            query = query,
            deviceRamMb = deviceRamMb
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(12.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Language",
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (multilingualEligible) {
                        "21 verified languages"
                    } else {
                        "English only (< 6 GB RAM)"
                    },
                    color = colors.textMuted,
                    fontSize = 11.sp
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (multilingualEligible) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp)),
                        color = colors.surfaceTertiary,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EqhoSearchIcon(tint = colors.textMuted, size = 14.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text("Search…", color = colors.textSubtle, fontSize = 13.sp)
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    singleLine = true,
                                    textStyle = TextStyle(color = colors.text, fontSize = 13.sp),
                                    cursorBrush = SolidColor(colors.accentLine),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (query.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .clickable { query = "" },
                                    contentAlignment = Alignment.Center
                                ) {
                                    EqhoCancelIcon(tint = colors.textMuted, modifier = Modifier.size(10.dp))
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                val listState = rememberLazyListState()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (multilingualEligible) 260.dp else 64.dp)
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .eqhoVerticalScrollbar(listState, colors.border.copy(alpha = 0.85f))
                            .padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(filtered, key = { it.code }) { lang ->
                            val isSelected = lang.code.equals(currentCode, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) colors.surfaceTertiary else Color.Transparent)
                                    .clickable { onSelectLanguage(lang.code) }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = languageCodeTag(lang.code),
                                    color = if (isSelected) colors.accentLine else colors.textSubtle,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.width(30.dp)
                                )
                                Text(
                                    text = lang.name,
                                    color = colors.text,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isSelected) {
                                    EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                                }
                            }
                        }
                    }
                    if (listState.canScrollForward) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(26.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, colors.surface)
                                    )
                                )
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.textMuted, fontSize = 13.sp)
            }
        }
    )
}

/**
 * Section card for the Dictate screen (android redesign spec): 12 dp radius,
 * uppercase 11 sp section header, optional trailing header control (links),
 * optional dimming for content gated behind setup.
 */
@Composable
private fun DictateCard(
    title: String,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (dimmed) 0.5f else 1f)
            .border(0.8.dp, colors.borderSubtle, shape),
        shape = shape,
        color = colors.surface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title.uppercase(),
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.65.sp,
                    modifier = Modifier.weight(1f)
                )
                trailing?.invoke()
            }
            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
            content()
        }
    }
}

/** One settings row: 14 sp medium title, 12 sp muted helper, trailing control. */
@Composable
private fun DictateRow(
    title: String,
    helper: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            if (helper != null) {
                Text(
                    text = helper,
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    style = TextStyle(lineBreak = LineBreak.Paragraph)
                )
            }
        }
        trailing?.invoke()
    }
}

/**
 * Dismissible explanation box for the floating button: the real pill preview
 * (tile > pill with cross and check, same colors as the overlay), a caption,
 * and a close control at its top right.
 */
@Composable
private fun FloatingButtonHintBox(
    onDismiss: () -> Unit,
    onPreviewTap: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val stageShape = RoundedCornerShape(8.dp)
    val previewBars = remember {
        listOf(0.28f, 0.56f, 0.80f, 0.62f, 0.88f, 0.64f, 0.42f, 0.74f, 0.50f, 0.34f)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(stageShape)
            .background(if (colors.isDark) colors.canvas else colors.surfaceTertiary)
            .border(1.dp, colors.borderSubtle, stageShape)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPreviewTap)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val tileShape = RoundedCornerShape(12.dp)
                val previewBtnBg = if (colors.isDark) Color(0xFF06070A) else Color(0xFFFFFFFF)
                val previewBtnBorder = if (colors.isDark) Color(0xFF343742) else Color(0xFFCED4E0)
                Surface(
                    modifier = Modifier
                        .size(44.dp)
                        .border(1.dp, previewBtnBorder, tileShape),
                    shape = tileShape,
                    color = previewBtnBg
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        EqhoBrandMark(modifier = Modifier.size(24.dp), contentDescription = null)
                    }
                }

                val arrowColor = colors.textSubtle
                Canvas(
                    modifier = Modifier
                        .width(16.dp)
                        .height(10.dp)
                ) {
                    val cy = size.height / 2f
                    drawLine(
                        color = arrowColor,
                        start = Offset(0f, cy),
                        end = Offset(size.width - 3.dp.toPx(), cy),
                        strokeWidth = 1.3.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 4f), 0f),
                        cap = StrokeCap.Round
                    )
                    val tipX = size.width - 1.dp.toPx()
                    drawLine(
                        color = arrowColor,
                        start = Offset(tipX - 3.5.dp.toPx(), cy - 3.dp.toPx()),
                        end = Offset(tipX, cy),
                        strokeWidth = 1.3.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = arrowColor,
                        start = Offset(tipX - 3.5.dp.toPx(), cy + 3.dp.toPx()),
                        end = Offset(tipX, cy),
                        strokeWidth = 1.3.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }

                DesktopIridescentWavePill(
                    bars = previewBars,
                    isDark = colors.isDark,
                    level = 0.55f,
                    pillWidth = 92.dp,
                    pillHeight = 46.dp
                )

                PillSideActionCircle(
                    background = previewBtnBg,
                    borderColor = previewBtnBorder,
                    visualSize = 36.dp,
                    touchSize = 38.dp,
                    onClick = {}
                ) {
                    EqhoCancelIcon(
                        tint = if (colors.isDark) Color(0xFFD0D5E0) else Color(0xFF4B4F58),
                        modifier = Modifier.size(12.dp)
                    )
                }

                PillSideActionCircle(
                    background = previewBtnBg,
                    borderColor = previewBtnBorder,
                    visualSize = 36.dp,
                    touchSize = 38.dp,
                    onClick = {}
                ) {
                    EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                }
            }
            Text(
                text = "Tap the button to dictate. The check inserts the text, the cross cancels.",
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
                style = TextStyle(lineBreak = LineBreak.Paragraph),
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            EqhoCancelIcon(
                tint = colors.textMuted,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}
