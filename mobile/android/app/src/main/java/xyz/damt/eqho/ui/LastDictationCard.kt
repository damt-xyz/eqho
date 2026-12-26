package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.dateLocale
import xyz.damt.eqho.i18n.datePattern
import xyz.damt.eqho.i18n.tr
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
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
        today.minusDays(1) -> tr("Yesterday")
        else -> time.format(DateTimeFormatter.ofPattern(datePattern("MMMd", "MMM d"), locale))
    }
}

/** The last dictation, read again when Eqho opens and after each new one. Null before the first, or when turned off. */
@Composable
internal fun rememberLastDictation(
    enabled: Boolean,
    historyRepository: EqhoHistoryRepository,
    stats: DictationStats
): HistoryEntry? {
    val context = LocalContext.current
    var entry by remember { mutableStateOf<HistoryEntry?>(null) }
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes += 1 }
    LaunchedEffect(enabled, stats, resumes) {
        if (!enabled) {
            entry = null
            return@LaunchedEffect
        }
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
    return entry
}

/**
 * The start of the last dictation with a Copy button, for when the text did not land where it
 * should. The lower part of the scratchpad card; a tap shows the whole text.
 */
@Composable
internal fun LastDictationRow(entry: HistoryEntry) {
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val colors = LocalEqhoColors.current
    var expanded by remember(entry.ts) { mutableStateOf(false) }
    var isLong by remember(entry.ts) { mutableStateOf(false) }
    var copied by remember(entry.ts) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPIED_MS)
            copied = false
        }
    }
    val whole = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val navBar = with(LocalDensity.current) {
        NAV_BAR_ROOM.toPx() + WindowInsets.navigationBars.getBottom(this)
    }
    LaunchedEffect(expanded) {
        if (expanded) {
            // The page can only scroll that far once the card has grown.
            delay(CARD_GROWS_MS)
            whole.bringIntoView(Rect(0f, 0f, size.width.toFloat(), size.height + navBar))
        }
    }
    val copyButton = @Composable {
        EqhoSecondaryButton(
            text = if (copied) tr("Copied") else tr("Copy"),
            compact = true,
            onClick = {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CLICK)
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.setPrimaryClip(ClipData.newPlainText("Eqho", entry.text))
                copied = true
            }
        )
    }

    val time = lastDictationTime(entry.ts, LocalDate.now(), ZoneId.systemDefault(), dateLocale())
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(whole)
            .onSizeChanged { size = it }
            .clickable(
                enabled = isLong,
                onClickLabel = if (expanded) tr("Show less") else tr("Show more"),
                role = Role.Button
            ) { expanded = !expanded }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.End
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = tr("Last dictation · {0}", time),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    style = EqhoTextStyles.TabularParagraph
                )
                Text(
                    text = entry.text.trim(),
                    color = colors.text,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    style = EqhoTextStyles.Spoken,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!expanded) isLong = it.hasVisualOverflow }
                )
            }
            if (!expanded) copyButton()
        }
        // The whole text gets the full width, with Copy below it.
        if (expanded) copyButton()
    }
}

private const val HISTORY_SAVE_MS = 400L
private const val COPIED_MS = 1500L
private const val CARD_GROWS_MS = 300L

/** What the navigation bar at the bottom covers, above the bar of the phone itself. */
private val NAV_BAR_ROOM = 92.dp
