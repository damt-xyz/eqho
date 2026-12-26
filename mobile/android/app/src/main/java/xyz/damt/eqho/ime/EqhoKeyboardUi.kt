package xyz.damt.eqho.ime

import xyz.damt.eqho.i18n.tr
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.ime.keyboard.EditorActionMapper
import xyz.damt.eqho.ime.keyboard.EnterBehavior
import xyz.damt.eqho.ime.keyboard.KeyDef
import xyz.damt.eqho.ime.keyboard.KeyRollover
import xyz.damt.eqho.ime.keyboard.KeyRow
import xyz.damt.eqho.ime.keyboard.KeyType
import xyz.damt.eqho.ime.keyboard.KeyboardController
import xyz.damt.eqho.ime.keyboard.KeyboardLayerId
import xyz.damt.eqho.ime.keyboard.KeyboardLayouts
import xyz.damt.eqho.ime.keyboard.ShiftMode
import xyz.damt.eqho.ime.keyboard.formatSpaceBarLabel
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.EqhoBrandMark
import xyz.damt.eqho.ui.PhIcon
import xyz.damt.eqho.ui.PhosphorGlyph

private val DarkLetterKeyBg = Color(0xFF24262E)
private val DarkLetterKeyPressedBg = Color(0xFF343844)
private val LightLetterKeyPressedBg = Color(0xFFE2E6EE)

private val DarkFunctionKeyBg = Color(0xFF1B2333)
private val DarkFunctionKeyPressedBg = Color(0xFF28344B)
private val LightFunctionKeyBg = Color(0xFFDCE4F2)
private val LightFunctionKeyPressedBg = Color(0xFFC8D5EA)

@Composable
fun EqhoKeyboardUi(
    typing: TypingSession,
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
        var panel by remember(typing.generation) { mutableStateOf("") }
        var accents by remember(typing.generation) { mutableStateOf("") }
        ToolbarRow(
            typing = typing,
            panelOpen = panel.isNotEmpty(),
            onMenu = {
                accents = ""
                panel = if (panel.isEmpty()) "menu" else ""
            },
            accents = accents,
            shiftMode = shiftMode,
            onAccent = {
                accents = ""
                onKeyPress(typing.layout.typed(textKey(it)))
            },
            uiState = uiState,
            languageCode = settings.selectedLanguageCode,
            hapticsEnabled = settings.hapticsEnabled,
            haptic = haptic,
            onStartListening = {
                panel = ""
                accents = ""
                onStartListening()
            },
            onStopListening = onStopListening,
            onCancelListening = onCancelListening,
            onOpenSettings = onOpenSettings,
            onOpenModels = onOpenModels,
            onOpenUpgrade = onOpenUpgrade,
            onDismissNotice = onDismissNotice
        )

        if (panel.isNotEmpty() && !dictationBusy) {
            KeyboardPanel(panel, typing, { panel = it }, onShowKeyboardPicker, onOpenSettings, onKeyPress)
            return@Column
        }
        val rollover = remember { KeyRollover() }
        val keyboardLayer = KeyboardLayouts.layerFor(layer)
        val rows = typing.layout.rowsFor(keyboardLayer)
        // Four rows of letters get lower keys, and the symbols then fill the same height, so the
        // keyboard does not jump when the user switches between them.
        val tall = typing.layout.letters.size > 3
        val rowGap = if (tall && rows.size > 4) 4.dp else 8.dp
        val keySlotHeight = if (!tall) 52.dp else if (rows.size > 4) 48.dp else 58.dp
        val spaceBarLabel = formatSpaceBarLabel(
            activeCode = typing.language,
            enabledCodes = typing.languages,
            activeName = typing.layout.name
        )
        // The keys keep their places when the app itself runs from right to left.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 3.dp, end = 3.dp, top = 4.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(rowGap)
            ) {
                rows.forEachIndexed { rowIndex, row ->
                    val isDenseRow = row.keys.count { it.type == KeyType.TEXT } > 10
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (dictationBusy) 0.32f else 1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        var letterIndex = 0
                        row.keys.forEach { key ->
                            val hint = if (key.type == KeyType.TEXT) {
                                val resolved = typing.layout.hint(KeyboardLayouts.longPressHintFor(layer, rowIndex, letterIndex))
                                letterIndex++
                                resolved
                            } else {
                                null
                            }
                            KeySlot(
                                rollover = rollover,
                                spaceLabel = spaceBarLabel,
                                languageName = typing.layout.name,
                                generation = typing.generation,
                                bottomRow = rowIndex == rows.lastIndex,
                                height = keySlotHeight,
                                longPressHint = hint,
                                denseRow = isDenseRow,
                                onVariants = { accents = it },
                                onOpenEmoji = {
                                    accents = ""
                                    panel = "emoji"
                                },
                                onGlobeTap = {
                                    accents = ""
                                    val codes = typing.languages
                                    if (codes.size > 1) {
                                        typing.select(
                                            codes,
                                            codes[(codes.indexOf(typing.language) + 1) % codes.size]
                                        )
                                    } else {
                                        onShowKeyboardPicker()
                                    }
                                },
                                key = key,
                                shiftMode = shiftMode,
                                dimmed = dictationBusy,
                                hapticsEnabled = settings.hapticsEnabled,
                                haptic = haptic,
                                imeOptions = imeOptions,
                                onKeyPress = {
                                    accents = ""
                                    if (it.type == KeyType.EMOJI) panel = "emoji" else onKeyPress(typing.layout.typed(it))
                                },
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
}

@Composable
private fun ToolbarRow(
    typing: TypingSession,
    panelOpen: Boolean,
    onMenu: () -> Unit,
    accents: String,
    shiftMode: ShiftMode,
    onAccent: (String) -> Unit,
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
    val density = LocalDensity.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when (uiState) {
            is DictationUiState.Listening -> {
                Text(
                    text = tr("Listening") + " · " + languageCode.uppercase(Locale.ROOT),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 6.dp)
                )
                Spacer(modifier = Modifier.weight(1f))
                CircleAction(
                    glyph = PhosphorGlyph.X,
                    description = tr("Cancel dictation"),
                    onClick = {
                        if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCancelListening()
                    }
                )
                ListeningCapsule(
                    bars = uiState.waveformBars,
                    description = tr("Finish dictation"),
                    onClick = {
                        if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStopListening()
                    }
                )
            }
            is DictationUiState.Transcribing -> {
                StatusText(tr("Transcribing…"))
                Spacer(modifier = Modifier.weight(1f))
                DisabledEqhoCapsule()
            }
            is DictationUiState.LoadingModel -> {
                StatusText(tr("Loading model…"))
                Spacer(modifier = Modifier.weight(1f))
                DisabledEqhoCapsule()
            }
            is DictationUiState.NeedsSetup -> {
                val (message, label, action) = when (uiState.reason) {
                    SetupRequirement.MIC_PERMISSION -> Triple(
                        tr("Microphone permission required"), tr("Open Eqho"), onOpenSettings
                    )
                    SetupRequirement.MODEL_MISSING -> Triple(
                        tr("Speech model required"), tr("Open Eqho"), onOpenModels
                    )
                    SetupRequirement.WEEKLY_QUOTA_REACHED -> Triple(
                        tr("Weekly free limit reached"), tr("Unlock"), onOpenUpgrade
                    )
                }
                StatusText(message)
                Spacer(modifier = Modifier.weight(1f))
                CompactActionButton(
                    label = label,
                    onClick = action
                )
            }
            is DictationUiState.Error -> {
                StatusText(uiState.message)
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissNotice) {
                    Text(
                        text = tr("Dismiss"),
                        color = colors.accentLine,
                        fontSize = 12.sp
                    )
                }
            }
            is DictationUiState.RecoveryCopied -> {
                StatusText(tr("Saved & copied. Paste to insert."))
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissNotice) {
                    Text(
                        text = tr("Dismiss"),
                        color = colors.accentLine,
                        fontSize = 12.sp
                    )
                }
            }
            else -> {
                ToolbarIconAction(
                    glyph = PhosphorGlyph.SQUARES_FOUR,
                    tint = if (panelOpen) colors.accentLine else colors.text,
                    description = tr("Keyboard tools"),
                    onClick = onMenu
                )
                if (accents.isNotEmpty()) {
                    val options = accents.map { it.toString() }
                    key(accents) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            options.forEach { option ->
                                val display = if (shiftMode != ShiftMode.OFF) {
                                    KeyboardLayouts.applyShiftToLabel(option)
                                } else {
                                    option
                                }
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 38.dp)
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(role = Role.Button) { onAccent(option) }
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = display,
                                        color = colors.text,
                                        fontSize = with(density) { 18.dp.toSp() },
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val suggestions = typing.candidates.take(3)
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        suggestions.forEachIndexed { index, candidate ->
                            if (index > 0) {
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(18.dp)
                                        .background(colors.borderSubtle)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { typing.pick(candidate) }
                                    .padding(horizontal = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = candidate,
                                    color = colors.text,
                                    fontSize = with(density) { 15.5.dp.toSp() },
                                    fontWeight = if (index == 1 && suggestions.size >= 2) {
                                        FontWeight.Medium
                                    } else {
                                        FontWeight.Normal
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                EqhoCapsule(
                    description = tr("Dictate with Eqho"),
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
private fun ToolbarIconAction(
    glyph: String,
    tint: Color,
    description: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .height(48.dp)
            .width(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        PhIcon(glyph = glyph, tint = tint, size = 21.dp)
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
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 6.dp)
    )
}

/** The 58 x 34 dp pill capsule with the Eqho mark; the voice entry point of the keyboard. */
@Composable
private fun EqhoCapsule(
    description: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val borderColor = if (colors.isDark) colors.accentLine.copy(alpha = 0.45f) else colors.border
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .height(48.dp)
            .width(58.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 58.dp, height = 34.dp)
                .clip(CircleShape)
                .background(colors.surface)
                .indication(interactionSource, LocalIndication.current)
                .border(1.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            EqhoBrandMark(
                modifier = Modifier.height(19.dp),
                contentDescription = null
            )
        }
    }
}

@Composable
private fun DisabledEqhoCapsule() {
    EqhoCapsule(
        description = tr("Dictate with Eqho"),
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
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 76.dp, height = 34.dp)
                .clip(CircleShape)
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
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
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

private fun isBottomCommaOrAtKey(key: KeyDef): Boolean =
    key.id == "letter_comma" || key.id == "letter_at" || key.id == "symbols_comma"

private fun isBottomPeriodKey(key: KeyDef): Boolean =
    key.id == "letter_period" || key.id == "symbols_period"

/** How far a finger may slide off a key and still type it. */
private val KEY_SLIP_TOLERANCE = 20.dp

/**
 * Waits for the finger [id] to lift. Returns false when it slid more than [slipTolerance] px off
 * the key or the system took the touch away.
 */
private suspend fun AwaitPointerEventScope.waitForRelease(id: PointerId, slipTolerance: Float): Boolean {
    val tolerance = Size(slipTolerance, slipTolerance)
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: return false
        if (change.changedToUp()) {
            change.consume()
            return true
        }
        if (!change.pressed || change.isOutOfBounds(size, tolerance)) return false
    }
}

/** One key slot: a touch target of [height] around a keycap that is 2 dp lower. */
@Composable
private fun RowScope.KeySlot(
    rollover: KeyRollover,
    spaceLabel: String,
    languageName: String,
    generation: Int,
    bottomRow: Boolean,
    height: Dp,
    longPressHint: String?,
    denseRow: Boolean,
    onVariants: (String) -> Unit,
    onOpenEmoji: () -> Unit,
    onGlobeTap: () -> Unit,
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
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var pressed by remember(generation, key.id) { mutableStateOf(false) }
    val isShifted = shiftMode != ShiftMode.OFF
    val isCommaOrAt = isBottomCommaOrAtKey(key)
    val isPeriod = isBottomPeriodKey(key)
    val isHalfSpace = key.id == KeyboardLayouts.KEY_ID_HALF_SPACE

    val currentOnKeyPress by rememberUpdatedState(onKeyPress)
    val currentOnVariants by rememberUpdatedState(onVariants)
    val currentOnOpenEmoji by rememberUpdatedState(onOpenEmoji)
    val currentOnGlobeTap by rememberUpdatedState(onGlobeTap)
    val currentOnShiftLongPress by rememberUpdatedState(onShiftLongPress)
    val currentOnBackspaceRepeat by rememberUpdatedState(onBackspaceRepeat)
    val currentOnShowKeyboardPicker by rememberUpdatedState(onShowKeyboardPicker)

    val longPressOptions = remember(key.output, key.ownLetters, longPressHint, isCommaOrAt) {
        if (key.type == KeyType.TEXT && !isCommaOrAt) {
            KeyboardLayouts.longPressOptions(key.output, longPressHint, key.ownLetters)
        } else {
            ""
        }
    }

    val description: String? = when {
        key.type == KeyType.SHIFT -> when (shiftMode) {
            ShiftMode.OFF -> tr("Shift")
            ShiftMode.ONE_SHOT -> tr("Shift on")
            ShiftMode.CAPS_LOCK -> tr("Caps lock")
        }
        key.type == KeyType.BACKSPACE -> tr("Backspace")
        key.type == KeyType.ENTER -> enterVisual(imeOptions).let { it.description }
        key.type == KeyType.EMOJI -> tr("Emoji")
        key.type == KeyType.GLOBE -> tr("Next language. Touch and hold to switch keyboards.")
        key.type == KeyType.SPACE -> tr("Space. Touch and hold to switch keyboards.") + ", " + languageName
        key.type == KeyType.LAYER_SWITCH -> when (key.id) {
            KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1 -> tr("Numbers and symbols")
            KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_2 -> tr("More symbols")
            else -> tr("Letters")
        }
        key.id == "letter_at" -> tr("At sign. Touch and hold for emoji.")
        isCommaOrAt -> tr("Comma. Touch and hold for emoji.")
        isHalfSpace -> key.label
        else -> null
    }

    val isFunctionKey = key.type == KeyType.SHIFT ||
        key.type == KeyType.BACKSPACE ||
        key.type == KeyType.LAYER_SWITCH ||
        isCommaOrAt ||
        isPeriod ||
        isHalfSpace
    val isPillKey = key.type == KeyType.ENTER ||
        (bottomRow && key.type == KeyType.LAYER_SWITCH)
    val keyShape = if (isPillKey) CircleShape else RoundedCornerShape(7.dp)

    val letterIdleBg = if (colors.isDark) DarkLetterKeyBg else colors.surface
    val letterPressedBg = if (colors.isDark) DarkLetterKeyPressedBg else LightLetterKeyPressedBg
    val functionIdleBg = if (colors.isDark) DarkFunctionKeyBg else LightFunctionKeyBg
    val functionPressedBg = if (colors.isDark) DarkFunctionKeyPressedBg else LightFunctionKeyPressedBg

    val keyBackground = when {
        key.type == KeyType.GLOBE -> Color.Transparent
        key.type == KeyType.ENTER -> if (pressed) colors.accentFill.copy(alpha = 0.85f) else colors.accentFill
        key.type == KeyType.SHIFT && shiftMode == ShiftMode.CAPS_LOCK ->
            if (pressed) colors.accentFill.copy(alpha = 0.85f) else colors.accentFill
        isFunctionKey -> if (pressed) functionPressedBg else functionIdleBg
        else -> if (pressed) letterPressedBg else letterIdleBg
    }

    Box(
        modifier = Modifier
            .weight(key.widthWeight)
            .height(height)
            .pointerInput(key.id, longPressHint, generation, dimmed, hapticsEnabled) {
                val slipTolerance = KEY_SLIP_TOLERANCE.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (dimmed) return@awaitEachGesture
                    down.consume()
                    if (hapticsEnabled) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    pressed = true
                    if (key.type == KeyType.BACKSPACE) {
                        rollover.finishHeld()
                        currentOnKeyPress(key)
                        val repeatJob = scope.launch {
                            delay(KeyboardController.BACKSPACE_REPEAT_DELAY_MS)
                            while (isActive) {
                                currentOnBackspaceRepeat()
                                delay(KeyboardController.BACKSPACE_REPEAT_INTERVAL_MS)
                            }
                        }
                        try {
                            waitForRelease(down.id, slipTolerance)
                        } finally {
                            // Also runs when pointerInput restarts: a held backspace can
                            // never keep deleting forever.
                            repeatJob.cancel()
                            pressed = false
                        }
                        return@awaitEachGesture
                    }

                    val onHold: (() -> Unit)? = when {
                        key.type == KeyType.SHIFT -> { { currentOnShiftLongPress() } }
                        key.type == KeyType.SPACE || key.type == KeyType.GLOBE ->
                            { { currentOnShowKeyboardPicker() } }
                        isCommaOrAt -> { { currentOnOpenEmoji() } }
                        longPressOptions.length == 1 ->
                            { { currentOnKeyPress(textKey(longPressOptions)) } }
                        longPressOptions.isNotEmpty() ->
                            { { currentOnVariants(longPressOptions) } }
                        else -> null
                    }
                    val press = rollover.down {
                        if (key.type == KeyType.GLOBE) currentOnGlobeTap() else currentOnKeyPress(key)
                    }
                    val holdJob = onHold?.let { hold ->
                        scope.launch {
                            delay(LONG_PRESS_MS)
                            // The next key may have typed this one already.
                            if (!rollover.drop(press)) return@launch
                            if (key.type == KeyType.TEXT) pressed = false
                            if (hapticsEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            hold()
                        }
                    }
                    try {
                        val released = waitForRelease(down.id, slipTolerance)
                        if (released || key.type == KeyType.SHIFT) rollover.finish(press)
                    } finally {
                        // Also runs when pointerInput restarts (key, hint, dim or haptics change).
                        holdJob?.cancel()
                        rollover.drop(press)
                        pressed = false
                    }
                }
            }
            .semantics {
                role = Role.Button
                if (description != null) contentDescription = description
                if (!dimmed) {
                    when {
                        key.type == KeyType.SPACE || key.type == KeyType.GLOBE ->
                            onLongClick(tr("Switch keyboard")) {
                                currentOnShowKeyboardPicker()
                                true
                            }
                        key.type == KeyType.SHIFT ->
                            onLongClick(tr("Caps lock")) {
                                currentOnShiftLongPress()
                                true
                            }
                        isCommaOrAt ->
                            onLongClick(tr("Open emoji")) {
                                currentOnOpenEmoji()
                                true
                            }
                        longPressOptions.length == 1 ->
                            onLongClick(tr("Insert {0}", longPressOptions)) {
                                currentOnKeyPress(textKey(longPressOptions))
                                true
                            }
                        longPressOptions.length > 1 ->
                            onLongClick(tr("Show variants")) {
                                currentOnVariants(longPressOptions)
                                true
                            }
                    }
                }
                // TalkBack activation behaves like a single tap.
                onClick {
                    if (!dimmed) {
                        if (key.type == KeyType.GLOBE) currentOnGlobeTap() else currentOnKeyPress(key)
                    }
                    true
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height - 2.dp)
                .clip(keyShape)
                .background(keyBackground),
            contentAlignment = Alignment.Center
        ) {
            when {
                key.id == "letter_at" -> {
                    PhIcon(
                        glyph = PhosphorGlyph.SMILEY,
                        tint = colors.textMuted,
                        size = 10.dp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 3.dp, end = 4.dp)
                    )
                    Text(
                        text = key.label,
                        color = colors.text,
                        fontSize = with(density) { 18.dp.toSp() },
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                isCommaOrAt -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        PhIcon(
                            glyph = PhosphorGlyph.SMILEY,
                            tint = colors.textMuted,
                            size = 11.dp
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = key.label,
                            color = colors.text,
                            fontSize = with(density) { 17.dp.toSp() },
                            lineHeight = with(density) { 17.dp.toSp() },
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            softWrap = false,
                            style = EqhoTextStyles.Base.copy(
                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                            )
                        )
                    }
                }
                isHalfSpace -> PhIcon(
                    glyph = PhosphorGlyph.ARROWS_IN_LINE_HORIZONTAL,
                    tint = colors.text,
                    size = 18.dp
                )
                key.type == KeyType.TEXT -> {
                    if (longPressHint != null) {
                        Text(
                            text = longPressHint,
                            color = colors.textMuted,
                            fontSize = with(density) { 10.dp.toSp() },
                            lineHeight = with(density) { 10.dp.toSp() },
                            maxLines = 1,
                            softWrap = false,
                            style = EqhoTextStyles.Base.copy(
                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                            ),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 2.dp, end = 4.dp)
                        )
                    }
                    // Shift uppercases letters: "π" stays "π".
                    val label = KeyboardLayouts.visible(if (isShifted) KeyboardLayouts.shiftedLabel(key) else key.label)
                    val keyFontSize = with(density) {
                        if (denseRow) 20.dp.toSp() else 23.dp.toSp()
                    }
                    Text(
                        text = label,
                        color = colors.text,
                        fontSize = keyFontSize,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                key.type == KeyType.SPACE -> Text(
                    text = spaceLabel,
                    color = colors.text.copy(alpha = 0.85f),
                    fontSize = with(density) { 13.5.dp.toSp() },
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                key.type == KeyType.SHIFT -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    PhIcon(
                        glyph = PhosphorGlyph.ARROW_FAT_UP,
                        tint = when (shiftMode) {
                            ShiftMode.OFF -> colors.textMuted
                            ShiftMode.ONE_SHOT -> colors.text
                            ShiftMode.CAPS_LOCK -> Color.White
                        },
                        size = 20.dp
                    )
                    if (shiftMode == ShiftMode.CAPS_LOCK) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .width(12.dp)
                                .height(2.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(Color.White)
                        )
                    }
                }
                key.type == KeyType.BACKSPACE -> PhIcon(
                    glyph = PhosphorGlyph.BACKSPACE,
                    tint = colors.text,
                    size = 20.dp
                )
                key.type == KeyType.EMOJI -> PhIcon(
                    glyph = PhosphorGlyph.SMILEY,
                    tint = colors.textSubtle,
                    size = 20.dp
                )
                key.type == KeyType.GLOBE -> PhIcon(
                    glyph = PhosphorGlyph.GLOBE,
                    tint = if (pressed) colors.accentLine else colors.text,
                    size = 22.dp
                )
                key.type == KeyType.LAYER_SWITCH -> Text(
                    text = key.label,
                    color = colors.text,
                    fontSize = with(density) { 15.dp.toSp() },
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
                key.type == KeyType.ENTER -> {
                    val visual = enterVisual(imeOptions)
                    PhIcon(glyph = visual.glyph, tint = Color.White, size = 21.dp)
                }
                key.type == KeyType.SPACER -> Unit
            }
        }

        // Key pop-up preview on press (flat surface, zero shadow).
        if (pressed && key.type == KeyType.TEXT && !isHalfSpace) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-54).dp)
                    .defaultMinSize(minWidth = 48.dp)
                    .height(50.dp),
                color = if (colors.isDark) DarkLetterKeyPressedBg else colors.surface,
                contentColor = colors.text,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.border),
                shadowElevation = 0.dp
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = KeyboardLayouts.visible(if (isShifted) KeyboardLayouts.shiftedLabel(key) else key.label),
                        fontSize = with(density) { 24.dp.toSp() },
                        fontWeight = FontWeight.Normal
                    )
                }
            }
        }
    }
}

private const val LONG_PRESS_MS = 400L

private data class EnterVisual(
    val glyph: String,
    val description: String
)

private fun enterVisual(imeOptions: Int): EnterVisual {
    val mapped = EditorActionMapper.mapEnterKey(imeOptions)
    if (mapped.behavior == EnterBehavior.INSERT_NEWLINE) {
        return EnterVisual(PhosphorGlyph.KEY_RETURN, tr("Enter"))
    }
    return when (mapped.editorActionId) {
        EditorInfo.IME_ACTION_GO -> EnterVisual(PhosphorGlyph.ARROW_RIGHT, tr("Go"))
        EditorInfo.IME_ACTION_SEARCH ->
            EnterVisual(PhosphorGlyph.MAGNIFYING_GLASS, tr("Search"))
        EditorInfo.IME_ACTION_SEND ->
            EnterVisual(PhosphorGlyph.PAPER_PLANE_RIGHT, tr("Send"))
        EditorInfo.IME_ACTION_NEXT -> EnterVisual(PhosphorGlyph.ARROW_RIGHT, tr("Next"))
        EditorInfo.IME_ACTION_DONE -> EnterVisual(PhosphorGlyph.CHECK, tr("Done"))
        EditorInfo.IME_ACTION_PREVIOUS ->
            EnterVisual(PhosphorGlyph.ARROW_LEFT, tr("Previous"))
        else -> EnterVisual(PhosphorGlyph.KEY_RETURN, tr("Enter"))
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
