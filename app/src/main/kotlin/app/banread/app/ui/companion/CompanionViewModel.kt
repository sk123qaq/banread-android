package app.banread.app.ui.companion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.app.reader.VizHostController
import app.banread.app.ui.common.userFacingFailureText
import app.banread.model.AppFailure
import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionEngine
import app.banread.model.CompanionEvent
import app.banread.model.CompanionQaThreadSummary
import app.banread.model.CompanionQaTurn
import app.banread.model.CompanionRequest
import app.banread.model.DesktopCompanionNote
import app.banread.model.LibraryVault
import app.banread.model.ReadProfileId
import app.banread.model.ReaderEngine
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.TokenEstimate
import app.banread.model.ToolId
import app.banread.model.ToolScope
import app.banread.model.VizHostEvent
import app.banread.model.WorkId
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import app.banread.model.registry.CompanionProfileSpec
import app.banread.model.registry.CompanionProfileSpecs
import app.banread.model.registry.PostToolHint
import app.banread.model.registry.ProfileRegistry
import app.banread.model.registry.ReadProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

enum class CompanionDetent {
    CLOSED,
    PEEK,
    HALF,
    FULL,
}

enum class CompanionScopeChoice(val labelZh: String) {
    SELECTION("选段"),
    CHAPTER("本章"),
}

enum class CompanionStage(val labelZh: String) {
    PRE("读前"),
    DURING("读中"),
    POST("读后"),
}

data class CompanionGlossaryEntry(
    val term: String,
    val def: String,
    val group: String,
    val badge: String,
    val blocks: List<String> = emptyList(),
)

data class CompanionToolItem(
    val toolId: ToolId,
    val label: String,
    val isUniversal: Boolean = false,
)

data class CompanionQaMessage(
    val id: String,
    val question: String,
    val thinkingText: String,
    val answerMarkdown: String,
    val isStreaming: Boolean,
    val errorText: String? = null,
)

data class CompanionUiState(
    val workId: WorkId? = null,
    val detent: CompanionDetent = CompanionDetent.CLOSED,
    val activeProfile: ReadProfile? = null,
    val literatureSubKind: String? = null,
    val allProfiles: List<ReadProfile> = emptyList(),
    val literatureSubKindHints: Map<String, String> = emptyMap(),
    val scopeChoice: CompanionScopeChoice = CompanionScopeChoice.CHAPTER,
    val currentChapterOrdinal: ChapterOrdinal = ChapterOrdinal(1),
    val selectionAnchor: ReadingAnchor? = null,
    val selectedBlockIds: List<BlockId> = emptyList(),
    val selectedText: String = "",
    val tools: List<CompanionToolItem> = emptyList(),
    val activeToolId: ToolId = ToolId("chapter_map"),
    val readyToolIds: Set<ToolId> = emptySet(),
    val runningToolIds: Set<ToolId> = emptySet(),
    val isRunningTool: Boolean = false,
    val isPausedTool: Boolean = false,
    val runningTaskCount: Int = 0,
    val hasUnreadBackgroundCompletion: Boolean = false,
    val pinnedBlocks: List<app.banread.model.CompanionBlockPin> = emptyList(),
    val vizContentHeightDp: Int = 0,
    val activeArtifact: AuditedArtifact? = null,
    val isActiveArtifactStale: Boolean = false,
    val isActiveArtifactPinned: Boolean = false,
    val activeArtifactTokenCost: Long = 0L,
    val activeTokenEstimate: TokenEstimate? = null,
    val activeWaitingStartedAtMs: Long? = null,
    val streamingThinking: String = "",
    val streamingMarkdown: String = "",
    val toolFailure: AppFailure? = null,
    val cachedToolIds: Set<ToolId> = emptySet(),
    val desktopNotes: List<DesktopCompanionNote> = emptyList(),
    val qaThreads: List<CompanionQaThreadSummary> = emptyList(),
    val activeQaThreadId: String? = null,
    val attachedContextLabel: String? = null,
    val attachedContextDismissed: Boolean = false,
    val qaMessages: List<CompanionQaMessage> = emptyList(),
    val showPerspectivePicker: Boolean = false,
    val isFullscreenVizOpen: Boolean = false,
    val toastMessage: String? = null,
    val activeSpec: CompanionProfileSpec? = null,
    val stage: CompanionStage = CompanionStage.PRE,
    val showGlossary: Boolean = false,
    val activeNoteIndex: Int = 0,
    val quietMode: Boolean = false,
    val revealedHints: Set<Int> = emptySet(),
    val focusedTerm: String = "",
    val inToolDetail: Boolean = false,
    val companionGuide: AuditedArtifact.CompanionGuide? = null,
    val companionGuideSkeleton: AuditedArtifact.CompanionGuide? = null,
    val isCompanionGuideStale: Boolean = false,
    val isCompanionGuidePinned: Boolean = false,
    val isGeneratingGuide: Boolean = false,
    val guideWaitingStartedAtMs: Long? = null,
    val guideThinkingText: String = "",
    val guideTokenEstimate: TokenEstimate? = null,
    val guideFailure: AppFailure? = null,
    val glossaryEntries: List<CompanionGlossaryEntry> = emptyList(),
)

class CompanionViewModel(
    private val companionEngine: CompanionEngine,
    private val libraryVault: LibraryVault,
    private val readerEngine: ReaderEngine,
    private val profileRegistry: ProfileRegistry,
    private val vizHostController: VizHostController,
    private val streamingThrottleMs: Long = 60L,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val deduplicatedProfiles = profileRegistry.profiles.distinctBy { it.readType }
    private var activeTheme: ReaderTheme = ReaderTheme.SEPIA_WARM
    private val tasks = CompanionTaskRegistry()
    private var currentThreadId: String = UUID.randomUUID().toString()
    private var onJumpCallback: ((ReadingAnchor) -> Unit)? = null
    private var renderedArtifact: AuditedArtifact? = null
    private var vizRenderGeneration: Int = 0
    private val activeQaJobs = linkedSetOf<Job>()

    private val _uiState = MutableStateFlow(
        CompanionUiState(
            allProfiles = deduplicatedProfiles,
            literatureSubKindHints = profileRegistry.literatureSubKindHints,
            activeQaThreadId = currentThreadId,
        ),
    )
    val uiState: StateFlow<CompanionUiState> = _uiState.asStateFlow()

    fun bindVizHost() {
        vizHostController.attachWebView { event ->
            when (event) {
                is VizHostEvent.JumpToBlock -> jumpToBlock(event.blockId)
                VizHostEvent.OpenFullscreen -> setFullscreenVizOpen(!_uiState.value.isFullscreenVizOpen)
                is VizHostEvent.Rendered -> {
                    if (!_uiState.value.isFullscreenVizOpen && event.heightDp > 0) {
                        _uiState.value = _uiState.value.copy(vizContentHeightDp = event.heightDp)
                    }
                }
                is VizHostEvent.Error -> {
                    _uiState.value = _uiState.value.copy(
                        toastMessage = "图解渲染提示：${event.message}",
                        vizContentHeightDp = 0,
                    )
                }
            }
        }
    }

    fun setTheme(theme: ReaderTheme) {
        activeTheme = theme
        viewModelScope.launch {
            vizHostController.updateTheme(theme)
        }
    }

    fun openSheet(
        workId: WorkId,
        currentOrdinal: ChapterOrdinal,
        detent: CompanionDetent = CompanionDetent.HALF,
        selectionAnchor: ReadingAnchor? = null,
        selectedText: String = "",
        initialToolId: ToolId? = null,
        selectedBlockIds: List<BlockId> = emptyList(),
        initialThreadId: String? = null,
        onJumpedToReader: ((ReadingAnchor) -> Unit)? = null,
    ) {
        onJumpCallback = onJumpedToReader
        val isNewWork = _uiState.value.workId != workId
        if (isNewWork) {
            currentThreadId = UUID.randomUUID().toString()
        }
        viewModelScope.launch {
            val toolbox = companionEngine.recommendedTools(workId)
            val profile = profileRegistry.profileById(toolbox.profileId)

            val hasSelection = selectionAnchor != null && selectedText.isNotBlank()
            val initialScope = when {
                hasSelection -> CompanionScopeChoice.SELECTION
                isNewWork -> CompanionScopeChoice.CHAPTER
                _uiState.value.scopeChoice == CompanionScopeChoice.SELECTION -> CompanionScopeChoice.CHAPTER
                else -> _uiState.value.scopeChoice
            }
            val tools = buildToolStrip(profile, initialScope)
            val requestedTool = initialToolId ?: if (isNewWork) null else _uiState.value.activeToolId
            val pickedTool = tools.firstOrNull { it.toolId == requestedTool }?.toolId
                ?: tools.firstOrNull { it.toolId.raw != "chapter_map" }?.toolId
                ?: tools.firstOrNull()?.toolId
                ?: ToolId("chapter_map")

            val resolvedBlockIds = if (hasSelection) {
                selectedBlockIds.ifEmpty {
                    listOfNotNull(
                        when (selectionAnchor) {
                            is ReadingAnchor.ReflowCfi -> selectionAnchor.blockId
                            is ReadingAnchor.BlockOffset -> selectionAnchor.blockId
                            is ReadingAnchor.PdfPage -> null
                        },
                    )
                }
            } else {
                emptyList()
            }

            val pins = runCatchingCancellable { companionEngine.listPinnedBlocks(workId, currentOrdinal) }
                .logFailure("CompanionViewModel", "listPinnedBlocks on open")
                .getOrDefault(emptyList())
            val spec = profileRegistry.companionSpec(profile.readType, toolbox.literatureSubKind)
            val openDetail = hasSelection || initialToolId != null

            _uiState.value = _uiState.value.copy(
                workId = workId,
                detent = detent,
                activeProfile = profile,
                activeSpec = spec,
                literatureSubKind = toolbox.literatureSubKind,
                scopeChoice = initialScope,
                currentChapterOrdinal = currentOrdinal,
                selectionAnchor = selectionAnchor.takeIf { hasSelection },
                selectedBlockIds = resolvedBlockIds,
                selectedText = if (hasSelection) selectedText else "",
                tools = tools,
                activeToolId = pickedTool,
                inToolDetail = openDetail,
                showGlossary = false,
                hasUnreadBackgroundCompletion = false,
                pinnedBlocks = pins,
                qaMessages = if (isNewWork) emptyList() else _uiState.value.qaMessages,
                activeNoteIndex = if (isNewWork) 0 else _uiState.value.activeNoteIndex,
                revealedHints = if (isNewWork) emptySet() else _uiState.value.revealedHints,
                focusedTerm = if (isNewWork) "" else _uiState.value.focusedTerm,
            )

            loadChapterCompanionData(
                workId = workId,
                ordinal = currentOrdinal,
                restoreLatestThread = isNewWork && initialThreadId == null,
            )
            if (initialThreadId != null) {
                selectQaThread(initialThreadId)
            }
            refreshChapterSkeleton(workId, currentOrdinal, profile.readType.raw)

            val cachedIds = _uiState.value.cachedToolIds
            val guideKey = companionGuideKey(workId, currentOrdinal)
            if (GUIDE_TOOL_ID in cachedIds && tasks.slot(guideKey) == null) {
                runGuideInternal(forceRefresh = false)
            }
            if (openDetail && initialToolId != null && initialToolId.raw != "ask") {
                runToolInternal(pickedTool, forceRefresh = false)
            } else if (openDetail && hasSelection && pickedTool.raw != "ask") {
                val selCached = pickedTool.takeIf { it in cachedIds }
                val selSlot = displayedKey(_uiState.value)?.let { tasks.slot(it) }
                if (selCached != null && selSlot == null) {
                    runToolInternal(selCached, forceRefresh = false)
                } else {
                    publish()
                }
            } else {
                publish()
            }
        }
    }

    /**
     * 进入书籍或切换章节时同步章节上下文：置顶段落、已缓存工具绿点、桌面旁批与按章隔离的问答线程。
     * 由阅读器在书籍打开时调用，不依赖抽屉是否可见。
     */
    fun syncReaderChapter(workId: WorkId, ordinal: ChapterOrdinal) {
        val state = _uiState.value
        val workChanged = state.workId != workId
        val chapterChanged = state.currentChapterOrdinal != ordinal
        if (workChanged || chapterChanged) {
            cancelAllQaJobs()
            currentThreadId = UUID.randomUUID().toString()
            _uiState.value = state.copy(
                workId = workId,
                currentChapterOrdinal = ordinal,
                pinnedBlocks = emptyList(),
                cachedToolIds = emptySet(),
                desktopNotes = emptyList(),
                qaThreads = emptyList(),
                qaMessages = emptyList(),
                activeQaThreadId = currentThreadId,
                isActiveArtifactStale = false,
                isActiveArtifactPinned = false,
                activeArtifactTokenCost = 0L,
                inToolDetail = false,
                showGlossary = false,
                activeNoteIndex = 0,
                revealedHints = emptySet(),
                focusedTerm = "",
                companionGuide = null,
                companionGuideSkeleton = null,
                isCompanionGuideStale = false,
                isCompanionGuidePinned = false,
                guideFailure = null,
                glossaryEntries = emptyList(),
            )
        }
        viewModelScope.launch {
            loadChapterCompanionData(workId, ordinal, restoreLatestThread = true)
            val cur = _uiState.value
            if (cur.workId == workId && cur.currentChapterOrdinal == ordinal) {
                cur.activeProfile?.readType?.raw?.let { refreshChapterSkeleton(workId, ordinal, it) }
                if (GUIDE_TOOL_ID in cur.cachedToolIds) {
                    val guideKey = companionGuideKey(workId, ordinal)
                    if (tasks.slot(guideKey) == null) {
                        runGuideInternal(forceRefresh = false)
                    }
                }
            }
            publish()
        }
    }

    private suspend fun loadChapterCompanionData(
        workId: WorkId,
        ordinal: ChapterOrdinal,
        restoreLatestThread: Boolean,
    ) {
        val pins = runCatchingCancellable { companionEngine.listPinnedBlocks(workId, ordinal) }
            .logFailure("CompanionViewModel", "listPinnedBlocks")
            .getOrDefault(emptyList())
        // 绿点严格跟随当前作用域，避免章节缓存串入选段模式。
        val cachedScope = resolveToolScope(_uiState.value)
        val cached = runCatchingCancellable { companionEngine.listCachedTools(workId, cachedScope) }
            .logFailure("CompanionViewModel", "listCachedTools")
            .getOrDefault(emptyList())
        val notes = runCatchingCancellable { companionEngine.listDesktopNotes(workId, ordinal) }
            .logFailure("CompanionViewModel", "listDesktopNotes")
            .getOrDefault(emptyList())
        val threads = runCatchingCancellable { companionEngine.listQaThreads(workId, ordinal) }
            .logFailure("CompanionViewModel", "listQaThreads")
            .getOrDefault(emptyList())
        val current = _uiState.value
        if (current.workId != workId || current.currentChapterOrdinal != ordinal) return

        var threadId = current.activeQaThreadId
        var messages = current.qaMessages
        if (restoreLatestThread) {
            val latest = threads.firstOrNull()
            if (latest != null) {
                threadId = latest.threadId
                messages = runCatchingCancellable { companionEngine.getQaThreadTurns(workId, latest.threadId) }
                    .logFailure("CompanionViewModel", "getQaThreadTurns")
                    .getOrDefault(emptyList())
                    .let(::qaMessagesFromTurns)
            } else {
                threadId = currentThreadId
                messages = emptyList()
            }
        }
        if (threadId != null) currentThreadId = threadId

        _uiState.value = _uiState.value.copy(
            pinnedBlocks = pins,
            cachedToolIds = if (resolveToolScope(_uiState.value) == cachedScope) {
                cached.map { it.toolId }.toSet()
            } else {
                _uiState.value.cachedToolIds
            },
            desktopNotes = notes,
            qaThreads = threads,
            activeQaThreadId = threadId,
            qaMessages = messages,
        )
    }

    private fun qaMessagesFromTurns(turns: List<CompanionQaTurn>): List<CompanionQaMessage> {
        val messages = mutableListOf<CompanionQaMessage>()
        var pending: CompanionQaMessage? = null
        turns.sortedBy { it.turnIndex }.forEach { turn ->
            when (turn.role) {
                "user" -> {
                    pending?.let { messages += it }
                    pending = CompanionQaMessage(
                        id = "turn-${turn.id}",
                        question = turn.content,
                        thinkingText = "",
                        answerMarkdown = "",
                        isStreaming = false,
                    )
                }
                "assistant" -> {
                    val current = pending
                    if (current != null) {
                        pending = current.copy(answerMarkdown = turn.content)
                    } else {
                        messages += CompanionQaMessage(
                            id = "turn-${turn.id}",
                            question = "",
                            thinkingText = "",
                            answerMarkdown = turn.content,
                            isStreaming = false,
                        )
                    }
                }
            }
        }
        pending?.let { messages += it }
        return messages
    }

    fun refreshQaThreads() {
        val state = _uiState.value
        val wId = state.workId ?: return
        viewModelScope.launch {
            val threads = runCatchingCancellable { companionEngine.listQaThreads(wId, state.currentChapterOrdinal) }
                .logFailure("CompanionViewModel", "refreshQaThreads")
                .getOrDefault(emptyList())
            if (_uiState.value.workId == wId && _uiState.value.currentChapterOrdinal == state.currentChapterOrdinal) {
                _uiState.value = _uiState.value.copy(qaThreads = threads)
            }
        }
    }

    fun onReaderChapterChanged(ordinal: ChapterOrdinal) {
        val state = _uiState.value
        if (state.workId == null || state.currentChapterOrdinal == ordinal) return
        cancelAllQaJobs()
        val hadSelection = state.selectionAnchor != null || state.selectedText.isNotBlank()
        val nextScope = if (state.scopeChoice == CompanionScopeChoice.SELECTION) {
            CompanionScopeChoice.CHAPTER
        } else {
            state.scopeChoice
        }
        val profile = state.activeProfile
        val updatedTools = if (profile != null && nextScope != state.scopeChoice) {
            buildToolStrip(profile, nextScope)
        } else {
            state.tools
        }
        val nextTool = updatedTools.firstOrNull { it.toolId == state.activeToolId }?.toolId
            ?: updatedTools.firstOrNull()?.toolId
            ?: state.activeToolId
        _uiState.value = state.copy(
            currentChapterOrdinal = ordinal,
            scopeChoice = nextScope,
            selectionAnchor = if (hadSelection) null else state.selectionAnchor,
            selectedBlockIds = if (hadSelection) emptyList() else state.selectedBlockIds,
            selectedText = if (hadSelection) "" else state.selectedText,
            tools = updatedTools,
            activeToolId = nextTool,
        )
        publish()
        syncReaderChapter(state.workId, ordinal)
    }

    fun refreshPinnedBlocks(workId: WorkId? = _uiState.value.workId, ordinal: ChapterOrdinal = _uiState.value.currentChapterOrdinal) {
        val wId = workId ?: return
        viewModelScope.launch {
            val pins = runCatchingCancellable { companionEngine.listPinnedBlocks(wId, ordinal) }
                .logFailure("CompanionViewModel", "refreshPinnedBlocks")
                .getOrDefault(emptyList())
            if (_uiState.value.workId == wId && _uiState.value.currentChapterOrdinal == ordinal) {
                _uiState.value = _uiState.value.copy(pinnedBlocks = pins)
            }
        }
    }

    fun setDetent(detent: CompanionDetent) {
        _uiState.value = _uiState.value.copy(
            detent = detent,
            hasUnreadBackgroundCompletion = if (detent != CompanionDetent.CLOSED) {
                false
            } else {
                _uiState.value.hasUnreadBackgroundCompletion
            },
        )
        if (detent == CompanionDetent.CLOSED) {
            setFullscreenVizOpen(false)
        }
    }

    fun selectScope(choice: CompanionScopeChoice) {
        val state = _uiState.value
        val profile = state.activeProfile
        val updatedTools = if (profile != null) buildToolStrip(profile, choice) else state.tools
        val picked = updatedTools.firstOrNull { it.toolId == state.activeToolId }?.toolId
            ?: updatedTools.firstOrNull { it.toolId.raw != "chapter_map" }?.toolId
            ?: updatedTools.firstOrNull()?.toolId
            ?: state.activeToolId
        _uiState.value = state.copy(
            scopeChoice = choice,
            tools = updatedTools,
            activeToolId = picked,
        )
        val wId = state.workId
        if (wId != null) {
            val scope = resolveToolScope(_uiState.value)
            viewModelScope.launch {
                val cached = runCatchingCancellable { companionEngine.listCachedTools(wId, scope) }
                    .logFailure("CompanionViewModel", "selectScope listCachedTools")
                    .getOrDefault(emptyList())
                val cur = _uiState.value
                if (cur.workId == wId && cur.scopeChoice == choice) {
                    _uiState.value = cur.copy(cachedToolIds = cached.map { it.toolId }.toSet())
                }
            }
        }
        runToolInternal(picked, forceRefresh = false)
    }

    fun openPerspectivePicker() {
        _uiState.value = _uiState.value.copy(showPerspectivePicker = true)
    }

    fun closePerspectivePicker() {
        _uiState.value = _uiState.value.copy(showPerspectivePicker = false)
    }

    fun switchPerspective(profileId: ReadProfileId, literatureSubKind: String?) {
        val wId = _uiState.value.workId ?: return
        viewModelScope.launch {
            val cleanSub = if (profileId.raw == "literature") literatureSubKind?.takeIf { it.isNotBlank() } else null
            libraryVault.overrideProfile(wId, profileId, cleanSub)
            val profile = profileRegistry.profileById(profileId)
            val spec = profileRegistry.companionSpec(profileId, cleanSub)
            val scopeChoice = _uiState.value.scopeChoice
            val tools = buildToolStrip(profile, scopeChoice)
            val firstTool = tools.firstOrNull { it.toolId.raw != "chapter_map" }?.toolId
                ?: tools.firstOrNull()?.toolId
                ?: ToolId("chapter_map")
            _uiState.value = _uiState.value.copy(
                activeProfile = profile,
                activeSpec = spec,
                literatureSubKind = cleanSub,
                tools = tools,
                activeToolId = firstTool,
                showPerspectivePicker = false,
                revealedHints = emptySet(),
            )
            publish()
        }
    }

    fun selectStage(stage: CompanionStage) {
        _uiState.value = _uiState.value.copy(
            stage = stage,
            showGlossary = false,
            inToolDetail = false,
            scopeChoice = if (_uiState.value.scopeChoice == CompanionScopeChoice.SELECTION) {
                CompanionScopeChoice.CHAPTER
            } else {
                _uiState.value.scopeChoice
            },
        )
        publish()
    }

    fun toggleGlossary() {
        val next = !_uiState.value.showGlossary || _uiState.value.inToolDetail
        _uiState.value = _uiState.value.copy(
            showGlossary = next,
            inToolDetail = false,
        )
    }

    fun closeGlossary() {
        _uiState.value = _uiState.value.copy(showGlossary = false)
    }

    fun selectNoteIndex(index: Int) {
        val notes = (_uiState.value.companionGuide ?: _uiState.value.companionGuideSkeleton)?.during?.notes.orEmpty()
        if (notes.isEmpty()) return
        _uiState.value = _uiState.value.copy(activeNoteIndex = index.coerceIn(0, notes.lastIndex))
    }

    fun stepNote(delta: Int) {
        selectNoteIndex(_uiState.value.activeNoteIndex + delta)
    }

    fun toggleQuietMode() {
        _uiState.value = _uiState.value.copy(quietMode = !_uiState.value.quietMode)
    }

    fun toggleHint(index: Int) {
        val cur = _uiState.value.revealedHints
        _uiState.value = _uiState.value.copy(
            revealedHints = if (index in cur) cur - index else cur + index,
        )
    }

    fun jumpToDuringForBlock(blockIdRaw: String) {
        val bid = blockIdRaw.trim()
        val guide = _uiState.value.companionGuide?.takeIf { !_uiState.value.isCompanionGuideStale }
            ?: _uiState.value.companionGuideSkeleton
        val noteIdx = guide?.during?.notes?.indexOfFirst { bid in it.blockIds } ?: -1
        if (noteIdx >= 0) {
            _uiState.value = _uiState.value.copy(
                stage = CompanionStage.DURING,
                activeNoteIndex = noteIdx,
                showGlossary = false,
                inToolDetail = false,
            )
            publish()
        } else if (bid.isNotEmpty()) {
            jumpToBlockFromStage(bid)
        }
    }

    fun jumpToBlockFromStage(blockIdRaw: String) {
        val clean = blockIdRaw.trim()
        if (!Regex("^B\\d+$").matches(clean)) return
        jumpToBlock(BlockId(clean))
    }

    fun openPostTool(toolHint: PostToolHint) {
        val state = _uiState.value
        val profile = state.activeProfile
        val updatedTools = if (profile != null) buildToolStrip(profile, CompanionScopeChoice.CHAPTER) else state.tools
        val toolId = toolHint.toolId
        _uiState.value = state.copy(
            scopeChoice = CompanionScopeChoice.CHAPTER,
            tools = updatedTools,
            activeToolId = toolId,
            showGlossary = false,
            inToolDetail = true,
        )
        runToolInternal(toolId, forceRefresh = false)
    }

    fun exitToolDetail() {
        _uiState.value = _uiState.value.copy(
            inToolDetail = false,
            showGlossary = false,
            scopeChoice = CompanionScopeChoice.CHAPTER,
        )
        publish()
    }

    fun generateCompanionGuide(forceRefresh: Boolean = false) {
        runGuideInternal(forceRefresh = forceRefresh)
    }

    fun cancelCompanionGuideGeneration() {
        val state = _uiState.value
        val wId = state.workId ?: return
        val key = companionGuideKey(wId, state.currentChapterOrdinal)
        if (tasks.pause(key)) {
            publish()
        }
    }

    fun selectTool(toolId: ToolId, forceRefresh: Boolean = false) {
        _uiState.value = _uiState.value.copy(
            activeToolId = toolId,
            inToolDetail = true,
            showGlossary = false,
        )
        val cachedHit = toolId in _uiState.value.cachedToolIds &&
            displayedKey(_uiState.value)?.let { tasks.slot(it) } == null
        if (toolId.raw != "ask" && (forceRefresh || cachedHit)) {
            runToolInternal(toolId, forceRefresh = forceRefresh)
        } else {
            publish()
        }
    }

    fun startActiveTool(forceRefresh: Boolean = false) {
        val toolId = _uiState.value.activeToolId
        if (toolId.raw == "ask") return
        runToolInternal(toolId, forceRefresh = forceRefresh)
    }

    fun pauseActiveTool() {
        val key = displayedKey(_uiState.value) ?: return
        if (tasks.pause(key)) {
            publish()
        }
    }

    private fun runToolInternal(toolId: ToolId, forceRefresh: Boolean) {
        val state = _uiState.value
        val wId = state.workId ?: return
        val scope = resolveToolScope(state)
        val key = CompanionTaskKey.of(wId, scope, canonicalToolId(state, toolId))
        if (tasks.begin(key, forceRefresh) != CompanionTaskRegistry.Start.Launch) {
            publish()
            return
        }
        _uiState.value = _uiState.value.copy(activeWaitingStartedAtMs = System.currentTimeMillis())
        viewModelScope.launch {
            val estimate = runCatching {
                companionEngine.estimateTokenCost(
                    CompanionRequest(workId = wId, tool = toolId, scope = scope, forceRefresh = forceRefresh),
                )
            }.getOrNull()
            val cur = _uiState.value
            if (cur.workId == wId && cur.activeToolId == toolId && cur.isRunningTool) {
                _uiState.value = cur.copy(
                    activeTokenEstimate = estimate,
                    activeWaitingStartedAtMs = cur.activeWaitingStartedAtMs ?: System.currentTimeMillis(),
                )
            }
        }
        publish()
        // LAZY + attachJob before start(): a stream that completes immediately would otherwise reach
        // finishOrMarkFailed while jobs[key] is still null, leaving the key stuck in `running`.
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val activeJob = coroutineContext[Job]
            try {
                val request = CompanionRequest(
                    workId = wId,
                    tool = toolId,
                    scope = scope,
                    forceRefresh = forceRefresh,
                )
                companionEngine.runTool(request).collect { event ->
                    when (event) {
                        is CompanionEvent.CachedHit -> {
                            if (tasks.ready(key, event.artifact, event.isStale, event.isPinned, event.tokenCost, job = activeJob)) {
                                markCompletedIfBackground()
                                if (scope is ToolScope.Selection) {
                                    refreshPinnedBlocks(wId, scope.anchor.ordinal)
                                }
                            }
                        }
                        is CompanionEvent.StreamingDelta -> {
                            if (event.isThinking) {
                                tasks.appendThinking(key, event.delta, job = activeJob)
                            } else {
                                tasks.appendMarkdown(key, event.delta, job = activeJob)
                            }
                        }
                        is CompanionEvent.Done -> {
                            if (tasks.ready(key, event.artifact, isPinned = event.isPinned, tokenCost = event.tokenCost, job = activeJob)) {
                                markCompletedIfBackground()
                                val cur = _uiState.value
                                if (cur.workId == wId && resolveToolScope(cur) == scope) {
                                    _uiState.value = cur.copy(
                                        cachedToolIds = cur.cachedToolIds + canonicalToolId(cur, toolId),
                                    )
                                }
                                if (scope is ToolScope.Selection) {
                                    refreshPinnedBlocks(wId, scope.anchor.ordinal)
                                }
                            }
                        }
                        is CompanionEvent.Failure -> tasks.failed(key, event.error, job = activeJob)
                    }
                    publish()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                tasks.failed(key, INTERRUPTED_FAILURE, job = activeJob)
                publish()
            } finally {
                tasks.finishOrMarkFailed(key, INTERRUPTED_FAILURE, job = activeJob)
                publish()
            }
        }
        tasks.attachJob(key, job)
        job.start()
    }

    private fun runGuideInternal(forceRefresh: Boolean) {
        val state = _uiState.value
        val wId = state.workId ?: return
        val ordinal = state.currentChapterOrdinal
        val scope = ToolScope.Chapter(ordinal)
        val key = companionGuideKey(wId, ordinal)
        if (tasks.begin(key, forceRefresh) != CompanionTaskRegistry.Start.Launch) {
            publish()
            return
        }
        _uiState.value = _uiState.value.copy(
            guideWaitingStartedAtMs = System.currentTimeMillis(),
            guideFailure = null,
        )
        viewModelScope.launch {
            val estimate = runCatching {
                companionEngine.estimateTokenCost(
                    CompanionRequest(workId = wId, tool = GUIDE_TOOL_ID, scope = scope, forceRefresh = forceRefresh),
                )
            }.getOrNull()
            val cur = _uiState.value
            if (cur.workId == wId && cur.currentChapterOrdinal == ordinal && cur.isGeneratingGuide) {
                _uiState.value = cur.copy(guideTokenEstimate = estimate)
            }
        }
        publish()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val activeJob = coroutineContext[Job]
            try {
                companionEngine.runTool(
                    CompanionRequest(workId = wId, tool = GUIDE_TOOL_ID, scope = scope, forceRefresh = forceRefresh),
                ).collect { event ->
                    when (event) {
                        is CompanionEvent.CachedHit -> {
                            if (tasks.ready(key, event.artifact, event.isStale, event.isPinned, event.tokenCost, job = activeJob)) {
                                markCompletedIfBackground()
                            }
                        }
                        is CompanionEvent.StreamingDelta -> {
                            if (event.isThinking) {
                                tasks.appendThinking(key, event.delta, job = activeJob)
                            }
                        }
                        is CompanionEvent.Done -> {
                            if (tasks.ready(key, event.artifact, isPinned = event.isPinned, tokenCost = event.tokenCost, job = activeJob)) {
                                markCompletedIfBackground()
                                val cur = _uiState.value
                                if (cur.workId == wId && cur.currentChapterOrdinal == ordinal) {
                                    _uiState.value = cur.copy(cachedToolIds = cur.cachedToolIds + GUIDE_TOOL_ID)
                                }
                            }
                        }
                        is CompanionEvent.Failure -> tasks.failed(key, event.error, job = activeJob)
                    }
                    publish()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                tasks.failed(key, INTERRUPTED_FAILURE, job = activeJob)
                publish()
            } finally {
                tasks.finishOrMarkFailed(key, INTERRUPTED_FAILURE, job = activeJob)
                publish()
            }
        }
        tasks.attachJob(key, job)
        job.start()
    }

    private fun refreshChapterSkeleton(workId: WorkId, ordinal: ChapterOrdinal, readType: String) {
        viewModelScope.launch {
            val slice = runCatchingCancellable { libraryVault.loadChapterInputs(workId, ordinal) }
                .logFailure("CompanionViewModel", "loadChapterInputs skeleton")
                .getOrNull() ?: return@launch
            val ch = slice.chapters.firstOrNull { it.ordinal == ordinal } ?: return@launch
            val cur = _uiState.value
            if (cur.workId != workId || cur.currentChapterOrdinal != ordinal) return@launch
            val headings = ch.blocks.filter {
                val t = it.text.trim()
                t.startsWith("#") || (t.length in 2..36 && Regex("""^第[零一二三四五六七八九十百千万0-9]+[章节回部卷篇节]""").containsMatchIn(t))
            }
            val stops = headings.take(5).mapIndexed { idx, blk ->
                val span = (100 / headings.take(5).size.coerceAtLeast(1)).coerceIn(15, 60)
                val startPct = (idx * 100) / headings.take(5).size.coerceAtLeast(1)
                val endPct = (((idx + 1) * 100) / headings.take(5).size.coerceAtLeast(1)).coerceAtMost(100)
                app.banread.model.CompanionStop(
                    title = blk.text.trim().trimStart('#', ' ').take(24),
                    pctLabel = "$startPct–$endPct%",
                    pctSpan = span,
                    desc = "从章节小节骨架自动提取，生成三态伴读后将补充精编说明。",
                    blockId = blk.blockId.value,
                )
            }
            val skeleton = AuditedArtifact.CompanionGuide(
                caption = "${ch.title} · 自动骨架",
                readType = readType,
                genreLabel = if (cur.isCompanionGuideStale) "自动骨架（正文已更新）" else "自动骨架（尚未精编）",
                pre = app.banread.model.CompanionPre(
                    opening = if (cur.isCompanionGuideStale) {
                        "检测到本章正文已更新，原有精编稿已标记过期；先展示小节骨架，点击上方按钮重新生成。"
                    } else {
                        "本章尚未生成精编三态伴读。你仍可直接阅读正文、查看小节骨架，或在划选句子后随文追问。"
                    },
                    stops = stops,
                    scopeNote = "未生成精编稿前，不做无依据的全局概括或张力推断。",
                ),
                during = app.banread.model.CompanionDuring(
                    notes = listOf(
                        app.banread.model.CompanionDuringNote(
                            blockIds = ch.blocks.map { it.blockId.value },
                            title = "随文阅读",
                            pctLabel = "全章",
                            action = "安静阅读",
                            actionKind = "context",
                            move = "划选任意段落即可说透这句、查词义/译注、拆解前提或直接提问。",
                            nextTip = "生成精编三态伴读后，可按站随查卡点扫障与原句高亮。",
                        ),
                    ),
                ),
            )
            _uiState.value = _uiState.value.copy(companionGuideSkeleton = skeleton)
        }
    }

    private fun companionGuideKey(workId: WorkId, ordinal: ChapterOrdinal): CompanionTaskKey =
        CompanionTaskKey.of(workId, ToolScope.Chapter(ordinal), GUIDE_TOOL_ID)

    private fun markCompletedIfBackground() {
        if (_uiState.value.detent == CompanionDetent.CLOSED) {
            _uiState.value = _uiState.value.copy(hasUnreadBackgroundCompletion = true)
        }
    }

    fun askFollowUp(question: String) {
        val cleanQuestion = question.trim()
        val state = _uiState.value
        val wId = state.workId ?: return
        if (cleanQuestion.isEmpty()) return

        if (_uiState.value.detent == CompanionDetent.PEEK) {
            _uiState.value = _uiState.value.copy(detent = CompanionDetent.HALF)
        }

        val msgId = UUID.randomUUID().toString()
        val initialMsg = CompanionQaMessage(
            id = msgId,
            question = cleanQuestion,
            thinkingText = "",
            answerMarkdown = "",
            isStreaming = true,
        )
        _uiState.value = _uiState.value.copy(qaMessages = _uiState.value.qaMessages + initialMsg)

        val questionScope = resolveToolScope(_uiState.value)
        val attachedContext = if (state.attachedContextDismissed) {
            null
        } else if (state.inToolDetail) {
            state.activeArtifact?.let { CompanionArtifactFormatter.formatArtifactContextSummary(it) }
        } else {
            state.companionGuide?.takeIf { !state.isCompanionGuideStale }
                ?.let { CompanionArtifactFormatter.formatArtifactContextSummary(it) }
                ?: state.activeArtifact?.let { CompanionArtifactFormatter.formatArtifactContextSummary(it) }
        }
        val job = viewModelScope.launch {
            val self = coroutineContext[Job]
            val thinkingBuf = StringBuilder()
            val answerBuf = StringBuilder()
            var lastStreamEmitAt = 0L
            var hasEmittedStream = false
            var completed = false
            fun flushStream(final: Boolean, finalAnswer: String = answerBuf.toString()) {
                val now = nowMs()
                if (!final && hasEmittedStream && now - lastStreamEmitAt < streamingThrottleMs) return
                if (!final) {
                    hasEmittedStream = true
                    lastStreamEmitAt = now
                }
                updateQaMessage(msgId) {
                    it.copy(
                        thinkingText = thinkingBuf.toString(),
                        answerMarkdown = if (final) finalAnswer else answerBuf.toString(),
                        isStreaming = !final,
                    )
                }
            }
            try {
                companionEngine.askFollowUp(
                    threadId = currentThreadId,
                    workId = wId,
                    scope = questionScope,
                    question = cleanQuestion,
                    artifactContext = attachedContext,
                ).collect { event ->
                    when (event) {
                        is CompanionEvent.StreamingDelta -> {
                            if (event.isThinking) thinkingBuf.append(event.delta) else answerBuf.append(event.delta)
                            flushStream(final = false)
                        }
                        is CompanionEvent.Done -> {
                            val md = (event.artifact as? AuditedArtifact.MarkdownReadCard)?.markdown
                                ?: answerBuf.toString()
                            flushStream(final = true, finalAnswer = md)
                            completed = true
                            if (questionScope is ToolScope.Selection) {
                                refreshPinnedBlocks(wId, questionScope.anchor.ordinal)
                            }
                            refreshQaThreads()
                        }
                        is CompanionEvent.CachedHit -> {
                            val md = (event.artifact as? AuditedArtifact.MarkdownReadCard)?.markdown
                                ?: event.artifact.summary
                            updateQaMessage(msgId) {
                                it.copy(answerMarkdown = md, isStreaming = false)
                            }
                            completed = true
                        }
                        is CompanionEvent.Failure -> {
                            flushStream(final = true)
                            updateQaMessage(msgId) {
                                it.copy(errorText = formatFailureMessage(event.error))
                            }
                            completed = true
                        }
                    }
                }
            } catch (e: CancellationException) {
                flushStream(final = true)
                completed = true
                throw e
            } catch (e: Throwable) {
                flushStream(final = true)
                updateQaMessage(msgId) {
                    it.copy(errorText = formatFailureMessage(INTERRUPTED_FAILURE))
                }
                completed = true
            } finally {
                synchronized(activeQaJobs) { activeQaJobs.remove(self) }
                if (!completed) {
                    flushStream(final = true)
                }
            }
        }
        synchronized(activeQaJobs) { activeQaJobs.add(job) }
    }

    fun stopFollowUp() {
        // 先记录调用瞬间仍在流式输出的消息：cancelAllQaJobs 触发 finally 后这些消息可能已经翻转为非流式。
        val streamingIds = _uiState.value.qaMessages.filter { it.isStreaming }.map { it.id }.toSet()
        cancelAllQaJobs()
        if (streamingIds.isEmpty()) return
        val state = _uiState.value
        _uiState.value = state.copy(
            qaMessages = state.qaMessages.map { message ->
                if (message.id !in streamingIds) {
                    message
                } else {
                    message.copy(
                        isStreaming = false,
                        answerMarkdown = if (message.answerMarkdown.isBlank()) {
                            "（已停止生成）"
                        } else {
                            message.answerMarkdown.trimEnd() + "\n\n_已停止_"
                        },
                    )
                }
            },
            toastMessage = "已停止生成",
        )
    }

    fun selectQaThread(threadId: String) {
        val wId = _uiState.value.workId ?: return
        cancelAllQaJobs()
        currentThreadId = threadId
        _uiState.value = _uiState.value.copy(activeQaThreadId = threadId, qaMessages = emptyList())
        viewModelScope.launch {
            val turns = runCatchingCancellable { companionEngine.getQaThreadTurns(wId, threadId) }
                .logFailure("CompanionViewModel", "selectQaThread")
                .getOrDefault(emptyList())
            if (_uiState.value.activeQaThreadId == threadId) {
                _uiState.value = _uiState.value.copy(qaMessages = qaMessagesFromTurns(turns))
            }
        }
    }

    fun startNewQaThread() {
        cancelAllQaJobs()
        currentThreadId = UUID.randomUUID().toString()
        _uiState.value = _uiState.value.copy(
            activeQaThreadId = currentThreadId,
            qaMessages = emptyList(),
        )
    }

    private fun cancelAllQaJobs() {
        val jobs = synchronized(activeQaJobs) {
            activeQaJobs.toList().also { activeQaJobs.clear() }
        }
        jobs.forEach { it.cancel() }
    }

    fun deleteQaThread(threadId: String) {
        val wId = _uiState.value.workId ?: return
        viewModelScope.launch {
            runCatchingCancellable { companionEngine.deleteQaThread(wId, threadId) }
                .logFailure("CompanionViewModel", "deleteQaThread")
            if (_uiState.value.activeQaThreadId == threadId) {
                startNewQaThread()
            }
            refreshQaThreads()
            _uiState.value = _uiState.value.copy(toastMessage = "已删除历史对话")
        }
    }

    fun toggleActiveArtifactPin() {
        val state = _uiState.value
        val wId = state.workId ?: return
        val key = displayedKey(state) ?: return
        val nextPinned = !state.isActiveArtifactPinned
        if (tasks.updateReadyPinned(key, nextPinned)) {
            publish()
        }
        viewModelScope.launch {
            val scope = resolveToolScope(state)
            val tool = canonicalToolId(state, state.activeToolId)
            val ok = runCatchingCancellable { companionEngine.setArtifactPinned(wId, scope, tool, nextPinned) }
                .logFailure("CompanionViewModel", "setArtifactPinned")
                .getOrDefault(false)
            if (!ok) {
                tasks.updateReadyPinned(key, !nextPinned)
                publish()
            }
            _uiState.value = _uiState.value.copy(
                toastMessage = if (ok && nextPinned) "已置顶，清理缓存时保留" else if (ok) "已取消置顶" else "置顶状态未能保存",
            )
        }
    }

    fun toggleChecklistItem(sectionIndex: Int, itemIndex: Int, itemTitle: String) {
        val state = _uiState.value
        val wId = state.workId ?: return
        val dossier = state.activeArtifact as? AuditedArtifact.ExtensionDossier ?: return
        val key = displayedKey(state) ?: return
        val scope = resolveToolScope(state)
        val tool = canonicalToolId(state, state.activeToolId)

        val updated = if (dossier.sections.isNotEmpty()) {
            dossier.copy(
                sections = dossier.sections.mapIndexed { si, section ->
                    if (si != sectionIndex) {
                        section
                    } else {
                        section.copy(
                            items = section.items.mapIndexed { ii, item ->
                                if (ii != itemIndex) item else item.copy(checked = item.checked != true)
                            },
                        )
                    }
                },
            )
        } else {
            dossier.copy(
                items = dossier.items.mapIndexed { ii, item ->
                    if (ii != itemIndex || item.title != itemTitle) item else item.copy(checked = item.checked != true)
                },
            )
        }
        if (updated == dossier) return
        if (tasks.updateReadyArtifact(key, updated)) {
            publish()
        }
        viewModelScope.launch {
            runCatchingCancellable { companionEngine.updateCachedArtifact(wId, scope, tool, updated) }
                .logFailure("CompanionViewModel", "updateCachedArtifact checklist")
        }
    }

    fun saveActiveArtifactAsNote() {
        val state = _uiState.value
        val wId = state.workId ?: return
        val artifact = state.activeArtifact ?: return
        val candidateBlockId = firstArtifactBlock(artifact) ?: DEFAULT_NOTE_BLOCK
        val markdown = CompanionArtifactFormatter.formatArtifactAsMarkdown(artifact)
        viewModelScope.launch {
            val anchor = resolveNoteAnchor(wId, state, candidateBlockId, artifact.summary)
            runCatchingCancellable { readerEngine.saveAnnotation(wId, anchor, "YELLOW", markdown) }
                .logFailure("CompanionViewModel", "saveActiveArtifactAsNote")
                .onSuccess { showToast("已存为本书笔记") }
                .onFailure { showToast("存为笔记失败，请稍后重试") }
        }
    }

    fun saveQaAnswerAsNote(content: String) {
        val state = _uiState.value
        val wId = state.workId ?: return
        viewModelScope.launch {
            val anchor = resolveNoteAnchor(wId, state, DEFAULT_NOTE_BLOCK, content)
            runCatchingCancellable { readerEngine.saveAnnotation(wId, anchor, "YELLOW", content.trim()) }
                .logFailure("CompanionViewModel", "saveQaAnswerAsNote")
                .onSuccess { showToast("已存为本书笔记") }
                .onFailure { showToast("存为笔记失败，请稍后重试") }
        }
    }

    fun clearAttachedContext() {
        _uiState.value = _uiState.value.copy(attachedContextDismissed = true)
    }

    fun showToast(message: String) {
        _uiState.value = _uiState.value.copy(toastMessage = message)
    }

    /**
     * 解析笔记锚点：优先使用选段锚点，否则用产物块号向 L1 校验解析；
     * 读卡类产物没有结构化块号时回退本章首段 [DEFAULT_NOTE_BLOCK]，最后兜底块偏移锚点。
     */
    private suspend fun resolveNoteAnchor(
        workId: WorkId,
        state: CompanionUiState,
        candidateBlockId: BlockId,
        snippet: String,
    ): ReadingAnchor {
        state.selectionAnchor?.let { return it }
        val ordinal = state.currentChapterOrdinal
        val resolved = runCatchingCancellable { libraryVault.resolveAnchor(workId, ordinal, candidateBlockId) }
            .logFailure("CompanionViewModel", "resolveAnchor candidateBlockId=${candidateBlockId.value}")
            .getOrNull()
            ?: if (candidateBlockId != DEFAULT_NOTE_BLOCK) {
                runCatchingCancellable { libraryVault.resolveAnchor(workId, ordinal, DEFAULT_NOTE_BLOCK) }
                    .logFailure("CompanionViewModel", "resolveAnchor defaultBlock")
                    .getOrNull()
            } else {
                null
            }
        return resolved ?: ReadingAnchor.BlockOffset(
            ordinal = ordinal,
            blockId = candidateBlockId,
            charStart = 0,
            charEnd = 0,
            snippet = snippet.take(40),
        )
    }

    private fun firstArtifactBlock(artifact: AuditedArtifact): BlockId? = when (artifact) {
        is AuditedArtifact.ExtensionDossier -> artifact.sections
            .flatMap { it.items }
            .plus(artifact.items)
            .firstNotNullOfOrNull { it.blocks.firstOrNull() }
        is AuditedArtifact.FallbackList -> artifact.items.firstNotNullOfOrNull { it.blocks.firstOrNull() }
        is AuditedArtifact.CompanionGuide -> {
            val raw = artifact.pre.stops.firstOrNull { it.blockId.isNotBlank() }?.blockId
                ?: artifact.post.hooks.firstOrNull { it.blockId.isNotBlank() }?.blockId
                ?: artifact.during.notes.flatMap { it.blockIds }.firstOrNull()
            raw?.takeIf { Regex("^B\\d+$").matches(it) }?.let { BlockId(it) }
        }
        is AuditedArtifact.StructuredDiagram, is AuditedArtifact.MarkdownReadCard -> null
    }

    fun jumpToBlock(blockId: BlockId) {
        val state = _uiState.value
        val wId = state.workId ?: return
        viewModelScope.launch {
            val preferredOrdinal = when (state.scopeChoice) {
                CompanionScopeChoice.SELECTION -> state.selectionAnchor?.ordinal ?: state.currentChapterOrdinal
                CompanionScopeChoice.CHAPTER -> state.currentChapterOrdinal
            }

            val anchor = runCatchingCancellable {
                libraryVault.resolveAnchor(wId, preferredOrdinal, blockId)
            }.getOrElse {
                val outline = runCatchingCancellable { libraryVault.getWorkOutline(wId) }
                    .logFailure("CompanionViewModel", "getWorkOutline for jumpToBlock")
                    .getOrNull()
                val candidates = outline?.bodyChapters?.map { it.ordinal }.orEmpty()
                var resolved: ReadingAnchor? = null
                for (ord in candidates) {
                    val attempt = runCatchingCancellable { libraryVault.resolveAnchor(wId, ord, blockId) }
                        .getOrNull()
                    if (attempt != null) {
                        resolved = attempt
                        break
                    }
                }
                resolved
            }

            if (anchor == null) {
                _uiState.value = _uiState.value.copy(toastMessage = "未在当前章节定位到该段落")
                return@launch
            }

            setFullscreenVizOpen(false)
            _uiState.value = _uiState.value.copy(
                detent = CompanionDetent.PEEK,
                toastMessage = "已定位至原文",
            )
            readerEngine.goTo(anchor, highlightPulseMs = 2_000L)
            onJumpCallback?.invoke(anchor)
        }
    }

    fun setFullscreenVizOpen(open: Boolean) {
        if (_uiState.value.isFullscreenVizOpen == open) return
        _uiState.value = _uiState.value.copy(isFullscreenVizOpen = open)
        vizHostController.setFullscreenMode(open)
    }

    fun clearToast() {
        _uiState.value = _uiState.value.copy(toastMessage = null)
    }

    private fun publish() {
        val base = _uiState.value
        val key = displayedKey(base)
        val slot = key?.let { tasks.slot(it) }
        val activeRunningCount = tasks.pendingCount()
        val wId = base.workId
        val readyIds = LinkedHashSet<ToolId>()
        val runningIds = LinkedHashSet<ToolId>()
        if (wId != null) {
            val scope = resolveToolScope(base)
            base.tools.forEach { tool ->
                val tKey = CompanionTaskKey.of(wId, scope, canonicalToolId(base, tool.toolId))
                when (tasks.slot(tKey)) {
                    is CompanionToolSlot.Ready -> readyIds += tool.toolId
                    is CompanionToolSlot.Running -> runningIds += tool.toolId
                    else -> Unit
                }
            }
        }
        val baseWithStatuses = base.copy(
            readyToolIds = readyIds,
            runningToolIds = runningIds,
        )
        val guideSlot = wId?.let { tasks.slot(companionGuideKey(it, base.currentChapterOrdinal)) }
        val activeSpec = base.activeSpec ?: CompanionProfileSpecs.forReadType(
            base.activeProfile?.readType ?: ReadProfileId("social"),
            base.literatureSubKind,
        )
        val baseWithGuide = when (guideSlot) {
            is CompanionToolSlot.Running -> baseWithStatuses.copy(
                activeSpec = activeSpec,
                isGeneratingGuide = true,
                guideWaitingStartedAtMs = guideSlot.startedAtMs,
                guideThinkingText = guideSlot.thinking,
                guideFailure = null,
            )
            is CompanionToolSlot.Paused -> baseWithStatuses.copy(
                activeSpec = activeSpec,
                isGeneratingGuide = false,
                guideWaitingStartedAtMs = null,
                guideThinkingText = guideSlot.thinking,
                guideTokenEstimate = null,
                guideFailure = null,
            )
            is CompanionToolSlot.Ready -> {
                val guide = guideSlot.artifact as? AuditedArtifact.CompanionGuide
                val clampedIdx = if (guide != null && guide.during.notes.isNotEmpty()) {
                    base.activeNoteIndex.coerceIn(0, guide.during.notes.lastIndex)
                } else {
                    0
                }
                baseWithStatuses.copy(
                    activeSpec = activeSpec,
                    isGeneratingGuide = false,
                    guideWaitingStartedAtMs = null,
                    guideThinkingText = "",
                    guideTokenEstimate = null,
                    guideFailure = null,
                    companionGuide = guide,
                    isCompanionGuideStale = guideSlot.isStale,
                    isCompanionGuidePinned = guideSlot.isPinned,
                    activeNoteIndex = clampedIdx,
                    glossaryEntries = if (guide != null && !guideSlot.isStale) buildUnifiedGlossary(guide, activeSpec) else emptyList(),
                )
            }
            is CompanionToolSlot.Failed -> baseWithStatuses.copy(
                activeSpec = activeSpec,
                isGeneratingGuide = false,
                guideWaitingStartedAtMs = null,
                guideThinkingText = "",
                guideTokenEstimate = null,
                guideFailure = guideSlot.failure,
            )
            null -> baseWithStatuses.copy(
                activeSpec = activeSpec,
                isGeneratingGuide = false,
                guideWaitingStartedAtMs = null,
                guideThinkingText = "",
                guideTokenEstimate = null,
                guideFailure = null,
                companionGuide = null,
                isCompanionGuideStale = false,
                isCompanionGuidePinned = false,
                glossaryEntries = emptyList(),
            )
        }
        val next = when (slot) {
            null -> baseWithGuide.copy(
                isRunningTool = false,
                isPausedTool = false,
                runningTaskCount = activeRunningCount,
                activeArtifact = null,
                isActiveArtifactStale = false,
                isActiveArtifactPinned = false,
                activeArtifactTokenCost = 0L,
                activeTokenEstimate = null,
                activeWaitingStartedAtMs = null,
                streamingThinking = "",
                streamingMarkdown = "",
                toolFailure = null,
            )
            is CompanionToolSlot.Running -> baseWithGuide.copy(
                isRunningTool = true,
                isPausedTool = false,
                runningTaskCount = activeRunningCount,
                activeArtifact = null,
                isActiveArtifactStale = false,
                isActiveArtifactPinned = false,
                activeArtifactTokenCost = 0L,
                activeWaitingStartedAtMs = slot.startedAtMs,
                streamingThinking = slot.thinking,
                streamingMarkdown = slot.markdown,
                toolFailure = null,
            )
            is CompanionToolSlot.Paused -> baseWithGuide.copy(
                isRunningTool = false,
                isPausedTool = true,
                runningTaskCount = activeRunningCount,
                activeArtifact = null,
                isActiveArtifactStale = false,
                isActiveArtifactPinned = false,
                activeArtifactTokenCost = 0L,
                activeTokenEstimate = null,
                activeWaitingStartedAtMs = null,
                streamingThinking = slot.thinking,
                streamingMarkdown = slot.markdown,
                toolFailure = null,
            )
            is CompanionToolSlot.Ready -> {
                val artifactChanged = slot.artifact !== base.activeArtifact
                val toolLabel = base.tools.firstOrNull { it.toolId == base.activeToolId }?.label
                    ?: base.activeProfile?.let { profile ->
                        profile.blueprints.firstOrNull { it.toolId == base.activeToolId }?.label
                            ?: profile.extensions.firstOrNull { it.toolId == base.activeToolId }?.label
                    }
                baseWithGuide.copy(
                    isRunningTool = false,
                    isPausedTool = false,
                    runningTaskCount = activeRunningCount,
                    activeArtifact = slot.artifact,
                    isActiveArtifactStale = slot.isStale,
                    isActiveArtifactPinned = slot.isPinned,
                    activeArtifactTokenCost = slot.tokenCost,
                    activeTokenEstimate = null,
                    activeWaitingStartedAtMs = null,
                    streamingThinking = "",
                    streamingMarkdown = "",
                    toolFailure = null,
                    attachedContextLabel = if (artifactChanged) toolLabel else base.attachedContextLabel,
                    attachedContextDismissed = if (artifactChanged) false else base.attachedContextDismissed,
                )
            }
            is CompanionToolSlot.Failed -> baseWithGuide.copy(
                isRunningTool = false,
                isPausedTool = false,
                runningTaskCount = activeRunningCount,
                activeArtifact = null,
                isActiveArtifactStale = false,
                isActiveArtifactPinned = false,
                activeArtifactTokenCost = 0L,
                activeTokenEstimate = null,
                activeWaitingStartedAtMs = null,
                streamingThinking = "",
                streamingMarkdown = "",
                toolFailure = slot.failure,
            )
        }
        val projected = if (
            next.activeArtifact == null || next.activeArtifact !== base.activeArtifact
        ) {
            next.copy(vizContentHeightDp = 0)
        } else {
            next
        }
        _uiState.value = projected
        syncVizToDisplayedArtifact(projected)
    }

    private fun displayedKey(state: CompanionUiState): CompanionTaskKey? {
        val wId = state.workId ?: return null
        return CompanionTaskKey.of(wId, resolveToolScope(state), canonicalToolId(state, state.activeToolId))
    }

    private fun canonicalToolId(state: CompanionUiState, toolId: ToolId): ToolId =
        if (toolId.raw == "diagram") {
            state.activeProfile?.blueprints?.firstOrNull()?.toolId ?: toolId
        } else {
            toolId
        }

    private fun syncVizToDisplayedArtifact(state: CompanionUiState) {
        val artifact = state.activeArtifact
        if (artifact == null) {
            renderedArtifact = null
            return
        }
        if (artifact == renderedArtifact) return
        if (artifact !is AuditedArtifact.StructuredDiagram && artifact !is AuditedArtifact.FallbackList) {
            renderedArtifact = null
            return
        }
        renderedArtifact = artifact
        val generation = ++vizRenderGeneration
        viewModelScope.launch {
            if (generation == vizRenderGeneration) {
                vizHostController.renderArtifact(artifact, activeTheme)
            }
        }
    }

    private fun updateQaMessage(id: String, transform: (CompanionQaMessage) -> CompanionQaMessage) {
        _uiState.value = _uiState.value.copy(
            qaMessages = _uiState.value.qaMessages.map { if (it.id == id) transform(it) else it },
        )
    }

    private fun buildToolStrip(
        profile: ReadProfile,
        scopeChoice: CompanionScopeChoice = CompanionScopeChoice.CHAPTER,
    ): List<CompanionToolItem> {
        val list = mutableListOf<CompanionToolItem>()
        val seen = mutableSetOf<String>()

        fun addTool(id: String, label: String, isUniversal: Boolean = false) {
            if (seen.add(id)) {
                list += CompanionToolItem(
                    toolId = ToolId(id),
                    label = label,
                    isUniversal = isUniversal,
                )
            }
        }

        if (scopeChoice == CompanionScopeChoice.SELECTION) {
            addTool("critique", "细读审视", isUniversal = true)
            addTool("explain", "白话解释", isUniversal = true)
            addTool("translate", "对读翻译", isUniversal = true)
            addTool("diagram", "一键图解", isUniversal = true)
            addTool("ask", "自由追问", isUniversal = true)
            return list
        }

        addTool("chapter_map", "章节导图")
        profile.blueprints.forEach { bp ->
            addTool(bp.blueprint, bp.label)
        }
        profile.extensions
            .filter { it.action != "compare_context" }
            .forEach { ext ->
                addTool(ext.action, ext.label)
            }
        return list
    }

    private fun buildUnifiedGlossary(
        guide: AuditedArtifact.CompanionGuide,
        spec: CompanionProfileSpec,
    ): List<CompanionGlossaryEntry> {
        val out = mutableListOf<CompanionGlossaryEntry>()
        val seen = mutableSetOf<String>()
        fun add(term: String, def: String, group: String, badge: String, blocks: List<String>) {
            val clean = term.trim()
            if (clean.isEmpty() || !seen.add(clean)) return
            out += CompanionGlossaryEntry(clean, def, group, badge, blocks)
        }
        guide.during.notes.forEach { note ->
            note.terms.forEach { t ->
                val defaultBadge = if (t.group == "concept") "核心概念" else spec.termBadge
                add(t.key, t.def, t.group, t.label.ifBlank { defaultBadge }, note.blockIds)
            }
        }
        guide.pre.glossary.forEach { g ->
            add(g.term, g.def, "background", spec.termBadge, emptyList())
        }
        return out
    }

    private fun resolveToolScope(state: CompanionUiState): ToolScope = when (state.scopeChoice) {
        CompanionScopeChoice.SELECTION -> {
            val anchor = state.selectionAnchor
            if (anchor != null && state.selectedText.isNotBlank()) {
                ToolScope.Selection(anchor, state.selectedText)
            } else {
                ToolScope.Chapter(state.currentChapterOrdinal)
            }
        }
        CompanionScopeChoice.CHAPTER -> ToolScope.Chapter(state.currentChapterOrdinal)
    }

    private fun formatFailureMessage(failure: AppFailure): String =
        userFacingFailureText(failure, "伴读生成未完成，请重试")

    companion object {
        private val INTERRUPTED_FAILURE = AppFailure.NetworkOrSyncConflict("伴读生成中断，请重试")
        private val DEFAULT_NOTE_BLOCK = BlockId("B01")
        val GUIDE_TOOL_ID = ToolId("companion_guide")

        fun factory(
            companionEngine: CompanionEngine,
            libraryVault: LibraryVault,
            readerEngine: ReaderEngine,
            profileRegistry: ProfileRegistry,
            vizHostController: VizHostController,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                CompanionViewModel(
                    companionEngine = companionEngine,
                    libraryVault = libraryVault,
                    readerEngine = readerEngine,
                    profileRegistry = profileRegistry,
                    vizHostController = vizHostController,
                ) as T
        }
    }
}
