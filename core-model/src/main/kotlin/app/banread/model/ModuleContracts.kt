package app.banread.model

import app.banread.model.observability.runCatchingCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File


interface LibraryVault {
    suspend fun importLocalBook(sourceUri: String): Result<ImportedWork>

    suspend fun importLocalBook(sourceUri: String, displayName: String?): Result<ImportedWork> =
        importLocalBook(sourceUri)
    suspend fun ingestStudyPack(zipUriOrFile: String): Result<ImportedWork>
    suspend fun prepareTextPdfReflow(workId: WorkId): Flow<ReflowPrepProgress>
    suspend fun getWorkOutline(workId: WorkId): WorkOutline
    suspend fun resolveAnchor(workId: WorkId, ordinal: ChapterOrdinal, blockId: BlockId): ReadingAnchor
    suspend fun resolveFootnote(workId: WorkId, currentOrdinal: ChapterOrdinal, markerOrHref: String): FootnoteDetail?
    suspend fun overrideProfile(workId: WorkId, profile: ReadProfileId, literatureSubKind: String?)
    suspend fun loadBookInputs(workId: WorkId): BookSlice
    suspend fun loadChapterInputs(workId: WorkId, ordinal: ChapterOrdinal): BookSlice? = loadBookInputs(workId)
    suspend fun loadChapterInputsForBlock(workId: WorkId, blockId: BlockId): BookSlice? = loadBookInputs(workId)
    suspend fun listWorks(): List<WorkSummary>
    fun observeWorks(): Flow<List<WorkSummary>>
    suspend fun getWorkSummary(workId: WorkId): WorkSummary?
    suspend fun resolveCoverFile(workId: WorkId): File?
    suspend fun resolveOriginalBookFile(workId: WorkId): File? = null
    suspend fun deleteWork(workId: WorkId): Result<Unit>
    suspend fun searchBlocks(workId: WorkId, query: String, limit: Int = 100): List<BookSearchHit> = emptyList()

    suspend fun updateWorkMetadata(
        workId: WorkId,
        title: String,
        author: String,
        clothColor: String? = null,
        coverSourceUri: String? = null,
        clearCover: Boolean = false,
    ): Result<WorkSummary> = Result.failure(UnsupportedOperationException("Not implemented"))
}

data class ImportedWork(
    val workId: WorkId,
    val title: String,
    val author: String,
    val readProfileId: ReadProfileId,
    val literatureSubKind: String?,
    val clothColor: String,
    val supportedModes: Set<ReadingSurfaceMode>,
    val isScannedPdf: Boolean = false,
    val coverRel: String? = null,
    val coverWidth: Int? = null,
    val coverHeight: Int? = null,
    val coverDisplayMode: CoverDisplayMode = classifyCoverDisplayMode(coverRel, coverWidth, coverHeight),
    val bookSourceSha256: String? = null,
    val supersededWorkId: WorkId? = null,
    val alreadyExisted: Boolean = false,
)

data class ReflowPrepProgress(
    val workId: WorkId,
    val processedPages: Int,
    val totalPages: Int,
    val completed: Boolean,
)

data class ChapterOutlineItem(
    val ordinal: ChapterOrdinal,
    val title: String,
    val role: ChapterRole,
    val estimatedMinutes: Int,
    val merged: Boolean = false,
)

data class WorkOutline(
    val workId: WorkId,
    val title: String,
    val bodyChapters: List<ChapterOutlineItem>,
    val notesChapters: List<ChapterOutlineItem>,
    val frontBackChapters: List<ChapterOutlineItem>,
    val readProfileId: ReadProfileId? = null,
    val literatureSubKind: String? = null,
)

data class FootnoteDetail(
    val link: FootnoteLink,
    val targetChapterTitle: String,
    val fullNoteText: String,
)

data class BookBlock(
    val blockId: BlockId,
    val text: String,
)

data class ChapterSlice(
    val ordinal: ChapterOrdinal,
    val title: String,
    val role: ChapterRole,
    val contentHash: ChapterContentHash,
    val blocks: List<BookBlock>,
)

data class BookSlice(
    val workId: WorkId,
    val chapters: List<ChapterSlice>,
    val footnotes: List<FootnoteLink>,
)


interface ReaderEngine {
    val activeState: StateFlow<ReaderSessionState>
    suspend fun open(workId: WorkId, modePreference: ReadingSurfaceMode): ReaderSessionHandle
    suspend fun switchPdfSurface(workId: WorkId, targetMode: ReadingSurfaceMode): Result<Unit>
    suspend fun goTo(anchor: ReadingAnchor, highlightPulseMs: Long = 0L)
    suspend fun applyTypography(profile: TypographyProfile)
    suspend fun applyTheme(theme: ReaderTheme)
    suspend fun applySystemFontScale(fontScale: Float) {}
    suspend fun applyAppearance(
        theme: ReaderTheme,
        profile: TypographyProfile,
        paginationMode: PaginationMode? = null,
    ) {
        applyTheme(theme)
        applyTypography(profile)
    }
    suspend fun flushPendingProgress() {}
    suspend fun invalidateFontCache() {}
    suspend fun saveAnnotation(workId: WorkId, anchor: ReadingAnchor, colorToken: String, comment: String)
    suspend fun snapshotProgress(workId: WorkId): DeviceProgressShard? = null
    suspend fun mergeRemoteProgress(
        workId: WorkId,
        remoteProgress: DeviceProgressShard,
        force: Boolean = false,
    ): Boolean = false
    suspend fun listNoteLogEntries(workId: WorkId, includeDeleted: Boolean = true): List<NoteLogEntry> = emptyList()
    suspend fun mergeRemoteAnnotations(workId: WorkId, entries: List<NoteLogEntry>): Int = 0
    suspend fun deleteAnnotation(workId: WorkId, noteId: String) {}
    suspend fun updateAnnotation(
        workId: WorkId,
        noteId: String,
        colorToken: String,
        comment: String,
    ): Boolean = false
    suspend fun searchInBook(workId: WorkId, query: String, limit: Int = 100): List<BookSearchHit> = emptyList()
    suspend fun migrateWorkState(fromWorkId: WorkId, toWorkId: WorkId) {}
    suspend fun deleteWorkState(workId: WorkId) {}

    fun observeAllProgress(): Flow<List<DeviceProgressShard>> = kotlinx.coroutines.flow.flowOf(emptyList())

    suspend fun listAllProgress(): List<DeviceProgressShard> = emptyList()
}

interface BookRendererPort {
    val locationEvents: Flow<ReadingAnchor>
    suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?)
    suspend fun navigate(anchor: ReadingAnchor)
    suspend fun updateStyles(cssPayload: String)
    suspend fun renderDecorations(annotations: List<NoteLogEntry>)
}

data class ReaderSessionState(
    val workId: WorkId? = null,
    val mode: ReadingSurfaceMode = ReadingSurfaceMode.REFLOWABLE,
    val currentCursor: ReadingAnchor? = null,
)

data class ReaderSessionHandle(
    val workId: WorkId,
    val mode: ReadingSurfaceMode,
    val initialAnchor: ReadingAnchor,
)

data class TypographyProfile(
    val fontFamily: String,
    val fontSizeSp: Float,
    val lineHeightMultiplier: Float,
    val paragraphSpacingDp: Float,
    val horizontalMarginDp: Float,
    val squeezeChinesePunctuation: Boolean = true,
    val textAlignment: TextAlignment = TextAlignment.JUSTIFY,
)

enum class TextAlignment {
    LEFT,
    JUSTIFY,
}

enum class HighlightStyle {
    BACKGROUND,
    SOLID,
    WAVY,
}

/**
 * Encodes annotation style and color into the single `colorToken` column, keeping the database
 * schema and the multi-device sync payload untouched.
 */
object AnnotationTokens {
    const val BOOKMARK = "BOOKMARK"

    private const val SOLID_PREFIX = "SOLID"
    private const val WAVY_PREFIX = "WAVY"
    private const val DEFAULT_COLOR = "YELLOW"

    fun isBookmark(colorToken: String): Boolean =
        colorToken.trim().equals(BOOKMARK, ignoreCase = true)

    fun encode(style: HighlightStyle, colorKey: String): String {
        val upper = colorKey.trim().uppercase().ifBlank { DEFAULT_COLOR }
        return when (style) {
            HighlightStyle.BACKGROUND -> upper
            HighlightStyle.SOLID -> "$SOLID_PREFIX:$upper"
            HighlightStyle.WAVY -> "$WAVY_PREFIX:$upper"
        }
    }

    fun parseStyle(colorToken: String): HighlightStyle {
        val prefix = colorToken.substringBefore(':', missingDelimiterValue = "")
            .trim()
            .uppercase()
        return when (prefix) {
            SOLID_PREFIX, "SOLID_UNDERLINE" -> HighlightStyle.SOLID
            WAVY_PREFIX, "WAVY_UNDERLINE" -> HighlightStyle.WAVY
            else -> HighlightStyle.BACKGROUND
        }
    }

    fun parseColorKey(colorToken: String): String {
        val raw = if (colorToken.contains(':')) colorToken.substringAfter(':') else colorToken
        return raw.trim().uppercase().ifBlank { DEFAULT_COLOR }
    }
}

data class BookSearchHit(
    val ordinal: ChapterOrdinal,
    val chapterTitle: String,
    val blockId: BlockId? = null,
    val cfi: String = "",
    val snippet: String,
    val matchStart: Int = 0,
    val matchEnd: Int = 0,
)

enum class ReaderTheme {
    PAPER_LIGHT,
    SEPIA_WARM,
    INK_WASH,
    MINERAL_LANDSCAPE,
    SLATE_NIGHT,
    INDIGO_NIGHT,
    AMOLED_BLACK,
    EINK_HIGH_CONTRAST,
}

enum class PaginationMode {
    SLIDE,
    COVER,
    NONE,
    VERTICAL_SCROLL,
}


data class CompanionShareEstimate(
    val mapCount: Int,
    val qaThreadCount: Int,
    val jsonBytes: Long,
)

interface CompanionEngine {
    suspend fun recommendedTools(workId: WorkId): ProfileToolbox
    fun runTool(request: CompanionRequest): Flow<CompanionEvent>
    fun askFollowUp(
        threadId: String?,
        workId: WorkId,
        scope: ToolScope,
        question: String,
        artifactContext: String? = null,
    ): Flow<CompanionEvent>
    fun askScannedRegion(
        workId: WorkId,
        pageIndex: Int,
        pngBytes: ByteArray,
        question: String,
    ): Flow<CompanionEvent>
    suspend fun estimateTokenCost(request: CompanionRequest): TokenEstimate
    suspend fun importDesktopPrecomputedCache(workId: WorkId, bundleCacheDir: String)
    suspend fun estimateShareCompanionData(
        workId: WorkId,
        includeMaps: Boolean,
        includeQa: Boolean,
    ): CompanionShareEstimate? = null

    suspend fun exportShareCompanionData(
        workId: WorkId,
        includeMaps: Boolean,
        includeQa: Boolean,
    ): SharedCompanionPayload = SharedCompanionPayload()
    suspend fun importShareCompanionData(
        workId: WorkId,
        payload: SharedCompanionPayload,
    ): ShareCompanionMergeResult = ShareCompanionMergeResult(0, 0)
    suspend fun listPinnedBlocks(
        workId: WorkId,
        ordinal: ChapterOrdinal,
    ): List<CompanionBlockPin> = emptyList()
    suspend fun deleteWorkData(workId: WorkId) {}

    suspend fun listCachedTools(workId: WorkId, scope: ToolScope): List<CachedToolSummary> = emptyList()

    suspend fun setArtifactPinned(
        workId: WorkId,
        scope: ToolScope,
        tool: ToolId,
        pinned: Boolean,
    ): Boolean = false

    suspend fun updateCachedArtifact(
        workId: WorkId,
        scope: ToolScope,
        tool: ToolId,
        artifact: AuditedArtifact,
    ): Boolean = false

    suspend fun listDesktopNotes(
        workId: WorkId,
        ordinal: ChapterOrdinal? = null,
    ): List<DesktopCompanionNote> = emptyList()

    suspend fun listQaThreads(workId: WorkId, ordinal: ChapterOrdinal): List<CompanionQaThreadSummary> = emptyList()

    suspend fun listAllQaThreads(workId: WorkId): List<CompanionQaThreadSummary> = emptyList()

    suspend fun getQaThreadTurns(workId: WorkId, threadId: String): List<CompanionQaTurn> = emptyList()

    suspend fun deleteQaThread(workId: WorkId, threadId: String) {}

    suspend fun listArchiveItems(workId: WorkId): List<CompanionArchiveItem> = emptyList()

    suspend fun setArtifactPinnedByKey(workId: WorkId, scopeKey: String, toolId: ToolId, pinned: Boolean): Boolean = false

    suspend fun deleteCachedArtifact(workId: WorkId, scopeKey: String, toolId: ToolId): Boolean = false

    suspend fun clearUnpinnedWorkCache(workId: WorkId): Int = 0

    suspend fun getL3CacheStats(): CompanionCacheStats = CompanionCacheStats()

    suspend fun clearAllUnpinnedCache(): Int = 0
}

data class CompanionCacheStats(
    val pinnedCount: Int = 0,
    val pinnedBytes: Long = 0L,
    val unpinnedBytes: Long = 0L,
    val limitBytes: Long = 200L * 1024L * 1024L,
) {
    val totalBytes: Long get() = pinnedBytes + unpinnedBytes
}

data class CompanionArchiveItem(
    val workId: WorkId,
    val scopeKey: String,
    val toolId: ToolId,
    val promptVersion: Int,
    val ordinal: ChapterOrdinal?,
    val caption: String,
    val summary: String,
    val isDesktopNote: Boolean,
    val isDiagram: Boolean,
    val isPinned: Boolean,
    val tokenCost: Long,
    val byteSize: Long,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val artifact: AuditedArtifact,
)

data class CachedToolSummary(
    val toolId: ToolId,
    val scopeKey: String,
    val isPinned: Boolean,
    val isStale: Boolean,
    val tokenCost: Long,
    val updatedAtMs: Long,
)

data class DesktopCompanionNote(
    val noteId: String,
    val ordinal: ChapterOrdinal,
    val scopeKey: String,
    val toolId: ToolId,
    val artifact: AuditedArtifact,
    val isPinned: Boolean,
    val createdAtMs: Long,
)

data class CompanionQaTurn(
    val id: Long,
    val threadId: String,
    val scopeKey: String,
    val turnIndex: Int,
    val role: String,
    val content: String,
    val createdAtMs: Long,
)

data class CompanionQaThreadSummary(
    val threadId: String,
    val scopeKey: String,
    val previewTitle: String,
    val turnCount: Int,
    val lastUpdatedAtMs: Long,
    val ordinal: ChapterOrdinal? = null,
)

/** A tool result pinned under a paragraph, with the passage the result answered. */
data class CompanionPinTool(
    val toolId: ToolId,
    val selectedText: String = "",
)

data class CompanionBlockPin(
    val blockId: BlockId,
    val tools: List<CompanionPinTool>,
    val qaCount: Int = 0,
)

data class ProfileToolbox(
    val profileId: ReadProfileId,
    val literatureSubKind: String?,
    val blueprints: List<ToolId>,
    val extensions: List<ToolId>,
)

sealed interface ToolScope {
    data class Selection(val anchor: ReadingAnchor, val selectedText: String) : ToolScope
    data class Chapter(val ordinal: ChapterOrdinal) : ToolScope
}

data class CompanionRequest(
    val workId: WorkId,
    val tool: ToolId,
    val scope: ToolScope,
    val forceRefresh: Boolean = false,
)

sealed interface CompanionEvent {
    data class CachedHit(
        val artifact: AuditedArtifact,
        val isStale: Boolean = false,
        val isPinned: Boolean = false,
        val tokenCost: Long = 0L,
    ) : CompanionEvent
    data class StreamingDelta(val delta: String, val isThinking: Boolean = false) : CompanionEvent
    data class Done(
        val artifact: AuditedArtifact,
        val isPinned: Boolean = false,
        val tokenCost: Long = 0L,
    ) : CompanionEvent
    data class Failure(val error: AppFailure) : CompanionEvent
}

data class TokenEstimate(
    val estimatedInputTokens: Long,
    val estimatedOutputTokens: Long,
    val withinContextWindow: Boolean,
)


interface AiRuntime {
    fun streamCompletion(request: LlmPromptRequest): Flow<LlmStreamEvent>
    suspend fun saveProviderConfig(config: ProviderConfig, rawApiKey: String? = null)
    suspend fun getProviderSummary(providerId: String): ProviderSummary?
    suspend fun listProviderProfiles(): List<ProviderSummary>
    suspend fun setDefaultCompanion(providerId: String)
    suspend fun setDefaultVision(providerId: String)
    suspend fun deleteProviderConfig(providerId: String): DeletedProviderSnapshot?
    suspend fun restoreDeletedProvider(snapshot: DeletedProviderSnapshot): Boolean
    suspend fun listAvailableModels(
        kind: ProviderKind,
        endpoint: String,
        rawApiKey: String? = null,
        existingProviderId: String? = null,
    ): Result<List<DiscoveredModel>>
    suspend fun listAvailableModels(providerId: String): Result<List<DiscoveredModel>>
    suspend fun testProviderConnection(
        kind: ProviderKind,
        endpoint: String,
        rawApiKey: String? = null,
        modelId: String? = null,
        existingProviderId: String? = null,
    ): Result<ProviderConnectionStatus>
    suspend fun testProviderConnection(providerId: String): Result<ProviderConnectionStatus>
}

interface LlmProviderPort {
    val capabilities: ProviderCapabilities
    fun stream(endpoint: String, apiKey: String, payload: LlmPromptRequest): Flow<LlmStreamEvent>
    suspend fun listModels(endpoint: String, apiKey: String): Result<List<DiscoveredModel>> =
        Result.failure(UnsupportedOperationException("Model discovery not implemented"))
    suspend fun testConnection(
        endpoint: String,
        apiKey: String,
        modelId: String? = null,
    ): Result<ProviderConnectionStatus> {
        val startMs = System.currentTimeMillis()
        return listModels(endpoint, apiKey).map { models ->
            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
            val msg = if (modelId.isNullOrBlank() || models.any { it.id == modelId }) {
                "Connected (${models.size} models)"
            } else {
                "Connected (${models.size} models; '$modelId' not listed)"
            }
            ProviderConnectionStatus(
                ok = true,
                latencyMs = elapsedMs,
                modelCount = models.size,
                message = msg,
            )
        }
    }
}

interface SecretVaultPort {
    suspend fun putSecret(alias: String, plaintext: String)
    suspend fun getSecret(alias: String): String?
    suspend fun deleteSecret(alias: String)
}

@Serializable
enum class ProviderKind {
    OPENAI_COMPAT,
    GEMINI,
    ANTHROPIC,
    OLLAMA,
}

data class ProviderCapabilities(
    val supportsJsonSchema: Boolean,
    val supportsVision: Boolean,
    val contextWindow: Int,
)

data class ProviderConfig(
    val id: String,
    val displayName: String,
    val kind: ProviderKind,
    val endpoint: String,
    val modelId: String,
    val capabilities: ProviderCapabilities,
    val providerPresetId: String? = null,
    val thinkingLevel: ThinkingLevel = ThinkingLevel.OFF,
    val isDefaultCompanion: Boolean = false,
    val isDefaultVision: Boolean = false,
    val requiresApiKey: Boolean = kind != ProviderKind.OLLAMA,
)

data class ProviderSummary(
    val id: String,
    val displayName: String,
    val kind: ProviderKind,
    val modelId: String,
    val hasApiKey: Boolean,
    val capabilities: ProviderCapabilities,
    val providerPresetId: String? = null,
    val endpoint: String = "",
    val thinkingLevel: ThinkingLevel = ThinkingLevel.OFF,
    val isDefaultCompanion: Boolean = false,
    val isDefaultVision: Boolean = false,
    val requiresApiKey: Boolean = kind != ProviderKind.OLLAMA,
    val maskedApiKey: MaskedSecret = MaskedSecret.forSummary(hasApiKey, requiresApiKey),
) {
    val model: String get() = modelId
    val supportsVision: Boolean get() = capabilities.supportsVision
}

data class LlmPromptRequest(
    val providerId: String? = null,
    val systemPrompt: String,
    val userPrompt: String,
    val imagePngBytes: ByteArray? = null,
    val expectJson: Boolean = false,
    val maxOutputTokens: Int? = null,
    val thinkingLevel: ThinkingLevel = ThinkingLevel.OFF,
    /**
     * Stable id of the conversation this prompt belongs to.
     *
     * Adapters that need per-conversation routing (OpenCode Go's `x-opencode-session`)
     * derive their transport header from it. Callers should reuse the same id for every
     * turn of a thread; `null` falls back to a provider-level id.
     */
    val conversationId: String? = null,
    val userCapabilities: ProviderCapabilities? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LlmPromptRequest) return false
        return providerId == other.providerId &&
            systemPrompt == other.systemPrompt &&
            userPrompt == other.userPrompt &&
            imagePngBytes.contentEquals(other.imagePngBytes) &&
            expectJson == other.expectJson &&
            maxOutputTokens == other.maxOutputTokens &&
            thinkingLevel == other.thinkingLevel &&
            conversationId == other.conversationId &&
            userCapabilities == other.userCapabilities
    }

    override fun hashCode(): Int {
        var result = providerId?.hashCode() ?: 0
        result = 31 * result + systemPrompt.hashCode()
        result = 31 * result + userPrompt.hashCode()
        result = 31 * result + (imagePngBytes?.contentHashCode() ?: 0)
        result = 31 * result + expectJson.hashCode()
        result = 31 * result + (maxOutputTokens ?: 0)
        result = 31 * result + thinkingLevel.hashCode()
        result = 31 * result + (conversationId?.hashCode() ?: 0)
        result = 31 * result + (userCapabilities?.hashCode() ?: 0)
        return result
    }
}

data class TokenUsage(
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val totalTokens: Long? = null,
) {
    val effectiveTotal: Long?
        get() = totalTokens?.takeIf { it > 0L }
            ?: if (inputTokens != null || outputTokens != null) {
                ((inputTokens ?: 0L) + (outputTokens ?: 0L)).takeIf { it > 0L }
            } else {
                null
            }
}

sealed interface LlmStreamEvent {
    data class ThinkingDelta(val delta: String) : LlmStreamEvent
    data class ContentDelta(val delta: String) : LlmStreamEvent
    data class Completed(val fullText: String, val usage: TokenUsage? = null) : LlmStreamEvent
    data class Failed(val failure: AppFailure) : LlmStreamEvent
}


interface VizHost {
    fun attachWebView(hostCallback: (VizHostEvent) -> Unit)
    suspend fun renderArtifact(artifact: AuditedArtifact, theme: ReaderTheme)
}

sealed interface VizHostEvent {
    data class JumpToBlock(val blockId: BlockId) : VizHostEvent
    data object OpenFullscreen : VizHostEvent
    data class Rendered(val widthDp: Int, val heightDp: Int) : VizHostEvent
    data class Error(val message: String) : VizHostEvent
}


interface SyncCoordinator {
    suspend fun pairDesktopViaQr(qrPayload: String): Result<DesktopEndpointInfo>
    suspend fun fetchDesktopCatalog(query: String? = null, onlyWithCache: Boolean = false): Result<List<DesktopBookSummary>>
    suspend fun fetchDesktopOutbox(): Result<List<OutboxTicket>>
    fun pullStudyPacks(workIds: List<WorkId>): Flow<BundleTransferState>
    suspend fun reconcileWork(workId: WorkId): Result<SyncMergeOutcome>
    suspend fun queryCrossBookHits(
        workId: WorkId,
        queryText: String,
        sourcePassage: String?,
    ): Result<List<CrossBookHit>>
    fun scheduleWorkSync(workId: WorkId) {}
    suspend fun purgeWorkSyncState(workId: WorkId) {}
}

interface DesktopBridgePort {
    suspend fun checkHealth(token: String, baseUrl: String): Boolean = true
    suspend fun fetchCatalog(token: String, baseUrl: String, query: String?): List<DesktopBookSummary>
    suspend fun fetchCatalog(
        token: String,
        baseUrl: String,
        query: String?,
        onlyWithCache: Boolean,
    ): List<DesktopBookSummary> = fetchCatalog(token, baseUrl, query)
    suspend fun fetchOutbox(token: String, baseUrl: String): List<OutboxTicket>
    suspend fun ackOutbox(token: String, baseUrl: String, ticketIds: List<String>)
    suspend fun downloadBundleStream(
        token: String,
        baseUrl: String,
        workId: WorkId,
        destFile: String,
        resumeOffset: Long,
    ): Flow<Long>
    suspend fun searchRelated(
        token: String,
        baseUrl: String,
        excludeWorkId: WorkId,
        query: String,
        sourceText: String?,
    ): List<CrossBookHit>
    suspend fun pushProgressShard(token: String, baseUrl: String, shard: DeviceProgressShard)
    suspend fun fetchProgressShards(
        token: String,
        baseUrl: String,
        workId: WorkId,
    ): List<DeviceProgressShard> = emptyList()
}

interface StateSyncPort {
    suspend fun putShard(relativePath: String, contentBytes: ByteArray)
    suspend fun listShards(prefix: String): List<String>
    suspend fun getShard(relativePath: String): ByteArray?
    suspend fun probeConnection(): Result<Unit> = runCatchingCancellable {
        listShards("progress/")
        Unit
    }
}

data class DesktopEndpointInfo(
    val baseUrl: String,
    val pairedDeviceId: DeviceId,
)

sealed interface BundleTransferState {
    data class Downloading(val workId: WorkId, val bytesReceived: Long, val totalBytes: Long?) : BundleTransferState
    data class Ingested(val workId: WorkId) : BundleTransferState
    data class Failed(val workId: WorkId, val failure: AppFailure) : BundleTransferState
}

data class RemoteCursorBanner(
    val sourceDeviceId: DeviceId,
    val remoteCursor: ReadingAnchor,
    val message: String,
)

data class SyncMergeOutcome(
    val workId: WorkId,
    val mergedNoteCount: Int,
    val remoteCursorBanner: RemoteCursorBanner? = null,
)
