package xyz.damt.eqho.ui

import xyz.damt.eqho.data.canonicalCardIds
import xyz.damt.eqho.data.canonicalQualities

/** Persisted ownership is independent of the shared files. */
data class DownloadedCard(val language: String, val quality: DictationQuality, val modelKey: String) {
    val id: String get() = "$language|${quality.token}"
    val title: String get() = "${EqhoVerifiedCatalog.DEFAULT_LANGUAGE_NAMES[language] ?: language}, ${qualityLabel(quality)}"
}

fun qualityLabel(quality: DictationQuality): String = if (quality == DictationQuality.HIGH) "High quality" else "Light"

fun resolveDownloadedCards(ids: Set<String>, available: List<String>): List<DownloadedCard> = ids.canonicalCardIds().mapNotNull { id ->
    val parts = id.split('|')
    if (parts.size != 2) return@mapNotNull null
    val quality = DictationQuality.fromToken(parts[1]) ?: return@mapNotNull null
    qualityOptionsForLanguage(parts[0], 0L, available).firstOrNull { it.quality == quality }
        ?.let { DownloadedCard(parts[0], quality, it.modelKey) }
}

fun migrateDownloadedCards(languages: List<String>, available: List<String>, installed: Set<String>): Set<String> =
    languages.flatMap { language ->
        qualityOptionsForLanguage(language, 0L, available).filter { it.modelKey in installed }
            .map { DownloadedCard(language, it.quality, it.modelKey).id }
    }.toSet()

fun lastDownloadOwner(card: DownloadedCard, cards: List<DownloadedCard>): Boolean =
    cards.none { it.id != card.id && it.modelKey == card.modelKey }

fun qualityForModel(key: String): String = if (key == xyz.damt.eqho.engine.SherpaOnnxCatalog.PARAKEET_TDT_V2) "High quality" else "Light"

fun ownedSelectionMissing(settings: xyz.damt.eqho.data.EqhoSettings, available: List<String>, resolvedKey: String? = null): Boolean {
    val options = qualityOptionsForLanguage(settings.selectedLanguageCode, 0L, available)
    val quality = options.firstOrNull { it.modelKey == resolvedKey }?.quality
        ?: options.firstOrNull { it.quality == DictationQuality.fromToken(settings.dictationQuality) }?.quality
        ?: options.firstOrNull()?.quality ?: return false
    return "${settings.selectedLanguageCode}|${quality.token}" !in settings.downloadedCards.canonicalCardIds()
}

fun reconcileDownloadedCards(
    settings: xyz.damt.eqho.data.EqhoSettings,
    available: List<String>,
    statuses: Map<String, xyz.damt.eqho.models.ModelDownloadStatus>
): xyz.damt.eqho.data.EqhoSettings {
    val canonical = settings.canonicalQualities()
    if (statuses.isEmpty()) return canonical
    val installed = statuses.filterValues { it == xyz.damt.eqho.models.ModelDownloadStatus.INSTALLED }.keys
    val pending = resolveDownloadedCards(canonical.pendingDownloadedCards, available)
    val started = canonical.startedDownloadedCards + pending.filter {
        statuses[it.modelKey] in listOf(xyz.damt.eqho.models.ModelDownloadStatus.QUEUED, xyz.damt.eqho.models.ModelDownloadStatus.DOWNLOADING)
    }.map { it.id }
    val complete = pending.filter { it.modelKey in installed }.map { it.id }.toSet()
    val ended = pending.filter { it.id in started && statuses[it.modelKey] in listOf(
        xyz.damt.eqho.models.ModelDownloadStatus.FAILED, xyz.damt.eqho.models.ModelDownloadStatus.CANCELLED)
    }.map { it.id }.toSet()
    return canonical.copy(downloadedCardsMigrated = true,
        downloadedCards = canonical.downloadedCards + complete + if (canonical.downloadedCardsMigrated) emptySet() else
            migrateDownloadedCards(listOf(canonical.selectedLanguageCode), available, installed),
        pendingDownloadedCards = canonical.pendingDownloadedCards - complete - ended,
        startedDownloadedCards = started - complete - ended)
}
