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

/**
 * Where a shared voice note lands: a card over the app it came from, so the chat stays in view.
 * Takes one recording or several.
 */
class TranscribeCardActivity : ComponentActivity() {
    private val model: TranscribeCardModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val uris = sharedAudioUris(intent)
        if (uris.isEmpty()) {
            finish()
            return
        }
        model.start(uris)
        setContent {
            val settings by model.settings.collectAsState()
            val state by model.state.collectAsState()
            val dark = when (settings.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            EqhoTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalEqhoHapticsEnabled provides settings.hapticsEnabled) {
                    TranscribeCard(
                        state = state,
                        onOpenApp = { block ->
                            startActivity(
                                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
                                    if (block == CardBlock.QUOTA) putExtra(MainActivity.EXTRA_OPEN_UPGRADE, true)
                                }
                            )
                            finish()
                        },
                        onClosed = ::finish
                    )
                }
            }
        }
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
