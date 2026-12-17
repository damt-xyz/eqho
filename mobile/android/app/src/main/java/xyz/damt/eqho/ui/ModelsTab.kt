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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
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
 * Models tab (approved models-screen design, 2026-12-17): the model in use sits
 * in its own outlined card at the top — check-circle + IN USE header, name, meter
 * bars — and never repeats in the groups below. Group rows show the name (never
 * cut), the description, a quiet left meta line ("Installed" or the language
 * count) and the action pinned bottom-right. Sizes live ONLY inside the (i)
 * details, together with the real model name and the "More details" link.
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
    // The model in use gets its own card; when it is not installed (or nothing is
    // installed at all) there is no In-use card and the model stays a normal row.
    val inUseModel = visibleModels.firstOrNull {
        it.key == effectiveActiveKey && downloadStates[it.key]?.status == ModelDownloadStatus.INSTALLED
    }
    val inUseKey = inUseModel?.key
    val englishModels = remember(visibleModels, inUseKey) {
        visibleModels.filter { it.englishOnly && it.key != inUseKey }
    }
    val multilingualModels = remember(visibleModels, inUseKey) {
        visibleModels.filter { !it.englishOnly && it.key != inUseKey }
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
                    ModelRow(
                        model = model,
                        deviceRamMb = deviceRamMb,
                        isRecommended = model.key == recommendedForLang,
                        isActive = model.key == effectiveActiveKey,
                        inlineWarning = if (model.key == effectiveActiveKey) {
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
        if (inUseModel != null) {
            ModelInUseCard(
                model = inUseModel,
                deviceRamMb = deviceRamMb,
                inlineWarning = evaluateModelLanguageSuitability(selectedLanguage, inUseModel),
                onInspectLanguages = { modelPreviewLanguages = inUseModel },
                onRequestDelete = { modelPendingDelete = inUseModel }
            )
        }
        if (englishModels.isNotEmpty()) {
            ModelGroup(
                label = if (inUseModel?.englishOnly == true) "Other English models" else "English models",
                groupModels = englishModels
            )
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

/**
 * Speed / accuracy meter ratings (1..5) for the Models screen,
 * measured on a Snapdragon 865, 2026-12-17. Unknown keys return null and the
 * meter bars stay hidden.
 */
internal fun modelSpeedAccuracyRating(modelKey: String): Pair<Int, Int>? {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    return when (key) {
        SherpaOnnxCatalog.PARAKEET_110M_EN -> 5 to 4
        SherpaOnnxCatalog.MOONSHINE_BASE_EN -> 5 to 4
        SherpaOnnxCatalog.PARAKEET_TDT_V2 -> 4 to 5
        SherpaOnnxCatalog.PARAKEET_TDT_V3 -> 4 to 5
        "base.en-q5" -> 3 to 3
        "small.en-q5" -> 2 to 4
        "small-q5" -> 2 to 3
        "large-v3-turbo-q5" -> 1 to 5
        else -> null
    }
}

/** Word shown at the right end of the Speed meter. */
internal fun modelSpeedWord(rating: Int): String = when (rating) {
    5 -> "Very fast"
    4 -> "Fast"
    3 -> "Medium"
    2 -> "Slow"
    else -> "Very slow"
}

/** Word shown at the right end of the Accuracy meter. */
internal fun modelAccuracyWord(rating: Int): String = when (rating) {
    5 -> "Very high"
    4 -> "High"
    3 -> "Good"
    2 -> "Fair"
    else -> "Basic"
}

/** Quiet line under the meters: Parakeet v3 accuracy varies per language. */
internal fun modelAccuracyLanguageNote(modelKey: String): String? =
    if (modelKey.trim().lowercase(Locale.ROOT) == SherpaOnnxCatalog.PARAKEET_TDT_V3) {
        "Accuracy depends on the language."
    } else {
        null
    }

/**
 * Meta text of a row whose model is the active one but is not on the device
 * (downloading / failed / never downloaded): a quiet "In use" that keeps the
 * state info beside it.
 */
internal fun modelRowMetaText(isActiveRow: Boolean, stateText: String): String =
    if (isActiveRow) "In use · $stateText" else stateText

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

/**
 * Title-line chip beside the name: `EN` for English-only models. Multilingual
 * models carry no tag — their language count lives on the bottom meta line.
 */
internal fun modelRowTag(modelKey: String): String? {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    val spec = SherpaOnnxCatalog.specForKey(key)
    return when {
        spec != null -> if (spec.englishOnly) "EN" else null
        key == "small.en-q5" || key == "base.en-q5" || key.endsWith(".en") -> "EN"
        else -> null
    }
}

/**
 * Bottom meta line of a row (and of the In-use card): the language count,
 * written in full (`11 languages`); null for English-only models.
 */
internal fun modelRowLanguageCount(modelKey: String): String? {
    if (modelRowTag(modelKey) != null) return null
    val key = modelKey.trim().lowercase(Locale.ROOT)
    return when (key) {
        "small-q5" -> "11 languages"
        "large-v3-turbo-q5" -> "21 languages"
        SherpaOnnxCatalog.PARAKEET_TDT_V3 -> "13 languages"
        else -> "Multilingual"
    }
}

/** Body of the "Recommended for your phone" bubble. */
internal fun recommendedBubbleBody(modelKey: String): String = when (modelKey.trim().lowercase(Locale.ROOT)) {
    "base.en-q5" -> "Fastest and lightest, and it fits this phone\u2019s memory."
    "large-v3-turbo-q5" -> "Best accuracy for your language, and it fits this phone\u2019s memory."
    else -> "Fast, great everyday accuracy, and it fits this phone\u2019s memory."
}

/**
 * `Size` line of the (i) details panel, directly under the real model name;
 * the size is tucked inside the (i) panel, so the rows themselves stay compact.
 */
internal fun modelDetailSizeLabel(sizeMb: Long): String = "$sizeMb MB"

private data class ModelSource(
    val realModelName: String,
    val huggingFaceBrowseUrl: String
)

/** Real model name + Hugging Face link shown in the (i) details. */
private fun modelSource(model: MobileModelInfo): ModelSource {
    val key = model.key.trim().lowercase(Locale.ROOT)
    // sherpa-onnx models (Parakeet / Moonshine)
    when (key) {
        SherpaOnnxCatalog.PARAKEET_110M_EN -> return ModelSource(
            realModelName = "NVIDIA Parakeet TDT 110M",
            huggingFaceBrowseUrl = "https://huggingface.co/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8"
        )
        SherpaOnnxCatalog.MOONSHINE_BASE_EN -> return ModelSource(
            realModelName = "Useful Sensors Moonshine Base",
            huggingFaceBrowseUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-en-quantized-2026-02-27"
        )
        SherpaOnnxCatalog.PARAKEET_TDT_V2 -> return ModelSource(
            realModelName = "NVIDIA Parakeet TDT 0.6B v2",
            huggingFaceBrowseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8"
        )
        SherpaOnnxCatalog.PARAKEET_TDT_V3 -> return ModelSource(
            realModelName = "NVIDIA Parakeet TDT 0.6B v3",
            huggingFaceBrowseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8"
        )
    }

    val browseUrl = "https://huggingface.co/ggerganov/whisper.cpp/blob/main/${model.ggmlFilename}"
    return when (model.key) {
        "small.en-q5" -> ModelSource("OpenAI Whisper small.en (Q5)", browseUrl)
        "base.en-q5" -> ModelSource("OpenAI Whisper base.en (Q5)", browseUrl)
        "small-q5" -> ModelSource("OpenAI Whisper small (Q5)", browseUrl)
        "large-v3-turbo-q5" -> ModelSource("OpenAI Whisper large-v3-turbo (Q5)", browseUrl)
        else -> ModelSource(model.name, browseUrl)
    }
}

/** Small quiet chip beside a model name (`EN`); 10 sp semibold on surfaceTertiary. */
@Composable
private fun ModelTagChip(text: String) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(colors.surfaceTertiary)
            .border(0.6.dp, colors.borderSubtle, RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = colors.textMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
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
 * Tappable language-count text; it opens the supported-languages dialog. The
 * touch area is a full 48 dp tall centered on the text and extends past the
 * layout bounds, so the compact row height never grows to fit it.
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
 * "More details" link with the arrow-up-right glyph; the same 48 dp touch
 * target trick as the language count, so the quiet panel stays compact.
 */
@Composable
private fun ModelMoreDetailsLink(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Layout(
        content = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.clearAndSetSemantics { }
            ) {
                Text(
                    text = text,
                    color = color,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
                EqhoArrowUpRightIcon(tint = color, size = 13.dp)
            }
            Box(
                modifier = Modifier
                    .clickable(role = Role.Button, onClickLabel = "More details") {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onClick()
                    }
                    .semantics { contentDescription = "More details" }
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
 * Quiet (i) details shown inside the card/row: line 1 the real model name,
 * line 2 the size at the left and the "More details" Hugging Face link at the
 * right. No divider, no licence/format/file rows — licences stay in Settings
 * > Open-source licences.
 */
@Composable
private fun ModelDetailsPanel(model: MobileModelInfo, modifier: Modifier = Modifier) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val source = modelSource(model)
    // Slightly muted accent: accentLine blended 78/22 toward textMuted.
    val linkColor = lerp(colors.accentLine, colors.textMuted, 0.22f)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = source.realModelName,
            color = colors.textMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            style = TextStyle(lineBreak = LineBreak.Paragraph)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = modelDetailSizeLabel(model.sizeMb),
                color = colors.textSubtle,
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f)
            )
            ModelMoreDetailsLink(
                text = "More details",
                color = linkColor,
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, source.huggingFaceBrowseUrl.toUri())
                        )
                    }
                }
            )
        }
    }
}

/**
 * One filled/empty meter segment; sized entirely by [ModelMeters]' layout, so
 * every segment across both rows ends up the same width.
 */
@Composable
private fun ModelMeterSegment(step: Int, rating: Int) {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .height(5.dp)
            .clip(RoundedCornerShape(2.5.dp))
            .background(
                if (step < rating) {
                    lerp(colors.accentFill, colors.accentLine, step / 4f)
                } else {
                    colors.surfaceTertiary
                }
            )
    )
}

/**
 * The Speed / Accuracy meter block. Both rows share ONE label column (never
 * under 70 dp, never wrapped — "Accuracy" may grow past 70 dp at large fonts)
 * and ONE word column, so the five segments align across the two rows. Each
 * filled segment takes ONE step of the accentFill -> accentLine gradient
 * (never a full gradient inside a single segment); empty segments stay
 * surfaceTertiary.
 */
@Composable
private fun ModelMeters(speedRating: Int, accuracyRating: Int, modifier: Modifier = Modifier) {
    Layout(
        modifier = modifier,
        content = {
            Text(
                text = "Speed",
                color = LocalEqhoColors.current.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false
            )
            repeat(5) { step -> ModelMeterSegment(step, speedRating) }
            Text(
                text = modelSpeedWord(speedRating),
                color = LocalEqhoColors.current.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = "Accuracy",
                color = LocalEqhoColors.current.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false
            )
            repeat(5) { step -> ModelMeterSegment(step, accuracyRating) }
            Text(
                text = modelAccuracyWord(accuracyRating),
                color = LocalEqhoColors.current.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    ) { measurables, constraints ->
        // Measurable order: [label, 5 segments, word] per row, Speed first.
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val speedLabel = measurables[0].measure(loose)
        val speedWord = measurables[6].measure(loose)
        val accuracyLabel = measurables[7].measure(loose)
        val accuracyWord = measurables[13].measure(loose)

        val labelColumn = maxOf(70.dp.roundToPx(), speedLabel.width, accuracyLabel.width)
        val wordColumn = maxOf(speedWord.width, accuracyWord.width)
        val columnGap = 10.dp.roundToPx()
        val segmentGap = 3.dp.roundToPx()
        val segmentHeight = 5.dp.roundToPx()
        val rowGap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val barArea = (width - labelColumn - wordColumn - 2 * columnGap).coerceAtLeast(0)
        val segmentWidth = ((barArea - 4 * segmentGap) / 5).coerceAtLeast(0)
        val segmentConstraints = Constraints.fixed(segmentWidth, segmentHeight)
        val speedSegments = (1..5).map { measurables[it].measure(segmentConstraints) }
        val accuracySegments = (8..12).map { measurables[it].measure(segmentConstraints) }

        val speedRowHeight = maxOf(speedLabel.height, speedWord.height, segmentHeight)
        val accuracyRowHeight = maxOf(accuracyLabel.height, accuracyWord.height, segmentHeight)
        val height = speedRowHeight + rowGap + accuracyRowHeight

        fun Placeable.PlacementScope.placeRow(
            label: Placeable,
            segments: List<Placeable>,
            word: Placeable,
            rowHeight: Int,
            y: Int
        ) {
            label.placeRelative(0, (rowHeight - label.height) / 2)
            var x = labelColumn + columnGap
            segments.forEach { segment ->
                segment.placeRelative(x, (rowHeight - segmentHeight) / 2)
                x += segmentWidth + segmentGap
            }
            word.placeRelative(width - wordColumn, (rowHeight - word.height) / 2)
        }

        layout(width, height) {
            placeRow(
                label = speedLabel,
                segments = speedSegments,
                word = speedWord,
                rowHeight = speedRowHeight,
                y = 0
            )
            placeRow(
                label = accuracyLabel,
                segments = accuracySegments,
                word = accuracyWord,
                rowHeight = accuracyRowHeight,
                y = speedRowHeight + rowGap
            )
        }
    }
}

/**
 * Quiet (i) button that toggles the details panel; accentLine while open. The
 * glyph cell is only 24 dp tall in layout, so it never inflates the header or
 * title row; the full 48 dp touch area is overlaid on it and takes no layout
 * space (the same trick as the language count below).
 */
@Composable
private fun ModelInfoButton(isOpen: Boolean, onClick: () -> Unit) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Layout(
        content = {
            // TalkBack reads the touch target below, not the bare glyph.
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clearAndSetSemantics { },
                contentAlignment = Alignment.Center
            ) {
                EqhoInfoDotIcon(tint = if (isOpen) colors.accentLine else colors.textMuted)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button, onClickLabel = "Show model details") {
                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                        onClick()
                    }
                    .semantics { contentDescription = "Model details" }
            )
        }
    ) { measurables, constraints ->
        val glyph = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val touchTarget = 48.dp.roundToPx()
        val touchArea = measurables[1].measure(
            Constraints(
                minWidth = touchTarget,
                maxWidth = touchTarget,
                minHeight = touchTarget,
                maxHeight = touchTarget
            )
        )
        layout(glyph.width, glyph.height) {
            touchArea.placeRelative(
                (glyph.width - touchTarget) / 2,
                (glyph.height - touchTarget) / 2
            )
        }
    }
}

/** Small accent "Use" button (accentFill container) that activates a model. */
@Composable
private fun ModelUseButton(text: String, onClick: () -> Unit) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    Button(
        onClick = {
            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
            onClick()
        },
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 34.dp),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.accentFill,
            contentColor = Color.White
        ),
        contentPadding = PaddingValues(
            horizontal = 14.dp,
            vertical = 4.dp
        ),
        elevation = ButtonDefaults.elevatedButtonElevation(0.dp, 0.dp, 0.dp)
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * The model in use: its own outlined card at the top of the tab, never
 * repeated in the groups below. Faint accent outline, check-circle + IN USE
 * header with the (i) at the top right, name + tag, description, and the
 * Speed / Accuracy meters (hidden for unknown models).
 */
@Composable
private fun ModelInUseCard(
    model: MobileModelInfo,
    deviceRamMb: Long,
    inlineWarning: ModelLanguageWarning?,
    onInspectLanguages: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    val hapticsEnabled = LocalEqhoHapticsEnabled.current
    var showModelDetails by remember(model.key) { mutableStateOf(false) }
    val rating = modelSpeedAccuracyRating(model.key)
    val languageCount = modelRowLanguageCount(model.key)

    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.accentLine.copy(alpha = 0.55f), shape),
        shape = shape,
        color = colors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Header: check-circle + IN USE, with the (i) at the top right.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EqhoCheckCircleIcon(tint = colors.accentLine, size = 14.dp)
                    Text(
                        text = "IN USE",
                        color = colors.accentLine,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp
                    )
                }
                ModelInfoButton(
                    isOpen = showModelDetails,
                    onClick = { showModelDetails = !showModelDetails }
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 6.dp)
            ) {
                Text(
                    text = model.name,
                    color = colors.text,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f, fill = false)
                )
                modelRowTag(model.key)?.let { ModelTagChip(it) }
            }

            Text(
                text = modelRowDescription(model.key),
                color = colors.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                style = TextStyle(lineBreak = LineBreak.Paragraph),
                modifier = Modifier.padding(top = 1.dp)
            )

            if (rating != null) {
                ModelMeters(
                    speedRating = rating.first,
                    accuracyRating = rating.second,
                    modifier = Modifier.padding(top = 10.dp)
                )
                modelAccuracyLanguageNote(model.key)?.let { note ->
                    Text(
                        text = note,
                        color = colors.textSubtle,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }

            // Multilingual models keep their tappable language count on the card.
            if (languageCount != null) {
                Box(modifier = Modifier.padding(top = 4.dp)) {
                    ModelLanguageCountText(
                        text = languageCount,
                        a11yLabel = languageCount,
                        color = colors.textSubtle,
                        onClick = onInspectLanguages
                    )
                }
            }

            if (deviceRamMb < model.ramRequirementMb) {
                Text(
                    text = "Needs ${model.ramRequirementMb / 1024} GB RAM",
                    color = colors.textMuted,
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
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

            // Quiet Remove pinned to the bottom right; same confirm dialog and
            // same delete path as the rows in the groups below.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.End
            ) {
                ModelTextLink(text = "Remove", onClick = onRequestDelete, color = colors.textMuted)
            }

            AnimatedVisibility(visible = showModelDetails) {
                ModelDetailsPanel(model = model, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun ModelRow(
    model: MobileModelInfo,
    deviceRamMb: Long,
    isRecommended: Boolean,
    isActive: Boolean,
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
    // An active model that is not on the device (downloading / failed / never
    // downloaded) stays a normal row, but marked: faint accent outline,
    // selected semantics, a quiet "In use" meta line and the language warning.
    val isActiveRow = isActive && !isInstalled

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isActiveRow) {
                    Modifier
                        .border(
                            0.8.dp,
                            colors.accentLine.copy(alpha = 0.55f),
                            RoundedCornerShape(10.dp)
                        )
                        .semantics { selected = true }
                } else {
                    Modifier
                }
            )
            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Title line: the name (tap shows the details) wraps when needed and is
        // never cut; the tag and the recommended seal sit beside it and the (i)
        // is pinned to the row's top right.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val titleInteraction = remember { MutableInteractionSource() }
                Text(
                    text = model.name,
                    color = colors.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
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
                modelRowTag(model.key)?.let { ModelTagChip(it) }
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
            ModelInfoButton(
                isOpen = showModelDetails,
                onClick = { showModelDetails = !showModelDetails }
            )
        }

        Text(
            text = modelRowDescription(model.key),
            color = colors.textMuted,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            style = TextStyle(lineBreak = LineBreak.Paragraph)
        )

        // Quiet details inside the row: real model name, size, Hugging Face link.
        AnimatedVisibility(visible = showModelDetails) {
            ModelDetailsPanel(model = model, modifier = Modifier.padding(top = 8.dp))
        }

        // While downloading, the progress bar takes its own line above the action line.
        if (isDownloading) {
            ModelThinProgress(
                fraction = if (isQueued) 0.02f else progress.progressPercent / 100f,
                modifier = Modifier.padding(top = 5.dp, bottom = 3.dp)
            )
        }

        // Bottom line: quiet meta on the left ("Installed", the language count or
        // the progress percent), the action pinned to the bottom-right corner.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when {
                isDownloading -> Text(
                    text = modelRowMetaText(
                        isActiveRow = isActiveRow,
                        stateText = if (isQueued) "Queued…" else "${progress.progressPercent}%"
                    ),
                    color = colors.textSubtle,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f)
                )
                isFailed -> Text(
                    text = modelRowMetaText(isActiveRow = isActiveRow, stateText = "Download failed"),
                    color = colors.error,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f)
                )
                isActiveRow -> Text(
                    text = "In use",
                    color = colors.textSubtle,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f)
                )
                isInstalled && modelRowLanguageCount(model.key) == null -> Text(
                    text = "Installed",
                    color = colors.textSubtle,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f)
                )
                else -> {
                    val count = modelRowLanguageCount(model.key)
                    if (count == null) {
                        Spacer(modifier = Modifier.weight(1f))
                    } else {
                        Box(modifier = Modifier.weight(1f)) {
                            ModelLanguageCountText(
                                text = count,
                                a11yLabel = count,
                                color = colors.textSubtle,
                                onClick = onInspectLanguages
                            )
                        }
                    }
                }
            }

            when {
                isDownloading -> ModelTextLink(text = "Cancel", onClick = onCancel, color = colors.textMuted)
                isFailed -> EqhoSecondaryButton(text = "Retry", onClick = onDownload, compact = true)
                isInstalled -> Row(verticalAlignment = Alignment.CenterVertically) {
                    ModelTextLink(text = "Remove", onClick = onRequestDelete, color = colors.textMuted)
                    Spacer(modifier = Modifier.width(2.dp))
                    ModelUseButton(text = "Use", onClick = onUseModel)
                }
                else -> EqhoSecondaryButton(text = "Download", onClick = onDownload, compact = true)
            }
        }

        if (deviceRamMb < model.ramRequirementMb) {
            Text(
                text = "Needs ${model.ramRequirementMb / 1024} GB RAM",
                color = colors.textMuted,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        // The active row keeps its language warning even while it is not on
        // the device, exactly like the In-use card.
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
