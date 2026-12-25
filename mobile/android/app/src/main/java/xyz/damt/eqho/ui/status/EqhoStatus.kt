package xyz.damt.eqho.ui.status

import xyz.damt.eqho.i18n.tr

/**
 * Single header status shown by the dot + gradient line on every main screen
 * (android redesign spec, section 1).
 *
 * "Dot = can Eqho hear me?" One meaning only. Never color alone: every state
 * has its own dot shape and a spoken label.
 */
sealed class EqhoStatus {
    data object Ready : EqhoStatus()

    /** In-app dictation is active. */
    data object Listening : EqhoStatus()

    /**
     * A model download or audio-file transcription is running.
     * [progress] is the 0..1 fraction, or `null` when indeterminate
     * (for example an audio file whose chunk count is not known upfront).
     */
    data class Working(val progress: Float?) : EqhoStatus()

    /** Mic permission or offline model is missing; [stepsDone] of [stepsTotal] setup steps are complete. */
    data class SetupNeeded(val stepsDone: Int, val stepsTotal: Int) : EqhoStatus()

    /** A real problem (for example a failed download) with one action. */
    data class Problem(
        val title: String,
        val detail: String,
        val actionLabel: String
    ) : EqhoStatus()
}

/** The two steps Eqho cannot work without. The setup card also lists the recommended ones, see [setupReminder]. */
const val EQHO_SETUP_STEP_COUNT = 2

/**
 * PURE derivation of the current [EqhoStatus].
 *
 * Priority (spec section 1): Problem > Listening > Working > SetupNeeded > Ready.
 *
 * A failed download is a Problem only when it matters now: the active (or
 * recommended) model failed, or a download failed while no model is installed
 * at all. An old failure of some other model stays out of the header.
 *
 * @param hasMicPermission RECORD_AUDIO granted.
 * @param anyModelInstalled at least one offline model is INSTALLED.
 * @param activeDownloadProgress 0..1 download fraction, or null when nothing is downloading.
 * @param activeModelDownloadFailed the active/recommended model's download is FAILED.
 * @param anyDownloadFailed any model download is FAILED.
 * @param dictationActive an in-app dictation session is currently listening.
 * @param transcribingFile an audio-file transcription is currently running.
 */
fun deriveEqhoStatus(
    hasMicPermission: Boolean,
    anyModelInstalled: Boolean,
    activeDownloadProgress: Float?,
    activeModelDownloadFailed: Boolean,
    anyDownloadFailed: Boolean,
    dictationActive: Boolean,
    transcribingFile: Boolean
): EqhoStatus {
    if (activeModelDownloadFailed || (anyDownloadFailed && !anyModelInstalled)) {
        return EqhoStatus.Problem(
            title = tr("Download stopped"),
            detail = tr("The offline model did not finish downloading. Your progress is kept."),
            actionLabel = tr("Retry")
        )
    }

    if (dictationActive) {
        return EqhoStatus.Listening
    }

    if (activeDownloadProgress != null) {
        return EqhoStatus.Working(progress = activeDownloadProgress.coerceIn(0f, 1f))
    }

    if (transcribingFile) {
        return EqhoStatus.Working(progress = null)
    }

    val stepsDone = (if (hasMicPermission) 1 else 0) + (if (anyModelInstalled) 1 else 0)
    if (stepsDone < EQHO_SETUP_STEP_COUNT) {
        return EqhoStatus.SetupNeeded(stepsDone = stepsDone, stepsTotal = EQHO_SETUP_STEP_COUNT)
    }

    return EqhoStatus.Ready
}

/** Spoken label for semantics/contentDescription, e.g. "Eqho status: ready". */
fun eqhoStatusAccessibilityLabel(status: EqhoStatus): String = when (status) {
    is EqhoStatus.Ready -> tr("Eqho status: ready")
    is EqhoStatus.Listening -> tr("Eqho status: listening")
    is EqhoStatus.Working -> tr("Eqho status: working")
    is EqhoStatus.SetupNeeded -> tr("Eqho status: setup needed, {0} of {1} steps done", status.stepsDone, status.stepsTotal)
    is EqhoStatus.Problem -> tr("Eqho status: problem, {0}", status.title)
}

/** Bold first line of the status popup. */
fun eqhoStatusPopupTitle(status: EqhoStatus): String = when (status) {
    is EqhoStatus.Ready -> tr("Ready")
    is EqhoStatus.Listening -> tr("Listening")
    is EqhoStatus.Working -> {
        val percent = status.progress?.let { (it * 100f).toInt().coerceIn(0, 100) }
        if (percent != null) tr("Working · {0}%", percent) else tr("Working")
    }
    is EqhoStatus.SetupNeeded -> tr("Setup needed · {0} of {1}", status.stepsDone, status.stepsTotal)
    is EqhoStatus.Problem -> status.title
}

/** Muted second line of the status popup. */
fun eqhoStatusPopupDetail(status: EqhoStatus): String = when (status) {
    is EqhoStatus.Ready -> tr("Dictation works offline on this phone.")
    is EqhoStatus.Listening -> tr("Eqho is turning your speech into text.")
    is EqhoStatus.Working -> tr("A download or transcription is running.")
    is EqhoStatus.SetupNeeded -> tr("Microphone and the offline model get you started.")
    is EqhoStatus.Problem -> status.detail
}
