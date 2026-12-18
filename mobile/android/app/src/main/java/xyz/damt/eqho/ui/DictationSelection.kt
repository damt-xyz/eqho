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
 * The next model to keep dictating with: [resolvedKey] when it is installed,
 * otherwise the current one stays active until the new model has finished
 * downloading.
 */
fun nextActiveModelKey(
    currentActiveKey: String,
    resolvedKey: String?,
    installedKeys: Collection<String>
): String {
    val resolved = resolvedKey?.trim()?.lowercase(Locale.ROOT) ?: return currentActiveKey
    val installed = installedKeys.map { it.trim().lowercase(Locale.ROOT) }.toSet()
    return if (resolved in installed) resolved else currentActiveKey
}

/** True when a resolved model still has to be downloaded; null/installed means no. */
fun needsDownload(resolvedKey: String?, installedKeys: Collection<String>): Boolean {
    val resolved = resolvedKey?.trim()?.lowercase(Locale.ROOT) ?: return false
    val installed = installedKeys.map { it.trim().lowercase(Locale.ROOT) }.toSet()
    return resolved !in installed
}

enum class LanguageQualityWord {
    EXCELLENT,
    VERY_GOOD,
    GOOD,
    BASIC
}

/**
 * Clean word error rate (percent wrong) per verified dictation language, measured
 * on FLEURS, 60 clips, on 2026-12-18 (the model measured for that language is the
 * one behind its quality options: English Turbo for `en`, European Turbo for the
 * 12 non-English European languages and `fi`, Global Mini for the rest).
 * Bands: Excellent up to 6%, Very good up to 12%, Good up to 16%, Basic above 16%.
 */
private val LANGUAGE_CLEAN_WER: Map<String, Double> = mapOf(
    "en" to 4.8,
    "es" to 3.7,
    "de" to 5.3,
    "it" to 2.5,
    "pt" to 4.7,
    "fr" to 5.3,
    "ru" to 6.7,
    "nl" to 8.1,
    "pl" to 9.6,
    "uk" to 6.7,
    "sk" to 10.0,
    "bg" to 12.0,
    "fi" to 13.3,
    "zh" to 12.7,
    "ja" to 14.8,
    "ko" to 7.1,
    "vi" to 24.5,
    "id" to 19.1
)

/**
 * The quality word shown next to a language, derived from its measured clean
 * word error rate (see [LANGUAGE_CLEAN_WER]). Null for a language that is not
 * verified.
 */
fun languageQualityWord(languageCode: String): LanguageQualityWord? {
    val wer = LANGUAGE_CLEAN_WER[languageCode.trim().lowercase(Locale.ROOT)] ?: return null
    return when {
        wer <= 6.0 -> LanguageQualityWord.EXCELLENT
        wer <= 12.0 -> LanguageQualityWord.VERY_GOOD
        wer <= 16.0 -> LanguageQualityWord.GOOD
        else -> LanguageQualityWord.BASIC
    }
}

/** Plain-words label for the "On this phone" list; unknown keys are returned as-is. */
fun installedModelLabel(modelKey: String): String = when (modelKey.trim().lowercase(Locale.ROOT)) {
    SherpaOnnxCatalog.PARAKEET_110M_EN -> INSTALLED_MODEL_LABEL_ENGLISH_STANDARD
    SherpaOnnxCatalog.PARAKEET_TDT_V2 -> INSTALLED_MODEL_LABEL_ENGLISH_HIGH
    GLOBAL_MINI_KEY -> INSTALLED_MODEL_LABEL_MANY_STANDARD
    SherpaOnnxCatalog.PARAKEET_TDT_V3 -> INSTALLED_MODEL_LABEL_EUROPEAN_HIGH
    else -> modelKey
}
