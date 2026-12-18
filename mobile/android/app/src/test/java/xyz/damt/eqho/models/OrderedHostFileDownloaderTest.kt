package xyz.damt.eqho.models

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.damt.eqho.engine.ModelFileSpec
import java.io.File
import java.nio.file.Files

/**
 * Host-ordered fallback download (EQ-H4): GitHub release first, Hugging Face second.
 * A fake single-host downloader covers the fallback matrix; one test runs the real
 * resumable downloader against a local HTTP server to prove the pinned SHA-256 is
 * enforced on real bytes from both hosts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrderedHostFileDownloaderTest {

    private lateinit var tempDir: File

    private val githubUrl =
        "https://github.com/damt-xyz/eqho-models/releases/download/english-flash-v1/encoder.int8.onnx"
    private val huggingFaceUrl =
        "https://huggingface.co/punitd/sherpa-onnx-parakeet/resolve/66a4fa70643dc7ce25c9b38b2f87e1b35ddad33d/encoder.int8.onnx"
    private val pinnedSha = "450e56bd2f036fe5b6aa821865838cc5aa9d8b0106134ce9a9ba0664abe6cd10"

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("ordered-host-test-").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun spec(): ModelFileSpec = ModelFileSpec(
        filename = "encoder.int8.onnx",
        bytes = 4096L,
        sha256 = pinnedSha,
        url = githubUrl,
        fallbackUrls = listOf(huggingFaceUrl)
    )

    /**
     * Fake single-host downloader: scripts one outcome per URL, records the try order,
     * and leaves a stale `.part` behind whenever a host "fails mid-transfer" so the test
     * can assert the partial file is deleted before the next host is tried.
     */
    private class FakeSingleHost(
        private val outcomesByHost: Map<String, DownloadOutcome>,
        private val attempts: MutableList<String>
    ) : SingleHostFileDownload {
        var lastFile: ModelFileSpec? = null

        override suspend fun download(
            url: String,
            targetDir: File,
            file: ModelFileSpec,
            onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
            isCancelled: () -> Boolean
        ): DownloadOutcome {
            attempts.add(url)
            lastFile = file
            val outcome = outcomesByHost[url]
                ?: DownloadOutcome.PermanentFailure("Unexpected host requested: $url")
            if (outcome !is DownloadOutcome.Success) {
                File(targetDir, "${file.filename}.part").writeBytes(ByteArray(64))
            }
            return outcome
        }
    }

    private fun successOutcome(file: ModelFileSpec): DownloadOutcome {
        val f = File(tempDir, file.filename)
        f.writeBytes(ByteArray(file.bytes.toInt()))
        return DownloadOutcome.Success(f, file.bytes)
    }

    @Test
    fun githubSucceedsNoFallbackAttempted() = runTest {
        val attempts = mutableListOf<String>()
        val fake = FakeSingleHost(mapOf(githubUrl to successOutcome(spec())), attempts)
        val downloader = OrderedHostFileDownloader(fake)

        val outcome = downloader.download(spec(), tempDir)

        assertTrue("Outcome must be Success", outcome is DownloadOutcome.Success)
        assertEquals("Only GitHub may be contacted", listOf(githubUrl), attempts)
    }

    @Test
    fun githubHttpErrorFallsBackToHuggingFaceAndSucceeds() = runTest {
        val attempts = mutableListOf<String>()
        val spec = spec()
        val fake = FakeSingleHost(
            mapOf(
                githubUrl to DownloadOutcome.PermanentFailure("HTTP 404: Not Found"),
                huggingFaceUrl to successOutcome(spec)
            ),
            attempts
        )
        val downloader = OrderedHostFileDownloader(fake)

        val outcome = downloader.download(spec, tempDir)

        assertTrue("Outcome must be Success", outcome is DownloadOutcome.Success)
        assertEquals("GitHub must be tried before Hugging Face", listOf(githubUrl, huggingFaceUrl), attempts)
        // The failed partial file is deleted before the next host is tried.
        assertFalse("Partial from the failed host must be deleted", File(tempDir, "encoder.int8.onnx.part").exists())
    }

    @Test
    fun githubHashMismatchFallsBackToHuggingFaceAndSucceeds() = runTest {
        val attempts = mutableListOf<String>()
        val spec = spec()
        val fake = FakeSingleHost(
            mapOf(
                githubUrl to DownloadOutcome.PermanentFailure(
                    "${ModelDownloadError.IntegrityFailed}: SHA-256 mismatch for encoder.int8.onnx"
                ),
                huggingFaceUrl to successOutcome(spec)
            ),
            attempts
        )
        val downloader = OrderedHostFileDownloader(fake)

        val outcome = downloader.download(spec, tempDir)

        assertTrue("Outcome must be Success", outcome is DownloadOutcome.Success)
        assertEquals(listOf(githubUrl, huggingFaceUrl), attempts)
        assertFalse(File(tempDir, "encoder.int8.onnx.part").exists())
    }

    @Test
    fun githubNetworkErrorFallsBackToHuggingFaceAndSucceeds() = runTest {
        val attempts = mutableListOf<String>()
        val spec = spec()
        val fake = FakeSingleHost(
            mapOf(
                githubUrl to DownloadOutcome.RetryableFailure("Network error: connection reset"),
                huggingFaceUrl to successOutcome(spec)
            ),
            attempts
        )
        val downloader = OrderedHostFileDownloader(fake)

        val outcome = downloader.download(spec, tempDir)

        assertTrue("Outcome must be Success", outcome is DownloadOutcome.Success)
        assertEquals(listOf(githubUrl, huggingFaceUrl), attempts)
        assertFalse(File(tempDir, "encoder.int8.onnx.part").exists())
    }

    @Test
    fun bothHostsFailReportsTheLastFailure() = runTest {
        val attempts = mutableListOf<String>()
        val fake = FakeSingleHost(
            mapOf(
                githubUrl to DownloadOutcome.PermanentFailure("HTTP 404: Not Found"),
                huggingFaceUrl to DownloadOutcome.RetryableFailure("Network error: timeout")
            ),
            attempts
        )
        val downloader = OrderedHostFileDownloader(fake)

        val outcome = downloader.download(spec(), tempDir)

        assertTrue("Outcome must be a failure", outcome is DownloadOutcome.RetryableFailure)
        assertEquals(listOf(githubUrl, huggingFaceUrl), attempts)
        // Nothing was promoted: no final file exists.
        assertFalse(File(tempDir, "encoder.int8.onnx").exists())
    }

    @Test
    fun pinnedHashIsCarriedToEveryHostAttempt() = runTest {
        val attempts = mutableListOf<String>()
        val spec = spec()
        val mismatch = DownloadOutcome.PermanentFailure(
            "${ModelDownloadError.IntegrityFailed}: SHA-256 mismatch for encoder.int8.onnx"
        )
        val fake = FakeSingleHost(
            mapOf(
                githubUrl to mismatch,
                huggingFaceUrl to mismatch
            ),
            attempts
        )
        val downloader = OrderedHostFileDownloader(fake)

        val outcome = downloader.download(spec, tempDir)

        // Every host attempt carried the same pinned spec: filename, size and SHA-256.
        assertEquals(listOf(githubUrl, huggingFaceUrl), attempts)
        assertEquals(spec, fake.lastFile)
        assertEquals(pinnedSha, fake.lastFile!!.sha256)
        assertTrue(outcome is DownloadOutcome.PermanentFailure)
        assertTrue(
            (outcome as DownloadOutcome.PermanentFailure).reason.contains(ModelDownloadError.IntegrityFailed)
        )
    }

    @Test
    fun cancelledBeforeAnyHostContactAttemptsNothing() = runTest {
        val attempts = mutableListOf<String>()
        val fake = FakeSingleHost(emptyMap(), attempts)
        val downloader = OrderedHostFileDownloader(fake)

        val outcome = downloader.download(spec(), tempDir, isCancelled = { true })

        assertEquals(DownloadOutcome.Cancelled, outcome)
        assertEquals("No host may be contacted when already cancelled", emptyList<String>(), attempts)
    }

    @Test
    fun cancellationFromTheFirstHostNeverFallsBack() = runTest {
        val attempts = mutableListOf<String>()
        val fake = FakeSingleHost(mapOf(githubUrl to DownloadOutcome.Cancelled), attempts)
        val downloader = OrderedHostFileDownloader(fake)

        val outcome = downloader.download(spec(), tempDir)

        assertEquals(DownloadOutcome.Cancelled, outcome)
        assertEquals("A cancelled download never falls back", listOf(githubUrl), attempts)
    }

    /**
     * Real downloader against a local HTTP server: GitHub serves a wrong (hash-mismatched)
     * file, Hugging Face serves the pinned bytes. The pinned SHA-256 is enforced on both
     * hosts: the GitHub file is rejected and deleted, the Hugging Face file verifies and
     * is promoted; when both hosts serve wrong bytes nothing is ever promoted.
     */
    @Test
    fun realDownloaderEnforcesPinnedSha256OnEveryHost() = runTest {
        val payload = ByteArray(64 * 1024) { ((it + 11) % 251).toByte() }
        val probe = File(tempDir, "sha-probe")
        probe.writeBytes(payload)
        val goodSha = SherpaModelFiles.sha256Of(probe)
        probe.delete()
        val wrongPayload = ByteArray(payload.size) { 0x77.toByte() }

        val server = ResumableModelDownloaderTest.SimpleHttpServer(0)
        val attempts = mutableListOf<String>()
        try {
            val port = server.localPort
            val realDownload = SingleHostFileDownload { url, targetDir, file, onProgress, isCancelled ->
                attempts.add(url)
                ResumableModelDownloader(allowInsecureHttp = true).download(
                    url = url,
                    targetDir = targetDir,
                    ggmlFilename = file.filename,
                    expectedTotalBytes = file.bytes,
                    expectedSha256 = file.sha256,
                    onProgress = onProgress,
                    isCancelled = isCancelled
                )
            }
            val spec = ModelFileSpec(
                filename = "model-real.bin",
                bytes = payload.size.toLong(),
                sha256 = goodSha,
                url = "http://127.0.0.1:$port/github/model.bin",
                fallbackUrls = listOf("http://127.0.0.1:$port/hf/model.bin")
            )

            // GitHub serves the wrong file -> hash mismatch -> Hugging Face serves the
            // pinned bytes -> success, and the promoted file matches them exactly.
            server.handle("/github/model.bin") {
                ResumableModelDownloaderTest.SimpleHttpServer.Response(statusCode = 200, body = wrongPayload)
            }
            server.handle("/hf/model.bin") {
                ResumableModelDownloaderTest.SimpleHttpServer.Response(statusCode = 200, body = payload)
            }
            val outcome = OrderedHostFileDownloader(realDownload).download(spec, tempDir)
            assertTrue("HF fallback must repair the GitHub hash mismatch", outcome is DownloadOutcome.Success)
            val promoted = (outcome as DownloadOutcome.Success).file
            assertArrayEquals(payload, promoted.readBytes())
            assertFalse(File(tempDir, "model-real.bin.part").exists())
            assertEquals(listOf(spec.url, spec.fallbackUrls.single()), attempts)

            // Both hosts serve wrong bytes: the pinned hash rejects both, nothing promoted.
            attempts.clear()
            server.handle("/hf/model.bin") {
                ResumableModelDownloaderTest.SimpleHttpServer.Response(statusCode = 200, body = wrongPayload)
            }
            val both = OrderedHostFileDownloader(realDownload).download(
                spec.copy(filename = "model-both-wrong.bin"),
                tempDir
            )
            assertTrue("Both hosts wrong: must fail", both is DownloadOutcome.PermanentFailure)
            assertTrue(
                "Failure must be the integrity check",
                (both as DownloadOutcome.PermanentFailure).reason.contains(ModelDownloadError.IntegrityFailed)
            )
            assertFalse("No unverified file promoted", File(tempDir, "model-both-wrong.bin").exists())
            assertFalse("Corrupt partial deleted", File(tempDir, "model-both-wrong.bin.part").exists())
            assertEquals(listOf(spec.url, spec.fallbackUrls.single()), attempts)
        } finally {
            server.close()
        }
    }
}
