package xyz.damt.eqho.ui.status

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
import xyz.damt.eqho.ui.EqhoPrimaryButton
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
                    text = "Finish setup",
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${reminder.done} of ${SetupStep.entries.size}",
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
                                onClickLabel = "Close",
                                onClick = onClose
                            )
                            .semantics { contentDescription = "Close setup reminder" },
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
                        title = "Microphone",
                        subtitle = if (done) "Allowed" else "To hear you dictate"
                    ) {
                        if (!done) EqhoPrimaryButton(text = "Allow", onClick = onAllowMic, compact = true)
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
                        title = "Floating button",
                        subtitle = if (done) "Allowed" else "Dictate in any app"
                    ) {
                        if (!done) RecommendedButton("Allow", reminder.canClose, onEnableFloatingButton)
                    }

                    SetupStep.AUTO_INSERT -> SetupStepRow(
                        done = done,
                        title = "Auto-Insert",
                        subtitle = if (done) "On" else "Types straight into the text box"
                    ) {
                        if (!done) RecommendedButton("Enable", reminder.canClose, onEnableAutoInsert)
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
        EqhoPrimaryButton(text = text, onClick = onClick, compact = true)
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
        title = "Offline model",
        subtitle = when {
            modelSizeMb == null -> minimumGb?.let { "This language needs $it GB of RAM." }
                ?: "Choose a supported language."
            done -> "Installed"
            downloadingPercent != null -> "$downloadingPercent% of $modelSizeMb MB"
            else -> "$modelSizeMb MB · stays on your phone"
        }
    ) {
        if (!done && downloadingPercent == null) {
            EqhoPrimaryButton(
                text = if (modelSizeMb == null) "Choose language" else "Download",
                onClick = if (modelSizeMb == null) onChooseAnotherModel else onDownloadModel,
                compact = true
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
            text = "Choose another model",
            color = colors.accentLine,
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

/** One setup step: mark circle (done = filled accent circle with a check), title + helper, action. */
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
                    .background(colors.accentLine),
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
