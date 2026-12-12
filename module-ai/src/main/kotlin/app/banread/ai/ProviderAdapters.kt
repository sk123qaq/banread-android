package app.banread.ai

import app.banread.ai.internal.AiLog
import app.banread.ai.internal.HttpStreamingSupport
import app.banread.ai.internal.OpenCodeSession
import app.banread.ai.internal.ProviderErrorText
import app.banread.ai.internal.Redactor
import app.banread.ai.internal.resolveEffectiveModel
import app.banread.model.AppFailure
import app.banread.model.DiscoveredModel
import app.banread.model.LlmPromptRequest
import app.banread.model.LlmProviderPort
import app.banread.model.LlmStreamEvent
import app.banread.model.ProviderCapabilities
import app.banread.model.ProviderKind
import app.banread.model.TokenUsage
import app.banread.model.ThinkingLevel
import app.banread.model.resolveModelsEndpoint
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64

/**
 * OpenAI-compatible SSE + model-discovery adapter.
 * Maps [ThinkingLevel] (`LOW` -> `"low"`, `MEDIUM` -> `"medium"`, `HIGH` -> `"high"`, `MAX` -> `"high"`
 * for broad OpenAI-compat gateway support) to `reasoning_effort`, omitting it on `OFF`.
 */
class OpenAiCompatAdapter(
    private val defaultModelId: String = "gpt-4o-mini",
    override val capabilities: ProviderCapabilities = ProviderCapabilities(
        supportsJsonSchema = true,
        supportsVision = true,
        contextWindow = 128_000,
    ),
    private val client: OkHttpClient = HttpStreamingSupport.defaultClient(),
    private val retryDelayBaseMs: Long = 250L,
    private val maxRetries: Int = 3,
) : LlmProviderPort {

    override suspend fun listModels(endpoint: String, apiKey: String): Result<List<DiscoveredModel>> {
        val url = resolveModelsEndpoint(ProviderKind.OPENAI_COMPAT, endpoint)
        val request = Request.Builder()
            .url(url)
            .apply {
                if (apiKey.isNotBlank()) {
                    header("Authorization", "Bearer $apiKey")
                }
            }
            .header("Accept", "application/json")
            .get()
            .build()
        return HttpStreamingSupport.executeJsonGet(client, "openai_compat", apiKey, request).map { root ->
            val items = root["data"] as? JsonArray ?: return@map emptyList()
            val seen = linkedSetOf<String>()
            items.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val id = obj.stringOrNull("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                if (!seen.add(id)) return@mapNotNull null
                val displayName = obj.stringOrNull("name")?.takeIf { it.isNotBlank() }
                    ?: obj.stringOrNull("display_name")?.takeIf { it.isNotBlank() }
                    ?: id
                val ownedBy = obj.stringOrNull("owned_by")?.takeIf { it.isNotBlank() }
                DiscoveredModel(
                    id = id,
                    displayName = displayName,
                    ownedBy = ownedBy,
                )
            }
        }
    }

    override fun stream(endpoint: String, apiKey: String, payload: LlmPromptRequest): Flow<LlmStreamEvent> {
        val url = resolveEndpoint(endpoint)
        return HttpStreamingSupport.streamSseWithRetry(
            client = client,
            providerId = payload.providerId ?: "openai_compat",
            apiKey = apiKey,
            maxRetries = maxRetries,
            retryDelayBaseMs = retryDelayBaseMs,
            buildRequest = {
                val model = resolveEffectiveModel(defaultModelId)
                val bodyJson = buildPayloadJson(model, payload, url)
                buildHttpRequest(url, apiKey, payload, model, bodyJson)
            },
            onSseEvent = { _, data, fullContent, emit, markCompleted, recordUsage ->
                val trimmed = data.trim()
                if (trimmed == "[DONE]") {
                    markCompleted()
                    return@streamSseWithRetry
                }
                if (trimmed.isEmpty()) return@streamSseWithRetry
                val root = HttpStreamingSupport.jsonParser.parseToJsonElement(trimmed).jsonObject
                val errorObj = root["error"]
                if (errorObj is JsonObject) {
                    val rawError = errorObj.toString()
                    val parsed = ProviderErrorText.parse(rawError)
                    AiLog.failure(
                        providerId = payload.providerId ?: "openai_compat",
                        httpCode = null,
                        url = url,
                        type = parsed.type,
                        redactedBody = Redactor.redact(rawError, apiKey),
                    )
                    emit(
                        LlmStreamEvent.Failed(
                            AppFailure.ProviderAuthOrQuota(
                                providerId = payload.providerId ?: "openai_compat",
                                httpCode = null,
                                message = Redactor.redact(ProviderErrorText.readable(null, rawError), apiKey),
                            ),
                        ),
                    )
                    return@streamSseWithRetry
                }
                openAiUsage(root["usage"] as? JsonObject)?.let(recordUsage)
                val choices = root["choices"] as? JsonArray ?: return@streamSseWithRetry
                val first = choices.firstOrNull() as? JsonObject ?: return@streamSseWithRetry
                val delta = first["delta"] as? JsonObject
                if (delta != null) {
                    val reasoning = delta.stringOrNull("reasoning_content") ?: delta.stringOrNull("reasoning")
                    if (!reasoning.isNullOrEmpty()) {
                        emit(LlmStreamEvent.ThinkingDelta(reasoning))
                    }
                    val content = delta.stringOrNull("content")
                    if (!content.isNullOrEmpty()) {
                        fullContent.append(content)
                        emit(LlmStreamEvent.ContentDelta(content))
                    }
                }
            },
        )
    }

    /**
     * Builds the inference request. Kept internal so unit tests can assert the exact URL and
     * headers without hitting the network: OpenCode Go rejects requests that miss its
     * conversation header with HTTP 400 `MissingSessionID`.
     */
    internal fun buildHttpRequest(
        url: String,
        apiKey: String,
        payload: LlmPromptRequest,
        model: String,
        bodyJson: JsonObject,
    ): Request {
        val isOpenCode = OpenCodeSession.isOpenCodeHost(url)
        val builder = Request.Builder().url(url)
        if (apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer $apiKey")
        }
        builder.header("Accept", "text/event-stream")
        if (isOpenCode) {
            builder.header(
                OpenCodeSession.HEADER,
                OpenCodeSession.headerValue(payload.conversationId ?: payload.providerId ?: defaultModelId),
            )
            builder.header("User-Agent", OpenCodeSession.USER_AGENT)
        }
        AiLog.request(
            providerId = payload.providerId ?: "openai_compat",
            model = model,
            url = url,
            hasOpenCodeSession = isOpenCode,
        )
        return builder.post(HttpStreamingSupport.jsonBody(bodyJson.toString())).build()
    }

    private fun resolveEndpoint(endpoint: String): String {
        val clean = endpoint.trim().trimEnd('/')
        return when {
            clean.endsWith("/chat/completions") -> clean
            clean.endsWith("/v1") -> "$clean/chat/completions"
            else -> "$clean/v1/chat/completions"
        }
    }

    private fun buildPayloadJson(model: String, payload: LlmPromptRequest, url: String): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", true)
        if (supportsStreamUsageOption(url)) {
            put(
                "stream_options",
                buildJsonObject {
                    put("include_usage", true)
                },
            )
        }
        put(
            "messages",
            buildJsonArray {
                if (payload.systemPrompt.isNotBlank()) {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", payload.systemPrompt)
                        },
                    )
                }
                add(
                    buildJsonObject {
                        put("role", "user")
                        val png = payload.imagePngBytes
                        if (png != null) {
                            val b64 = Base64.getEncoder().encodeToString(png)
                            put(
                                "content",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "text")
                                            put("text", payload.userPrompt)
                                        },
                                    )
                                    add(
                                        buildJsonObject {
                                            put("type", "image_url")
                                            put(
                                                "image_url",
                                                buildJsonObject {
                                                    put("url", "data:image/png;base64,$b64")
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        } else {
                            put("content", payload.userPrompt)
                        }
                    },
                )
            },
        )
        if (payload.expectJson && capabilities.supportsJsonSchema &&
            (payload.userCapabilities?.supportsJsonSchema ?: capabilities.supportsJsonSchema)) {
            put(
                "response_format",
                buildJsonObject {
                    put("type", "json_object")
                },
            )
        }
        payload.maxOutputTokens?.let { put("max_tokens", it) }
        val reasoningEffort = when (payload.thinkingLevel) {
            ThinkingLevel.OFF -> null
            ThinkingLevel.LOW -> "low"
            ThinkingLevel.MEDIUM -> "medium"
            ThinkingLevel.HIGH -> "high"
            ThinkingLevel.MAX -> "high"
        }
        if (reasoningEffort != null) {
            put("reasoning_effort", reasoningEffort)
        }
    }
}

private val STREAM_USAGE_HOSTS = setOf(
    "api.openai.com",
    "api.deepseek.com",
    "openrouter.ai",
    "api.siliconflow.cn",
    "dashscope.aliyuncs.com",
    "generativelanguage.googleapis.com",
)

private fun supportsStreamUsageOption(url: String): Boolean {
    val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: return false
    return host in STREAM_USAGE_HOSTS
}

internal fun openAiUsage(usage: JsonObject?): TokenUsage? {
    if (usage == null) return null
    val input = usage.longOrNull("prompt_tokens") ?: usage.longOrNull("input_tokens")
    val output = usage.longOrNull("completion_tokens") ?: usage.longOrNull("output_tokens")
    val total = usage.longOrNull("total_tokens")
    if (input == null && output == null && total == null) return null
    return TokenUsage(inputTokens = input, outputTokens = output, totalTokens = total)
}

class GeminiAdapter(
    private val defaultModelId: String = "gemini-2.5-flash",
    override val capabilities: ProviderCapabilities = ProviderCapabilities(
        supportsJsonSchema = true,
        supportsVision = true,
        contextWindow = 1_000_000,
    ),
    private val client: OkHttpClient = HttpStreamingSupport.defaultClient(),
    private val retryDelayBaseMs: Long = 250L,
    private val maxRetries: Int = 3,
) : LlmProviderPort {

    override suspend fun listModels(endpoint: String, apiKey: String): Result<List<DiscoveredModel>> {
        val url = resolveModelsEndpoint(ProviderKind.GEMINI, endpoint)
        val request = Request.Builder()
            .url(url)
            .apply {
                if (apiKey.isNotBlank()) {
                    header("x-goog-api-key", apiKey)
                }
            }
            .header("Accept", "application/json")
            .get()
            .build()
        return HttpStreamingSupport.executeJsonGet(client, "gemini", apiKey, request).map { root ->
            val items = root["models"] as? JsonArray ?: return@map emptyList()
            data class Candidate(val model: DiscoveredModel, val supportsGenerateContent: Boolean)
            val parsed = items.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val rawName = obj.stringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val id = rawName.removePrefix("models/")
                val displayName = obj.stringOrNull("displayName")?.takeIf { it.isNotBlank() } ?: id
                val methodsArr = obj["supportedGenerationMethods"] as? JsonArray
                val supportsGen = if (methodsArr == null) {
                    true
                } else {
                    methodsArr.any { m -> (m as? JsonPrimitive)?.contentOrNull == "generateContent" }
                }
                Candidate(
                    model = DiscoveredModel(
                        id = id,
                        displayName = displayName,
                        ownedBy = "google",
                    ),
                    supportsGenerateContent = supportsGen,
                )
            }
            val preferred = parsed.filter { it.supportsGenerateContent }
            (if (preferred.isNotEmpty()) preferred else parsed).map { it.model }
        }
    }

    override fun stream(endpoint: String, apiKey: String, payload: LlmPromptRequest): Flow<LlmStreamEvent> {
        return HttpStreamingSupport.streamSseWithRetry(
            client = client,
            providerId = payload.providerId ?: "gemini",
            apiKey = apiKey,
            maxRetries = maxRetries,
            retryDelayBaseMs = retryDelayBaseMs,
            buildRequest = {
                val model = resolveEffectiveModel(defaultModelId)
                val url = resolveEndpoint(endpoint, model)
                val bodyJson = buildPayloadJson(payload)
                Request.Builder()
                    .url(url)
                    .apply {
                        if (apiKey.isNotBlank()) {
                            header("x-goog-api-key", apiKey)
                        }
                    }
                    .header("Accept", "text/event-stream")
                    .post(HttpStreamingSupport.jsonBody(bodyJson.toString()))
                    .build()
            },
            onSseEvent = { _, data, fullContent, emit, markCompleted, recordUsage ->
                val trimmed = data.trim()
                if (trimmed == "[DONE]") {
                    markCompleted()
                    return@streamSseWithRetry
                }
                if (trimmed.isEmpty()) return@streamSseWithRetry
                val root = HttpStreamingSupport.jsonParser.parseToJsonElement(trimmed).jsonObject
                geminiUsage(root["usageMetadata"] as? JsonObject)?.let(recordUsage)
                val errorObj = root["error"] as? JsonObject
                if (errorObj != null) {
                    val msg = errorObj["message"]?.jsonPrimitive?.contentOrNull ?: errorObj.toString()
                    emit(
                        LlmStreamEvent.Failed(
                            AppFailure.ProviderAuthOrQuota(
                                providerId = payload.providerId ?: "gemini",
                                httpCode = null,
                                message = Redactor.redact(msg, apiKey),
                            ),
                        ),
                    )
                    return@streamSseWithRetry
                }
                val candidates = root["candidates"] as? JsonArray ?: return@streamSseWithRetry
                val first = candidates.firstOrNull() as? JsonObject ?: return@streamSseWithRetry
                val content = first["content"] as? JsonObject
                val parts = content?.get("parts") as? JsonArray
                if (parts != null) {
                    for (partEl in parts) {
                        val part = partEl as? JsonObject ?: continue
                        val text = part.stringOrNull("text")
                        if (!text.isNullOrEmpty()) {
                            val isThought = part["thought"]?.jsonPrimitive?.booleanOrNull == true
                            if (isThought) {
                                emit(LlmStreamEvent.ThinkingDelta(text))
                            } else {
                                fullContent.append(text)
                                emit(LlmStreamEvent.ContentDelta(text))
                            }
                        }
                    }
                }
            },
        )
    }

    private fun resolveEndpoint(endpoint: String, model: String): String {
        val clean = endpoint.trim().trimEnd('/')
        return when {
            ":streamGenerateContent" in clean -> {
                if ("alt=sse" in clean) clean
                else if ('?' in clean) "$clean&alt=sse" else "$clean?alt=sse"
            }
            "/models/" in clean -> "$clean:streamGenerateContent?alt=sse"
            clean.endsWith("/v1beta") || clean.endsWith("/v1") ->
                "$clean/models/$model:streamGenerateContent?alt=sse"
            else -> "$clean/v1beta/models/$model:streamGenerateContent?alt=sse"
        }
    }

    private fun buildPayloadJson(payload: LlmPromptRequest): JsonObject = buildJsonObject {
        if (payload.systemPrompt.isNotBlank()) {
            put(
                "systemInstruction",
                buildJsonObject {
                    put(
                        "parts",
                        buildJsonArray {
                            add(buildJsonObject { put("text", payload.systemPrompt) })
                        },
                    )
                },
            )
        }
        put(
            "contents",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put(
                            "parts",
                            buildJsonArray {
                                add(buildJsonObject { put("text", payload.userPrompt) })
                                val png = payload.imagePngBytes
                                if (png != null) {
                                    add(
                                        buildJsonObject {
                                            put(
                                                "inlineData",
                                                buildJsonObject {
                                                    put("mimeType", "image/png")
                                                    put("data", Base64.getEncoder().encodeToString(png))
                                                },
                                            )
                                        },
                                    )
                                }
                            },
                        )
                    },
                )
            },
        )
        val thinkingBudget = thinkingBudgetTokens(payload.thinkingLevel)
        if (payload.expectJson || payload.maxOutputTokens != null || thinkingBudget != null) {
            put(
                "generationConfig",
                buildJsonObject {
                    if (payload.expectJson && capabilities.supportsJsonSchema &&
                        (payload.userCapabilities?.supportsJsonSchema ?: capabilities.supportsJsonSchema)) {
                        put("responseMimeType", "application/json")
                    }
                    payload.maxOutputTokens?.let { put("maxOutputTokens", it) }
                    if (thinkingBudget != null) {
                        put(
                            "thinkingConfig",
                            buildJsonObject {
                                put("includeThoughts", true)
                                put("thinkingBudget", thinkingBudget)
                            },
                        )
                    }
                },
            )
        }
    }
}

internal fun geminiUsage(metadata: JsonObject?): TokenUsage? {
    if (metadata == null) return null
    val prompt = metadata.longOrNull("promptTokenCount")
    val candidates = metadata.longOrNull("candidatesTokenCount")
    val thoughts = metadata.longOrNull("thoughtsTokenCount")
    val total = metadata.longOrNull("totalTokenCount")
    val output = if (candidates != null || thoughts != null) {
        (candidates ?: 0L) + (thoughts ?: 0L)
    } else {
        null
    }
    if (prompt == null && output == null && total == null) return null
    return TokenUsage(inputTokens = prompt, outputTokens = output, totalTokens = total)
}

class AnthropicAdapter(
    private val defaultModelId: String = "claude-sonnet-4-20250514",
    override val capabilities: ProviderCapabilities = ProviderCapabilities(
        supportsJsonSchema = false,
        supportsVision = true,
        contextWindow = 200_000,
    ),
    private val client: OkHttpClient = HttpStreamingSupport.defaultClient(),
    private val retryDelayBaseMs: Long = 250L,
    private val maxRetries: Int = 3,
) : LlmProviderPort {

    override suspend fun listModels(endpoint: String, apiKey: String): Result<List<DiscoveredModel>> {
        val url = resolveModelsEndpoint(ProviderKind.ANTHROPIC, endpoint)
        val request = Request.Builder()
            .url(url)
            .apply {
                if (apiKey.isNotBlank()) {
                    header("x-api-key", apiKey)
                }
            }
            .header("anthropic-version", "2023-06-01")
            .header("Accept", "application/json")
            .get()
            .build()
        return HttpStreamingSupport.executeJsonGet(client, "anthropic", apiKey, request).map { root ->
            val items = root["data"] as? JsonArray ?: return@map emptyList()
            items.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val id = obj.stringOrNull("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val displayName = obj.stringOrNull("display_name")?.takeIf { it.isNotBlank() } ?: id
                DiscoveredModel(
                    id = id,
                    displayName = displayName,
                    ownedBy = "anthropic",
                )
            }
        }
    }

    override fun stream(endpoint: String, apiKey: String, payload: LlmPromptRequest): Flow<LlmStreamEvent> {
        val url = resolveEndpoint(endpoint)
        return HttpStreamingSupport.streamSseWithRetry(
            client = client,
            providerId = payload.providerId ?: "anthropic",
            apiKey = apiKey,
            maxRetries = maxRetries,
            retryDelayBaseMs = retryDelayBaseMs,
            buildRequest = {
                val model = resolveEffectiveModel(defaultModelId)
                val bodyJson = buildPayloadJson(model, payload)
                Request.Builder()
                    .url(url)
                    .apply {
                        if (apiKey.isNotBlank()) {
                            header("x-api-key", apiKey)
                        }
                    }
                    .header("anthropic-version", "2023-06-01")
                    .header("Accept", "text/event-stream")
                    .post(HttpStreamingSupport.jsonBody(bodyJson.toString()))
                    .build()
            },
            onSseEvent = { eventType, data, fullContent, emit, markCompleted, recordUsage ->
                val trimmed = data.trim()
                if (trimmed.isEmpty()) return@streamSseWithRetry
                val root = HttpStreamingSupport.jsonParser.parseToJsonElement(trimmed).jsonObject
                val type = root.stringOrNull("type") ?: eventType.orEmpty()
                when (type) {
                    "message_start" -> {
                        val message = root["message"] as? JsonObject
                        anthropicUsage(message?.get("usage") as? JsonObject)?.let(recordUsage)
                    }
                    "message_delta" -> {
                        anthropicUsage(root["usage"] as? JsonObject)?.let(recordUsage)
                    }
                    "content_block_delta" -> {
                        val delta = root["delta"] as? JsonObject ?: return@streamSseWithRetry
                        when (delta.stringOrNull("type")) {
                            "thinking_delta" -> {
                                val thinking = delta.stringOrNull("thinking")
                                if (!thinking.isNullOrEmpty()) {
                                    emit(LlmStreamEvent.ThinkingDelta(thinking))
                                }
                            }
                            "text_delta" -> {
                                val text = delta.stringOrNull("text")
                                if (!text.isNullOrEmpty()) {
                                    fullContent.append(text)
                                    emit(LlmStreamEvent.ContentDelta(text))
                                }
                            }
                        }
                    }
                    "message_stop" -> markCompleted()
                    "error" -> {
                        val err = root["error"] as? JsonObject
                        val msg = err?.stringOrNull("message") ?: root.toString()
                        emit(
                            LlmStreamEvent.Failed(
                                AppFailure.ProviderAuthOrQuota(
                                    providerId = payload.providerId ?: "anthropic",
                                    httpCode = null,
                                    message = Redactor.redact(msg, apiKey),
                                ),
                            ),
                        )
                    }
                }
            },
        )
    }

    private fun resolveEndpoint(endpoint: String): String {
        val clean = endpoint.trim().trimEnd('/')
        return when {
            clean.endsWith("/messages") -> clean
            clean.endsWith("/v1") -> "$clean/messages"
            else -> "$clean/v1/messages"
        }
    }

    private fun buildPayloadJson(model: String, payload: LlmPromptRequest): JsonObject = buildJsonObject {
        val budgetTokens = thinkingBudgetTokens(payload.thinkingLevel)
        val requestedMax = payload.maxOutputTokens ?: 4096
        val effectiveMaxTokens = if (budgetTokens != null) maxOf(requestedMax, budgetTokens + 1024) else requestedMax
        put("model", model)
        put("max_tokens", effectiveMaxTokens)
        put("stream", true)
        if (budgetTokens != null) {
            put(
                "thinking",
                buildJsonObject {
                    put("type", "enabled")
                    put("budget_tokens", budgetTokens)
                },
            )
        }
        if (payload.systemPrompt.isNotBlank()) {
            put("system", payload.systemPrompt)
        }
        put(
            "messages",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "user")
                        val png = payload.imagePngBytes
                        if (png != null) {
                            put(
                                "content",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "image")
                                            put(
                                                "source",
                                                buildJsonObject {
                                                    put("type", "base64")
                                                    put("media_type", "image/png")
                                                    put("data", Base64.getEncoder().encodeToString(png))
                                                },
                                            )
                                        },
                                    )
                                    add(
                                        buildJsonObject {
                                            put("type", "text")
                                            put("text", payload.userPrompt)
                                        },
                                    )
                                },
                            )
                        } else {
                            put("content", payload.userPrompt)
                        }
                    },
                )
            },
        )
    }
}

internal fun anthropicUsage(usage: JsonObject?): TokenUsage? {
    if (usage == null) return null
    val input = usage.longOrNull("input_tokens")
    val cacheCreation = usage.longOrNull("cache_creation_input_tokens")
    val cacheRead = usage.longOrNull("cache_read_input_tokens")
    val output = usage.longOrNull("output_tokens")
    val effectiveInput = if (input != null || cacheCreation != null || cacheRead != null) {
        (input ?: 0L) + (cacheCreation ?: 0L) + (cacheRead ?: 0L)
    } else {
        null
    }
    if (effectiveInput == null && output == null) return null
    return TokenUsage(inputTokens = effectiveInput, outputTokens = output)
}

class OllamaAdapter(
    private val defaultModelId: String = "llama3.1",
    override val capabilities: ProviderCapabilities = ProviderCapabilities(
        supportsJsonSchema = true,
        supportsVision = true,
        contextWindow = 32_768,
    ),
    private val client: OkHttpClient = HttpStreamingSupport.defaultClient(),
    private val retryDelayBaseMs: Long = 250L,
    private val maxRetries: Int = 3,
) : LlmProviderPort {

    override suspend fun listModels(endpoint: String, apiKey: String): Result<List<DiscoveredModel>> {
        val url = resolveModelsEndpoint(ProviderKind.OLLAMA, endpoint)
        val request = Request.Builder()
            .url(url)
            .apply {
                if (apiKey.isNotBlank()) {
                    header("Authorization", "Bearer $apiKey")
                }
            }
            .header("Accept", "application/json")
            .get()
            .build()
        return HttpStreamingSupport.executeJsonGet(client, "ollama", apiKey, request).map { root ->
            val items = root["models"] as? JsonArray ?: return@map emptyList()
            items.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val name = obj.stringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: obj.stringOrNull("model")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                DiscoveredModel(
                    id = name,
                    displayName = name,
                    ownedBy = "ollama",
                )
            }
        }
    }

    override fun stream(endpoint: String, apiKey: String, payload: LlmPromptRequest): Flow<LlmStreamEvent> {
        val url = resolveEndpoint(endpoint)
        return HttpStreamingSupport.streamNdjsonWithRetry(
            client = client,
            providerId = payload.providerId ?: "ollama",
            apiKey = apiKey,
            maxRetries = maxRetries,
            retryDelayBaseMs = retryDelayBaseMs,
            buildRequest = {
                val model = resolveEffectiveModel(defaultModelId)
                val bodyJson = buildPayloadJson(model, payload)
                Request.Builder()
                    .url(url)
                    .apply {
                        if (apiKey.isNotBlank()) {
                            header("Authorization", "Bearer $apiKey")
                        }
                    }
                    .post(HttpStreamingSupport.jsonBody(bodyJson.toString()))
                    .build()
            },
            onLine = { line, fullContent, emit, markCompleted, recordUsage ->
                val root = HttpStreamingSupport.jsonParser.parseToJsonElement(line).jsonObject
                val errorText = root.stringOrNull("error")
                if (!errorText.isNullOrBlank()) {
                    emit(
                        LlmStreamEvent.Failed(
                            AppFailure.ProviderAuthOrQuota(
                                providerId = payload.providerId ?: "ollama",
                                httpCode = null,
                                message = Redactor.redact(errorText, apiKey),
                            ),
                        ),
                    )
                    return@streamNdjsonWithRetry
                }
                val message = root["message"] as? JsonObject
                if (message != null) {
                    val thinking = message.stringOrNull("thinking")
                    if (!thinking.isNullOrEmpty()) {
                        emit(LlmStreamEvent.ThinkingDelta(thinking))
                    }
                    val content = message.stringOrNull("content")
                    if (!content.isNullOrEmpty()) {
                        fullContent.append(content)
                        emit(LlmStreamEvent.ContentDelta(content))
                    }
                }
                if (root["done"]?.jsonPrimitive?.booleanOrNull == true) {
                    val promptEval = root.longOrNull("prompt_eval_count")
                    val eval = root.longOrNull("eval_count")
                    if (promptEval != null || eval != null) {
                        recordUsage(
                            TokenUsage(
                                inputTokens = promptEval,
                                outputTokens = eval,
                                totalTokens = (promptEval ?: 0L) + (eval ?: 0L),
                            ),
                        )
                    }
                    markCompleted()
                }
            },
        )
    }

    private fun resolveEndpoint(endpoint: String): String {
        val clean = endpoint.trim().trimEnd('/')
        return if (clean.endsWith("/api/chat")) clean else "$clean/api/chat"
    }

    private fun buildPayloadJson(model: String, payload: LlmPromptRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", true)
        if (payload.thinkingLevel != ThinkingLevel.OFF) {
            put("think", true)
        }
        if (payload.expectJson && capabilities.supportsJsonSchema &&
            (payload.userCapabilities?.supportsJsonSchema ?: capabilities.supportsJsonSchema)) {
            put("format", "json")
        }
        payload.maxOutputTokens?.let { maxTok ->
            put(
                "options",
                buildJsonObject {
                    put("num_predict", maxTok)
                },
            )
        }
        put(
            "messages",
            buildJsonArray {
                if (payload.systemPrompt.isNotBlank()) {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", payload.systemPrompt)
                        },
                    )
                }
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", payload.userPrompt)
                        val png = payload.imagePngBytes
                        if (png != null) {
                            put(
                                "images",
                                buildJsonArray {
                                    add(JsonPrimitive(Base64.getEncoder().encodeToString(png)))
                                },
                            )
                        }
                    },
                )
            },
        )
    }
}

private fun thinkingBudgetTokens(level: ThinkingLevel): Int? = when (level) {
    ThinkingLevel.OFF -> null
    ThinkingLevel.LOW -> 1024
    ThinkingLevel.MEDIUM -> 4096
    ThinkingLevel.HIGH -> 10240
    ThinkingLevel.MAX -> 24576
}

private fun JsonObject.stringOrNull(key: String): String? {
    val el: JsonElement = this[key] ?: return null
    val prim = el as? JsonPrimitive ?: return null
    return prim.contentOrNull
}

private fun JsonObject.longOrNull(key: String): Long? {
    val el: JsonElement = this[key] ?: return null
    val prim = el as? JsonPrimitive ?: return null
    return prim.contentOrNull?.toDoubleOrNull()?.toLong()
}
