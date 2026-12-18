package xyz.damt.eqho.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * EQ-H5: the Audio tab remembers its Model picker across app restarts. The
 * persisted key is restored while the model is still installed and still in the
 * catalog; otherwise the tab falls back to the current default (global active
 * model, then the engine recommendation).
 */
class TranscribeTabModelRestoreTest {

    private val catalog = setOf("small.en-q5", "small-q5", "large-v3-turbo-q5", "parakeet-v3-eu")
    private val installed = setOf("small.en-q5", "small-q5")

    @Test
    fun savedInstalledModelIsRestored() {
        assertEquals(
            "small-q5",
            initialTranscribeModelKey(
                savedKey = "small-q5",
                defaultKey = "small.en-q5",
                installedKeys = installed,
                catalogKeys = catalog
            )
        )
    }

    @Test
    fun savedModelMissingFromDiskFallsBackToTheDefault() {
        // Uninstalled after it was saved (e.g. deleted in the Models tab).
        assertEquals(
            "small.en-q5",
            initialTranscribeModelKey(
                savedKey = "large-v3-turbo-q5",
                defaultKey = "small.en-q5",
                installedKeys = installed,
                catalogKeys = catalog
            )
        )
    }

    @Test
    fun savedModelMissingFromTheCatalogFallsBackToTheDefault() {
        // Key retired from the catalog entirely.
        assertEquals(
            "small-q5",
            initialTranscribeModelKey(
                savedKey = "old-retired-model",
                defaultKey = "small-q5",
                installedKeys = installed,
                catalogKeys = catalog
            )
        )
    }

    @Test
    fun neverChosenModelUsesTheCurrentDefault() {
        assertEquals(
            "small.en-q5",
            initialTranscribeModelKey(
                savedKey = "",
                defaultKey = "small.en-q5",
                installedKeys = installed,
                catalogKeys = catalog
            )
        )
    }

    @Test
    fun blankDefaultFallsBackToTheRecommendationPassedByTheCaller() {
        // TranscribeTab passes defaultKey = activeModelKey.ifBlank { recommendedModelKey },
        // so an empty global active model restores the recommendation.
        assertEquals(
            "small-q5",
            initialTranscribeModelKey(
                savedKey = "",
                defaultKey = "small-q5",
                installedKeys = installed,
                catalogKeys = catalog
            )
        )
    }

    @Test
    fun savedKeyIsTrimmedAndCaseSensitive() {
        assertEquals(
            "small-q5",
            initialTranscribeModelKey(
                savedKey = "  small-q5  ",
                defaultKey = "small.en-q5",
                installedKeys = installed,
                catalogKeys = catalog
            )
        )
    }
}
