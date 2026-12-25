package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.languageName
import xyz.damt.eqho.i18n.tr
import xyz.damt.eqho.engine.FolderModels
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.engine.TinyAsrCatalog
import xyz.damt.eqho.engine.TinyPack
import java.util.Locale

/**
 * Pure selection logic behind the Language tab (EQ-H2A): which dictation
 * qualities exist for a language on this phone, which one is the default, and
 * which model file the choice resolves to. No Compose, no Android classes.
 *
 * Model facts come from the verified catalog: sizes and RAM needs of the
 * sherpa models and TinyASR packs from [FolderModels], Global Mini's from the curated
 * mobile catalog (`curateVerifiedMobileModels`). A model whose key is not in
 * `availableModelKeys` (a build without the sherpa native library, e.g.
 * `--no-sherpa` builds) is never offered; `deviceRamMb <= 0` means unknown
 * RAM and counts as fitting.
 */
enum class DictationQuality(val token: String) {
    STANDARD("light"),
    HIGH("high");

    companion object {
        fun fromToken(value: String): DictationQuality? = when (value.trim().lowercase(Locale.ROOT)) {
            "standard", "fast", STANDARD.token -> STANDARD
            HIGH.token -> HIGH
            else -> null
        }
    }
}

data class QualityOption(
    val quality: DictationQuality,
    val modelKey: String,
    val sizeMb: Int
)

/** Plain-words labels for the "On this phone" list (a later task moves them to resources). */
val INSTALLED_MODEL_LABEL_ENGLISH_STANDARD: String get() = tr("English, Light")
val INSTALLED_MODEL_LABEL_ENGLISH_HIGH: String get() = tr("English, High quality")
val INSTALLED_MODEL_LABEL_MANY_STANDARD: String get() = tr("Many languages, Light")
val INSTALLED_MODEL_LABEL_EUROPEAN_HIGH: String get() = tr("European languages, High quality")

/** Global Mini (Whisper small) model key; the only non-sherpa verified model. */
internal const val GLOBAL_MINI_KEY = "small-q5"

/**
 * True when this build ships the sherpa (Parakeet) models: at least one of their keys is in
 * [availableModelKeys]. The Play build has them; a `--no-sherpa` build has none, and
 * there Global Mini (Whisper small) stays the only engine. In a build with sherpa models Global
 * Mini is never offered, recommended or defaulted (EQ-H7: it needs about 2.4 times the recording
 * length on a OnePlus 8T, the Parakeet models about 0.1 times).
 */
fun buildHasSherpaModels(availableModelKeys: Collection<String>): Boolean =
    availableModelKeys.any { it.trim().lowercase(Locale.ROOT) in SherpaOnnxCatalog.SHERPA_MODEL_KEYS }

/** Curated Global Mini download size in MB (`curateVerifiedMobileModels`). */
private const val GLOBAL_MINI_SIZE_MB = 181

private data class QualityCandidate(
    val quality: DictationQuality,
    val modelKey: String
)

/**
 * The models a language can use, best-first within each quality.
 *
 * Build with sherpa models (Play): English gets English Flash (Light) and English Turbo
 * (High). Every other language gets its TinyASR pack: as High quality where it makes fewer
 * mistakes than European Turbo ([TinyAsrCatalog], European Turbo then only steps in when a build
 * has no pack), otherwise as Light next to European Turbo (High), or alone when European Turbo does
 * not know the language. Global Mini is never a candidate there.
 *
 * Build without sherpa models (F-Droid): the old candidates, Global Mini first. English falls
 * back to Global Mini because `migrateSavedModelKey` already lands English users on it.
 */
private fun qualityCandidatesForLanguage(
    languageCode: String,
    sherpaBuild: Boolean
): List<QualityCandidate> {
    val code = languageCode.trim().lowercase(Locale.ROOT)
    if (sherpaBuild) {
        return when {
            code == "en" -> listOf(
                QualityCandidate(DictationQuality.STANDARD, SherpaOnnxCatalog.PARAKEET_110M_EN),
                QualityCandidate(DictationQuality.HIGH, SherpaOnnxCatalog.PARAKEET_TDT_V2)
            )
            else -> {
                val tiny = TinyAsrCatalog.packForLanguage(code)
                val turbo = QualityCandidate(DictationQuality.HIGH, SherpaOnnxCatalog.PARAKEET_TDT_V3)
                    .takeIf { code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES }
                when {
                    tiny == null -> listOfNotNull(turbo)
                    // A big download that makes more mistakes is no choice worth showing.
                    tiny.mostAccurate -> listOfNotNull(QualityCandidate(DictationQuality.HIGH, tiny.key), turbo)
                    else -> listOfNotNull(QualityCandidate(DictationQuality.STANDARD, tiny.key), turbo)
                }
            }
        }
    }
    return when {
        code == "en" -> listOf(
            QualityCandidate(DictationQuality.STANDARD, SherpaOnnxCatalog.PARAKEET_110M_EN),
            QualityCandidate(DictationQuality.HIGH, SherpaOnnxCatalog.PARAKEET_TDT_V2),
            QualityCandidate(DictationQuality.STANDARD, GLOBAL_MINI_KEY)
        )
        code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES &&
            code in EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_SET -> listOf(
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
        FolderModels.specForKey(modelKey)?.sizeMb?.toInt() ?: 0
    }

private fun modelRamRequirementMb(modelKey: String): Long =
    if (modelKey == GLOBAL_MINI_KEY) {
        EqhoVerifiedCatalog.MULTILINGUAL_MIN_RAM_MB
    } else {
        FolderModels.specForKey(modelKey)?.ramRequirementMb ?: 0L
    }

private fun fitsInRam(modelKey: String, deviceRamMb: Long): Boolean =
    deviceRamMb <= 0L || deviceRamMb >= modelRamRequirementMb(modelKey)

/**
 * Every quality this phone can offer for the language: only models whose key
 * is in [availableModelKeys] and whose RAM need fits [deviceRamMb] (unknown
 * RAM fits), STANDARD first. A single remaining option is returned alone (the
 * UI then hides the quality control); when nothing fits the list is empty. In a build with
 * sherpa models a language without any model has no option, so the language sheet does not list it.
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
    for (candidate in qualityCandidatesForLanguage(languageCode, buildHasSherpaModels(available))) {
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
 * The default quality for a language: HIGH for the non-English European languages when their
 * HIGH option exists on this phone (in a build with sherpa models European Turbo is their one
 * HIGH option), STANDARD otherwise. In a build with sherpa models the default is the quality of
 * `recommendedModelKeyForLanguage` (English: STANDARD = Flash under 6 GB sold memory, HIGH =
 * Turbo from 6 GB; European languages: HIGH). Null when nothing fits.
 */
fun defaultQualityForLanguage(
    languageCode: String,
    deviceRamMb: Long,
    availableModelKeys: Collection<String>
): DictationQuality? {
    val options = qualityOptionsForLanguage(languageCode, deviceRamMb, availableModelKeys)
    if (options.isEmpty()) return null
    val code = languageCode.trim().lowercase(Locale.ROOT)
    // Build with sherpa models: the default is the quality of the recommended model (English
    // Flash under 6 GB sold memory, English Turbo from 6 GB), so the card the first run
    // downloads and activates is the card the Language tab shows as chosen.
    if (buildHasSherpaModels(availableModelKeys)) {
        val recommended = recommendedModelKeyForLanguage(code, deviceRamMb, availableModelKeys)
        options.firstOrNull { it.modelKey.equals(recommended, ignoreCase = true) }?.let { return it.quality }
    }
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
    else -> TinyAsrCatalog.packForKey(modelKey)?.let { "${packLanguageNames(it)}, ${qualityForModel(it.key)}" } ?: modelKey
}

/** The languages of a pack for people: "Croatian, Bulgarian". */
internal fun packLanguageNames(pack: TinyPack): String =
    pack.languages.map { languageName(it, EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[it] ?: it) }.sorted().joinToString(", ")
