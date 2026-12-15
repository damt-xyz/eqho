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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.theme.LocalEqhoColors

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
    @Suppress("UNUSED_VARIABLE")
    val unusedStorageBytes = offlineStorageBytes
    var modelPendingDelete by remember { mutableStateOf<MobileModelInfo?>(null) }
    var modelPreviewLanguages by remember { mutableStateOf<MobileModelInfo?>(null) }

    val englishModels = remember(models) { models.filter { it.englishOnly } }
    val multilingualModels = remember(models) { models.filter { !it.englishOnly } }
    val effectiveActiveKey = settings.activeModelKey.ifBlank { recommendedModelKey }
    val recommendedForLang = remember(settings.selectedLanguageCode, deviceRamMb) {
        recommendedModelKeyForLanguage(settings.selectedLanguageCode, deviceRamMb)
    }
    val selectedLanguage = remember(languages, settings.selectedLanguageCode) {
        languages.firstOrNull { it.code.equals(settings.selectedLanguageCode, ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (englishModels.isNotEmpty()) {
            EqhoSectionLabel(text = "English Optimized", modifier = Modifier.padding(bottom = 0.dp))
            englishModels.forEach { model ->
                val isModelActive = effectiveActiveKey == model.key
                val inlineWarn = if (isModelActive) evaluateModelLanguageSuitability(selectedLanguage, model) else null
                DesktopStyleModelCard(
                    model = model,
                    deviceRamMb = deviceRamMb,
                    isActive = isModelActive,
                    isRecommended = model.key == recommendedForLang,
                    inlineWarning = inlineWarn,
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

        if (multilingualModels.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            EqhoSectionLabel(text = "Multilingual · 21 Verified", modifier = Modifier.padding(bottom = 0.dp))
            multilingualModels.forEach { model ->
                val isModelActive = effectiveActiveKey == model.key
                val inlineWarn = if (isModelActive) evaluateModelLanguageSuitability(selectedLanguage, model) else null
                DesktopStyleModelCard(
                    model = model,
                    deviceRamMb = deviceRamMb,
                    isActive = isModelActive,
                    isRecommended = model.key == recommendedForLang,
                    inlineWarning = inlineWarn,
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

        // Scroll clearance so the last model card clears the floating bottom nav pill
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

@Composable
private fun DesktopStyleModelCard(
    model: MobileModelInfo,
    deviceRamMb: Long,
    isActive: Boolean,
    isRecommended: Boolean = false,
    inlineWarning: ModelLanguageWarning? = null,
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
    val isInstalled = progress.status == ModelDownloadStatus.INSTALLED
    val isDownloading = progress.status == ModelDownloadStatus.DOWNLOADING ||
        progress.status == ModelDownloadStatus.QUEUED
    val isActiveInstalled = isActive && isInstalled

    val cardShape = RoundedCornerShape(10.dp)
    val cardBorder = when {
        inlineWarning != null -> colors.warning.copy(alpha = 0.65f)
        isActiveInstalled -> colors.accentLine.copy(alpha = 0.55f)
        else -> colors.borderSubtle
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, cardBorder, cardShape),
        shape = cardShape,
        color = colors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Row 1: Larger model title + Recommended rosette + compact language chip (`EN` / `11 lang >`) + flush-right ⓘ
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 6.dp)
                ) {
                    Text(
                        text = model.name,
                        color = colors.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isRecommended) {
                        EqhoSealCheckIcon(tint = colors.accentLine, size = 15.dp)
                    }
                    if (inlineWarning != null) {
                        EqhoWarningTriangleIcon(tint = colors.warning, size = 15.dp)
                    }

                    val canExpand = !model.englishOnly
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.surfaceTertiary)
                            .border(0.6.dp, colors.borderSubtle, RoundedCornerShape(6.dp))
                            .then(
                                if (canExpand) {
                                    Modifier.clickable {
                                        EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                        onInspectLanguages()
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!model.englishOnly) {
                            EqhoGlobeIcon(
                                tint = colors.textMuted,
                                size = 11.dp
                            )
                        }
                        Text(
                            text = modelCompactLanguageLabel(model.key),
                            color = colors.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (canExpand) {
                            EqhoChevronIcon(
                                tint = colors.textSubtle,
                                size = 10.dp,
                                direction = ChevronDirection.RIGHT
                            )
                        }
                    }
                }

                // Quiet ⓘ icon flush-right aligned with the bottom-right model size label
                // Zero grey press ripple / box: cleanly transitions icon tint only without shifting
                val infoInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 34.dp)
                        .clickable(
                            interactionSource = infoInteraction,
                            indication = null
                        ) {
                            EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                            showModelDetails = !showModelDetails
                        },
                    contentAlignment = Alignment.CenterEnd
                ) {
                    EqhoInfoDotIcon(
                        tint = if (showModelDetails) colors.accentLine else colors.textSubtle,
                        size = 18.dp
                    )
                }
            }

            // Row 2: Clean concise subtitle
            Text(
                text = modelShortPerformanceCopy(model.key),
                color = colors.textMuted,
                fontSize = 12.sp
            )

            if (inlineWarning != null) {
                Text(
                    text = inlineWarning.body,
                    color = colors.warning,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }

            // Expandable inline Model Details strip (inspect technical weights before opening browser)
            AnimatedVisibility(visible = showModelDetails) {
                val techMeta = technicalModelDetails(model)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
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
                    ModelDetailRow(label = "File", value = "${model.ggmlFilename} (${model.sizeMb} MB)")
                    Spacer(modifier = Modifier.height(2.dp))
                    HorizontalDivider(thickness = 0.6.dp, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "View on Hugging Face ↗",
                        color = colors.accentLine,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier
                            .clickable {
                                EqhoHaptics.perform(context, hapticsEnabled, EqhoHaptics.Pattern.TICK)
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, techMeta.huggingFaceBrowseUrl.toUri())
                                    )
                                }
                            }
                            .padding(vertical = 4.dp)
                    )
                }
            }

            if (deviceRamMb < model.ramRequirementMb) {
                Text(
                    text = "Needs ${model.ramRequirementMb / 1024} GB RAM",
                    color = colors.warning,
                    fontSize = 11.sp
                )
            }

            // Row 3: Fixed-position action buttons + flush-right size aligned with ⓘ above
            if (isDownloading) {
                val nominalBytes = model.sizeMb * 1024L * 1024L
                val totalBytes = if (progress.totalBytes > 0L) progress.totalBytes else nominalBytes
                EqhoLinearProgressBar(
                    progressFraction = if (progress.status == ModelDownloadStatus.QUEUED) 0.05f else progress.progressPercent / 100f
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EqhoSecondaryButton(text = "Cancel", onClick = onCancel)
                    Text(
                        text = if (progress.status == ModelDownloadStatus.QUEUED) {
                            "Queued…"
                        } else {
                            "${progress.progressPercent}% · ${formatBytesMb(progress.downloadedBytes)} / ${formatBytesMb(totalBytes)}"
                        },
                        color = colors.textMuted,
                        fontSize = 11.sp
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when {
                        isActiveInstalled -> {
                            // Fixed left-side position so Delete never jumps when toggling active model
                            Box(
                                modifier = Modifier
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.accentFill)
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Active",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            EqhoSecondaryButton(
                                text = "Delete",
                                onClick = onRequestDelete,
                                textColor = colors.textMuted
                            )
                        }

                        isInstalled -> {
                            EqhoSecondaryButton(text = "Select", onClick = onUseModel)
                            EqhoSecondaryButton(
                                text = "Delete",
                                onClick = onRequestDelete,
                                textColor = colors.textMuted
                            )
                        }

                        progress.status == ModelDownloadStatus.FAILED -> {
                            EqhoSecondaryButton(text = "Try again", onClick = onDownload)
                        }

                        else -> {
                            EqhoSecondaryButton(text = "Download", onClick = onDownload)
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Text(
                        text = "${model.sizeMb} MB",
                        color = colors.textSubtle,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

private data class TechnicalModelDetails(
    val realModelName: String,
    val formatAndEngine: String,
    val huggingFaceBrowseUrl: String
)

private fun technicalModelDetails(model: MobileModelInfo): TechnicalModelDetails {
    val browseUrl = "https://huggingface.co/ggerganov/whisper.cpp/blob/main/${model.ggmlFilename}"
    return when (model.key) {
        "small.en-q5" -> TechnicalModelDetails(
            realModelName = "Whisper Small English (Q5_1)",
            formatAndEngine = "GGML Q5 quantized · whisper.cpp (offline)",
            huggingFaceBrowseUrl = browseUrl
        )

        "base.en-q5" -> TechnicalModelDetails(
            realModelName = "Whisper Base English (Q5_1)",
            formatAndEngine = "GGML Q5 quantized · whisper.cpp (offline)",
            huggingFaceBrowseUrl = browseUrl
        )

        "small-q5" -> TechnicalModelDetails(
            realModelName = "Whisper Small Multilingual (Q5_1)",
            formatAndEngine = "GGML Q5 quantized · whisper.cpp (offline)",
            huggingFaceBrowseUrl = browseUrl
        )

        "large-v3-turbo-q5" -> TechnicalModelDetails(
            realModelName = "Whisper Large v3 Turbo (Q5_0)",
            formatAndEngine = "GGML Q5 quantized · whisper.cpp (offline)",
            huggingFaceBrowseUrl = browseUrl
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
