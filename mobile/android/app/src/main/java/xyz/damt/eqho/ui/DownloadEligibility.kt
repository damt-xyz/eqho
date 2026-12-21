package xyz.damt.eqho.ui

import xyz.damt.eqho.engine.MobileModelInfo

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

internal fun canEnqueueDownload(
    model: MobileModelInfo,
    models: List<MobileModelInfo>,
    deviceRamMb: Long
): Boolean = model in models && fitsSoldMemory(soldMemoryGb(deviceRamMb), model.ramRequirementMb)
