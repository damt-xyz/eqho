package xyz.damt.eqho.ui

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import xyz.damt.eqho.accessibility.EqhoAccessibilityService
import xyz.damt.eqho.i18n.AppLanguage
import xyz.damt.eqho.i18n.tr

data class SystemReadiness(
    val hasMicPermission: Boolean,
    val isImeEnabled: Boolean,
    val isImeSelected: Boolean,
    val deviceRamMb: Long,
    val canDrawOverlays: Boolean = false,
    val isAccessibilityEnabled: Boolean = false
)

fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

fun isEqhoAccessibilityEnabled(context: Context): Boolean {
    if (EqhoAccessibilityService.isServiceConnected.value) return true
    val enabled = runCatching {
        Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
    }.getOrNull().orEmpty()
    if (enabled.isBlank()) return false
    val pkg = context.packageName
    val shortTarget = "$pkg/.accessibility.EqhoAccessibilityService"
    val fullTarget = "$pkg/${EqhoAccessibilityService::class.java.name}"
    return enabled.split(':').any { entry ->
        val trimmed = entry.trim()
        trimmed.equals(shortTarget, ignoreCase = true) ||
            trimmed.equals(fullTarget, ignoreCase = true)
    }
}

fun openAccessibilitySettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

fun openOverlayPermissionSettings(context: Context) {
    runCatching {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            "package:${context.packageName}".toUri()
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        runCatching {
            val fallback = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }
    }
}

fun readDeviceRamMb(context: Context): Long {
    val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    actManager?.getMemoryInfo(memInfo)
    val totalBytes = memInfo.totalMem
    return if (totalBytes > 0L) totalBytes / (1024L * 1024L) else 4096L
}

/** Memory by sold size (see [soldMemoryMb]); use this for every model decision. */
fun readSoldRamMb(context: Context): Long = soldMemoryMb(readDeviceRamMb(context))

fun readSystemReadiness(context: Context): SystemReadiness {
    val hasMic = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    val pkg = context.packageName
    val isImeEnabled = imm?.enabledInputMethodList?.any { it.packageName == pkg } == true

    val defaultIme = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
    }.getOrNull().orEmpty()
    val isImeSelected = isImeEnabled && defaultIme.startsWith("$pkg/")

    val ramMb = readSoldRamMb(context)
    return SystemReadiness(
        hasMicPermission = hasMic,
        isImeEnabled = isImeEnabled,
        isImeSelected = isImeSelected,
        deviceRamMb = ramMb,
        canDrawOverlays = canDrawOverlays(context),
        isAccessibilityEnabled = isEqhoAccessibilityEnabled(context)
    )
}

fun openInputMethodSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

fun showInputMethodPicker(context: Context) {
    runCatching {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showInputMethodPicker()
    }
}

fun formatBytesMb(bytes: Long): String {
    if (bytes <= 0L) return tr("{0} MB", 0)
    val mib = 1024L * 1024L
    if (bytes % mib == 0L) {
        return tr("{0} MB", bytes / mib)
    }
    val mb = bytes.toDouble() / mib.toDouble()
    return tr("{0} MB", "%.1f".format(AppLanguage.locale, mb))
}

fun hardwareTierForRam(ramMb: Long): String = when {
    ramMb <= 4096L -> "low"
    ramMb <= 8192L -> "mid"
    else -> "high"
}

/**
 * Observes [SystemReadiness] across Android activity resume transitions so enabling
 * Eqho Voice Keyboard in system settings or granting permission reflects immediately.
 */
@Composable
fun rememberSystemReadiness(): Pair<SystemReadiness, () -> Unit> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var readiness by remember { mutableStateOf(readSystemReadiness(context)) }
    val refresh = remember(context) {
        { readiness = readSystemReadiness(context) }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                readiness = readSystemReadiness(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    return readiness to refresh
}
