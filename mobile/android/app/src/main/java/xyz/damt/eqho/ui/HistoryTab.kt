package xyz.damt.eqho.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.damt.eqho.data.EqhoHistoryRepository
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.data.TranscribedFileEntry
import xyz.damt.eqho.data.TranscribedFileStore
import xyz.damt.eqho.theme.EqhoSegmentedControl
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private fun formatShortClockTime(entry: HistoryEntry): String {
    val ms = (entry.ts * 1000.0).toLong()
    if (ms <= 0L) return entry.formattedTime
    return runCatching {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(ms))
    }.getOrDefault(entry.formattedTime)
}

/** Short clock time for the History meta line (`14:32`). */
private fun formatHistoryClockTime(entry: HistoryEntry): String {
    val ms = (entry.ts * 1000.0).toLong()
    if (ms <= 0L) return entry.formattedTime
    return runCatching {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
    }.getOrDefault(entry.formattedTime)
}

/** Duration label for the History meta line (`6 s`). */
private fun formatHistoryDuration(entry: HistoryEntry): String =
    "${Math.round(entry.durationSeconds)} s"

private fun historyLanguageName(code: String): String =
    EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[code.trim().lowercase(Locale.ROOT)]
        ?: languageCodeTag(code)

/**
 * Language label for the History meta line, or null when the entry has no usable
 * language: a blank code or [HistoryEntry.UNKNOWN_LANG] (stored when Auto-detect
 * could not detect one) shows no language at all — never a wrong "English".
 */
internal fun historyEntryLanguageLabel(code: String): String? =
    code.trim()
        .takeIf { it.isNotEmpty() && !HistoryEntry.isUnknownLang(it) }
        ?.let { historyLanguageName(it) }

/**
 * True when [entry] was produced by the Transcribe tab from a local audio file.
 * `HistoryEntry` persists no source, so the match goes through the Transcribe
 * tab's file archive: same transcript text, same model and the same duration
 * (within 0.5 s).
 */
internal fun historyEntryIsFromAudioFile(
    entry: HistoryEntry,
    archive: List<TranscribedFileEntry>
): Boolean = archive.any { file ->
    file.text.trim() == entry.text.trim() &&
        file.modelKey.trim().equals(entry.model.trim(), ignoreCase = true) &&
        abs(file.durationSeconds - entry.durationSeconds) < 0.5
}

/**
 * Delivery method label shown at the right of the meta line: "Audio file" for
 * entries transcribed from audio files, otherwise the paste outcome.
 */
internal fun historyDeliveryLabel(entry: HistoryEntry, isFromAudioFile: Boolean): String = when {
    isFromAudioFile -> "Audio file"
    entry.pasteFailed -> "Copied"
    else -> "Auto-inserted"
}

@Composable
fun HistoryTab(
    historyRepository: EqhoHistoryRepository,
    historyTrashDays: Int
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var showingTrash by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedDateName by rememberSaveable { mutableStateOf(HistoryDateFilter.ANY_TIME.name) }
    var selectedRangeStartMs by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedRangeEndMs by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedSourceName by rememberSaveable { mutableStateOf(HistorySourceFilter.ALL.name) }
    var selectedLengthName by rememberSaveable { mutableStateOf(HistoryLengthFilter.ANY.name) }
    var selectedLanguagesCsv by rememberSaveable { mutableStateOf("") }
    var selectedSortName by rememberSaveable { mutableStateOf(HistorySortOrder.NEWEST.name) }
    var reloadGeneration by remember { mutableIntStateOf(0) }

    var allActiveEntries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var trashEntries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    // Transcribe-tab file archive; used to mark History entries that came from
    // audio files. Same store file MainActivity wires into AudioFileTranscriber.
    var transcribedFiles by remember { mutableStateOf<List<TranscribedFileEntry>>(emptyList()) }
    var copiedEntryTs by remember { mutableStateOf<Double?>(null) }
    var showEmptyTrashDialog by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }

    val filterState = remember(
        selectedDateName,
        selectedRangeStartMs,
        selectedRangeEndMs,
        selectedSourceName,
        selectedLengthName,
        selectedLanguagesCsv,
        selectedSortName
    ) {
        HistoryFilterState(
            date = runCatching { HistoryDateFilter.valueOf(selectedDateName) }
                .getOrDefault(HistoryDateFilter.ANY_TIME),
            dateRangeStartMs = selectedRangeStartMs,
            dateRangeEndMs = selectedRangeEndMs,
            languages = selectedLanguagesCsv
                .split(',')
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }
                .toSet(),
            source = runCatching { HistorySourceFilter.valueOf(selectedSourceName) }
                .getOrDefault(HistorySourceFilter.ALL),
            length = runCatching { HistoryLengthFilter.valueOf(selectedLengthName) }
                .getOrDefault(HistoryLengthFilter.ANY),
            sort = runCatching { HistorySortOrder.valueOf(selectedSortName) }
                .getOrDefault(HistorySortOrder.NEWEST)
        )
    }

    fun applyFilterState(next: HistoryFilterState) {
        selectedDateName = next.date.name
        selectedRangeStartMs = next.dateRangeStartMs
        selectedRangeEndMs = next.dateRangeEndMs
        selectedSourceName = next.source.name
        selectedLengthName = next.length.name
        selectedLanguagesCsv = next.languages.sorted().joinToString(",")
        selectedSortName = next.sort.name
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                reloadGeneration += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(reloadGeneration) {
        val (all, trash, files) = withContext(Dispatchers.IO) {
            Triple(
                historyRepository.readAll(),
                historyRepository.readTrash(),
                TranscribedFileStore(File(context.filesDir, TranscribedFileStore.FILE_NAME)).readAll()
            )
        }
        allActiveEntries = all
        trashEntries = trash
        transcribedFiles = files
    }

    val visibleEntries = remember(allActiveEntries, searchQuery, filterState) {
        sortHistoryEntries(
            filterHistoryEntries(
                entries = allActiveEntries,
                query = searchQuery,
                filter = filterState
            ),
            filterState.sort
        )
    }

    val languageOptions = remember(allActiveEntries, filterState.languages) {
        extractHistoryLanguageOptions(
            entries = allActiveEntries,
            selectedLanguages = filterState.languages
        )
    }

    LaunchedEffect(copiedEntryTs) {
        if (copiedEntryTs != null) {
            delay(1500)
            copiedEntryTs = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 16.dp, end = 16.dp, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!showingTrash) {
            // Search field (redesign spec section 6)
            HistorySearchField(
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it }
            )

            // Chip row: Filters button (with count badge) followed by quick chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HistoryFiltersButton(
                    activeCount = filterState.activeFilterCount,
                    onClick = {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        showFilterSheet = true
                    }
                )
                HistoryQuickChip(
                    label = "Today",
                    selected = filterState.date == HistoryDateFilter.TODAY,
                    onClick = {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        applyFilterState(
                            filterState.copy(
                                date = if (filterState.date == HistoryDateFilter.TODAY) {
                                    HistoryDateFilter.ANY_TIME
                                } else {
                                    HistoryDateFilter.TODAY
                                },
                                dateRangeStartMs = null,
                                dateRangeEndMs = null
                            )
                        )
                    }
                )
                HistoryQuickChip(
                    label = "Keyboard",
                    selected = filterState.source == HistorySourceFilter.KEYBOARD,
                    onClick = {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        applyFilterState(
                            filterState.copy(
                                source = if (filterState.source == HistorySourceFilter.KEYBOARD) {
                                    HistorySourceFilter.ALL
                                } else {
                                    HistorySourceFilter.KEYBOARD
                                }
                            )
                        )
                    }
                )
                HistoryQuickChip(
                    label = "Audio",
                    selected = filterState.source == HistorySourceFilter.AUDIO_FILES,
                    onClick = {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        applyFilterState(
                            filterState.copy(
                                source = if (filterState.source == HistorySourceFilter.AUDIO_FILES) {
                                    HistorySourceFilter.ALL
                                } else {
                                    HistorySourceFilter.AUDIO_FILES
                                }
                            )
                        )
                    }
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "history_section_label") {
                    EqhoSectionLabel(
                        text = if (filterState.date == HistoryDateFilter.ANY_TIME) {
                            "All time"
                        } else {
                            filterState.date.label
                        },
                        modifier = Modifier.padding(bottom = 0.dp)
                    )
                }

                if (visibleEntries.isEmpty()) {
                    item(key = "history_empty") {
                        EmptyHistoryCard(
                            message = when {
                                allActiveEntries.isEmpty() -> "No dictations yet."
                                filterState.hasActiveFilters && searchQuery.isBlank() -> "No matching transcripts."
                                else -> "No matches found."
                            },
                            actionLabel = if (filterState.hasActiveFilters) "Clear filters" else null,
                            onAction = if (filterState.hasActiveFilters) {
                                { applyFilterState(HistoryFilterState()) }
                            } else {
                                null
                            }
                        )
                    }
                } else {
                    item(key = "history_list") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surface,
                            border = BorderStroke(0.8.dp, colors.borderSubtle)
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                visibleEntries.forEachIndexed { idx, entry ->
                                    key(entry.ts) {
                                        if (idx > 0) {
                                            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                                        }
                                        HistoryListItem(
                                            entry = entry,
                                            isFromAudioFile = historyEntryIsFromAudioFile(entry, transcribedFiles),
                                            isCopied = copiedEntryTs == entry.ts,
                                            onCopy = {
                                                val clipboard =
                                                    context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                clipboard?.setPrimaryClip(
                                                    ClipData.newPlainText("Eqho Transcript", entry.text)
                                                )
                                                copiedEntryTs = entry.ts
                                            },
                                            onShare = { shareTranscript(context, entry.text) },
                                            onMoveToTrash = {
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        historyRepository.moveToTrash(entry.ts)
                                                    }
                                                    reloadGeneration += 1
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Footer: local-storage note + Recently deleted link, as a list item directly
                // under the last card (before the floating-nav spacer), so the floating nav
                // pill can never cover it.
                item(key = "history_footer") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp, start = 2.dp, end = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Stored only on this phone",
                            color = colors.textSubtle,
                            fontSize = 12.sp
                        )
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    showingTrash = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Recently deleted (${trashEntries.size})",
                                color = colors.textMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                item(key = "floating_nav_spacer") {
                    Spacer(modifier = Modifier.navigationBarsPadding().height(92.dp))
                }
            }
        } else {
            // Trash toolbar (pre-redesign view, kept)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                EqhoSecondaryButton(
                    text = "Back",
                    onClick = { showingTrash = false },
                    leadingIcon = {
                        PhIcon(glyph = PhosphorGlyph.CARET_LEFT, tint = colors.text, size = 13.dp)
                    }
                )
                if (trashEntries.isNotEmpty()) {
                    EqhoSecondaryButton(
                        text = "Empty Trash",
                        onClick = { showEmptyTrashDialog = true },
                        textColor = colors.error
                    )
                }
            }

            Text(
                text = if (historyTrashDays > 0) "Auto-clears after $historyTrashDays days" else "Auto-clear off",
                color = colors.textSubtle,
                fontSize = 11.sp
            )

            if (trashEntries.isEmpty()) {
                EmptyHistoryCard(message = "Trash is empty.")
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    items(trashEntries, key = { it.ts }) { entry ->
                        TrashHistoryCard(
                            entry = entry,
                            onRestore = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        historyRepository.restoreFromTrash(entry.ts)
                                    }
                                    reloadGeneration += 1
                                }
                            },
                            onDeletePermanently = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        historyRepository.deletePermanently(entry.ts)
                                    }
                                    reloadGeneration += 1
                                }
                            }
                        )
                    }
                    item(key = "floating_nav_trash_spacer") {
                        Spacer(modifier = Modifier.navigationBarsPadding().height(92.dp))
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        HistoryFiltersSheet(
            initialFilter = filterState,
            allEntries = allActiveEntries,
            searchQuery = searchQuery,
            languageOptions = languageOptions,
            onDismiss = { showFilterSheet = false },
            onApply = { updated ->
                applyFilterState(updated)
                showFilterSheet = false
            }
        )
    }

    if (showEmptyTrashDialog) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashDialog = false },
            containerColor = colors.surface,
            tonalElevation = 0.dp,
            shape = RoundedCornerShape(12.dp),
            title = {
                Text(
                    text = "Empty Trash?",
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Delete ${trashEntries.size} item(s) permanently?",
                    color = colors.textMuted,
                    fontSize = 13.sp
                )
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashDialog = false }) {
                    Text("Cancel", color = colors.textMuted, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmptyTrashDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                historyRepository.emptyTrash()
                            }
                            reloadGeneration += 1
                        }
                    }
                ) {
                    Text(
                        text = "Delete forever",
                        color = colors.error,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }
}

@Composable
private fun HistorySearchField(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        color = colors.surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(0.8.dp, colors.borderSubtle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            EqhoSearchIcon(tint = colors.textSubtle, size = 16.dp)
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (searchQuery.isEmpty()) {
                    Text(
                        text = "Search your dictations",
                        color = colors.textSubtle,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    textStyle = EqhoTextStyles.Base.copy(color = colors.text, fontSize = 14.sp),
                    cursorBrush = SolidColor(colors.accentLine),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (searchQuery.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            onSearchQueryChange("")
                        }
                        .semantics { contentDescription = "Clear search" },
                    contentAlignment = Alignment.Center
                ) {
                    EqhoCloseIcon(tint = colors.textMuted, size = 14.dp)
                }
            }
        }
    }
}

/**
 * Filters chip-row starter button (redesign spec section 6): Phosphor funnel,
 * `Filters` label and a small grey count badge for active filters.
 */
@Composable
private fun HistoryFiltersButton(
    activeCount: Int,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .height(32.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.surfaceTertiary)
                .border(0.8.dp, colors.border, RoundedCornerShape(999.dp))
                .padding(start = 11.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            EqhoFilterIcon(tint = colors.text, size = 15.dp)
            Text(
                text = "Filters",
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            if (activeCount > 0) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 18.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.textMuted)
                        .padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (activeCount > 99) "99+" else activeCount.toString(),
                        color = colors.canvas,
                        fontSize = 11.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/** Quick filter chip (Today, Keyboard, Audio). 48 dp touch target, 32 dp visual pill. */
@Composable
private fun HistoryQuickChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (selected) colors.surfaceTertiary else Color.Transparent)
                .border(
                    1.dp,
                    if (selected) colors.textSubtle else colors.border,
                    RoundedCornerShape(999.dp)
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = if (selected) colors.text else colors.textMuted,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

/** Choice chip inside the Filters sheet. 48 dp touch target around the pill. */
@Composable
private fun HistorySheetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (selected) colors.surfaceTertiary else Color.Transparent)
                .border(
                    1.dp,
                    if (selected) colors.textSubtle else colors.borderSubtle,
                    RoundedCornerShape(999.dp)
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = if (selected) colors.text else colors.textMuted,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FilterSectionHeading(title: String) {
    val colors = LocalEqhoColors.current
    Text(
        text = title.uppercase(Locale.ROOT),
        color = colors.textMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.65.sp
    )
}

/**
 * Filters bottom sheet (redesign spec section 6): Date, Source, Language, Length,
 * Sort by, and equal-width Reset / "Show N results" buttons.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun HistoryFiltersSheet(
    initialFilter: HistoryFilterState,
    allEntries: List<HistoryEntry>,
    searchQuery: String,
    languageOptions: List<HistoryLanguageOption>,
    onDismiss: () -> Unit,
    onApply: (HistoryFilterState) -> Unit
) {
    val colors = LocalEqhoColors.current
    var draft by remember(initialFilter) { mutableStateOf(initialFilter) }
    var showLanguagePicker by remember { mutableStateOf(false) }
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }
    var pendingRangeStartMs by remember { mutableStateOf<Long?>(null) }

    val matchingCount = remember(allEntries, searchQuery, draft) {
        filterHistoryEntries(
            entries = allEntries,
            query = searchQuery,
            filter = draft
        ).size
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 12.dp)
        ) {
            // Handle
            Box(
                modifier = Modifier
                    .padding(bottom = 12.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.borderSubtle)
                    .align(Alignment.CenterHorizontally)
            )

            // Header: "Filters" (Reset stays in the bottom action pair only)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Filters",
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            val sectionsScrollState = rememberScrollState()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .verticalScroll(sectionsScrollState),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Date
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FilterSectionHeading("Date")
                    // 5 chips, 3 per row: 3 + 2, never a lone chip on the last row.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                        maxItemsInEachRow = 3
                    ) {
                        HistoryDateFilter.entries.forEach { option ->
                            HistorySheetChip(
                                label = option.label,
                                selected = draft.date == option,
                                onClick = {
                                    if (option == HistoryDateFilter.PICK_DATES) {
                                        showStartDatePicker = true
                                    } else {
                                        draft = draft.copy(
                                            date = option,
                                            dateRangeStartMs = null,
                                            dateRangeEndMs = null
                                        )
                                    }
                                }
                            )
                        }
                    }
                }

                // Source
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FilterSectionHeading("Source")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        listOf(
                            HistorySourceFilter.FLOATING_BUTTON,
                            HistorySourceFilter.KEYBOARD,
                            HistorySourceFilter.AUDIO_FILES
                        ).forEach { option ->
                            HistorySheetChip(
                                label = option.label,
                                selected = draft.source == option,
                                onClick = {
                                    draft = draft.copy(
                                        source = if (draft.source == option) {
                                            HistorySourceFilter.ALL
                                        } else {
                                            option
                                        }
                                    )
                                }
                            )
                        }
                    }
                }

                // Language (select)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterSectionHeading("Language")
                    val selectedLanguageName = draft.languages
                        .singleOrNull()
                        ?.let { code ->
                            languageOptions.firstOrNull { it.code == code }?.displayName
                                ?: historyLanguageName(code)
                        }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showLanguagePicker = true },
                        shape = RoundedCornerShape(8.dp),
                        color = colors.surfaceTertiary,
                        border = BorderStroke(0.8.dp, colors.border)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = selectedLanguageName ?: "All languages",
                                color = colors.text,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            EqhoChevronIcon(
                                tint = colors.textMuted,
                                direction = ChevronDirection.DOWN,
                                size = 12.dp
                            )
                        }
                    }
                }

                // Length
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FilterSectionHeading("Length")
                    // 4 chips, 2 per row: 2 + 2, never a lone chip on the last row.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                        maxItemsInEachRow = 2
                    ) {
                        HistoryLengthFilter.entries.forEach { option ->
                            HistorySheetChip(
                                label = option.label,
                                selected = draft.length == option,
                                onClick = { draft = draft.copy(length = option) }
                            )
                        }
                    }
                }

                // Sort by
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterSectionHeading("Sort by")
                    EqhoSegmentedControl(
                        options = HistorySortOrder.entries.map { it.label },
                        selectedIndex = draft.sort.ordinal,
                        onSelect = { index ->
                            draft = draft.copy(sort = HistorySortOrder.entries[index])
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Equal-width actions: Reset + Show N results (44 dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EqhoSecondaryButton(
                    text = "Reset",
                    onClick = { draft = HistoryFilterState() },
                    modifier = Modifier.weight(1f)
                )
                EqhoPrimaryButton(
                    text = when (matchingCount) {
                        1 -> "Show 1 result"
                        else -> "Show $matchingCount results"
                    },
                    onClick = { onApply(draft) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showLanguagePicker) {
        HistoryLanguagePickerDialog(
            languageOptions = languageOptions,
            selectedCode = draft.languages.singleOrNull(),
            onSelect = { code ->
                draft = draft.copy(
                    languages = if (code == null) emptySet() else setOf(code)
                )
                showLanguagePicker = false
            },
            onDismiss = { showLanguagePicker = false }
        )
    }

    if (showStartDatePicker) {
        val startState = rememberDatePickerState(
            initialSelectedDateMillis = draft.dateRangeStartMs ?: System.currentTimeMillis()
        )
        DatePickerDialog(
            onDismissRequest = { showStartDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRangeStartMs = startState.selectedDateMillis
                        showStartDatePicker = false
                        showEndDatePicker = true
                    }
                ) { Text("Next", color = colors.accentLine, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showStartDatePicker = false }) {
                    Text("Cancel", color = colors.textMuted, fontSize = 13.sp)
                }
            },
            colors = DatePickerDefaults.colors(containerColor = colors.surface)
        ) {
            DatePicker(state = startState)
        }
    }

    if (showEndDatePicker) {
        val endState = rememberDatePickerState(
            initialSelectedDateMillis = draft.dateRangeEndMs ?: System.currentTimeMillis()
        )
        DatePickerDialog(
            onDismissRequest = { showEndDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val start = pendingRangeStartMs
                        val end = endState.selectedDateMillis
                        if (start != null && end != null) {
                            draft = draft.copy(
                                date = HistoryDateFilter.PICK_DATES,
                                dateRangeStartMs = minOf(start, end),
                                dateRangeEndMs = maxOf(start, end)
                            )
                        }
                        showEndDatePicker = false
                    }
                ) { Text("Done", color = colors.accentLine, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showEndDatePicker = false }) {
                    Text("Cancel", color = colors.textMuted, fontSize = 13.sp)
                }
            },
            colors = DatePickerDefaults.colors(containerColor = colors.surface)
        ) {
            DatePicker(state = endState)
        }
    }
}

@Composable
private fun HistoryLanguagePickerDialog(
    languageOptions: List<HistoryLanguageOption>,
    selectedCode: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp),
            shape = RoundedCornerShape(16.dp),
            color = colors.surface,
            border = BorderStroke(0.8.dp, colors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Language",
                        color = colors.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onDismiss)
                            .semantics { contentDescription = "Close" },
                        contentAlignment = Alignment.Center
                    ) {
                        EqhoCloseIcon(tint = colors.textMuted, size = 16.dp)
                    }
                }

                val scrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 390.dp)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HistoryLanguageOptionRow(
                        title = "All languages",
                        selected = selectedCode == null,
                        onClick = { onSelect(null) }
                    )
                    languageOptions.forEach { option ->
                        HistoryLanguageOptionRow(
                            title = if (option.count > 0) {
                                "${option.displayName} (${option.count})"
                            } else {
                                option.displayName
                            },
                            selected = selectedCode == option.code,
                            onClick = { onSelect(option.code) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryLanguageOptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = colors.canvas,
        border = BorderStroke(
            if (selected) 1.2.dp else 0.8.dp,
            if (selected) colors.textSubtle else colors.borderSubtle
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
            if (selected) {
                EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
            }
        }
    }
}

/** History list item (redesign spec section 6): meta line + delivery method, 2-line text, Delete / Share / Copy. */
@Composable
private fun HistoryListItem(
    entry: HistoryEntry,
    isFromAudioFile: Boolean,
    isCopied: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onMoveToTrash: () -> Unit
) {
    val colors = LocalEqhoColors.current
    var expanded by remember(entry.ts) { mutableStateOf(false) }

    val metaLine = buildList {
        add(formatHistoryClockTime(entry))
        historyEntryLanguageLabel(entry.lang)?.let { add(it) }
        add(formatHistoryDuration(entry))
    }.joinToString(" · ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 8.dp, top = 11.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Meta line: time · language · duration, delivery method at the right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = metaLine,
                color = colors.textSubtle,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = historyDeliveryLabel(entry, isFromAudioFile),
                color = colors.textSubtle,
                fontSize = 12.sp,
                maxLines = 1
            )
        }

        // Transcript: two lines, tap to expand
        Text(
            text = entry.text,
            color = colors.text,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(end = 6.dp)
                .clickable(
                    onClickLabel = if (expanded) "Show less" else "Show more",
                    onClick = { expanded = !expanded }
                )
        )

        // Actions at the right: Delete, Share (muted), then Copy (rightmost, nearest the thumb)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            HistoryTextAction(text = "Delete", onClick = onMoveToTrash)
            HistoryTextAction(text = "Share", onClick = onShare)
            Spacer(modifier = Modifier.width(4.dp))
            EqhoSecondaryButton(
                text = if (isCopied) "Copied" else "Copy",
                onClick = onCopy,
                compact = true,
                textColor = if (isCopied) colors.accentLine else null
            )
        }
    }
}

/** Muted text action with a 48 dp touch target. */
@Composable
private fun HistoryTextAction(
    text: String,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = colors.textMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun EmptyHistoryCard(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.8.dp, colors.borderSubtle)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 26.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = message,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            if (actionLabel != null && onAction != null) {
                Text(
                    text = actionLabel,
                    color = colors.accentLine,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onAction)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun TrashHistoryCard(
    entry: HistoryEntry,
    onRestore: () -> Unit,
    onDeletePermanently: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(8.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, shape),
        color = colors.surface,
        shape = shape
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = formatShortClockTime(entry),
                color = colors.textSubtle,
                fontSize = 11.sp
            )
            Text(
                text = entry.text,
                color = colors.text,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                style = EqhoTextStyles.Paragraph
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EqhoSecondaryButton(
                    text = "Restore",
                    onClick = onRestore,
                    leadingIcon = { EqhoRestoreIcon(tint = colors.text, size = 13.dp) }
                )
                Spacer(modifier = Modifier.weight(1f))
                EqhoSecondaryButton(
                    text = "Delete",
                    onClick = onDeletePermanently,
                    textColor = colors.error
                )
            }
        }
    }
}
