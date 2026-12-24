package xyz.damt.eqho.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import xyz.damt.eqho.data.DictationAmount
import xyz.damt.eqho.data.DictationStats
import xyz.damt.eqho.data.EqhoHistoryRepository
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.entitlement.WeeklyQuotaSnapshot
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.overlay.EqhoOverlayService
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
    dictationStats: DictationStats = DictationStats(),
    historyRepository: EqhoHistoryRepository,
    deviceRamMb: Long = EqhoVerifiedCatalog.MULTILINGUAL_MIN_RAM_MB,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
    recommendedModelKey: String,
    downloadStates: Map<String, ModelDownloadProgress>,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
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

    val selectedLanguage = remember(settings.selectedLanguageCode, languages) {
        languages.firstOrNull {
            it.code.equals(settings.selectedLanguageCode, ignoreCase = true)
        }
    }
    val selectedLanguageName = selectedLanguage?.name ?: settings.selectedLanguageCode.uppercase(Locale.ROOT)
    val suitabilityWarning = remember(selectedLanguage, activeModel, models) {
        evaluateModelLanguageSuitability(selectedLanguage, activeModel, models.map { it.key })
    }

    val quality = remember(settings.selectedLanguageCode, activeModel, setup.installed, models) {
        activeModel?.takeIf { setup.installed }?.let { model ->
            qualityOptionsForLanguage(settings.selectedLanguageCode, 0L, models.map { it.key })
                .firstOrNull { it.modelKey.equals(model.key, ignoreCase = true) }?.quality
                ?: DictationQuality.STANDARD
        }
    }
    val setupIncomplete = !readiness.hasMicPermission || !setup.installed
    val finishedSteps = buildSet {
        if (readiness.hasMicPermission) add(SetupStep.MICROPHONE)
        if (setup.installed) add(SetupStep.MODEL)
        if (readiness.canDrawOverlays) add(SetupStep.FLOATING_BUTTON)
        if (readiness.isAccessibilityEnabled) add(SetupStep.AUTO_INSERT)
    }

    val lastEntry = rememberLastDictation(settings.showLastDictation, historyRepository, dictationStats)

    BindInAppScratchpad(
        token = scratchpadBridgeToken,
        valueState = scratchpadState,
        isFocused = scratchpadFocused,
        enabled = !setupIncomplete
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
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

        // 2. USAGE (from the first dictation on; it opens "Your numbers")
        if (dictationStats.allTime != DictationAmount()) {
            UsageCard(
                style = settings.usageCardStyle,
                stats = dictationStats,
                onClick = {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    onNavigateToTab(DashboardTab.NUMBERS)
                }
            )
        }

        // 3. LANGUAGE AND MODEL (one card; both are chosen on the Language tab)
        SpeechCard(
            language = selectedLanguageName,
            isEnglish = settings.selectedLanguageCode.equals("en", ignoreCase = true),
            quality = quality,
            downloadPercent = setup.percent.takeIf { !setup.installed },
            warning = suitabilityWarning?.body,
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onNavigateToTab(DashboardTab.MODELS)
            }
        )

        // 4. SCRATCHPAD (one line until it is used; read-only until setup is done), with the last dictation below
        Scratchpad(
            value = scratchpadState.value,
            onValueChange = { scratchpadState.value = it },
            enabled = !setupIncomplete,
            focused = scratchpadFocused,
            onFocusChanged = { focused ->
                scratchpadFocused = focused
                if (!focused) InAppScratchpadBridge.unregister(scratchpadBridgeToken)
            },
            copied = copiedFeedback,
            onCopy = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Eqho Scratchpad", scratchpadState.value.text))
                copiedFeedback = true
            },
            onClear = {
                scratchpadState.value = TextFieldValue("")
                InAppScratchpadBridge.unregister(scratchpadBridgeToken)
                focusManager.clearFocus()
            },
            last = lastEntry,
            onOpenHistory = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onNavigateToTab(DashboardTab.HISTORY)
            }
        )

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
                FreeVersionAllowance(
                    quota = weeklyQuota,
                    onUnlock = onOpenUpgrade
                )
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
                EqhoGlobeIcon(tint = if (autoSelected) colors.text else colors.textMuted, size = 16.dp)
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
            // Only the check of the chosen row is blue.
            val iconTint = when {
                !item.isEnabled -> colors.textSubtle
                item.isActive -> colors.text
                else -> colors.textMuted
            }
            val titleColor = if (item.isEnabled) colors.text else colors.textSubtle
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
                color = colors.textMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            EqhoChevronIcon(
                tint = colors.textMuted,
                direction = ChevronDirection.RIGHT,
                size = 13.dp
            )
        }
    }
}

/**
 * A place to try dictation. One slim line while it is empty; it grows with the text up to
 * [SCRATCHPAD_LINES] lines and scrolls from there. Clear and Copy come with the text.
 * Below it is the last dictation, hidden while the keyboard is open for this field.
 */
@Composable
private fun Scratchpad(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    enabled: Boolean,
    focused: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    copied: Boolean,
    onCopy: () -> Unit,
    onClear: () -> Unit,
    last: HistoryEntry?,
    onOpenHistory: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(12.dp)
    val field = remember { FocusRequester() }
    val textStyle = EqhoTextStyles.Base.copy(color = colors.text, fontSize = 14.sp, lineHeight = 20.sp)
    val maxHeight = with(LocalDensity.current) { (20.sp * SCRATCHPAD_LINES).toDp() }
    // Clear and Copy stay above the keyboard, also while the text grows.
    val inView = remember { BringIntoViewRequester() }
    var height by remember { mutableIntStateOf(0) }
    val keyboardHeight = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(focused, height, keyboardHeight) { if (focused) inView.bringIntoView() }
    Surface(
        modifier = Modifier
            .bringIntoViewRequester(inView)
            .onSizeChanged { height = it.height }
            .fillMaxWidth()
            .border(0.8.dp, if (focused) colors.accentLine else colors.borderSubtle, shape),
        shape = shape,
        color = colors.surface
    ) {
        Column(modifier = Modifier.animateContentSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .alpha(if (enabled) 1f else 0.5f)
                    .pointerInput(enabled) { if (enabled) detectTapGestures { field.requestFocus() } }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EqhoMicIcon(tint = colors.textMuted, size = 20.dp, modifier = Modifier.size(20.dp))
                Box(modifier = Modifier.weight(1f)) {
                    val hint = when {
                        !enabled -> "Available after setup."
                        focused -> "Speak or type"
                        else -> "Try dictation here"
                    }
                    if (value.text.isEmpty()) {
                        Text(
                            text = hint,
                            color = if (focused) colors.textSubtle else colors.textMuted,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            modifier = Modifier.clearAndSetSemantics {}
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        enabled = enabled,
                        textStyle = textStyle,
                        cursorBrush = SolidColor(colors.accentLine),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = maxHeight)
                            .focusRequester(field)
                            .onFocusChanged { onFocusChanged(it.isFocused) }
                            .semantics { if (value.text.isEmpty()) contentDescription = hint }
                    )
                }
            }
            if (value.text.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HeaderLink(text = "Clear", color = colors.textMuted, onClick = onClear)
                    EqhoSecondaryButton(
                        text = if (copied) "Copied" else "Copy",
                        compact = true,
                        onClick = onCopy,
                        leadingIcon = {
                            if (copied) {
                                EqhoCheckIcon(tint = colors.accentLine, size = 13.dp)
                            } else {
                                EqhoCopyIcon(tint = colors.textMuted, size = 13.dp)
                            }
                        }
                    )
                }
            } else if (last != null && (!focused || keyboardHeight == 0)) {
                HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle, modifier = Modifier.padding(horizontal = 14.dp))
                LastDictationRow(entry = last, onOpenHistory = onOpenHistory)
            }
        }
    }
}

private const val SCRATCHPAD_LINES = 4

/** Second line of [SpeechCard]: what the model is good at, or what still has to happen. */
internal fun speechCardLine(quality: String?, description: String, downloadPercent: Int?, warning: String?): String = when {
    downloadPercent != null -> "Downloading, $downloadPercent%"
    quality == null -> "Choose a model"
    warning != null -> warning
    else -> "$quality · $description"
}

/** Language and model in one card, in the look of the model cards on the Language tab, where it leads. */
@Composable
private fun SpeechCard(
    language: String,
    isEnglish: Boolean,
    quality: DictationQuality?,
    downloadPercent: Int?,
    warning: String?,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(12.dp)
    val high = quality == DictationQuality.HIGH
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(0.8.dp, colors.borderSubtle, shape)
            .clickable(onClickLabel = "Change language or model", role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EqhoIconTile(glyph = if (high) PhosphorGlyph.DIAMOND else PhosphorGlyph.FEATHER, tint = colors.text)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(language, color = colors.text, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = speechCardLine(
                    quality = quality?.let(::qualityLabel),
                    description = stringResource(qualityDescription(high, isEnglish)),
                    downloadPercent = downloadPercent,
                    warning = warning
                ),
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                style = EqhoTextStyles.TabularParagraph
            )
        }
        EqhoChevronIcon(tint = colors.textMuted, size = 14.dp, direction = ChevronDirection.RIGHT)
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
internal fun ValueChip(text: String, maxWidth: Dp? = 180.dp) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .then(if (maxWidth != null) Modifier.widthIn(max = maxWidth) else Modifier)
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(colors.surfaceTertiary)
            .border(0.8.dp, colors.borderSubtle, shape)
            .padding(start = 10.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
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
