package xyz.damt.eqho.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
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
import xyz.damt.eqho.theme.LocalEqhoColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatShortClockTime(entry: HistoryEntry): String {
    val ms = (entry.ts * 1000.0).toLong()
    if (ms <= 0L) return entry.formattedTime
    return runCatching {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(ms))
    }.getOrDefault(entry.formattedTime)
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
    var selectedDateName by rememberSaveable { mutableStateOf(HistoryDateFilter.ALL.name) }
    var selectedDeliveryName by rememberSaveable { mutableStateOf(HistoryDeliveryFilter.ALL.name) }
    var selectedLengthName by rememberSaveable { mutableStateOf(HistoryLengthFilter.ALL.name) }
    var selectedLanguagesCsv by rememberSaveable { mutableStateOf("") }
    var reloadGeneration by remember { mutableIntStateOf(0) }

    var allActiveEntries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var trashEntries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var copiedEntryTs by remember { mutableStateOf<Double?>(null) }
    var showEmptyTrashDialog by remember { mutableStateOf(false) }
    var showFilterDialog by remember { mutableStateOf(false) }

    val filterState = remember(
        selectedDateName,
        selectedDeliveryName,
        selectedLengthName,
        selectedLanguagesCsv
    ) {
        HistoryFilterState(
            date = runCatching { HistoryDateFilter.valueOf(selectedDateName) }
                .getOrDefault(HistoryDateFilter.ALL),
            languages = selectedLanguagesCsv
                .split(',')
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }
                .toSet(),
            delivery = runCatching { HistoryDeliveryFilter.valueOf(selectedDeliveryName) }
                .getOrDefault(HistoryDeliveryFilter.ALL),
            length = runCatching { HistoryLengthFilter.valueOf(selectedLengthName) }
                .getOrDefault(HistoryLengthFilter.ALL)
        )
    }

    fun applyFilterState(next: HistoryFilterState) {
        selectedDateName = next.date.name
        selectedDeliveryName = next.delivery.name
        selectedLengthName = next.length.name
        selectedLanguagesCsv = next.languages.sorted().joinToString(",")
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
        val (all, trash) = withContext(Dispatchers.IO) {
            historyRepository.readAll() to historyRepository.readTrash()
        }
        allActiveEntries = all
        trashEntries = trash
    }

    val visibleEntries = remember(allActiveEntries, searchQuery, filterState) {
        filterHistoryEntries(
            entries = allActiveEntries,
            query = searchQuery,
            filter = filterState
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
            // Toolbar: Search field + icon-only Trash (left) + icon-only Filter (right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(10.dp)),
                    color = colors.surface,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EqhoSearchIcon(tint = colors.textSubtle, size = 18.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search transcripts…",
                                    color = colors.textSubtle,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = colors.text, fontSize = 14.sp),
                                cursorBrush = SolidColor(colors.accentLine),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        searchQuery = ""
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                EqhoCancelIcon(tint = colors.textMuted, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                }

                // Icon-only Trash button (left) + Filter button (right)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HistoryToolbarIconButton(
                        contentDescription = if (trashEntries.isNotEmpty()) {
                            "Trash (${trashEntries.size})"
                        } else {
                            "Trash"
                        },
                        badgeCount = trashEntries.size,
                        active = false,
                        onClick = {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            showingTrash = true
                        }
                    ) { tint ->
                        EqhoTrashIcon(tint = tint, size = 18.dp)
                    }

                    HistoryToolbarIconButton(
                        contentDescription = if (filterState.hasActiveFilters) {
                            "Filter transcripts (${filterState.activeFilterCount} active)"
                        } else {
                            "Filter transcripts"
                        },
                        badgeCount = filterState.activeFilterCount,
                        active = filterState.hasActiveFilters,
                        onClick = {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            showFilterDialog = true
                        }
                    ) { tint ->
                        EqhoFilterIcon(tint = tint, size = 18.dp)
                    }
                }
            }

            // Active filter pills strip (only visible when at least one filter is active)
            if (filterState.hasActiveFilters) {
                ActiveHistoryFilterStrip(
                    filterState = filterState,
                    onRemoveDate = { applyFilterState(filterState.copy(date = HistoryDateFilter.ALL)) },
                    onRemoveLanguage = { code ->
                        applyFilterState(filterState.copy(languages = filterState.languages - code))
                    },
                    onRemoveDelivery = {
                        applyFilterState(filterState.copy(delivery = HistoryDeliveryFilter.ALL))
                    },
                    onRemoveLength = {
                        applyFilterState(filterState.copy(length = HistoryLengthFilter.ALL))
                    },
                    onClearAll = { applyFilterState(HistoryFilterState()) }
                )
            }

            if (allActiveEntries.isNotEmpty()) {
                val countLabel = when {
                    filterState.hasActiveFilters || searchQuery.isNotBlank() ->
                        "${visibleEntries.size} of ${allActiveEntries.size} transcripts"
                    visibleEntries.size == 1 -> "1 transcript"
                    else -> "${visibleEntries.size} transcripts"
                }
                Text(
                    text = countLabel,
                    color = colors.textSubtle,
                    fontSize = 11.sp
                )
            }

            if (visibleEntries.isEmpty()) {
                EmptyDesktopHistoryCard(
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
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    items(visibleEntries, key = { it.ts }) { entry ->
                        DesktopHistoryRowCard(
                            entry = entry,
                            isCopied = copiedEntryTs == entry.ts,
                            onCopy = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("Eqho Transcript", entry.text))
                                copiedEntryTs = entry.ts
                            },
                            onShare = {
                                runCatching {
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, entry.text)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(sendIntent, "Share")
                                    )
                                }
                            },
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
                    item(key = "floating_nav_spacer") {
                        Spacer(modifier = Modifier.navigationBarsPadding().height(92.dp))
                    }
                }
            }
        } else {
            // Desktop Trash toolbar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                EqhoSecondaryButton(
                    text = "← Back",
                    onClick = { showingTrash = false }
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
                EmptyDesktopHistoryCard(message = "Trash is empty.")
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

    if (showFilterDialog) {
        HistoryFilterDialog(
            initialFilter = filterState,
            allEntries = allActiveEntries,
            searchQuery = searchQuery,
            languageOptions = languageOptions,
            onDismiss = { showFilterDialog = false },
            onApply = { updated ->
                applyFilterState(updated)
                showFilterDialog = false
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
private fun HistoryToolbarIconButton(
    contentDescription: String,
    badgeCount: Int,
    active: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(10.dp)
    val bgColor = if (colors.isDark) Color.White.copy(alpha = 0.04f) else colors.surface
    val borderColor = if (active) colors.accentLine else colors.border
    val iconTint = if (active) colors.accentLine else colors.text

    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .semantics { this.contentDescription = contentDescription }
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            icon(iconTint)
        }
        if (badgeCount > 0) {
            val badgeBg = if (active) {
                colors.accentFill
            } else if (colors.isDark) {
                colors.surfaceTertiary
            } else {
                colors.textMuted.copy(alpha = 0.16f)
            }
            val badgeTextColor = if (active) Color.White else colors.text
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 4.dp)
                    .defaultMinSize(minWidth = 15.dp)
                    .height(15.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(badgeBg)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                    color = badgeTextColor,
                    fontSize = 9.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ActiveHistoryFilterStrip(
    filterState: HistoryFilterState,
    onRemoveDate: () -> Unit,
    onRemoveLanguage: (String) -> Unit,
    onRemoveDelivery: () -> Unit,
    onRemoveLength: () -> Unit,
    onClearAll: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (filterState.date != HistoryDateFilter.ALL) {
            ActiveFilterTag(
                label = filterState.date.label,
                onRemove = {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    onRemoveDate()
                }
            )
        }
        filterState.languages.sorted().forEach { code ->
            val name = EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[code] ?: code.uppercase(Locale.ROOT)
            ActiveFilterTag(
                label = "${languageFlagEmoji(code)} $name",
                onRemove = {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    onRemoveLanguage(code)
                }
            )
        }
        if (filterState.delivery != HistoryDeliveryFilter.ALL) {
            ActiveFilterTag(
                label = filterState.delivery.label,
                onRemove = {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    onRemoveDelivery()
                }
            )
        }
        if (filterState.length != HistoryLengthFilter.ALL) {
            ActiveFilterTag(
                label = filterState.length.label,
                onRemove = {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    onRemoveLength()
                }
            )
        }
        Text(
            text = "Clear all",
            color = colors.accentLine,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    onClearAll()
                }
                .padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun ActiveFilterTag(
    label: String,
    onRemove: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (colors.isDark) Color.White.copy(alpha = 0.04f) else colors.surface)
            .border(1.dp, colors.accentLine, shape)
            .clickable(onClick = onRemove)
            .padding(start = 10.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = label,
            color = colors.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
        EqhoCancelIcon(tint = colors.textMuted, modifier = Modifier.size(9.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryFilterDialog(
    initialFilter: HistoryFilterState,
    allEntries: List<HistoryEntry>,
    searchQuery: String,
    languageOptions: List<HistoryLanguageOption>,
    onDismiss: () -> Unit,
    onApply: (HistoryFilterState) -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var draft by remember(initialFilter) { mutableStateOf(initialFilter) }

    val matchingCount = remember(allEntries, searchQuery, draft) {
        filterHistoryEntries(
            entries = allEntries,
            query = searchQuery,
            filter = draft
        ).size
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .border(1.dp, colors.border, RoundedCornerShape(16.dp)),
            shape = RoundedCornerShape(16.dp),
            color = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Filter transcripts",
                        color = colors.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (draft.hasActiveFilters) {
                        Text(
                            text = "Reset",
                            color = colors.accentLine,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    draft = HistoryFilterState()
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                val filterScrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 540.dp)
                        .verticalScroll(filterScrollState),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Date section
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterSectionHeading("Date")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            HistoryDateFilter.entries.forEach { option ->
                                HistoryFilterChoiceChip(
                                    label = option.label,
                                    selected = draft.date == option,
                                    onClick = { draft = draft.copy(date = option) }
                                )
                            }
                        }
                    }

                    // Language section (shown whenever transcripts carry language tags)
                    if (languageOptions.isNotEmpty()) {
                        HorizontalDivider(color = colors.borderSubtle, thickness = 0.8.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterSectionHeading("Language")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                HistoryFilterChoiceChip(
                                    label = "All",
                                    selected = draft.languages.isEmpty(),
                                    onClick = { draft = draft.copy(languages = emptySet()) }
                                )
                                languageOptions.forEach { lang ->
                                    val isSelected = lang.code in draft.languages
                                    val label = if (lang.count > 0) {
                                        "${lang.flagEmoji} ${lang.displayName} (${lang.count})"
                                    } else {
                                        "${lang.flagEmoji} ${lang.displayName}"
                                    }
                                    HistoryFilterChoiceChip(
                                        label = label,
                                        selected = isSelected,
                                        onClick = {
                                            val updated = if (isSelected) {
                                                draft.languages - lang.code
                                            } else {
                                                draft.languages + lang.code
                                            }
                                            draft = draft.copy(languages = updated)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.8.dp)

                    // Delivery status section
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterSectionHeading("Delivery")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            HistoryDeliveryFilter.entries.forEach { option ->
                                HistoryFilterChoiceChip(
                                    label = option.label,
                                    selected = draft.delivery == option,
                                    onClick = { draft = draft.copy(delivery = option) }
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.8.dp)

                    // Duration length section
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterSectionHeading("Length")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            HistoryLengthFilter.entries.forEach { option ->
                                HistoryFilterChoiceChip(
                                    label = option.label,
                                    selected = draft.length == option,
                                    onClick = { draft = draft.copy(length = option) }
                                )
                            }
                        }
                    }
                }

                if (filterScrollState.canScrollForward) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Scroll for more",
                            color = colors.textSubtle,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        EqhoChevronIcon(
                            tint = colors.textSubtle,
                            direction = ChevronDirection.DOWN,
                            size = 12.dp
                        )
                    }
                }

                HorizontalDivider(color = colors.borderSubtle, thickness = 0.8.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EqhoSecondaryButton(
                        text = "Cancel",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    EqhoPrimaryButton(
                        text = when {
                            allEntries.isEmpty() -> "Apply"
                            matchingCount == 1 -> "Show 1 result"
                            else -> "Show $matchingCount results"
                        },
                        onClick = { onApply(draft) },
                        modifier = Modifier.weight(1.4f)
                    )
                }
            }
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
        letterSpacing = 0.6.sp
    )
}

@Composable
private fun HistoryFilterChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (colors.isDark) colors.surfaceTertiary else colors.canvas)
            .border(
                width = if (selected) 1.25.dp else 1.dp,
                color = if (selected) colors.accentLine else colors.borderSubtle,
                shape = shape
            )
            .clickable {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onClick()
            }
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = colors.text,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

@Composable
private fun EmptyDesktopHistoryCard(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colors = LocalEqhoColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(10.dp)),
        color = colors.surface,
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = message,
                color = colors.textMuted,
                fontSize = 13.sp
            )
            if (actionLabel != null && onAction != null) {
                EqhoSecondaryButton(
                    text = actionLabel,
                    onClick = onAction
                )
            }
        }
    }
}

@Composable
private fun DesktopHistoryRowCard(
    entry: HistoryEntry,
    isCopied: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onMoveToTrash: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var expanded by remember(entry.ts) { mutableStateOf(false) }

    val durationLabel = String.format(Locale.US, "%.1fs", entry.durationSeconds)
    val metaLine = buildList {
        add(formatShortClockTime(entry))
        if (entry.lang.isNotBlank()) {
            add("${languageFlagEmoji(entry.lang)} ${entry.lang.uppercase(Locale.ROOT)}")
        }
        add(durationLabel)
    }.joinToString(" · ")

    val shape = RoundedCornerShape(10.dp)
    val borderColor = if (entry.pasteFailed) colors.warning.copy(alpha = 0.65f) else colors.borderSubtle

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, borderColor, shape)
            .clip(shape)
            .clickable {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                expanded = !expanded
            },
        color = colors.surface,
        shape = shape
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 5.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = metaLine,
                        color = colors.textSubtle,
                        fontSize = 11.sp
                    )
                    if (entry.pasteFailed) {
                        EqhoWarningCircleIcon(tint = colors.warning, size = 12.dp)
                        Text(
                            text = "Copied",
                            color = colors.warning,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Thumb-friendly order: Trash safely inward, Copy on the far right edge closest to thumb
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    HistoryIconAction(onClick = onMoveToTrash) {
                        EqhoTrashIcon(tint = colors.textSubtle, size = 16.dp)
                    }
                    HistoryIconAction(onClick = onShare) {
                        EqhoShareIcon(tint = colors.textMuted, size = 16.dp)
                    }
                    HistoryIconAction(onClick = onCopy) {
                        if (isCopied) {
                            EqhoCheckIcon(tint = colors.accentLine, size = 17.dp)
                        } else {
                            EqhoCopyIcon(tint = colors.textMuted, size = 16.dp)
                        }
                    }
                }
            }

            Text(
                text = entry.text,
                color = colors.text,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 4.dp)
            )
        }
    }
}

@Composable
private fun HistoryIconAction(
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        icon()
    }
}

@Composable
private fun TrashHistoryCard(
    entry: HistoryEntry,
    onRestore: () -> Unit,
    onDeletePermanently: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val shape = RoundedCornerShape(10.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.borderSubtle, shape),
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
                lineHeight = 20.sp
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
