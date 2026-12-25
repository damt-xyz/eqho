package xyz.damt.eqho.ui

import xyz.damt.eqho.i18n.languageName
import xyz.damt.eqho.i18n.trIn
import xyz.damt.eqho.data.canonicalCardIds
import xyz.damt.eqho.data.canonicalQualities
import xyz.damt.eqho.engine.SherpaOnnxCatalog
import xyz.damt.eqho.engine.TinyAsrCatalog

/** Persisted ownership is independent of the shared files. */
data class DownloadedCard(val language: String, val quality: DictationQuality, val modelKey: String) {
    val id: String get() = "$language|${quality.token}"
    val title: String get() = "${EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[language]?.let { languageName(language, it) } ?: language}, ${qualityLabel(quality)}"
}

fun qualityLabel(quality: DictationQuality): String = if (quality == DictationQuality.HIGH) trIn("quality", "High quality") else trIn("quality", "Light")

/**
 * Matches a saved quality against a language's available options, upgrading legacy
 * `"<lang>|light"` entries (saved by builds 29/30 for single-model European languages)
 * when the language's only option is now [DictationQuality.HIGH].
 */
private fun matchingQualityOption(
    language: String,
    quality: DictationQuality,
    available: List<String>
): QualityOption? {
    val options = qualityOptionsForLanguage(language, 0L, available)
    return options.firstOrNull { it.quality == quality }
        ?: options.singleOrNull { quality == DictationQuality.STANDARD && it.quality == DictationQuality.HIGH }
}

private fun upgradeLegacyCardIds(ids: Set<String>, available: List<String>): Set<String> =
    ids.canonicalCardIds().mapTo(linkedSetOf()) { id ->
        val parts = id.split('|')
        if (parts.size != 2) return@mapTo id
        val quality = DictationQuality.fromToken(parts[1]) ?: return@mapTo id
        val option = matchingQualityOption(parts[0], quality, available) ?: return@mapTo id
        "${parts[0]}|${option.quality.token}"
    }

fun resolveDownloadedCards(ids: Set<String>, available: List<String>): List<DownloadedCard> =
    ids.canonicalCardIds().mapNotNull { id ->
        val parts = id.split('|')
        if (parts.size != 2) return@mapNotNull null
        val quality = DictationQuality.fromToken(parts[1]) ?: return@mapNotNull null
        matchingQualityOption(parts[0], quality, available)
            ?.let { DownloadedCard(parts[0], it.quality, it.modelKey) }
    }.distinctBy { it.id }

fun withoutDownloadedCard(ids: Set<String>, card: DownloadedCard, available: List<String>): Set<String> =
    ids.filterNot { id ->
        resolveDownloadedCards(setOf(id), available).any { it.id == card.id }
    }.toSet()

fun migrateDownloadedCards(languages: List<String>, available: List<String>, installed: Set<String>): Set<String> =
    languages.flatMap { language ->
        qualityOptionsForLanguage(language, 0L, available).filter { it.modelKey in installed }
            .map { DownloadedCard(language, it.quality, it.modelKey).id }
    }.toSet()

fun lastDownloadOwner(card: DownloadedCard, cards: List<DownloadedCard>): Boolean =
    cards.none { it.id != card.id && it.modelKey == card.modelKey }

private fun downloadedCardLanguageName(language: String): String =
    (EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[language] ?: EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[language.lowercase()])
        ?.let { languageName(language.lowercase(), it) }
        ?: language

fun sharedLanguageNamesForCard(card: DownloadedCard, ownedCards: List<DownloadedCard>): List<String> =
    ownedCards
        .filter { it.modelKey == card.modelKey && it.id != card.id }
        .map { downloadedCardLanguageName(it.language) }
        .distinct()
        .sorted()

fun allSharedLanguageNamesForCard(card: DownloadedCard, ownedCards: List<DownloadedCard>): List<String> =
    (ownedCards.filter { it.modelKey == card.modelKey } + card)
        .map { downloadedCardLanguageName(it.language) }
        .distinct()
        .sorted()

fun qualityForModel(key: String): String = qualityLabel(dictationQualityForModelKey(key))

internal fun dictationQualityForModelKey(modelKey: String): DictationQuality =
    if (modelKey.equals(SherpaOnnxCatalog.PARAKEET_TDT_V2, ignoreCase = true) ||
        modelKey.equals(SherpaOnnxCatalog.PARAKEET_TDT_V3, ignoreCase = true) ||
        TinyAsrCatalog.packForKey(modelKey)?.mostAccurate == true
    ) {
        DictationQuality.HIGH
    } else {
        DictationQuality.STANDARD
    }

fun ownedSelectionMissing(settings: xyz.damt.eqho.data.EqhoSettings, available: List<String>, resolvedKey: String? = null): Boolean {
    val options = qualityOptionsForLanguage(settings.selectedLanguageCode, 0L, available)
    val quality = options.firstOrNull { it.modelKey == resolvedKey }?.quality
        ?: options.firstOrNull { it.quality == DictationQuality.fromToken(settings.dictationQuality) }?.quality
        ?: options.firstOrNull()?.quality ?: return false
    val owned = settings.downloadedCards.canonicalCardIds()
    if ("${settings.selectedLanguageCode}|${quality.token}" in owned) return false
    if (options.size == 1 && options[0].quality == DictationQuality.HIGH) {
        return "${settings.selectedLanguageCode}|${DictationQuality.STANDARD.token}" !in owned
    }
    return true
}

fun reconcileDownloadedCards(
    settings: xyz.damt.eqho.data.EqhoSettings,
    available: List<String>,
    statuses: Map<String, xyz.damt.eqho.models.ModelDownloadStatus>
): xyz.damt.eqho.data.EqhoSettings {
    val canonical = settings.canonicalQualities()
    if (statuses.isEmpty()) return canonical
    val downloaded = upgradeLegacyCardIds(canonical.downloadedCards, available)
    val pendingIds = upgradeLegacyCardIds(canonical.pendingDownloadedCards, available)
    val startedIds = upgradeLegacyCardIds(canonical.startedDownloadedCards, available)
    val installed = statuses.filterValues { it == xyz.damt.eqho.models.ModelDownloadStatus.INSTALLED }.keys
    val pending = resolveDownloadedCards(pendingIds, available)
    val started = startedIds + pending.filter {
        statuses[it.modelKey] in listOf(xyz.damt.eqho.models.ModelDownloadStatus.QUEUED, xyz.damt.eqho.models.ModelDownloadStatus.DOWNLOADING)
    }.map { it.id }
    val complete = pending.filter { it.modelKey in installed }.map { it.id }.toSet()
    val ended = pending.filter { it.id in started && statuses[it.modelKey] in listOf(
        xyz.damt.eqho.models.ModelDownloadStatus.FAILED, xyz.damt.eqho.models.ModelDownloadStatus.CANCELLED)
    }.map { it.id }.toSet()
    return canonical.copy(
        downloadedCardsMigrated = true,
        downloadedCards = downloaded + complete + if (canonical.downloadedCardsMigrated) emptySet() else
            migrateDownloadedCards(listOf(canonical.selectedLanguageCode), available, installed),
        pendingDownloadedCards = pendingIds - complete - ended,
        startedDownloadedCards = started - complete - ended
    )
}
