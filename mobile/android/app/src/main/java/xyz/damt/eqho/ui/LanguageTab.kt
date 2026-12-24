package xyz.damt.eqho.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import xyz.damt.eqho.BuildConfig
import xyz.damt.eqho.R
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.theme.languageTabColors

private const val BYTES_PER_MB = 1024L * 1024L

/**
 * The Language tab (owner-approved design v19, 2026-12-18; replaces the Models tab): the
 * dictation language, the quality cards of that language, the temporary notification box and
 * the list of downloaded models. Choosing a language or quality stores `dictationQuality`;
 * nothing downloads by itself.
 */
@Composable
fun LanguageTab(
    settings: EqhoSettings,
    deviceRamMb: Long,
    phone: PhoneProfile,
    languages: List<LanguageInfo>,
    models: List<MobileModelInfo>,
    recommendedModelKey: String,
    downloadStates: Map<String, ModelDownloadProgress>,
    readyModelKey: String?,
    onReadyShown: () -> Unit,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onToggleFavoriteLanguage: (String) -> Unit = {},
    onDownloadModel: (MobileModelInfo) -> Unit,
    onCancelDownload: (MobileModelInfo) -> Unit,
    onDeleteModel: (MobileModelInfo) -> Unit
) {
    val c = languageTabColors()
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val fontScale = LocalDensity.current.fontScale

    // Never the raw memory reading: the sold size (a 3.7 GB reading is a 4 GB phone).
    val soldGb = remember(deviceRamMb) { soldMemoryGb(deviceRamMb) }
    val availableKeys = remember(models) { models.map { it.key } }
    val ramNeedMbByKey = remember(models) { models.associate { it.key to it.ramRequirementMb } }
    val curatedLanguages = remember(languages) { curateUltraCleanLanguages(languages) }
    val installedKeys = remember(downloadStates) {
        downloadStates.filterValues { it.status == ModelDownloadStatus.INSTALLED }.keys
    }
    val activeKey = settings.activeModelKey.ifBlank { recommendedModelKey }
    val removalScope = rememberCoroutineScope()
    val storageRoot = java.io.File(context.filesDir, "models")
    val currentWhisperFiles = models.filter { !it.isOnnxModel }.map { it.ggmlFilename }.toSet()
    val currentOnnxKeys = models.filter { it.isOnnxModel }.map { it.key }.toSet()
    var retired by remember { mutableStateOf<List<RetiredDownload>>(emptyList()) }
    var pendingRetired by remember { mutableStateOf<RetiredDownload?>(null) }
    var retiredTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(installedKeys, retiredTick) {
        retired = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { retiredDownloads(storageRoot, currentWhisperFiles, currentOnnxKeys) }
    }


    // Free storage and the animation scale are re-read whenever the app comes back to the front
    // (for example after "Free up space") and when the download states change.
    var resumeTick by remember { mutableIntStateOf(0) }
    var freeBytes by remember { mutableLongStateOf(readFreeStorageBytes(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(resumeTick, downloadStates) { freeBytes = readFreeStorageBytes(context) }
    val animationsOn = remember(resumeTick) {
        animationsEnabledFor(
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        )
    }

    // Debug builds only: the owner's phone test can force every state with the intent extra.
    val debugOverride = if (BuildConfig.DEBUG) {
        parseDebugState(
            raw = context.findActivity()?.intent?.getStringExtra(DEBUG_STATE_EXTRA),
            isDebugBuild = true
        )
    } else {
        null
    }

    val resolvedChoice = chosenOptionFor(settings.selectedLanguageCode, settings.dictationQuality,
        soldGb * 1024L, availableKeys, ramNeedMbByKey, phone)
    val selectionKeys = if (settings.downloadedCardsMigrated && ownedSelectionMissing(settings, availableKeys, resolvedChoice?.modelKey))
        installedKeys - (resolvedChoice?.modelKey ?: "") else installedKeys

    val state = resolveLanguageTab(
        LanguageTabInput(
            languageCode = settings.selectedLanguageCode,
            storedQuality = settings.dictationQuality,
            availableModelKeys = availableKeys,
            installedKeys = selectionKeys,
            downloads = downloadStates,
            freeStorageBytes = freeBytes,
            soldMemoryGb = soldGb,
            cpuCores = phone.cpuCores,
            maxCpuMhz = phone.maxCpuMhz,
            ramNeedMbByKey = ramNeedMbByKey,
            activeKey = activeKey,
            readyKey = readyModelKey,
            debug = debugOverride
        )
    )

    // The box the user closed stays closed until another card (or language) is chosen.
    var dismissedNoticeKey by remember { mutableStateOf<String?>(null) }
    val noticeKey = state.notice?.let { "${state.chosen?.option?.modelKey}/${it.name}" }
    val noticeVisible = state.notice != null && noticeKey != dismissedNoticeKey
    var showLanguageSheet by remember { mutableStateOf(false) }
    var modelPendingDelete by remember { mutableStateOf<MobileModelInfo?>(null) }
    var pendingCard by remember { mutableStateOf<DownloadedCard?>(null) }
    var sharedLanguagesTarget by remember { mutableStateOf<Pair<DownloadedCard, MobileModelInfo>?>(null) }
    val ownedCards = resolveDownloadedCards(settings.downloadedCards, availableKeys)
        .filter { it.modelKey in installedKeys }
    var detailsOpenKey by remember { mutableStateOf<String?>(null) }

    // The "ready" box is shown once: it is consumed when the tab is left.
    val latestOnReadyShown by rememberUpdatedState(onReadyShown)
    var readySeen by remember { mutableStateOf(false) }
    LaunchedEffect(noticeVisible, state.notice) {
        if (noticeVisible && state.notice == NoticeKind.READY) readySeen = true
    }
    DisposableEffect(Unit) {
        onDispose { if (readySeen) latestOnReadyShown() }
    }

    fun commitChoice(option: QualityOption, options: List<QualityOption>, language: String = settings.selectedLanguageCode) {
        dismissedNoticeKey = null
        onReadyShown()
        // A model this phone must not use (memory or speed) is only chosen, never made active.
        val blocked = modelBlockedReason(option.modelKey, ramNeedMbByKey[option.modelKey] ?: 0L, phone) != null
        onUpdateSettings { s ->
            val current = s.activeModelKey.ifBlank { recommendedModelKey }
            val next = if (blocked) null else nextActiveModelKey(current, option.modelKey, installedKeys, options)
            val withQuality = s.copy(dictationQuality = option.quality.token,
                downloadedCards = if (option.modelKey in installedKeys) s.downloadedCards + DownloadedCard(language, option.quality, option.modelKey).id else s.downloadedCards)
            if (next != null && next != current) withQuality.copy(activeModelKey = next) else withQuality
        }
    }

    fun chooseCard(card: CardUi) {
        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
        commitChoice(card.option, state.cards.map { it.option })
    }

    fun chooseLanguage(code: String) {
        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
        onSelectLanguage(code)
        val options = qualityOptionsForLanguage(code, 0L, availableKeys)
        // A language starts on its default quality.
        val option = chosenOptionFor(code, "", soldGb * 1024L, availableKeys, ramNeedMbByKey, phone)
        if (option != null) commitChoice(option, options, code) else dismissedNoticeKey = null
    }

    fun startDownload(card: CardUi) {
        val model = models.firstOrNull { it.key == card.option.modelKey } ?: return
        if (model.key in installedKeys) { commitChoice(card.option, state.cards.map { it.option }); return }
        // A blocked model (memory or speed) is never downloaded.
        if (modelBlockedReason(model.key, model.ramRequirementMb, phone) != null) return
        val free = readFreeStorageBytes(context)
        freeBytes = free
        // Not enough storage: the storage box shows instead and nothing is started.
        if (free >= 0L && free < model.sizeMb * BYTES_PER_MB) return
        dismissedNoticeKey = null
        onDownloadModel(model)
    }

    fun runNoticeAction() {
        val chosen = state.chosen ?: return
        val model = models.firstOrNull { it.key == chosen.option.modelKey }
        when (state.notice) {
            NoticeKind.NEED_DOWNLOAD, NoticeKind.STOPPED -> startDownload(chosen)
            NoticeKind.DOWNLOADING -> model?.let(onCancelDownload)
            NoticeKind.STORAGE -> openStorageSettings(context)
            else -> Unit
        }
    }

    val selectedLanguage = curatedLanguages.firstOrNull {
        it.code.equals(settings.selectedLanguageCode, ignoreCase = true)
    }
    val ownName = languageOwnName(
        settings.selectedLanguageCode,
        selectedLanguage?.name ?: EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[settings.selectedLanguageCode].orEmpty()
    )
    val englishName = selectedLanguage?.name?.takeIf { it.isNotBlank() && !it.equals(ownName, ignoreCase = true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.page)
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LanguageTabLabel(text = stringResource(R.string.lt_label_language), glyph = PhosphorGlyph.TRANSLATE)
        LanguageBox(
            ownName = ownName,
            englishName = englishName,
            onClick = { showLanguageSheet = true }
        )

        ScriptSelector(settings, onUpdateSettings)

        if (state.cards.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            LanguageTabLabel(text = stringResource(R.string.lt_label_quality), glyph = PhosphorGlyph.WAVEFORM)
            val notice = state.notice
            val standardName = stringResource(R.string.lt_quality_standard)
            val highName = stringResource(R.string.lt_quality_high)
            val nameOf = { card: CardUi -> if (card.option.quality == DictationQuality.HIGH) highName else standardName }
            // Two columns need the room: very small screens and large text get the cards under each other.
            val twoColumns = state.cards.size == 2 &&
                    LocalConfiguration.current.screenWidthDp >= TWO_COLUMNS_MIN_WIDTH_DP &&
                    LocalDensity.current.fontScale <= TWO_COLUMNS_MAX_FONT_SCALE
            val qualityCard = @Composable { card: CardUi, modifier: Modifier ->
                QualityCard(
                    card = card,
                    title = nameOf(card),
                    description = stringResource(
                        qualityDescription(
                            high = card.option.quality == DictationQuality.HIGH,
                            isEnglish = settings.selectedLanguageCode.equals("en", ignoreCase = true)
                        )
                    ),
                    animationsOn = animationsOn,
                    onChoose = { chooseCard(card) },
                    onDownload = { startDownload(card) },
                    modifier = modifier,
                    column = twoColumns,
                    besideDownload = twoColumns && state.cards.any { it.kind == CardKind.CHOSEN_NEEDS_DOWNLOAD }
                )
            }
            val noticeBox = @Composable { card: CardUi, tipAt: Float ->
                // A missing download needs no box: the card itself has the Download button.
                if (card.chosen && notice != null && noticeVisible && notice != NoticeKind.NEED_DOWNLOAD) {
                    NoticeBox(
                        kind = notice,
                        data = state.noticeData,
                        cardName = nameOf(card),
                        standardName = standardName,
                        onClose = {
                            dismissedNoticeKey = noticeKey
                            if (notice == NoticeKind.READY) onReadyShown()
                        },
                        onAction = { runNoticeAction() },
                        tipAt = tipAt
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (twoColumns) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.cards.forEach { card -> qualityCard(card, Modifier.weight(1f).fillMaxHeight()) }
                    }
                    state.cards.forEachIndexed { index, card -> noticeBox(card, if (index == 0) 0.25f else 0.75f) }
                } else {
                    state.cards.forEach { card ->
                        qualityCard(card, Modifier.fillMaxWidth())
                        noticeBox(card, 0.5f)
                    }
                }
            }
        }

        val installedModels = models.filter { it.key in installedKeys }
        val rows = ownedCards.mapNotNull { card -> installedModels.firstOrNull { it.key == card.modelKey }?.let { card to it } } +
                installedModels.filter { model -> ownedCards.none { it.modelKey == model.key } &&
                    curatedLanguages.none { language -> qualityOptionsForLanguage(language.code, 0L, availableKeys).any { it.modelKey == model.key } }
                }.map { null to it }
        if (rows.isNotEmpty() || retired.isNotEmpty()) {
            val colors = LocalEqhoColors.current
            Spacer(modifier = Modifier.height(6.dp))
            LanguageTabLabel(text = stringResource(R.string.lt_label_downloaded), glyph = PhosphorGlyph.HARD_DRIVES)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(0.8.dp, colors.borderSubtle)
            ) {
                Column {
                    rows.forEachIndexed { index, (card, model) ->
                        if (index > 0) HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                        val rowKey = card?.id ?: model.key
                        val sharedLanguageNames = if (card != null) {
                            sharedLanguageNamesForCard(card, ownedCards)
                        } else {
                            emptyList()
                        }
                        DownloadedRow(
                            label = card?.title ?: "Old download",
                            quality = card?.quality,
                            model = model,
                            sharedLanguageNames = sharedLanguageNames,
                            onShowSharedLanguages = if (card != null && sharedLanguageNames.isNotEmpty()) {
                                {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    sharedLanguagesTarget = card to model
                                }
                            } else {
                                null
                            },
                            detailsOpen = detailsOpenKey == rowKey,
                            onToggleDetails = {
                                detailsOpenKey = if (detailsOpenKey == rowKey) null else rowKey
                            },
                            onRemove = { pendingCard = card; modelPendingDelete = model }
                        )
                    }
                    retired.forEachIndexed { index, old ->
                        if (rows.isNotEmpty() || index > 0) {
                            HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                        }
                        DownloadedRow(
                            label = "Old download",
                            sizeMb = ((old.bytes + BYTES_PER_MB - 1) / BYTES_PER_MB).toInt(),
                            onRemove = { pendingRetired = old }
                        )
                    }
                }
            }
        }

        // Scroll clearance so the last row clears the floating bottom nav pill.
        Spacer(modifier = Modifier.navigationBarsPadding().height(92.dp))
    }

    if (showLanguageSheet) {
        LanguageSheet(
            rows = buildLanguageRows(curatedLanguages, availableKeys, ramNeedMbByKey, soldGb),
            currentCode = settings.selectedLanguageCode,
            favoriteLanguageCodes = settings.favoriteLanguageCodes,
            onSelect = { code ->
                showLanguageSheet = false
                chooseLanguage(code)
            },
            onToggleFavorite = onToggleFavoriteLanguage,
            onDismiss = { showLanguageSheet = false }
        )
    }

    pendingRetired?.let { old ->
        AlertDialog(onDismissRequest = { pendingRetired = null },
            title = { Text(stringResource(R.string.lt_delete_title, "Old download")) },
            text = { Text(stringResource(R.string.lt_delete_body, ((old.bytes + BYTES_PER_MB - 1) / BYTES_PER_MB).toInt())) },
            confirmButton = { TextButton(onClick = {
                // App-private files only; failure keeps the row visible.
                removalScope.launch {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { removeRetiredDownload(storageRoot, old, currentWhisperFiles, currentOnnxKeys) }
                    retiredTick++
                    pendingRetired = null
                }
            }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { pendingRetired = null }) { Text("Cancel") } })
    }

    val sharedTarget = sharedLanguagesTarget
    if (sharedTarget != null) {
        val (targetCard, targetModel) = sharedTarget
        val allNames = allSharedLanguageNamesForCard(targetCard, ownedCards)
        AlertDialog(
            onDismissRequest = { sharedLanguagesTarget = null },
            containerColor = c.surface,
            tonalElevation = 0.dp,
            shape = RoundedCornerShape(12.dp),
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Shared offline download",
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${targetModel.sizeMb} MB · shared by ${allNames.size} ${if (allNames.size == 1) "language" else "languages"}",
                        color = c.muted,
                        fontSize = 12.sp
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(allNames, key = { it }) { langName ->
                            Text(
                                text = langName,
                                color = c.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Text(
                        text = "Removing one language keeps the file until the last language is removed.",
                        color = c.muted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        style = EqhoTextStyles.Paragraph
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { sharedLanguagesTarget = null }) {
                    Text(
                        text = "Close",
                        color = c.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }

    val pending = modelPendingDelete
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { modelPendingDelete = null },
            containerColor = c.surface,
            tonalElevation = 0.dp,
            shape = RoundedCornerShape(12.dp),
            title = {
                Text(
                    text = stringResource(R.string.lt_delete_title, pendingCard?.title ?: "Old download"),
                    color = c.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (pendingCard?.let { !lastDownloadOwner(it, ownedCards) } == true) "Other languages still use this download." else stringResource(R.string.lt_delete_body, pending.sizeMb.toInt()),
                    color = c.muted,
                    fontSize = 13.sp
                )
            },
            dismissButton = {
                TextButton(onClick = { modelPendingDelete = null }) {
                    Text(stringResource(R.string.lt_delete_cancel), color = c.muted, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val card = pendingCard
                        if (card != null && !lastDownloadOwner(card, ownedCards)) {
                            onUpdateSettings { s ->
                                s.copy(
                                    downloadedCards = withoutDownloadedCard(s.downloadedCards, card, availableKeys),
                                    activeModelKey = if (card.language == s.selectedLanguageCode && state.chosen?.option?.quality == card.quality) {
                                        ownedCards.firstOrNull { it.id != card.id && it.modelKey != card.modelKey }?.modelKey.orEmpty()
                                    } else {
                                        s.activeModelKey
                                    }
                                )
                            }
                        } else {
                            onDeleteModel(pending)
                        }
                        modelPendingDelete = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.lt_delete_confirm),
                        color = c.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }
}

private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun openStorageSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** The language box: own name (24 sp semibold) + English name (13 sp muted, only when different) + caret. */
@Composable
private fun LanguageBox(ownName: String, englishName: String?, onClick: () -> Unit) {
    val c = languageTabColors()
    val shape = RoundedCornerShape(12.dp)
    val cd = stringResource(R.string.lt_language_box_cd, englishName?.let { "$ownName, $it" } ?: ownName)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(shape)
            .background(c.surface)
            .border(0.8.dp, c.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = cd }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = buildAnnotatedString {
                append(ownName)
                if (englishName != null) {
                    withStyle(SpanStyle(color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.Normal)) {
                        append("  ")
                        append(englishName)
                    }
                }
            },
            color = c.text,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.SemiBold,
            style = EqhoTextStyles.Paragraph,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        PhIcon(glyph = PhosphorGlyph.CARET_DOWN, tint = c.muted, size = 20.dp)
    }
}

private const val TWO_COLUMNS_MIN_WIDTH_DP = 340
private const val TWO_COLUMNS_MAX_FONT_SCALE = 1.15f

@Composable
private fun DownloadedRow(
    label: String,
    /** Only for a row without the (i) button; the others show the size in their details. */
    sizeMb: Int? = null,
    quality: DictationQuality? = null,
    model: MobileModelInfo? = null,
    sharedLanguageNames: List<String> = emptyList(),
    onShowSharedLanguages: (() -> Unit)? = null,
    detailsOpen: Boolean = false,
    onToggleDetails: (() -> Unit)? = null,
    onRemove: () -> Unit
) {
    val c = languageTabColors()
    Column(modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                QualityTitle(label, quality, c.text)
                if (sizeMb != null) {
                    Text(
                        text = stringResource(R.string.lt_size_mb, sizeMb),
                        color = c.muted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
            if (onToggleDetails != null) {
                ModelInfoButton(
                    isOpen = detailsOpen,
                    contentDescription = stringResource(R.string.lt_downloaded_details_cd, label),
                    onClick = onToggleDetails
                )
            }
            val removeCd = stringResource(R.string.lt_downloaded_remove_cd, label)
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = removeCd }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.lt_downloaded_remove),
                    color = c.muted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        if (detailsOpen && model != null) {
            ModelDetailsPanel(model = model)
            if (sharedLanguageNames.isNotEmpty()) {
                val sharedCount = sharedLanguageNames.size
                val sharedLabel = "Also used by $sharedCount other ${if (sharedCount == 1) "language" else "languages"}"
                Row(
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .then(
                            if (onShowSharedLanguages != null) {
                                Modifier.clickable(role = Role.Button, onClick = onShowSharedLanguages)
                            } else {
                                Modifier
                            }
                        )
                        .semantics {
                            contentDescription = "$sharedLabel. Tap to see all languages sharing this download."
                        }
                        .padding(end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = sharedLabel,
                        color = c.muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    PhIcon(
                        glyph = PhosphorGlyph.CARET_RIGHT,
                        tint = c.muted,
                        size = 12.dp,
                        modifier = Modifier.clearAndSetSemantics {}
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

/**
 * The language sheet. Deliberately simple (nothing else is designed): a search field, then one
 * row per supported language with its own name and English name. The current language shows
 * the blue check-circle; a language this phone cannot run is dimmed and says `Needs N GB RAM`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageSheet(
    rows: List<LanguageRow>,
    currentCode: String,
    favoriteLanguageCodes: Set<String>,
    onSelect: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = languageTabColors()
    var query by remember { mutableStateOf("") }
    val normalizedFavorites = remember(favoriteLanguageCodes) {
        favoriteLanguageCodes.mapTo(HashSet()) { it.trim().lowercase(java.util.Locale.ROOT) }
    }
    val shown = remember(rows, query, favoriteLanguageCodes) {
        sortWithFavoritesFirst(filterLanguageRows(rows, query), favoriteLanguageCodes) { it.code }
    }
    val pinnedCount = remember(shown, normalizedFavorites) {
        shown.count { it.code.trim().lowercase(java.util.Locale.ROOT) in normalizedFavorites }
    }
    val hasDividerAfterPinned = pinnedCount in 1 until shown.size
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface,
        contentColor = c.text,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            LanguageSearchField(query = query, onQueryChange = { query = it })
            Spacer(modifier = Modifier.height(6.dp))
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                itemsIndexed(shown, key = { _, row -> row.code }) { index, row ->
                    val isFavorite = row.code.trim().lowercase(java.util.Locale.ROOT) in normalizedFavorites
                    LanguageSheetRow(
                        row = row,
                        isCurrent = row.code.equals(currentCode, ignoreCase = true),
                        isFavorite = isFavorite,
                        onSelect = { onSelect(row.code) },
                        onToggleFavorite = { onToggleFavorite(row.code) }
                    )
                    if (hasDividerAfterPinned && index == pinnedCount - 1) {
                        HorizontalDivider(
                            thickness = 0.8.dp,
                            color = c.hairline,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.navigationBarsPadding().height(8.dp))
        }
    }
}

@Composable
private fun LanguageSearchField(query: String, onQueryChange: (String) -> Unit) {
    val c = languageTabColors()
    val shape = RoundedCornerShape(12.dp)
    val hint = stringResource(R.string.lt_language_search_hint)
    val clearCd = stringResource(R.string.lt_language_search_clear)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(c.page)
            .border(0.8.dp, c.hairline, shape)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EqhoSearchIcon(tint = c.muted, size = 16.dp)
        Spacer(modifier = Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(text = hint, color = c.muted, fontSize = 16.sp)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = EqhoTextStyles.Base.copy(color = c.text, fontSize = 16.sp),
                cursorBrush = SolidColor(c.blue),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = hint }
            )
        }
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onQueryChange("") }
                    .semantics { contentDescription = clearCd },
                contentAlignment = Alignment.Center
            ) {
                PhIcon(glyph = PhosphorGlyph.X, tint = c.muted, size = 16.dp)
            }
        }
    }
}

@Composable
private fun LanguageSheetRow(
    row: LanguageRow,
    isCurrent: Boolean,
    isFavorite: Boolean,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    val c = languageTabColors()
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    val nameColor = if (row.canRun) c.text else c.dim
    val cd = when {
        !row.canRun -> stringResource(
            R.string.lt_language_row_needs_ram_cd,
            row.englishName?.let { "${row.ownName}, $it" } ?: row.ownName,
            row.ramNeedGb
        )
        isCurrent -> stringResource(
            R.string.lt_language_row_current_cd,
            row.englishName?.let { "${row.ownName}, $it" } ?: row.ownName
        )
        else -> row.englishName?.let { "${row.ownName}, $it" } ?: row.ownName
    }
    val starCd = if (isFavorite) "Unpin ${row.ownName}" else "Pin ${row.ownName} to top"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = row.canRun, role = Role.Button, onClick = onSelect)
            .semantics { contentDescription = cd }
            .padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = buildAnnotatedString {
                    append(row.ownName)
                    if (row.englishName != null) {
                        withStyle(
                            SpanStyle(
                                color = if (row.canRun) c.muted else c.dim,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Normal
                            )
                        ) {
                            append("  ")
                            append(row.englishName)
                        }
                    }
                },
                color = nameColor,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                style = EqhoTextStyles.Paragraph
            )
            if (!row.canRun) {
                Text(
                    text = stringResource(R.string.lt_needs_ram, row.ramNeedGb),
                    color = c.dim,
                    fontSize = 13.sp
                )
            }
        }
        if (isCurrent) {
            PhIcon(glyph = PhosphorGlyph.CHECK_CIRCLE, tint = c.blue, size = 20.dp)
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .clickable(role = Role.Button) {
                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                    onToggleFavorite()
                }
                .semantics { contentDescription = starCd },
            contentAlignment = Alignment.Center
        ) {
            EqhoStarIcon(
                tint = if (isFavorite) colors.accentLine else colors.textSubtle,
                size = 18.dp
            )
        }
    }
}

@Composable
private fun ScriptSelector(
    settings: EqhoSettings,
    onUpdateSettings: ((EqhoSettings) -> EqhoSettings) -> Unit
) {
    val language = xyz.damt.eqho.script.scriptKey(settings.selectedLanguageCode)
    val choices = xyz.damt.eqho.script.scriptOptions(language)
    if (choices.isEmpty()) return
    val current = xyz.damt.eqho.script.resolveScript(language, settings.scriptChoices)
    val colors = languageTabColors()
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    LanguageTabLabel(text = stringResource(R.string.lt_label_script))
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .border(0.8.dp, colors.hairline, RoundedCornerShape(12.dp))
            .background(colors.surface).padding(3.dp).selectableGroup()
    ) {
        @Composable
        fun segment(option: xyz.damt.eqho.script.ScriptOption, modifier: Modifier) {
            val selected = option.id == current
            Box(
                modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (selected) colors.selected else colors.surface)
                    .then(if (selected) Modifier.border(1.dp, colors.dim, RoundedCornerShape(8.dp)) else Modifier)
                    .selectable(selected, role = Role.Button) {
                        onUpdateSettings { it.copy(scriptChoices = it.scriptChoices + (language to option.id)) }
                    }.padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(option.label, color = if (selected) colors.text else colors.muted,
                    fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        if (maxWidth < 100.dp * choices.size.toFloat() * scale) {
            Column { choices.forEach { segment(it, Modifier.fillMaxWidth()) } }
        } else {
            Row(Modifier.fillMaxWidth()) { choices.forEach { segment(it, Modifier.weight(1f)) } }
        }
    }
}
