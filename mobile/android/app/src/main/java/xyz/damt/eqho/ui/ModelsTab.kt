package xyz.damt.eqho.ui

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.net.toUri
import java.util.Locale
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.theme.LocalEqhoColors

/**
 * Models tab (android redesign spec section 4): no page title; two groups
 * ("English optimized", "Multilingual · 21 verified"), each a single card of
 * model rows. A row shows the title (with the `EN` chip and the recommended
 * seal), the description under it and the size line — carrying the language
 * count — at the bottom; the action sits at the right, nearest the thumb.
 */
@Composable
fun ModelsTab(
    settings: EqhoSettings,
    deviceRamMb: Long,
    languages: List<LanguageInfo> = emptyList(),
    models: List<MobileModelInfo>,
    recommendedModelKey: String,
    downloadStates: Map<String, ModelDownloadProgress>,
    offlineStorageBytes: Long,
    onSelectActiveModel: (String) -> Unit,
    onDownloadModel: (MobileModelInfo) -> Unit,
    onCancelDownload: (MobileModelInfo) -> Unit,
    onDeleteModel: (MobileModelInfo) -> Unit
) {
    val colors = LocalEqhoColors.current
    var modelPendingDelete by remember { mutableStateOf<MobileModelInfo?>(null) }
    var modelPreviewLanguages by remember { mutableStateOf<MobileModelInfo?>(null) }

    // English-only models show only when the language is English; Parakeet v3 only
    // for its 13 European languages. Installed and active models are ALWAYS listed,
    // whatever the language, so an upgrade never orphans them.
    val effectiveActiveKey = settings.activeModelKey.ifBlank { recommendedModelKey }
    val visibleModels = remember(models, settings.selectedLanguageCode, downloadStates, effectiveActiveKey) {
        models.filter {
            isModelListedInUi(
                model = it,
                languageCode = settings.selectedLanguageCode,
                installed = downloadStates[it.key]?.status == ModelDownloadStatus.INSTALLED,
                isActive = it.key == effectiveActiveKey
            )
        }
    }
    val englishModels = remember(visibleModels) { visibleModels.filter { it.englishOnly } }
    val multilingualModels = remember(visibleModels) {
        visibleModels.filter { !it.englishOnly }
    }
    val recommendedForLang = remember(settings.selectedLanguageCode, deviceRamMb) {
        recommendedModelKeyForLanguage(settings.selectedLanguageCode, deviceRamMb)
    }
    val selectedLanguage = remember(languages, settings.selectedLanguageCode) {
        languages.firstOrNull { it.code.equals(settings.selectedLanguageCode, ignoreCase = true) }
    }

    @Composable
    fun ModelGroup(label: String, groupModels: List<MobileModelInfo>) {
        EqhoSectionLabel(text = label, modifier = Modifier.padding(top = 4.dp, bottom = 0.dp))
        val shape = RoundedCornerShape(12.dp)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(0.8.dp, colors.borderSubtle, shape),
            shape = shape,
            color = colors.surface
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                groupModels.forEachIndexed { index, model ->
                    if (index > 0) {
                        HorizontalDivider(thickness = 0.8.dp, color = colors.borderSubtle)
                    }
                    val isModelActive = effectiveActiveKey == model.key
                    ModelRow(
                        model = model,
                        deviceRamMb = deviceRamMb,
                        isActive = isModelActive,
                        isRecommended = model.key == recommendedForLang,
                        inlineWarning = if (isModelActive) {
                            evaluateModelLanguageSuitability(selectedLanguage, model)
                        } else {
                            null
                        },
                        progress = downloadStates[model.key]
                            ?: ModelDownloadProgress(model.key, ModelDownloadStatus.NOT_INSTALLED),
                        onUseModel = { onSelectActiveModel(model.key) },
                        onDownload = { onDownloadModel(model) },
                        onCancel = { onCancelDownload(model) },
                        onRequestDelete = { modelPendingDelete = model },
                        onInspectLanguages = { modelPreviewLanguages = model }
                    )
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (englishModels.isNotEmpty()) {
            ModelGroup(label = "English optimized", groupModels = englishModels)
        }
        if (multilingualModels.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            ModelGroup(label = "Multilingual · 21 verified", groupModels = multilingualModels)
        }

        Text(
            text = "Models use ${formatBytesMb(offlineStorageBytes)} of your storage.",
            color = colors.textMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp, top = 2.dp)
        )

        // Scroll clearance so the footer clears the floating bottom nav pill
        Spacer(modifier = Modifier.navigationBarsPadding().height(92.dp))
    }

    val previewLangModel = modelPreviewLanguages
    if (previewLangModel != null) {
        ModelSupportedLanguagesDialog(
            model = previewLangModel,
            languages = supportedLanguagesForModel(previewLangModel.key, languages),
            onDismiss = { modelPreviewLanguages = null }
        )
    }

    val pending = modelPendingDelete
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { modelPendingDelete = null },
            containerColor = colors.surface,
            tonalElevation = 0.dp,
            shape = RoundedCornerShape(12.dp),
            title = {
                Text(
                    text = "Delete ${pending.name}?",
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Frees ${pending.sizeMb} MB on this device.",
                    color = colors.textMuted,
                    fontSize = 13.sp
                )
            },
            dismissButton = {
                TextButton(onClick = { modelPendingDelete = null }) {
                    Text("Cancel", color = colors.textMuted, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteModel(pending)
                        modelPendingDelete = null
                    }
                ) {
                    Text(
                        text = "Delete",
                        color = colors.error,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }
}

/** Plain-language one-line description shown directly under a model title. */
internal fun modelRowDescription(modelKey: String): String {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    SherpaOnnxCatalog.specForKey(key)?.let { return it.description }
    return when (key) {
        "small.en-q5" -> "Fast, great everyday accuracy"
        "base.en-q5" -> "Fastest, lightest on older phones"
        "small-q5" -> "Balanced for most languages"
        "large-v3-turbo-q5" -> "Best accuracy, needs a newer phone"
        else -> modelShortPerformanceCopy(key)
    }
}

/** Title-line chip: `EN` for English-only models; language counts live on the size line. */
internal fun modelRowTag(modelKey: String): String = when (modelKey.trim().lowercase(Locale.ROOT)) {
    "small.en-q5", "base.en-q5" -> "EN"
    "small-q5" -> "11 languages"
    "large-v3-turbo-q5" -> "21 languages"
    else -> modelCompactLanguageLabel(modelKey)
}

/** Body of the "Recommended for your phone" bubble. */
internal fun recommendedBubbleBody(modelKey: String): String = when (modelKey.trim().lowercase(Locale.ROOT)) {
    "base.en-q5" -> "Fastest and lightest, and it fits this phone\u2019s memory."
    "large-v3-turbo-q5" -> "Best accuracy for your language, and it fits this phone\u2019s memory."
    else -> "Fast, great everyday accuracy, and it fits this phone\u2019s memory."
}

/** Install state of the size line (`Installed, active`, `Download failed`); null when none. */
internal fun modelRowInstallStateSuffix(installed: Boolean, active: Boolean, failed: Boolean): String? = when {
    installed && active -> "Installed, active"
    installed -> "Installed"
    failed -> "Download failed"
    else -> null
}

/** Bottom line of a model row: size, plus the install state when installed. */
internal fun modelRowSizeLine(sizeMb: Long, installed: Boolean, active: Boolean, failed: Boolean): String {
    val state = modelRowInstallStateSuffix(installed, active, failed)
    return if (state == null) "$sizeMb MB" else "$sizeMb MB · $state"
}

/**
 * Language count shown on the size line, written in full (`11 languages`,
 * `13 languages`); null for English-only models, which keep the `EN` chip
 * beside the name instead.
 */
internal fun modelRowLanguageCount(modelKey: String): String? {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    return when {
        key == SherpaOnnxCatalog.PARAKEET_TDT_V3 -> "13 languages"
        SherpaOnnxCatalog.isSherpaModelKey(key) -> null
        else -> when (key) {
            "small-q5" -> "11 languages"
            "large-v3-turbo-q5" -> "21 languages"
            "small.en-q5", "base.en-q5" -> null
            else -> "Multilingual"
        }
    }
}

@Composable
private fun ModelTextLink(
    text: String,
    onClick: () -> Unit,
    color: androidx.compose.ui.graphics.Color
) {
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button) {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onClick()
            }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/**
 * Size line of a model row with the language count in it, e.g.
 * "547 MB · 21 languages · Installed, active". Wraps between segments at
 * narrow widths or large fonts; segments never break internally, so the
 * last line is never a single orphan word.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelSizeLine(
    sizeMb: Long,
    languageCount: String,
    installState: String?,
    failed: Boolean,
    onInspectLanguages: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val color = if (failed) colors.error else colors.textSubtle
    FlowRow {
        Text(
            text = "$sizeMb MB",
            color = color,
            fontSize = 11.5.sp,
            maxLines = 1,
            softWrap = false
        )
        ModelLanguageCountText(
            text = "· $languageCount",
            a11yLabel = languageCount,
            color = color,
            onClick = onInspectLanguages
        )
        if (installState != null) {
            Text(
                text = "· $installState",
                color = color,
                fontSize = 11.5.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * Tappable language-count text on the size line; it opens the
 * supported-languages dialog. The touch area is a full 48 dp tall centered on
 * the text and extends past the layout bounds, so the compact row height
 * never grows to fit it.
 */
@Composable
private fun ModelLanguageCountText(
    text: String,
    a11yLabel: String,
    color: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Layout(
        content = {
            // TalkBack reads the touch target below, not the bare label.
            Text(
                text = text,
                color = color,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.clearAndSetSemantics { }
            )
            Box(
                modifier = Modifier
                    .clickable(role = Role.Button, onClickLabel = "Show supported languages") {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onClick()
                    }
                    .semantics { contentDescription = a11yLabel }
            )
        }
    ) { measurables, constraints ->
        val label = measurables[0].measure(constraints)
        val touchTarget = 48.dp.roundToPx()
        val touchArea = measurables[1].measure(
            Constraints(
                minWidth = label.width,
                maxWidth = label.width,
                minHeight = touchTarget,
                maxHeight = touchTarget
            )
        )
        layout(label.width, label.height) {
            touchArea.placeRelative(0, (label.height - touchTarget) / 2)
        }
    }
}

/**
 * Quiet (i) button that toggles the technical details panel; accentLine while open.
 */
@Composable
private fun ModelInfoButton(isOpen: Boolean, onClick: () -> Unit) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClickLabel = "Show model details") {
                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                onClick()
            }
            .semantics { contentDescription = "Model details" },
        contentAlignment = Alignment.Center
    ) {
        EqhoInfoDotIcon(tint = if (isOpen) colors.accentLine else colors.textMuted)
    }
}

@Composable
private fun ModelRow(
    model: MobileModelInfo,
    deviceRamMb: Long,
    isActive: Boolean,
    isRecommended: Boolean,
    inlineWarning: ModelLanguageWarning?,
    progress: ModelDownloadProgress,
    onUseModel: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRequestDelete: () -> Unit,
    onInspectLanguages: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var showModelDetails by remember(model.key) { mutableStateOf(false) }
    var showRecommendedBubble by remember(model.key) { mutableStateOf(false) }
    val isInstalled = progress.status == ModelDownloadStatus.INSTALLED
    val isQueued = progress.status == ModelDownloadStatus.QUEUED
    val isDownloading = progress.status == ModelDownloadStatus.DOWNLOADING || isQueued
    val isFailed = progress.status == ModelDownloadStatus.FAILED

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isActive) {
                        // Faint accent outline marking the model in use: 1 dp stroke,
                        // 45% alpha, inset 3 dp so it clears the card border and dividers.
                        // drawBehind consumes no layout, so inactive rows are unchanged.
                        Modifier
                            .drawBehind {
                                val insetPx = 3.dp.toPx()
                                drawRoundRect(
                                    color = colors.accentLine.copy(alpha = 0.45f),
                                    topLeft = Offset(insetPx, insetPx),
                                    size = Size(size.width - insetPx * 2, size.height - insetPx * 2),
                                    cornerRadius = CornerRadius(10.dp.toPx()),
                                    style = Stroke(width = 1.dp.toPx())
                                )
                            }
                            .semantics { selected = true }
                    } else {
                        Modifier
                    }
                )
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // Title row: name (tap shows the technical details), tag, recommended seal.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val titleInteraction = remember { MutableInteractionSource() }
                    Text(
                        text = model.name,
                        color = colors.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        // Wraps to a second line at large font sizes instead of
                        // truncating; never ellipsizes at the default size.
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clickable(
                                interactionSource = titleInteraction,
                                indication = null,
                                onClickLabel = "Show model details"
                            ) {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                showModelDetails = !showModelDetails
                            }
                    )
                    // Only the `EN` chip stays beside the name; the language
                    // count moved to the size line so long names never truncate.
                    if (model.englishOnly) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceTertiary)
                                .border(0.6.dp, colors.borderSubtle, RoundedCornerShape(5.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = modelRowTag(model.key),
                                color = colors.textMuted,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    if (isRecommended) {
                        Box(
                            modifier = Modifier
                                .size(width = 30.dp, height = 26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(role = Role.Button) {
                                    EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                    showRecommendedBubble = true
                                }
                                .semantics { contentDescription = "Recommended for your phone" },
                            contentAlignment = Alignment.Center
                        ) {
                            EqhoSealCheckIcon(tint = colors.accentLine, size = 16.dp)
                            if (showRecommendedBubble) {
                                RecommendedBubble(
                                    body = recommendedBubbleBody(model.key),
                                    onDismiss = { showRecommendedBubble = false }
                                )
                            }
                        }
                    }
                }

                Text(
                    text = modelRowDescription(model.key),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    style = TextStyle(lineBreak = LineBreak.Paragraph)
                )

                if (isDownloading) {
                    val nominalBytes = model.sizeMb * 1024L * 1024L
                    val totalBytes = if (progress.totalBytes > 0L) progress.totalBytes else nominalBytes
                    val fraction = if (isQueued) 0.02f else progress.progressPercent / 100f
                    ModelThinProgress(
                        fraction = fraction,
                        modifier = Modifier.padding(top = 5.dp, bottom = 3.dp)
                    )
                    Text(
                        text = if (isQueued) {
                            "Queued…"
                        } else {
                            "${progress.progressPercent}% of ${formatBytesMb(totalBytes)}"
                        },
                        color = colors.textSubtle,
                        fontSize = 11.5.sp
                    )
                } else {
                    val languageCount = modelRowLanguageCount(model.key)
                    if (languageCount == null) {
                        Text(
                            text = modelRowSizeLine(model.sizeMb, isInstalled, isActive, isFailed),
                            color = if (isFailed) colors.error else colors.textSubtle,
                            fontSize = 11.5.sp,
                            maxLines = 1
                        )
                    } else {
                        ModelSizeLine(
                            sizeMb = model.sizeMb,
                            languageCount = languageCount,
                            installState = modelRowInstallStateSuffix(isInstalled, isActive, isFailed),
                            failed = isFailed,
                            onInspectLanguages = onInspectLanguages
                        )
                    }
                }

                if (inlineWarning != null) {
                    Text(
                        text = inlineWarning.body,
                        color = colors.error,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        style = TextStyle(lineBreak = LineBreak.Paragraph),
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                if (deviceRamMb < model.ramRequirementMb) {
                    Text(
                        text = "Needs ${model.ramRequirementMb / 1024} GB RAM",
                        color = colors.textMuted,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            // Actions at the right, nearest the thumb; the (i) button toggles the details.
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    isDownloading -> ModelTextLink(text = "Cancel", onClick = onCancel, color = colors.textMuted)
                    isInstalled && isActive -> ModelTextLink(text = "Remove", onClick = onRequestDelete, color = colors.textMuted)
                    isInstalled -> Row(verticalAlignment = Alignment.CenterVertically) {
                        ModelTextLink(text = "Remove", onClick = onRequestDelete, color = colors.textMuted)
                        Spacer(modifier = Modifier.width(2.dp))
                        EqhoSecondaryButton(text = "Use", onClick = onUseModel, compact = true)
                    }
                    isFailed -> EqhoSecondaryButton(text = "Try again", onClick = onDownload, compact = true)
                    else -> EqhoSecondaryButton(text = "Download", onClick = onDownload, compact = true)
                }
                ModelInfoButton(
                    isOpen = showModelDetails,
                    onClick = { showModelDetails = !showModelDetails }
                )
            }
        }

        // Expandable technical details (tap the name or the (i) button): weights, file, Hugging Face link.
        AnimatedVisibility(visible = showModelDetails) {
            val techMeta = technicalModelDetails(model)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceTertiary)
                    .border(0.6.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "MODEL DETAILS",
                    color = colors.textSubtle,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp
                )
                ModelDetailRow(label = "Model", value = techMeta.realModelName)
                ModelDetailRow(label = "Format", value = techMeta.formatAndEngine)
                ModelDetailRow(
                    label = "File",
                    value = techMeta.filesLabel ?: "${model.ggmlFilename} (${model.sizeMb} MB)"
                )
                techMeta.licence?.let { ModelDetailRow(label = "Licence", value = it) }
                Spacer(modifier = Modifier.height(2.dp))
                HorizontalDivider(thickness = 0.6.dp, color = colors.borderSubtle)
                Text(
                    text = "View on Hugging Face ↗",
                    color = colors.accentLine,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clickable {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, techMeta.huggingFaceBrowseUrl.toUri())
                                )
                            }
                        }
                        .padding(vertical = 10.dp)
                )
            }
        }
    }
}

/** Thin 3 dp download bar filled with the accentFill to accentLine gradient. */
@Composable
private fun ModelThinProgress(fraction: Float, modifier: Modifier = Modifier) {
    val colors = LocalEqhoColors.current
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(colors.borderSubtle)
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .height(3.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Brush.horizontalGradient(listOf(colors.accentFill, colors.accentLine)))
            )
        }
    }
}

/** Small bubble under the seal icon; a tap outside dismisses it. */
@Composable
private fun RecommendedBubble(body: String, onDismiss: () -> Unit) {
    val colors = LocalEqhoColors.current
    val offsetY = with(LocalDensity.current) { 28.dp.roundToPx() }
    val offsetX = with(LocalDensity.current) { (-8).dp.roundToPx() }
    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(offsetX, offsetY),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        Surface(
            modifier = Modifier
                .width(236.dp)
                .border(0.8.dp, colors.border, RoundedCornerShape(10.dp)),
            shape = RoundedCornerShape(10.dp),
            color = colors.surfaceTertiary,
            shadowElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "Recommended for your phone",
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = body,
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    style = TextStyle(lineBreak = LineBreak.Paragraph)
                )
            }
        }
    }
}

private data class TechnicalModelDetails(
    val realModelName: String,
    val formatAndEngine: String,
    val huggingFaceBrowseUrl: String,
    val licence: String? = null,
    val filesLabel: String? = null
)

private fun technicalModelDetails(model: MobileModelInfo): TechnicalModelDetails {
    val key = model.key.trim().lowercase(Locale.ROOT)
    // sherpa-onnx models (Parakeet / Moonshine)
    when (key) {
        SherpaOnnxCatalog.PARAKEET_110M_EN -> return TechnicalModelDetails(
            realModelName = "NVIDIA Parakeet TDT 110M (INT8 ONNX)",
            formatAndEngine = "ONNX int8 · sherpa-onnx (offline)",
            huggingFaceBrowseUrl = "https://huggingface.co/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8",
            licence = "NVIDIA Parakeet TDT model: CC-BY-4.0 (attribution required) · sherpa-onnx: Apache-2.0 · ONNX Runtime: MIT",
            filesLabel = "models/onnx/${model.key}/ · ${model.onnxFiles.size} files (${model.sizeMb} MB)"
        )
        SherpaOnnxCatalog.MOONSHINE_BASE_EN -> return TechnicalModelDetails(
            realModelName = "Useful Sensors Moonshine Base EN",
            formatAndEngine = "ONNX quantized (.ort) · sherpa-onnx (offline)",
            huggingFaceBrowseUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-en-quantized-2026-02-27",
            licence = "Moonshine model: MIT · sherpa-onnx: Apache-2.0 · ONNX Runtime: MIT",
            filesLabel = "models/onnx/${model.key}/ · ${model.onnxFiles.size} files (${model.sizeMb} MB)"
        )
        SherpaOnnxCatalog.PARAKEET_TDT_V2 -> return TechnicalModelDetails(
            realModelName = "NVIDIA Parakeet TDT 0.6B v2 (INT8 ONNX)",
            formatAndEngine = "ONNX int8 · sherpa-onnx (offline)",
            huggingFaceBrowseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8",
            licence = "NVIDIA Parakeet TDT model: CC-BY-4.0 (attribution required) · sherpa-onnx: Apache-2.0 · ONNX Runtime: MIT",
            filesLabel = "models/onnx/${model.key}/ · ${model.onnxFiles.size} files (${model.sizeMb} MB)"
        )
        SherpaOnnxCatalog.PARAKEET_TDT_V3 -> return TechnicalModelDetails(
            realModelName = "NVIDIA Parakeet TDT 0.6B v3 (INT8 ONNX)",
            formatAndEngine = "ONNX int8 · sherpa-onnx (offline)",
            huggingFaceBrowseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            licence = "NVIDIA Parakeet TDT model: CC-BY-4.0 (attribution required) · sherpa-onnx: Apache-2.0 · ONNX Runtime: MIT",
            filesLabel = "models/onnx/${model.key}/ · ${model.onnxFiles.size} files (${model.sizeMb} MB)"
        )
    }

    val browseUrl = "https://huggingface.co/ggerganov/whisper.cpp/blob/main/${model.ggmlFilename}"
    return when (model.key) {
        "small.en-q5" -> TechnicalModelDetails(
            realModelName = "OpenAI Whisper small.en (Q5)",
            formatAndEngine = "GGML Q5 quantized · whisper.cpp (offline)",
            huggingFaceBrowseUrl = browseUrl,
            licence = "MIT"
        )

        "base.en-q5" -> TechnicalModelDetails(
            realModelName = "OpenAI Whisper base.en (Q5)",
            formatAndEngine = "GGML Q5 quantized · whisper.cpp (offline)",
            huggingFaceBrowseUrl = browseUrl,
            licence = "MIT"
        )

        "small-q5" -> TechnicalModelDetails(
            realModelName = "OpenAI Whisper small (Q5)",
            formatAndEngine = "GGML Q5 quantized · whisper.cpp (offline)",
            huggingFaceBrowseUrl = browseUrl,
            licence = "MIT"
        )

        "large-v3-turbo-q5" -> TechnicalModelDetails(
            realModelName = "OpenAI Whisper large-v3-turbo (Q5)",
            formatAndEngine = "GGML Q5 quantized · whisper.cpp (offline)",
            huggingFaceBrowseUrl = browseUrl,
            licence = "MIT"
        )

        else -> TechnicalModelDetails(
            realModelName = model.name,
            formatAndEngine = "GGML · whisper.cpp (offline)",
            huggingFaceBrowseUrl = browseUrl
        )
    }
}

@Composable
private fun ModelDetailRow(
    label: String,
    value: String
) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            color = colors.textSubtle,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.size(width = 48.dp, height = 16.dp)
        )
        Text(
            text = value,
            color = colors.text,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            modifier = Modifier.weight(1f)
        )
    }
}
