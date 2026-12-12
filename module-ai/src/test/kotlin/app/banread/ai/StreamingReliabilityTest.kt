package app.banread.ai

import app.banread.ai.internal.HttpStreamingSupport
import app.banread.model.LlmPromptRequest
import app.banread.model.LlmStreamEvent
import app.banread.model.ProviderKind
import app.banread.model.LlmProviderPort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class StreamingReliabilityTest {
    @Test
    fun `SSE preserves all deltas and completion under a slow collector`() = runBlocking {
        StreamingServer().use { server ->
            val client = HttpStreamingSupport.defaultClient(idleReadTimeoutMs = 150)
            val firstConsumed = CompletableDeferred<Unit>()
            val collector = launch {
                HttpStreamingSupport.streamSseWithRetry(
                    client = client,
                    providerId = "test",
                    apiKey = "",
                    maxRetries = 0,
                    retryDelayBaseMs = 0,
                    buildRequest = { Request.Builder().url(server.url).build() },
                    onSseEvent = { type, data, fullContent, emit, _, _ ->
                        when (type) {
                            "delta" -> {
                                fullContent.append(data)
                                emit(LlmStreamEvent.ContentDelta(data))
                            }
                            "done" -> emit(LlmStreamEvent.Completed(fullContent.toString()))
                        }
                    },
                ).take(1).collect {
                    firstConsumed.complete(Unit)
                    CompletableDeferred<Unit>().await()
                }
            }
            firstConsumed.await()
            server.allWritten.await(5, TimeUnit.SECONDS)
            collector.cancelAndJoin()
            val events = HttpStreamingSupport.streamSseWithRetry(
                client = client,
                providerId = "test",
                apiKey = "",
                maxRetries = 0,
                retryDelayBaseMs = 0,
                buildRequest = { Request.Builder().url(server.url).build() },
                onSseEvent = { type, data, fullContent, emit, markCompleted, _ ->
                    when (type) {
                        "delta" -> {
                            fullContent.append(data)
                            emit(LlmStreamEvent.ContentDelta(data))
                        }
                        "done" -> markCompleted()
                    }
                },
            ).toList()
            assertEquals(events.joinToString { if (it is LlmStreamEvent.Failed) it.failure.toString() else it::class.simpleName.orEmpty() }, 600, events.filterIsInstance<LlmStreamEvent.ContentDelta>().size)
            assertEquals(600, events.filterIsInstance<LlmStreamEvent.Completed>().single().fullText.length)
        }
    }

    @Test
    fun `idle SSE read timeout releases permit for the next request`() = runBlocking {
        StreamingServer(stallFirst = true).use { server ->
            val client = HttpStreamingSupport.defaultClient(idleReadTimeoutMs = 150)
            val permits = Semaphore(2)
            val started = System.nanoTime()
            permits.withPermit {
                val events = HttpStreamingSupport.streamSseWithRetry(
                    client = client,
                    providerId = "test",
                    apiKey = "",
                    maxRetries = 0,
                    retryDelayBaseMs = 0,
                    buildRequest = { Request.Builder().url(server.url).build() },
                    onSseEvent = { _, _, _, emit, _, _ -> emit(LlmStreamEvent.ContentDelta("x")) },
                ).toList()
                assertTrue(events.any { it is LlmStreamEvent.Failed })
            }
            assertTrue((System.nanoTime() - started) < 1_000_000_000L)
            assertTrue(permits.tryAcquire())
            assertTrue(permits.tryAcquire())
            val events = HttpStreamingSupport.streamSseWithRetry(
                client = client,
                providerId = "test",
                apiKey = "",
                maxRetries = 0,
                retryDelayBaseMs = 0,
                buildRequest = { Request.Builder().url(server.url).build() },
                onSseEvent = { type, data, fullContent, emit, _, _ ->
                    fullContent.append(data)
                    emit(LlmStreamEvent.ContentDelta(data))
                },
            ).toList()
            assertEquals(604, events.filterIsInstance<LlmStreamEvent.Completed>().single().fullText.length)
        }
    }

    @Test
    fun `Ollama NDJSON cancellation aborts stalled socket and releases permit`() = runBlocking {
        StreamingServer(stallFirst = true).use { server ->
            val client = HttpStreamingSupport.defaultClient(idleReadTimeoutSeconds = 30)
            val permits = Semaphore(2)
            val job = launch {
                permits.withPermit {
                    HttpStreamingSupport.streamNdjsonWithRetry(
                        client = client,
                        providerId = "ollama",
                        apiKey = "",
                        maxRetries = 0,
                        retryDelayBaseMs = 0,
                        buildRequest = { Request.Builder().url(server.url.replace("/stream", "/ndjson")).build() },
                        onLine = { _, _, _, _, _ -> },
                    ).collect()
                }
            }
            server.stalled.await(5, TimeUnit.SECONDS)
            val started = System.nanoTime()
            job.cancelAndJoin()
            assertTrue((System.nanoTime() - started) < 1_000_000_000L)
            assertTrue(permits.tryAcquire())
            assertTrue(permits.tryAcquire())

        }
    }

    @Test
    fun `AI factory retains base pool dispatcher and redirect guards`() {
        val base = OkHttpClient()
        fun client(adapter: LlmProviderPort): OkHttpClient = adapter.javaClass.getDeclaredField("client").apply {
            isAccessible = true
        }.get(adapter) as OkHttpClient

        val adapters = AiRuntimeFactory.defaultAdapters(base)
        assertEquals(base.connectionPool, client(adapters.getValue(ProviderKind.OPENAI_COMPAT)).connectionPool)
        assertEquals(base.dispatcher, client(adapters.getValue(ProviderKind.GEMINI)).dispatcher)
        assertEquals(base.connectionPool, client(adapters.getValue(ProviderKind.OLLAMA)).connectionPool)
        assertFalse(client(adapters.getValue(ProviderKind.ANTHROPIC)).followSslRedirects)
        assertFalse(client(adapters.getValue(ProviderKind.ANTHROPIC)).followRedirects)
    }

    private class StreamingServer(private val stallFirst: Boolean = false) : Closeable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val executor = java.util.concurrent.Executors.newCachedThreadPool()
        private val requests = AtomicInteger()
        val url = "http://127.0.0.1:${server.localPort}/stream"
        val stalled = CountDownLatch(1)
        val allWritten = CountDownLatch(1)

        init {
            executor.submit {
                while (!server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    executor.submit { handle(socket) }
                }
            }
        }

        private fun handle(socket: Socket) = socket.use {
            val input = it.getInputStream()
            val headers = ByteArrayOutputStream()
            var previous = 0
            while (true) {
                val next = input.read()
                if (next < 0) return@use
                headers.write(next)
                if (previous == '\r'.code && next == '\n'.code && headers.toString(Charsets.ISO_8859_1.name()).endsWith("\r\n\r\n")) break
                previous = next
            }
            val request = headers.toString(Charsets.ISO_8859_1.name())
            if (request.contains("Content-Length:")) {
                val length = Regex("Content-Length: (\\d+)").find(request)!!.groupValues[1].toInt()
                input.readNBytes(length)
            }
            val ndjson = request.startsWith("GET /ndjson ")
            if (stallFirst && requests.incrementAndGet() == 1) {
                it.getOutputStream().write(
                    "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\n".toByteArray(),
                )
                it.getOutputStream().flush()
                stalled.countDown()
                CountDownLatch(1).await()
                return@use
            }
            val body = if (ndjson) {
                "{\"done\":true}\n".toByteArray()
            } else {
                buildString {
                    repeat(600) { append("event: delta\ndata: x\n\n") }
                    append("event: done\ndata: done\n\n")
                }.toByteArray()
            }
            val bytes = body
            it.getOutputStream().write(
                "HTTP/1.1 200 OK\r\nContent-Type: ${if (ndjson) "application/x-ndjson" else "text/event-stream"}\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-cache\r\n\r\n".toByteArray(),
            )
            it.getOutputStream().write(bytes)
            it.getOutputStream().flush()
            allWritten.countDown()
        }

        override fun close() {
            server.close()
            executor.shutdownNow()
        }
    }
}
