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
                            is ReadingAnchor.PdfPage, null -> null
                        },
                    )
                }
            } else {
                emptyList()
            }

            val pins = runCatchingCancellable { companionEngine.listPinnedBlocks(workId, currentOrdinal) }
                .logFailure("CompanionViewModel", "listPinnedBlocks on open")
                .getOrDefault(emptyList())

            _uiState.value = _uiState.value.copy(
                workId = workId,
                detent = detent,
                activeProfile = profile,
                literatureSubKind = toolbox.literatureSubKind,
                scopeChoice = initialScope,
                currentChapterOrdinal = currentOrdinal,
                selectionAnchor = selectionAnchor.takeIf { hasSelection },
                selectedBlockIds = resolvedBlockIds,
                selectedText = if (hasSelection) selectedText else "",
                tools = tools,
                activeToolId = pickedTool,
                hasUnreadBackgroundCompletion = false,
                pinnedBlocks = pins,
                qaMessages = if (isNewWork) emptyList() else _uiState.value.qaMessages,
            )

            loadChapterCompanionData(workId, currentOrdinal, restoreLatestThread = isNewWork)

            val cachedIds = _uiState.value.cachedToolIds
            val autoCachedTool = if (initialToolId == null && pickedTool.raw != "ask") {
                pickedTool.takeIf { it in cachedIds }
                    ?: tools.firstOrNull { it.toolId.raw != "ask" && it.toolId in cachedIds }?.toolId
            } else {
                null
            }
            val autoCachedSlot = displayedKey(_uiState.value)?.let { tasks.slot(it) }
            when {
                initialToolId != null && initialToolId.raw != "ask" -> {
                    runToolInternal(pickedTool, forceRefresh = false)
                }
                // 已缓存维度：打开抽屉即从 Room 秒开，零 LLM 请求。
                autoCachedTool != null && autoCachedSlot == null -> {
                    if (autoCachedTool != _uiState.value.activeToolId) {
                        _uiState.value = _uiState.value.copy(activeToolId = autoCachedTool)
                    }
                    runToolInternal(autoCachedTool, forceRefresh = false)
                }
                else -> publish()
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
            )
        }
        viewModelScope.launch {
            loadChapterCompanionData(workId, ordinal, restoreLatestThread = true)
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
            val scopeChoice = _uiState.value.scopeChoice
            val tools = buildToolStrip(profile, scopeChoice)
            val firstTool = tools.firstOrNull { it.toolId.raw != "chapter_map" }?.toolId
                ?: tools.firstOrNull()?.toolId
                ?: ToolId("chapter_map")
            _uiState.value = _uiState.value.copy(
                activeProfile = profile,
                literatureSubKind = cleanSub,
                tools = tools,
                activeToolId = firstTool,
                showPerspectivePicker = false,
            )
            publish()
        }
    }

    fun selectTool(toolId: ToolId, forceRefresh: Boolean = false) {
        _uiState.value = _uiState.value.copy(activeToolId = toolId)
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
        } else {
            state.activeArtifact?.let { CompanionArtifactFormatter.formatArtifactContextSummary(it) }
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
                _uiState.value = _uiState.value.copy(toastMessage = "未在当前章节定位到 [${blockId.value}]")
                return@launch
            }

            setFullscreenVizOpen(false)
            _uiState.value = _uiState.value.copy(
                detent = CompanionDetent.PEEK,
                toastMessage = "已定位至原文 [${blockId.value}]",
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
        val next = when (slot) {
            null -> baseWithStatuses.copy(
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
            is CompanionToolSlot.Running -> baseWithStatuses.copy(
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
            is CompanionToolSlot.Paused -> baseWithStatuses.copy(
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
                baseWithStatuses.copy(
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
            is CompanionToolSlot.Failed -> baseWithStatuses.copy(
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
        profile.extensions.forEach { ext ->
            addTool(ext.action, ext.label)
        }
        return list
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
