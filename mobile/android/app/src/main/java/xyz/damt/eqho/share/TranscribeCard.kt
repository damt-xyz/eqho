package xyz.damt.eqho.share

import xyz.damt.eqho.i18n.tr
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.ChevronDirection
import xyz.damt.eqho.ui.EqhoChevronIcon
import xyz.damt.eqho.ui.EqhoCloseIcon
import xyz.damt.eqho.ui.EqhoHaptics
import xyz.damt.eqho.ui.EqhoLinearProgressBar
import xyz.damt.eqho.ui.EqhoNeutralButton
import xyz.damt.eqho.ui.EqhoPrimaryButton
import xyz.damt.eqho.ui.EqhoSecondaryButton
import xyz.damt.eqho.ui.EqhoWaveformIcon
import xyz.damt.eqho.ui.KeepScreenOn
import xyz.damt.eqho.ui.LocalEqhoHapticsEnabled
import xyz.damt.eqho.ui.formatAudioFileDurationLabel
import xyz.damt.eqho.ui.shareTranscript
import xyz.damt.eqho.ui.status.HeaderCircleButton

/** The list to pick from when the card was opened from a WhatsApp chat. */
internal class VoiceNotePicker(
    val rows: List<VoiceNoteRow>?,
    val onOpen: (VoiceNoteRow) -> Unit,
    val onBack: () -> Unit
)

internal fun cardTitle(state: TranscribeCardState): String = when {
    state.blocked == CardBlock.NO_MODEL -> tr("Finish setup first")
    state.blocked == CardBlock.QUOTA -> tr("Free minutes used up")
    state.working && state.notes.size > 1 ->
        tr("Transcribing {0} of {1}", state.notes.count { it.done } + 1, state.notes.size)
    state.working -> tr("Transcribing")
    else -> tr("Transcript")
}

/** Length and language, once Eqho knows them: "0:32 · Croatian". */
internal fun noteDetails(note: SharedNote): String? =
    if (!note.done || note.error != null) null
    else listOfNotNull(formatAudioFileDurationLabel(note.durationSeconds), note.languageName).joinToString(" · ")

@Composable
internal fun TranscribeCard(
    state: TranscribeCardState,
    picker: VoiceNotePicker?,
    onOpenApp: (CardBlock) -> Unit,
    onClosed: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    val close = { shown.targetState = false }
    LaunchedEffect(shown.isIdle, shown.currentState) {
        if (shown.isIdle && !shown.currentState && !shown.targetState) onClosed()
    }
    val choosing = picker != null && state.notes.isEmpty()
    BackHandler { if (picker != null && !choosing) picker.onBack() else close() }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(visibleState = shown, enter = fadeIn(), exit = fadeOut()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = close
                    )
                    // The X closes the card for screen readers.
                    .clearAndSetSemantics { }
            )
        }
        AnimatedVisibility(
            visibleState = shown,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut()
        ) {
            Surface(
                modifier = Modifier
                    .systemBarsPadding()
                    .padding(12.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = colors.surface,
                border = BorderStroke(0.8.dp, colors.border)
            ) {
                if (picker != null && choosing) {
                    VoiceNoteList(rows = picker.rows, onOpen = picker.onOpen, onClose = close)
                } else {
                    CardContent(state = state, onBack = picker?.onBack, onOpenApp = onOpenApp, onClose = close)
                }
            }
        }
    }
}

@Composable
private fun CardContent(
    state: TranscribeCardState,
    onBack: (() -> Unit)?,
    onOpenApp: (CardBlock) -> Unit,
    onClose: () -> Unit
) {
    val colors = LocalEqhoColors.current
    KeepScreenOn(state.working)
    Column(modifier = Modifier.animateContentSize().padding(bottom = 16.dp)) {
        CardHeader(
            title = cardTitle(state),
            caption = state.notes.singleOrNull()?.let(::noteDetails),
            onBack = onBack,
            onClose = onClose
        )

        if (state.working) {
            val bar = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
            val progress = state.progress
            if (progress != null && progress > 0.02f) {
                EqhoLinearProgressBar(progressFraction = progress, modifier = bar)
            } else {
                LinearProgressIndicator(
                    modifier = bar.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = colors.accentLine,
                    trackColor = colors.surfaceTertiary
                )
            }
        }

        NoteList(state)

        state.blocked?.let { block ->
            Text(
                text = when (block) {
                    CardBlock.NO_MODEL -> tr("Eqho needs a speech model before it can read voice notes.")
                    CardBlock.QUOTA -> tr("Unlock Eqho once, or wait until your free minutes come back.")
                },
                color = colors.textMuted,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            EqhoPrimaryButton(
                text = if (block == CardBlock.NO_MODEL) tr("Open Eqho") else tr("See options"),
                onClick = { onOpenApp(block) },
                modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()
            )
        }

        if (!state.working && state.blocked == null && state.finishedText.isNotEmpty()) {
            CardActions(state.finishedText)
        }
    }
}

@Composable
private fun CardHeader(title: String, caption: String?, onBack: (() -> Unit)?, onClose: () -> Unit) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (onBack == null) 20.dp else 10.dp, end = 10.dp, top = 14.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            HeaderCircleButton(contentDescription = tr("Back to voice notes"), onClick = onBack) {
                EqhoChevronIcon(tint = colors.textMuted, direction = ChevronDirection.LEFT, size = 18.dp)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                }
            )
            caption?.let { CardCaption(it) }
        }
        HeaderCircleButton(contentDescription = tr("Close"), onClick = onClose) {
            EqhoCloseIcon(tint = colors.textMuted)
        }
    }
}

@Composable
private fun VoiceNoteList(rows: List<VoiceNoteRow>?, onOpen: (VoiceNoteRow) -> Unit, onClose: () -> Unit) {
    val colors = LocalEqhoColors.current
    Column(modifier = Modifier.animateContentSize().padding(bottom = 10.dp)) {
        CardHeader(title = tr("Which voice note?"), caption = tr("Newest from WhatsApp"), onBack = null, onClose = onClose)
        if (rows == null) return@Column
        if (rows.isEmpty()) {
            Text(
                text = tr("Eqho found no voice notes."),
                color = colors.textMuted,
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
            )
            return@Column
        }
        Column(
            modifier = Modifier
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.45f).dp)
                .verticalScroll(rememberScrollState())
        ) {
            rows.forEachIndexed { index, row ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        thickness = 0.8.dp,
                        color = colors.borderSubtle
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onOpen(row) }
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EqhoWaveformIcon(tint = if (row.saved == null) colors.accentLine else colors.textSubtle, size = 20.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = row.time, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        row.saved?.let {
                            Text(
                                text = it.text,
                                color = colors.textMuted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                style = EqhoTextStyles.Spoken,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    row.durationSeconds?.let { CardCaption(formatAudioFileDurationLabel(it)) }
                }
            }
        }
    }
}

@Composable
private fun NoteList(state: TranscribeCardState) {
    val colors = LocalEqhoColors.current
    val visible = state.notes.withIndex().filter { it.value.text.isNotBlank() || it.value.error != null }
    if (visible.isEmpty()) return
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.5f).dp
    SelectionContainer {
        Column(
            modifier = Modifier
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            visible.forEachIndexed { row, (index, note) ->
                if (row > 0) HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (state.notes.size > 1) {
                        CardCaption(listOfNotNull("${index + 1}", noteDetails(note)).joinToString(" · "))
                    }
                    Text(
                        text = note.error ?: note.text,
                        color = if (note.error != null) colors.error else colors.text,
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                        style = if (note.error != null) EqhoTextStyles.Base else EqhoTextStyles.Spoken
                    )
                }
            }
        }
    }
}

@Composable
private fun CardActions(text: String) {
    val context = LocalContext.current
    val haptics = LocalEqhoHapticsEnabled.current
    // White until it is used, then blue. "Copied" stays for as long as this text is open.
    var copied by remember(text) { mutableStateOf(false) }
    val copy = {
        EqhoHaptics.perform(context, haptics, EqhoHaptics.Pattern.CONFIRM)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Eqho transcript", text))
        copied = true
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        EqhoSecondaryButton(
            text = tr("Share"),
            onClick = { shareTranscript(context, text) },
            modifier = Modifier.weight(1f)
        )
        val size = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
        if (copied) {
            EqhoPrimaryButton(text = tr("Copied"), onClick = copy, modifier = size)
        } else {
            EqhoNeutralButton(text = tr("Copy"), onClick = copy, modifier = size)
        }
    }
}

@Composable
private fun CardCaption(text: String) {
    Text(text = text, color = LocalEqhoColors.current.textSubtle, fontSize = 13.sp)
}
