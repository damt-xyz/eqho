package xyz.damt.eqho.overlay

import xyz.damt.eqho.i18n.tr
import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.WindowManager
import androidx.core.content.ContextCompat
import xyz.damt.eqho.MainActivity

class EqhoTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()

        val canDraw = Settings.canDrawOverlays(this)
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (canDraw && hasMic) {
            EqhoOverlayService.startQuickDictation(this)
            qsTile?.apply {
                state = Tile.STATE_ACTIVE
                subtitle = tr("Floating popup")
                updateTile()
            }
            collapseQuickSettingsShadeCleanly()
        } else {
            openAppAndCollapse()
        }
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        tile.state = if (EqhoOverlayService.isRunning.value) {
            Tile.STATE_ACTIVE
        } else {
            Tile.STATE_INACTIVE
        }
        tile.subtitle = tr("Floating popup")
        tile.updateTile()
    }

    private fun collapseQuickSettingsShadeCleanly() {
        runCatching {
            val transientDialog = Dialog(this).apply {
                window?.apply {
                    setBackgroundDrawableResource(android.R.color.transparent)
                    setDimAmount(0f)
                    addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                }
                setOnShowListener { dialog ->
                    runCatching { dialog.dismiss() }
                }
            }
            showDialog(transientDialog)
        }
    }

    private fun openAppAndCollapse() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_INITIAL_TAB, "dictate")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                4103,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            startActivityAndCollapseLegacy(intent)
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun startActivityAndCollapseLegacy(intent: Intent) {
        startActivityAndCollapse(intent)
    }
}
