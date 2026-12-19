package xyz.damt.eqho.ui

import xyz.damt.eqho.engine.SherpaOnnxCatalog
import java.util.Locale

/**
 * Pure selection logic behind the Language tab (EQ-H2A): which dictation
 * qualities exist for a language on this phone, which one is the default, and
 * which model file the choice resolves to. No Compose, no Android classes.
 *
 * Model facts come from the verified catalog: sizes and RAM needs of the three
 * sherpa models from [SherpaOnnxCatalog], Global Mini's from the curated
 * mobile catalog (`curateVerifiedMobileModels`). A model whose key is not in
 * `availableModelKeys` (a build without the sherpa native library, e.g.
 * F-Droid `--no-sherpa`) is never offered; `deviceRamMb <= 0` means unknown
 * RAM and counts as fitting.
 */
enum class DictationQuality {
    STANDARD,
    HIGH
}

data class QualityOption(
    val quality: DictationQuality,
    val modelKey: String,
    val sizeMb: Int
)

/** Plain-words labels for the "On this phone" list (a later task moves them to resources). */
const val INSTALLED_MODEL_LABEL_ENGLISH_STANDARD = "English, standard"
const val INSTALLED_MODEL_LABEL_ENGLISH_HIGH = "English, high quality"
const val INSTALLED_MODEL_LABEL_MANY_STANDARD = "Many languages, standard"
const val INSTALLED_MODEL_LABEL_EUROPEAN_HIGH = "European languages, high quality"

/** Global Mini (Whisper small) model key; the only non-sherpa verified model. */
private const val GLOBAL_MINI_KEY = "small-q5"

/** Curated Global Mini download size in MB (`curateVerifiedMobileModels`). */
private const val GLOBAL_MINI_SIZE_MB = 181

private data class QualityCandidate(
    val quality: DictationQuality,
    val modelKey: String
)

/**
 * The models a language can use, best-first within each quality.
 *
 * English falls back to Global Mini when neither English-only model is in the
 * build: Global Mini transcribes verified-clean English, and
 * `migrateSavedModelKey` already lands English users on it in that situation.
 */
private fun qualityCandidatesForLanguage(languageCode: String): List<QualityCandidate> {
    val code = languageCode.trim().lowercase(Locale.ROOT)
    return when {
        code == "en" -> listOf(
            QualityCandidate(DictationQuality.STANDARD, SherpaOnnxCatalog.PARAKEET_110M_EN),
            QualityCandidate(DictationQuality.HIGH, SherpaOnnxCatalog.PARAKEET_TDT_V2),
            QualityCandidate(DictationQuality.STANDARD, GLOBAL_MINI_KEY)
        )
        code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES -> listOf(
            QualityCandidate(DictationQuality.STANDARD, GLOBAL_MINI_KEY),
            QualityCandidate(DictationQuality.HIGH, SherpaOnnxCatalog.PARAKEET_TDT_V3)
        )
        code in EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_SET -> listOf(
            QualityCandidate(DictationQuality.STANDARD, GLOBAL_MINI_KEY)
        )
        else -> emptyList()
    }
}

private fun modelSizeMb(modelKey: String): Int =
    if (modelKey == GLOBAL_MINI_KEY) {
        GLOBAL_MINI_SIZE_MB
    } else {
        SherpaOnnxCatalog.specForKey(modelKey)?.sizeMb?.toInt() ?: 0
    }

private fun modelRamRequirementMb(modelKey: String): Long =
    if (modelKey == GLOBAL_MINI_KEY) {
        EqhoVerifiedCatalog.MULTILINGUAL_MIN_RAM_MB
    } else {
        SherpaOnnxCatalog.specForKey(modelKey)?.ramRequirementMb ?: 0L
    }

private fun fitsInRam(modelKey: String, deviceRamMb: Long): Boolean =
    deviceRamMb <= 0L || deviceRamMb >= modelRamRequirementMb(modelKey)

/**
 * Every quality this phone can offer for the language: only models whose key
 * is in [availableModelKeys] and whose RAM need fits [deviceRamMb] (unknown
 * RAM fits), STANDARD first. A single remaining option is returned alone (the
 * UI then hides the quality control); when nothing fits the list is empty.
 */
fun qualityOptionsForLanguage(
    languageCode: String,
    deviceRamMb: Long,
    availableModelKeys: Collection<String>
): List<QualityOption> {
    val available = availableModelKeys
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .toSet()
    val byQuality = LinkedHashMap<DictationQuality, String>()
    for (candidate in qualityCandidatesForLanguage(languageCode)) {
        if (candidate.modelKey in available &&
            fitsInRam(candidate.modelKey, deviceRamMb) &&
            candidate.quality !in byQuality
        ) {
            byQuality[candidate.quality] = candidate.modelKey
        }
    }
    return byQuality.entries.map { (quality, key) ->
        QualityOption(quality = quality, modelKey = key, sizeMb = modelSizeMb(key))
    }
}

/**
 * The default quality for a language: HIGH for the 12 non-English European
 * languages when their HIGH option exists on this phone, STANDARD otherwise
 * (English defaults to STANDARD = English Flash). Null when nothing fits.
 */
fun defaultQualityForLanguage(
    languageCode: String,
    deviceRamMb: Long,
    availableModelKeys: Collection<String>
): DictationQuality? {
    val options = qualityOptionsForLanguage(languageCode, deviceRamMb, availableModelKeys)
    if (options.isEmpty()) return null
    val code = languageCode.trim().lowercase(Locale.ROOT)
    val high = options.firstOrNull { it.quality == DictationQuality.HIGH }
    if (high != null && code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES) {
        return DictationQuality.HIGH
    }
    return DictationQuality.STANDARD
}

/**
 * The model key for a language + quality choice: `quality == null` means the
 * default; an asked quality that is not offered falls back to the remaining
 * option. Null when no model is available for the language on this phone.
 */
fun resolveModelKey(
    languageCode: String,
    quality: DictationQuality?,
    deviceRamMb: Long,
    availableModelKeys: Collection<String>
): String? {
    val options = qualityOptionsForLanguage(languageCode, deviceRamMb, availableModelKeys)
    if (options.isEmpty()) return null
    val asked = quality
        ?: defaultQualityForLanguage(languageCode, deviceRamMb, availableModelKeys)
        ?: return null
    return options.firstOrNull { it.quality == asked }?.modelKey
        ?: options.first().modelKey
}

/**
 * The next model to keep dictating with. It is always an installed model, or
 * null when none is: [resolvedKey] when it is installed, otherwise the current
 * one while it is still installed (dictation keeps working until the new model
 * has finished downloading), otherwise the first installed option of
 * [languageOptions] (the language's quality options, best first), otherwise null.
 */
fun nextActiveModelKey(
    currentActiveKey: String,
    resolvedKey: String?,
    installedKeys: Collection<String>,
    languageOptions: List<QualityOption> = emptyList()
): String? {
    val installed = installedKeys.map { it.trim().lowercase(Locale.ROOT) }.toSet()
    val resolved = resolvedKey?.trim()?.lowercase(Locale.ROOT)
    if (resolved != null && resolved in installed) return resolved
    val current = currentActiveKey.trim().lowercase(Locale.ROOT)
    if (current.isNotEmpty() && current in installed) return currentActiveKey.trim()
    return languageOptions.firstOrNull { it.modelKey.trim().lowercase(Locale.ROOT) in installed }?.modelKey
}

/** True when a resolved model still has to be downloaded; null/installed means no. */
fun needsDownload(resolvedKey: String?, installedKeys: Collection<String>): Boolean {
    val resolved = resolvedKey?.trim()?.lowercase(Locale.ROOT) ?: return false
    val installed = installedKeys.map { it.trim().lowercase(Locale.ROOT) }.toSet()
    return resolved !in installed
}

/** Plain-words label for the "On this phone" list; unknown keys are returned as-is. */
fun installedModelLabel(modelKey: String): String = when (modelKey.trim().lowercase(Locale.ROOT)) {
    SherpaOnnxCatalog.PARAKEET_110M_EN -> INSTALLED_MODEL_LABEL_ENGLISH_STANDARD
    SherpaOnnxCatalog.PARAKEET_TDT_V2 -> INSTALLED_MODEL_LABEL_ENGLISH_HIGH
    GLOBAL_MINI_KEY -> INSTALLED_MODEL_LABEL_MANY_STANDARD
    SherpaOnnxCatalog.PARAKEET_TDT_V3 -> INSTALLED_MODEL_LABEL_EUROPEAN_HIGH
    else -> modelKey
}
