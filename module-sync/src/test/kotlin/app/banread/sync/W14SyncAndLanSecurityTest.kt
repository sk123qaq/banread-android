package app.banread.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.AiRuntimeTestFactory
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.companion.CompanionEngineFactory
import app.banread.library.LibraryVaultFactory
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.BookRendererPort
import app.banread.model.DeviceId
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingAnchor
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.ReaderEngineFactory
import app.banread.sync.internal.EphemeralLanHttpServer
import app.banread.sync.internal.ShardRedLineGuard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W14SyncAndLanSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var registry: ProfileRegistry
    private val closeables = mutableListOf<Closeable>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        registry = ProfileRegistry.loadFromClasspath()
    }

    @After
    fun tearDown() {
        closeables.forEach { runCatching { it.close() } }
        closeables.clear()
    }

    private fun lanServer(
        pairingCode: String = "123456",
        manifest: ByteArray = """{"ok":true}""".toByteArray(),
        maxFailed: Int = EphemeralLanHttpServer.DEFAULT_MAX_FAILED_AUTH_ATTEMPTS,
        maxConcurrent: Int = EphemeralLanHttpServer.DEFAULT_MAX_CONCURRENT_CONNECTIONS,
    ): EphemeralLanHttpServer = EphemeralLanHttpServer(
        manifestJsonBytes = manifest,
        companionJsonBytes = "{}".toByteArray(),
        bookFile = null,
        pairingCode = pairingCode,
        bindHost = "127.0.0.1",
        preferredPort = 0,
        maxFailedAuthAttempts = maxFailed,
        maxConcurrentConnections = maxConcurrent,
    ).also { closeables += it }

    private fun get(port: Int, path: String, code: String? = "123456", timeoutMs: Int = 3_000): Pair<Int, String> {
        val connection = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        connection.connectTimeout = timeoutMs
        connection.readTimeout = timeoutMs
        if (code != null) connection.setRequestProperty("X-BanRead-Code", code)
        return try {
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            status to body
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `consecutive wrong pins lock and destroy the session`() {
        val server = lanServer(maxFailed = 8)
        repeat(7) { attempt ->
            assertEquals("attempt ${attempt + 1}", 401, get(server.port, "/share/v1/manifest", code = "000000").first)
        }
        val locked = get(server.port, "/share/v1/manifest", code = "000000")
        assertEquals(429, locked.first)
        assertTrue(locked.second.contains("too_many_failed_attempts"))
        assertFalse(server.isActive)

        val afterLock = runCatching { get(server.port, "/share/v1/manifest", code = "123456") }
        assertTrue(afterLock.isFailure || afterLock.getOrNull()?.first != 200)
    }

    @Test
    fun `oversized request headers are rejected with 431 instead of being truncated`() {
        val server = lanServer()
        val response = rawExchange(
            server.port,
            "GET /share/v1/manifest HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Pad: ${"a".repeat(17_000)}\r\n\r\n",
        )
        assertTrue(response, response.startsWith("HTTP/1.1 431"))
    }

    @Test
    fun `invalid percent escapes in the query return 400 without killing the worker`() {
        val server = lanServer()
        val bad = get(server.port, "/share/v1/manifest?code=%ZZ", code = null)
        assertEquals(400, bad.first)
        assertTrue(bad.second.contains("invalid_query"))

        val ok = get(server.port, "/share/v1/manifest")
        assertEquals(200, ok.first)
    }

    @Test
    fun `connections beyond the concurrency limit get 503 and the service recovers`() {
        val server = lanServer(maxConcurrent = 1)
        val slow = Socket(InetAddress.getByName("127.0.0.1"), server.port).apply {
            soTimeout = 5_000
            BufferedOutputStream(getOutputStream()).apply {
                write("GET /share/v1/manifest HTTP/1.1\r\n".toByteArray(Charsets.US_ASCII))
                flush()
            }
        }
        try {
            assertTrue("slow connection did not acquire permit in time", server.awaitAvailablePermits(0))
            val busy = get(server.port, "/share/v1/manifest", timeoutMs = 5_000)
            assertEquals(503, busy.first)
            assertTrue(busy.second.contains("too_many_connections"))
        } finally {
            runCatching { slow.close() }
        }
        assertTrue("slow connection did not release permit in time", server.awaitAvailablePermits(1))
        assertEquals(200, get(server.port, "/share/v1/manifest").first)
    }

    @Test
    fun `pairing uri parser wraps invalid url escapes in a user facing failure`() {
        val error = runCatching {
            PairingUriParser.parse("bc-pair://v1?base=http://127.0.0.1:8780&token=%ZZ")
        }.exceptionOrNull()
        assertTrue(error is AppFailureException)
        assertTrue((error as AppFailureException).failure is AppFailure.NetworkOrSyncConflict)
        assertTrue(error.message!!.contains("无效"))
    }

    @Test
    fun `bounded http reads abort before buffering the whole body`() = runTest {
        StreamingServer(totalBytes = 64L * 1024L * 1024L).use { server ->
            val error = runCatching {
                ShardRedLineGuard.readBoundedBytes(
                    okhttp3.OkHttpClient().newCall(
                        okhttp3.Request.Builder().url("${server.baseUrl}/big").build(),
                    ).execute().body,
                    ShardRedLineGuard.MAX_SHARD_BYTES,
                    "/big",
                )
            }.exceptionOrNull()
            assertTrue(error is AppFailureException)
            assertTrue(error!!.message!!.contains("exceeds"))
            assertTrue("server wrote ${server.writtenBytes.get()}", server.writtenBytes.get() < 8L * 1024L * 1024L)
        }
    }

    @Test
    fun `webdav shard reads are bounded at the red line`() = runTest {
        StreamingServer(totalBytes = 64L * 1024L * 1024L).use { server ->
            val vault = InMemorySecretVaultAdapter()
            vault.putSecret("webdav_alias", "pass")
            val adapter = WebDavShardAdapter(
                config = WebDavConfig(baseUrl = server.baseUrl),
                secretVault = vault,
                secretAlias = "webdav_alias",
            )
            val error = runCatching { adapter.getShard("notes/B0001/dev1.jsonl") }.exceptionOrNull()
            assertTrue("unexpected $error", error is AppFailureException)
            assertTrue(error!!.message!!.contains("exceeds"))
            val written = server.writtenBytes.get()
            assertTrue("server wrote $written bytes", written > 0L)
            assertTrue("server wrote $written bytes", written < 8L * 1024L * 1024L)
        }
    }

    @Test
    fun `s3 r2 shard reads are bounded at the red line`() = runTest {
        StreamingServer(totalBytes = 64L * 1024L * 1024L).use { server ->
            val vault = InMemorySecretVaultAdapter()
            vault.putSecret("s3_alias", "secret-key")
            val adapter = S3R2ShardAdapter(
                config = S3R2Config(
                    endpointUrl = server.baseUrl,
                    bucket = "bucket",
                    accessKeyId = "access-key",
                ),
                secretVault = vault,
                secretAlias = "s3_alias",
            )
            val error = runCatching { adapter.getShard("notes/B0001/dev1.jsonl") }.exceptionOrNull()
            assertTrue("unexpected $error", error is AppFailureException)
            assertTrue(error!!.message!!.contains("exceeds"))
            assertTrue("server wrote ${server.writtenBytes.get()} bytes", server.writtenBytes.get() > 0L)
            assertTrue(
                "server wrote ${server.writtenBytes.get()} bytes",
                server.writtenBytes.get() < 32L * 1024L * 1024L,
            )
        }
    }

    @Test
    fun `lan share manifest larger than the red line is rejected before parsing`() = runTest {
        val share = createShare()
        val bigManifest = ByteArray(3 * 1024 * 1024) { 'x'.code.toByte() }
        val server = lanServer(manifest = bigManifest)

        val result = share.previewIncomingShare("http://127.0.0.1:${server.port}/share/v1?code=123456")
        assertTrue(result.isFailure)
        assertTrue(
            result.exceptionOrNull()!!.message,
            result.exceptionOrNull()!!.message!!.contains("exceeds"),
        )
    }

    @Test
    fun `offline package with an oversized share manifest is rejected early`() = runTest {
        val share = createShare()
        val packageFile = tempFolder.newFile("huge_${System.nanoTime()}.bcnote")
        ZipOutputStream(FileOutputStream(packageFile)).use { zos ->
            zos.putNextEntry(ZipEntry("share_manifest.json"))
            zos.write(ByteArray(3 * 1024 * 1024) { 'x'.code.toByte() })
            zos.closeEntry()
        }

        val result = share.previewIncomingShare(packageFile.absolutePath)
        assertTrue(result.isFailure)
        val error = result.exceptionOrNull() as AppFailureException
        assertTrue(error.message!!.contains("exceeds"))
    }

    @Test
    fun `r2 relay upload never follows a 302 into an internal address`() = runTest {
        val (share, vault) = createShareWithVault()
        val epub = buildMinimalEpub(tempFolder.newFile("r2_${System.nanoTime()}.epub"))
        val workId = vault.importLocalBook(epub.absolutePath).getOrThrow().workId

        InternalProbeServer().use { probe ->
            RedirectRelayServer(probe.url).use { relay ->
                share.configureR2Relay(relay.baseUrl, uploadToken = "token")
                val result = share.sendViaR2Relay(workId, ShareScopeSelection())
                assertTrue(result.isFailure)
                assertTrue(
                    result.exceptionOrNull()!!.message,
                    result.exceptionOrNull()!!.message!!.contains("禁止跟随 HTTP 重定向"),
                )
                assertEquals(0, probe.hits.get())
            }
        }
    }

    private fun buildMinimalEpub(dest: File): File {
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("mimetype"))
            zos.write("application/epub+zip".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("META-INF/container.xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray(),
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("OEBPS/content.opf"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>W14</dc:title><dc:creator>Author</dc:creator></metadata><manifest><item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="ch1"/></spine></package>""".toByteArray(),
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("OEBPS/ch1.xhtml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>1</title></head><body><p>hello</p></body></html>""".toByteArray(),
            )
            zos.closeEntry()
        }
        return dest
    }

    @Test
    fun `r2 manifest 302 to an internal address is never followed`() = runTest {
        val share = createShare()
        InternalProbeServer().use { probe ->
            RedirectRelayServer(probe.url).use { relay ->
                val link = "${relay.baseUrl}/s/br_ssrf01#k=" +
                    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 })
                val result = share.previewIncomingShare(link)
                assertTrue(result.isFailure)
                assertTrue((result.exceptionOrNull() as AppFailureException).failure is AppFailure.NetworkOrSyncConflict)
                assertEquals(0, probe.hits.get())
            }
        }
    }

    private fun createShare(): ShareCoordinator = createShareWithVault().first

    private fun createShareWithVault(): Pair<ShareCoordinator, app.banread.model.LibraryVault> {
        val root = tempFolder.newFolder("peer_${System.nanoTime()}")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId("w14-device"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        val companion = CompanionEngineFactory.create(
            vault, AiRuntimeTestFactory.createInMemory(configDir = File(root, "ai")), registry, null, context, root,
            allowInMemoryDb = true,
        ).also { closeables += it as Closeable }
        val share = SyncCoordinatorFactory.createShareCoordinator(
            context, root, vault, reader, companion, InMemorySecretVaultAdapter(), DeviceId("w14-device"),
        ).also { closeables += it }
        return share to vault
    }

    private fun rawExchange(port: Int, request: String): String {
        Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
            socket.soTimeout = 5_000
            BufferedOutputStream(socket.getOutputStream()).apply {
                write(request.toByteArray(Charsets.US_ASCII))
                flush()
            }
            val input = BufferedInputStream(socket.getInputStream())
            return input.readBytes().toString(Charsets.UTF_8)
        }
    }

    private class StreamingServer(private val totalBytes: Long) : Closeable {
        private val running = AtomicBoolean(true)
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val writtenBytes = AtomicLong(0)
        val baseUrl: String get() = "http://127.0.0.1:${socket.localPort}"

        private val thread = Thread {
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                Thread {
                    client.use { stream(it) }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }

        init {
            thread.start()
        }

        private fun stream(client: Socket) {
            client.soTimeout = 5_000
            val input = BufferedInputStream(client.getInputStream())
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
            }
            val out = BufferedOutputStream(client.getOutputStream())
            out.write(
                (
                    "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/octet-stream\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray(Charsets.US_ASCII),
            )
            out.flush()
            val chunk = ByteArray(64 * 1024)
            var remaining = totalBytes
            try {
                while (remaining > 0) {
                    val size = minOf(chunk.size.toLong(), remaining).toInt()
                    out.write(chunk, 0, size)
                    out.flush()
                    writtenBytes.addAndGet(size.toLong())
                    remaining -= size
                }
            } catch (_: IOException) {
                // the client aborted as designed
            }
        }

        private fun readLine(input: BufferedInputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1) return null
                if (b == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(b.toChar())
            }
        }

        override fun close() {
            running.set(false)
            runCatching { socket.close() }
        }
    }

    private class InternalProbeServer : Closeable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val hits = AtomicInteger(0)
        val url: String get() = "http://127.0.0.1:${socket.localPort}/secret"
        private val running = AtomicBoolean(true)

        private val thread = Thread {
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                hits.incrementAndGet()
                client.use {
                    runCatching {
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                }
            }
        }.apply { isDaemon = true }

        init {
            thread.start()
        }

        override fun close() {
            running.set(false)
            runCatching { socket.close() }
        }
    }

    private class RedirectRelayServer(private val location: String) : Closeable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val baseUrl: String get() = "http://127.0.0.1:${socket.localPort}"
        private val running = AtomicBoolean(true)

        private val thread = Thread {
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                Thread {
                    client.use {
                        runCatching {
                            val input = BufferedInputStream(it.getInputStream())
                            while (true) {
                                val line = readLine(input) ?: break
                                if (line.isEmpty()) break
                            }
                            it.getOutputStream().write(
                                (
                                    "HTTP/1.1 302 Found\r\nLocation: $location\r\nContent-Length: 0\r\n\r\n"
                                    ).toByteArray(Charsets.US_ASCII),
                            )
                            it.getOutputStream().flush()
                        }
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }

        init {
            thread.start()
        }

        private fun readLine(input: BufferedInputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1) return null
                if (b == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(b.toChar())
            }
        }

        override fun close() {
            running.set(false)
            runCatching { socket.close() }
        }
    }

    private class NoOpRenderer : BookRendererPort {
        override val locationEvents: Flow<ReadingAnchor> = MutableSharedFlow()
        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) = Unit
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
    }
}
