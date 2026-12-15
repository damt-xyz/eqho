package xyz.damt.eqho.ui.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [deriveEqhoStatus]: the single header status derivation.
 * Priority (owner decision): Problem > SetupNeeded > Listening > Working > Ready.
 */
class EqhoStatusTest {

    @Test
    fun `ready when setup is complete and nothing runs`() {
        val status = deriveEqhoStatus(
            hasMicPermission = true,
            anyModelInstalled = true,
            activeDownloadProgress = null,
            downloadFailed = false,
            dictationActive = false,
            transcribingFile = false
        )
        assertEquals(EqhoStatus.Ready, status)
    }

    @Test
    fun `problem wins over every other state`() {
        val status = deriveEqhoStatus(
            hasMicPermission = false,
            anyModelInstalled = false,
            activeDownloadProgress = 0.4f,
            downloadFailed = true,
            dictationActive = true,
            transcribingFile = true
        )
        assertTrue(status is EqhoStatus.Problem)
        assertEquals("Download stopped", (status as EqhoStatus.Problem).title)
        assertEquals("Retry", status.actionLabel)
    }

    @Test
    fun `setup needed counts steps done out of two`() {
        assertEquals(
            EqhoStatus.SetupNeeded(stepsDone = 0, stepsTotal = EQHO_SETUP_STEP_COUNT),
            deriveEqhoStatus(
                hasMicPermission = false,
                anyModelInstalled = false,
                activeDownloadProgress = null,
                downloadFailed = false,
                dictationActive = false,
                transcribingFile = false
            )
        )
        assertEquals(
            EqhoStatus.SetupNeeded(stepsDone = 1, stepsTotal = EQHO_SETUP_STEP_COUNT),
            deriveEqhoStatus(
                hasMicPermission = true,
                anyModelInstalled = false,
                activeDownloadProgress = null,
                downloadFailed = false,
                dictationActive = false,
                transcribingFile = false
            )
        )
        assertEquals(
            EqhoStatus.SetupNeeded(stepsDone = 1, stepsTotal = EQHO_SETUP_STEP_COUNT),
            deriveEqhoStatus(
                hasMicPermission = false,
                anyModelInstalled = true,
                activeDownloadProgress = null,
                downloadFailed = false,
                dictationActive = false,
                transcribingFile = false
            )
        )
    }

    @Test
    fun `setup needed beats listening and working`() {
        val status = deriveEqhoStatus(
            hasMicPermission = true,
            anyModelInstalled = false,
            activeDownloadProgress = 0.5f,
            downloadFailed = false,
            dictationActive = true,
            transcribingFile = false
        )
        assertEquals(EqhoStatus.SetupNeeded(stepsDone = 1, stepsTotal = EQHO_SETUP_STEP_COUNT), status)
    }

    @Test
    fun `listening beats working when setup is complete`() {
        val status = deriveEqhoStatus(
            hasMicPermission = true,
            anyModelInstalled = true,
            activeDownloadProgress = 0.5f,
            downloadFailed = false,
            dictationActive = true,
            transcribingFile = true
        )
        assertEquals(EqhoStatus.Listening, status)
    }

    @Test
    fun `working carries download progress clamped to range`() {
        assertEquals(
            EqhoStatus.Working(progress = 0.4f),
            deriveEqhoStatus(
                hasMicPermission = true,
                anyModelInstalled = true,
                activeDownloadProgress = 0.4f,
                downloadFailed = false,
                dictationActive = false,
                transcribingFile = false
            )
        )
        assertEquals(
            EqhoStatus.Working(progress = 0f),
            deriveEqhoStatus(
                hasMicPermission = true,
                anyModelInstalled = true,
                activeDownloadProgress = -0.2f,
                downloadFailed = false,
                dictationActive = false,
                transcribingFile = false
            )
        )
        assertEquals(
            EqhoStatus.Working(progress = 1f),
            deriveEqhoStatus(
                hasMicPermission = true,
                anyModelInstalled = true,
                activeDownloadProgress = 1.7f,
                downloadFailed = false,
                dictationActive = false,
                transcribingFile = false
            )
        )
    }

    @Test
    fun `working with unknown progress for audio transcription`() {
        val status = deriveEqhoStatus(
            hasMicPermission = true,
            anyModelInstalled = true,
            activeDownloadProgress = null,
            downloadFailed = false,
            dictationActive = false,
            transcribingFile = true
        )
        assertEquals(EqhoStatus.Working(progress = null), status)
    }

    @Test
    fun `both setup steps done means no setup needed state`() {
        val status = deriveEqhoStatus(
            hasMicPermission = true,
            anyModelInstalled = true,
            activeDownloadProgress = null,
            downloadFailed = false,
            dictationActive = false,
            transcribingFile = false
        )
        assertTrue(status !is EqhoStatus.SetupNeeded)
    }
}
