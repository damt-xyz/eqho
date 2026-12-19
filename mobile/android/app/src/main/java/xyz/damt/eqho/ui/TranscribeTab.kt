package xyz.damt.eqho.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import xyz.damt.eqho.audio.AudioFileTranscriber
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.data.TranscribedFileEntry
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.theme.LocalEqhoColors
import java.util.Locale

private val SUPPORTED_AUDIO_MIME_TYPES = arrayOf(
    "audio/*",
    "application/ogg",
    "video/mp4",
    "video/webm"
)

/**
 * Initial Audio tab model selection: the persisted Transcribe-tab model key when the
 * model is still installed and still exists in the catalog; otherwise the current
 * default (global active model, then the engine recommendation).
 */
internal fun initialTranscribeModelKey(
    savedKey: String,
    defaultKey: String,
    installedKeys: Set<String>,
    catalogKeys: Set<String>
): String {
    val saved = savedKey.trim()
    if (saved.isNotEmpty() && saved in installedKeys && saved in catalogKeys) return saved
    return defaultKey.trim()
}

/**
 * Offline Audio-File Transcription studio matching Desktop Eqho 0.9.6.11 (`tab_transcribe.slint`):
 * - Hero card for picking local audio files (or receiving shared WhatsApp/Recorder voice notes)
 * - Model + Language (with Auto-detect) selectors and gentle English-only hint
 * - Live chunked progress bar + Cancel
 * - Searchable, newest/oldest sortable archive of transcribed audio files with Copy, Share, Export .txt, and Delete
 */
@Composable
fun TranscribeTab(
    settings: EqhoSettings,
    deviceRamMb: Long,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
    recommendedModelKey: String,
    downloadStates: Map<String, ModelDownloadProgress>,
    transcriber: AudioFileTranscriber,
    pendingSharedAudioUri: Uri? = null,
    onSharedAudioUriConsumed: () -> Unit = {},
    onPersistSelectedModel: (String) -> Unit = {},
    onNavigateToModels: () -> Unit,
    onOpenUpgrade: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current

    val state by transcriber.state.collectAsState()
    val archive by transcriber.archive.collectAsState()

    val curatedLanguages = remember(languages) { curateUltraCleanLanguages(languages) }
    // Global Mini is never offered in a build with sherpa models (only while it is the active one).
    val curatedModels = remember(models, deviceRamMb, settings.activeModelKey, recommendedModelKey) {
        offeredModels(
            curateVerifiedMobileModels(models, deviceRamMb),
            settings.activeModelKey.ifBlank { recommendedModelKey }
        )
    }
    val installedModels = remember(curatedModels, downloadStates) {
        curatedModels.filter { downloadStates[it.key]?.status == ModelDownloadStatus.INSTALLED }
    }

    // Restore the persisted Audio-tab model when it is still installed and in the
    // catalog; otherwise fall back to the current default (global active model, then
    // the recommendation).
    var selectedModelKey by rememberSaveable {
        mutableStateOf(
            initialTranscribeModelKey(
                savedKey = settings.transcribeModelKey,
                defaultKey = settings.activeModelKey.ifBlank { recommendedModelKey },
                installedKeys = installedModels.map { it.key }.toSet(),
                catalogKeys = curatedModels.map { it.key }.toSet()
            )
        )
    }
    var selectedLanguageCode by rememberSaveable {
        mutableStateOf(
            if (EqhoVerifiedCatalog.isEnglishOnlyModelKey(settings.activeModelKey.ifBlank { recommendedModelKey })) {
                "en"
            } else {
                "auto"
            }
        )
    }

    // Keep selected model valid if active model changes or gets installed/deleted
    val activeModel: MobileModelInfo? = remember(selectedModelKey, installedModels, curatedModels, settings.activeModelKey) {
        installedModels.firstOrNull { it.key == selectedModelKey }
            ?: installedModels.firstOrNull { it.key == settings.activeModelKey }
            ?: installedModels.firstOrNull()
            ?: curatedModels.firstOrNull { it.key == selectedModelKey }
            ?: curatedModels.firstOrNull()
    }
    val hasInstalledModel = installedModels.isNotEmpty()
    val isEnglishOnly = activeModel?.let { EqhoVerifiedCatalog.isEnglishOnlyModelKey(it.key) } ?: false

    var showModelPicker by remember { mutableStateOf(false) }
    var showLanguagePicker by remember { mutableStateOf(false) }
    var copiedId by remember { mutableStateOf<String?>(null) }
    var pendingExportEntry by remember { mutableStateOf<TranscribedFileEntry?>(null) }
    var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(copiedId) {
        if (copiedId != null) {
            delay(1600L)
            copiedId = null
        }
    }

    fun startTranscriptionForUri(uri: Uri) {
        if (!hasInstalledModel) {
            Toast.makeText(context, "Download a speech model first.", Toast.LENGTH_SHORT).show()
            onNavigateToModels()
            return
        }
        transcriber.transcribeUri(
            uri = uri,
            settings = settings,
            deviceRamMb = deviceRamMb,
            selectedModel = activeModel,
            selectedLanguageCode = if (isEnglishOnly) "en" else selectedLanguageCode,
            languages = curatedLanguages,
            onQuotaBlocked = onOpenUpgrade
        )
    }

    // Auto-start transcription when an audio file / WhatsApp voice note is shared into Eqho
    LaunchedEffect(pendingSharedAudioUri, hasInstalledModel) {
        val sharedUri = pendingSharedAudioUri ?: return@LaunchedEffect
        onSharedAudioUriConsumed()
        startTranscriptionForUri(sharedUri)
    }

    val openAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            startTranscriptionForUri(uri)
        }
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { destUri ->
        val entry = pendingExportEntry
        pendingExportEntry = null
        if (destUri != null && entry != null) {
            runCatching {
                context.contentResolver.openOutputStream(destUri)?.use { out ->
                    out.write(entry.text.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                Toast.makeText(context, "Saved transcript (.txt)", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Could not export transcript.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val visibleArchive = remember(archive) {
        archive.sortedByDescending { it.createdAtMs }
    }

    val heroBorder by animateColorAsState(
        targetValue = if (state.isTranscribing) colors.accentLine.copy(alpha = 0.55f) else colors.borderSubtle,
        label = "heroBorder"
    )

    val languageHint = remember(isEnglishOnly, selectedLanguageCode) {
        when {
            !isEnglishOnly -> null
            selectedLanguageCode == "auto" ->
                "English-only model active. Switch to a Multilingual model for Auto-detect."
            selectedLanguageCode != "en" ->
                "English-only model active. Switch to a Multilingual model for this language."
            else -> null
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "top_spacer") {
            Spacer(modifier = Modifier.height(6.dp))
        }

        // 1. The one Transcribe card (android redesign spec section 5)
        item(key = "hero_card") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(0.8.dp, heroBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surfaceTertiary)
                                .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            EqhoWaveformIcon(tint = colors.accentLine, size = 19.dp)
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = "Transcribe audio files",
                                color = colors.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = "Voice notes and recordings, offline.",
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Model + Language selects (small label above the value). Both
                    // side by side when they fit; stacked vertically otherwise, so
                    // long model names ("European Turbo", "Global Mini") are
                    // never truncated.
                    ModelLanguageChipRow(
                        modelChip = {
                            val modelLabel = activeModel?.let { friendlyModelNameForKey(it.key) }
                                ?: "No model"
                            TranscribeSelectorChip(
                                label = "Model",
                                value = modelLabel,
                                enabled = !state.isTranscribing,
                                onClick = {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    if (hasInstalledModel) showModelPicker = true else onNavigateToModels()
                                }
                            )
                        },
                        languageChip = {
                            val langDisplay = if (selectedLanguageCode == "auto") {
                                "Auto-detect"
                            } else {
                                curatedLanguages.firstOrNull {
                                    it.code.equals(selectedLanguageCode, ignoreCase = true)
                                }?.name ?: selectedLanguageCode.uppercase()
                            }
                            TranscribeSelectorChip(
                                label = "Language",
                                value = langDisplay,
                                enabled = !state.isTranscribing,
                                onClick = {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    showLanguagePicker = true
                                }
                            )
                        }
                    )

                    // Neutral inline hint when an English-only model meets Auto-detect / non-English
                    if (languageHint != null) {
                        Text(
                            text = languageHint,
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            style = TextStyle(lineBreak = LineBreak.Paragraph)
                        )
                    }

                    if (state.isTranscribing) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val progress = state.progressFraction
                            if (progress != null) {
                                EqhoLinearProgressBar(
                                    progressFraction = progress,
                                    fillColor = colors.accentLine
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = colors.accentLine,
                                    trackColor = colors.surfaceTertiary
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    if (state.fileName.isNotBlank()) {
                                        Text(
                                            text = state.fileName,
                                            color = colors.text,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = state.statusText.ifBlank { "Transcribing audio…" },
                                        color = colors.accentLine,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                EqhoSecondaryButton(
                                    text = "Cancel",
                                    onClick = { transcriber.cancel() },
                                    compact = true
                                )
                            }
                        }
                    } else {
                        // Formats line + compact "Choose file" at the right (nearest the thumb)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "WAV MP3 M4A OPUS OGG FLAC",
                                color = colors.textSubtle,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            EqhoPrimaryButton(
                                text = if (hasInstalledModel) "Choose file" else "Get a model",
                                compact = true,
                                onClick = {
                                    transcriber.clearBanner()
                                    if (!hasInstalledModel) {
                                        onNavigateToModels()
                                    } else {
                                        openAudioLauncher.launch(SUPPORTED_AUDIO_MIME_TYPES)
                                    }
                                }
                            )
                        }
                    }

                    // Completion / Error feedback
                    if (!state.isTranscribing && !state.errorMessage.isNullOrBlank()) {
                        Text(
                            text = state.errorMessage!!,
                            color = colors.error,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            style = TextStyle(lineBreak = LineBreak.Paragraph)
                        )
                    } else if (!state.isTranscribing && state.statusText.isNotBlank()) {
                        Text(
                            text = state.statusText,
                            color = colors.accentLine,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 2. "Transcribed files" label
        item(key = "archive_header") {
            EqhoSectionLabel(
                text = "Transcribed files",
                modifier = Modifier.padding(top = 6.dp, bottom = 0.dp)
            )
        }

        // 3. Empty state or the list (one card, items split by thin dividers)
        if (visibleArchive.isEmpty()) {
            item(key = "archive_empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surface,
                    border = BorderStroke(0.8.dp, colors.borderSubtle)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (archive.isEmpty()) "No transcribed files yet" else "No matching files",
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (archive.isEmpty()) {
                                "Pick an audio file above, or share a voice note to Eqho."
                            } else {
                                "Try a different search."
                            },
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = TextStyle(lineBreak = LineBreak.Paragraph)
                        )
                    }
                }
            }
        } else {
            item(key = "archive_list") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surface,
                    border = BorderStroke(0.8.dp, colors.borderSubtle)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        visibleArchive.forEachIndexed { idx, entry ->
                            key(entry.id) {
                                if (idx > 0) {
                                    HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                                }
                                val isExpanded = entry.id in expandedIds
                                val isCopied = copiedId == entry.id
                                val languageName = curatedLanguages.firstOrNull {
                                    it.code.equals(entry.languageCode, ignoreCase = true)
                                }?.name
                                TranscribedFileCard(
                                    entry = entry,
                                    languageName = languageName,
                                    expanded = isExpanded,
                                    isCopied = isCopied,
                                    onToggleExpand = {
                                        expandedIds = if (isExpanded) expandedIds - entry.id else expandedIds + entry.id
                                    },
                                    onCopy = {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.CONFIRM)
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("Eqho transcript", entry.text))
                                        copiedId = entry.id
                                    },
                                    onExportTxt = {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        pendingExportEntry = entry
                                        val baseName = entry.fileName.substringBeforeLast('.').ifBlank { "transcript" }
                                        exportTxtLauncher.launch("$baseName.txt")
                                    },
                                    onDelete = {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        transcriber.deleteEntry(entry.id)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Scroll clearance above floating bottom nav pill
        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.navigationBarsPadding().height(92.dp))
        }
    }

    if (showModelPicker) {
        TranscribeModelPickerDialog(
            installedModels = installedModels,
            selectedModelKey = activeModel?.key.orEmpty(),
            onSelect = { key ->
                selectedModelKey = key
                onPersistSelectedModel(key)
                if (EqhoVerifiedCatalog.isEnglishOnlyModelKey(key)) {
                    selectedLanguageCode = "en"
                }
                showModelPicker = false
            },
            onOpenModelsTab = {
                showModelPicker = false
                onNavigateToModels()
            },
            onDismiss = { showModelPicker = false }
        )
    }

    if (showLanguagePicker) {
        // Only the languages the chosen model supports (e.g. English-only models list
        // exactly English; Parakeet v3 lists its 13 European languages).
        TranscribeLanguagePickerDialog(
            languages = supportedLanguagesForModel(activeModel?.key.orEmpty(), curatedLanguages),
            selectedCode = selectedLanguageCode,
            onSelect = { code ->
                selectedLanguageCode = code
                showLanguagePicker = false
            },
            onDismiss = { showLanguagePicker = false }
        )
    }
}

/**
 * Pure decision for [ModelLanguageChipRow]: the chips go side by side only
 * when both natural single-line widths plus the gap fit the available width.
 * `availableWidthPx` is finite here; infinite width is always side by side.
 */
internal fun modelLanguageRowFitsSideBySide(
    modelIdealWidthPx: Int,
    languageIdealWidthPx: Int,
    spacingPx: Int,
    availableWidthPx: Int
): Boolean = modelIdealWidthPx + spacingPx + languageIdealWidthPx <= availableWidthPx

/**
 * Model + Language selector chips on one or two lines: side by side when both
 * fit at their natural width (the Model chip then takes all the remaining
 * space), stacked vertically when they do not — the full model name is always
 * visible. Measured without width pressure, a chip reports its single-line
 * ideal width, so the decision never depends on font scale.
 */
@Composable
private fun ModelLanguageChipRow(
    modelChip: @Composable () -> Unit,
    languageChip: @Composable () -> Unit
) {
    Layout(
        content = {
            modelChip()
            languageChip()
        }
    ) { measurables, constraints ->
        val spacing = 6.dp.roundToPx()
        val model = measurables[0]
        val language = measurables[1]
        val width = constraints.maxWidth
        if (width == Constraints.Infinity) {
            // No width pressure at all: lay out side by side at natural size.
            val modelPlaceable = model.measure(Constraints())
            val languagePlaceable = language.measure(Constraints())
            layout(
                modelPlaceable.width + spacing + languagePlaceable.width,
                maxOf(modelPlaceable.height, languagePlaceable.height)
            ) {
                modelPlaceable.placeRelative(0, 0)
                languagePlaceable.placeRelative(modelPlaceable.width + spacing, 0)
            }
        } else {
            // Natural single-line widths via intrinsics: measuring the same
            // Measurable twice throws IllegalStateException on real devices,
            // so maxIntrinsicWidth replaces the "no width pressure" probe and
            // each child is then measured exactly once.
            val probeHeight = constraints.maxHeight
            val modelIdeal = model.maxIntrinsicWidth(probeHeight)
            val languageIdeal = language.maxIntrinsicWidth(probeHeight)
            if (modelLanguageRowFitsSideBySide(modelIdeal, languageIdeal, spacing, width)) {
                // Both fit: the Model chip fills everything left of the Language
                // chip, so its name keeps the full width it needs.
                val languagePlaceable = language.measure(Constraints.fixedWidth(languageIdeal))
                val modelPlaceable = model.measure(
                    Constraints.fixedWidth(width - spacing - languagePlaceable.width)
                )
                val height = maxOf(modelPlaceable.height, languagePlaceable.height)
                layout(width, height) {
                    modelPlaceable.placeRelative(0, (height - modelPlaceable.height) / 2)
                    languagePlaceable.placeRelative(
                        width - languagePlaceable.width,
                        (height - languagePlaceable.height) / 2
                    )
                }
            } else {
                // They do not fit together: stack Model over Language, full width.
                val modelPlaceable = model.measure(Constraints.fixedWidth(width))
                val languagePlaceable = language.measure(Constraints.fixedWidth(width))
                layout(width, modelPlaceable.height + spacing + languagePlaceable.height) {
                    modelPlaceable.placeRelative(0, 0)
                    languagePlaceable.placeRelative(0, modelPlaceable.height + spacing)
                }
            }
        }
    }
}

@Composable
private fun TranscribeSelectorChip(
    label: String,
    value: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalEqhoColors.current
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = colors.surfaceTertiary,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    text = label,
                    color = colors.textSubtle,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1
                )
                Text(
                    text = value,
                    color = if (enabled) colors.text else colors.textMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    // Wraps to a second line rather than truncating; the chip row
                    // gives the value the width it needs in the common case.
                    maxLines = 2
                )
            }
            EqhoChevronIcon(
                tint = colors.textMuted,
                direction = ChevronDirection.DOWN,
                size = 11.dp
            )
        }
    }
}

@Composable
private fun TranscribedFileCard(
    entry: TranscribedFileEntry,
    languageName: String?,
    expanded: Boolean,
    isCopied: Boolean,
    onToggleExpand: () -> Unit,
    onCopy: () -> Unit,
    onExportTxt: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val canExpand = entry.text.length > 90 || entry.text.contains('\n')

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 8.dp, top = 11.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // File name + date
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = entry.fileName,
                color = colors.textSubtle,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = entry.formattedTime,
                color = colors.textSubtle,
                fontSize = 11.5.sp,
                maxLines = 1
            )
        }

        // Transcript: two lines, tap to expand
        Text(
            text = entry.text,
            color = colors.text,
            fontSize = 13.5.sp,
            lineHeight = 19.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(end = 6.dp)
                .then(
                    if (canExpand) {
                        Modifier.clickable(
                            onClickLabel = if (expanded) "Show less" else "Show more",
                            onClick = onToggleExpand
                        )
                    } else {
                        Modifier
                    }
                )
        )

        // Duration · language
        val meta = buildList {
            add(formatAudioFileDurationLabel(entry.durationSeconds))
            if (entry.languageCode.isNotBlank() && !HistoryEntry.isUnknownLang(entry.languageCode)) {
                add(languageName ?: languageCodeTag(entry.languageCode))
            }
        }.joinToString(" · ")
        Text(
            text = meta,
            color = colors.textSubtle,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        // Actions at the right: Delete, Export .txt (muted), then Copy nearest the thumb
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TranscribeTextAction(text = "Delete", onClick = onDelete)
            TranscribeTextAction(text = "Export .txt", onClick = onExportTxt)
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

/** Compact `m:ss` duration label (`2:14`) matching the redesign spec for transcribed files. */
private fun formatAudioFileDurationLabel(durationSeconds: Double): String {
    val total = kotlin.math.round(durationSeconds).toInt().coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
    } else {
        "%d:%02d".format(Locale.US, minutes, seconds)
    }
}

/** Muted text action with a 48 dp touch target. */
@Composable
private fun TranscribeTextAction(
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
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun TranscribeModelPickerDialog(
    installedModels: List<MobileModelInfo>,
    selectedModelKey: String,
    onSelect: (String) -> Unit,
    onOpenModelsTab: () -> Unit,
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
            border = BorderStroke(0.9.dp, colors.border)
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
                        text = "Speech Model",
                        color = colors.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        EqhoCloseIcon(tint = colors.textMuted, size = 16.dp)
                    }
                }

                installedModels.forEach { model ->
                    val selected = model.key == selectedModelKey
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .clickable { onSelect(model.key) },
                        shape = RoundedCornerShape(11.dp),
                        color = colors.canvas,
                        border = BorderStroke(
                            if (selected) 1.2.dp else 0.8.dp,
                            if (selected) colors.accentLine else colors.borderSubtle
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 13.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = friendlyModelNameForKey(model.key),
                                    color = colors.text,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${modelLanguageCountLabel(model.key)} · ${model.sizeMb} MB",
                                    color = colors.textMuted,
                                    fontSize = 11.5.sp
                                )
                            }
                            if (selected) {
                                EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                            }
                        }
                    }
                }

                Text(
                    text = "Manage models in Models tab",
                    color = colors.accentLine,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onOpenModelsTab)
                        .padding(vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun TranscribeLanguagePickerDialog(
    languages: List<LanguageInfo>,
    selectedCode: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val scrollState = rememberScrollState()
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
            border = BorderStroke(0.9.dp, colors.border)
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
                        text = "Audio Language",
                        color = colors.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        EqhoCloseIcon(tint = colors.textMuted, size = 16.dp)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 390.dp)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Auto-detect at the very top (matching Desktop 0.9.6.11)
                    val autoSelected = selectedCode == "auto"
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect("auto") },
                        shape = RoundedCornerShape(10.dp),
                        color = colors.canvas,
                        border = BorderStroke(
                            if (autoSelected) 1.2.dp else 0.8.dp,
                            if (autoSelected) colors.accentLine else colors.borderSubtle
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                EqhoGlobeIcon(tint = colors.accentLine, size = 16.dp)
                                Column {
                                    Text(
                                        text = "Auto-detect",
                                        color = colors.text,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Detects language on first chunk",
                                        color = colors.textMuted,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            if (autoSelected) {
                                EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                            }
                        }
                    }

                    languages.forEach { lang ->
                        val selected = selectedCode.equals(lang.code, ignoreCase = true)
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelect(lang.code) },
                            shape = RoundedCornerShape(10.dp),
                            color = colors.canvas,
                            border = BorderStroke(
                                if (selected) 1.2.dp else 0.8.dp,
                                if (selected) colors.accentLine else colors.borderSubtle
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 13.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = languageCodeTag(lang.code),
                                        color = if (selected) colors.accentLine else colors.textSubtle,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.width(28.dp)
                                    )
                                    Text(
                                        text = lang.name,
                                        color = colors.text,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                                if (selected) {
                                    EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                                }
                            }
                        }
                    }
                }

                if (scrollState.canScrollForward) {
                    Text(
                        text = "Scroll for more languages",
                        color = colors.textSubtle,
                        fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
            }
        }
    }
}
