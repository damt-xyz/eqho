package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.trCount
import xyz.damt.eqho.i18n.languageName
import xyz.damt.eqho.i18n.tr
import xyz.damt.eqho.i18n.trIn
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.FolderModels
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.engine.TinyAsrCatalog
import xyz.damt.eqho.theme.EqhoSeverity
import java.util.Locale

/**
 * Verified mobile language and model catalog: exactly 4 models and 18 dictation
 * languages, curated from the 2026-12-06 native-speech audit and the 2026-12
 * Parakeet TDT measurements. Every language count shown in the UI derives from
 * [ULTRA_CLEAN_LANGUAGE_CODES]' size; every "European Turbo language" derives
 * from [EUROPEAN_TURBO_LANGUAGE_CODES].
 */
object EqhoVerifiedCatalog {
    /** Minimum RAM to dictate in all 18 languages (Global Mini needs 4 GB). */
    const val MULTILINGUAL_MIN_RAM_MB = 4096L

    /** European Turbo is recommended from 6 GB (or unknown RAM) upward. */
    const val EUROPEAN_TURBO_MIN_RAM_MB = 6144L

    /**
     * The 18 verified Global Mini (Whisper) dictation languages in canonical order: the
     * 13 languages Global Mini and European Turbo share, followed by the 5 extra global
     * languages. Every Global Mini language count derives from this list. European Turbo
     * also serves [PARAKEET_ONLY_LANGUAGE_CODES], which Global Mini does not offer.
     */
    val ULTRA_CLEAN_LANGUAGE_CODES: List<String> = listOf(
        "en", "es", "de", "it", "pt", "fr", "nl", "pl", "ru", "uk",
        "bg", "sk", "fi", "zh", "ja", "ko", "vi", "id"
    )

    val ULTRA_CLEAN_LANGUAGE_SET: Set<String> = ULTRA_CLEAN_LANGUAGE_CODES.toSet()

    /**
     * European Turbo languages Global Mini does not offer (cs, hr, ro): listed only in a build
     * with sherpa models (Play), derived from `SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES`.
     */
    val PARAKEET_ONLY_LANGUAGE_CODES: List<String> =
        SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.filter { it !in ULTRA_CLEAN_LANGUAGE_SET }

    /** Languages only a small TinyASR pack knows well enough. Light is their one quality. */
    val TINY_ONLY_LANGUAGE_CODES: List<String> = listOf(
        "mk", "sr", "sl", "lt", "lv", "tr", "hu", "et", "sq", "bs", "az", "th", "lo", "fa", "ur"
    )

    /** Every language the app can offer in any build: the 18 above, then the Parakeet-only and TinyASR-only ones. */
    val OFFERED_LANGUAGE_CODES: List<String> =
        ULTRA_CLEAN_LANGUAGE_CODES + PARAKEET_ONLY_LANGUAGE_CODES + TINY_ONLY_LANGUAGE_CODES

    val OFFERED_LANGUAGE_SET: Set<String> = OFFERED_LANGUAGE_CODES.toSet()

    /**
     * The 15 non-English European languages of European Turbo
     * (`SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES` minus `en`), recommended to
     * European Turbo on 6 GB+ (or unknown-RAM) phones.
     */
    val EUROPEAN_TURBO_LANGUAGE_CODES: Set<String> =
        SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES
            .filterNot { it.equals("en", ignoreCase = true) }
            .toSet()

    /**
     * 11 languages verified clean and fast on `small-q5` CPU (<= 16% clean error).
     */
    val SMALL_Q5_CLEAN_CODES: Set<String> = setOf(
        "en", "es", "de", "it", "pt", "ru", "ja", "ko", "vi", "zh", "id"
    )

    /**
     * The 7 verified European languages where `small-q5` has higher error (16% to 41%)
     * and European Turbo is recommended for clean accuracy.
     */
    val SMALL_Q5_WARN_CODES: Set<String> = setOf(
        "nl", "pl", "fr", "uk", "bg", "sk", "fi"
    )

    /**
     * Exact verified mobile model catalog (2 sherpa English models + the multilingual
     * Whisper model + European Turbo).
     */
    val VERIFIED_MODEL_KEYS: List<String> = listOf(
        "parakeet-110m-en",
        "parakeet-tdt-v2",
        "small-q5",
        "parakeet-tdt-v3"
    )

    val DEFAULT_LANGUAGE_NAMES: Map<String, String> = mapOf(
        "en" to "English",
        "es" to "Spanish",
        "de" to "German",
        "it" to "Italian",
        "pt" to "Portuguese",
        "fr" to "French",
        "nl" to "Dutch",
        "pl" to "Polish",
        "ru" to "Russian",
        "uk" to "Ukrainian",
        "bg" to "Bulgarian",
        "sk" to "Slovak",
        "fi" to "Finnish",
        "cs" to "Czech",
        "hr" to "Croatian",
        "ro" to "Romanian",
        "mk" to "Macedonian",
        "sr" to "Serbian",
        "sl" to "Slovenian",
        "lt" to "Lithuanian",
        "lv" to "Latvian",
        "tr" to "Turkish",
        "hu" to "Hungarian",
        "et" to "Estonian",
        "sq" to "Albanian",
        "bs" to "Bosnian",
        "az" to "Azerbaijani",
        "th" to "Thai",
        "lo" to "Lao",
        "fa" to "Persian",
        "ur" to "Urdu",
        "zh" to "Mandarin",
        "ja" to "Japanese",
        "ko" to "Korean",
        "vi" to "Vietnamese",
        "id" to "Indonesian"
    )

    fun isEnglishOnlyModelKey(modelKey: String): Boolean {
        val norm = modelKey.trim().lowercase(Locale.ROOT)
        // English-only comes from the catalog's englishOnly flag first (the Parakeet
        // English models carry no ".en" in their keys), then the Whisper key rule.
        FolderModels.specForKey(norm)?.let { return it.englishOnly }
        return norm.contains(".en")
    }
}

fun languageCodeTag(code: String): String =
    code.trim().uppercase(Locale.ROOT).ifBlank { "AUTO" }

fun supportedLanguagesForModel(
    modelKey: String,
    allLanguages: List<LanguageInfo>
): List<LanguageInfo> {
    val curated = curateUltraCleanLanguages(allLanguages)
    val key = modelKey.trim().lowercase(Locale.ROOT)
    return when {
        FolderModels.isFolderModelKey(key) -> {
            val spec = FolderModels.specForKey(key)
            when {
                spec != null && spec.languages.isNotEmpty() ->
                    curated.filter { it.code in spec.languages }
                else -> curated.filter { it.code.equals("en", ignoreCase = true) }
            }
        }
        // Global Mini lists its own 18 languages, never the Parakeet-only ones.
        else -> curated.filter { it.code in EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_SET }
    }
}

/**
 * English-only models show only when the language is English; models with an explicit
 * language list (Parakeet v3: 16 languages) show only for those languages.
 */
fun isModelVisibleForLanguage(model: MobileModelInfo, languageCode: String): Boolean {
    val code = languageCode.trim().lowercase(Locale.ROOT)
    if (model.languages.isNotEmpty()) return code in model.languages
    if (model.englishOnly) return code == "en"
    return true
}

/**
 * Listing rule for every model picker: a model visible for the current language is listed,
 * and an installed or currently active model is ALWAYS listed (whatever the language), so
 * upgrades never orphan an installed or in-use model from the UI.
 *
 * Exception (EQ-H7): in a build with sherpa models ([globalMiniOffered] false) Global Mini is
 * never offered; it stays listed only while it is the active model, so nobody is orphaned.
 */
fun isModelListedInUi(
    model: MobileModelInfo,
    languageCode: String,
    installed: Boolean,
    isActive: Boolean,
    globalMiniOffered: Boolean = true
): Boolean {
    if (!globalMiniOffered && model.key.trim().lowercase(Locale.ROOT) == GLOBAL_MINI_KEY) return isActive
    return isModelVisibleForLanguage(model, languageCode) || installed || isActive
}

/**
 * The models a picker or a fallback may use: all of them, except that a build with sherpa
 * models never offers Global Mini unless it is the active model ([activeModelKey]).
 */
fun offeredModels(models: List<MobileModelInfo>, activeModelKey: String): List<MobileModelInfo> {
    if (isGlobalMiniOffered(models.map { it.key })) return models
    val active = activeModelKey.trim().lowercase(Locale.ROOT)
    return models.filter {
        val key = it.key.trim().lowercase(Locale.ROOT)
        key != GLOBAL_MINI_KEY || key == active
    }
}

/**
 * True when a model picker may offer Global Mini: only in a build without sherpa models
 * (F-Droid). The Play build never offers it.
 */
fun isGlobalMiniOffered(availableModelKeys: Collection<String>): Boolean =
    !buildHasSherpaModels(availableModelKeys)

fun modelLanguageCountLabel(modelKey: String): String {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    TinyAsrCatalog.packForKey(key)?.let { return trCount(it.languages.size, "{0} language", "{0} languages") }
    if (SherpaOnnxCatalog.isSherpaModelKey(key)) {
        return when (key) {
            SherpaOnnxCatalog.PARAKEET_TDT_V3 ->
                trCount(SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.size, "{0} language", "{0} languages")
            else -> tr("English only")
        }
    }
    return when (key) {
        "small-q5" -> trCount(EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES.size, "{0} language", "{0} languages")
        else -> tr("Multilingual")
    }
}

/**
 * Compact inline language chip label for model title rows (`EN`, `TR`, `16 lang`, `18 lang`).
 */
fun modelCompactLanguageLabel(modelKey: String): String {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    TinyAsrCatalog.packForKey(key)?.let { pack ->
        return pack.languages.singleOrNull()?.uppercase(Locale.ROOT) ?: "${pack.languages.size} lang"
    }
    if (SherpaOnnxCatalog.isSherpaModelKey(key)) {
        return when (key) {
            SherpaOnnxCatalog.PARAKEET_TDT_V3 ->
                "${SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.size} lang"
            else -> "EN"
        }
    }
    return when (key) {
        "small-q5" -> "${EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES.size} lang"
        else -> "Multi"
    }
}

fun modelShortPerformanceCopy(modelKey: String): String = when (modelKey.trim().lowercase(Locale.ROOT)) {
    "small-q5" -> tr("Fast · Great everyday accuracy")
    else -> tr("Offline speech model")
}

/**
 * English recommendation of a build with sherpa models (EQ-H7): English Flash on phones under
 * 6 GB sold memory, English Turbo from 6 GB (the sold size must cover English Turbo's catalog
 * RAM need, so a change of that constant moves this line with it). Unknown memory counts as 4 GB
 * (`soldMemoryGb`), so it gets English Flash.
 */
private fun sherpaEnglishRecommendation(deviceRamMb: Long): String {
    val turboNeedMb = SherpaOnnxCatalog.specForKey(SherpaOnnxCatalog.PARAKEET_TDT_V2)?.ramRequirementMb
        ?: EqhoVerifiedCatalog.EUROPEAN_TURBO_MIN_RAM_MB
    return if (fitsSoldMemory(soldMemoryGb(deviceRamMb), turboNeedMb)) {
        SherpaOnnxCatalog.PARAKEET_TDT_V2
    } else {
        SherpaOnnxCatalog.PARAKEET_110M_EN
    }
}

/**
 * The model to recommend for a language. [availableModelKeys] is what the build offers: with
 * sherpa models in it (Play) the answer is a Parakeet model for English (Flash under 6 GB sold
 * memory, Turbo from 6 GB). Another language gets its TinyASR pack when that is the better one
 * ([TinyAsrCatalog.isFirstChoice]), when European Turbo does not know the language, or when the
 * phone has less than 6 GB; otherwise European Turbo. Without
 * them (F-Droid, or the default empty list) the old rule holds and Global Mini is the fallback.
 */
fun recommendedModelKeyForLanguage(
    languageCode: String,
    deviceRamMb: Long,
    availableModelKeys: Collection<String> = emptyList()
): String {
    val code = languageCode.trim().lowercase(Locale.ROOT)
    if (buildHasSherpaModels(availableModelKeys)) {
        val tiny = TinyAsrCatalog.packForLanguage(code)?.key?.takeIf { it in availableModelKeys }
        val turboFits = fitsSoldMemory(soldMemoryGb(deviceRamMb), EqhoVerifiedCatalog.EUROPEAN_TURBO_MIN_RAM_MB)
        return when {
            tiny != null && (TinyAsrCatalog.isFirstChoice(code) || !turboFits) -> tiny
            code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES -> SherpaOnnxCatalog.PARAKEET_TDT_V3
            else -> tiny ?: sherpaEnglishRecommendation(deviceRamMb)
        }
    }
    return when {
        code == "en" -> SherpaOnnxCatalog.PARAKEET_110M_EN
        code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES &&
            code in EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_SET ->
            if (deviceRamMb <= 0L ||
                deviceRamMb >= EqhoVerifiedCatalog.EUROPEAN_TURBO_MIN_RAM_MB
            ) {
                SherpaOnnxCatalog.PARAKEET_TDT_V3
            } else {
                GLOBAL_MINI_KEY
            }
        else -> GLOBAL_MINI_KEY
    }
}

/**
 * Resolves the installed model key to use for live dictation in [languageCode].
 *
 * Prevents silently running an English-only model when a non-English language is selected:
 * - For non-English languages: keeps [activeModelKey] only if it supports [languageCode]
 *   and is installed; otherwise picks an installed model that supports [languageCode];
 *   returns `null` when no compatible model is installed (so dictation prompts the user
 *   to download the model instead of producing garbled English).
 * - For English / blank / `"auto"`: keeps [activeModelKey] when installed, otherwise falls
 *   back to an installed model compatible with [languageCode], or `null` if none is installed.
 */
fun resolveDictationModelKeyForLanguage(
    languageCode: String,
    activeModelKey: String,
    availableModelKeys: Collection<String>,
    installedModelKeys: Collection<String>,
    deviceRamMb: Long
): String? {
    val installedByNorm = LinkedHashMap<String, String>()
    for (raw in installedModelKeys) {
        val trimmed = raw.trim()
        val norm = trimmed.lowercase(Locale.ROOT)
        if (norm.isNotEmpty() && norm !in installedByNorm) {
            installedByNorm[norm] = trimmed
        }
    }
    if (installedByNorm.isEmpty()) return null

    val code = languageCode.trim().lowercase(Locale.ROOT)
    val activeNorm = activeModelKey.trim().lowercase(Locale.ROOT)

    if (code.isBlank() || code == "auto" || code == "en") {
        if (activeNorm.isNotEmpty()) {
            installedByNorm[activeNorm]?.let { return it }
        }
        val englishOptions = qualityOptionsForLanguage("en", 0L, availableModelKeys)
        for (option in englishOptions) {
            val optNorm = option.modelKey.trim().lowercase(Locale.ROOT)
            installedByNorm[optNorm]?.let { return it }
        }
        return if (code != "en") installedByNorm.values.firstOrNull() else null
    }

    val languageOptions = qualityOptionsForLanguage(code, 0L, availableModelKeys)
    val compatibleNorms = LinkedHashSet<String>()
    for (option in languageOptions) {
        val optNorm = option.modelKey.trim().lowercase(Locale.ROOT)
        if (optNorm.isNotEmpty() && !EqhoVerifiedCatalog.isEnglishOnlyModelKey(optNorm)) {
            compatibleNorms.add(optNorm)
        }
    }
    if (code in EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_SET &&
        !EqhoVerifiedCatalog.isEnglishOnlyModelKey(GLOBAL_MINI_KEY)
    ) {
        compatibleNorms.add(GLOBAL_MINI_KEY)
    }
    // No longer offered where a small pack is better, but a phone that has it keeps working.
    if (code in SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES) compatibleNorms.add(SherpaOnnxCatalog.PARAKEET_TDT_V3)

    if (activeNorm.isNotEmpty() && activeNorm in compatibleNorms) {
        installedByNorm[activeNorm]?.let { return it }
    }

    val recommendedNorm = recommendedModelKeyForLanguage(code, deviceRamMb, availableModelKeys)
        .trim()
        .lowercase(Locale.ROOT)
    if (recommendedNorm in compatibleNorms) {
        installedByNorm[recommendedNorm]?.let { return it }
    }

    for (option in languageOptions) {
        val optNorm = option.modelKey.trim().lowercase(Locale.ROOT)
        if (optNorm in compatibleNorms) {
            installedByNorm[optNorm]?.let { return it }
        }
    }

    for (last in listOf(SherpaOnnxCatalog.PARAKEET_TDT_V3, GLOBAL_MINI_KEY)) {
        if (last in compatibleNorms) installedByNorm[last]?.let { return it }
    }

    return null
}

enum class LanguageQualityTier(val label: String) {
    VERIFIED("Verified"),
    TURBO_RECOMMENDED("Turbo best")
}

data class ModelLanguageWarning(
    val severity: EqhoSeverity,
    val title: String,
    val body: String,
    val suggestSwitchModel: Boolean
)

fun isMultilingualRamEligible(deviceRamMb: Long): Boolean =
    deviceRamMb <= 0L || deviceRamMb >= EqhoVerifiedCatalog.MULTILINGUAL_MIN_RAM_MB

/**
 * Filter any raw language list (e.g. 99 languages from Rust FFI) down to the exact
 * verified dictation languages in canonical order: the 18 Global Mini languages, then the
 * Parakeet-only ones (cs, hr, ro) and the TinyASR-only ones. Pickers drop those without a model.
 */
fun curateUltraCleanLanguages(rawLanguages: List<LanguageInfo>): List<LanguageInfo> {
    val byCode = rawLanguages.associateBy { it.code.trim().lowercase(Locale.ROOT) }
    return EqhoVerifiedCatalog.OFFERED_LANGUAGE_CODES.map { code ->
        val raw = byCode[code]
        val displayName = raw?.name?.takeIf { it.isNotBlank() }
            ?: EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[code]
            ?: code.uppercase(Locale.ROOT)
        val tierLabel = if (code in EqhoVerifiedCatalog.SMALL_Q5_CLEAN_CODES || code in EqhoVerifiedCatalog.TINY_ONLY_LANGUAGE_CODES) {
            LanguageQualityTier.VERIFIED.label
        } else {
            LanguageQualityTier.TURBO_RECOMMENDED.label
        }
        LanguageInfo(
            code = code,
            name = displayName,
            tier = tierLabel
        )
    }
}

/**
 * Normalize a saved language code so pruned languages safely migrate back to English (`en`).
 */
fun normalizeToVerifiedLanguageCode(code: String): String {
    val clean = code.trim().lowercase(Locale.ROOT)
    return if (clean in EqhoVerifiedCatalog.OFFERED_LANGUAGE_SET) clean else "en"
}

/**
 * Prune the raw model catalog down to the exact 4 verified mobile models:
 * Global Mini (Whisper) plus the three sherpa Parakeet models. Only the current
 * default model carries `recommended = true`. Global Mini stays in the data (installed
 * models, download states and saved settings still resolve it) but the pickers never offer
 * it in a build with sherpa models (see [isModelListedInUi]).
 */
fun curateVerifiedMobileModels(
    rawModels: List<MobileModelInfo>,
    deviceRamMb: Long,
    includeSherpaModels: Boolean = SherpaOnnxCatalog.isNativeLibraryPackaged()
): List<MobileModelInfo> {
    val recKey = recommendedVerifiedModelKey(deviceRamMb, includeSherpaModels)
    val byKey = rawModels.associateBy { it.key.trim().lowercase(Locale.ROOT) }

    val curatedSpecs = listOf(
        MobileModelInfo(
            key = "small-q5",
            name = "Global Mini",
            sizeMb = 181,
            ramRequirementMb = 4096,
            recommended = recKey == "small-q5",
            description = "Fast everyday dictation across many languages.",
            ggmlFilename = byKey["small-q5"]?.ggmlFilename ?: "ggml-small-q5_1.bin",
            downloadUrl = byKey["small-q5"]?.downloadUrl
                ?: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
            englishOnly = false
        )
    )

    // Sherpa-onnx models are offered NEXT TO the Whisper model; only when the sherpa
    // native library is packaged/loadable in this build (hidden on --no-sherpa
    // builds). English Flash is the default-recommended model, so its curated copy
    // carries the recommended flag.
    val sherpaSpecs = if (includeSherpaModels) {
        FolderModels.modelSpecs().map { it.copy(recommended = it.key == recKey) }
    } else {
        emptyList()
    }
    return curatedSpecs + sherpaSpecs
}

fun friendlyModelNameForKey(modelKey: String): String {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    FolderModels.specForKey(key)?.let { return it.name }
    return when (key) {
        "small-q5" -> "Global Mini"
        else -> modelKey.ifBlank {
            // A blank key means "the default": the recommended model, never Global Mini.
            SherpaOnnxCatalog.specForKey(recommendedVerifiedModelKey(0L))?.name.orEmpty()
        }
    }
}

/**
 * Default model when no dictation language is chosen. In a build with sherpa models
 * ([sherpaAvailable], the Play build) it is English Flash under 6 GB sold memory and English
 * Turbo from 6 GB (EQ-H7: Global Mini is never the default there). Without sherpa models the
 * answer is unchanged.
 */
fun recommendedVerifiedModelKey(
    deviceRamMb: Long,
    sherpaAvailable: Boolean = SherpaOnnxCatalog.isNativeLibraryPackaged()
): String =
    if (sherpaAvailable) sherpaEnglishRecommendation(deviceRamMb) else SherpaOnnxCatalog.PARAKEET_110M_EN

/**
 * Migration for settings saved by older dev builds: a model key that is no longer in
 * the catalog falls back to the recommended model for the saved language, and a
 * language that is no longer offered falls back to English (via
 * [normalizeToVerifiedLanguageCode] before this runs). Saved keys that are still in
 * the catalog are kept as-is; model files on disk are never touched.
 */
fun migrateSavedModelKey(
    savedModelKey: String,
    availableModelKeys: Collection<String>,
    languageCode: String,
    deviceRamMb: Long
): String {
    val clean = savedModelKey.trim()
    if (clean.isNotEmpty() && availableModelKeys.any { it.equals(clean, ignoreCase = true) }) {
        return clean
    }
    val recommended = recommendedModelKeyForLanguage(languageCode, deviceRamMb, availableModelKeys)
    if (availableModelKeys.any { it.equals(recommended, ignoreCase = true) }) {
        return recommended
    }
    return availableModelKeys.firstOrNull() ?: recommended
}

/** The model and quality the startup switch moves the active model to. */
data class ActiveModelSwitch(val modelKey: String, val quality: DictationQuality)

/**
 * Startup switch away from Global Mini (EQ-H7), a pure function. When the build has sherpa
 * models, the saved active model is `small-q5` and a Parakeet model for the saved language is
 * installed, the answer is the best such model (High before Light; one the phone has the
 * memory for and is not too slow for) with its quality. In every other case it is null and the
 * setting is left alone: sherpa-less build, another active model, or no installed Parakeet
 * model for the language (the phone keeps dictating with Global Mini until one is downloaded).
 */
fun startupSwitchFromGlobalMini(
    activeModelKey: String,
    languageCode: String,
    installedKeys: Collection<String>,
    availableModelKeys: Collection<String>,
    deviceRamMb: Long,
    phone: PhoneProfile? = null
): ActiveModelSwitch? {
    if (!buildHasSherpaModels(availableModelKeys)) return null
    if (activeModelKey.trim().lowercase(Locale.ROOT) != GLOBAL_MINI_KEY) return null
    val installed = installedKeys.map { it.trim().lowercase(Locale.ROOT) }.toSet()
    val candidates = qualityOptionsForLanguage(languageCode, deviceRamMb, availableModelKeys)
        .filter { option ->
            val key = option.modelKey.trim().lowercase(Locale.ROOT)
            key in installed && (phone == null || !isModelTooSlowForPhone(key, phone))
        }
    val best = candidates.firstOrNull { it.quality == DictationQuality.HIGH }
        ?: candidates.firstOrNull()
        ?: return null
    return ActiveModelSwitch(best.modelKey, best.quality)
}

fun LanguageInfo.qualityTier(): LanguageQualityTier {
    val clean = code.trim().lowercase(Locale.ROOT)
    return if (clean in EqhoVerifiedCatalog.SMALL_Q5_CLEAN_CODES) {
        LanguageQualityTier.VERIFIED
    } else {
        LanguageQualityTier.TURBO_RECOMMENDED
    }
}

/**
 * Filter languages for mobile language pickers.
 *
 * - Always restricts to the verified dictation languages (the 18 Global Mini ones, plus cs, hr
 *   and ro in a build with sherpa models).
 * - With [availableModelKeys] of a build with sherpa models (Play), only the languages that
 *   have a model in that build which fits this phone's memory are listed. The TinyASR packs need
 *   2 GB, so that is every language on nearly every phone.
 * - Without sherpa models, or with the default null: English only on `< 4 GB` RAM phones, because
 *   Global Mini is too heavy for them.
 */
fun filterLanguagesForPicker(
    languages: List<LanguageInfo>,
    query: String,
    deviceRamMb: Long = EqhoVerifiedCatalog.MULTILINGUAL_MIN_RAM_MB,
    availableModelKeys: Collection<String>? = null
): List<LanguageInfo> {
    val curated = curateUltraCleanLanguages(languages)
    val eligiblePool = if (availableModelKeys != null && buildHasSherpaModels(availableModelKeys)) {
        curated.filter { language ->
            val options = qualityOptionsForLanguage(language.code, 0L, availableModelKeys)
            options.isNotEmpty() && (language.code == "en" || deviceRamMb <= 0L ||
                options.any { fitsSoldMemory(soldMemoryGb(deviceRamMb), FolderModels.specForKey(it.modelKey)?.ramRequirementMb ?: 0L) })
        }
    } else {
        curated.filter { it.code in EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_SET }
            .filter { isMultilingualRamEligible(deviceRamMb) || it.code.equals("en", ignoreCase = true) }
    }

    val q = query.trim().lowercase(Locale.ROOT)
    if (q.isEmpty()) return eligiblePool

    return eligiblePool.filter { lang ->
        lang.code.lowercase(Locale.ROOT).contains(q) ||
            lang.name.lowercase(Locale.ROOT).contains(q) ||
                languageName(lang.code, lang.name).lowercase(Locale.ROOT).contains(q) ||
            lang.tier.lowercase(Locale.ROOT).contains(q)
    }
}

/**
 * Honest model-language suitability evaluator matching Desktop 0.9.6 (`e85a7a0`).
 * [availableModelKeys] is what the build offers; in a build with sherpa models the "switch to"
 * advice names the language's real model instead of Global Mini (default: sherpa-less).
 */
fun evaluateModelLanguageSuitability(
    language: LanguageInfo?,
    model: MobileModelInfo?,
    availableModelKeys: Collection<String> = emptyList()
): ModelLanguageWarning? {
    if (language == null || model == null) return null

    val code = language.code.trim().lowercase(Locale.ROOT)
    val isEnglish = code == "en"
    val modelKey = model.key.trim().lowercase(Locale.ROOT)

    // In a build with sherpa models (Play) Global Mini does not exist as a way out: point to the
    // model the language really has, or to nothing when it has none yet.
    val sherpaBuild = buildHasSherpaModels(availableModelKeys)
    val languageModelName = adviceQualityName(code, availableModelKeys)

    // 1. English-only model paired with a non-English language
    if (model.englishOnly && !isEnglish) {
        val way = if (sherpaBuild) languageModelName else trIn("quality", "Light")
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = tr("English-only model active"),
            body = if (way != null) {
                tr("This quality only transcribes English. Switch to {0} for {1}.", way, languageName(language.code, language.name))
            } else {
                tr("This quality only transcribes English.")
            },
            suggestSwitchModel = way != null
        )
    }

    // 2. Legacy pruned tiny/base multilingual models still cached on upgrading phones
    if (modelKey == "tiny-q5" || modelKey == "base-q5") {
        val way = if (sherpaBuild) languageModelName else trIn("quality", "Light")
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = tr("Legacy model active"),
            body = if (way != null) {
                tr("This quality was retired after accuracy testing. Switch to {0} for clean results.", way)
            } else {
                tr("This quality was retired after accuracy testing.")
            },
            suggestSwitchModel = way != null
        )
    }

    // 3. `small-q5` paired with one of the harder European languages where European Turbo is much cleaner
    if (modelKey == "small-q5" && code in EqhoVerifiedCatalog.SMALL_Q5_WARN_CODES) {
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = tr("Choose quality for {0}", languageName(language.code, language.name)),
            body = tr("Choose the recommended quality in Language for cleaner {0} dictation.", languageName(language.code, language.name)),
            suggestSwitchModel = true
        )
    }

    // 4. Parakeet v3 or a language pack active with a language it does not know
    val known = TinyAsrCatalog.packForKey(modelKey)?.languages
        ?: SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.takeIf { modelKey == SherpaOnnxCatalog.PARAKEET_TDT_V3 }
    if (known != null && code !in known) {
        val way = if (sherpaBuild) languageModelName else trIn("quality", "Light")
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = tr("Language not supported by this model"),
            body = if (way != null) {
                tr("This quality only transcribes its supported languages. Switch to {0} for {1}.", way, languageName(language.code, language.name))
            } else {
                tr("This quality only transcribes its supported languages.")
            },
            suggestSwitchModel = way != null
        )
    }

    return null
}

/** The quality to point people to: the better one of a language, for English the small one as before. */
private fun adviceQualityName(code: String, availableModelKeys: Collection<String>): String? {
    val options = qualityOptionsForLanguage(code, 0L, availableModelKeys)
    val option = if (code == "en" || TinyAsrCatalog.isFirstChoice(code)) options.firstOrNull() else options.lastOrNull()
    return option?.let { qualityForModel(it.modelKey) }
}

/**
 * One-line note for the onboarding model page: names the model the language really uses
 * (through [friendlyModelNameForKey]) when the shown model is a poor fit, else null.
 */
fun onboardingSuitabilityNote(
    language: LanguageInfo?,
    model: MobileModelInfo?,
    availableModelKeys: Collection<String> = emptyList()
): String? {
    if (language == null || model == null) return null
    if (evaluateModelLanguageSuitability(language, model, availableModelKeys) == null) return null
    val betterName = adviceQualityName(language.code.trim().lowercase(Locale.ROOT), availableModelKeys) ?: return null
    return tr("{0} gives cleaner results for {1}.", betterName, languageName(language.code, language.name))
}

/**
 * Honest runtime speed and accuracy note for specific mobile models based on Desktop + phone telemetry.
 */
fun modelRuntimeNote(modelKey: String): String? = when (modelKey.trim().lowercase(Locale.ROOT)) {
    "small-q5" ->
        "Fast everyday dictation across many languages. European languages are cleanest on European Turbo."
    else -> null
}
