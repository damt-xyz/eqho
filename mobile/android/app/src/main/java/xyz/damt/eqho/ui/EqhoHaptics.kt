package xyz.damt.eqho.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.compose.runtime.compositionLocalOf

/**
 * Provides the user's `hapticsEnabled` preference across Compose trees (both Activity and Overlay).
 */
val LocalEqhoHapticsEnabled = compositionLocalOf { true }

/**
 * Reliable, crisp tactile feedback helper backed directly by Android's `VibratorManager`/`Vibrator`
 * so haptics work consistently on all OEMs (including OnePlus OxygenOS and non-focusable
 * `TYPE_APPLICATION_OVERLAY` windows where Compose `LocalHapticFeedback` silently no-ops).
 */
object EqhoHaptics {

    enum class Pattern {
        TICK,
        CLICK,
        CONFIRM,
        HEAVY
    }

    fun perform(context: Context, enabled: Boolean, pattern: Pattern = Pattern.CLICK) {
        if (!enabled) return
        runCatching {
            val vibrator = resolveVibrator(context) ?: return
            if (!vibrator.hasVibrator()) return

            val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                when (pattern) {
                    Pattern.TICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                    Pattern.CLICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                    Pattern.CONFIRM -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
                    Pattern.HEAVY -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
                }
            } else {
                val durationMs = when (pattern) {
                    Pattern.TICK -> 10L
                    Pattern.CLICK -> 16L
                    Pattern.CONFIRM -> 24L
                    Pattern.HEAVY -> 32L
                }
                VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            vibrator.vibrate(effect)
        }
    }

    /**
     * Returns false when Android's global system haptics / touch feedback is disabled
     * (including Android 13+/OxygenOS `vibrate_on` and `haptic_feedback_intensity` toggles).
     */
    @Suppress("DEPRECATION")
    fun isSystemHapticsEnabled(context: Context): Boolean {
        val vibrator = resolveVibrator(context) ?: return false
        if (!vibrator.hasVibrator()) return false
        return runCatching {
            val cr = context.contentResolver
            val hapticEnabled = Settings.System.getInt(cr, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
            val vibrateOn = Settings.System.getInt(cr, "vibrate_on", 1) != 0
            val intensity = Settings.System.getInt(cr, "haptic_feedback_intensity", 1) != 0
            hapticEnabled && vibrateOn && intensity
        }.getOrDefault(true)
    }

    fun openSoundAndVibrationSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_SOUND_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveVibrator(context: Context): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }
}
