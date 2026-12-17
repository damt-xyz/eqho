package xyz.damt.eqho.ui.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [deriveEqhoStatus]: the single header status derivation.
 * Priority (spec section 1): Problem > Listening > Working > SetupNeeded > Ready.
 */
class EqhoStatusTest {

    private fun derive(
        mic: Boolean = true,
        installed: Boolean = true,
        progress: Float? = null,
        activeFailed: Boolean = false,
        anyFailed: Boolean = false,
        listening: Boolean = false,
        transcribing: Boolean = false
    ) = deriveEqhoStatus(
        hasMicPermission = mic,
        anyModelInstalled = installed,
        activeDownloadProgress = progress,
        activeModelDownloadFailed = activeFailed,
        anyDownloadFailed = anyFailed,
        dictationActive = listening,
        transcribingFile = transcribing
    )

    @Test
    fun `ready when setup is complete and nothing runs`() {
        assertEquals(EqhoStatus.Ready, derive())
    }

    @Test
    fun `active model failure wins over every other state`() {
        val status = derive(
            mic = false,
            installed = false,
            progress = 0.4f,
            activeFailed = true,
            anyFailed = true,
            listening = true,
            transcribing = true
        )
        assertTrue(status is EqhoStatus.Problem)
        assertEquals("Download stopped", (status as EqhoStatus.Problem).title)
        assertEquals("Retry", status.actionLabel)
    }

    @Test
    fun `failure while no model is installed is a problem`() {
        assertTrue(derive(installed = false, anyFailed = true) is EqhoStatus.Problem)
    }

    @Test
    fun `old failure of another model is ignored once a model is installed`() {
        assertEquals(EqhoStatus.Ready, derive(installed = true, anyFailed = true))
    }

    @Test
    fun `setup needed counts steps done out of two`() {
        assertEquals(
            EqhoStatus.SetupNeeded(stepsDone = 0, stepsTotal = EQHO_SETUP_STEP_COUNT),
            derive(mic = false, installed = false)
        )
        assertEquals(
            EqhoStatus.SetupNeeded(stepsDone = 1, stepsTotal = EQHO_SETUP_STEP_COUNT),
            derive(mic = true, installed = false)
        )
        assertEquals(
            EqhoStatus.SetupNeeded(stepsDone = 1, stepsTotal = EQHO_SETUP_STEP_COUNT),
            derive(mic = false, installed = true)
        )
    }

    @Test
    fun `working beats setup needed while a download runs`() {
        assertEquals(
            EqhoStatus.Working(progress = 0.5f),
            derive(installed = false, progress = 0.5f)
        )
    }

    @Test
    fun `listening beats working and setup needed`() {
        assertEquals(
            EqhoStatus.Listening,
            derive(installed = false, progress = 0.5f, listening = true, transcribing = true)
        )
    }

    @Test
    fun `working carries download progress clamped to range`() {
        assertEquals(EqhoStatus.Working(progress = 0.4f), derive(progress = 0.4f))
        assertEquals(EqhoStatus.Working(progress = 0f), derive(progress = -0.2f))
        assertEquals(EqhoStatus.Working(progress = 1f), derive(progress = 1.7f))
    }

    @Test
    fun `working with unknown progress for audio transcription`() {
        assertEquals(EqhoStatus.Working(progress = null), derive(transcribing = true))
    }
}
