package xyz.damt.eqho.ui

import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus

internal data class DownloadChoices(
    val selected: MobileModelInfo?,
    val alternatives: List<MobileModelInfo>,
    val minimumGb: Int?
)

// Keep the full build catalog for language resolution, even when no sherpa model fits.
internal fun downloadChoices(
    language: String,
    savedKey: String,
    deviceRamMb: Long,
    models: List<MobileModelInfo>
): DownloadChoices {
    val keys = models.map { it.key }
    val soldGb = soldMemoryGb(deviceRamMb)
    val candidates = qualityOptionsForLanguage(language, 0L, keys).mapNotNull { option ->
        models.firstOrNull { it.key == option.modelKey }
    }
    val eligible = candidates.filter { fitsSoldMemory(soldGb, it.ramRequirementMb) }
    val recommended = recommendedModelKeyForLanguage(language, soldGb * 1024L, keys)
    val selected = eligible.firstOrNull { it.key == savedKey }
        ?: eligible.firstOrNull { it.key == recommended }
        ?: eligible.firstOrNull()
    return DownloadChoices(
        selected,
        eligible.filter { it.key != selected?.key },
        candidates.minOfOrNull { soldGbForRequirementMb(it.ramRequirementMb) }
    )
}

/**
 * Onboarding model picker defaults: English starts on fast Light (130 MB) whenever eligible
 * unless the user explicitly chose another quality during onboarding or already installed it.
 * Non-English languages select their eligible quality (High quality on Play builds).
 */
internal fun onboardingDownloadChoices(
    language: String,
    savedKey: String,
    deviceRamMb: Long,
    models: List<MobileModelInfo>,
    installedKeys: Set<String> = emptySet(),
    preferSavedKey: Boolean = false
): DownloadChoices {
    val keys = models.map { it.key }
    val soldGb = soldMemoryGb(deviceRamMb)
    val candidates = qualityOptionsForLanguage(language, 0L, keys).mapNotNull { option ->
        models.firstOrNull { it.key == option.modelKey }
    }
    val eligible = candidates.filter { fitsSoldMemory(soldGb, it.ramRequirementMb) }
    val saved = eligible.firstOrNull { it.key == savedKey }
    val lightEnglish = if (language.trim().equals("en", ignoreCase = true)) {
        eligible.firstOrNull { it.key == SherpaOnnxCatalog.PARAKEET_110M_EN }
    } else {
        null
    }
    val selected = when {
        lightEnglish != null -> when {
            preferSavedKey && saved != null -> saved
            saved != null && saved.key in installedKeys -> saved
            else -> lightEnglish
        }
        saved != null -> saved
        else -> {
            val recommended = recommendedModelKeyForLanguage(language, soldGb * 1024L, keys)
            eligible.firstOrNull { it.key == recommended } ?: eligible.firstOrNull()
        }
    }
    return DownloadChoices(
        selected = selected,
        alternatives = eligible.filter { it.key != selected?.key },
        minimumGb = candidates.minOfOrNull { soldGbForRequirementMb(it.ramRequirementMb) }
    )
}

internal fun canEnqueueDownload(
    model: MobileModelInfo,
    models: List<MobileModelInfo>,
    deviceRamMb: Long
): Boolean = model in models && fitsSoldMemory(soldMemoryGb(deviceRamMb), model.ramRequirementMb)

internal data class SetupDownload(
    val installed: Boolean,
    val percent: Int?,
    val sizeMb: Long?,
    val minimumGb: Int?
)

internal fun DownloadChoices.setupDownload(states: Map<String, ModelDownloadProgress>): SetupDownload {
    val progress = selected?.let { states[it.key] }
    val percent = when (progress?.status) {
        ModelDownloadStatus.QUEUED -> 0
        ModelDownloadStatus.DOWNLOADING -> progress.progressPercent
        else -> null
    }
    return SetupDownload(progress?.status == ModelDownloadStatus.INSTALLED, percent, selected?.sizeMb, minimumGb)
}
