package xyz.damt.eqho.ime

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.damt.eqho.R
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.ime.keyboard.EditorActionMapper
import xyz.damt.eqho.ime.keyboard.EnterBehavior
import xyz.damt.eqho.ime.keyboard.KeyDef
import xyz.damt.eqho.ime.keyboard.KeyType
import xyz.damt.eqho.ime.keyboard.KeyboardController
import xyz.damt.eqho.ime.keyboard.KeyboardLayouts
import xyz.damt.eqho.ime.keyboard.KeyboardLayerId
import xyz.damt.eqho.ime.keyboard.ShiftMode
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.EqhoBrandMark
import xyz.damt.eqho.ui.PhIcon
import xyz.damt.eqho.ui.PhosphorGlyph

/**
 * The Eqho typing keyboard (redesign section 10, phase 1).
 *
 * A slim 48 dp row (language chip stand-in + Eqho button) above a Gboard-style
 * 4-row keyboard: 46 dp keys, shift/caps, two symbol layers, backspace with
 * repeat, space, comma, period, emoji placeholder and an enter key that follows
 * the editor action. Tapping the Eqho button starts dictation through the
 * existing [DictationSessionController]: the keys dim in place, the row shows
 * "Listening", a cancel X and a blue capsule with moving bars; tapping the
 * capsule finishes and inserts the text at the cursor.
 *
 * Never logs or stores typed text; all key presses go straight through
 * [KeyboardController] to the input connection.
 */
@Composable
fun EqhoKeyboardUi(
    uiState: DictationUiState,
    settings: EqhoSettings,
    layer: KeyboardLayerId,
    shiftMode: ShiftMode,
    imeOptions: Int,
    onKeyPress: (KeyDef) -> Unit,
    onShiftLongPress: () -> Unit,
    onBackspaceRepeat: () -> Unit,
    onShowKeyboardPicker: () -> Unit,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onCancelListening: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenUpgrade: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    val haptic = LocalHapticFeedback.current
    val dictationBusy = uiState is DictationUiState.Listening ||
        uiState is DictationUiState.Transcribing ||
        uiState is DictationUiState.LoadingModel

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas)
    ) {
        ToolbarRow(
            uiState = uiState,
            languageCode = settings.selectedLanguageCode,
            hapticsEnabled = settings.hapticsEnabled,
            haptic = haptic,
            onStartListening = onStartListening,
            onStopListening = onStopListening,
            onCancelListening = onCancelListening,
            onOpenSettings = onOpenSettings,
            onOpenModels = onOpenModels,
            onOpenUpgrade = onOpenUpgrade,
            onDismissNotice = onDismissNotice
        )

        val keyboardLayer = KeyboardLayouts.layerFor(layer)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            keyboardLayer.rows.forEach { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (dictationBusy) 0.32f else 1f)
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    row.keys.forEach { key ->
                        KeySlot(
                            key = key,
                            shiftMode = shiftMode,
                            dimmed = dictationBusy,
                            hapticsEnabled = settings.hapticsEnabled,
                            haptic = haptic,
                            imeOptions = imeOptions,
                            onKeyPress = onKeyPress,
                            onShiftLongPress = onShiftLongPress,
                            onBackspaceRepeat = onBackspaceRepeat,
                            onShowKeyboardPicker = onShowKeyboardPicker
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolbarRow(
    uiState: DictationUiState,
    languageCode: String,
    hapticsEnabled: Boolean,
    haptic: HapticFeedback,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onCancelListening: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenUpgrade: () -> Unit,
    onDismissNotice: () -> Unit
) {
    val colors = LocalEqhoColors.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when (uiState) {
            is DictationUiState.Listening -> {
                Text(
                    text = stringResource(R.string.kb_listening),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.weight(1f))
                CircleAction(
                    glyph = PhosphorGlyph.X,
                    description = stringResource(R.string.kb_cancel_dictation),
                    onClick = {
                        if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCancelListening()
                    }
                )
                ListeningCapsule(
                    bars = uiState.waveformBars,
                    description = stringResource(R.string.kb_finish_dictation),
                    onClick = {
                        if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStopListening()
                    }
                )
            }
            is DictationUiState.Transcribing -> {
                StatusText(stringResource(R.string.kb_transcribing))
                Spacer(modifier = Modifier.weight(1f))
                DisabledEqhoCapsule()
            }
            is DictationUiState.LoadingModel -> {
                StatusText(stringResource(R.string.kb_loading_model))
                Spacer(modifier = Modifier.weight(1f))
                DisabledEqhoCapsule()
            }
            is DictationUiState.NeedsSetup -> {
                val (messageRes, actionRes, action) = when (uiState.reason) {
                    SetupRequirement.MIC_PERMISSION -> Triple(
                        R.string.kb_setup_mic, R.string.kb_open_eqho, onOpenSettings
                    )
                    SetupRequirement.MODEL_MISSING -> Triple(
                        R.string.kb_setup_model, R.string.kb_open_eqho, onOpenModels
                    )
                    SetupRequirement.WEEKLY_QUOTA_REACHED -> Triple(
                        R.string.kb_setup_quota, R.string.kb_unlock, onOpenUpgrade
                    )
                }
                StatusText(stringResource(messageRes))
                Spacer(modifier = Modifier.weight(1f))
                CompactActionButton(
                    label = stringResource(actionRes),
                    onClick = action
                )
            }
            is DictationUiState.Error -> {
                StatusText(uiState.message)
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissNotice) {
                    Text(
                        text = stringResource(R.string.kb_dismiss),
                        color = colors.accentLine,
                        fontSize = 12.sp
                    )
                }
            }
            is DictationUiState.RecoveryCopied -> {
                StatusText(stringResource(R.string.kb_saved_copied))
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissNotice) {
                    Text(
                        text = stringResource(R.string.kb_dismiss),
                        color = colors.accentLine,
                        fontSize = 12.sp
                    )
                }
            }
            else -> {
                LanguageChip(label = languageCode.uppercase(Locale.ROOT))
                Spacer(modifier = Modifier.weight(1f))
                EqhoCapsule(
                    description = stringResource(R.string.kb_eqho_button),
                    enabled = true,
                    onClick = {
                        if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStartListening()
                    }
                )
            }
        }
    }
}

@Composable
private fun StatusText(text: String) {
    val colors = LocalEqhoColors.current
    Text(
        text = text,
        color = colors.textMuted,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** Language stand-in chip at the left of the toolbar (proofreading slot later). */
@Composable
private fun LanguageChip(label: String) {
    val colors = LocalEqhoColors.current
    Surface(
        color = colors.surfaceTertiary,
        shape = RoundedCornerShape(16.dp)
    ) {
        Text(
            text = label,
            color = colors.text,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
        )
    }
}

/** The 64 x 34 dp capsule with the Eqho mark; the heart of the keyboard. */
@Composable
private fun EqhoCapsule(
    description: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .height(48.dp)
            .width(64.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 64.dp, height = 34.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(colors.surfaceTertiary)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(17.dp)),
            contentAlignment = Alignment.Center
        ) {
            EqhoBrandMark(
                modifier = Modifier.height(20.dp),
                contentDescription = null
            )
        }
    }
}

@Composable
private fun DisabledEqhoCapsule() {
    EqhoCapsule(
        description = stringResource(R.string.kb_eqho_button),
        enabled = false,
        onClick = {}
    )
}

/** Blue capsule with moving bars; tap to finish dictation. */
@Composable
private fun ListeningCapsule(
    bars: List<Float>,
    description: String,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .height(48.dp)
            .width(76.dp)
            .clip(RoundedCornerShape(17.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 76.dp, height = 34.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(colors.accentFill),
            contentAlignment = Alignment.Center
        ) {
            VoiceBars(
                bars = bars,
                barColor = Color.White.copy(alpha = 0.92f),
                modifier = Modifier
                    .width(44.dp)
                    .height(24.dp)
            )
        }
    }
}

@Composable
private fun CircleAction(glyph: String, description: String, onClick: () -> Unit) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .height(48.dp)
            .width(48.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(colors.surfaceTertiary),
            contentAlignment = Alignment.Center
        ) {
            PhIcon(glyph = glyph, tint = colors.textMuted, size = 16.dp)
        }
    }
}

@Composable
private fun CompactActionButton(label: String, onClick: () -> Unit) {
    val colors = LocalEqhoColors.current
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.surfaceTertiary,
            contentColor = colors.text
        ),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        modifier = Modifier.height(34.dp)
    ) {
        Text(text = label, fontSize = 12.sp)
    }
}

/** One key slot: a 48 dp touch target wrapping the 46 dp visual key. */
@Composable
private fun RowScope.KeySlot(
    key: KeyDef,
    shiftMode: ShiftMode,
    dimmed: Boolean,
    hapticsEnabled: Boolean,
    haptic: HapticFeedback,
    imeOptions: Int,
    onKeyPress: (KeyDef) -> Unit,
    onShiftLongPress: () -> Unit,
    onBackspaceRepeat: () -> Unit,
    onShowKeyboardPicker: () -> Unit
) {
    if (key.type == KeyType.SPACER) {
        Spacer(modifier = Modifier.weight(key.widthWeight))
        return
    }

    val colors = LocalEqhoColors.current
    val scope = rememberCoroutineScope()
    var pressed by remember(key.id) { mutableStateOf(false) }
    val isShifted = shiftMode != ShiftMode.OFF

    val description: String? = when (key.type) {
        KeyType.SHIFT -> stringResource(
            when (shiftMode) {
                ShiftMode.OFF -> R.string.kb_shift
                ShiftMode.ONE_SHOT -> R.string.kb_shift_on
                ShiftMode.CAPS_LOCK -> R.string.kb_caps_lock
            }
        )
        KeyType.BACKSPACE -> stringResource(R.string.kb_backspace)
        KeyType.ENTER -> enterVisual(imeOptions).let { stringResource(it.descriptionRes) }
        KeyType.EMOJI -> stringResource(R.string.kb_emoji)
        KeyType.SPACE -> stringResource(R.string.kb_space_key)
        KeyType.LAYER_SWITCH -> stringResource(
            when (key.id) {
                KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1 -> R.string.kb_layer_symbols
                KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_2 -> R.string.kb_layer_more_symbols
                else -> R.string.kb_layer_letters
            }
        )
        else -> null
    }

    val isFunctionKey = key.type == KeyType.SHIFT ||
        key.type == KeyType.BACKSPACE ||
        key.type == KeyType.LAYER_SWITCH
    val keyBackground = when (key.type) {
        KeyType.ENTER -> colors.accentFill
        else -> if (isFunctionKey) colors.borderSubtle else colors.surfaceTertiary
    }

    Box(
        modifier = Modifier
            .weight(key.widthWeight)
            .height(48.dp)
            .let { base ->
                if (key.type == KeyType.EMOJI) {
                    base
                } else {
                    // hapticsEnabled is a pointerInput key so a settings change is
                    // never captured stale inside the gesture handler.
                    base.pointerInput(key.id, dimmed, hapticsEnabled) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            if (dimmed) return@awaitEachGesture
                            down.consume()
                            pressed = true
                            var longJob: Job? = null
                            var repeatJob: Job? = null
                            try {
                                when (key.type) {
                                    KeyType.SHIFT -> {
                                        if (hapticsEnabled) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        var longPressed = false
                                        longJob = scope.launch {
                                            delay(SHIFT_LONG_PRESS_MS)
                                            longPressed = true
                                            if (hapticsEnabled) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                            onShiftLongPress()
                                        }
                                        waitForUpOrCancellation()
                                        if (!longPressed) onKeyPress(key)
                                    }
                                    KeyType.BACKSPACE -> {
                                        if (hapticsEnabled) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        onKeyPress(key)
                                        repeatJob = scope.launch {
                                            delay(KeyboardController.BACKSPACE_REPEAT_DELAY_MS)
                                            while (isActive) {
                                                onBackspaceRepeat()
                                                delay(KeyboardController.BACKSPACE_REPEAT_INTERVAL_MS)
                                            }
                                        }
                                        waitForUpOrCancellation()
                                    }
                                    KeyType.SPACE -> {
                                        if (hapticsEnabled) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        onKeyPress(key)
                                        longJob = scope.launch {
                                            delay(SPACE_LONG_PRESS_MS)
                                            if (hapticsEnabled) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                            onShowKeyboardPicker()
                                        }
                                        waitForUpOrCancellation()
                                    }
                                    else -> {
                                        if (hapticsEnabled) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        onKeyPress(key)
                                        waitForUpOrCancellation()
                                    }
                                }
                            } finally {
                                // pointerInput restarts (key/dim/haptics change) cancel the
                                // gesture here: stop the long-press and repeat jobs so a
                                // held backspace can never keep deleting forever.
                                longJob?.cancel()
                                repeatJob?.cancel()
                                pressed = false
                            }
                        }
                    }
                }
            }
            .let { base ->
                if (key.type == KeyType.EMOJI) {
                    // Disabled placeholder: announced, but no button role or action.
                    if (description != null) {
                        base.semantics { contentDescription = description }
                    } else {
                        base
                    }
                } else {
                    base.semantics {
                        role = Role.Button
                        if (description != null) contentDescription = description
                        // TalkBack activation behaves like a single tap.
                        onClick {
                            if (!dimmed) onKeyPress(key)
                            true
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .alpha(if (key.type == KeyType.EMOJI) 0.45f else 1f)
                .clip(RoundedCornerShape(8.dp))
                .background(keyBackground),
            contentAlignment = Alignment.Center
        ) {
            when (key.type) {
                KeyType.TEXT -> {
                    // Shift uppercases Latin letters only: "π" stays "π".
                    val label = if (isShifted) KeyboardLayouts.applyShiftToLabel(key.label) else key.label
                    Text(
                        text = label,
                        color = colors.text,
                        fontSize = 19.sp
                    )
                }
                KeyType.SPACE -> Text(
                    text = stringResource(R.string.kb_space_label),
                    color = colors.textMuted,
                    fontSize = 12.5.sp
                )
                KeyType.SHIFT -> PhIcon(
                    glyph = PhosphorGlyph.ARROW_FAT_UP,
                    tint = when (shiftMode) {
                        ShiftMode.OFF -> colors.textMuted
                        ShiftMode.ONE_SHOT -> colors.text
                        ShiftMode.CAPS_LOCK -> colors.accentLine
                    },
                    size = 18.dp
                )
                KeyType.BACKSPACE -> PhIcon(
                    glyph = PhosphorGlyph.BACKSPACE,
                    tint = colors.text,
                    size = 18.dp
                )
                KeyType.EMOJI -> PhIcon(
                    glyph = PhosphorGlyph.SMILEY,
                    tint = colors.textSubtle,
                    size = 18.dp
                )
                KeyType.LAYER_SWITCH -> Text(
                    text = key.label,
                    color = colors.text,
                    fontSize = 14.sp
                )
                KeyType.ENTER -> {
                    val visual = enterVisual(imeOptions)
                    PhIcon(glyph = visual.glyph, tint = Color.White, size = 20.dp)
                }
                KeyType.SPACER -> Unit
            }
        }

        // Key pop-up preview on press.
        if (pressed && key.type == KeyType.TEXT) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-48).dp)
                    .defaultMinSize(minWidth = 46.dp)
                    .height(46.dp),
                color = colors.surfaceTertiary,
                contentColor = colors.text,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                shadowElevation = 4.dp
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isShifted) KeyboardLayouts.applyShiftToLabel(key.label) else key.label,
                        fontSize = 22.sp
                    )
                }
            }
        }
    }
}

private const val SHIFT_LONG_PRESS_MS = 400L

/** Holding the space key opens the system keyboard picker. */
private const val SPACE_LONG_PRESS_MS = 400L

private data class EnterVisual(
    val glyph: String,
    val descriptionRes: Int
)

private fun enterVisual(imeOptions: Int): EnterVisual {
    val mapped = EditorActionMapper.mapEnterKey(imeOptions)
    if (mapped.behavior == EnterBehavior.INSERT_NEWLINE) {
        return EnterVisual(PhosphorGlyph.KEY_RETURN, R.string.kb_enter)
    }
    return when (mapped.editorActionId) {
        EditorInfo.IME_ACTION_GO -> EnterVisual(PhosphorGlyph.ARROW_RIGHT, R.string.kb_action_go)
        EditorInfo.IME_ACTION_SEARCH ->
            EnterVisual(PhosphorGlyph.MAGNIFYING_GLASS, R.string.kb_action_search)
        EditorInfo.IME_ACTION_SEND ->
            EnterVisual(PhosphorGlyph.PAPER_PLANE_RIGHT, R.string.kb_action_send)
        EditorInfo.IME_ACTION_NEXT -> EnterVisual(PhosphorGlyph.ARROW_RIGHT, R.string.kb_action_next)
        EditorInfo.IME_ACTION_DONE -> EnterVisual(PhosphorGlyph.CHECK, R.string.kb_action_done)
        EditorInfo.IME_ACTION_PREVIOUS ->
            EnterVisual(PhosphorGlyph.ARROW_LEFT, R.string.kb_action_previous)
        else -> EnterVisual(PhosphorGlyph.KEY_RETURN, R.string.kb_enter)
    }
}

/** Voice-reactive bars for the listening capsule; shows the most recent bars. */
@Composable
private fun VoiceBars(
    bars: List<Float>,
    barColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val shown = bars.takeLast(7)
        val count = shown.size.coerceAtLeast(1)
        val spacingPx = 2.dp.toPx()
        val barWidthPx = (size.width - spacingPx * (count - 1)) / count
        val centerY = size.height / 2f
        for (i in 0 until count) {
            val level = shown.getOrElse(i) { 0.05f }.coerceIn(0.08f, 1.0f)
            val barHeightPx = (size.height * level).coerceAtLeast(3.dp.toPx())
            val x = i * (barWidthPx + spacingPx)
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, centerY - barHeightPx / 2f),
                size = Size(barWidthPx, barHeightPx),
                cornerRadius = CornerRadius(barWidthPx / 2f, barWidthPx / 2f)
            )
        }
    }
}
