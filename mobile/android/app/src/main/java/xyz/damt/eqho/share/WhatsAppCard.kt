package xyz.damt.eqho.share

import xyz.damt.eqho.i18n.tr
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import xyz.damt.eqho.accessibility.EqhoAccessibilityService
import xyz.damt.eqho.theme.LocalEqhoColors
import xyz.damt.eqho.ui.AccessibilityDisclosureDialog
import xyz.damt.eqho.ui.EqhoSecondaryButton
import xyz.damt.eqho.ui.EqhoSwitchControl
import xyz.damt.eqho.ui.canDrawOverlays
import xyz.damt.eqho.ui.openAccessibilitySettings
import xyz.damt.eqho.ui.openOverlayPermissionSettings

internal fun isWhatsAppInstalled(context: Context): Boolean =
    runCatching { context.packageManager.getPackageInfo(WHATSAPP_PACKAGE, 0) }.isSuccess

/** The Audio tab's switch for the button in WhatsApp chats. */
@Composable
internal fun WhatsAppCard(modifier: Modifier = Modifier) {
    val colors = LocalEqhoColors.current
    val context = LocalContext.current
    var connected by remember { mutableStateOf(VoiceNotesFolder.connectedFolder(context) != null) }
    var askForFolder by remember { mutableStateOf(false) }
    var askForAutoInsert by remember { mutableStateOf(false) }
    var mayShowOverApps by remember { mutableStateOf(canDrawOverlays(context)) }
    val autoInsertOn by EqhoAccessibilityService.isServiceConnected.collectAsState()
    LifecycleResumeEffect(Unit) {
        connected = VoiceNotesFolder.connectedFolder(context) != null
        mayShowOverApps = canDrawOverlays(context)
        onPauseOrDispose { }
    }
    val folderScreen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder == null) return@rememberLauncherForActivityResult
        if (VoiceNotesFolder.isRightFolder(folder)) {
            VoiceNotesFolder.connect(context, folder)
            connected = true
        } else {
            Toast.makeText(context, tr("Please choose the folder WhatsApp Voice Notes."), Toast.LENGTH_LONG).show()
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colors.surface,
        border = BorderStroke(0.8.dp, colors.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(text = tr("Button in WhatsApp"), color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = tr("Shows next to each voice note in a chat"),
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
                EqhoSwitchControl(
                    checked = connected,
                    onCheckedChange = { on ->
                        if (on) {
                            askForFolder = true
                        } else {
                            VoiceNotesFolder.disconnect(context)
                            connected = false
                        }
                    }
                )
            }
            // One missing step at a time, so the switch is never on without a reason for the missing button.
            if (connected && !mayShowOverApps) {
                EqhoSecondaryButton(text = tr("Allow it over other apps"), onClick = { openOverlayPermissionSettings(context) })
            } else if (connected && !autoInsertOn) {
                EqhoSecondaryButton(text = tr("Turn on Auto-Insert to see it"), onClick = { askForAutoInsert = true })
            }
        }
    }

    if (askForFolder) {
        FolderDialog(
            onChoose = {
                askForFolder = false
                runCatching { folderScreen.launch(VoiceNotesFolder.pickerStart) }.onFailure {
                    Toast.makeText(context, tr("This phone has no folder screen."), Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { askForFolder = false }
        )
    }
    if (askForAutoInsert) {
        AccessibilityDisclosureDialog(
            onConfirmOpenSettings = {
                askForAutoInsert = false
                openAccessibilitySettings(context)
            },
            onDismiss = { askForAutoInsert = false }
        )
    }
}

@Composable
private fun FolderDialog(onChoose: () -> Unit, onDismiss: () -> Unit) {
    val colors = LocalEqhoColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = {
            Text(text = tr("Read voice notes in WhatsApp"), color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    tr("Android now shows WhatsApp's voice note folder."),
                    tr("Tap Use this folder, then Allow."),
                    tr("Eqho transcribes a voice note only when you tap it."),
                    tr("It never reads your messages, and nothing leaves your phone.")
                ).forEach { Text(text = it, color = colors.textMuted, fontSize = 14.sp, lineHeight = 20.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = onChoose) {
                Text(text = tr("Choose folder"), color = colors.accentLine, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = tr("Not now"), color = colors.textMuted) }
        }
    )
}
