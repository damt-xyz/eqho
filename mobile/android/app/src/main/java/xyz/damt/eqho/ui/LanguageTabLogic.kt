package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.languageName
import xyz.damt.eqho.engine.LanguageInfo
import xyz.damt.eqho.models.ModelDownloadProgress
import xyz.damt.eqho.models.ModelDownloadStatus
import java.util.Locale

/**
 * Pure logic behind the Language tab (EQ-H2B): the own-names table, the language rows of the
 * sheet, the state of each quality card, which notification box (if any) is shown, and the
 * debug-only state override. No Compose and no Android classes, so it is unit tested.
 */

// ------------------------------------------------------------------ own names

/** Own (native) language names keyed by language code. A missing code falls back to the English name. */
val LANGUAGE_OWN_NAMES: Map<String, String> = mapOf(
    "en" to "English",
    "es" to "Español",
    "de" to "Deutsch",
    "it" to "Italiano",
    "pt" to "Português",
    "fr" to "Français",
    "nl" to "Nederlands",
    "pl" to "Polski",
    "ru" to "Русский",
    "uk" to "Українська",
    "sk" to "Slovenčina",
    "bg" to "Български",
    "hr" to "Hrvatski",
    "cs" to "Čeština",
    "fi" to "Suomi",
    "ro" to "Română",
    "mk" to "Македонски",
    "sr" to "Srpski",
    "sl" to "Slovenščina",
    "lt" to "Lietuvių",
    "lv" to "Latviešu",
    "et" to "Eesti",
    "hu" to "Magyar",
    "sv" to "Svenska",
    "da" to "Dansk",
    "el" to "Ελληνικά",
    "zh" to "中文",
    "ja" to "日本語",
    "ko" to "한국어",
    "vi" to "Tiếng Việt",
    "th" to "ไทย",
    "id" to "Bahasa Indonesia",
    "hi" to "हिन्दी",
    "bn" to "বাংলা",
    "ur" to "اردو",
    "ar" to "العربية",
    "tr" to "Türkçe",
    "sq" to "Shqip",
    "bs" to "Bosanski",
    "az" to "Azərbaycanca",
    "lo" to "ລາວ",
    "fa" to "فارسی",
    "mr" to "मराठी",
    "ta" to "தமிழ்",
    "te" to "తెలుగు"
)

fun languageOwnName(code: String, englishName: String): String {
    val clean = code.trim().lowercase(Locale.ROOT)
    return LANGUAGE_OWN_NAMES[clean]
        ?: englishName.trim().ifEmpty { clean.uppercase(Locale.ROOT) }
}

// ------------------------------------------------------------ sold memory sizes

/** The smallest sold memory size (GB) that covers [requirementMb] (6144 MB gives 6). */
fun soldGbForRequirementMb(requirementMb: Long): Int =
    SOLD_MEMORY_SIZES_GB.firstOrNull { it * 1024L >= requirementMb } ?: SOLD_MEMORY_SIZES_GB.last()

/** The sold size just under [gb] (at least the smallest sold size). */
fun soldGbBelow(gb: Int): Int =
    SOLD_MEMORY_SIZES_GB.lastOrNull { it < gb } ?: SOLD_MEMORY_SIZES_GB.first()

fun fitsSoldMemory(soldGb: Int, requirementMb: Long): Boolean = soldGb * 1024L >= requirementMb

// -------------------------------------------------------------- language rows

data class LanguageRow(
    val code: String,
    val ownName: String,
    /** English name, only when it differs from the own name. */
    val englishName: String?,
    val canRun: Boolean,
    /** Sold size (GB) the language needs; shown as `Needs N GB RAM` when [canRun] is false. */
    val ramNeedGb: Int
)

/**
 * One row per verified language that has at least one model in this build. The languages and
 * the models behind them come from `EqhoVerifiedCatalog` through `qualityOptionsForLanguage`;
 * nothing is hard-coded here. A language can run when its smallest model fits the sold memory.
 */
fun buildLanguageRows(
    languages: List<LanguageInfo>,
    availableModelKeys: Collection<String>,
    ramNeedMbByKey: Map<String, Long>,
    soldGb: Int
): List<LanguageRow> = languages.mapNotNull { language ->
    val options = qualityOptionsForLanguage(language.code, 0L, availableModelKeys)
    if (options.isEmpty()) return@mapNotNull null
    val needMb = options.minOf { ramNeedMbByKey[it.modelKey] ?: 0L }
    val ownName = languageOwnName(language.code, language.name)
    LanguageRow(
        code = language.code,
        ownName = ownName,
        englishName = languageName(language.code, language.name).trim().takeIf { it.isNotEmpty() && !it.equals(ownName, ignoreCase = true) },
        canRun = fitsSoldMemory(soldGb, needMb),
        ramNeedGb = soldGbForRequirementMb(needMb)
    )
}

fun filterLanguageRows(rows: List<LanguageRow>, query: String): List<LanguageRow> {
    val q = query.trim().lowercase(Locale.ROOT)
    if (q.isEmpty()) return rows
    return rows.filter {
        it.ownName.lowercase(Locale.ROOT).contains(q) ||
            (it.englishName?.lowercase(Locale.ROOT)?.contains(q) == true) ||
            it.code.lowercase(Locale.ROOT).contains(q) ||
            // Listed as "Mandarin", but most people look for "Chinese".
            (it.code == "zh" && "chinese".startsWith(q))
    }
}

/**
 * Pins favorite items at the top while preserving the relative order within favorites and
 * within non-favorites. Matching is case-insensitive and whitespace-trimmed.
 */
fun <T> sortWithFavoritesFirst(
    items: List<T>,
    favoriteCodes: Set<String>,
    codeOf: (T) -> String
): List<T> {
    if (favoriteCodes.isEmpty() || items.size <= 1) return items
    val favorites = favoriteCodes.mapTo(HashSet()) { it.trim().lowercase(Locale.ROOT) }
    val (pinned, rest) = items.partition { codeOf(it).trim().lowercase(Locale.ROOT) in favorites }
    return if (pinned.isEmpty() || rest.isEmpty()) items else pinned + rest
}

// ------------------------------------------------------------- debug override

/** The states the debug override can force on the selected card (debug builds only). */
enum class DebugState { NEED, BUSY, SPACE, RAM, STOPPED, READY, SLOW }

data class DebugOverride(val state: DebugState, val percent: Int = 0)

const val DEBUG_STATE_EXTRA = "eqho_debug_state"

/**
 * Parses the `eqho_debug_state` intent extra (`need`, `busy:42`, `space`, `ram`, `stopped`,
 * `ready`, `slow`). Always null unless [isDebugBuild]; the caller passes `BuildConfig.DEBUG`,
 * so a release build never honours the extra.
 */
fun parseDebugState(raw: String?, isDebugBuild: Boolean): DebugOverride? {
    if (!isDebugBuild || raw == null) return null
    val parts = raw.trim().lowercase(Locale.ROOT).split(':', limit = 2)
    return when (parts[0]) {
        "need" -> DebugOverride(DebugState.NEED)
        "busy" -> DebugOverride(DebugState.BUSY, parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 100) ?: 42)
        "space" -> DebugOverride(DebugState.SPACE)
        "ram" -> DebugOverride(DebugState.RAM)
        "stopped" -> DebugOverride(DebugState.STOPPED)
        "ready" -> DebugOverride(DebugState.READY)
        "slow" -> DebugOverride(DebugState.SLOW)
        else -> null
    }
}

// ------------------------------------------------------------ card resolver

enum class CardKind {
    /** Not chosen, not on the phone. */
    IDLE,
    /** Not chosen, stored on the phone. */
    IDLE_DOWNLOADED,
    /** Chosen, the model still has to be downloaded. */
    CHOSEN_NEEDS_DOWNLOAD,
    DOWNLOADING,
    /** Chosen, installed and the model dictation uses. */
    ACTIVE_READY,
    /** Chosen, but not usable: see [CardUi.error]. */
    ERROR,
    /** Not chosen and the phone is below its requirements (memory or speed): see [CardUi.error]. */
    UNAVAILABLE
}

enum class CardError { STORAGE, RAM, SLOW, STOPPED }

enum class NoticeKind { NEED_DOWNLOAD, DOWNLOADING, STORAGE, RAM, READY, SLOW, STOPPED }

data class CardUi(
    val option: QualityOption,
    val chosen: Boolean,
    val kind: CardKind,
    val error: CardError? = null,
    /** Sold size (GB) the model needs. */
    val ramNeedGb: Int = 0,
    val progressPercent: Int = 0,
    /** True before the first byte arrived (the ring rotates). */
    val indeterminate: Boolean = false
)

/** The numbers the notification texts show. */
data class NoticeData(
    val needMb: Int = 0,
    val freeMb: Int = 0,
    val downloadedMb: Int = 0,
    val totalMb: Int = 0,
    val percent: Int = 0,
    val needGb: Int = 0,
    val haveGb: Int = 0,
    /** For the slow box: the blocked card is not Light and the language has a Light option. */
    val standardAvailable: Boolean = false
)

data class LanguageTabInput(
    val languageCode: String,
    /** `EqhoSettings.dictationQuality`; blank means the default. */
    val storedQuality: String,
    val availableModelKeys: Collection<String>,
    val installedKeys: Collection<String>,
    val downloads: Map<String, ModelDownloadProgress>,
    /** Free storage in bytes; negative when unknown. */
    val freeStorageBytes: Long,
    /** Sold memory size in GB (`soldMemoryGb`), never the raw reading. */
    val soldMemoryGb: Int,
    /** CPU cores and highest clock in MHz; 0 when unknown (unknown is allowed). */
    val cpuCores: Int = 0,
    val maxCpuMhz: Int = 0,
    val ramNeedMbByKey: Map<String, Long>,
    /** The model dictation uses now. */
    val activeKey: String,
    /** A model whose download just finished (the ready box is shown once for it). */
    val readyKey: String? = null,
    val debug: DebugOverride? = null
)

data class LanguageTabState(
    val cards: List<CardUi>,
    val chosen: CardUi?,
    val notice: NoticeKind?,
    val noticeData: NoticeData
)

private const val BYTES_PER_MB = 1024L * 1024L

private fun norm(key: String) = key.trim().lowercase(Locale.ROOT)

/**
 * The card the dictation language + stored quality resolve to. The cards come from
 * `qualityOptionsForLanguage` with unknown memory (so a phone with too little memory still
 * gets the card, in the error state); the default quality uses the sold memory size.
 */
fun chosenOptionFor(
    languageCode: String,
    storedQuality: String,
    soldMemoryMb: Long,
    availableModelKeys: Collection<String>,
    ramNeedMbByKey: Map<String, Long> = emptyMap(),
    phone: PhoneProfile? = null
): QualityOption? {
    val options = qualityOptionsForLanguage(languageCode, 0L, availableModelKeys)
    if (options.isEmpty()) return null
    val asked = DictationQuality.fromToken(storedQuality)
    options.firstOrNull { it.quality == asked }?.let { return it }
    val default = defaultQualityForLanguage(languageCode, soldMemoryMb, availableModelKeys)
    val defaultOption = options.firstOrNull { it.quality == default } ?: options.first()
    // The default never lands on a card this phone is not allowed to use (when another one is).
    if (phone != null &&
        modelBlockedReason(defaultOption.modelKey, ramNeedMbByKey[defaultOption.modelKey] ?: 0L, phone) != null
    ) {
        options.firstOrNull {
            modelBlockedReason(it.modelKey, ramNeedMbByKey[it.modelKey] ?: 0L, phone) == null
        }?.let { return it }
    }
    return defaultOption
}

/**
 * The card a newly chosen language starts on: its default when that is on the phone, else one that
 * is, so nobody is asked for a big download while a small model is ready. Default when none is.
 */
fun firstOptionForLanguage(
    languageCode: String,
    soldMemoryMb: Long,
    availableModelKeys: Collection<String>,
    installedModelKeys: Collection<String>,
    ramNeedMbByKey: Map<String, Long>,
    phone: PhoneProfile
): QualityOption? {
    val default = chosenOptionFor(languageCode, "", soldMemoryMb, availableModelKeys, ramNeedMbByKey, phone)
    val installed = installedModelKeys.map(::norm).toSet()
    if (default == null || norm(default.modelKey) in installed) return default
    return qualityOptionsForLanguage(languageCode, 0L, availableModelKeys).firstOrNull {
        norm(it.modelKey) in installed &&
            modelBlockedReason(it.modelKey, ramNeedMbByKey[it.modelKey] ?: 0L, phone) == null
    } ?: default
}

/**
 * Why a model must not be used on this phone: not enough memory first (the "needs more RAM"
 * box), then not fast enough (the "slow on this phone" box, spec based, see
 * [MODEL_SPEED_REQUIREMENTS]). Null when the phone may use it.
 */
fun modelBlockedReason(modelKey: String, ramNeedMb: Long, phone: PhoneProfile): CardError? = when {
    !fitsSoldMemory(phone.soldRamGb, ramNeedMb) -> CardError.RAM
    isModelTooSlowForPhone(modelKey, phone) -> CardError.SLOW
    else -> null
}

/** The state of every card of the language and the notification box, if any. */
fun resolveLanguageTab(input: LanguageTabInput): LanguageTabState {
    val options = qualityOptionsForLanguage(input.languageCode, 0L, input.availableModelKeys)
    val phone = PhoneProfile(input.soldMemoryGb, input.cpuCores, input.maxCpuMhz)
    val chosenOption = chosenOptionFor(
        input.languageCode,
        input.storedQuality,
        input.soldMemoryGb * 1024L,
        input.availableModelKeys,
        input.ramNeedMbByKey,
        phone
    ) ?: return LanguageTabState(emptyList(), null, null, NoticeData())
    // The "Light works well here" line of the slow box only makes sense when a Light card
    // OTHER than the blocked one exists (a European language has European Turbo as its only,
    // Light, card, so there is nothing to point to).
    fun otherStandardExists(blocked: QualityOption?) =
        options.any { it.quality == DictationQuality.STANDARD && it != blocked }
    val installed = input.installedKeys.map(::norm).toSet()
    val activeKey = norm(input.activeKey)

    var noticeData = NoticeData()
    var notice: NoticeKind? = null

    val cards = options.map { option ->
        val key = norm(option.modelKey)
        val chosen = option == chosenOption
        val needMb = input.ramNeedMbByKey[option.modelKey] ?: 0L
        val blocked = modelBlockedReason(option.modelKey, needMb, phone)
        val needGb = soldGbForRequirementMb(needMb)
        val progress = input.downloads[option.modelKey]
        val isInstalled = key in installed
        val base = CardUi(option = option, chosen = chosen, kind = CardKind.IDLE, ramNeedGb = needGb)

        if (!chosen) {
            return@map when {
                isInstalled && blocked == null -> base.copy(kind = CardKind.IDLE_DOWNLOADED)
                blocked != null -> base.copy(kind = CardKind.UNAVAILABLE, error = blocked)
                else -> base
            }
        }

        val freeMb = if (input.freeStorageBytes < 0L) -1 else (input.freeStorageBytes / BYTES_PER_MB).toInt()
        val downloading = progress?.status == ModelDownloadStatus.DOWNLOADING ||
            progress?.status == ModelDownloadStatus.QUEUED
        // FAILED stays until the model is installed; CANCELLED and NOT_INSTALLED need a download.
        val failed = progress?.status == ModelDownloadStatus.FAILED
        val storageShort = input.freeStorageBytes >= 0L &&
            input.freeStorageBytes < option.sizeMb * BYTES_PER_MB

        val card = when {
            // Not enough memory, then not fast enough: the model is blocked (no download, no switch).
            blocked != null -> base.copy(kind = CardKind.ERROR, error = blocked)
            isInstalled ->
                if (key == activeKey) base.copy(kind = CardKind.ACTIVE_READY)
                else base.copy(kind = CardKind.IDLE_DOWNLOADED)
            downloading -> {
                val total = progress?.totalBytes ?: 0L
                val done = progress?.downloadedBytes ?: 0L
                val percent = (progress?.progressPercent ?: 0).coerceIn(0, 100)
                base.copy(
                    kind = CardKind.DOWNLOADING,
                    progressPercent = percent,
                    indeterminate = progress?.status == ModelDownloadStatus.QUEUED || done <= 0L
                ).also {
                    noticeData = NoticeData(
                        downloadedMb = (done / BYTES_PER_MB).toInt(),
                        totalMb = if (total > 0L) (total / BYTES_PER_MB).toInt() else option.sizeMb,
                        percent = percent
                    )
                }
            }
            failed -> base.copy(kind = CardKind.ERROR, error = CardError.STOPPED)
            storageShort -> base.copy(kind = CardKind.ERROR, error = CardError.STORAGE)
            else -> base.copy(kind = CardKind.CHOSEN_NEEDS_DOWNLOAD)
        }

        notice = when (card.kind) {
            CardKind.DOWNLOADING -> NoticeKind.DOWNLOADING
            CardKind.CHOSEN_NEEDS_DOWNLOAD -> NoticeKind.NEED_DOWNLOAD
            CardKind.ERROR -> when (card.error) {
                CardError.RAM -> NoticeKind.RAM
                CardError.SLOW -> NoticeKind.SLOW
                CardError.STORAGE -> NoticeKind.STORAGE
                else -> NoticeKind.STOPPED
            }
            CardKind.ACTIVE_READY ->
                if (input.readyKey != null && norm(input.readyKey) == key) NoticeKind.READY else null
            else -> null
        }
        if (card.kind == CardKind.ERROR && card.error == CardError.RAM) {
            noticeData = NoticeData(needGb = needGb, haveGb = input.soldMemoryGb)
        } else if (card.kind == CardKind.ERROR && card.error == CardError.SLOW) {
            noticeData = NoticeData(standardAvailable = otherStandardExists(option))
        } else if (card.kind == CardKind.ERROR && card.error == CardError.STORAGE) {
            noticeData = NoticeData(needMb = option.sizeMb, freeMb = freeMb.coerceAtLeast(0))
        }
        card
    }

    var chosenCard = cards.firstOrNull { it.chosen }
    input.debug?.let { debug ->
        chosenCard?.let { card ->
            val forced = applyDebugOverride(
                card, debug, input.soldMemoryGb, input.ramNeedMbByKey, otherStandardExists(card.option)
            )
            chosenCard = forced.first
            notice = forced.second
            noticeData = forced.third
        }
    }
    val finalCards = cards.map { if (it.chosen) chosenCard ?: it else it }
    return LanguageTabState(finalCards, chosenCard, notice, noticeData)
}

/** Forces [debug] on the chosen card: the new card, the notification kind and its numbers. */
private fun applyDebugOverride(
    card: CardUi,
    debug: DebugOverride,
    soldGb: Int,
    ramNeedMbByKey: Map<String, Long>,
    hasStandard: Boolean
): Triple<CardUi, NoticeKind?, NoticeData> {
    val sizeMb = card.option.sizeMb
    return when (debug.state) {
        DebugState.NEED -> Triple(
            card.copy(kind = CardKind.CHOSEN_NEEDS_DOWNLOAD, error = null),
            NoticeKind.NEED_DOWNLOAD,
            NoticeData()
        )
        DebugState.BUSY -> Triple(
            card.copy(
                kind = CardKind.DOWNLOADING,
                error = null,
                progressPercent = debug.percent,
                indeterminate = debug.percent <= 0
            ),
            NoticeKind.DOWNLOADING,
            NoticeData(
                downloadedMb = sizeMb * debug.percent / 100,
                totalMb = sizeMb,
                percent = debug.percent
            )
        )
        DebugState.SPACE -> Triple(
            card.copy(kind = CardKind.ERROR, error = CardError.STORAGE),
            NoticeKind.STORAGE,
            NoticeData(needMb = sizeMb, freeMb = sizeMb / 2)
        )
        DebugState.RAM -> {
            val needGb = soldGbForRequirementMb(ramNeedMbByKey[card.option.modelKey] ?: 0L)
            Triple(
                card.copy(kind = CardKind.ERROR, error = CardError.RAM, ramNeedGb = needGb),
                NoticeKind.RAM,
                NoticeData(needGb = needGb, haveGb = soldGbBelow(needGb))
            )
        }
        DebugState.SLOW -> Triple(
            card.copy(kind = CardKind.ERROR, error = CardError.SLOW),
            NoticeKind.SLOW,
            NoticeData(standardAvailable = hasStandard && card.option.quality != DictationQuality.STANDARD)
        )
        DebugState.STOPPED -> Triple(
            card.copy(kind = CardKind.ERROR, error = CardError.STOPPED),
            NoticeKind.STOPPED,
            NoticeData()
        )
        DebugState.READY -> Triple(
            card.copy(kind = CardKind.ACTIVE_READY, error = null),
            NoticeKind.READY,
            NoticeData()
        )
    }
}

// -------------------------------------------------------------- download handover

data class InstallHandover(
    /** The model to make active now, or null for no change. */
    val switchTo: String?,
    /** True when the "ready" box is shown once for the resolved model. */
    val showReady: Boolean
)

/**
 * After a download finished: the active model switches by itself, but only when the newly
 * installed model is still what the current language and quality resolve to (a download the
 * user abandoned must not take over dictation).
 */
fun handoverAfterInstall(
    newlyInstalledKeys: Collection<String>,
    resolvedKey: String?,
    activeKey: String
): InstallHandover {
    val resolved = resolvedKey?.let(::norm) ?: return InstallHandover(null, false)
    if (newlyInstalledKeys.none { norm(it) == resolved }) return InstallHandover(null, false)
    return InstallHandover(
        switchTo = if (norm(activeKey) == resolved) null else resolvedKey,
        showReady = true
    )
}

/**
 * The model to make active when the tab opens or the chosen language and quality change:
 * [resolvedKey] when it is installed, not blocked on this phone, not the active model already,
 * and no model outside the chosen language ([languageModelKeys]) is still downloading
 * ([downloadingKeys]). Otherwise null (no change). Never returns a model that is not installed.
 */
fun autoActivateKey(
    resolvedKey: String?,
    activeKey: String,
    installedKeys: Collection<String>,
    downloadingKeys: Collection<String>,
    languageModelKeys: Collection<String>,
    blocked: Boolean = false
): String? {
    val resolved = resolvedKey?.let(::norm)?.takeIf { it.isNotEmpty() } ?: return null
    if (blocked) return null
    val installed = installedKeys.firstOrNull { norm(it) == resolved } ?: return null
    if (norm(activeKey) == resolved) return null
    val own = languageModelKeys.map(::norm).toSet()
    if (downloadingKeys.any { norm(it) !in own }) return null
    return installed.trim()
}

// ---------------------------------------------------------- notification title

/** Splits a title template around its `{0}` card-name placeholder (prefix, suffix). */
fun splitTitleTemplate(template: String): Pair<String, String> {
    val index = template.indexOf("{0}")
    if (index < 0) return template to ""
    return template.substring(0, index) to template.substring(index + 3)
}

/** Animations run only when the system animation scale is above zero ("remove animations" = 0). */
fun animationsEnabledFor(animatorScale: Float): Boolean = animatorScale > 0f
