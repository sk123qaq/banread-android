package app.banread.ai

import app.banread.ai.internal.DefaultAiRuntime
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.ai.internal.HttpStreamingSupport
import app.banread.model.AppFailureException
import app.banread.model.DiscoveredModel
import app.banread.model.LlmPromptRequest
import app.banread.model.LlmProviderPort
import app.banread.model.LlmStreamEvent
import app.banread.model.ProviderCapabilities
import app.banread.model.ProviderConfig
import app.banread.model.ProviderKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class W14AiSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun config(
        id: String = "provider-1",
        endpoint: String = "https://api.openai.com/v1",
    ): ProviderConfig = ProviderConfig(
        id = id,
        displayName = "Test Provider",
        kind = ProviderKind.OPENAI_COMPAT,
        endpoint = endpoint,
        modelId = "gpt-4.1",
        capabilities = ProviderCapabilities(true, false, 128_000),
    )

    private fun countingAdapter(calls: AtomicInteger): LlmProviderPort = object : LlmProviderPort {
        override val capabilities = ProviderCapabilities(true, false, 128_000)
        override fun stream(endpoint: String, apiKey: String, payload: LlmPromptRequest): Flow<LlmStreamEvent> {
            calls.incrementAndGet()
            return emptyFlow()
        }

        override suspend fun listModels(endpoint: String, apiKey: String): Result<List<DiscoveredModel>> {
            calls.incrementAndGet()
            return Result.success(emptyList())
        }
    }

    private fun runtime(
        configDir: File? = null,
        calls: AtomicInteger = AtomicInteger(),
        clock: () -> Long = System::currentTimeMillis,
        ttlMs: Long = 10_000L,
    ) = DefaultAiRuntime(
        secretVault = InMemorySecretVaultAdapter(),
        configDir = configDir,
        providerAdapters = mapOf(ProviderKind.OPENAI_COMPAT to countingAdapter(calls)),
        customProviderAdapters = emptyMap(),
        clock = clock,
        undoSnapshotTtlMs = ttlMs,
    )

    @Test
    fun `saveProviderConfig rejects public cleartext but keeps loopback ollama`() = runTest {
        val calls = AtomicInteger()
        val runtime = runtime(calls = calls)

        val rejected = runCatching { runtime.saveProviderConfig(config(endpoint = "http://api.openai.com/v1"), "sk-test") }
        assertTrue(rejected.isFailure)
        val failure = rejected.exceptionOrNull() as AppFailureException
        assertTrue(failure.message!!.contains("Public endpoint must use https://"))
        assertTrue(runtime.listProviderProfiles().isEmpty())
        assertEquals(0, calls.get())

        runtime.saveProviderConfig(config(endpoint = "http://127.0.0.1:11434"), "sk-test")
        assertEquals(1, runtime.listProviderProfiles().size)
    }

    @Test
    fun `discovery and connection tests fail without network for public cleartext`() = runTest {
        val calls = AtomicInteger()
        val runtime = runtime(calls = calls)

        val models = runtime.listAvailableModels(
            kind = ProviderKind.OPENAI_COMPAT,
            endpoint = "http://api.openai.com/v1",
            rawApiKey = "sk-test",
            existingProviderId = null,
        )
        assertTrue(models.isFailure)
        assertTrue(
            (models.exceptionOrNull() as AppFailureException).message!!.contains("Public endpoint must use https://"),
        )

        val connection = runtime.testProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            endpoint = "http://api.openai.com/v1",
            rawApiKey = "sk-test",
            modelId = "gpt-4.1",
            existingProviderId = null,
        )
        assertTrue(connection.isFailure)
        assertEquals(0, calls.get())
    }

    @Test
    fun `streamCompletion refuses a legacy persisted cleartext config without calling the adapter`() = runTest {
        val dir = tempFolder.newFolder("ai_cfg_legacy")
        File(dir, "providers_meta.json").writeText(
            """
            {"providers":[{"id":"legacy","displayName":"Legacy","kind":"OPENAI_COMPAT",
            "endpoint":"http://api.openai.com/v1","modelId":"gpt-4.1",
            "capabilities":{"supportsJsonSchema":true,"supportsVision":false,"contextWindow":128000},
            "requiresApiKey":true}]}
            """.trimIndent(),
        )
        val calls = AtomicInteger()
        val runtime = runtime(configDir = dir, calls = calls)

        val events = runtime.streamCompletion(
            LlmPromptRequest(systemPrompt = "sys", userPrompt = "hello", providerId = "legacy"),
        ).toList()

        assertEquals(1, events.size)
        val failed = events.first() as LlmStreamEvent.Failed
        assertTrue(failed.failure.toString().contains("Public endpoint must use https://"))
        assertEquals(0, calls.get())
    }

    @Test
    fun `OpenAiCompatAdapter directly rejects public cleartext endpoints`() = runTest {
        val events = OpenAiCompatAdapter().stream(
            "http://api.openai.com/v1",
            "sk-test",
            LlmPromptRequest(systemPrompt = "sys", userPrompt = "hello"),
        ).toList()

        assertEquals(1, events.size)
        assertTrue(events.first() is LlmStreamEvent.Failed)
    }

    @Test
    fun `defaultClient disables ssl redirects and blocks a redirect to public cleartext`() {
        val client = HttpStreamingSupport.defaultClient()
        assertFalse(client.followSslRedirects)

        RedirectServer().use { server ->
            val error = runCatching {
                client.newCall(Request.Builder().url(server.startUrl).build()).execute().use { it.code }
            }.exceptionOrNull()
            assertTrue("expected transport rejection, got $error", error is IOException)
        }
    }

    @Test
    fun `cleartext redirect rejection is not retried by the streaming client`() = runTest {
        RedirectServer().use { server ->
            val events = OpenAiCompatAdapter(
                client = HttpStreamingSupport.defaultClient(),
                retryDelayBaseMs = 10L,
                maxRetries = 3,
            ).stream(
                server.startUrl,
                "sk-test",
                LlmPromptRequest(systemPrompt = "sys", userPrompt = "hello"),
            ).toList()

            assertEquals(1, events.size)
            assertTrue(events.first() is LlmStreamEvent.Failed)
            assertEquals(1, server.hits.get())
        }
    }

    @Test
    fun `delete snapshot restores within ttl and expires once ttl has passed`() = runTest {
        var now = 1_000L
        val runtime = runtime(ttlMs = 80L, clock = { now })
        runtime.saveProviderConfig(config(), "sk-plaintext")
        val snapshot = runtime.deleteProviderConfig("provider-1")!!
        now += 40L
        assertTrue(runtime.restoreDeletedProvider(snapshot))

        val second = runtime.deleteProviderConfig("provider-1")!!
        now += 81L
        assertFalse(runtime.restoreDeletedProvider(second))
    }

    @Test
    fun `logical clock expiry purges the plaintext snapshot`() = runTest {
        var now = 1_000L
        val runtime = runtime(clock = { now })
        runtime.saveProviderConfig(config(), "sk-plaintext")
        val snapshot = runtime.deleteProviderConfig("provider-1")!!

        now += 10_001L
        assertFalse(runtime.restoreDeletedProvider(snapshot))
        assertTrue(runtime.listProviderProfiles().isEmpty())
    }

    private class RedirectServer : Closeable {
        val hits = AtomicInteger()
        private val running = AtomicBoolean(true)
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val thread = Thread {
            socket.use { server ->
                while (running.get()) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    client.use { handle(it) }
                }
            }
        }.apply { isDaemon = true }

        val startUrl: String get() = "http://127.0.0.1:${socket.localPort}/start"

        init {
            thread.start()
        }

        private fun handle(client: Socket) {
            hits.incrementAndGet()
            client.soTimeout = 5_000
            val input = BufferedInputStream(client.getInputStream())
            val out = BufferedOutputStream(client.getOutputStream())
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
            }
            out.write(
                (
                    "HTTP/1.1 302 Found\r\n" +
                        "Location: http://api.openai.com/v1/models\r\n" +
                        "Content-Length: 0\r\n\r\n"
                    ).toByteArray(Charsets.US_ASCII),
            )
            out.flush()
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
}
