package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.trCount
import xyz.damt.eqho.i18n.languageName
import xyz.damt.eqho.i18n.tr
import xyz.damt.eqho.overlay.EqhoOverlayService
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.delay
import xyz.damt.eqho.audio.AudioFileTranscriber
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.HistoryEntry
import xyz.damt.eqho.data.TranscribedFileEntry
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.engine.TinyAsrCatalog
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.share.WhatsAppCard
import xyz.damt.eqho.share.audioFileTitle
import xyz.damt.eqho.share.isWhatsAppInstalled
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
 * Clean non-technical model labels for the Audio tab's Quality dropdown when Language is set to
 * Auto-detect (never leaks technical model codenames).
 */
internal fun transcribeAutoModelLabel(modelKey: String): String =
    when (modelKey.trim().lowercase(Locale.ROOT)) {
        SherpaOnnxCatalog.PARAKEET_110M_EN -> tr("Light (English)")
        SherpaOnnxCatalog.PARAKEET_TDT_V2 -> tr("High quality (English)")
        SherpaOnnxCatalog.PARAKEET_TDT_V3 ->
            trCount(SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.size, "High quality ({0} language)", "High quality ({0} languages)")
        GLOBAL_MINI_KEY -> tr("Light (Multilingual)")
        else -> TinyAsrCatalog.packForKey(modelKey)?.let { "${qualityForModel(it.key)} (${packLanguageNames(it)})" }
            ?: qualityForModel(modelKey)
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
    onPersistSelectedModel: (String) -> Unit = {},
    onToggleFavoriteLanguage: (String) -> Unit = {},
    onDownloadModel: (MobileModelInfo) -> Unit = {},
    onNavigateToModels: () -> Unit,
    onOpenUpgrade: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current

    val state by transcriber.state.collectAsState()
    val archive by transcriber.archive.collectAsState()

    // A long recording needs a while; the phone should not go to sleep over it.
    KeepScreenOn(state.isTranscribing)
    // Phones like the OnePlus freeze an app that is not on the screen, unless one of these two is on.
    val goesOnInBackground = EqhoOverlayService.isRunning.collectAsState().value ||
        remember(state.isLong) { isEqhoAccessibilityEnabled(context) }
    var canNotify by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }
    LaunchedEffect(state.isLong, goesOnInBackground) {
        // Asked where it makes sense, and not again after a no.
        if (state.isLong && goesOnInBackground && !canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.findActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == false
        ) {
            askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val soldGb = remember(deviceRamMb) { soldMemoryGb(deviceRamMb) }
    val phone = remember(deviceRamMb) { readPhoneProfile(deviceRamMb) }
    val availableKeys = remember(models) { models.map { it.key } }
    val ramNeedMbByKey = remember(models) { models.associate { it.key to it.ramRequirementMb } }
    val curatedLanguages = remember(languages) { curateUltraCleanLanguages(languages) }
    val curatedModels = remember(models, deviceRamMb, settings.activeModelKey, recommendedModelKey) {
        offeredModels(
            curateVerifiedMobileModels(models, deviceRamMb),
            settings.activeModelKey.ifBlank { recommendedModelKey }
        )
    }
    val installedModels = remember(curatedModels, downloadStates) {
        curatedModels.filter { downloadStates[it.key]?.status == ModelDownloadStatus.INSTALLED }
    }
    val installedKeys = remember(installedModels) { installedModels.map { it.key }.toSet() }
    val languageRows = remember(curatedLanguages, availableKeys, ramNeedMbByKey, soldGb) {
        buildLanguageRows(curatedLanguages, availableKeys, ramNeedMbByKey, soldGb)
    }

    // Restore the persisted Audio-tab model when it is still installed and in the
    // catalog; otherwise fall back to the current default (global active model, then
    // the recommendation).
    var selectedModelKey by remember(settings.transcribeModelKey, settings.activeModelKey, installedModels) {
        mutableStateOf(
            initialTranscribeModelKey(
                savedKey = TinyAsrCatalog.recordingModelKey(settings.transcribeModelKey, settings.activeModelKey, installedKeys),
                defaultKey = settings.activeModelKey.ifBlank { recommendedModelKey },
                installedKeys = installedKeys,
                catalogKeys = curatedModels.map { it.key }.toSet()
            )
        )
    }
    var selectedLanguageCode by rememberSaveable {
        mutableStateOf(
            if (EqhoVerifiedCatalog.isEnglishOnlyModelKey(
                    selectedModelKey.ifBlank { settings.activeModelKey.ifBlank { recommendedModelKey } }
                )
            ) {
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
    // The model on this phone that recognises the language by itself, the active one if it can.
    val detectingModel = (listOfNotNull(activeModel).filter { it.key in installedKeys } + installedModels).firstOrNull {
        !EqhoVerifiedCatalog.isEnglishOnlyModelKey(it.key) && !TinyAsrCatalog.isTinyModelKey(it.key)
    }
    val isEnglishOnly = activeModel?.let { EqhoVerifiedCatalog.isEnglishOnlyModelKey(it.key) } ?: false

    val whatsAppInstalled = remember { isWhatsAppInstalled(context) }
    var showLanguageMenu by remember { mutableStateOf(false) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var copiedId by remember { mutableStateOf<String?>(null) }
    var pendingExportEntry by remember { mutableStateOf<TranscribedFileEntry?>(null) }
    var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val qualityDropdownItems = remember(
        selectedLanguageCode,
        curatedModels,
        availableKeys,
        ramNeedMbByKey,
        installedKeys,
        activeModel,
        downloadStates,
        phone
    ) {
        if (selectedLanguageCode.equals("auto", ignoreCase = true)) {
            // A language pack cannot tell which language it hears, so only the ones on the phone are listed.
            curatedModels.filter { !TinyAsrCatalog.isTinyModelKey(it.key) || it.key in installedKeys }.map { model ->
                val blocked = modelBlockedReason(model.key, model.ramRequirementMb, phone)
                val isInstalled = model.key in installedKeys
                val isActive = blocked == null && isInstalled &&
                    model.key.equals(activeModel?.key, ignoreCase = true)
                QualityDropdownItem(
                    modelKey = model.key,
                    quality = dictationQualityForModelKey(model.key),
                    title = transcribeAutoModelLabel(model.key),
                    subtitle = qualityDropdownSubtitle(
                        sizeMb = model.sizeMb.toInt(),
                        isInstalled = isInstalled,
                        isActive = isActive,
                        downloadProgress = downloadStates[model.key],
                        blockedError = blocked,
                        ramNeedGb = soldGbForRequirementMb(model.ramRequirementMb)
                    ),
                    isActive = isActive,
                    isEnabled = blocked == null
                )
            }
        } else {
            qualityOptionsForLanguage(selectedLanguageCode, 0L, availableKeys).map { option ->
                val needMb = ramNeedMbByKey[option.modelKey] ?: 0L
                val blocked = modelBlockedReason(option.modelKey, needMb, phone)
                val isInstalled = option.modelKey in installedKeys
                val isActive = blocked == null && isInstalled &&
                    option.modelKey.equals(activeModel?.key, ignoreCase = true)
                QualityDropdownItem(
                    modelKey = option.modelKey,
                    quality = option.quality,
                    title = qualityLabel(option.quality),
                    subtitle = qualityDropdownSubtitle(
                        sizeMb = option.sizeMb,
                        isInstalled = isInstalled,
                        isActive = isActive,
                        downloadProgress = downloadStates[option.modelKey],
                        blockedError = blocked,
                        ramNeedGb = soldGbForRequirementMb(needMb)
                    ),
                    isActive = isActive,
                    isEnabled = blocked == null
                )
            }
        }
    }

    LaunchedEffect(copiedId) {
        if (copiedId != null) {
            delay(1600L)
            copiedId = null
        }
    }

    fun startTranscriptionForUri(uri: Uri) {
        if (!hasInstalledModel) {
            Toast.makeText(context, tr("Download a speech model first."), Toast.LENGTH_SHORT).show()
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
                Toast.makeText(context, tr("Saved transcript (.txt)"), Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, tr("Could not export transcript."), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val visibleArchive = remember(archive) {
        archive.sortedByDescending { it.createdAtMs }
    }

    val languageHint = remember(isEnglishOnly, selectedLanguageCode, activeModel) {
        when {
            !isEnglishOnly -> evaluateModelLanguageSuitability(
                curatedLanguages.firstOrNull { it.code == selectedLanguageCode }, activeModel, availableKeys
            )?.body
            selectedLanguageCode == "auto" ->
                tr("English-only model active. Switch to a Multilingual model for Auto-detect.")
            selectedLanguageCode != "en" ->
                tr("English-only model active. Switch to a Multilingual model for this language.")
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
                border = BorderStroke(0.8.dp, colors.borderSubtle)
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
                        EqhoIconTile(glyph = PhosphorGlyph.WAVEFORM, tint = colors.text)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = tr("Transcribe audio files"),
                                color = colors.text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = tr("Voice notes and recordings, offline."),
                                color = colors.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Quality + Language selects (small label above the value). Both
                    // side by side when they fit; stacked vertically otherwise.
                    ModelLanguageChipRow(
                        modelChip = {
                            val modelLabel = activeModel?.let { qualityForModel(it.key) }
                                ?: tr("Choose quality")
                            Box(propagateMinConstraints = true) {
                                TranscribeSelectorChip(
                                    label = tr("Quality"),
                                    value = modelLabel,
                                    enabled = !state.isTranscribing,
                                    onClick = {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        showQualityMenu = true
                                    }
                                )
                                QualityDropdownMenu(
                                    expanded = showQualityMenu,
                                    items = qualityDropdownItems,
                                    onSelectItem = { item ->
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        val isInstalled = item.modelKey in installedKeys
                                        if (isInstalled) {
                                            selectedModelKey = item.modelKey
                                            onPersistSelectedModel(item.modelKey)
                                        } else {
                                            val status = downloadStates[item.modelKey]?.status
                                            val isBusy = status == ModelDownloadStatus.QUEUED ||
                                                status == ModelDownloadStatus.DOWNLOADING
                                            if (!isBusy) {
                                                models.firstOrNull {
                                                    it.key.equals(item.modelKey, ignoreCase = true)
                                                }?.let(onDownloadModel)
                                            }
                                        }
                                        showQualityMenu = false
                                    },
                                    onManageDownloads = {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        showQualityMenu = false
                                        onNavigateToModels()
                                    },
                                    onDismiss = { showQualityMenu = false }
                                )
                            }
                        },
                        languageChip = {
                            // A language pack cannot detect the language: name the one it will write.
                            val usedLanguageCode = if (selectedLanguageCode == "auto") {
                                TinyAsrCatalog.languageFor(activeModel?.key.orEmpty(), "auto", settings.selectedLanguageCode)
                            } else {
                                selectedLanguageCode
                            }
                            val langDisplay = if (usedLanguageCode == "auto") {
                                tr("Auto-detect")
                            } else {
                                curatedLanguages.firstOrNull {
                                    it.code.equals(usedLanguageCode, ignoreCase = true)
                                }?.let { languageName(it.code, it.name) } ?: selectedLanguageCode.uppercase()
                            }
                            Box(propagateMinConstraints = true) {
                                TranscribeSelectorChip(
                                    label = tr("Language"),
                                    value = langDisplay,
                                    enabled = !state.isTranscribing,
                                    onClick = {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        showLanguageMenu = true
                                    }
                                )
                                LanguageDropdownMenu(
                                    expanded = showLanguageMenu,
                                    rows = languageRows,
                                    selectedCode = usedLanguageCode,
                                    favoriteLanguageCodes = settings.favoriteLanguageCodes,
                                    includeAutoDetect = activeModel == null || detectingModel != null,
                                    onSelectAutoDetect = {
                                        selectedLanguageCode = "auto"
                                        if (detectingModel != null && detectingModel.key != activeModel?.key) {
                                            selectedModelKey = detectingModel.key
                                            onPersistSelectedModel(detectingModel.key)
                                        }
                                        showLanguageMenu = false
                                    },
                                    onSelectLanguage = { code ->
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        selectedLanguageCode = code
                                        val currentCompatible = activeModel != null &&
                                            activeModel.key in installedKeys &&
                                            isModelVisibleForLanguage(activeModel, code)
                                        if (!currentCompatible) {
                                            val compatibleInstalled = qualityOptionsForLanguage(code, 0L, availableKeys)
                                                .firstOrNull { it.modelKey in installedKeys }
                                                ?.modelKey
                                            if (compatibleInstalled != null) {
                                                selectedModelKey = compatibleInstalled
                                                onPersistSelectedModel(compatibleInstalled)
                                            }
                                        }
                                        showLanguageMenu = false
                                    },
                                    onToggleFavorite = onToggleFavoriteLanguage,
                                    onDismiss = { showLanguageMenu = false },
                                    maxHeight = 360.dp
                                )
                            }
                        }
                    )

                    // Neutral inline hint when an English-only model meets Auto-detect / non-English
                    if (languageHint != null) {
                        Text(
                            text = languageHint,
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            style = EqhoTextStyles.Paragraph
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
                                            text = audioFileTitle(state.fileName),
                                            color = colors.text,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = state.statusText.ifBlank { tr("Transcribing audio…") },
                                        color = colors.textMuted,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                EqhoSecondaryButton(
                                    text = tr("Cancel"),
                                    onClick = { transcriber.cancel() },
                                    compact = true
                                )
                            }
                            if (state.isLong) {
                                Text(
                                    text = when {
                                        !goesOnInBackground -> tr("Keep Eqho open until it is done.")
                                        canNotify -> tr("You can leave Eqho. You get a notification.")
                                        else -> tr("You can leave Eqho until it is done.")
                                    },
                                    color = colors.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    style = EqhoTextStyles.Paragraph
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
                            EqhoNeutralButton(
                                text = if (hasInstalledModel) tr("Choose file") else tr("Choose quality"),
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
                        Text(
                            text = tr("Or hold a voice note in another app, tap Share and choose\u00A0Eqho."),
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            style = EqhoTextStyles.Paragraph
                        )
                    }

                    // Completion / Error feedback
                    if (!state.isTranscribing && !state.errorMessage.isNullOrBlank()) {
                        Text(
                            text = diagnosticPresentation(state.errorMessage!!),
                            color = if (state.needsUnlimited) colors.text else colors.error,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            style = EqhoTextStyles.Paragraph
                        )
                        if (state.needsUnlimited) {
                            EqhoSecondaryButton(text = tr("See options"), onClick = onOpenUpgrade, compact = true)
                        }
                    } else if (!state.isTranscribing && state.statusText.isNotBlank()) {
                        Text(
                            text = state.statusText,
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 2. "Transcribed files" label
        if (whatsAppInstalled) {
            item(key = "whatsapp_button") { WhatsAppCard() }
        }

        item(key = "archive_header") {
            EqhoSectionLabel(
                text = tr("Transcribed files"),
                glyph = PhosphorGlyph.FILE_AUDIO,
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
                            text = if (archive.isEmpty()) tr("No transcribed files yet") else tr("No matching files"),
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (archive.isEmpty()) {
                                tr("Their text will show up here.")
                            } else {
                                tr("Try a different search.")
                            },
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = EqhoTextStyles.Paragraph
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
                                val shownLanguage = curatedLanguages.firstOrNull {
                                    it.code.equals(entry.languageCode, ignoreCase = true)
                                }?.let { languageName(it.code, it.name) }
                                TranscribedFileCard(
                                    entry = entry,
                                    languageName = shownLanguage,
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
                                        shareTranscript(context, entry.text)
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
 * Width of the Language chip beside the Quality chip: both get the same width, unless one of
 * them needs more than its half to show its text on one line.
 */
internal fun languageChipWidth(
    modelIdealWidthPx: Int,
    languageIdealWidthPx: Int,
    spacingPx: Int,
    availableWidthPx: Int
): Int {
    val half = (availableWidthPx - spacingPx) / 2
    return when {
        languageIdealWidthPx > half -> languageIdealWidthPx
        modelIdealWidthPx > half -> availableWidthPx - spacingPx - modelIdealWidthPx
        else -> half
    }
}

/**
 * Model + Language selector chips on one or two lines: side by side when both
 * fit at their natural width (equally wide, see [languageChipWidth]),
 * stacked vertically when they do not — the full model name is always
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
                val languagePlaceable = language.measure(
                    Constraints.fixedWidth(languageChipWidth(modelIdeal, languageIdeal, spacing, width))
                )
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
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = colors.surfaceTertiary,
        border = BorderStroke(0.8.dp, colors.border)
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
                    fontSize = 11.sp,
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
    onShare: () -> Unit,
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
                text = audioFileTitle(entry.fileName),
                color = colors.textSubtle,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = entry.shownTime,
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
            style = EqhoTextStyles.Spoken,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(end = 6.dp)
                .then(
                    if (canExpand) {
                        Modifier.clickable(
                            onClickLabel = if (expanded) tr("Show less") else tr("Show more"),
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
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        // Actions at the right: Delete, Export (.txt), Share (muted), then Copy nearest the thumb
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TranscribeTextAction(text = tr("Delete"), onClick = onDelete)
            TranscribeTextAction(text = tr("Export"), onClick = onExportTxt)
            TranscribeTextAction(text = tr("Share"), onClick = onShare)
            Spacer(modifier = Modifier.width(4.dp))
            EqhoSecondaryButton(
                text = if (isCopied) tr("Copied") else tr("Copy"),
                onClick = onCopy,
                compact = true
            )
        }
    }
}

/** Keeps the screen on for as long as [active] is true. */
@Composable
internal fun KeepScreenOn(active: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, active) {
        view.keepScreenOn = active
        onDispose { view.keepScreenOn = false }
    }
}

/** Compact `m:ss` duration label (`2:14`) matching the redesign spec for transcribed files. */
internal fun formatAudioFileDurationLabel(durationSeconds: Double): String {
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
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
