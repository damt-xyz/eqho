package xyz.damt.eqho.ui.status

import xyz.damt.eqho.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.theme.EqhoTextStyles
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.EqhoCheckIcon
import xyz.damt.eqho.ui.EqhoCloseIcon
import xyz.damt.eqho.ui.EqhoLinearProgressBar
import xyz.damt.eqho.ui.EqhoNeutralButton
import xyz.damt.eqho.ui.EqhoSecondaryButton

/**
 * "Finish setup" card (android redesign spec, section 3.1) on top of the Dictate tab.
 * Neutral surface, no warning colors. [setupReminder] decides when it shows and with which steps.
 */
@Composable
fun SetupChecklistCard(
    reminder: SetupReminder,
    finished: Set<SetupStep>,
    downloadingPercent: Int?,
    modelSizeMb: Long?,
    minimumGb: Int?,
    onAllowMic: () -> Unit,
    onDownloadModel: () -> Unit,
    onChooseAnotherModel: () -> Unit,
    onEnableFloatingButton: () -> Unit,
    onEnableAutoInsert: () -> Unit,
    onClose: () -> Unit
) {
    val colors = LocalEqhoColors.current
    val cardShape = RoundedCornerShape(12.dp)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.8.dp, colors.borderSubtle, cardShape),
        shape = cardShape,
        color = colors.surface
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(start = 14.dp, end = if (reminder.canClose) 0.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr("Finish setup"),
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = tr("{0} of {1}", reminder.done, SetupStep.entries.size),
                    color = colors.textMuted,
                    fontSize = 12.sp
                )
                if (reminder.canClose) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = tr("Close"),
                                onClick = onClose
                            )
                            .semantics { contentDescription = tr("Close setup reminder") },
                        contentAlignment = Alignment.Center
                    ) {
                        EqhoCloseIcon(tint = colors.textMuted, size = 14.dp)
                    }
                }
            }

            for (step in reminder.steps) {
                val done = step in finished
                RowDivider()
                when (step) {
                    SetupStep.MICROPHONE -> SetupStepRow(
                        done = done,
                        title = tr("Microphone"),
                        subtitle = if (done) tr("Allowed") else tr("To hear you dictate")
                    ) {
                        if (!done) EqhoNeutralButton(text = tr("Allow"), onClick = onAllowMic)
                    }

                    SetupStep.MODEL -> ModelStep(
                        done = done,
                        downloadingPercent = downloadingPercent,
                        modelSizeMb = modelSizeMb,
                        minimumGb = minimumGb,
                        onDownloadModel = onDownloadModel,
                        onChooseAnotherModel = onChooseAnotherModel
                    )

                    SetupStep.FLOATING_BUTTON -> SetupStepRow(
                        done = done,
                        title = tr("Floating button"),
                        subtitle = if (done) tr("Allowed") else tr("Dictate in any app")
                    ) {
                        if (!done) RecommendedButton(tr("Allow"), reminder.canClose, onEnableFloatingButton)
                    }

                    SetupStep.AUTO_INSERT -> SetupStepRow(
                        done = done,
                        title = tr("Auto-Insert"),
                        subtitle = if (done) tr("On") else tr("Types straight into the text box")
                    ) {
                        if (!done) RecommendedButton(tr("Enable"), reminder.canClose, onEnableAutoInsert)
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

/** Stays in the background while a required step is still open. */
@Composable
private fun RecommendedButton(text: String, isNext: Boolean, onClick: () -> Unit) {
    if (isNext) {
        EqhoNeutralButton(text = text, onClick = onClick)
    } else {
        EqhoSecondaryButton(text = text, onClick = onClick, compact = true)
    }
}

@Composable
private fun ModelStep(
    done: Boolean,
    downloadingPercent: Int?,
    modelSizeMb: Long?,
    minimumGb: Int?,
    onDownloadModel: () -> Unit,
    onChooseAnotherModel: () -> Unit
) {
    val colors = LocalEqhoColors.current
    SetupStepRow(
        done = done,
        title = tr("Offline model"),
        subtitle = when {
            modelSizeMb == null -> minimumGb?.let { tr("This language needs {0} GB of RAM.", it) }
                ?: tr("Choose a supported language.")
            done -> tr("Installed")
            downloadingPercent != null -> tr("{0}% of {1} MB", downloadingPercent, modelSizeMb)
            else -> tr("{0} MB · stays on your phone", modelSizeMb)
        }
    ) {
        if (!done && downloadingPercent == null) {
            EqhoNeutralButton(
                text = if (modelSizeMb == null) tr("Choose language") else tr("Download"),
                onClick = if (modelSizeMb == null) onChooseAnotherModel else onDownloadModel
            )
        }
    }

    when {
        !done && downloadingPercent != null -> Column(
            modifier = Modifier.padding(start = 46.dp, end = 14.dp, bottom = 12.dp)
        ) {
            EqhoLinearProgressBar(
                progressFraction = (downloadingPercent / 100f).coerceIn(0.02f, 1f)
            )
        }

        !done && modelSizeMb != null -> Text(
            text = tr("Choose another model"),
            color = colors.textMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(start = 40.dp, end = 14.dp, bottom = 2.dp)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClick = onChooseAnotherModel)
                .wrapContentHeight(Alignment.CenterVertically)
                .padding(horizontal = 6.dp)
        )
    }
}

/** Hairline divider aligned with the step text (indented past the mark circle). */
@Composable
private fun RowDivider() {
    val colors = LocalEqhoColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 46.dp, end = 14.dp)
            .height(0.8.dp)
            .background(colors.borderSubtle)
    )
}

/** One setup step: mark circle (done = filled grey circle with a check), title + helper, action. */
@Composable
private fun SetupStepRow(
    done: Boolean,
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)?
) {
    val colors = LocalEqhoColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (done) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(colors.textMuted),
                contentAlignment = Alignment.Center
            ) {
                EqhoCheckIcon(tint = colors.canvas, size = 12.dp)
            }
        } else {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, colors.textSubtle, CircleShape)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = colors.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                style = EqhoTextStyles.Paragraph
            )
        }

        if (trailing != null) {
            trailing()
        }
    }
}
