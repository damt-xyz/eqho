package xyz.damt.eqho.data

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import xyz.damt.eqho.models.ModelDownloadStatus
import xyz.damt.eqho.ui.*

class QualityMigrationTest {
    private val values = mutableMapOf<String, Any>()
    private var writes = 0

    // Exercise the production store on the JVM with an in-memory SharedPreferences backend.
    private val prefs = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(SharedPreferences::class.java, SharedPreferences.Editor::class.java)
    ) { proxy, method, args ->
        when {
            method.name == "edit" -> proxy
            method.name.startsWith("get") -> values[args!![0] as String] ?: args[1]
            method.name.startsWith("put") -> {
                val key = args!![0] as String
                val value = args[1]
                if (value == null) values.remove(key) else values[key] = value
                proxy
            }
            method.name == "apply" -> { writes++; null }
            method.name.endsWith("Listener") -> null
            else -> error(method.name)
        }
    } as SharedPreferences

    @Test fun scriptChoicesSurviveRestartAndClearIndependently() {
        val choices = mapOf("mk" to "latin-official", "zh" to "traditional")
        val initial = EqhoPreferencesStore(prefs)
        initial.updateSettings { it.copy(scriptChoices = choices) }
        initial.close()

        val restored = EqhoPreferencesStore(prefs)
        assertEquals(choices, restored.settings.value.scriptChoices)
        restored.updateSettings { it.copy(scriptChoices = it.scriptChoices - "mk") }
        restored.close()

        val remaining = EqhoPreferencesStore(prefs)
        assertEquals(choices - "mk", remaining.settings.value.scriptChoices)
        remaining.updateSettings { it.copy(scriptChoices = emptyMap()) }
        remaining.close()

        val cleared = EqhoPreferencesStore(prefs)
        assertTrue(cleared.settings.value.scriptChoices.isEmpty())
        cleared.close()
    }

    @Test fun firstOpenMigratesOnceAndSharedOwnershipSurvivesRemoval() {
        val old = mutableSetOf("de|STANDARD", "de|fast", "de|light", "fr|Fast", "en|HIGH", "xx|Future")
        values["downloaded_cards"] = old
        values["pending_downloaded_cards"] = setOf("pt|Standard", "pt|FAST")
        values["started_downloaded_cards"] = setOf("pt|fAsT")
        values["dictation_quality"] = "STANDARD"
        values["downloaded_cards_migrated"] = true
        val key = "parakeet-tdt-v3"
        values["active_model_key"] = key
        EqhoPreferencesStore(prefs).close()
        assertEquals(1, writes)
        assertEquals(6, old.size)
        assertEquals("light", values["dictation_quality"])
        assertEquals(setOf("de|light", "fr|light", "en|high", "xx|Future"), values["downloaded_cards"])
        assertEquals(setOf("pt|light"), values["pending_downloaded_cards"])
        assertEquals(setOf("pt|light"), values["started_downloaded_cards"])

        val store = EqhoPreferencesStore(prefs)
        assertEquals(1, writes)
        val current = store.settings.value
        assertTrue(current.downloadedCardsMigrated)
        assertEquals(key, current.activeModelKey)
        val cards = resolveDownloadedCards(current.downloadedCards, listOf(key))
        val german = cards.single { it.language == "de" }
        assertEquals("de|high", german.id)
        assertFalse(lastDownloadOwner(german, cards))
        store.updateSettings { it.copy(downloadedCards = withoutDownloadedCard(it.downloadedCards, german, listOf(key))) }
        assertEquals(setOf("fr|light", "en|high", "xx|Future"), values["downloaded_cards"])
        store.updateSettings { reconcileDownloadedCards(it, listOf(key), mapOf(key to ModelDownloadStatus.CANCELLED)) }
        assertEquals(setOf("fr|high", "en|high", "xx|Future"), store.settings.value.downloadedCards)
        assertTrue(store.settings.value.pendingDownloadedCards.isEmpty())
        assertTrue(store.settings.value.startedDownloadedCards.isEmpty())
        assertEquals(key, store.settings.value.activeModelKey)
        store.close()
    }

    @Test fun freshStoreDefaultsDeletedDictationsRetentionToNever() {
        val store = EqhoPreferencesStore(prefs)
        assertEquals(0, store.settings.value.historyTrashDays)
        store.close()
    }

    @Test fun updatesRoundTripLegacyHighAutoAndUnknownChoices() {
        val store = EqhoPreferencesStore(prefs)
        for ((input, expected) in listOf("HIGH" to "high", "fAsT" to "light", "" to "", "Future" to "Future")) {
            store.updateSettings { it.copy(dictationQuality = input) }
            assertEquals(expected, store.settings.value.dictationQuality)
            assertEquals(expected, values["dictation_quality"])
        }
        store.close()
    }

    @Test fun favoriteLanguagesToggleAndSurviveRestart() {
        assertEquals(setOf("cs"), toggleFavoriteLanguageCode(emptySet(), " CS "))
        assertEquals(setOf("cs", "de"), toggleFavoriteLanguageCode(setOf("cs"), "de"))
        assertEquals(setOf("de"), toggleFavoriteLanguageCode(setOf("cs", "de"), "CS"))
        assertEquals(setOf("de"), toggleFavoriteLanguageCode(setOf(" DE "), "   "))

        val store = EqhoPreferencesStore(prefs)
        assertTrue(store.settings.value.favoriteLanguageCodes.isEmpty())
        store.toggleFavoriteLanguage(" CS ")
        store.toggleFavoriteLanguage("de")
        assertEquals(setOf("cs", "de"), store.settings.value.favoriteLanguageCodes)
        store.close()

        val restored = EqhoPreferencesStore(prefs)
        assertEquals(setOf("cs", "de"), restored.settings.value.favoriteLanguageCodes)
        restored.toggleFavoriteLanguage("CS")
        assertEquals(setOf("de"), restored.settings.value.favoriteLanguageCodes)
        restored.close()

        val afterRemoval = EqhoPreferencesStore(prefs)
        assertEquals(setOf("de"), afterRemoval.settings.value.favoriteLanguageCodes)
        afterRemoval.close()
    }
}
