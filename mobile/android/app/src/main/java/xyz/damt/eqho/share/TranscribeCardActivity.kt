package xyz.damt.eqho.share

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import xyz.damt.eqho.MainActivity
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.theme.EqhoTheme
import xyz.damt.eqho.ui.LocalEqhoHapticsEnabled

/** The card as a window of its own over the app in use. */
abstract class CardActivity : ComponentActivity() {
    internal val model: TranscribeCardModel by viewModels()

    /** Loads what the card shows. False closes it again. */
    internal abstract fun prepare(): Boolean

    internal open val picksVoiceNotes: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (!prepare()) {
            finish()
            return
        }
        setContent {
            val settings by model.settings.collectAsState()
            val state by model.state.collectAsState()
            val voiceNotes by model.voiceNotes.collectAsState()
            val dark = when (settings.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            EqhoTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalEqhoHapticsEnabled provides settings.hapticsEnabled) {
                    TranscribeCard(
                        state = state,
                        picker = if (picksVoiceNotes) {
                            VoiceNotePicker(voiceNotes, onOpen = model::open, onBack = model::backToVoiceNotes)
                        } else {
                            null
                        },
                        onOpenApp = ::openApp,
                        onClosed = ::finish
                    )
                }
            }
        }
    }

    private fun openApp(block: CardBlock) {
        val app = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (block == CardBlock.QUOTA) app.putExtra(MainActivity.EXTRA_OPEN_UPGRADE, true)
        startActivity(app)
        finish()
    }

    override fun finish() {
        super.finish()
        // The card has already slid away by itself.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}

/** Where shared audio lands. Takes one recording or several, and the chat stays in view. */
class TranscribeCardActivity : CardActivity() {
    override fun prepare(): Boolean {
        val uris = sharedAudioUris(intent)
        if (uris.isNotEmpty()) model.start(uris)
        return uris.isNotEmpty()
    }
}

/** Opened by the floating button in a WhatsApp chat: the newest voice notes, ready to tap. */
class VoiceNotesActivity : CardActivity() {
    override val picksVoiceNotes = true

    override fun prepare(): Boolean {
        model.openWaitingOrList()
        return true
    }
}

/** The recordings in a share. Only content links: a file path could point at Eqho's own files. */
internal fun sharedAudioUris(intent: Intent?): List<Uri> {
    if (intent?.action != Intent.ACTION_SEND && intent?.action != Intent.ACTION_SEND_MULTIPLE) return emptyList()
    val tiramisu = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    @Suppress("DEPRECATION")
    val extras: List<Uri> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
        if (tiramisu) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
    } else {
        listOfNotNull(
            if (tiramisu) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_STREAM)
        )
    }
    val clip = intent.clipData
    val uris = extras.ifEmpty { (0 until (clip?.itemCount ?: 0)).mapNotNull { clip?.getItemAt(it)?.uri } }
    return uris.filter { it.scheme == ContentResolver.SCHEME_CONTENT }.distinct()
}
