package xyz.damt.eqho.audio

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The job that keeps Eqho awake lasts exactly as long as its recording. */
@OptIn(ExperimentalCoroutinesApi::class)
class RunningRecordingsTest {

    @Test
    fun jobLastsAsLongAsTheRecording() = runTest {
        RunningRecordings.begin("a")
        val job = async { RunningRecordings.awaitEnd("a") }
        runCurrent()
        assertFalse(job.isCompleted)

        RunningRecordings.end("a")
        assertTrue(job.await())
        assertTrue("A job that starts late has nothing to wait for", RunningRecordings.awaitEnd("a"))
    }

    @Test
    fun endOfACanceledRecordingLeavesTheNextOneAlone() = runTest {
        RunningRecordings.begin("a")
        RunningRecordings.begin("b")
        val job = async { RunningRecordings.awaitEnd("b") }
        RunningRecordings.end("a")
        runCurrent()
        assertFalse(job.isCompleted)
        RunningRecordings.end("b")
        assertTrue(job.await())
    }

    @Test
    fun recordingOfAClosedProcessIsReported() = runTest {
        assertFalse(RunningRecordings.awaitEnd("from before"))
    }
}
