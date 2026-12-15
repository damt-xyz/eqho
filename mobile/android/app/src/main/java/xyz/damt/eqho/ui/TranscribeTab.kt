package xyz.damt.eqho.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import xyz.damt.eqho.audio.AudioFileTranscriber
import xyz.damt.eqho.audio.AudioFormatHelper
import xyz.damt.eqho.data.EqhoSettings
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
    onNavigateToModels: () -> Unit,
    onOpenUpgrade: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current

    val state by transcriber.state.collectAsState()
    val archive by transcriber.archive.collectAsState()

    val curatedLanguages = remember(languages) { curateUltraCleanLanguages(languages) }
    val curatedModels = remember(models, deviceRamMb) { curateVerifiedMobileModels(models, deviceRamMb) }
    val installedModels = remember(curatedModels, downloadStates) {
        curatedModels.filter { downloadStates[it.key]?.status == ModelDownloadStatus.INSTALLED }
    }

    var selectedModelKey by rememberSaveable {
        mutableStateOf(settings.activeModelKey.ifBlank { recommendedModelKey })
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

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var oldestFirst by rememberSaveable { mutableStateOf(false) }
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

    val visibleArchive = remember(archive, searchQuery, oldestFirst) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        val filtered = if (q.isEmpty()) {
            archive
        } else {
            archive.filter {
                it.fileName.lowercase(Locale.ROOT).contains(q) ||
                    it.text.lowercase(Locale.ROOT).contains(q) ||
                    it.formatBadge.lowercase(Locale.ROOT).contains(q) ||
                    it.languageCode.lowercase(Locale.ROOT).contains(q)
            }
        }
        if (oldestFirst) filtered.sortedBy { it.createdAtMs } else filtered.sortedByDescending { it.createdAtMs }
    }

    val heroBg = if (colors.isDark) Color(0xFF131926) else Color(0xFFEFF6FF)
    val heroBorder by animateColorAsState(
        targetValue = if (state.isTranscribing) {
            colors.accentLine
        } else if (colors.isDark) {
            Color(0xFF3B82F6).copy(alpha = 0.28f)
        } else {
            Color(0xFF2563EB).copy(alpha = 0.22f)
        },
        label = "heroBorder"
    )
    val emblemBg = if (colors.isDark) Color(0xFF2563EB).copy(alpha = 0.18f) else Color(0xFF2563EB).copy(alpha = 0.10f)
    val emblemBorder = if (colors.isDark) Color(0xFF60A5FA).copy(alpha = 0.28f) else Color(0xFF2563EB).copy(alpha = 0.20f)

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

        // 1. Featured Audio-File Transcription Hero Card (Desktop 0.9.6.11 parity)
        item(key = "hero_card") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = heroBg,
                border = BorderStroke(1.2.dp, heroBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Header row: file-audio emblem + title + concise description
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(emblemBg)
                                .border(1.dp, emblemBorder, RoundedCornerShape(13.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            EqhoWaveformIcon(tint = colors.accentLine, size = 23.dp)
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Transcribe Audio Files",
                                color = colors.text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Turn recordings, voice memos, or WhatsApp notes into text offline.",
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }

                    // Model + Language (with Auto-detect) selector row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val modelLabel = activeModel?.let { friendlyModelNameForKey(it.key) }
                            ?: "No model"
                        TranscribeSelectorChip(
                            label = "Model",
                            value = modelLabel,
                            enabled = !state.isTranscribing,
                            onClick = {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                if (hasInstalledModel) showModelPicker = true else onNavigateToModels()
                            },
                            modifier = Modifier.weight(1f)
                        )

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
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Gentle amber inline hint when English-only model meets Auto-detect / non-English
                    if (languageHint != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EqhoWarningTriangleIcon(tint = colors.warning, size = 14.dp)
                            Text(
                                text = languageHint,
                                color = colors.warning,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }

                    // Primary CTA or Active Progress + Cancel
                    if (state.isTranscribing) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                    trackColor = if (colors.isDark) Color.White.copy(alpha = 0.10f) else Color(0xFF2563EB).copy(alpha = 0.14f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 10.dp),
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
                                    onClick = { transcriber.cancel() }
                                )
                            }
                        }
                    } else {
                        EqhoPrimaryButton(
                            text = if (hasInstalledModel) "Choose Audio File" else "Download Model First",
                            leadingIcon = {
                                if (hasInstalledModel) {
                                    EqhoUploadIcon(tint = Color.White, size = 16.dp)
                                } else {
                                    EqhoDownloadIcon(tint = Color.White, size = 16.dp)
                                }
                            },
                            onClick = {
                                transcriber.clearBanner()
                                if (!hasInstalledModel) {
                                    onNavigateToModels()
                                } else {
                                    openAudioLauncher.launch(SUPPORTED_AUDIO_MIME_TYPES)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        )

                        Text(
                            text = "WAV · MP3 · M4A · OPUS · OGG · FLAC",
                            color = colors.textSubtle,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // Completion / Error feedback
                    if (!state.isTranscribing && !state.errorMessage.isNullOrBlank()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EqhoWarningCircleIcon(tint = colors.error, size = 14.dp)
                            Text(
                                text = state.errorMessage!!,
                                color = colors.error,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        }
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

        // 2. Archive Section Header + Newest/Oldest Sort Button
        item(key = "archive_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (archive.isEmpty()) "TRANSCRIBED FILES" else "TRANSCRIBED FILES (${visibleArchive.size})",
                    color = colors.textMuted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp
                )
                if (archive.size > 1) {
                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = colors.surface,
                        border = BorderStroke(0.9.dp, colors.border),
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                oldestFirst = !oldestFirst
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EqhoSortArrowsIcon(tint = colors.textMuted, size = 14.dp)
                            Text(
                                text = if (oldestFirst) "Oldest" else "Newest",
                                color = colors.textMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        // Search bar when there are transcribed files
        if (archive.isNotEmpty()) {
            item(key = "archive_search") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(11.dp),
                    color = colors.surface,
                    border = BorderStroke(0.9.dp, colors.borderSubtle)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EqhoSearchIcon(tint = colors.textSubtle, size = 16.dp)
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search transcribed files...",
                                    color = colors.textSubtle,
                                    fontSize = 13.sp
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = colors.text, fontSize = 13.sp),
                                cursorBrush = SolidColor(colors.accentLine),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { searchQuery = "" },
                                contentAlignment = Alignment.Center
                            ) {
                                EqhoCloseIcon(tint = colors.textMuted, size = 14.dp)
                            }
                        }
                    }
                }
            }
        }

        // 3. Empty state or Archive items
        if (visibleArchive.isEmpty()) {
            item(key = "archive_empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surface,
                    border = BorderStroke(0.8.dp, colors.borderSubtle)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (archive.isEmpty()) "No transcribed files yet" else "No matching files",
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (archive.isEmpty()) {
                                "Pick an audio file above, or share a voice note from WhatsApp directly to Eqho."
                            } else {
                                "Try a different search keyword."
                            },
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        } else {
            itemsIndexed(
                items = visibleArchive,
                key = { _, item -> item.id }
            ) { idx, entry ->
                val isExpanded = entry.id in expandedIds
                val isCopied = copiedId == entry.id
                TranscribedFileCard(
                    indexNumber = idx + 1,
                    entry = entry,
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
                    onShare = {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, entry.fileName)
                            putExtra(Intent.EXTRA_TEXT, entry.text)
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(shareIntent, "Share transcript"))
                        }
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
        TranscribeLanguagePickerDialog(
            languages = curatedLanguages,
            selectedCode = selectedLanguageCode,
            onSelect = { code ->
                selectedLanguageCode = code
                showLanguagePicker = false
            },
            onDismiss = { showLanguagePicker = false }
        )
    }
}

@Composable
private fun TranscribeSelectorChip(
    label: String,
    value: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalEqhoColors.current
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = colors.surface,
        border = BorderStroke(0.9.dp, colors.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    text = label,
                    color = colors.textSubtle,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
                Text(
                    text = value,
                    color = if (enabled) colors.text else colors.textMuted,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            EqhoChevronIcon(
                tint = colors.textMuted,
                direction = ChevronDirection.DOWN,
                size = 13.dp
            )
        }
    }
}

@Composable
private fun TranscribedFileCard(
    indexNumber: Int,
    entry: TranscribedFileEntry,
    expanded: Boolean,
    isCopied: Boolean,
    onToggleExpand: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onExportTxt: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val longTranscript = entry.text.length > 260 || entry.text.count { it == '\n' } >= 5

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(13.dp),
        color = colors.surface,
        border = BorderStroke(0.8.dp, colors.borderSubtle)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top row: #index + filename + neutral-outlined format badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "#$indexNumber",
                        color = colors.textSubtle,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = entry.fileName,
                        color = colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = colors.canvas,
                    border = BorderStroke(0.8.dp, colors.border)
                ) {
                    Text(
                        text = entry.formatBadge,
                        color = colors.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            // Metadata line: ISO language code + duration + model + time
            val meta = buildList {
                if (entry.languageCode.isNotBlank()) {
                    add(languageCodeTag(entry.languageCode))
                }
                add(AudioFormatHelper.formatDurationLabel(entry.durationSeconds))
                if (entry.modelKey.isNotBlank()) {
                    add(friendlyModelNameForKey(entry.modelKey))
                }
                add(entry.formattedTime)
            }.joinToString(" · ")
            Text(
                text = meta,
                color = colors.textSubtle,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // Transcript body
            Text(
                text = entry.text,
                color = colors.text,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                maxLines = if (expanded) Int.MAX_VALUE else 6,
                overflow = TextOverflow.Ellipsis
            )

            if (longTranscript) {
                Text(
                    text = if (expanded) "Show less" else "Show more",
                    color = colors.accentLine,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onToggleExpand)
                        .padding(vertical = 2.dp)
                )
            }

            HorizontalDivider(thickness = 0.7.dp, color = colors.borderSubtle)

            // Thumb-friendly action bar: Delete (left) | Export .txt, Share, Copy (closest to right thumb)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TranscribeCardIconButton(
                    onClick = onDelete,
                    icon = { EqhoTrashIcon(tint = colors.textMuted, size = 16.dp) }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TranscribeCardIconButton(
                        onClick = onExportTxt,
                        icon = { EqhoExportIcon(tint = colors.textMuted, size = 16.dp) }
                    )
                    TranscribeCardIconButton(
                        onClick = onShare,
                        icon = { EqhoShareIcon(tint = colors.textMuted, size = 16.dp) }
                    )
                    TranscribeCardIconButton(
                        onClick = onCopy,
                        highlighted = isCopied,
                        icon = {
                            if (isCopied) {
                                EqhoCheckIcon(tint = colors.accentLine, size = 16.dp)
                            } else {
                                EqhoCopyIcon(tint = colors.text, size = 16.dp)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TranscribeCardIconButton(
    onClick: () -> Unit,
    highlighted: Boolean = false,
    icon: @Composable () -> Unit
) {
    val colors = LocalEqhoColors.current
    Surface(
        modifier = Modifier
            .defaultMinSize(minWidth = 38.dp, minHeight = 36.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = colors.canvas,
        border = BorderStroke(
            width = if (highlighted) 1.dp else 0.8.dp,
            color = if (highlighted) colors.accentLine else colors.borderSubtle
        )
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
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
