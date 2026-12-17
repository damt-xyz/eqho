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
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalCoroutinesApi::class)
class ResumableModelDownloaderTest {

    private lateinit var server: SimpleHttpServer
    private lateinit var tempDir: File
    private var serverPort: Int = 0

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("downloader-test-").toFile()
        server = SimpleHttpServer(0)
        serverPort = server.localPort
    }

    @After
    fun tearDown() {
        server.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun test1_freshFullDownloadSucceedsAtomically() = runTest {
        val payload = ByteArray(128 * 1024) { (it % 251).toByte() }
        server.handle("/model-full.bin") {
            SimpleHttpServer.Response(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/octet-stream"),
                body = payload
            )
        }

        var progressCalls = 0
        var lastDownloaded = 0L
        val downloader = ResumableModelDownloader(allowInsecureHttp = true)

        val outcome = downloader.download(
            url = "http://127.0.0.1:$serverPort/model-full.bin",
            targetDir = tempDir,
            ggmlFilename = "model-full.bin",
            expectedTotalBytes = payload.size.toLong(),
            minExpectedBytes = 1024L,
            onProgress = { downloaded, total ->
                progressCalls++
                lastDownloaded = downloaded
                assertEquals(payload.size.toLong(), total)
            }
        )

        assertTrue("Outcome must be Success", outcome is DownloadOutcome.Success)
        val success = outcome as DownloadOutcome.Success
        assertEquals(payload.size.toLong(), success.bytes)
        assertTrue(success.file.exists())
        assertEquals("model-full.bin", success.file.name)
        assertArrayEquals(payload, success.file.readBytes())

        val partFile = File(tempDir, "model-full.bin.part")
        assertFalse("Part file must be cleaned up on success", partFile.exists())
        assertTrue("onProgress must be called", progressCalls > 0)
        assertEquals(payload.size.toLong(), lastDownloaded)
    }

    @Test
    fun test2_resumable206PartialContentResumesCleanly() = runTest {
        val totalSize = 200 * 1024
        val payload = ByteArray(totalSize) { ((it + 17) % 251).toByte() }
        val splitPoint = 64 * 1024 // 64 KB already downloaded

        // Pre-create .part file with the first 64 KB
        val partFile = File(tempDir, "model-resume.bin.part")
        partFile.writeBytes(payload.copyOfRange(0, splitPoint))
        assertEquals(splitPoint.toLong(), partFile.length())

        val rangeHeaderReceived = AtomicBoolean(false)

        server.handle("/model-resume.bin") { req ->
            val range = req.headers["range"]
            if (range != null && range.startsWith("bytes=")) {
                rangeHeaderReceived.set(true)
                val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                val remaining = payload.copyOfRange(start, payload.size)
                SimpleHttpServer.Response(
                    statusCode = 206,
                    headers = mapOf(
                        "Content-Range" to "bytes $start-${payload.size - 1}/${payload.size}",
                        "Content-Type" to "application/octet-stream"
                    ),
                    body = remaining
                )
            } else {
                SimpleHttpServer.Response(200, body = payload)
            }
        }

        val downloader = ResumableModelDownloader(allowInsecureHttp = true)
        val outcome = downloader.download(
            url = "http://127.0.0.1:$serverPort/model-resume.bin",
            targetDir = tempDir,
            ggmlFilename = "model-resume.bin",
            expectedTotalBytes = totalSize.toLong(),
            minExpectedBytes = 1024L
        )

        assertTrue("Range header must be sent and received", rangeHeaderReceived.get())
        assertTrue("Outcome must be Success", outcome is DownloadOutcome.Success)
        val finalFile = (outcome as DownloadOutcome.Success).file
        assertTrue(finalFile.exists())
        assertEquals(totalSize.toLong(), finalFile.length())
        assertArrayEquals(payload, finalFile.readBytes())
        assertFalse(partFile.exists())
    }

    @Test
    fun test3_serverIgnoresRangeAndReturns200SafelyTruncatesPart() = runTest {
        val totalSize = 100 * 1024
        val payload = ByteArray(totalSize) { ((it * 3) % 251).toByte() }

        // Corrupt partial file with 40 KB of garbage
        val partFile = File(tempDir, "model-overwrite.bin.part")
        partFile.writeBytes(ByteArray(40 * 1024) { 0x55.toByte() })

        server.handle("/model-overwrite.bin") {
            // Completely ignore Range header and send full 200 OK
            SimpleHttpServer.Response(statusCode = 200, body = payload)
        }

        val downloader = ResumableModelDownloader(allowInsecureHttp = true)
        val outcome = downloader.download(
            url = "http://127.0.0.1:$serverPort/model-overwrite.bin",
            targetDir = tempDir,
            ggmlFilename = "model-overwrite.bin",
            expectedTotalBytes = totalSize.toLong(),
            minExpectedBytes = 1024L
        )

        assertTrue("Outcome must be Success", outcome is DownloadOutcome.Success)
        val finalFile = (outcome as DownloadOutcome.Success).file
        assertEquals(totalSize.toLong(), finalFile.length())
        assertArrayEquals(payload, finalFile.readBytes())
        assertFalse(partFile.exists())
    }

    @Test
    fun test4_http302RedirectPreservesRangeHeader() = runTest {
        val totalSize = 150 * 1024
        val payload = ByteArray(totalSize) { ((it + 42) % 251).toByte() }
        val splitPoint = 30 * 1024

        val partFile = File(tempDir, "model-redirect.bin.part")
        partFile.writeBytes(payload.copyOfRange(0, splitPoint))

        val redirectedRangeHeaderReceived = AtomicBoolean(false)

        server.handle("/download-entry") {
            SimpleHttpServer.Response(
                statusCode = 302,
                headers = mapOf("Location" to "http://127.0.0.1:$serverPort/cdn-redirected/model.bin")
            )
        }

        server.handle("/cdn-redirected/model.bin") { req ->
            val range = req.headers["range"]
            if (range != null && range.startsWith("bytes=")) {
                redirectedRangeHeaderReceived.set(true)
                val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                val remaining = payload.copyOfRange(start, payload.size)
                SimpleHttpServer.Response(
                    statusCode = 206,
                    headers = mapOf(
                        "Content-Range" to "bytes $start-${payload.size - 1}/${payload.size}",
                        "Content-Type" to "application/octet-stream"
                    ),
                    body = remaining
                )
            } else {
                SimpleHttpServer.Response(200, body = payload)
            }
        }

        val downloader = ResumableModelDownloader(allowInsecureHttp = true)
        val outcome = downloader.download(
            url = "http://127.0.0.1:$serverPort/download-entry",
            targetDir = tempDir,
            ggmlFilename = "model-redirect.bin",
            expectedTotalBytes = totalSize.toLong(),
            minExpectedBytes = 1024L
        )

        assertTrue("Redirect must preserve Range header", redirectedRangeHeaderReceived.get())
        assertTrue("Outcome must be Success", outcome is DownloadOutcome.Success)
        val finalFile = (outcome as DownloadOutcome.Success).file
        assertEquals(totalSize.toLong(), finalFile.length())
        assertArrayEquals(payload, finalFile.readBytes())
    }

    @Test
    fun test5_integrityGuardRejectsUndersizedResponseAndDeletesPart() = runTest {
        val undersizedPayload = "<html><body>Error 500</body></html>".toByteArray()

        server.handle("/model-undersized.bin") {
            SimpleHttpServer.Response(statusCode = 200, body = undersizedPayload)
        }

        val downloader = ResumableModelDownloader(allowInsecureHttp = true)
        val outcome = downloader.download(
            url = "http://127.0.0.1:$serverPort/model-undersized.bin",
            targetDir = tempDir,
            ggmlFilename = "model-undersized.bin",
            expectedTotalBytes = -1L,
            minExpectedBytes = 100 * 1024L // Requires at least 100 KB
        )

        assertTrue("Outcome must be PermanentFailure", outcome is DownloadOutcome.PermanentFailure)
        val failure = outcome as DownloadOutcome.PermanentFailure
        assertTrue(
            "Error reason should contain IntegrityFailed: ${failure.reason}",
            failure.reason.contains(ModelDownloadError.IntegrityFailed)
        )

        val partFile = File(tempDir, "model-undersized.bin.part")
        assertFalse("Corrupt partial file must be deleted", partFile.exists())
        val finalFile = File(tempDir, "model-undersized.bin")
        assertFalse("Final file must not exist", finalFile.exists())
    }

    @Test
    fun test6_rejectsPathTraversalAndInsecureHttp() = runTest {
        val downloaderStrict = ResumableModelDownloader(allowInsecureHttp = false)

        // Non-HTTPS rejection
        val outcomeInsecure = downloaderStrict.download(
            url = "http://127.0.0.1:$serverPort/test.bin",
            targetDir = tempDir,
            ggmlFilename = "test.bin"
        )
        assertTrue(outcomeInsecure is DownloadOutcome.PermanentFailure)
        assertTrue((outcomeInsecure as DownloadOutcome.PermanentFailure).reason.contains("Insecure HTTP"))

        // Path traversal rejection
        val traversalFilenames = listOf(
            "../evil.bin",
            "..\\evil.bin",
            "/evil.bin",
            "subdir/evil.bin",
            "evil/../trick.bin"
        )
        for (badFilename in traversalFilenames) {
            val outcomeTraversal = downloaderStrict.download(
                url = "https://huggingface.co/models/whisper/test.bin",
                targetDir = tempDir,
                ggmlFilename = badFilename
            )
            assertTrue(
                "Traversal filename $badFilename must be rejected",
                outcomeTraversal is DownloadOutcome.PermanentFailure
            )
            val badFile = File(tempDir, badFilename)
            assertFalse(badFile.exists())
        }
    }

    @Test
    fun test7_cancellationAbortsCleanlyWithoutPromotingPart() = runTest {
        val payload = ByteArray(256 * 1024) { (it % 251).toByte() }

        server.handle("/model-cancel.bin") {
            SimpleHttpServer.Response(
                statusCode = 200,
                headers = mapOf("Content-Length" to payload.size.toString()),
                body = payload,
                onBodyStream = { out ->
                    out.write(payload, 0, 64 * 1024)
                    out.flush()
                    try {
                        Thread.sleep(300)
                    } catch (_: InterruptedException) {}
                    out.write(payload, 64 * 1024, 64 * 1024)
                    out.flush()
                }
            )
        }

        val cancelledFlag = AtomicBoolean(false)
        val downloader = ResumableModelDownloader(allowInsecureHttp = true)

        val outcome = downloader.download(
            url = "http://127.0.0.1:$serverPort/model-cancel.bin",
            targetDir = tempDir,
            ggmlFilename = "model-cancel.bin",
            isCancelled = { cancelledFlag.get() },
            onProgress = { downloaded, _ ->
                if (downloaded >= 64 * 1024) {
                    cancelledFlag.set(true)
                }
            }
        )

        assertEquals(DownloadOutcome.Cancelled, outcome)
        val finalFile = File(tempDir, "model-cancel.bin")
        assertFalse("Final file must not be promoted on cancellation", finalFile.exists())
        val partFile = File(tempDir, "model-cancel.bin.part")
        assertTrue("Partial file should remain for future resume", partFile.exists())
    }

    @Test
    fun test8_badHashFailsBeforeTheRenameAndDeletesPart() = runTest {
        val payload = ByteArray(64 * 1024) { (it % 251).toByte() }

        server.handle("/model-badhash.bin") {
            SimpleHttpServer.Response(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/octet-stream"),
                body = payload
            )
        }

        val downloader = ResumableModelDownloader(allowInsecureHttp = true)
        val outcome = downloader.download(
            url = "http://127.0.0.1:$serverPort/model-badhash.bin",
            targetDir = tempDir,
            ggmlFilename = "model-badhash.bin",
            expectedTotalBytes = payload.size.toLong(),
            minExpectedBytes = 1024L,
            expectedSha256 = "0".repeat(64) // never matches
        )

        assertTrue("Outcome must be PermanentFailure", outcome is DownloadOutcome.PermanentFailure)
        val failure = outcome as DownloadOutcome.PermanentFailure
        assertTrue(failure.reason.contains(ModelDownloadError.IntegrityFailed))
        // The hash is verified on the .part BEFORE the atomic rename: nothing is promoted.
        assertFalse("Unverified file must not be renamed into place", File(tempDir, "model-badhash.bin").exists())
        assertFalse("Corrupt .part must be deleted so the retry re-downloads it", File(tempDir, "model-badhash.bin.part").exists())
    }

    @Test
    fun test9_retryAfterBadHashRepairsTheDownload() = runTest {
        val payload = ByteArray(64 * 1024) { ((it + 7) % 251).toByte() }
        val goodSha = SherpaModelFiles.sha256Of(java.io.File(tempDir, "sha-probe").let {
            it.writeBytes(payload)
            it
        })

        // First attempt serves corrupt bytes that match the size but not the hash.
        val corruptPayload = ByteArray(payload.size) { 0x77.toByte() }
        server.handle("/model-repair.bin") { req ->
            val range = req.headers["range"]
            if (range == null) {
                SimpleHttpServer.Response(statusCode = 200, body = corruptPayload)
            } else {
                val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                SimpleHttpServer.Response(statusCode = 200, body = corruptPayload)
            }
        }

        val downloader = ResumableModelDownloader(allowInsecureHttp = true)
        val first = downloader.download(
            url = "http://127.0.0.1:$serverPort/model-repair.bin",
            targetDir = tempDir,
            ggmlFilename = "model-repair.bin",
            expectedTotalBytes = payload.size.toLong(),
            expectedSha256 = goodSha
        )
        assertTrue(first is DownloadOutcome.PermanentFailure)
        assertFalse(File(tempDir, "model-repair.bin").exists())
        assertFalse(File(tempDir, "model-repair.bin.part").exists())

        // The retry downloads fresh content that does verify.
        server.handle("/model-repair.bin") {
            SimpleHttpServer.Response(statusCode = 200, body = payload)
        }
        val second = downloader.download(
            url = "http://127.0.0.1:$serverPort/model-repair.bin",
            targetDir = tempDir,
            ggmlFilename = "model-repair.bin",
            expectedTotalBytes = payload.size.toLong(),
            expectedSha256 = goodSha
        )
        assertTrue("Retry must repair the download", second is DownloadOutcome.Success)
        assertEquals(payload.size.toLong(), (second as DownloadOutcome.Success).bytes)
    }

    @Test
    fun test10_goodHashPromotesAndSucceeds() = runTest {
        val payload = ByteArray(64 * 1024) { ((it + 3) % 251).toByte() }
        val probe = File(tempDir, "good-sha-probe")
        probe.writeBytes(payload)
        val goodSha = SherpaModelFiles.sha256Of(probe)
        probe.delete()

        server.handle("/model-goodhash.bin") {
            SimpleHttpServer.Response(statusCode = 200, body = payload)
        }

        val downloader = ResumableModelDownloader(allowInsecureHttp = true)
        val outcome = downloader.download(
            url = "http://127.0.0.1:$serverPort/model-goodhash.bin",
            targetDir = tempDir,
            ggmlFilename = "model-goodhash.bin",
            expectedTotalBytes = payload.size.toLong(),
            expectedSha256 = goodSha
        )
        assertTrue(outcome is DownloadOutcome.Success)
        val finalFile = (outcome as DownloadOutcome.Success).file
        assertArrayEquals(payload, finalFile.readBytes())
        assertFalse(File(tempDir, "model-goodhash.bin.part").exists())
    }

    /**
     * Pure Java/Kotlin zero-dependency HTTP server using standard ServerSocket.
     * 100% offline, cross-platform on all Android/JVM test environments.
     */
    class SimpleHttpServer(port: Int = 0) : AutoCloseable {
        private val serverSocket = ServerSocket(port)
        val localPort: Int get() = serverSocket.localPort

        @Volatile
        private var running = true
        private val executor = Executors.newCachedThreadPool()

        data class Request(
            val method: String,
            val path: String,
            val headers: Map<String, String>
        )

        data class Response(
            val statusCode: Int,
            val statusText: String = when (statusCode) {
                200 -> "OK"
                206 -> "Partial Content"
                302 -> "Found"
                404 -> "Not Found"
                416 -> "Range Not Satisfiable"
                else -> "Response"
            },
            val headers: Map<String, String> = emptyMap(),
            val body: ByteArray = ByteArray(0),
            val onBodyStream: ((OutputStream) -> Unit)? = null
        )

        private val handlers = ConcurrentHashMap<String, (Request) -> Response>()

        init {
            executor.execute {
                while (running) {
                    try {
                        val socket = serverSocket.accept()
                        executor.execute {
                            handleClient(socket)
                        }
                    } catch (_: Exception) {
                        if (!running) break
                    }
                }
            }
        }

        fun handle(path: String, handler: (Request) -> Response) {
            handlers[path] = handler
        }

        private fun handleClient(socket: Socket) {
            socket.use { s ->
                val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val requestLine = input.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val path = parts[1]

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = input.readLine() ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon != -1) {
                        val headerName = line.substring(0, colon).trim().lowercase()
                        val headerVal = line.substring(colon + 1).trim()
                        headers[headerName] = headerVal
                    }
                }

                val handler = handlers[path] ?: {
                    Response(404, "Not Found", body = "Not Found".toByteArray())
                }

                val response = handler(Request(method, path, headers))
                val output = s.getOutputStream()
                val headerText = StringBuilder()
                headerText.append("HTTP/1.1 ${response.statusCode} ${response.statusText}\r\n")
                headerText.append("Connection: close\r\n")
                if (!response.headers.keys.any { it.equals("Content-Length", ignoreCase = true) }) {
                    headerText.append("Content-Length: ${response.body.size}\r\n")
                }
                for ((k, v) in response.headers) {
                    headerText.append("$k: $v\r\n")
                }
                headerText.append("\r\n")
                output.write(headerText.toString().toByteArray(Charsets.ISO_8859_1))
                output.flush()

                if (response.onBodyStream != null) {
                    response.onBodyStream.invoke(output)
                } else if (response.body.isNotEmpty()) {
                    output.write(response.body)
                }
                output.flush()
            }
        }

        override fun close() {
            running = false
            try {
                serverSocket.close()
            } catch (_: Exception) {}
            executor.shutdownNow()
        }
    }
}
