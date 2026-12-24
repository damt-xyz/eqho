package xyz.damt.eqho.ime

import android.view.inputmethod.EditorInfo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.damt.eqho.data.DictationTriggerMode
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.theme.EqhoNoticeBanner
import xyz.damt.eqho.theme.EqhoSeverity
import xyz.damt.eqho.theme.EqhoStatusPill
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.friendlyModelNameForKey
import xyz.damt.eqho.ui.LanguageQualityTier
import xyz.damt.eqho.ui.filterLanguagesForPicker
import xyz.damt.eqho.ui.qualityTier
import java.util.Locale

@Composable
fun EqhoKeyboardUi(
    uiState: DictationUiState,
    settings: EqhoSettings,
    canUndo: Boolean,
    imeOptions: Int,
    availableLanguages: List<LanguageInfo>,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onCancelListening: () -> Unit,
    onUndo: () -> Unit,
    onSpace: () -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    onSwitchInputMethod: () -> Unit,
    onShowInputMethodPicker: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenUpgrade: () -> Unit = onOpenSettings,
    onSelectLanguage: (String) -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    val haptic = LocalHapticFeedback.current
    var showLanguageSheet by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Top Utility Strip
            TopUtilityStrip(
                selectedLanguageCode = settings.selectedLanguageCode,
                availableLanguages = availableLanguages,
                activeModelKey = settings.activeModelKey,
                onOpenLanguageSheet = { showLanguageSheet = true },
                onOpenSettings = onOpenSettings
            )

            // Inline Notice / Recovery / Setup strip (strictly accent-only per Semantic Color Law)
            NoticeSection(
                uiState = uiState,
                onDismissNotice = onDismissNotice,
                onOpenSettings = onOpenSettings,
                onOpenModels = onOpenModels,
                onOpenUpgrade = onOpenUpgrade
            )

            // Center Tactile Eqho Mic Pill
            CenterMicSection(
                uiState = uiState,
                triggerMode = settings.triggerMode,
                hapticsEnabled = settings.hapticsEnabled,
                haptic = haptic,
                onStartListening = onStartListening,
                onStopListening = onStopListening,
                onCancelListening = onCancelListening
            )

            // Bottom Utility Strip
            BottomUtilityStrip(
                canUndo = canUndo,
                imeOptions = imeOptions,
                hapticsEnabled = settings.hapticsEnabled,
                haptic = haptic,
                onUndo = onUndo,
                onSpace = onSpace,
                onBackspace = onBackspace,
                onEnter = onEnter,
                onSwitchInputMethod = onSwitchInputMethod,
                onShowInputMethodPicker = onShowInputMethodPicker
            )
        }

        // Inline searchable 99-language sheet
        AnimatedVisibility(
            visible = showLanguageSheet,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            LanguagePickerSheet(
                currentCode = settings.selectedLanguageCode,
                recentCodes = settings.recentLanguageCodes,
                allLanguages = availableLanguages,
                onSelectLanguage = { code ->
                    onSelectLanguage(code)
                    showLanguageSheet = false
                },
                onClose = { showLanguageSheet = false }
            )
        }
    }
}

@Composable
private fun TopUtilityStrip(
    selectedLanguageCode: String,
    availableLanguages: List<LanguageInfo>,
    activeModelKey: String,
    onOpenLanguageSheet: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val selectedLanguageName = remember(selectedLanguageCode, availableLanguages) {
        availableLanguages.firstOrNull { it.code.equals(selectedLanguageCode, ignoreCase = true) }?.name
            ?: selectedLanguageCode.uppercase()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Language Chip (bounded width + flex weight so chevron never clips!)
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 170.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(999.dp))
                    .clickable(onClick = onOpenLanguageSheet),
                color = colors.surfaceTertiary,
                shape = RoundedCornerShape(999.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${selectedLanguageCode.uppercase(Locale.ROOT)} · $selectedLanguageName",
                        color = colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        text = " ▾",
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Active Model badge
        EqhoStatusPill(
            severity = EqhoSeverity.INFO,
            label = friendlyModelNameForKey(activeModelKey)
        )

        Spacer(modifier = Modifier.width(8.dp))

        // Settings gear button (44dp mobile touch target)
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(onClick = onOpenSettings),
            contentAlignment = Alignment.Center
        ) {
            GearIcon(tint = colors.textMuted)
        }
    }
}

@Composable
private fun NoticeSection(
    uiState: DictationUiState,
    onDismissNotice: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenUpgrade: () -> Unit
) {
    val colors = LocalEqhoColors.current

    when (uiState) {
        is DictationUiState.RecoveryCopied -> {
            EqhoNoticeBanner(
                severity = EqhoSeverity.WARNING,
                title = "Saved & copied",
                body = "Could not insert directly. Transcript was copied to clipboard, tap Paste to insert.",
                action = {
                    TextButton(onClick = onDismissNotice) {
                        Text("Dismiss", color = colors.accentLine, fontSize = 12.sp)
                    }
                }
            )
        }
        is DictationUiState.NeedsSetup -> {
            val (title, body, buttonText, onClick) = when (uiState.reason) {
                SetupRequirement.MIC_PERMISSION -> Quadruple(
                    "Microphone permission required",
                    "Eqho needs microphone access to capture your speech offline.",
                    "Open Eqho to set up",
                    onOpenSettings
                )
                SetupRequirement.MODEL_MISSING -> Quadruple(
                    "Speech model required",
                    "No offline Whisper model is installed. Open Eqho to download your recommended model.",
                    "Open Models",
                    onOpenModels
                )
                SetupRequirement.WEEKLY_QUOTA_REACHED -> Quadruple(
                    "Weekly free limit reached (60 min)",
                    "Your 7-day free allowance is used up. Unlock unlimited offline dictation once, no subscription.",
                    "Unlock Unlimited",
                    onOpenUpgrade
                )
            }
            EqhoNoticeBanner(
                severity = EqhoSeverity.WARNING,
                title = title,
                body = body,
                action = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentFill,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(buttonText, fontSize = 12.sp)
                        }
                        if (uiState.reason == SetupRequirement.WEEKLY_QUOTA_REACHED) {
                            TextButton(onClick = onDismissNotice) {
                                Text("Dismiss", color = colors.textMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            )
        }
        is DictationUiState.Error -> {
            EqhoNoticeBanner(
                severity = EqhoSeverity.ERROR,
                title = "Dictation error",
                body = uiState.message,
                action = {
                    TextButton(onClick = onDismissNotice) {
                        Text("Dismiss", color = colors.textMuted, fontSize = 12.sp)
                    }
                }
            )
        }
        else -> Unit
    }
}

@Composable
private fun CenterMicSection(
    uiState: DictationUiState,
    triggerMode: DictationTriggerMode,
    hapticsEnabled: Boolean,
    haptic: HapticFeedback,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onCancelListening: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val isListening = uiState is DictationUiState.Listening
    val isTranscribing = uiState is DictationUiState.Transcribing
    val isLoadingModel = uiState is DictationUiState.LoadingModel

    val statusText = when (uiState) {
        is DictationUiState.Listening -> {
            if (uiState.isModelWarming) {
                "Listening · warming…"
            } else {
                val totalSeconds = uiState.elapsedMs / 1000
                val mins = totalSeconds / 60
                val secs = totalSeconds % 60
                String.format(java.util.Locale.US, "Listening… %d:%02d", mins, secs)
            }
        }
        is DictationUiState.Transcribing -> "Transcribing…"
        is DictationUiState.LoadingModel -> "Loading ${uiState.modelKey}…"
        else -> if (triggerMode == DictationTriggerMode.HOLD) "Hold to speak" else "Tap to speak"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = statusText,
            color = if (isListening) colors.accentLine else colors.textMuted,
            fontSize = 12.sp,
            fontWeight = if (isListening) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        if (uiState is DictationUiState.Listening && uiState.livePreviewText.isNotBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .padding(bottom = 8.dp)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(10.dp)),
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceTertiary
            ) {
                Text(
                    text = DictationSessionController.formatTrailingLivePreview(uiState.livePreviewText),
                    color = colors.text,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            // Cancel button while listening
            if (isListening) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceTertiary)
                        .border(1.dp, colors.borderSubtle, CircleShape)
                        .clickable {
                            if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCancelListening()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    CloseIcon(tint = colors.textMuted)
                }
                Spacer(modifier = Modifier.width(12.dp))
            }

            // Tactile Mic Pill (54.dp height, full rounded capsule)
            val latestHapticsEnabled by rememberUpdatedState(hapticsEnabled)
            val latestStartListening by rememberUpdatedState(onStartListening)
            val latestStopListening by rememberUpdatedState(onStopListening)

            val pillModifier = if (triggerMode == DictationTriggerMode.HOLD) {
                Modifier
                    .height(54.dp)
                    .width(if (isListening) 220.dp else 180.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(if (isListening) colors.accentFill else colors.surfaceTertiary)
                    .border(
                        width = if (isListening) 1.5.dp else 1.dp,
                        color = if (isListening) colors.accentLine else colors.borderSubtle,
                        shape = RoundedCornerShape(27.dp)
                    )
                    .pointerInput(triggerMode, isTranscribing, isLoadingModel) {
                        if (!isTranscribing && !isLoadingModel) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                if (latestHapticsEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                                latestStartListening()
                                waitForUpOrCancellation()
                                if (latestHapticsEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                latestStopListening()
                            }
                        }
                    }
            } else {
                Modifier
                    .height(54.dp)
                    .width(if (isListening) 220.dp else 180.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(if (isListening) colors.accentFill else colors.surfaceTertiary)
                    .border(
                        width = if (isListening) 1.5.dp else 1.dp,
                        color = if (isListening) colors.accentLine else colors.borderSubtle,
                        shape = RoundedCornerShape(27.dp)
                    )
                    .clickable {
                        if (!isTranscribing && !isLoadingModel) {
                            if (hapticsEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            if (isListening) onStopListening() else onStartListening()
                        }
                    }
            }

            Box(
                modifier = pillModifier,
                contentAlignment = Alignment.Center
            ) {
                if (uiState is DictationUiState.Listening) {
                    // Live 24-bar voice-reactive waveform (high-contrast white on accentFill in both dark & light themes)
                    WaveformBars(
                        bars = uiState.waveformBars,
                        barColor = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier
                            .width(180.dp)
                            .height(26.dp)
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        MicIcon(tint = if (isListening) Color.White else colors.text)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isTranscribing) "Processing…" else "Dictate",
                            color = if (isListening) Color.White else colors.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WaveformBars(
    bars: List<Float>,
    barColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val count = bars.size.coerceAtLeast(1)
        val barWidthPx = 3.dp.toPx()
        val spacingPx = 2.5.dp.toPx()
        val totalWidth = count * barWidthPx + (count - 1) * spacingPx
        val startX = (size.width - totalWidth) / 2f
        val centerY = size.height / 2f

        for (i in 0 until count) {
            val level = bars.getOrElse(i) { 0.05f }.coerceIn(0.08f, 1.0f)
            val barHeightPx = (size.height * level).coerceAtLeast(3.dp.toPx())
            val x = startX + i * (barWidthPx + spacingPx)
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, centerY - barHeightPx / 2f),
                size = Size(barWidthPx, barHeightPx),
                cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
            )
        }
    }
}

@Composable
private fun BottomUtilityStrip(
    canUndo: Boolean,
    imeOptions: Int,
    hapticsEnabled: Boolean,
    haptic: HapticFeedback,
    onUndo: () -> Unit,
    onSpace: () -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    onSwitchInputMethod: () -> Unit,
    onShowInputMethodPicker: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val coroutineScope = rememberCoroutineScope()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Globe / Switch Keyboard key
        KeyButton(
            modifier = Modifier.width(44.dp),
            onClick = {
                if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSwitchInputMethod()
            },
            onLongClick = {
                if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onShowInputMethodPicker()
            }
        ) {
            GlobeIcon(tint = colors.text)
        }

        // Undo key
        KeyButton(
            modifier = Modifier.width(44.dp),
            enabled = canUndo,
            onClick = {
                if (canUndo) {
                    if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUndo()
                }
            }
        ) {
            UndoIcon(tint = if (canUndo) colors.text else colors.textSubtle)
        }

        // Space bar (weight = 1f)
        KeyButton(
            modifier = Modifier.weight(1f),
            onClick = {
                if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSpace()
            }
        ) {
            Text(
                text = "Space",
                color = colors.textMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }

        // Backspace key with hold-to-repeat
        Box(
            modifier = Modifier
                .width(48.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceTertiary)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                .pointerInput(hapticsEnabled) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onBackspace()

                        val repeatJob = coroutineScope.launch {
                            delay(400) // Initial delay before repeat
                            while (isActive) {
                                onBackspace()
                                delay(55) // Hold-to-repeat every 55ms
                            }
                        }
                        waitForUpOrCancellation()
                        repeatJob.cancel()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            BackspaceIcon(tint = colors.text)
        }

        // Enter / Action key adapting to EditorInfo.imeOptions
        val actionLabel = resolveActionLabel(imeOptions)
        KeyButton(
            modifier = Modifier.width(56.dp),
            backgroundColor = colors.accentFill,
            borderColor = colors.accentLine,
            onClick = {
                if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onEnter()
            }
        ) {
            if (actionLabel == "↵") {
                EnterArrowIcon(tint = Color.White)
            } else {
                Text(
                    text = actionLabel,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private fun resolveActionLabel(imeOptions: Int): String {
    val action = imeOptions and EditorInfo.IME_MASK_ACTION
    val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
    if (noEnterAction) return "↵"

    return when (action) {
        EditorInfo.IME_ACTION_GO -> "Go"
        EditorInfo.IME_ACTION_SEARCH -> "Search"
        EditorInfo.IME_ACTION_SEND -> "Send"
        EditorInfo.IME_ACTION_NEXT -> "Next"
        EditorInfo.IME_ACTION_DONE -> "Done"
        else -> "↵"
    }
}

@Composable
private fun KeyButton(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    backgroundColor: Color? = null,
    borderColor: Color? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val colors = LocalEqhoColors.current
    val scope = rememberCoroutineScope()
    val latestOnClick by rememberUpdatedState(onClick)
    val latestOnLongClick by rememberUpdatedState(onLongClick)
    val bg = backgroundColor ?: colors.surfaceTertiary
    val border = borderColor ?: colors.borderSubtle

    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) bg else colors.surfaceTertiary.copy(alpha = 0.5f))
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .pointerInput(enabled, onLongClick != null) {
                if (enabled) {
                    if (latestOnLongClick != null) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            var isLong = false
                            val job = scope.launch {
                                delay(400)
                                isLong = true
                                latestOnLongClick?.invoke()
                            }
                            waitForUpOrCancellation()
                            job.cancel()
                            if (!isLong) {
                                latestOnClick()
                            }
                        }
                    } else {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            waitForUpOrCancellation()
                            latestOnClick()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun LanguagePickerSheet(
    currentCode: String,
    recentCodes: List<String>,
    allLanguages: List<LanguageInfo>,
    onSelectLanguage: (String) -> Unit,
    onClose: () -> Unit
) {
    val colors = LocalEqhoColors.current
    var searchQuery by remember { mutableStateOf("") }

    val filtered = remember(searchQuery, allLanguages) {
        filterLanguagesForPicker(
            languages = allLanguages,
            query = searchQuery
        )
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(260.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, colors.border, RoundedCornerShape(12.dp)),
        color = colors.surface,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
            // Header + Search + Close
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SELECT LANGUAGE",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp
                )
                Spacer(modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    CloseIcon(tint = colors.textMuted)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Search input field
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp)),
                color = colors.surfaceTertiary,
                shape = RoundedCornerShape(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search supported languages…",
                            color = colors.textSubtle,
                            fontSize = 13.sp
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        textStyle = TextStyle(color = colors.text, fontSize = 13.sp),
                        cursorBrush = SolidColor(colors.accentLine),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Recent languages row
            if (recentCodes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(recentCodes) { code ->
                        val lang = allLanguages.find { it.code.equals(code, ignoreCase = true) }
                        val name = lang?.name ?: code.uppercase()
                        val isSelected = code.equals(currentCode, ignoreCase = true)

                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) colors.accentLine else colors.borderSubtle,
                                    shape = RoundedCornerShape(999.dp)
                                )
                                .clickable { onSelectLanguage(code) },
                            color = if (isSelected) colors.accentFill else colors.surfaceTertiary,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "${code.uppercase()} · $name",
                                color = if (isSelected) Color.White else colors.text,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(thickness = 1.dp, color = colors.borderSubtle)

            // Filtered Languages List
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(filtered) { lang ->
                    val isSelected = lang.code.equals(currentCode, ignoreCase = true)
                    val tier = lang.qualityTier()
                    val dotColor = when (tier) {
                        LanguageQualityTier.VERIFIED -> colors.success
                        LanguageQualityTier.TURBO_RECOMMENDED -> colors.accentLine
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSelected) colors.surfaceTertiary else Color.Transparent)
                            .clickable { onSelectLanguage(lang.code) }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = lang.code.uppercase(),
                            color = if (isSelected) colors.accentLine else colors.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(36.dp)
                        )
                        Text(
                            text = lang.name,
                            color = colors.text,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Text(
                                text = tier.label,
                                color = colors.textSubtle,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

// Minimal vector canvas icons matching Brand Style Guide (no missing icon dependencies)

@Composable
private fun MicIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        // Mic capsule
        val capsuleWidth = w * 0.4f
        val capsuleHeight = h * 0.55f
        val left = (w - capsuleWidth) / 2f
        drawRoundRect(
            color = tint,
            topLeft = Offset(left, h * 0.1f),
            size = Size(capsuleWidth, capsuleHeight),
            cornerRadius = CornerRadius(capsuleWidth / 2f, capsuleWidth / 2f)
        )
        // Mic cradle arc
        val cradlePath = Path().apply {
            moveTo(w * 0.2f, h * 0.45f)
            cubicTo(
                w * 0.2f, h * 0.78f,
                w * 0.8f, h * 0.78f,
                w * 0.8f, h * 0.45f
            )
        }
        drawPath(cradlePath, tint, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        // Stand line
        drawLine(tint, Offset(w / 2f, h * 0.78f), Offset(w / 2f, h * 0.95f), strokeWidth = 2.dp.toPx())
        // Stand base
        drawLine(tint, Offset(w * 0.35f, h * 0.95f), Offset(w * 0.65f, h * 0.95f), strokeWidth = 2.dp.toPx())
    }
}

@Composable
private fun CloseIcon(tint: Color, modifier: Modifier = Modifier.size(14.dp)) {
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        drawLine(tint, Offset(0f, 0f), Offset(size.width, size.height), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(0f, size.height), Offset(size.width, 0f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
private fun BackspaceIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 1.8.dp.toPx()
        val path = Path().apply {
            moveTo(w * 0.35f, h * 0.15f)
            lineTo(w * 0.95f, h * 0.15f)
            lineTo(w * 0.95f, h * 0.85f)
            lineTo(w * 0.35f, h * 0.85f)
            lineTo(w * 0.05f, h * 0.5f)
            close()
        }
        drawPath(path, tint, style = Stroke(width = stroke))
        // Inner X
        val cx = w * 0.65f
        val cy = h * 0.5f
        val d = w * 0.12f
        drawLine(tint, Offset(cx - d, cy - d), Offset(cx + d, cy + d), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(cx - d, cy + d), Offset(cx + d, cy - d), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
private fun UndoIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 1.8.dp.toPx()
        val path = Path().apply {
            moveTo(w * 0.2f, h * 0.35f)
            lineTo(w * 0.5f, h * 0.35f)
            cubicTo(w * 0.85f, h * 0.35f, w * 0.85f, h * 0.85f, w * 0.5f, h * 0.85f)
        }
        drawPath(path, tint, style = Stroke(width = stroke, cap = StrokeCap.Round))
        // Arrowhead
        val arrow = Path().apply {
            moveTo(w * 0.35f, h * 0.15f)
            lineTo(w * 0.15f, h * 0.35f)
            lineTo(w * 0.35f, h * 0.55f)
        }
        drawPath(arrow, tint, style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

@Composable
private fun GlobeIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val stroke = 1.5.dp.toPx()
        val r = size.minDimension / 2f - stroke
        drawCircle(tint, radius = r, style = Stroke(width = stroke))
        // Horizontal equator
        drawLine(tint, Offset(center.x - r, center.y), Offset(center.x + r, center.y), strokeWidth = stroke)
        // Vertical meridian ellipse
        val path = Path().apply {
            moveTo(center.x, center.y - r)
            cubicTo(
                center.x - r * 0.6f, center.y - r / 2,
                center.x - r * 0.6f, center.y + r / 2,
                center.x, center.y + r
            )
            cubicTo(
                center.x + r * 0.6f, center.y + r / 2,
                center.x + r * 0.6f, center.y - r / 2,
                center.x, center.y - r
            )
        }
        drawPath(path, tint, style = Stroke(width = stroke))
    }
}

@Composable
private fun GearIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val stroke = 1.6.dp.toPx()
        val r = size.minDimension / 2.6f
        drawCircle(tint, radius = r, style = Stroke(width = stroke))
        drawCircle(tint, radius = r * 0.4f, style = Stroke(width = stroke))
        // 4 teeth
        val teethLen = 3.dp.toPx()
        drawLine(tint, Offset(center.x, center.y - r - teethLen), Offset(center.x, center.y - r), strokeWidth = stroke * 1.5f)
        drawLine(tint, Offset(center.x, center.y + r), Offset(center.x, center.y + r + teethLen), strokeWidth = stroke * 1.5f)
        drawLine(tint, Offset(center.x - r - teethLen, center.y), Offset(center.x - r, center.y), strokeWidth = stroke * 1.5f)
        drawLine(tint, Offset(center.x + r, center.y), Offset(center.x + r + teethLen, center.y), strokeWidth = stroke * 1.5f)
    }
}

@Composable
private fun EnterArrowIcon(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.dp.toPx()
        val stem = Path().apply {
            moveTo(w * 0.78f, h * 0.20f)
            lineTo(w * 0.78f, h * 0.58f)
            lineTo(w * 0.22f, h * 0.58f)
        }
        drawPath(
            path = stem,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        val arrow = Path().apply {
            moveTo(w * 0.42f, h * 0.38f)
            lineTo(w * 0.20f, h * 0.58f)
            lineTo(w * 0.42f, h * 0.78f)
        }
        drawPath(
            path = arrow,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}
