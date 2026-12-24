package xyz.damt.eqho.share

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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.EqhoCloseIcon
import xyz.damt.eqho.ui.EqhoHaptics
import xyz.damt.eqho.ui.EqhoLinearProgressBar
import xyz.damt.eqho.ui.EqhoPrimaryButton
import xyz.damt.eqho.ui.EqhoSecondaryButton
import xyz.damt.eqho.ui.LocalEqhoHapticsEnabled
import xyz.damt.eqho.ui.formatAudioFileDurationLabel
import xyz.damt.eqho.ui.shareTranscript
import xyz.damt.eqho.ui.status.HeaderCircleButton

internal fun cardTitle(state: TranscribeCardState): String = when {
    state.blocked == CardBlock.NO_MODEL -> "Finish setup first"
    state.blocked == CardBlock.QUOTA -> "Free minutes used up"
    state.working && state.notes.size > 1 ->
        "Transcribing ${state.notes.count { it.done } + 1} of ${state.notes.size}"
    state.working -> "Transcribing"
    else -> "Transcript"
}

/** Length and language, once Eqho knows them: "0:32 · Croatian". */
internal fun noteDetails(note: SharedNote): String? =
    if (!note.done || note.error != null) null
    else listOfNotNull(formatAudioFileDurationLabel(note.durationSeconds), note.languageName).joinToString(" · ")

@Composable
internal fun TranscribeCard(
    state: TranscribeCardState,
    onOpenApp: (CardBlock) -> Unit,
    onClosed: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    val close = { shown.targetState = false }
    LaunchedEffect(shown.isIdle, shown.currentState) {
        if (shown.isIdle && !shown.currentState && !shown.targetState) onClosed()
    }
    BackHandler(onBack = close)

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
                CardContent(state = state, onOpenApp = onOpenApp, onClose = close)
            }
        }
    }
}

@Composable
private fun CardContent(state: TranscribeCardState, onOpenApp: (CardBlock) -> Unit, onClose: () -> Unit) {
    val colors = LocalEqhoColors.current
    Column(modifier = Modifier.animateContentSize().padding(bottom = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 14.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = cardTitle(state),
                    color = colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    }
                )
                state.notes.singleOrNull()?.let(::noteDetails)?.let { CardCaption(it) }
            }
            HeaderCircleButton(contentDescription = "Close", onClick = onClose) {
                EqhoCloseIcon(tint = colors.textMuted)
            }
        }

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
                    CardBlock.NO_MODEL -> "Eqho needs a speech model before it can read voice notes."
                    CardBlock.QUOTA -> "Unlock Eqho once, or wait until your free minutes come back."
                },
                color = colors.textMuted,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            EqhoPrimaryButton(
                text = if (block == CardBlock.NO_MODEL) "Open Eqho" else "See options",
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
                        lineHeight = 23.sp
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
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600L)
            copied = false
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        EqhoSecondaryButton(
            text = "Share",
            onClick = { shareTranscript(context, text) },
            modifier = Modifier.weight(1f)
        )
        EqhoPrimaryButton(
            text = if (copied) "Copied" else "Copy",
            onClick = {
                EqhoHaptics.perform(context, haptics, EqhoHaptics.Pattern.CONFIRM)
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Eqho transcript", text))
                copied = true
            },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CardCaption(text: String) {
    Text(text = text, color = LocalEqhoColors.current.textSubtle, fontSize = 13.sp)
}
