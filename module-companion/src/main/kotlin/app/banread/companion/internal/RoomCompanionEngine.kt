package app.banread.companion.internal

import android.content.Context
import app.banread.model.AiRuntime
import app.banread.model.AppFailure
import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.CachedToolSummary
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionArchiveItem
import app.banread.model.CompanionShareEstimate
import app.banread.model.CompanionCacheStats
import app.banread.model.CompanionEngine
import app.banread.model.CompanionEvent
import app.banread.model.CompanionQaThreadSummary
import app.banread.model.CompanionQaTurn
import app.banread.model.CompanionRequest
import app.banread.model.DesktopCompanionNote
import app.banread.model.LibraryVault
import app.banread.model.LlmPromptRequest
import app.banread.model.LlmStreamEvent
import app.banread.model.ProfileToolbox
import app.banread.model.ReadProfileId
import app.banread.model.ReadingAnchor
import app.banread.model.ShareCompanionMergeResult
import app.banread.model.SharedCompanionArtifact
import app.banread.model.SharedCompanionPayload
import app.banread.model.SharedQaTurn
import app.banread.model.SyncCoordinator
import app.banread.model.TokenEstimate
import app.banread.model.ToolId
import app.banread.model.ToolScope
import app.banread.model.WorkId
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.ceil

internal class RoomCompanionEngine(
    private val libraryVault: LibraryVault,
    private val aiRuntime: AiRuntime,
    private val profileRegistry: ProfileRegistry,
    @Suppress("UNUSED_PARAMETER") syncCoordinator: SyncCoordinator? = null,
    private val db: CompanionDatabase,
    private val ownsDatabase: Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CompanionEngine, Closeable {

    private val dao = db.companionDao()
    private val qaAppendMutex = Mutex()
    private val contextBuilder = ContextBuilder(libraryVault)
    private val cacheImporter = DesktopCacheImporter(libraryVault, dao)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun close() {
        if (ownsDatabase) {
            db.close()
        }
    }

    override suspend fun deleteWorkData(workId: WorkId) {
        withContext(Dispatchers.IO) {
            dao.deleteAllForWork(workId.raw)
        }
    }

    override suspend fun recommendedTools(workId: WorkId): ProfileToolbox {
        val (profileId, subKind) = resolveWorkProfile(workId)
        val profile = profileRegistry.profileById(profileId)
        return ProfileToolbox(
            profileId = profile.readType,
            literatureSubKind = subKind,
            blueprints = profile.blueprints.map { it.toolId },
            extensions = profile.extensions.map { it.toolId },
        )
    }

    override fun runTool(request: CompanionRequest): Flow<CompanionEvent> = flow {
        val (profileId, subKind) = resolveWorkProfile(request.workId)
        val effectiveToolId = resolveEffectiveToolId(profileId, request.tool)

        val ctx = when (val outcome = contextBuilder.build(request.workId, request.scope)) {
            is ContextBuildOutcome.Unavailable -> {
                emit(CompanionEvent.Failure(AppFailure.CapacityPreflightBlocked(0L, outcome.reason)))
                return@flow
            }
            is ContextBuildOutcome.Ready -> outcome.context
        }

        val scopeKey = scopeKeyFor(request.scope)
        // 损坏缓存被移除后仍需继承原置顶标记，否则自愈重建会把收藏项降级为可被 LRU 淘汰。
        var evictedPinned = false

        if (!request.forceRefresh) {
            val exact = dao.getExactResult(
                workId = request.workId.raw,
                scopeKey = scopeKey,
                toolId = effectiveToolId,
                promptVersion = PromptCatalog.PROMPT_VERSION,
            )
            if (exact != null) {
                dao.touchResult(
                    workId = request.workId.raw,
                    scopeKey = scopeKey,
                    toolId = effectiveToolId,
                    promptVersion = PromptCatalog.PROMPT_VERSION,
                    nowMs = System.currentTimeMillis(),
                )
                val artifact = runCatchingCancellable {
                    json.decodeFromString(AuditedArtifact.serializer(), exact.artifactJson)
                }.logFailure("RoomCompanionEngine", "decode cached AuditedArtifact scope=$scopeKey tool=$effectiveToolId").getOrNull()
                if (artifact != null) {
                    val isStale = !isContentHashCompatible(exact.chapterContentSha256, ctx.chapterContentSha256)
                    emit(
                        CompanionEvent.CachedHit(
                            artifact = artifact,
                            isStale = isStale,
                            isPinned = exact.isPinned,
                            tokenCost = exact.tokenCost,
                        ),
                    )
                    return@flow
                }
                evictedPinned = exact.isPinned
                runCatchingCancellable {
                    dao.deleteResult(
                        workId = request.workId.raw,
                        scopeKey = scopeKey,
                        toolId = effectiveToolId,
                        promptVersion = PromptCatalog.PROMPT_VERSION,
                    )
                }.logFailure("RoomCompanionEngine", "evict corrupt cached AuditedArtifact scope=$scopeKey")
            }
        }

        val builtPrompt = PromptCatalog.buildPrompt(
            toolId = ToolId(effectiveToolId),
            readProfileId = profileId,
            literatureSubKind = subKind,
            profileRegistry = profileRegistry,
            ctx = ctx,
        )

        val llmRequest = LlmPromptRequest(
            systemPrompt = builtPrompt.systemPrompt,
            userPrompt = builtPrompt.userPrompt,
            expectJson = builtPrompt.expectJson,
            conversationId = "companion:${request.workId.raw}",
        )

        var rawResponse = ""
        var completedTokens = 0L
        val startedMs = System.currentTimeMillis()
        val artifact: AuditedArtifact
        if (effectiveToolId == CompanionGuideAuditor.TOOL_ID) {
            val spec = profileRegistry.companionSpec(profileId, subKind)
            var currentPrompt = builtPrompt.userPrompt
            var outcome: CompanionGuideAuditOutcome? = null
            var lastMissing: List<String> = emptyList()
            var lastError: AppFailure? = null
            for (attempt in 0..1) {
                var attemptText: String? = null
                var attemptTokens: Long? = null
                var attemptFailed: AppFailure? = null
                aiRuntime.streamCompletion(llmRequest.copy(userPrompt = currentPrompt)).collect { event ->
                    when (event) {
                        is LlmStreamEvent.ThinkingDelta -> {
                            emit(CompanionEvent.StreamingDelta(delta = event.delta, isThinking = true))
                        }
                        is LlmStreamEvent.ContentDelta -> Unit
                        is LlmStreamEvent.Completed -> {
                            attemptText = event.fullText
                            attemptTokens = event.usage?.effectiveTotal
                        }
                        is LlmStreamEvent.Failed -> {
                            attemptFailed = event.failure
                        }
                    }
                }
                if (attemptFailed != null) {
                    emit(CompanionEvent.Failure(attemptFailed!!))
                    return@flow
                }
                rawResponse = attemptText.orEmpty()
                completedTokens += (attemptTokens ?: 0L)
                val audited = CompanionGuideAuditor.auditRawResponse(
                    rawText = rawResponse,
                    blocks = ctx.blocks,
                    chapterTitle = ctx.chapterTitle,
                    readType = profileId.raw,
                    elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L),
                )
                if (audited != null && audited.missingSections.isEmpty()) {
                    outcome = audited
                    break
                }
                lastMissing = audited?.missingSections ?: listOf("valid_json")
                lastError = AppFailure.NetworkOrSyncConflict(
                    if (audited == null) {
                        "模型返回未能解析为三态伴读 JSON，请重试"
                    } else {
                        "三态伴读缺少关键内容：${lastMissing.joinToString("、")}"
                    },
                )
                if (attempt == 0 && audited != null) {
                    currentPrompt = CompanionGuidePrompts.buildRetryUserPrompt(
                        originalUserPrompt = builtPrompt.userPrompt,
                        missing = audited.missingSections,
                        spec = spec,
                    )
                } else {
                    break
                }
            }
            val finalOutcome = outcome
            if (finalOutcome == null) {
                emit(CompanionEvent.Failure(lastError ?: AppFailure.NetworkOrSyncConflict("三态伴读生成未完成，请重试")))
                return@flow
            }
            artifact = finalOutcome.guide
        } else {
            var completedText: String? = null
            var singleTokens: Long? = null
            var failed: AppFailure? = null

            aiRuntime.streamCompletion(llmRequest).collect { event ->
                when (event) {
                    is LlmStreamEvent.ThinkingDelta -> {
                        emit(CompanionEvent.StreamingDelta(delta = event.delta, isThinking = true))
                    }
                    is LlmStreamEvent.ContentDelta -> {
                        if (!builtPrompt.expectJson) {
                            emit(CompanionEvent.StreamingDelta(delta = event.delta, isThinking = false))
                        }
                    }
                    is LlmStreamEvent.Completed -> {
                        completedText = event.fullText
                        singleTokens = event.usage?.effectiveTotal
                    }
                    is LlmStreamEvent.Failed -> {
                        failed = event.failure
                    }
                }
            }

            failed?.let {
                emit(CompanionEvent.Failure(it))
                return@flow
            }

            rawResponse = completedText.orEmpty()
            completedTokens = singleTokens ?: 0L
            artifact = if (builtPrompt.expectJson) {
                BlueprintAuditor.auditRawResponse(
                    rawText = rawResponse,
                    validBlockIds = ctx.validBlockIds,
                    fallbackBlockIds = ctx.fallbackBlockIds,
                    requestedBlueprint = builtPrompt.effectiveBlueprint,
                    requestedAction = builtPrompt.effectiveAction,
                )
            } else {
                AuditedArtifact.MarkdownReadCard(
                    caption = "${ctx.chapterTitle} · ${toolLabel(profileId, builtPrompt.effectiveAction)}",
                    readingNote = "可对照原文段落核验",
                    summary = rawResponse.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(140),
                    auditLog = listOf("Markdown伴读回答生成完成。"),
                    markdown = rawResponse,
                )
            }
        }

        val serialized = json.encodeToString(AuditedArtifact.serializer(), artifact)
        val now = System.currentTimeMillis()
        val approxTokens = ceil((builtPrompt.systemPrompt.length + builtPrompt.userPrompt.length + rawResponse.length) * 1.1).toLong()
        val tokenCost = completedTokens.takeIf { it > 0L } ?: approxTokens
        val previousPin = evictedPinned || (dao.getExactResult(
            workId = request.workId.raw,
            scopeKey = scopeKey,
            toolId = effectiveToolId,
            promptVersion = PromptCatalog.PROMPT_VERSION,
        )?.isPinned ?: false)
        dao.upsertAndEnforceLru(
            CompanionResultEntity(
                workId = request.workId.raw,
                scopeKey = scopeKey,
                selectedText = (request.scope as? ToolScope.Selection)?.selectedText,
                toolId = effectiveToolId,
                promptVersion = PromptCatalog.PROMPT_VERSION,
                chapterContentSha256 = ctx.chapterContentSha256,
                artifactJson = serialized,
                tokenCost = tokenCost,
                byteSize = serialized.toByteArray(Charsets.UTF_8).size.toLong(),
                isPinned = previousPin,
                createdAtMs = now,
                lastAccessedAtMs = now,
            ),
        )

        emit(CompanionEvent.Done(artifact = artifact, isPinned = previousPin, tokenCost = tokenCost))
    }.flowOn(ioDispatcher)

    override fun askFollowUp(
        threadId: String?,
        workId: WorkId,
        scope: ToolScope,
        question: String,
        artifactContext: String?,
    ): Flow<CompanionEvent> = flow {
        val effectiveThreadId = threadId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val (profileId, subKind) = resolveWorkProfile(workId)

        val ctx = when (val outcome = contextBuilder.build(workId, scope)) {
            is ContextBuildOutcome.Unavailable -> {
                emit(CompanionEvent.Failure(AppFailure.CapacityPreflightBlocked(0L, outcome.reason)))
                return@flow
            }
            is ContextBuildOutcome.Ready -> outcome.context
        }

        val allTurns = dao.getQaTurns(workId.raw, effectiveThreadId)

        val historyText = if (allTurns.isNotEmpty()) {
            buildString {
                append("\n\n【历史追问对话】\n")
                for (turn in allTurns.takeLast(12)) {
                    val speaker = if (turn.role == "user") "读者" else "助手"
                    append("$speaker：${turn.content}\n")
                }
            }
        } else {
            ""
        }

        val attached = artifactContext?.trim()?.takeIf { it.isNotEmpty() }?.take(1500)
        val attachedBlock = if (attached == null) {
            ""
        } else {
            "\n\n【当前伴读产物上下文】\n$attached\n"
        }

        val basePrompt = PromptCatalog.buildPrompt(
            toolId = ToolId("ask"),
            readProfileId = profileId,
            literatureSubKind = subKind,
            profileRegistry = profileRegistry,
            ctx = ctx,
            question = question,
        )
        val fullUserPrompt = basePrompt.userPrompt + attachedBlock + historyText

        var completedText: String? = null
        var failed: AppFailure? = null

        aiRuntime.streamCompletion(
            LlmPromptRequest(
                systemPrompt = basePrompt.systemPrompt,
                userPrompt = fullUserPrompt,
                expectJson = false,
                conversationId = effectiveThreadId,
            ),
        ).collect { event ->
            when (event) {
                is LlmStreamEvent.ThinkingDelta -> emit(CompanionEvent.StreamingDelta(event.delta, isThinking = true))
                is LlmStreamEvent.ContentDelta -> emit(CompanionEvent.StreamingDelta(event.delta, isThinking = false))
                is LlmStreamEvent.Completed -> completedText = event.fullText
                is LlmStreamEvent.Failed -> failed = event.failure
            }
        }

        failed?.let {
            emit(CompanionEvent.Failure(it))
            return@flow
        }

        val answer = completedText.orEmpty()
        val scopeKey = scopeKeyFor(scope)
        val now = System.currentTimeMillis()
        qaAppendMutex.withLock {
            val nextTurn = (dao.getQaTurns(workId.raw, effectiveThreadId).maxOfOrNull { it.turnIndex } ?: -1) + 1
            dao.insertQaTurn(
                QaThreadEntity(
                    threadId = effectiveThreadId,
                    workId = workId.raw,
                    scopeKey = scopeKey,
                    turnIndex = nextTurn,
                    role = "user",
                    content = question,
                    createdAtMs = now,
                ),
            )
            dao.insertQaTurn(
                QaThreadEntity(
                    threadId = effectiveThreadId,
                    workId = workId.raw,
                    scopeKey = scopeKey,
                    turnIndex = nextTurn + 1,
                    role = "assistant",
                    content = answer,
                    createdAtMs = now + 1L,
                ),
            )
        }

        emit(
            CompanionEvent.Done(
                AuditedArtifact.MarkdownReadCard(
                    caption = "自由追问 · ${ctx.chapterTitle}",
                    readingNote = "会话编号：$effectiveThreadId",
                    summary = answer.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(140),
                    auditLog = listOf("多轮追问完成并已写入 QaThreadEntity"),
                    markdown = answer,
                ),
            ),
        )
    }.flowOn(ioDispatcher)

    override fun askScannedRegion(
        workId: WorkId,
        pageIndex: Int,
        pngBytes: ByteArray,
        question: String,
    ): Flow<CompanionEvent> = flow {
        val profiles = aiRuntime.listProviderProfiles()
        val active = profiles.firstOrNull { it.isDefaultVision && it.capabilities.supportsVision }
            ?: profiles.firstOrNull { it.capabilities.supportsVision }
        if (active == null) {
            val fallback = profiles.firstOrNull()
            emit(
                CompanionEvent.Failure(
                    AppFailure.ProviderAuthOrQuota(
                        providerId = fallback?.id ?: "none",
                        httpCode = null,
                        message = if (fallback == null) {
                            "No active LLM provider configured for vision query"
                        } else {
                            "Provider ${fallback.id} does not support vision (supportsVision=false)"
                        },
                    ),
                ),
            )
            return@flow
        }

        val outline = libraryVault.getWorkOutline(workId)
        val request = LlmPromptRequest(
            providerId = active.id,
            systemPrompt = "你是扫描书页多模态伴读助手。请结合截图中的版面文字、公式与图示回答读者问题；" +
                "直接基于页面可见内容作答标 `[原文]`，背景延伸解释标 `[补充]`。",
            userPrompt = "《${outline.title}》扫描页第 ${pageIndex + 1} 页框选区域提问：\n$question",
            imagePngBytes = pngBytes,
            expectJson = false,
            conversationId = "scanned:${workId.raw}:$pageIndex",
        )

        var completedText: String? = null
        var failed: AppFailure? = null

        aiRuntime.streamCompletion(request).collect { event ->
            when (event) {
                is LlmStreamEvent.ThinkingDelta -> emit(CompanionEvent.StreamingDelta(event.delta, isThinking = true))
                is LlmStreamEvent.ContentDelta -> emit(CompanionEvent.StreamingDelta(event.delta, isThinking = false))
                is LlmStreamEvent.Completed -> completedText = event.fullText
                is LlmStreamEvent.Failed -> failed = event.failure
            }
        }

        failed?.let {
            emit(CompanionEvent.Failure(it))
            return@flow
        }

        val answer = completedText.orEmpty()
        emit(
            CompanionEvent.Done(
                AuditedArtifact.MarkdownReadCard(
                    caption = "第 ${pageIndex + 1} 页框选图问",
                    readingNote = "基于扫描页框选区域的 VLM 多模态解析",
                    summary = answer.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(140),
                    auditLog = listOf("VLM 扫描页图问完成"),
                    markdown = answer,
                ),
            ),
        )
    }.flowOn(ioDispatcher)

    override suspend fun estimateTokenCost(request: CompanionRequest): TokenEstimate {
        val (profileId, subKind) = resolveWorkProfile(request.workId)
        val effectiveToolId = ToolId(resolveEffectiveToolId(profileId, request.tool))
        val builtPrompt = when (val outcome = contextBuilder.build(request.workId, request.scope)) {
            is ContextBuildOutcome.Unavailable -> {
                return TokenEstimate(estimatedInputTokens = 0L, estimatedOutputTokens = 0L, withinContextWindow = false)
            }
            is ContextBuildOutcome.Ready -> PromptCatalog.buildPrompt(
                toolId = effectiveToolId,
                readProfileId = profileId,
                literatureSubKind = subKind,
                profileRegistry = profileRegistry,
                ctx = outcome.context,
            )
        }
        val totalChars = builtPrompt.systemPrompt.length + builtPrompt.userPrompt.length
        val inputTokens = ceil(totalChars * 1.15).toLong()
        val outputTokens = when {
            effectiveToolId.raw == CompanionGuideAuditor.TOOL_ID -> 2_400L
            builtPrompt.expectJson -> 1_200L
            else -> 800L
        }
        val providerProfiles = aiRuntime.listProviderProfiles()
        val contextWindow = (
            providerProfiles.firstOrNull { it.isDefaultCompanion }
                ?: providerProfiles.firstOrNull()
            )?.capabilities?.contextWindow ?: 32_000
        return TokenEstimate(
            estimatedInputTokens = inputTokens,
            estimatedOutputTokens = outputTokens,
            withinContextWindow = (inputTokens + outputTokens) <= contextWindow.toLong(),
        )
    }

    override suspend fun listCachedTools(workId: WorkId, scope: ToolScope): List<CachedToolSummary> =
        withContext(Dispatchers.IO) {
            val scopeKey = scopeKeyFor(scope)
            val currentHash = currentChapterHash(workId, ordinalOf(scope))
            dao.listResultsForScope(workId.raw, scopeKey, PromptCatalog.PROMPT_VERSION).map { row ->
                CachedToolSummary(
                    toolId = ToolId(row.toolId),
                    scopeKey = row.scopeKey,
                    isPinned = row.isPinned,
                    isStale = currentHash != null && !isContentHashCompatible(row.chapterContentSha256, currentHash),
                    tokenCost = row.tokenCost,
                    updatedAtMs = row.lastAccessedAtMs,
                )
            }
        }

    override suspend fun listArchiveItems(workId: WorkId): List<CompanionArchiveItem> =
        withContext(Dispatchers.IO) {
            val decoded = dao.getResultsForWork(workId.raw).mapNotNull { row ->
                val artifact = runCatchingCancellable {
                    json.decodeFromString(AuditedArtifact.serializer(), row.artifactJson)
                }.logFailure("RoomCompanionEngine", "decode archive AuditedArtifact scope=${row.scopeKey}").getOrNull()
                    ?: return@mapNotNull null
                CompanionArchiveItem(
                    workId = workId,
                    scopeKey = row.scopeKey,
                    toolId = ToolId(row.toolId),
                    promptVersion = row.promptVersion,
                    ordinal = ordinalFromScopeKey(row.scopeKey),
                    caption = artifact.caption,
                    summary = summarizeArtifact(artifact),
                    isDesktopNote = row.scopeKey.startsWith("note:"),
                    isDiagram = artifact is AuditedArtifact.StructuredDiagram,
                    isPinned = row.isPinned,
                    tokenCost = row.tokenCost,
                    byteSize = row.byteSize,
                    createdAtMs = row.createdAtMs,
                    updatedAtMs = row.lastAccessedAtMs,
                    artifact = artifact,
                )
            }
            decoded
                .groupBy { it.scopeKey to it.toolId }
                .mapNotNull { (_, group) ->
                    group.maxWithOrNull(
                        compareBy<CompanionArchiveItem> { it.promptVersion }
                            .thenBy { it.updatedAtMs },
                    )
                }
                .sortedWith(
                    compareByDescending<CompanionArchiveItem> { it.isPinned }
                        .thenByDescending { it.updatedAtMs },
                )
        }

    private fun summarizeArtifact(artifact: AuditedArtifact): String {
        val fallback = when (artifact) {
            is AuditedArtifact.MarkdownReadCard -> artifact.markdown.lineSequence()
                .firstOrNull { it.isNotBlank() }
                ?.trimStart('#', ' ')
                .orEmpty()
            is AuditedArtifact.CompanionGuide -> artifact.pre.opening.ifBlank { artifact.post.coreThesis }
            is AuditedArtifact.FallbackList -> artifact.fallbackNotice
            else -> ""
        }
        return listOf(artifact.summary, artifact.readingNote, fallback, artifact.caption)
            .asSequence()
            .flatMap { it.lineSequence() }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
    }

    override suspend fun setArtifactPinnedByKey(
        workId: WorkId,
        scopeKey: String,
        toolId: ToolId,
        pinned: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        dao.updatePinnedByKey(
            workId = workId.raw,
            scopeKey = scopeKey,
            toolId = toolId.raw,
            isPinned = pinned,
            updatedAtMs = System.currentTimeMillis(),
        ) > 0
    }

    override suspend fun deleteCachedArtifact(
        workId: WorkId,
        scopeKey: String,
        toolId: ToolId,
    ): Boolean = withContext(Dispatchers.IO) {
        dao.deleteResultByKey(workId.raw, scopeKey, toolId.raw) > 0
    }

    override suspend fun clearUnpinnedWorkCache(workId: WorkId): Int = withContext(Dispatchers.IO) {
        dao.deleteUnpinnedResultsForWork(workId.raw)
    }

    override suspend fun getL3CacheStats(): CompanionCacheStats = withContext(Dispatchers.IO) {
        CompanionCacheStats(
            pinnedCount = dao.pinnedResultCount(),
            pinnedBytes = dao.pinnedCacheBytes(),
            unpinnedBytes = dao.unpinnedCacheBytes(),
            limitBytes = CompanionDao.MAX_L3_CACHE_BYTES,
        )
    }

    override suspend fun clearAllUnpinnedCache(): Int = withContext(Dispatchers.IO) {
        dao.deleteAllUnpinnedResults()
    }

    private fun ordinalFromScopeKey(scopeKey: String): ChapterOrdinal? {
        val segment = scopeKey.substringAfter(':', "").substringBefore(':')
        val value = segment.toIntOrNull() ?: return null
        return runCatching { ChapterOrdinal(value) }.getOrNull()
    }

    override suspend fun setArtifactPinned(
        workId: WorkId,
        scope: ToolScope,
        tool: ToolId,
        pinned: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val effectiveToolId = resolveEffectiveToolId(workId, tool)
        dao.updateResultPinned(
            workId = workId.raw,
            scopeKey = scopeKeyFor(scope),
            toolId = effectiveToolId,
            promptVersion = PromptCatalog.PROMPT_VERSION,
            isPinned = pinned,
        ) > 0
    }

    override suspend fun updateCachedArtifact(
        workId: WorkId,
        scope: ToolScope,
        tool: ToolId,
        artifact: AuditedArtifact,
    ): Boolean = withContext(Dispatchers.IO) {
        val effectiveToolId = resolveEffectiveToolId(workId, tool)
        val serialized = json.encodeToString(AuditedArtifact.serializer(), artifact)
        dao.updateResultArtifactJson(
            workId = workId.raw,
            scopeKey = scopeKeyFor(scope),
            toolId = effectiveToolId,
            promptVersion = PromptCatalog.PROMPT_VERSION,
            artifactJson = serialized,
            byteSize = serialized.toByteArray(Charsets.UTF_8).size.toLong(),
            lastAccessedAtMs = System.currentTimeMillis(),
        ) > 0
    }

    override suspend fun listDesktopNotes(
        workId: WorkId,
        ordinal: ChapterOrdinal?,
    ): List<DesktopCompanionNote> = withContext(Dispatchers.IO) {
        val prefix = ordinal?.let { "note:${it.twoDigit()}:" } ?: NOTE_SCOPE_PREFIX
        val prefixEnd = prefixRangeEnd(prefix)
        dao.listResultsByScopePrefix(workId.raw, prefix, prefixEnd).mapNotNull { row ->
            val ordinalRaw = row.scopeKey.removePrefix(NOTE_SCOPE_PREFIX).substringBefore(':')
            val noteOrdinal = ordinalRaw.toIntOrNull() ?: return@mapNotNull null
            val noteId = row.scopeKey.substringAfterLast(':').takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val artifact = runCatchingCancellable {
                json.decodeFromString(AuditedArtifact.serializer(), row.artifactJson)
            }.logFailure("RoomCompanionEngine", "decode desktop note AuditedArtifact scope=${row.scopeKey}").getOrNull()
                ?: return@mapNotNull null
            DesktopCompanionNote(
                noteId = noteId,
                ordinal = ChapterOrdinal(noteOrdinal),
                scopeKey = row.scopeKey,
                toolId = ToolId(row.toolId),
                artifact = artifact,
                isPinned = row.isPinned,
                createdAtMs = row.createdAtMs,
            )
        }
    }

    override suspend fun listQaThreads(
        workId: WorkId,
        ordinal: ChapterOrdinal,
    ): List<CompanionQaThreadSummary> = withContext(Dispatchers.IO) {
        val prefix = "selection:${ordinal.twoDigit()}:"
        val turns = dao.listQaTurnsForChapter(
            workId = workId.raw,
            chapterScopeKey = "chapter:${ordinal.twoDigit()}",
            selectionPrefix = prefix,
            selectionPrefixEnd = prefixRangeEnd(prefix),
        )
        buildQaThreadSummaries(turns)
    }

    override suspend fun listAllQaThreads(
        workId: WorkId,
    ): List<CompanionQaThreadSummary> = withContext(Dispatchers.IO) {
        buildQaThreadSummaries(dao.getAllQaTurnsForWork(workId.raw))
    }

    private fun buildQaThreadSummaries(turns: List<QaThreadEntity>): List<CompanionQaThreadSummary> =
        turns.groupBy { it.threadId }
            .map { (threadId, threadTurns) ->
                val ordered = threadTurns.sortedBy { it.turnIndex }
                val firstQuestion = ordered.firstOrNull { it.role == "user" }?.content
                    ?: ordered.firstOrNull()?.content.orEmpty()
                val scopeKey = ordered.firstOrNull()?.scopeKey.orEmpty()
                CompanionQaThreadSummary(
                    threadId = threadId,
                    scopeKey = scopeKey,
                    previewTitle = firstQuestion.replace('\n', ' ').trim().take(40),
                    turnCount = ordered.size,
                    lastUpdatedAtMs = ordered.maxOfOrNull { it.createdAtMs } ?: 0L,
                    ordinal = ordinalFromScopeKey(scopeKey),
                )
            }
            .sortedByDescending { it.lastUpdatedAtMs }

    override suspend fun getQaThreadTurns(
        workId: WorkId,
        threadId: String,
    ): List<CompanionQaTurn> = withContext(Dispatchers.IO) {
        dao.getQaTurns(workId.raw, threadId)
            .sortedBy { it.turnIndex }
            .map { turn ->
                CompanionQaTurn(
                    id = turn.id,
                    threadId = turn.threadId,
                    scopeKey = turn.scopeKey,
                    turnIndex = turn.turnIndex,
                    role = turn.role,
                    content = turn.content,
                    createdAtMs = turn.createdAtMs,
                )
            }
    }

    override suspend fun deleteQaThread(workId: WorkId, threadId: String) {
        withContext(Dispatchers.IO) {
            dao.deleteQaThread(workId.raw, threadId)
        }
    }

    override suspend fun importDesktopPrecomputedCache(workId: WorkId, bundleCacheDir: String) {
        withContext(Dispatchers.IO) {
            cacheImporter.import(workId, bundleCacheDir)
        }
    }

    override suspend fun estimateShareCompanionData(
        workId: WorkId,
        includeMaps: Boolean,
        includeQa: Boolean,
    ): CompanionShareEstimate = withContext(ioDispatcher) {
        val size = dao.getShareSize(workId.raw)
        CompanionShareEstimate(
            mapCount = if (includeMaps) size.mapCount else 0,
            qaThreadCount = if (includeQa) size.qaThreadCount else 0,
            jsonBytes = 128L +
                (if (includeMaps) size.artifactBytes + size.mapCount * 160L else 0L) +
                (if (includeQa) size.qaBytes else 0L),
        )
    }

    override suspend fun exportShareCompanionData(
        workId: WorkId,
        includeMaps: Boolean,
        includeQa: Boolean,
    ): SharedCompanionPayload = withContext(Dispatchers.IO) {
        val artifacts = if (includeMaps) {
            dao.getResultsForWork(workId.raw).mapNotNull { row ->
                runCatchingCancellable {
                    val decoded = json.decodeFromString(AuditedArtifact.serializer(), row.artifactJson)
                    SharedCompanionArtifact(
                        scopeKey = row.scopeKey,
                        toolId = row.toolId,
                        promptVersion = row.promptVersion,
                        chapterContentSha256 = row.chapterContentSha256,
                        artifact = decoded,
                        isPinned = row.isPinned,
                        createdAtMs = row.createdAtMs,
                    )
                }.logFailure("RoomCompanionEngine", "decode share AuditedArtifact scope=${row.scopeKey}").getOrNull()
            }
        } else {
            emptyList()
        }
        val qaTurns = if (includeQa) {
            dao.getAllQaTurnsForWork(workId.raw).map { turn ->
                SharedQaTurn(
                    threadId = turn.threadId,
                    scopeKey = turn.scopeKey,
                    turnIndex = turn.turnIndex,
                    role = turn.role,
                    content = turn.content,
                    createdAtMs = turn.createdAtMs,
                )
            }
        } else {
            emptyList()
        }
        SharedCompanionPayload(artifacts = artifacts, qaTurns = qaTurns)
    }

    override suspend fun importShareCompanionData(
        workId: WorkId,
        payload: SharedCompanionPayload,
    ): ShareCompanionMergeResult = withContext(Dispatchers.IO) {
        var importedArtifacts = 0
        var importedQaTurns = 0
        val now = System.currentTimeMillis()
        for (item in payload.artifacts) {
            val existing = dao.getExactResult(
                workId = workId.raw,
                scopeKey = item.scopeKey,
                toolId = item.toolId,
                promptVersion = item.promptVersion,
            )
            if (existing == null) {
                val serialized = json.encodeToString(AuditedArtifact.serializer(), item.artifact)
                dao.upsertAndEnforceLru(
                    CompanionResultEntity(
                        workId = workId.raw,
                        scopeKey = item.scopeKey,
                        toolId = item.toolId,
                        promptVersion = item.promptVersion,
                        chapterContentSha256 = item.chapterContentSha256,
                        artifactJson = serialized,
                        tokenCost = 0L,
                        byteSize = serialized.toByteArray(Charsets.UTF_8).size.toLong(),
                        isPinned = item.isPinned,
                        createdAtMs = item.createdAtMs.takeIf { it > 0L } ?: now,
                        lastAccessedAtMs = now,
                    ),
                )
                importedArtifacts++
            }
        }
        val existingByThread = mutableMapOf<String, MutableList<QaThreadEntity>>()
        for (turn in payload.qaTurns) {
            val threadTurns = existingByThread.getOrPut(turn.threadId) {
                dao.getQaTurns(workId.raw, turn.threadId).toMutableList()
            }
            val alreadyPresent = threadTurns.any {
                it.turnIndex == turn.turnIndex && it.role == turn.role && it.content == turn.content
            }
            if (!alreadyPresent) {
                val nextIndex = if (threadTurns.any { it.turnIndex == turn.turnIndex }) {
                    (threadTurns.maxOfOrNull { it.turnIndex } ?: -1) + 1
                } else {
                    turn.turnIndex
                }
                val entity = QaThreadEntity(
                    threadId = turn.threadId,
                    workId = workId.raw,
                    scopeKey = turn.scopeKey,
                    turnIndex = nextIndex,
                    role = turn.role,
                    content = turn.content,
                    createdAtMs = turn.createdAtMs.takeIf { it > 0L } ?: now,
                )
                dao.insertQaTurn(entity)
                threadTurns += entity
                importedQaTurns++
            }
        }
        ShareCompanionMergeResult(
            importedArtifacts = importedArtifacts,
            importedQaTurns = importedQaTurns,
        )
    }

    private suspend fun resolveWorkProfile(workId: WorkId): Pair<ReadProfileId, String?> {
        val outline = libraryVault.getWorkOutline(workId)
        return (outline.readProfileId ?: profileRegistry.defaultReadType) to outline.literatureSubKind
    }

    private fun toolLabel(profileId: ReadProfileId, action: String): String {
        val profile = profileRegistry.profileById(profileId)
        profile.blueprints.firstOrNull { it.blueprint == action }?.let { return it.label }
        profile.extensions.firstOrNull { it.action == action }?.let { return it.label }
        return when (action) {
            CompanionGuideAuditor.TOOL_ID -> "三态伴读"
            "chapter_map" -> "章节导图"
            "diagram" -> "一键图解"
            "explain" -> "白话解释"
            "translate" -> "对读翻译"
            "critique" -> "细读审视"
            "ask" -> "自由问答"
            else -> action
        }
    }

    private fun resolveEffectiveToolId(profileId: ReadProfileId, tool: ToolId): String {
        val raw = tool.raw.trim().lowercase()
        return if (raw == "diagram") {
            profileRegistry.profileById(profileId).blueprints.firstOrNull()?.blueprint ?: "argument_map"
        } else {
            raw
        }
    }

    private suspend fun resolveEffectiveToolId(workId: WorkId, tool: ToolId): String {
        val (profileId, _) = resolveWorkProfile(workId)
        return resolveEffectiveToolId(profileId, tool)
    }

    private fun ordinalOf(scope: ToolScope): ChapterOrdinal = when (scope) {
        is ToolScope.Selection -> scope.anchor.ordinal
        is ToolScope.Chapter -> scope.ordinal
    }

    private suspend fun currentChapterHash(workId: WorkId, ordinal: ChapterOrdinal): String? =
        when (val outcome = contextBuilder.build(workId, ToolScope.Chapter(ordinal))) {
            is ContextBuildOutcome.Ready -> outcome.context.chapterContentSha256
            is ContextBuildOutcome.Unavailable -> null
        }

    private fun prefixRangeEnd(prefix: String): String =
        prefix.dropLast(1) + (prefix.last() + 1)

    override suspend fun listPinnedBlocks(
        workId: WorkId,
        ordinal: ChapterOrdinal,
    ): List<app.banread.model.CompanionBlockPin> = withContext(Dispatchers.IO) {
        val prefix = "selection:${ordinal.twoDigit()}:"
        val prefixEnd = prefixRangeEnd(prefix)
        val toolsByBlock = linkedMapOf<String, LinkedHashMap<ToolId, String>>()
        val qaCountByBlock = linkedMapOf<String, Int>()
        val blockPattern = Regex("^B\\d+$")

        // Newest first: a chip replays the passage its latest result answered.
        for (row in dao.listSelectionResultHeadersForScopePrefix(workId.raw, prefix, prefixEnd)) {
            val blockRaw = row.scopeKey.removePrefix(prefix).substringBefore(':')
            if (!blockPattern.matches(blockRaw)) continue
            val tool = ToolId(row.toolId)
            val perTool = toolsByBlock.getOrPut(blockRaw) { linkedMapOf() }
            if (!perTool.containsKey(tool)) {
                perTool[tool] = row.selectedText.orEmpty()
            }
        }
        for (scopeKey in dao.listUserQaScopeKeysForPrefix(workId.raw, prefix, prefixEnd)) {
            val blockRaw = scopeKey.removePrefix(prefix).substringBefore(':')
            if (!blockPattern.matches(blockRaw)) continue
            qaCountByBlock[blockRaw] = (qaCountByBlock[blockRaw] ?: 0) + 1
        }

        val allBlocks = (toolsByBlock.keys + qaCountByBlock.keys).distinct()
        allBlocks.map { blk ->
            app.banread.model.CompanionBlockPin(
                blockId = BlockId(blk),
                tools = toolsByBlock[blk].orEmpty().map { (tool, text) ->
                    app.banread.model.CompanionPinTool(toolId = tool, selectedText = text)
                },
                qaCount = qaCountByBlock[blk] ?: 0,
            )
        }
    }

    private fun scopeKeyFor(scope: ToolScope): String = when (scope) {
        is ToolScope.Selection -> {
            val blk = when (val a = scope.anchor) {
                is ReadingAnchor.ReflowCfi -> a.blockId?.value ?: "cfi"
                is ReadingAnchor.BlockOffset -> a.blockId.value
                is ReadingAnchor.PdfPage -> "p${a.pageIndex}"
            }
            val textHash12 = MessageDigest.getInstance("SHA-256")
                .digest(scope.selectedText.trim().toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(12)
            "selection:${scope.anchor.ordinal.twoDigit()}:$blk:$textHash12"
        }
        is ToolScope.Chapter -> "chapter:${scope.ordinal.twoDigit()}"
    }

    private fun isContentHashCompatible(cachedHash: String, currentHash: String): Boolean {
        if (cachedHash.isBlank() || currentHash.isBlank()) return true
        return cachedHash == currentHash
    }

    companion object {
        private const val NOTE_SCOPE_PREFIX = "note:"

        fun create(
            libraryVault: LibraryVault,
            aiRuntime: AiRuntime,
            profileRegistry: ProfileRegistry,
            @Suppress("UNUSED_PARAMETER") syncCoordinator: SyncCoordinator? = null,
            context: Context,
            filesRoot: File,
            allowInMemoryDb: Boolean,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): RoomCompanionEngine {
            filesRoot.mkdirs()
            val db = CompanionDatabase.build(context, allowInMemory = allowInMemoryDb)
            return RoomCompanionEngine(
                libraryVault = libraryVault,
                aiRuntime = aiRuntime,
                profileRegistry = profileRegistry,
                db = db,
                ownsDatabase = allowInMemoryDb,
                ioDispatcher = ioDispatcher,
            )
        }
    }
}
