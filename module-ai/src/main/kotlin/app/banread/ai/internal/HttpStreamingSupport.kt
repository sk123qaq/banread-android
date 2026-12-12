package app.banread.ai.internal

import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.EndpointUrlPolicy
import app.banread.model.LlmPromptRequest
import app.banread.model.LlmStreamEvent
import app.banread.model.TokenUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.DisposableHandle
import kotlin.coroutines.resume
import kotlin.random.Random

internal data class ResolvedModelContext(val modelId: String) : CoroutineContext.Element {
    override val key: CoroutineContext.Key<*> get() = Key

    companion object Key : CoroutineContext.Key<ResolvedModelContext>
}

internal suspend fun resolveEffectiveModel(fallback: String): String =
    currentCoroutineContext()[ResolvedModelContext]?.modelId?.takeIf { it.isNotBlank() } ?: fallback

internal object Redactor {
    private val bearerHeaderPattern = Regex("""(?i)(Authorization\s*:\s*Bearer\s+)[^\s,;"]+""")
    private val bearerTokenPattern = Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-+=/]{8,}""")
    private val apiKeyHeaderPattern = Regex("""(?i)((?:x-api-key|x-goog-api-key)\s*[:=]\s*)[^\s,;"]+""")
    private val queryKeyPattern = Regex("""(?i)([?&]key=)[^&\s]+""")
    private val skPattern = Regex("""\bsk-[A-Za-z0-9_-]{8,}\b""")
    private val aizaPattern = Regex("""\bAIza[A-Za-z0-9_-]{10,}\b""")

    fun redact(text: String, vararg secrets: String): String {
        var out = text
        for (secret in secrets) {
            if (secret.isNotBlank()) {
                out = out.replace(secret, "[REDACTED]")
            }
        }
        out = bearerHeaderPattern.replace(out, "$1[REDACTED]")
        out = bearerTokenPattern.replace(out, "$1[REDACTED]")
        out = apiKeyHeaderPattern.replace(out, "$1[REDACTED]")
        out = queryKeyPattern.replace(out, "$1[REDACTED]")
        out = skPattern.replace(out, "[REDACTED]")
        out = aizaPattern.replace(out, "[REDACTED]")
        return out
    }
}

/** Accumulates provider-reported token usage across the events of one stream attempt. */
internal class UsageAccumulator {
    private var inputTokens: Long? = null
    private var outputTokens: Long? = null
    private var totalTokens: Long? = null

    @Synchronized
    fun record(usage: TokenUsage?) {
        if (usage == null) return
        if (usage.inputTokens != null) inputTokens = usage.inputTokens
        if (usage.outputTokens != null) outputTokens = usage.outputTokens
        if (usage.totalTokens != null) totalTokens = usage.totalTokens
    }

    @Synchronized
    fun snapshot(): TokenUsage? {
        if (inputTokens == null && outputTokens == null && totalTokens == null) return null
        return TokenUsage(inputTokens = inputTokens, outputTokens = outputTokens, totalTokens = totalTokens)
    }
}

internal const val DEFAULT_STREAM_IDLE_READ_TIMEOUT_SECONDS = 90L

internal object HttpStreamingSupport {
    val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun defaultClient(idleReadTimeoutSeconds: Long = DEFAULT_STREAM_IDLE_READ_TIMEOUT_SECONDS): OkHttpClient =
        defaultClient(baseClient = null, idleReadTimeoutSeconds = idleReadTimeoutSeconds)

    fun defaultClient(
        baseClient: OkHttpClient? = null,
        idleReadTimeoutSeconds: Long = DEFAULT_STREAM_IDLE_READ_TIMEOUT_SECONDS,
        idleReadTimeoutMs: Long? = null,
    ): OkHttpClient {
        val readTimeoutMillis = idleReadTimeoutMs ?: TimeUnit.SECONDS.toMillis(idleReadTimeoutSeconds)
        val base: OkHttpClient = baseClient ?: OkHttpClient()
        return base.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(readTimeoutMillis, TimeUnit.MILLISECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .followSslRedirects(false)
            .followRedirects(false)
            .proxySelector(CleartextGuardProxySelector)
            .addNetworkInterceptor { chain ->
                EndpointUrlPolicy.checkTransportAllowed(chain.request().url.scheme, chain.request().url.host)
                chain.proceed(chain.request())
            }
            .build()
    }

    private object CleartextGuardProxySelector : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            if (uri != null) {
                EndpointUrlPolicy.checkTransportAllowed(uri)
            }
            return getDefault()?.select(uri) ?: listOf(Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, sa: java.net.SocketAddress?, ioe: IOException?) {
            getDefault()?.connectFailed(uri, sa, ioe)
        }
    }

    private fun transportFailure(providerId: String, request: Request, apiKey: String): LlmStreamEvent.Failed? =
        try {
            EndpointUrlPolicy.checkTransportAllowed(request.url.scheme, request.url.host)
            null
        } catch (ex: IOException) {
            LlmStreamEvent.Failed(
                AppFailure.ProviderAuthOrQuota(
                    providerId = providerId,
                    httpCode = null,
                    message = Redactor.redact(ex.message ?: "Transport blocked", apiKey),
                ),
            )
        }

    fun parseRetryAfterMs(headerValue: String?): Long? {
        val raw = headerValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { seconds ->
            return seconds.coerceIn(0L, 60L) * 1000L
        }
        return runCatching {
            val target = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME)
            Duration.between(ZonedDateTime.now(), target).toMillis().coerceIn(0L, 60_000L)
        }.getOrNull()
    }

    fun computeBackoffMs(attempt: Int, retryAfterHeader: String?, baseDelayMs: Long): Long {
        parseRetryAfterMs(retryAfterHeader)?.let { return it }
        val exp = baseDelayMs * (1L shl attempt.coerceAtMost(6))
        val jitter = if (baseDelayMs > 1L) Random.nextLong(0L, baseDelayMs / 2L + 1L) else 0L
        return (exp + jitter).coerceAtMost(30_000L)
    }

    fun isRetryableStatus(code: Int?): Boolean = code == 429 || code == 503

    private sealed interface AttemptOutcome {
        data object Done : AttemptOutcome
        data class Retry(val delayMs: Long) : AttemptOutcome
    }

    fun streamSseWithRetry(
        client: OkHttpClient,
        providerId: String,
        apiKey: String,
        maxRetries: Int,
        retryDelayBaseMs: Long,
        buildRequest: suspend () -> Request,
        onSseEvent: (
            eventType: String?,
            data: String,
            fullContent: StringBuilder,
            emit: (LlmStreamEvent) -> Unit,
            markCompleted: () -> Unit,
            recordUsage: (TokenUsage) -> Unit,
        ) -> Unit,
    ): Flow<LlmStreamEvent> = flow {
        val factory = EventSources.createFactory(client)
        var attempt = 0
        while (true) {
            val request = buildRequest()
            transportFailure(providerId, request, apiKey)?.let { failure ->
                emit(failure)
                return@flow
            }
            var retryDelayMs: Long? = null
            var terminalFailure: LlmStreamEvent.Failed? = null
            var completedNormally = false

            val attemptFlow = callbackFlow {
                val emittedAnyDelta = AtomicBoolean(false)
                val completed = AtomicBoolean(false)
                val cancelled = AtomicBoolean(false)
                val fullContent = StringBuilder()
                val usageAccumulator = UsageAccumulator()
                val sourceRef = AtomicReference<EventSource?>(null)

                val listener = object : EventSourceListener() {
                    override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                        if (cancelled.get() || completed.get()) return
                        try {
                            onSseEvent(
                                type,
                                data,
                                fullContent,
                                { ev ->
                                    if (ev is LlmStreamEvent.ThinkingDelta || ev is LlmStreamEvent.ContentDelta) {
                                        emittedAnyDelta.set(true)
                                    }
                                    if (ev is LlmStreamEvent.Completed) {
                                        if (completed.compareAndSet(false, true)) {
                                            trySend(ev)
                                        }
                                    } else if (ev is LlmStreamEvent.Failed) {
                                        if (completed.compareAndSet(false, true)) {
                                            trySend(redactFailedEvent(ev, apiKey))
                                        }
                                    } else {
                                        trySend(ev)
                                    }
                                },
                                {
                                    if (completed.compareAndSet(false, true)) {
                                        trySend(LlmStreamEvent.Completed(fullContent.toString(), usageAccumulator.snapshot()))
                                    }
                                    eventSource.cancel()
                                    close()
                                },
                                { usage -> usageAccumulator.record(usage) },
                            )
                            if (completed.get()) {
                                eventSource.cancel()
                                close()
                            }
                        } catch (ex: Exception) {
                            if (completed.compareAndSet(false, true)) {
                                trySend(
                                    LlmStreamEvent.Failed(
                                        AppFailure.ProviderAuthOrQuota(
                                            providerId = providerId,
                                            httpCode = null,
                                            message = Redactor.redact(ex.message ?: "SSE parse failure", apiKey),
                                        ),
                                    ),
                                )
                            }
                            eventSource.cancel()
                            close()
                        }
                    }

                    override fun onClosed(eventSource: EventSource) {
                        if (!cancelled.get() && completed.compareAndSet(false, true)) {
                            trySend(LlmStreamEvent.Completed(fullContent.toString(), usageAccumulator.snapshot()))
                        }
                        close()
                    }

                    override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                        if (cancelled.get() || completed.get()) {
                            close()
                            return
                        }
                        val code = response?.code
                        val retryAfter = response?.header("Retry-After")
                        val rawBody = runCatching { response?.body?.string().orEmpty() }.getOrDefault("")
                        response?.close()

                        if (!emittedAnyDelta.get() && attempt < maxRetries &&
                            (isRetryableStatus(code) ||
                                (code == null && t is IOException && t !is java.net.ProtocolException))
                        ) {
                            retryDelayMs = computeBackoffMs(attempt, retryAfter, retryDelayBaseMs)
                            close()
                            return
                        }

                        val readable = ProviderErrorText.readable(code, rawBody, t?.message)
                        AiLog.failure(
                            providerId = providerId,
                            httpCode = code,
                            url = request.url.toString(),
                            type = ProviderErrorText.parse(rawBody).type,
                            redactedBody = Redactor.redact(rawBody.ifBlank { t?.message.orEmpty() }, apiKey),
                        )
                        if (completed.compareAndSet(false, true)) {
                            trySend(
                                LlmStreamEvent.Failed(
                                    AppFailure.ProviderAuthOrQuota(
                                        providerId = providerId,
                                        httpCode = code,
                                        message = Redactor.redact(readable, apiKey),
                                    ),
                                ),
                            )
                        }
                        close()
                    }
                }

                val es = factory.newEventSource(request, listener)
                sourceRef.set(es)
                awaitClose {
                    cancelled.set(true)
                    sourceRef.get()?.cancel()
                }
            }.buffer(Channel.UNLIMITED)

            attemptFlow.collect { event ->
                when (event) {
                    is LlmStreamEvent.Completed -> {
                        completedNormally = true
                        emit(event)
                    }
                    is LlmStreamEvent.Failed -> {
                        terminalFailure = event
                    }
                    else -> emit(event)
                }
            }

            val delayMs = retryDelayMs
            if (delayMs != null) {
                attempt++
                delay(delayMs)
                continue
            }
            if (terminalFailure != null) {
                emit(terminalFailure!!)
            } else if (!completedNormally && currentCoroutineContext().isActive) {
                emit(LlmStreamEvent.Completed(""))
            }
            break
        }
    }

    @OptIn(InternalCoroutinesApi::class)
    fun streamNdjsonWithRetry(
        client: OkHttpClient,
        providerId: String,
        apiKey: String,
        maxRetries: Int,
        retryDelayBaseMs: Long,
        buildRequest: suspend () -> Request,
        onLine: (
            line: String,
            fullContent: StringBuilder,
            emit: (LlmStreamEvent) -> Unit,
            markCompleted: () -> Unit,
            recordUsage: (TokenUsage) -> Unit,
        ) -> Unit,
    ): Flow<LlmStreamEvent> = flow {
        var attempt = 0
        while (true) {
            val request = buildRequest()
            transportFailure(providerId, request, apiKey)?.let { failure ->
                emit(failure)
                return@flow
            }
            val call = client.newCall(request)
            var emittedAny = false
            var retryDelayMs: Long? = null
            var failedEvent: LlmStreamEvent.Failed? = null
            var completed = false
            val fullContent = StringBuilder()
            val usageAccumulator = UsageAccumulator()
            var cancelHandle: DisposableHandle? = null

            try {
                coroutineScope {
                    val job = currentCoroutineContext()[Job]
                    if (job != null) {
                        cancelHandle = job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { call.cancel() }
                    }
                    val response = call.execute()
                    response.use { resp ->
                        val code = resp.code
                        if (!resp.isSuccessful) {
                            val retryAfter = resp.header("Retry-After")
                            val rawBody = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                            if (attempt < maxRetries && isRetryableStatus(code)) {
                                retryDelayMs = computeBackoffMs(attempt, retryAfter, retryDelayBaseMs)
                                return@coroutineScope
                            }
                            val msg = ProviderErrorText.readable(code, rawBody)
                            AiLog.failure(
                                providerId = providerId,
                                httpCode = code,
                                url = request.url.toString(),
                                type = ProviderErrorText.parse(rawBody).type,
                                redactedBody = Redactor.redact(rawBody, apiKey),
                            )
                            failedEvent = LlmStreamEvent.Failed(
                                AppFailure.ProviderAuthOrQuota(
                                    providerId = providerId,
                                    httpCode = code,
                                    message = Redactor.redact(msg, apiKey),
                                ),
                            )
                            return@coroutineScope
                        }

                        val source = resp.body?.source()
                        if (source == null) {
                            emit(LlmStreamEvent.Completed(fullContent.toString(), usageAccumulator.snapshot()))
                            completed = true
                            return@coroutineScope
                        }
                        while (isActive && !completed) {
                            val line = source.readUtf8Line() ?: break
                            if (line.isBlank()) continue
                            val pending = mutableListOf<LlmStreamEvent>()
                            onLine(
                                line,
                                fullContent,
                                { ev -> pending += if (ev is LlmStreamEvent.Failed) redactFailedEvent(ev, apiKey) else ev },
                                {
                                    if (!completed) {
                                        completed = true
                                        pending += LlmStreamEvent.Completed(fullContent.toString(), usageAccumulator.snapshot())
                                    }
                                },
                                { usage -> usageAccumulator.record(usage) },
                            )
                            for (ev in pending) {
                                if (ev is LlmStreamEvent.ThinkingDelta || ev is LlmStreamEvent.ContentDelta) {
                                    emittedAny = true
                                }
                                if (ev is LlmStreamEvent.Completed || ev is LlmStreamEvent.Failed) {
                                    completed = true
                                }
                                emit(ev)
                            }
                        }
                        if (!completed && isActive) {
                            emit(LlmStreamEvent.Completed(fullContent.toString(), usageAccumulator.snapshot()))
                            completed = true
                        }
                    }
                }
            } catch (ce: CancellationException) {
                call.cancel()
                throw ce
            } catch (ex: IOException) {
                if (!emittedAny && attempt < maxRetries && ex !is java.net.ProtocolException) {
                    retryDelayMs = computeBackoffMs(attempt, null, retryDelayBaseMs)
                } else {
                    failedEvent = LlmStreamEvent.Failed(
                        AppFailure.ProviderAuthOrQuota(
                            providerId = providerId,
                            httpCode = null,
                            message = Redactor.redact(ex.message ?: "Network failure", apiKey),
                        ),
                    )
                }
            } catch (ex: Exception) {
                failedEvent = LlmStreamEvent.Failed(
                    AppFailure.ProviderAuthOrQuota(
                        providerId = providerId,
                        httpCode = null,
                        message = Redactor.redact(ex.message ?: "Stream error", apiKey),
                    ),
                )
            } finally {
                cancelHandle?.dispose()
                if (!currentCoroutineContext().isActive) call.cancel()
            }

            val delayMs = retryDelayMs
            if (delayMs != null) {
                attempt++
                delay(delayMs)
                continue
            }
            if (failedEvent != null) {
                emit(failedEvent!!)
            }
            break
        }
    }.flowOn(Dispatchers.IO)

    fun jsonBody(jsonText: String) = jsonText.toRequestBody(jsonMediaType)

    suspend fun executeJsonGet(
        client: OkHttpClient,
        providerId: String,
        apiKey: String,
        request: Request,
    ): Result<JsonObject> {
        val blocked = try {
            EndpointUrlPolicy.checkTransportAllowed(request.url.scheme, request.url.host)
            null
        } catch (ex: IOException) {
            AppFailureException(AppFailure.NetworkOrSyncConflict(ex.message ?: "Transport blocked"))
        }
        if (blocked != null) return Result.failure(blocked)
        return suspendCancellableCoroutine { cont ->
        val effectiveClient = if (client.callTimeoutMillis == 0 || client.readTimeoutMillis == 0) {
            client.newBuilder()
                .apply {
                    if (client.readTimeoutMillis == 0) readTimeout(15, TimeUnit.SECONDS)
                    if (client.callTimeoutMillis == 0) callTimeout(20, TimeUnit.SECONDS)
                }
                .build()
        } else {
            client
        }
        val call = effectiveClient.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isActive) return
                    val msg = Redactor.redact(e.message ?: "Network failure", apiKey)
                    cont.resume(
                        Result.failure(
                            AppFailureException(
                                AppFailure.ProviderAuthOrQuota(
                                    providerId = providerId,
                                    httpCode = null,
                                    message = msg,
                                ),
                            ),
                        ),
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (!cont.isActive) return
                        val code = resp.code
                        val bodyText = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                        if (!resp.isSuccessful) {
                            val readable = ProviderErrorText.readable(code, bodyText, resp.message)
                            AiLog.failure(
                                providerId = providerId,
                                httpCode = code,
                                url = request.url.toString(),
                                type = ProviderErrorText.parse(bodyText).type,
                                redactedBody = Redactor.redact(bodyText, apiKey),
                            )
                            cont.resume(
                                Result.failure(
                                    AppFailureException(
                                        AppFailure.ProviderAuthOrQuota(
                                            providerId = providerId,
                                            httpCode = code,
                                            message = Redactor.redact(readable, apiKey),
                                        ),
                                    ),
                                ),
                            )
                            return
                        }
                        val parsed = runCatching {
                            jsonParser.parseToJsonElement(bodyText).jsonObject
                        }
                        if (parsed.isSuccess) {
                            cont.resume(Result.success(parsed.getOrThrow()))
                        } else {
                            val ex = parsed.exceptionOrNull()
                            cont.resume(
                                Result.failure(
                                    AppFailureException(
                                        AppFailure.ProviderAuthOrQuota(
                                            providerId = providerId,
                                            httpCode = code,
                                            message = Redactor.redact(ex?.message ?: "Invalid JSON response", apiKey),
                                        ),
                                    ),
                                ),
                            )
                        }
                    }
                }
            },
        )
        }
    }

    private fun redactFailedEvent(event: LlmStreamEvent.Failed, apiKey: String): LlmStreamEvent.Failed {
        val failure = event.failure
        if (failure !is AppFailure.ProviderAuthOrQuota) return event
        val redacted = Redactor.redact(failure.message, apiKey)
        return if (redacted == failure.message) {
            event
        } else {
            LlmStreamEvent.Failed(failure.copy(message = redacted))
        }
    }
}
