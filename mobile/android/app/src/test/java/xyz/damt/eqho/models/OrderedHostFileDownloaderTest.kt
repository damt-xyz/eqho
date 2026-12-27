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
        "https://huggingface.co/example/sherpa-onnx-parakeet/resolve/66a4fa70643dc7ce25c9b38b2f87e1b35ddad33d/encoder.int8.onnx"
    private val pinnedSha = "450e56bd2f036fe5b6aa821865838cc5aa9d8b0106134ce9a9ba0664abe6cd10"

    private val noSleep: suspend (Long) -> Unit = {}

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
        val downloader = OrderedHostFileDownloader(fake, noSleep)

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
        val downloader = OrderedHostFileDownloader(fake, noSleep)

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
        val downloader = OrderedHostFileDownloader(fake, noSleep)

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
        val downloader = OrderedHostFileDownloader(fake, noSleep)

        val outcome = downloader.download(spec, tempDir)

        assertTrue("Outcome must be Success", outcome is DownloadOutcome.Success)
        assertEquals(
            "A retryable failure is retried 3 times on the same host before the fallback",
            listOf(githubUrl, githubUrl, githubUrl, huggingFaceUrl),
            attempts
        )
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
        val downloader = OrderedHostFileDownloader(fake, noSleep)

        val outcome = downloader.download(spec(), tempDir)

        assertTrue("Outcome must be a failure", outcome is DownloadOutcome.RetryableFailure)
        assertEquals(listOf(githubUrl, huggingFaceUrl, huggingFaceUrl, huggingFaceUrl), attempts)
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
        val downloader = OrderedHostFileDownloader(fake, noSleep)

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
        val downloader = OrderedHostFileDownloader(fake, noSleep)

        val outcome = downloader.download(spec(), tempDir, isCancelled = { true })

        assertEquals(DownloadOutcome.Cancelled, outcome)
        assertEquals("No host may be contacted when already cancelled", emptyList<String>(), attempts)
    }

    @Test
    fun cancellationFromTheFirstHostNeverFallsBack() = runTest {
        val attempts = mutableListOf<String>()
        val fake = FakeSingleHost(mapOf(githubUrl to DownloadOutcome.Cancelled), attempts)
        val downloader = OrderedHostFileDownloader(fake, noSleep)

        val outcome = downloader.download(spec(), tempDir)

        assertEquals(DownloadOutcome.Cancelled, outcome)
        assertEquals("A cancelled download never falls back", listOf(githubUrl), attempts)
    }

    // ---- retry / resume / sidecar behaviour (EQ-H4B) ----

    /** Scripted per-URL steps; each step may write bytes to the `.part` before returning. */
    private class ScriptedHost : SingleHostFileDownload {
        val attempts = mutableListOf<String>()
        val steps = mutableMapOf<String, ArrayDeque<(File, ModelFileSpec) -> DownloadOutcome>>()

        fun on(url: String, step: (File, ModelFileSpec) -> DownloadOutcome) {
            steps.getOrPut(url) { ArrayDeque() }.addLast(step)
        }

        override suspend fun download(
            url: String,
            targetDir: File,
            file: ModelFileSpec,
            onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
            isCancelled: () -> Boolean
        ): DownloadOutcome {
            attempts.add(url)
            val queue = steps[url]
            val step = queue?.removeFirstOrNull()
                ?: return DownloadOutcome.PermanentFailure("Unscripted call: $url")
            return step(targetDir, file)
        }
    }

    private fun part() = File(tempDir, "encoder.int8.onnx.part")
    private fun sidecar() = File(tempDir, "encoder.int8.onnx.part.host")

    @Test
    fun dropOnFirstHostResumesPartialOnRetryAndNeverCallsFallback() = runTest {
        val spec = spec()
        val host = ScriptedHost()
        host.on(githubUrl) { dir, _ ->
            File(dir, "encoder.int8.onnx.part").writeBytes(ByteArray(600))
            DownloadOutcome.RetryableFailure("Network error: connection reset")
        }
        host.on(githubUrl) { dir, f ->
            // The partial from the dropped attempt must still be here (resume, not restart).
            assertEquals(600L, File(dir, "encoder.int8.onnx.part").length())
            File(dir, "encoder.int8.onnx.part").delete()
            File(dir, f.filename).writeBytes(ByteArray(f.bytes.toInt()))
            DownloadOutcome.Success(File(dir, f.filename), f.bytes)
        }
        val sleeps = mutableListOf<Long>()
        val outcome = OrderedHostFileDownloader(host, { sleeps.add(it) }).download(spec, tempDir)

        assertTrue(outcome is DownloadOutcome.Success)
        assertEquals(listOf(githubUrl, githubUrl), host.attempts)
        assertFalse("Sidecar removed on success", sidecar().exists())
        assertEquals("Backoff of 2 s was waited (in slices)", 2_000L, sleeps.sum())
    }

    @Test
    fun backoffIsTwoThenFiveSeconds() = runTest {
        val host = ScriptedHost()
        repeat(3) { host.on(githubUrl) { _, _ -> DownloadOutcome.RetryableFailure("HTTP 503") } }
        host.on(huggingFaceUrl) { _, _ -> DownloadOutcome.PermanentFailure("HTTP 404") }
        val sleeps = mutableListOf<Long>()
        OrderedHostFileDownloader(host, { sleeps.add(it) }).download(spec(), tempDir)
        assertEquals(7_000L, sleeps.sum())
    }

    @Test
    fun retriesExhaustedFallbackStartsFromZeroAndPartIsGone() = runTest {
        val spec = spec()
        val host = ScriptedHost()
        repeat(3) {
            host.on(githubUrl) { dir, _ ->
                File(dir, "encoder.int8.onnx.part").appendBytes(ByteArray(100))
                DownloadOutcome.RetryableFailure("Network error: timeout")
            }
        }
        host.on(huggingFaceUrl) { dir, f ->
            assertFalse("Fallback must start from byte 0", File(dir, "encoder.int8.onnx.part").exists())
            File(dir, f.filename).writeBytes(ByteArray(f.bytes.toInt()))
            DownloadOutcome.Success(File(dir, f.filename), f.bytes)
        }
        val outcome = OrderedHostFileDownloader(host, noSleep).download(spec, tempDir)

        assertTrue(outcome is DownloadOutcome.Success)
        assertEquals(listOf(githubUrl, githubUrl, githubUrl, huggingFaceUrl), host.attempts)
        assertFalse(part().exists())
        assertFalse(sidecar().exists())
    }

    @Test
    fun integrityFailureGoesStraightToFallbackWithoutRetry() = runTest {
        val host = ScriptedHost()
        host.on(githubUrl) { dir, _ ->
            File(dir, "encoder.int8.onnx.part").writeBytes(ByteArray(10))
            DownloadOutcome.PermanentFailure("${ModelDownloadError.IntegrityFailed}: SHA-256 mismatch")
        }
        host.on(huggingFaceUrl) { dir, f ->
            assertFalse(File(dir, "encoder.int8.onnx.part").exists())
            File(dir, f.filename).writeBytes(ByteArray(f.bytes.toInt()))
            DownloadOutcome.Success(File(dir, f.filename), f.bytes)
        }
        val outcome = OrderedHostFileDownloader(host, noSleep).download(spec(), tempDir)
        assertTrue(outcome is DownloadOutcome.Success)
        assertEquals(listOf(githubUrl, huggingFaceUrl), host.attempts)
    }

    @Test
    fun cancelWhileWaitingBetweenRetriesReturnsCancelled() = runTest {
        val host = ScriptedHost()
        host.on(githubUrl) { _, _ -> DownloadOutcome.RetryableFailure("Network error") }
        var cancelled = false
        val outcome = OrderedHostFileDownloader(host, { cancelled = true }).download(
            spec(), tempDir, isCancelled = { cancelled }
        )
        assertEquals(DownloadOutcome.Cancelled, outcome)
        assertEquals("No retry and no fallback after cancel", listOf(githubUrl), host.attempts)
    }

    @Test
    fun partWithoutSidecarIsDiscardedAtStart() = runTest {
        part().writeBytes(ByteArray(50))
        val host = ScriptedHost()
        host.on(githubUrl) { dir, f ->
            assertFalse("Unattributed partial must be deleted", File(dir, "encoder.int8.onnx.part").exists())
            File(dir, f.filename).writeBytes(ByteArray(f.bytes.toInt()))
            DownloadOutcome.Success(File(dir, f.filename), f.bytes)
        }
        assertTrue(OrderedHostFileDownloader(host, noSleep).download(spec(), tempDir) is DownloadOutcome.Success)
    }

    @Test
    fun partFromAnotherHostIsDiscardedAtStart() = runTest {
        part().writeBytes(ByteArray(50))
        sidecar().writeText("huggingface.co")
        val host = ScriptedHost()
        host.on(githubUrl) { dir, f ->
            assertFalse("Other host's partial must be deleted", File(dir, "encoder.int8.onnx.part").exists())
            assertEquals("github.com", File(dir, "encoder.int8.onnx.part.host").readText())
            File(dir, f.filename).writeBytes(ByteArray(f.bytes.toInt()))
            DownloadOutcome.Success(File(dir, f.filename), f.bytes)
        }
        assertTrue(OrderedHostFileDownloader(host, noSleep).download(spec(), tempDir) is DownloadOutcome.Success)
    }

    @Test
    fun partFromSameHostIsResumedAcrossAttempts() = runTest {
        part().writeBytes(ByteArray(50))
        sidecar().writeText("github.com")
        val host = ScriptedHost()
        host.on(githubUrl) { dir, f ->
            assertEquals(50L, File(dir, "encoder.int8.onnx.part").length())
            File(dir, f.filename).writeBytes(ByteArray(f.bytes.toInt()))
            DownloadOutcome.Success(File(dir, f.filename), f.bytes)
        }
        assertTrue(OrderedHostFileDownloader(host, noSleep).download(spec(), tempDir) is DownloadOutcome.Success)
    }

    // ---- production ResumableSingleHostDownload against a local HTTP server ----

    // com.sun.net.httpserver is not on the Android unit-test compile classpath, so the
    // raw-socket test server already used by ResumableModelDownloaderTest serves the bytes.
    private fun withServer(handlers: Map<String, ByteArray>, block: suspend (port: Int) -> Unit) = runTest {
        val server = ResumableModelDownloaderTest.SimpleHttpServer(0)
        for ((path, body) in handlers) {
            server.handle(path) {
                ResumableModelDownloaderTest.SimpleHttpServer.Response(statusCode = 200, body = body)
            }
        }
        try {
            block(server.localPort)
        } finally {
            server.close()
        }
    }

    private fun sha(bytes: ByteArray): String {
        val probe = File(tempDir, "sha-probe")
        probe.writeBytes(bytes)
        return SherpaModelFiles.sha256Of(probe).also { probe.delete() }
    }

    @Test
    fun productionDownloadDefaultsToHttpsOnly() = runTest {
        val spec = ModelFileSpec("m.bin", 4L, sha(ByteArray(4)), "http://127.0.0.1:1/m.bin")
        val outcome = ResumableSingleHostDownload().download(spec.url, tempDir, spec, { _, _ -> }, { false })
        assertTrue(outcome is DownloadOutcome.PermanentFailure)
        assertTrue((outcome as DownloadOutcome.PermanentFailure).reason.contains("Insecure HTTP"))
    }

    @Test
    fun productionDownloadRejectsWrongBytesAndAcceptsPinnedBytes() {
        val good = ByteArray(8 * 1024) { ((it * 7 + 3) % 251).toByte() }
        val wrongSameSize = ByteArray(good.size) { 0x55 }
        val wrongShort = ByteArray(good.size / 2) { 0x11 }
        withServer(
            mapOf("/wrong" to wrongSameSize, "/short" to wrongShort, "/good" to good)
        ) { port ->
            val prod = ResumableSingleHostDownload(allowInsecureHttp = true)
            fun spec(name: String, path: String) = ModelFileSpec(
                filename = name, bytes = good.size.toLong(), sha256 = sha(good),
                url = "http://127.0.0.1:$port$path"
            )

            // Same size, wrong content: the pinned SHA-256 (file.sha256) rejects it.
            val wrong = spec("wrong.bin", "/wrong")
            val o1 = prod.download(wrong.url, tempDir, wrong, { _, _ -> }, { false })
            assertTrue(o1 is DownloadOutcome.PermanentFailure)
            assertTrue((o1 as DownloadOutcome.PermanentFailure).reason.contains(ModelDownloadError.IntegrityFailed))
            assertFalse(File(tempDir, "wrong.bin").exists())
            assertFalse(File(tempDir, "wrong.bin.part").exists())

            // Wrong size: the pinned size (file.bytes) rejects it; nothing is promoted.
            val short = spec("short.bin", "/short")
            val o2 = prod.download(short.url, tempDir, short, { _, _ -> }, { false })
            assertTrue("Size mismatch must fail: $o2", o2 !is DownloadOutcome.Success)
            assertFalse(File(tempDir, "short.bin").exists())

            // Pinned bytes: accepted and promoted.
            val ok = spec("good.bin", "/good")
            val o3 = prod.download(ok.url, tempDir, ok, { _, _ -> }, { false })
            assertTrue(o3 is DownloadOutcome.Success)
            assertArrayEquals(good, File(tempDir, "good.bin").readBytes())
        }
    }

    @Test
    fun orderedDownloaderWithProductionObjectRepairsWrongPrimary() {
        val good = ByteArray(8 * 1024) { ((it * 5 + 1) % 241).toByte() }
        withServer(mapOf("/gh" to ByteArray(good.size) { 0x77 }, "/hf" to good)) { port ->
            val spec = ModelFileSpec(
                filename = "model-real.bin", bytes = good.size.toLong(), sha256 = sha(good),
                url = "http://127.0.0.1:$port/gh", fallbackUrls = listOf("http://127.0.0.1:$port/hf")
            )
            val outcome = OrderedHostFileDownloader(ResumableSingleHostDownload(true), noSleep)
                .download(spec, tempDir)
            assertTrue(outcome is DownloadOutcome.Success)
            assertArrayEquals(good, File(tempDir, "model-real.bin").readBytes())
            assertFalse(File(tempDir, "model-real.bin.part").exists())
            assertFalse(File(tempDir, "model-real.bin.part.host").exists())
        }
    }
}
