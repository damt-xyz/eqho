package xyz.damt.eqho.ui

import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.engine.MobileModelInfo
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.theme.EqhoSeverity
import java.util.Locale

/**
 * Empirically verified Desktop + Mobile shared language and model catalog from the
 * 2026-12-06 99-language x 17-model native-speech audit (`eqho_language_and_model_final_decision.md`).
 */
object EqhoVerifiedCatalog {
    const val MULTILINGUAL_MIN_RAM_MB = 6144L

    /**
     * Exact 21 Ultra-Clean Verified Languages (<= 10.0% clean error and <= 16% stress error
     * on `large-v3-turbo-q5`, zero script or hallucination collapse).
     */
    val ULTRA_CLEAN_LANGUAGE_CODES: List<String> = listOf(
        "en", "es", "de", "it", "pt", "fr", "nl", "pl", "ru", "uk",
        "bg", "sk", "zh", "ja", "ko", "vi", "id", "ar", "tr", "ms", "fi"
    )

    val ULTRA_CLEAN_LANGUAGE_SET: Set<String> = ULTRA_CLEAN_LANGUAGE_CODES.toSet()

    /**
     * 11 languages verified clean and fast on `small-q5` CPU (<= 16% clean error).
     */
    val SMALL_Q5_CLEAN_CODES: Set<String> = setOf(
        "en", "es", "de", "it", "pt", "ru", "ja", "ko", "vi", "zh", "id"
    )

    /**
     * 10 languages in the 21 Ultra-Clean set where `small-q5` has higher error (16% to 41%)
     * and `large-v3-turbo-q5` is recommended for clean accuracy.
     */
    val SMALL_Q5_WARN_CODES: Set<String> = setOf(
        "nl", "pl", "fr", "uk", "bg", "sk", "ms", "tr", "fi", "ar"
    )

    /**
     * Pruned verified mobile Whisper models (cutting weak tiny-q5 61% error, base-q5 42% error,
     * and tiny.en-q5 from the release catalog).
     */
    val VERIFIED_MODEL_KEYS: List<String> = listOf(
        "small.en-q5",
        "base.en-q5",
        "small-q5",
        "large-v3-turbo-q5"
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
        "zh" to "Mandarin",
        "ja" to "Japanese",
        "ko" to "Korean",
        "vi" to "Vietnamese",
        "id" to "Indonesian",
        "ar" to "Arabic",
        "tr" to "Turkish",
        "ms" to "Malay",
        "fi" to "Finnish"
    )

    fun isEnglishOnlyModelKey(modelKey: String): Boolean {
        val norm = modelKey.trim().lowercase(Locale.ROOT)
        // English-only comes from the catalog's englishOnly flag first (Parakeet 110M/v2 and
        // Moonshine carry no ".en" in their keys), then the known Whisper key rules.
        SherpaOnnxCatalog.specForKey(norm)?.let { return it.englishOnly }
        return norm == "small.en-q5" || norm == "base.en-q5" || norm == "tiny.en-q5" || norm.contains(".en")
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
        key == "small.en-q5" || key == "base.en-q5" -> curated.filter { it.code.equals("en", ignoreCase = true) }
        key == "small-q5" -> curated.filter { it.code in EqhoVerifiedCatalog.SMALL_Q5_CLEAN_CODES }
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
            SherpaOnnxCatalog.PARAKEET_TDT_V3 -> "13 European languages"
            else -> "English only"
        }
    }
    return when (key) {
        "small.en-q5", "base.en-q5" -> "English only"
        "small-q5" -> "11 core languages"
        "large-v3-turbo-q5" -> "21 languages"
        else -> "Multilingual"
    }
}

/**
 * Compact inline language chip label for model title rows (`EN`, `11 lang`, `21 lang`).
 */
fun modelCompactLanguageLabel(modelKey: String): String {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    if (SherpaOnnxCatalog.isSherpaModelKey(key)) {
        return when (key) {
            SherpaOnnxCatalog.PARAKEET_TDT_V3 -> "13 lang"
            else -> "EN"
        }
    }
    return when (key) {
        "small.en-q5", "base.en-q5" -> "EN"
        "small-q5" -> "11 lang"
        "large-v3-turbo-q5" -> "21 lang"
        else -> "Multi"
    }
}

fun modelShortPerformanceCopy(modelKey: String): String = when (modelKey.trim().lowercase(Locale.ROOT)) {
    "small.en-q5" -> "Fast · Great everyday accuracy"
    "base.en-q5" -> "Fastest · Lightest on older phones"
    "small-q5" -> "Fast · Great everyday accuracy"
    "large-v3-turbo-q5" -> "Highest accuracy · All 21 languages"
    else -> "Offline speech model"
}

fun recommendedModelKeyForLanguage(languageCode: String, deviceRamMb: Long): String {
    val code = languageCode.trim().lowercase(Locale.ROOT)
    if (code == "en") {
        return when {
            deviceRamMb in 1L until 3072L -> "base.en-q5"
            else -> "small.en-q5"
        }
    }
    if (code in EqhoVerifiedCatalog.SMALL_Q5_WARN_CODES && isMultilingualRamEligible(deviceRamMb)) {
        return "large-v3-turbo-q5"
    }
    return "small-q5"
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
 * 21 Ultra-Clean Verified Languages in canonical order.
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
 * Prune the raw model catalog down to the 4 empirically verified mobile models with exact
 * Hugging Face file sizes and honest copy.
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
            key = "small.en-q5",
            name = "English Mini",
            sizeMb = 181,
            ramRequirementMb = 3584,
            recommended = recKey == "small.en-q5",
            description = "Fast · Great everyday accuracy",
            ggmlFilename = byKey["small.en-q5"]?.ggmlFilename ?: "ggml-small.en-q5_1.bin",
            downloadUrl = byKey["small.en-q5"]?.downloadUrl
                ?: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.en-q5_1.bin",
            englishOnly = true
        ),
        MobileModelInfo(
            key = "base.en-q5",
            name = "English Tiny",
            sizeMb = 56,
            ramRequirementMb = 2048,
            recommended = recKey == "base.en-q5",
            description = "Fastest · Lightest on older phones",
            ggmlFilename = byKey["base.en-q5"]?.ggmlFilename ?: "ggml-base.en-q5_1.bin",
            downloadUrl = byKey["base.en-q5"]?.downloadUrl
                ?: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin",
            englishOnly = true
        ),
        MobileModelInfo(
            key = "small-q5",
            name = "Global Mini",
            sizeMb = 181,
            ramRequirementMb = 4096,
            recommended = recKey == "small-q5",
            description = "Fast · Great everyday accuracy",
            ggmlFilename = byKey["small-q5"]?.ggmlFilename ?: "ggml-small-q5_1.bin",
            downloadUrl = byKey["small-q5"]?.downloadUrl
                ?: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
            englishOnly = false
        ),
        MobileModelInfo(
            key = "large-v3-turbo-q5",
            name = "Global Balanced",
            sizeMb = 547,
            ramRequirementMb = 6144,
            recommended = recKey == "large-v3-turbo-q5",
            description = "Highest accuracy · Best for all languages",
            ggmlFilename = byKey["large-v3-turbo-q5"]?.ggmlFilename ?: "ggml-large-v3-turbo-q5_0.bin",
            downloadUrl = byKey["large-v3-turbo-q5"]?.downloadUrl
                ?: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
            englishOnly = false
        )
    )

    // Sherpa-onnx models are offered NEXT TO the Whisper models, never recommended — but
    // ONLY when the sherpa native library is packaged/loadable in this build (hidden on
    // --no-sherpa F-Droid builds).
    val sherpaSpecs = if (includeSherpaModels) SherpaOnnxCatalog.modelSpecs() else emptyList()
    return curatedSpecs + sherpaSpecs
}

fun friendlyModelNameForKey(modelKey: String): String {
    val key = modelKey.trim().lowercase(Locale.ROOT)
    SherpaOnnxCatalog.specForKey(key)?.let { return it.name }
    return when (key) {
        "small.en-q5" -> "English Mini"
        "base.en-q5" -> "English Tiny"
        "small-q5" -> "Global Mini"
        "large-v3-turbo-q5" -> "Global Balanced"
        else -> modelKey.ifBlank { "Global Mini" }
    }
}

fun recommendedVerifiedModelKey(deviceRamMb: Long): String = when {
    deviceRamMb in 1L until 3072L -> "base.en-q5"
    deviceRamMb < EqhoVerifiedCatalog.MULTILINGUAL_MIN_RAM_MB -> "small.en-q5"
    else -> "small-q5"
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
 * - Always restricts to the 21 Ultra-Clean Verified Languages.
 * - On `< 6 GB` RAM phones, enforces English-only (`en`) so users on low-RAM phones never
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
            body = "${model.name} only transcribes English. Switch to Global Mini or Global Balanced for ${language.name}.",
            suggestSwitchModel = true
        )
    }

    // 2. Legacy pruned tiny/base multilingual models still cached on upgrading phones
    if (modelKey == "tiny-q5" || modelKey == "base-q5") {
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = "Legacy model active",
            body = "${model.name} was retired after accuracy testing. Switch to English Mini, Global Mini, or Global Balanced for clean results.",
            suggestSwitchModel = true
        )
    }

    // 3. `small-q5` paired with one of the 10 harder verified languages where `large-v3-turbo-q5` is much cleaner
    if (modelKey == "small-q5" && code in EqhoVerifiedCatalog.SMALL_Q5_WARN_CODES) {
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = "Global Balanced recommended for ${language.name}",
            body = "Global Mini has higher word errors on ${language.name}. Use Global Balanced for clean ${language.name} dictation.",
            suggestSwitchModel = true
        )
    }

    // 4. Parakeet v3 active with a language outside its 13 European languages
    if (modelKey == SherpaOnnxCatalog.PARAKEET_TDT_V3 && code !in SherpaOnnxCatalog.PARAKEET_V3_LANGUAGES) {
        return ModelLanguageWarning(
            severity = EqhoSeverity.WARNING,
            title = "Language not supported by this model",
            body = "${model.name} only transcribes its 13 European languages. Switch to Global Mini or Global Balanced for ${language.name}.",
            suggestSwitchModel = true
        )
    }

    return null
}

/**
 * Honest runtime speed and accuracy note for specific mobile models based on Desktop + phone telemetry.
 */
fun modelRuntimeNote(modelKey: String): String? = when (modelKey.trim().lowercase(Locale.ROOT)) {
    "large-v3-turbo-q5" ->
        "Best accuracy across all 21 verified languages. Heavier on phone CPU on long recordings."
    "small-q5" ->
        "Fast everyday multilingual speed across 11 core languages; use Global Balanced for NL, PL, FR, UK, BG, SK, MS, TR, FI, AR."
    "small.en-q5" ->
        "Fastest everyday English model on phone CPUs."
    else -> null
}
