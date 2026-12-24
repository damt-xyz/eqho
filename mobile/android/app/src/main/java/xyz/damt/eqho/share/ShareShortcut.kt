package xyz.damt.eqho.share

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import xyz.damt.eqho.MainActivity
import xyz.damt.eqho.R

/** Must match the category in `res/xml/shortcuts.xml`. */
private const val TRANSCRIBE_CATEGORY = "xyz.damt.eqho.category.TRANSCRIBE"

/**
 * Lets Android show "Transcribe" in the top row of the share menu, so nobody has to look for Eqho
 * between all other apps. The same entry opens the Audio tab when Eqho's app icon is held.
 */
internal fun publishTranscribeShortcut(context: Context) {
    runCatching {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        manager.dynamicShortcuts = listOf(
            ShortcutInfo.Builder(context, "transcribe")
                .setShortLabel(context.getString(R.string.share_target_label))
                .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
                .setCategories(setOf(TRANSCRIBE_CATEGORY))
                .setLongLived(true)
                .setIntent(
                    Intent(context, MainActivity::class.java)
                        .setAction(Intent.ACTION_VIEW)
                        .putExtra(MainActivity.EXTRA_INITIAL_TAB, "audio")
                )
                .build()
        )
    }
}
