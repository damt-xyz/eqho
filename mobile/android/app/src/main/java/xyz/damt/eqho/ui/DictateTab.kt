package xyz.damt.eqho.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import xyz.damt.eqho.data.DictationTriggerMode
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.entitlement.BillingOfferState
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.ime.supportsLiveClauseStreaming
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.overlay.DesktopIridescentWavePill
import xyz.damt.eqho.overlay.EqhoOverlayService
import xyz.damt.eqho.overlay.PillSideActionCircle
import xyz.damt.eqho.theme.EqhoSegmentedControl
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.status.SetupChecklistCard
import xyz.damt.eqho.ui.status.SetupStep
import xyz.damt.eqho.ui.status.setupReminder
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
    onToggleFavoriteLanguage: (String) -> Unit = {},
    onDownloadModel: (MobileModelInfo) -> Unit,
    onNavigateToTab: (DashboardTab) -> Unit,
    onOpenUpgrade: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {}
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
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

    val scratchpadState = rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(""))
    }
    val scratchpadBridgeToken = remember { Any() }
    var scratchpadFocused by remember { mutableStateOf(false) }
    var copiedFeedback by remember { mutableStateOf(false) }
    var showLanguageMenu by remember { mutableStateOf(false) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1500)
            copiedFeedback = false
        }
    }

    val choices = remember(settings.selectedLanguageCode, settings.activeModelKey, recommendedModelKey, deviceRamMb, models) {
        downloadChoices(settings.selectedLanguageCode, settings.activeModelKey.ifBlank { recommendedModelKey }, deviceRamMb, models)
    }
    val activeModel = choices.selected
    val setup = choices.setupDownload(downloadStates)

    val soldGb = remember(deviceRamMb) { soldMemoryGb(deviceRamMb) }
    val phone = remember(deviceRamMb) { readPhoneProfile(deviceRamMb) }
    val availableKeys = remember(models) { models.map { it.key } }
    val ramNeedMbByKey = remember(models) { models.associate { it.key to it.ramRequirementMb } }
    val curatedLanguages = remember(languages) { curateUltraCleanLanguages(languages) }
    val installedKeys = remember(downloadStates) {
        downloadStates.filterValues { it.status == ModelDownloadStatus.INSTALLED }.keys
    }
    val effectiveActiveKey = settings.activeModelKey.ifBlank { recommendedModelKey }
    val languageRows = remember(curatedLanguages, availableKeys, ramNeedMbByKey, soldGb) {
        buildLanguageRows(curatedLanguages, availableKeys, ramNeedMbByKey, soldGb)
    }
    val qualityOptions = remember(settings.selectedLanguageCode, availableKeys) {
        qualityOptionsForLanguage(settings.selectedLanguageCode, 0L, availableKeys)
    }
    val qualityDropdownItems = remember(
        qualityOptions,
        installedKeys,
        effectiveActiveKey,
        downloadStates,
        ramNeedMbByKey,
        phone
    ) {
        qualityOptions.map { option ->
            val needMb = ramNeedMbByKey[option.modelKey] ?: 0L
            val blocked = modelBlockedReason(option.modelKey, needMb, phone)
            val isInstalled = option.modelKey in installedKeys
            val isActive = blocked == null && isInstalled &&
                option.modelKey.equals(effectiveActiveKey, ignoreCase = true)
            QualityDropdownItem(
                modelKey = option.modelKey,
                quality = option.quality,
                title = qualityLabel(option.quality),
                subtitle = qualityDropdownSubtitle(
                    sizeMb = option.sizeMb,
                    isInstalled = isInstalled,
                    isActive = isActive,
                    downloadProgress = downloadStates[option.modelKey],
                    blockedError = blocked,
                    ramNeedGb = soldGbForRequirementMb(needMb)
                ),
                isActive = isActive,
                isEnabled = blocked == null
            )
        }
    }

    val selectedLanguage = remember(settings.selectedLanguageCode, languages) {
        languages.firstOrNull {
            it.code.equals(settings.selectedLanguageCode, ignoreCase = true)
        }
    }
    val selectedLanguageName = selectedLanguage?.name ?: settings.selectedLanguageCode.uppercase(Locale.ROOT)
    val suitabilityWarning = remember(selectedLanguage, activeModel, models) {
        evaluateModelLanguageSuitability(selectedLanguage, activeModel, models.map { it.key })
    }

    val floatingToggleChecked = isOverlayRunning ||
        (settings.floatingPillEnabled && readiness.canDrawOverlays && readiness.isAccessibilityEnabled)
    var showPillHint by remember { mutableStateOf(!settings.dictatePillHintDismissed) }
    val setupIncomplete = !readiness.hasMicPermission || !setup.installed
    val finishedSteps = buildSet {
        if (readiness.hasMicPermission) add(SetupStep.MICROPHONE)
        if (setup.installed) add(SetupStep.MODEL)
        if (readiness.canDrawOverlays) add(SetupStep.FLOATING_BUTTON)
        if (readiness.isAccessibilityEnabled) add(SetupStep.AUTO_INSERT)
    }

    BindInAppScratchpad(
        token = scratchpadBridgeToken,
        valueState = scratchpadState,
        isFocused = scratchpadFocused,
        enabled = !setupIncomplete
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. FINISH SETUP (gone once every step is done, or closed when only recommended ones are left)
        setupReminder(finishedSteps, settings.setupReminderClosed)?.let { reminder ->
            SetupChecklistCard(
                reminder = reminder,
                finished = finishedSteps,
                downloadingPercent = setup.percent,
                modelSizeMb = setup.sizeMb,
                minimumGb = setup.minimumGb,
                onAllowMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                onDownloadModel = { activeModel?.let(onDownloadModel) },
                onChooseAnotherModel = { onNavigateToTab(DashboardTab.MODELS) },
                onEnableFloatingButton = {
                    onUpdateSettings { it.copy(floatingPillEnabled = true) }
                    openOverlayPermissionSettings(context)
                },
                onEnableAutoInsert = { showAccessibilityDisclosure = true },
                onClose = { onUpdateSettings { it.copy(setupReminderClosed = true) } }
            )
        }

        // 2. SCRATCHPAD (dimmed and read-only until setup is done)
        DictateCard(
            title = "Scratchpad",
            dimmed = setupIncomplete,
            trailing = {
                HeaderLink(
                    text = "Clear",
                    color = colors.accentLine,
                    onClick = {
                        scratchpadState.value = TextFieldValue("")
                        InAppScratchpadBridge.unregister(scratchpadBridgeToken)
                        focusManager.clearFocus()
                    }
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
                    if (scratchpadState.value.text.isEmpty()) {
                        Text(
                            text = if (setupIncomplete) "Available after setup." else "Tap to test dictation…",
                            color = colors.textSubtle,
                            fontSize = 14.sp
                        )
                    }
                    BasicTextField(
                        value = scratchpadState.value,
                        onValueChange = { scratchpadState.value = it },
                        enabled = !setupIncomplete,
                        textStyle = EqhoTextStyles.Base.copy(
                            color = colors.text,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        ),
                        cursorBrush = SolidColor(colors.accentLine),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 78.dp)
                            .onFocusChanged { focusState ->
                                val focused = focusState.isFocused
                                scratchpadFocused = focused
                                if (!focused) {
                                    InAppScratchpadBridge.unregister(scratchpadBridgeToken)
                                }
                            }
                    )
                }
                if (scratchpadState.value.text.isNotEmpty()) {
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
                                clipboard?.setPrimaryClip(
                                    ClipData.newPlainText("Eqho Scratchpad", scratchpadState.value.text)
                                )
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

        // 3. SPEECH (no section header; compact value chips at the right)
        DictateCard(title = null) {
            Column(modifier = Modifier.fillMaxWidth()) {
                DictateRow(
                    title = "Language",
                    onClick = {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        showLanguageMenu = true
                    },
                    trailing = {
                        Box {
                            ValueChip(text = selectedLanguageName)
                            LanguageDropdownMenu(
                                expanded = showLanguageMenu,
                                rows = languageRows,
                                selectedCode = settings.selectedLanguageCode,
                                favoriteLanguageCodes = settings.favoriteLanguageCodes,
                                onSelectLanguage = { code ->
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    onSelectLanguage(code)
                                    showLanguageMenu = false
                                },
                                onToggleFavorite = onToggleFavoriteLanguage,
                                onDismiss = { showLanguageMenu = false },
                                maxHeight = 340.dp
                            )
                        }
                    }
                )
                HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                DictateRow(
                    title = "Quality",
                    helper = suitabilityWarning?.body,
                    onClick = {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        showQualityMenu = true
                    },
                    trailing = {
                        Box {
                            ValueChip(
                                text = if (setup.installed && activeModel != null) {
                                    qualityForModel(activeModel.key)
                                } else {
                                    "Choose quality"
                                },
                                maxWidth = null
                            )
                            QualityDropdownMenu(
                                expanded = showQualityMenu,
                                items = qualityDropdownItems,
                                onSelectItem = { item ->
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    val isInstalled = item.modelKey in installedKeys
                                    if (isInstalled) {
                                        onUpdateSettings { s ->
                                            val cardId = DownloadedCard(
                                                s.selectedLanguageCode,
                                                item.quality,
                                                item.modelKey
                                            ).id
                                            s.copy(
                                                activeModelKey = item.modelKey,
                                                dictationQuality = item.quality.token,
                                                downloadedCards = s.downloadedCards + cardId
                                            )
                                        }
                                    } else {
                                        val status = downloadStates[item.modelKey]?.status
                                        val isBusy = status == ModelDownloadStatus.QUEUED ||
                                            status == ModelDownloadStatus.DOWNLOADING
                                        onUpdateSettings { s ->
                                            s.copy(dictationQuality = item.quality.token)
                                        }
                                        if (!isBusy) {
                                            models.firstOrNull {
                                                it.key.equals(item.modelKey, ignoreCase = true)
                                            }?.let(onDownloadModel)
                                        }
                                    }
                                    showQualityMenu = false
                                },
                                onManageDownloads = {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    showQualityMenu = false
                                    onNavigateToTab(DashboardTab.MODELS)
                                },
                                onDismiss = { showQualityMenu = false }
                            )
                        }
                    }
                )
                HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                DictateRow(
                    title = "Live streaming",
                    helper = when {
                        settings.streamingClausesEnabled &&
                            activeModel != null &&
                            !supportsLiveClauseStreaming(activeModel.key) ->
                            "Uses full recording on stop for multilingual speech"
                        settings.streamingClausesEnabled -> "Words appear as you speak"
                        else -> "Insert full text after tapping the check"
                    },
                    trailing = {
                        EqhoSwitchControl(
                            checked = settings.streamingClausesEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(streamingClausesEnabled = enabled) }
                            }
                        )
                    }
                )
            }
        }

        // 4. FLOATING BUTTON
        // While the explanation box is open the header is hidden (it would repeat
        // the first row's title); once dismissed, the header row holds "How it works".
        DictateCard(
            title = if (showPillHint) null else "Floating button",
            trailing = if (!showPillHint) {
                {
                    HeaderLink(
                        text = "How it works",
                        color = colors.accentLine,
                        fontWeight = FontWeight.SemiBold,
                        onClick = {
                            showPillHint = true
                            onUpdateSettings { it.copy(dictatePillHintDismissed = false) }
                        }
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
                                            onUpdateSettings { it.copy(floatingPillEnabled = true) }
                                            showAccessibilityDisclosure = true
                                        }
                                        else -> {
                                            onUpdateSettings { it.copy(floatingPillEnabled = true) }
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
                    helper = "Tap, or hold to talk",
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
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EqhoTimerIcon(
                                tint = colors.accentLine,
                                modifier = Modifier.clearAndSetSemantics {},
                                size = 16.dp
                            )
                            Text(
                                text = "Free version",
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        FreeVersionUnlockButton(
                            text = unlockButtonLabel(offerState),
                            onClick = onOpenUpgrade
                        )
                    }
                    if (weeklyQuota.isLimitReached) {
                        val limit = weeklyQuota.limitMinutes
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(SpanStyle(color = colors.textMuted, fontWeight = FontWeight.Normal)) {
                                        append("You used ")
                                    }
                                    withStyle(SpanStyle(color = colors.accentLine, fontWeight = FontWeight.Bold)) {
                                        append(limit.toString())
                                    }
                                    withStyle(SpanStyle(color = colors.text, fontWeight = FontWeight.Bold)) {
                                        append(" free minutes")
                                    }
                                    withStyle(SpanStyle(color = colors.textMuted, fontWeight = FontWeight.Normal)) {
                                        append(" this week.")
                                    }
                                },
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                style = EqhoTextStyles.TabularParagraph
                            )
                            Text(
                                text = weeklyQuota.formatResetLabel(System.currentTimeMillis()),
                                color = colors.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    } else {
                        Text(
                            text = freeAllowanceUsageText(
                                usedMinutes = weeklyQuota.usedMinutesShown(),
                                limitMinutes = weeklyQuota.limitMinutes,
                                unitLabel = "min",
                                suffix = "this week",
                                accentColor = colors.accentLine,
                                boldTextColor = colors.text,
                                mutedColor = colors.textMuted
                            ),
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            style = EqhoTextStyles.TabularParagraph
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
}

internal data class QualityDropdownItem(
    val modelKey: String,
    val quality: DictationQuality,
    val title: String,
    val subtitle: String,
    val isActive: Boolean,
    val isEnabled: Boolean
)

internal fun qualityDropdownSubtitle(
    sizeMb: Int,
    isInstalled: Boolean,
    isActive: Boolean,
    downloadProgress: ModelDownloadProgress?,
    blockedError: CardError?,
    ramNeedGb: Int
): String = when {
    blockedError == CardError.RAM -> "Needs $ramNeedGb GB RAM"
    blockedError == CardError.SLOW -> "Too slow for this phone"
    isInstalled && isActive -> "In use · $sizeMb MB"
    isInstalled -> "Downloaded · $sizeMb MB"
    downloadProgress?.status == ModelDownloadStatus.QUEUED -> "Downloading…"
    downloadProgress?.status == ModelDownloadStatus.DOWNLOADING ->
        "Downloading ${downloadProgress.progressPercent}%"
    else -> "Download · $sizeMb MB"
}

@Composable
internal fun LanguageDropdownMenu(
    expanded: Boolean,
    rows: List<LanguageRow>,
    selectedCode: String,
    favoriteLanguageCodes: Set<String>,
    onSelectLanguage: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onDismiss: () -> Unit,
    includeAutoDetect: Boolean = false,
    onSelectAutoDetect: (() -> Unit)? = null,
    maxHeight: Dp = 340.dp
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val normalizedFavorites = remember(favoriteLanguageCodes) {
        favoriteLanguageCodes.mapTo(HashSet()) { it.trim().lowercase(Locale.ROOT) }
    }
    val sortedRows = remember(rows, favoriteLanguageCodes) {
        sortWithFavoritesFirst(rows, favoriteLanguageCodes) { it.code }
    }
    val pinnedCount = remember(sortedRows, normalizedFavorites) {
        sortedRows.count { it.code.trim().lowercase(Locale.ROOT) in normalizedFavorites }
    }
    val hasDividerAfterPinned = pinnedCount in 1 until sortedRows.size

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        border = BorderStroke(0.8.dp, colors.border),
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier
            .widthIn(min = 240.dp, max = 300.dp)
            .heightIn(max = maxHeight)
    ) {
        if (includeAutoDetect && onSelectAutoDetect != null) {
            val autoSelected = selectedCode.equals("auto", ignoreCase = true)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .background(if (autoSelected) colors.surfaceTertiary.copy(alpha = 0.6f) else Color.Transparent)
                    .clickable(role = Role.Button) {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onSelectAutoDetect()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EqhoGlobeIcon(tint = colors.accentLine, size = 16.dp)
                Text(
                    text = "Auto-detect",
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = if (autoSelected) FontWeight.SemiBold else FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                if (autoSelected) {
                    EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                }
            }
            HorizontalDivider(
                thickness = 0.8.dp,
                color = colors.borderSubtle,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }

        sortedRows.forEachIndexed { index, row ->
            val isSelected = row.code.equals(selectedCode, ignoreCase = true)
            val isFavorite = row.code.trim().lowercase(Locale.ROOT) in normalizedFavorites
            val nameColor = if (row.canRun) colors.text else colors.textSubtle
            val secondaryColor = if (row.canRun) colors.textMuted else colors.textSubtle
            val starCd = if (isFavorite) "Unpin ${row.ownName}" else "Pin ${row.ownName} to top"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .background(if (isSelected) colors.surfaceTertiary.copy(alpha = 0.6f) else Color.Transparent)
                    .clickable(enabled = row.canRun, role = Role.Button) {
                        onSelectLanguage(row.code)
                    }
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(
                        text = buildAnnotatedString {
                            append(row.ownName)
                            if (row.englishName != null) {
                                withStyle(
                                    SpanStyle(
                                        color = secondaryColor,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Normal
                                    )
                                ) {
                                    append("  ")
                                    append(row.englishName)
                                }
                            }
                        },
                        color = nameColor,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        style = EqhoTextStyles.Paragraph
                    )
                    if (!row.canRun) {
                        Text(
                            text = "Needs ${row.ramNeedGb}\u00A0GB RAM",
                            color = colors.textSubtle,
                            fontSize = 12.sp
                        )
                    }
                }
                if (isSelected) {
                    EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            onToggleFavorite(row.code)
                        }
                        .semantics { contentDescription = starCd },
                    contentAlignment = Alignment.Center
                ) {
                    EqhoStarIcon(
                        tint = if (isFavorite) colors.accentLine else colors.textSubtle,
                        size = 16.dp
                    )
                }
            }
            if (hasDividerAfterPinned && index == pinnedCount - 1) {
                HorizontalDivider(
                    thickness = 0.8.dp,
                    color = colors.borderSubtle,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
internal fun QualityDropdownMenu(
    expanded: Boolean,
    items: List<QualityDropdownItem>,
    onSelectItem: (QualityDropdownItem) -> Unit,
    onManageDownloads: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        border = BorderStroke(0.8.dp, colors.border),
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier
            .widthIn(min = 240.dp, max = 300.dp)
            .heightIn(max = 340.dp)
    ) {
        items.forEach { item ->
            val iconTint = if (!item.isEnabled) colors.textSubtle else colors.accentLine
            val titleColor = when {
                !item.isEnabled -> colors.textSubtle
                item.isActive -> colors.accentLine
                else -> colors.text
            }
            val subtitleColor = if (!item.isEnabled) colors.textSubtle else colors.textMuted
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .background(if (item.isActive) colors.surfaceTertiary.copy(alpha = 0.6f) else Color.Transparent)
                    .clickable(enabled = item.isEnabled, role = Role.Button) {
                        onSelectItem(item)
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (item.quality == DictationQuality.HIGH) {
                    EqhoDiamondIcon(tint = iconTint, size = 16.dp)
                } else {
                    EqhoFeatherIcon(tint = iconTint, size = 16.dp)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(
                        text = item.title,
                        color = titleColor,
                        fontSize = 14.sp,
                        fontWeight = if (item.isActive) FontWeight.SemiBold else FontWeight.Medium
                    )
                    Text(
                        text = item.subtitle,
                        color = subtitleColor,
                        fontSize = 12.sp,
                        style = EqhoTextStyles.Tabular
                    )
                }
                if (item.isActive) {
                    EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                }
            }
        }
        if (items.isNotEmpty()) {
            HorizontalDivider(
                thickness = 0.8.dp,
                color = colors.borderSubtle,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clickable(role = Role.Button, onClick = onManageDownloads)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Manage downloads…",
                color = colors.accentLine,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            EqhoChevronIcon(
                tint = colors.accentLine,
                direction = ChevronDirection.RIGHT,
                size = 13.dp
            )
        }
    }
}

/**
 * Section card for the Dictate screen (android redesign spec): 12 dp radius,
 * uppercase 11 sp section header, optional trailing header control (links),
 * optional dimming for content gated behind setup.
 */
@Composable
private fun DictateCard(
    title: String?,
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
            if (title != null) {
                // No vertical padding: a trailing link (48 dp touch target) sets the
                // row height; title-only headers stay 44 dp.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(start = 14.dp, end = 6.dp),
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
            }
            content()
        }
    }
}

/** One settings row: 14 sp medium title, 12 sp muted helper, trailing control. */
@Composable
private fun DictateRow(
    title: String,
    helper: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
            )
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
                    style = EqhoTextStyles.Paragraph
                )
            }
        }
        trailing?.invoke()
    }
}

/** How long the pill preview moves before it rests, so an open Dictate tab stays idle. */
private const val PILL_PREVIEW_PLAY_MS = 4_000L

/**
 * Dismissible explanation box for the floating button: the real pill preview
 * (tile > pill with cross and check, same colors as the overlay), a caption,
 * and a close control at its top right. It is a flat band inside the card: the
 * card's own outline and row dividers already frame it.
 */
@Composable
private fun FloatingButtonHintBox(
    onDismiss: () -> Unit,
    onPreviewTap: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val previewBars = remember {
        listOf(0.28f, 0.56f, 0.80f, 0.62f, 0.88f, 0.64f, 0.42f, 0.74f, 0.50f, 0.34f)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (colors.isDark) colors.canvas else colors.surfaceTertiary)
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
                    .clip(RoundedCornerShape(8.dp))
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
                    pillHeight = 46.dp,
                    restAfterMs = PILL_PREVIEW_PLAY_MS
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
                style = EqhoTextStyles.Paragraph,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onDismiss)
                .semantics {
                    contentDescription = "Close explanation"
                    role = Role.Button
                },
            contentAlignment = Alignment.Center
        ) {
            EqhoCancelIcon(
                tint = colors.textMuted,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

/** Small text link in a card header: 48 dp tall touch target, compact visual. */
@Composable
private fun HeaderLink(
    text: String,
    color: Color,
    onClick: () -> Unit,
    fontWeight: FontWeight = FontWeight.Normal
) {
    Text(
        text = text,
        color = color,
        fontSize = 12.sp,
        fontWeight = fontWeight,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .wrapContentHeight(Alignment.CenterVertically)
            .padding(horizontal = 8.dp)
    )
}

/**
 * Compact value chip (value + down chevron) at the right of a tappable row.
 * `maxWidth` caps the chip (language names can be long); pass null to let the
 * chip take the width its text needs (model names are never truncated).
 */
@Composable
private fun ValueChip(text: String, maxWidth: Dp? = 180.dp) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .then(if (maxWidth != null) Modifier.widthIn(max = maxWidth) else Modifier)
            .height(32.dp)
            .clip(shape)
            .background(colors.surfaceTertiary)
            .border(0.8.dp, colors.borderSubtle, shape)
            .padding(start = 10.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            color = colors.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        EqhoChevronIcon(
            tint = colors.textMuted,
            size = 13.dp,
            direction = ChevronDirection.DOWN
        )
    }
}
