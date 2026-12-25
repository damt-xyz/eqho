package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.tr
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** Plain text for the share menu, so any app that takes text can receive a transcript. */
internal fun transcriptShareIntent(text: String): Intent =
    Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text)

/** Opens Android's share menu for [text]. Nothing leaves the phone until an app is chosen there. */
internal fun shareTranscript(context: Context, text: String) {
    runCatching {
        context.startActivity(Intent.createChooser(transcriptShareIntent(text), null))
    }.onFailure {
        // Android limits how much text one app can hand to another.
        Toast.makeText(context, tr("Could not share this text. Try Copy."), Toast.LENGTH_SHORT).show()
    }
}
