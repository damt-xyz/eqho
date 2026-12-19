package xyz.damt.eqho.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import java.util.Locale
import xyz.damt.eqho.R
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.theme.languageTabColors

/** Real model name + the page it comes from, shown in the model details (the NVIDIA credit lives here). */
internal data class ModelSource(
    val realModelName: String,
    val huggingFaceBrowseUrl: String,
    val licence: String = "CC-BY-4.0"
)

/** Real model name + Hugging Face link shown in the details. */
internal fun modelSource(model: MobileModelInfo): ModelSource {
    val key = model.key.trim().lowercase(Locale.ROOT)
    // sherpa-onnx models (Parakeet)
    when (key) {
        SherpaOnnxCatalog.PARAKEET_110M_EN -> return ModelSource(
            realModelName = "NVIDIA Parakeet TDT 110M",
            huggingFaceBrowseUrl = "https://huggingface.co/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8"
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
        "small-q5" -> ModelSource("OpenAI Whisper small (Q5)", browseUrl, "MIT")
        else -> ModelSource(model.name, browseUrl, "MIT")
    }
}

/**
 * Quiet details under a "Downloaded" row: line 1 the real model name, line 2 the size at the
 * left and the "More details" Hugging Face link at the right.
 */
@Composable
internal fun ModelDetailsPanel(model: MobileModelInfo, modifier: Modifier = Modifier) {
    val colors = languageTabColors()
    val context = LocalContext.current
    val source = modelSource(model)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = "${source.realModelName} · ${source.licence}",
            color = colors.muted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            style = TextStyle(lineBreak = LineBreak.Paragraph)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.lt_size_mb, model.sizeMb.toInt()),
                color = colors.muted,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
            ModelMoreDetailsLink(
                text = stringResource(R.string.lt_downloaded_more_details),
                color = colors.blue,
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

/** "More details" link with the arrow-up-right glyph; a plain 48 dp high clickable row. */
@Composable
private fun ModelMoreDetailsLink(text: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text }
            .padding(horizontal = 8.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        EqhoArrowUpRightIcon(tint = color, size = 13.dp)
    }
}

/** Quiet (i) button (48 dp touch target, 20 dp glyph) that toggles the details panel. */
@Composable
internal fun ModelInfoButton(
    isOpen: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = languageTabColors()
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        EqhoInfoDotIcon(
            tint = if (isOpen) colors.blue else colors.muted,
            size = 20.dp
        )
    }
}
