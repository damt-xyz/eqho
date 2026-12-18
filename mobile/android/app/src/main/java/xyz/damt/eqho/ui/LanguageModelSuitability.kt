package xyz.damt.eqho.ui

import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog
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
     * Single source of truth for the exact 18 verified dictation languages in
     * canonical order: the 13 European Turbo languages followed by the 5 extra
     * global languages. Removing a language here removes it everywhere.
     */
    val ULTRA_CLEAN_LANGUAGE_CODES: List<String> = listOf(
        "en", "es", "de", "it", "pt", "fr", "nl", "pl", "ru", "uk",
        "bg", "sk", "fi", "zh", "ja", "ko", "vi", "id"
    )

    val ULTRA_CLEAN_LANGUAGE_SET: Set<String> = ULTRA_CLEAN_LANGUAGE_CODES.toSet()

    /**
     * The 12 non-English European languages of European Turbo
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
        SherpaOnnxCatalog.specForKey(norm)?.let { return it.englishOnly }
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
        SherpaOnnxCatalog.isSherpaModelKey(key) -> {
            val spec = SherpaOnnxCatalog.specForKey(key)
            when {
                spec != null && spec.languages.isNotEmpty() ->
                    curated.filter { it.code in spec.languages }
                else -> curated.filter { it.code.equals("en", ignoreCase = true) }
            }
        }
        else -> curated
    }
}

/**
 * English-only models show only when the language is English; models with an explicit
 * language list (Parakeet v3: 13 European languages) show only for those languages.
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
 */
fun isModelListedInUi(
    model: MobileModelInfo,
    languageCode: String,
    installed: Boolean,
    isActive: Boolean
): Boolean =
    isModelVisibleForLanguage(model, languageCode) || installed || isActive

fun modelLanguageCountLabel(modelKey: String): String {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    if (SherpaOnnxCatalog.isSherpaModelKey(key)) {
        return when (key) {
            SherpaOnnxCatalog.PARAKEET_TDT_V3 ->
                "${SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES.size} European languages"
            else -> "English only"
        }
    }
    return when (key) {
        "small-q5" -> "${EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES.size} languages"
        else -> "Multilingual"
    }
}

/**
 * Compact inline language chip label for model title rows (`EN`, `13 lang`, `18 lang`).
 */
fun modelCompactLanguageLabel(modelKey: String): String {
    val key = modelKey.trim().lowercase(Locale.ROOT)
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
    "small-q5" -> "Fast · Great everyday accuracy"
    else -> "Offline speech model"
}

fun recommendedModelKeyForLanguage(languageCode: String, deviceRamMb: Long): String {
    val code = languageCode.trim().lowercase(Locale.ROOT)
    return when {
        code == "en" -> SherpaOnnxCatalog.PARAKEET_110M_EN
        code in EqhoVerifiedCatalog.EUROPEAN_TURBO_LANGUAGE_CODES ->
            if (deviceRamMb <= 0L ||
                deviceRamMb >= EqhoVerifiedCatalog.EUROPEAN_TURBO_MIN_RAM_MB
            ) {
                SherpaOnnxCatalog.PARAKEET_TDT_V3
            } else {
                "small-q5"
            }
        else -> "small-q5"
    }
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
 * 18 verified dictation languages in canonical order.
 */
fun curateUltraCleanLanguages(rawLanguages: List<LanguageInfo>): List<LanguageInfo> {
    val byCode = rawLanguages.associateBy { it.code.trim().lowercase(Locale.ROOT) }
    return EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_CODES.map { code ->
        val raw = byCode[code]
        val displayName = raw?.name?.takeIf { it.isNotBlank() }
            ?: EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[code]
            ?: code.uppercase(Locale.ROOT)
        val tierLabel = if (code in EqhoVerifiedCatalog.SMALL_Q5_CLEAN_CODES) {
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
    return if (clean in EqhoVerifiedCatalog.ULTRA_CLEAN_LANGUAGE_SET) clean else "en"
}

/**
 * Prune the raw model catalog down to the exact 4 verified mobile models:
 * Global Mini (Whisper) plus the three sherpa Parakeet models. Only the current
 * default model carries `recommended = true`; English Turbo is never recommended.
 */
fun curateVerifiedMobileModels(
    rawModels: List<MobileModelInfo>,
    deviceRamMb: Long,
    includeSherpaModels: Boolean = SherpaOnnxCatalog.isNativeLibraryPackaged()
): List<MobileModelInfo> {
    val recKey = recommendedVerifiedModelKey(deviceRamMb)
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
    // native library is packaged/loadable in this build (hidden on --no-sherpa F-Droid
    // builds). English Flash is the default-recommended model, so its curated copy
    // carries the recommended flag.
    val sherpaSpecs = if (includeSherpaModels) {
        SherpaOnnxCatalog.modelSpecs().map { it.copy(recommended = it.key == recKey) }
    } else {
        emptyList()
    }
    return curatedSpecs + sherpaSpecs
}

fun friendlyModelNameForKey(modelKey: String): String {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    SherpaOnnxCatalog.specForKey(key)?.let { return it.name }
    return when (key) {
        "small-q5" -> "Global Mini"
        else -> modelKey.ifBlank { "Global Mini" }
    }
}

/**
 * Default model when no dictation language is chosen: English Flash.
 */
fun recommendedVerifiedModelKey(deviceRamMb: Long): String =
    SherpaOnnxCatalog.PARAKEET_110M_EN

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
    val recommended = recommendedModelKeyForLanguage(languageCode, deviceRamMb)
    if (availableModelKeys.any { it.equals(recommended, ignoreCase = true) }) {
        return recommended
    }
    return availableModelKeys.firstOrNull() ?: recommended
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
 * - Always restricts to the 18 verified dictation languages.
 * - On `< 4 GB` RAM phones, enforces English-only (`en`) so users on low-RAM phones never
 *   get pushed into heavy multilingual models or weak accuracy.
 */
fun filterLanguagesForPicker(
    languages: List<LanguageInfo>,
    query: String,
    deviceRamMb: Long = EqhoVerifiedCatalog.MULTILINGUAL_MIN_RAM_MB
): List<LanguageInfo> {
    val curated = curateUltraCleanLanguages(languages)
    val eligiblePool = if (isMultilingualRamEligible(deviceRamMb)) {
        curated
    } else {
        curated.filter { it.code.equals("en", ignoreCase = true) }
    }

    val q = query.trim().lowercase(Locale.ROOT)
    if (q.isEmpty()) return eligiblePool

    return eligiblePool.filter { lang ->
        lang.code.lowercase(Locale.ROOT).contains(q) ||
            lang.name.lowercase(Locale.ROOT).contains(q) ||
            lang.tier.lowercase(Locale.ROOT).contains(q)
    }
}

/**
 * Honest model-language suitability evaluator matching Desktop 0.9.6 (`e85a7a0`).
 */
fun evaluateModelLanguageSuitability(
    language: LanguageInfo?,
    model: MobileModelInfo?
): ModelLanguageWarning? {
    if (language == null || model == null) return null

    val code = language.code.trim().lowercase(Locale.ROOT)
    val isEnglish = code == "en"
    val modelKey = model.key.trim().lowercase(Locale.ROOT)

    // 1. English-only model paired with a non-English language
    if (model.englishOnly && !isEnglish) {
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = "English-only model active",
            body = "${model.name} only transcribes English. Switch to Global Mini for ${language.name}.",
            suggestSwitchModel = true
        )
    }

    // 2. Legacy pruned tiny/base multilingual models still cached on upgrading phones
    if (modelKey == "tiny-q5" || modelKey == "base-q5") {
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = "Legacy model active",
            body = "${model.name} was retired after accuracy testing. Switch to Global Mini for clean results.",
            suggestSwitchModel = true
        )
    }

    // 3. `small-q5` paired with one of the harder European languages where European Turbo is much cleaner
    if (modelKey == "small-q5" && code in EqhoVerifiedCatalog.SMALL_Q5_WARN_CODES) {
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = "European Turbo recommended for ${language.name}",
            body = "Global Mini has higher word errors on ${language.name}. Use European Turbo for clean ${language.name} dictation.",
            suggestSwitchModel = true
        )
    }

    // 4. Parakeet v3 active with a language outside its 13 European languages
    if (modelKey == SherpaOnnxCatalog.PARAKEET_TDT_V3 && code !in SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES) {
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = "Language not supported by this model",
            body = "${model.name} only transcribes its European languages. Switch to Global Mini for ${language.name}.",
            suggestSwitchModel = true
        )
    }

    return null
}

/**
 * Honest runtime speed and accuracy note for specific mobile models based on Desktop + phone telemetry.
 */
fun modelRuntimeNote(modelKey: String): String? = when (modelKey.trim().lowercase(Locale.ROOT)) {
    "small-q5" ->
        "Fast everyday dictation across many languages. European languages are cleanest on European Turbo."
    else -> null
}
