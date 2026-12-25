package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.damt.eqho.theme.LocalEqhoColors

/**
 * Prominent in-app disclosure shown immediately before opening Android's Accessibility Settings,
 * explaining clearly what Eqho does and what it never accesses.
 */
@Composable
fun AccessibilityDisclosureDialog(
    onConfirmOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalEqhoColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.text,
        textContentColor = colors.textMuted,
        title = {
            Text(
                text = tr("Enable Eqho Auto-Insert"),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = tr("Eqho uses Android's optional Accessibility service for three features:"),
                    color = colors.text,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                Text(
                    text = tr("1. Show the floating Eqho button only while your keyboard is open, and hide it automatically when you are not typing."),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Text(
                    text = tr("2. Type your 100% offline speech directly into the active text box (with clipboard fallback if an app blocks direct input)."),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Text(
                    text = tr("3. Show a button next to voice notes in WhatsApp, if you turn that on in the Audio tab."),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = tr("Privacy: Eqho skips password and PIN fields. To show the button at the right moment it notes whether a keyboard or WhatsApp is open and which box has focus. In WhatsApp it looks only for voice notes, their length and time, never at your messages. To insert your words it reads that box's text, all in memory. The text it reads is never stored or sent anywhere."),
                    color = colors.text,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = tr("Next step: Tap Downloaded apps → Eqho and turn on Use Eqho (you can leave the Shortcut toggle off)."),
                    color = colors.textSubtle,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirmOpenSettings) {
                Text(
                    text = tr("Open settings"),
                    color = colors.accentLine,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = tr("Not now"),
                    color = colors.textMuted
                )
            }
        }
    )
}
