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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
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
                onKeyPress(textKey(it))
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
        val keyboardLayer = KeyboardLayouts.layerFor(layer)
        val rows = keyboardLayer.rows.mapIndexed { index, row ->
            if (index == 3 || layer == KeyboardLayerId.SYMBOLS_1 || layer == KeyboardLayerId.SYMBOLS_2) row
            else {
                val letters = typing.layout.letters[index].map { textKey(it.toString()) }
                when (index) {
                    2 -> KeyRow(listOf(row.keys.first()) + letters + row.keys.last())
                    1 -> if (letters.size < typing.layout.letters.first().length)
                        KeyRow(listOf(row.keys.first()) + letters + row.keys.last()) else KeyRow(letters)
                    else -> KeyRow(letters)
                }
            }
        }
        val spaceBarLabel = formatSpaceBarLabel(
            activeCode = typing.language,
            enabledCodes = typing.languages,
            activeName = typing.layout.name
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 3.dp, end = 3.dp, top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                            val resolved = KeyboardLayouts.longPressHintFor(layer, rowIndex, letterIndex)
                            letterIndex++
                            resolved
                        } else {
                            null
                        }
                        KeySlot(
                            spaceLabel = spaceBarLabel,
                            languageName = typing.layout.name,
                            generation = typing.generation,
                            rowIndex = rowIndex,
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
                                if (it.type == KeyType.EMOJI) panel = "emoji" else onKeyPress(it)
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
                    text = stringResource(R.string.kb_listening) + " · " + languageCode.uppercase(Locale.ROOT),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 6.dp)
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
                ToolbarIconAction(
                    glyph = PhosphorGlyph.SQUARES_FOUR,
                    tint = if (panelOpen) colors.accentLine else colors.text,
                    description = stringResource(R.string.kb_tools),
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
    Box(
        modifier = Modifier
            .height(48.dp)
            .width(58.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 58.dp, height = 34.dp)
                .clip(CircleShape)
                .background(colors.surface)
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

/** One key slot: a 52 dp touch target wrapping the 50 dp visual keycap. */
@Composable
private fun RowScope.KeySlot(
    spaceLabel: String,
    languageName: String,
    generation: Int,
    rowIndex: Int,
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

    val currentOnKeyPress by rememberUpdatedState(onKeyPress)
    val currentOnVariants by rememberUpdatedState(onVariants)
    val currentOnOpenEmoji by rememberUpdatedState(onOpenEmoji)
    val currentOnGlobeTap by rememberUpdatedState(onGlobeTap)
    val currentOnShiftLongPress by rememberUpdatedState(onShiftLongPress)
    val currentOnBackspaceRepeat by rememberUpdatedState(onBackspaceRepeat)
    val currentOnShowKeyboardPicker by rememberUpdatedState(onShowKeyboardPicker)

    val longPressOptions = remember(key.output, longPressHint, isCommaOrAt) {
        if (key.type == KeyType.TEXT && !isCommaOrAt) {
            KeyboardLayouts.longPressOptions(key.output, longPressHint)
        } else {
            ""
        }
    }

    val description: String? = when {
        key.type == KeyType.SHIFT -> stringResource(
            when (shiftMode) {
                ShiftMode.OFF -> R.string.kb_shift
                ShiftMode.ONE_SHOT -> R.string.kb_shift_on
                ShiftMode.CAPS_LOCK -> R.string.kb_caps_lock
            }
        )
        key.type == KeyType.BACKSPACE -> stringResource(R.string.kb_backspace)
        key.type == KeyType.ENTER -> enterVisual(imeOptions).let { stringResource(it.descriptionRes) }
        key.type == KeyType.EMOJI -> stringResource(R.string.kb_emoji)
        key.type == KeyType.GLOBE -> stringResource(R.string.kb_globe)
        key.type == KeyType.SPACE -> stringResource(R.string.kb_space_key) + ", " + languageName
        key.type == KeyType.LAYER_SWITCH -> stringResource(
            when (key.id) {
                KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_1 -> R.string.kb_layer_symbols
                KeyboardLayouts.KEY_ID_LAYER_SYMBOLS_2 -> R.string.kb_layer_more_symbols
                else -> R.string.kb_layer_letters
            }
        )
        key.id == "letter_at" -> stringResource(R.string.kb_at_emoji)
        isCommaOrAt -> stringResource(R.string.kb_comma_emoji)
        else -> null
    }

    val isFunctionKey = key.type == KeyType.SHIFT ||
        key.type == KeyType.BACKSPACE ||
        key.type == KeyType.LAYER_SWITCH ||
        isCommaOrAt ||
        isPeriod
    val isPillKey = key.type == KeyType.ENTER ||
        (rowIndex == 3 && key.type == KeyType.LAYER_SWITCH)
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
            .height(52.dp)
            .pointerInput(key.id, longPressHint, generation, dimmed, hapticsEnabled) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (dimmed) return@awaitEachGesture
                    down.consume()
                    pressed = true
                    var longJob: Job? = null
                    var repeatJob: Job? = null
                    try {
                        when {
                            key.type == KeyType.SHIFT -> {
                                if (hapticsEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                var longPressed = false
                                longJob = scope.launch {
                                    delay(LONG_PRESS_MS)
                                    longPressed = true
                                    if (hapticsEnabled) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    currentOnShiftLongPress()
                                }
                                waitForUpOrCancellation()
                                if (!longPressed) currentOnKeyPress(key)
                            }
                            key.type == KeyType.BACKSPACE -> {
                                if (hapticsEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                currentOnKeyPress(key)
                                repeatJob = scope.launch {
                                    delay(KeyboardController.BACKSPACE_REPEAT_DELAY_MS)
                                    while (isActive) {
                                        currentOnBackspaceRepeat()
                                        delay(KeyboardController.BACKSPACE_REPEAT_INTERVAL_MS)
                                    }
                                }
                                waitForUpOrCancellation()
                            }
                            key.type == KeyType.SPACE -> {
                                if (hapticsEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                var held = false
                                longJob = scope.launch {
                                    delay(LONG_PRESS_MS)
                                    held = true
                                    if (hapticsEnabled) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    currentOnShowKeyboardPicker()
                                }
                                if (waitForUpOrCancellation() != null && !held) currentOnKeyPress(key)
                            }
                            key.type == KeyType.GLOBE -> {
                                if (hapticsEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                var held = false
                                longJob = scope.launch {
                                    delay(LONG_PRESS_MS)
                                    held = true
                                    if (hapticsEnabled) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    currentOnShowKeyboardPicker()
                                }
                                if (waitForUpOrCancellation() != null && !held) currentOnGlobeTap()
                            }
                            isCommaOrAt -> {
                                if (hapticsEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                var held = false
                                longJob = scope.launch {
                                    delay(LONG_PRESS_MS)
                                    held = true
                                    pressed = false
                                    if (hapticsEnabled) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    currentOnOpenEmoji()
                                }
                                if (waitForUpOrCancellation() != null && !held) currentOnKeyPress(key)
                            }
                            else -> {
                                if (hapticsEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                if (longPressOptions.isEmpty()) {
                                    if (waitForUpOrCancellation() != null) currentOnKeyPress(key)
                                } else {
                                    var held = false
                                    longJob = scope.launch {
                                        delay(LONG_PRESS_MS)
                                        held = true
                                        pressed = false
                                        if (hapticsEnabled) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                        if (longPressOptions.length == 1) {
                                            currentOnKeyPress(textKey(longPressOptions))
                                        } else {
                                            currentOnVariants(longPressOptions)
                                        }
                                    }
                                    if (waitForUpOrCancellation() != null && !held) currentOnKeyPress(key)
                                }
                            }
                        }
                    } finally {
                        // pointerInput restarts (key/hint/dim/haptics change) cancel the
                        // gesture here: stop the long-press and repeat jobs so a
                        // held backspace can never keep deleting forever.
                        longJob?.cancel()
                        repeatJob?.cancel()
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
                            onLongClick("Switch keyboard") {
                                currentOnShowKeyboardPicker()
                                true
                            }
                        key.type == KeyType.SHIFT ->
                            onLongClick("Caps lock") {
                                currentOnShiftLongPress()
                                true
                            }
                        isCommaOrAt ->
                            onLongClick("Open emoji") {
                                currentOnOpenEmoji()
                                true
                            }
                        longPressOptions.length == 1 ->
                            onLongClick("Insert $longPressOptions") {
                                currentOnKeyPress(textKey(longPressOptions))
                                true
                            }
                        longPressOptions.length > 1 ->
                            onLongClick("Show variants") {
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
                .height(50.dp)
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
                    val label = if (isShifted) KeyboardLayouts.applyShiftToLabel(key.label) else key.label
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
        if (pressed && key.type == KeyType.TEXT) {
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
                        text = if (isShifted) KeyboardLayouts.applyShiftToLabel(key.label) else key.label,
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
