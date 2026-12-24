package xyz.damt.eqho.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import xyz.damt.eqho.data.DictationStats
import xyz.damt.eqho.data.EqhoHistoryRepository
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.data.TranscribedFileEntry
import xyz.damt.eqho.data.TranscribedFileStore
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors

/** The newest entry that was spoken, not one that came from an audio file. */
internal fun lastDictation(entries: List<HistoryEntry>, archive: List<TranscribedFileEntry>): HistoryEntry? =
    entries.sortedByDescending { it.ts }
        .firstOrNull { it.text.isNotBlank() && !historyEntryIsFromAudioFile(it, archive) }

/** `14:32` for today, then `Yesterday`, then the date. */
internal fun lastDictationTime(ts: Double, today: LocalDate, zone: ZoneId, locale: Locale): String {
    val time = Instant.ofEpochMilli((ts * 1000.0).toLong()).atZone(zone)
    return when (time.toLocalDate()) {
        today -> time.format(DateTimeFormatter.ofPattern("HH:mm", locale))
        today.minusDays(1) -> "Yesterday"
        else -> time.format(DateTimeFormatter.ofPattern("MMM d", locale))
    }
}

/**
 * The start of the last dictation with a Copy button, for when the text did not land where it
 * should. Nothing is shown before the first dictation. Tapping the card opens History.
 */
@Composable
internal fun LastDictationCard(
    historyRepository: EqhoHistoryRepository,
    stats: DictationStats,
    onOpenHistory: () -> Unit
) {
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val colors = LocalEqhoColors.current
    var entry by remember { mutableStateOf<HistoryEntry?>(null) }
    var resumes by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes += 1 }

    LaunchedEffect(stats, resumes) {
        // The numbers are saved a moment before the text.
        if (entry != null) delay(HISTORY_SAVE_MS)
        entry = withContext(Dispatchers.IO) {
            runCatching {
                lastDictation(
                    historyRepository.readAll(),
                    TranscribedFileStore(File(context.filesDir, TranscribedFileStore.FILE_NAME)).readAll()
                )
            }.getOrNull()
        }
    }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPIED_MS)
            copied = false
        }
    }

    val shown = entry ?: return
    val shape = RoundedCornerShape(12.dp)
    val time = lastDictationTime(shown.ts, LocalDate.now(), ZoneId.systemDefault(), Locale.getDefault())
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(0.8.dp, colors.borderSubtle, shape)
            .clickable(onClickLabel = "Open History", role = Role.Button, onClick = onOpenHistory)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = "Last dictation · $time",
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                style = EqhoTextStyles.TabularParagraph
            )
            Text(
                text = shown.text.trim(),
                color = colors.text,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        EqhoSecondaryButton(
            text = if (copied) "Copied" else "Copy",
            compact = true,
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CLICK)
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.setPrimaryClip(ClipData.newPlainText("Eqho", shown.text))
                copied = true
            }
        )
    }
}

private const val HISTORY_SAVE_MS = 400L
private const val COPIED_MS = 1500L
