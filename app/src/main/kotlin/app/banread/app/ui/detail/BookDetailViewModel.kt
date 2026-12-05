package app.banread.app.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.app.ui.bookshelf.computeWorkReadingProgress
import app.banread.app.ui.common.userFacingErrorText
import app.banread.app.ui.reader.formatAnnotationsAsMarkdown
import app.banread.model.AnnotationTokens
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterOutlineItem
import app.banread.model.CompanionArchiveItem
import app.banread.model.CompanionEngine
import app.banread.model.LibraryVault
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReaderEngine
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.TextQuote
import app.banread.model.ToolId
import app.banread.model.WorkId
import app.banread.model.WorkOutline
import app.banread.model.WorkSummary
import app.banread.model.registry.ProfileRegistry
import app.banread.model.registry.ReadProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class BookDetailTab {
    TOC,
    ANNOTATIONS,
    ARCHIVE,
}

enum class AnnotationFilter(val label: String) {
    ALL("全部"),
    BOOKMARK("书签"),
    WITH_NOTE("含笔记"),
    YELLOW("鹅黄"),
    GREEN("竹青"),
    BLUE("群青"),
    PINK("胭脂"),
    PURPLE("丁香"),
}

data class PendingArchiveJump(
    val ordinal: ChapterOrdinal,
    val toolId: ToolId?,
    val isDesktopNote: Boolean,
    val scopeKey: String,
)

data class BookDetailUiState(
    val isLoading: Boolean = true,
    val summary: WorkSummary? = null,
    val outline: WorkOutline? = null,
    val activeProfile: ReadProfile? = null,
    val allProfiles: List<ReadProfile> = emptyList(),
    val literatureSubKindHints: Map<String, String> = emptyMap(),
    val currentOrdinal: ChapterOrdinal? = null,
    val currentPageIndex: Int? = null,
    val pendingCompanionOpen: PendingArchiveJump? = null,
    val frontBackExpanded: Boolean = false,
    val showPerspectivePicker: Boolean = false,
    val errorMessage: String? = null,
    val pendingNavigationMode: ReadingSurfaceMode? = null,
    val progressPercent: Int = 0,
    val totalMinutes: Int = 0,
    val remainingMinutes: Int = 0,
    val totalBodyChapters: Int = 0,
    val totalPdfPages: Int = 0,
    val notes: List<NoteLogEntry> = emptyList(),
    val archiveItems: List<CompanionArchiveItem> = emptyList(),
    val selectedTab: BookDetailTab = BookDetailTab.TOC,
    val annotationFilter: AnnotationFilter = AnnotationFilter.ALL,
    val editingNote: NoteLogEntry? = null,
    val isCompanionBusy: Boolean = false,
    val isSavingMetadata: Boolean = false,
    val showEditMetadata: Boolean = false,
    val snackbarMessage: String? = null,
    val exportedMarkdown: String? = null,
    val bookDeleted: Boolean = false,
) {
    val filteredNotes: List<NoteLogEntry>
        get() = when (annotationFilter) {
            AnnotationFilter.ALL -> notes
            AnnotationFilter.BOOKMARK -> notes.filter { AnnotationTokens.isBookmark(it.colorToken) }
            AnnotationFilter.WITH_NOTE -> notes.filter { it.comment.isNotBlank() }
            else -> notes.filter {
                !AnnotationTokens.isBookmark(it.colorToken) &&
                    AnnotationTokens.parseColorKey(it.colorToken) == annotationFilter.name
            }
        }
}

class BookDetailViewModel(
    private val workId: WorkId,
    private val libraryVault: LibraryVault,
    private val readerEngine: ReaderEngine,
    private val profileRegistry: ProfileRegistry,
    private val pdfReaderEngine: ReaderEngine? = null,
    private val companionEngine: CompanionEngine? = null,
    private val onPurgeWorkState: suspend (WorkId) -> Unit = {},
    private val pdfPageCountResolver: suspend (WorkId) -> Int = { 0 },
) : ViewModel() {

    private val deduplicatedProfiles = profileRegistry.profiles.distinctBy { it.readType }
    private var refreshJob: Job? = null
    private var navigationJob: Job? = null

    private val _uiState = MutableStateFlow(
        BookDetailUiState(
            allProfiles = deduplicatedProfiles,
            literatureSubKindHints = profileRegistry.literatureSubKindHints,
        ),
    )
    val uiState: StateFlow<BookDetailUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        val silent = _uiState.value.outline != null
        refreshJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = !silent,
                errorMessage = if (silent) _uiState.value.errorMessage else null,
            )
            try {
                val summary = libraryVault.getWorkSummary(workId)
                val outline = libraryVault.getWorkOutline(workId)
                if (summary == null && outline == null) {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        errorMessage = "找不到这本书，可能已被移出书架",
                    )
                    return@launch
                }
                val mode = resolveReaderMode(summary)
                val progressEngine = activeEngineFor(mode)
                val snapshot = try {
                    progressEngine.snapshotProgress(workId)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
                val totalChapters = outline.bodyChapters.size
                val pageCount = if (mode == ReadingSurfaceMode.PDF_FIXED) {
                    try {
                        pdfPageCountResolver(workId)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        0
                    }
                } else {
                    0
                }
                val progress = computeWorkReadingProgress(snapshot, totalChapters, pageCount)
                val totalMinutes = outline.bodyChapters.sumOf { it.estimatedMinutes }.coerceAtLeast(1)
                val remaining = ((100 - progress.percent) / 100.0 * totalMinutes).roundToInt()
                val notes = try {
                    progressEngine.listNoteLogEntries(workId, includeDeleted = false)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
                val archive = companionEngine?.let { engine ->
                    try {
                        engine.listArchiveItems(workId)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        emptyList()
                    }
                }.orEmpty()
                val currentOrdinal = progressEngine.activeState.value
                    .takeIf { it.workId == workId }
                    ?.currentCursor
                    ?.ordinal
                    ?: snapshot?.cursor?.ordinal
                val profileId = outline.readProfileId ?: summary?.readProfileId
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    summary = summary ?: _uiState.value.summary,
                    outline = outline,
                    activeProfile = profileId?.let { profileRegistry.profileById(it) }
                        ?: profileRegistry.profileById(profileRegistry.defaultReadType),
                    currentOrdinal = currentOrdinal,
                    currentPageIndex = progress.pageIndex,
                    progressPercent = progress.percent,
                    totalMinutes = totalMinutes,
                    remainingMinutes = remaining.coerceAtLeast(0),
                    totalBodyChapters = totalChapters,
                    totalPdfPages = pageCount,
                    notes = notes,
                    archiveItems = archive,
                    errorMessage = null,
                    bookDeleted = false,
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                val current = _uiState.value
                _uiState.value = if (current.outline != null) {
                    current.copy(
                        isLoading = false,
                        snackbarMessage = userFacingErrorText(failure, "无法刷新书籍详情"),
                    )
                } else {
                    current.copy(
                        isLoading = false,
                        errorMessage = userFacingErrorText(failure, "无法加载书籍目录"),
                    )
                }
            }
        }
    }

    fun selectTab(tab: BookDetailTab) {
        _uiState.value = _uiState.value.copy(selectedTab = tab)
        if (tab == BookDetailTab.ARCHIVE) refreshArchive()
        if (tab == BookDetailTab.ANNOTATIONS) refreshAnnotations()
    }

    fun refreshArchive() {
        val engine = companionEngine ?: return
        viewModelScope.launch {
            try {
                val items = engine.listArchiveItems(workId)
                _uiState.value = _uiState.value.copy(archiveItems = items)
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "加载伴读归档失败"),
                )
            }
        }
    }

    private fun refreshAnnotations() {
        viewModelScope.launch {
            try {
                val engine = activeEngineFor(resolveReaderMode(_uiState.value.summary))
                val notes = engine.listNoteLogEntries(workId, includeDeleted = false)
                _uiState.value = _uiState.value.copy(notes = notes)
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "加载批注失败"),
                )
            }
        }
    }

    fun setAnnotationFilter(filter: AnnotationFilter) {
        _uiState.value = _uiState.value.copy(annotationFilter = filter)
    }

    fun toggleFrontBackExpanded() {
        _uiState.value = _uiState.value.copy(frontBackExpanded = !_uiState.value.frontBackExpanded)
    }

    fun openPerspectivePicker() {
        _uiState.value = _uiState.value.copy(showPerspectivePicker = true)
    }

    fun closePerspectivePicker() {
        _uiState.value = _uiState.value.copy(showPerspectivePicker = false)
    }

    fun selectPerspective(profileId: ReadProfileId, literatureSubKind: String?) {
        viewModelScope.launch {
            try {
                val cleanSub = if (profileId.raw == "literature") literatureSubKind?.takeIf { it.isNotBlank() } else null
                libraryVault.overrideProfile(workId, profileId, cleanSub)
                val outline = libraryVault.getWorkOutline(workId)
                val summary = libraryVault.getWorkSummary(workId)
                _uiState.value = _uiState.value.copy(
                    summary = summary ?: _uiState.value.summary,
                    outline = outline,
                    activeProfile = profileRegistry.profileById(profileId),
                    showPerspectivePicker = false,
                    snackbarMessage = "已切换阅读视角",
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    showPerspectivePicker = false,
                    snackbarMessage = userFacingErrorText(failure, "切换阅读视角失败"),
                )
            }
        }
    }

    fun onContinueReadingClicked() {
        val mode = resolveReaderMode(_uiState.value.summary)
        if (navigationJob?.isActive == true) return
        navigationJob = viewModelScope.launch {
            try {
                activeEngineFor(mode).open(workId, mode)
                _uiState.value = _uiState.value.copy(pendingNavigationMode = mode)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                val message = userFacingErrorText(failure, "无法打开阅读界面")
                _uiState.value = if (_uiState.value.outline != null) {
                    _uiState.value.copy(snackbarMessage = message)
                } else {
                    _uiState.value.copy(errorMessage = message)
                }
            }
        }
    }

    fun onChapterClicked(item: ChapterOutlineItem) {
        jumpToOrdinal(item.ordinal)
    }

    fun jumpToOrdinal(ordinal: ChapterOrdinal) {
        val mode = resolveReaderMode(_uiState.value.summary)
        if (navigationJob?.isActive == true) return
        navigationJob = viewModelScope.launch {
            try {
                val engine = activeEngineFor(mode)
                engine.open(workId, mode)
                engine.goTo(resolveAnchorFor(mode, ordinal))
                engine.flushPendingProgress()
                _uiState.value = _uiState.value.copy(
                    currentOrdinal = ordinal,
                    pendingNavigationMode = mode,
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                val message = userFacingErrorText(failure, "无法打开阅读界面")
                _uiState.value = if (_uiState.value.outline != null) {
                    _uiState.value.copy(snackbarMessage = message)
                } else {
                    _uiState.value.copy(errorMessage = message)
                }
            }
        }
    }

    fun jumpToAnnotation(entry: NoteLogEntry) {
        val mode = resolveReaderMode(_uiState.value.summary)
        if (navigationJob?.isActive == true) return
        navigationJob = viewModelScope.launch {
            try {
                val engine = activeEngineFor(mode)
                engine.open(workId, mode)
                engine.goTo(entry.anchor, highlightPulseMs = 2_000L)
                engine.flushPendingProgress()
                _uiState.value = _uiState.value.copy(pendingNavigationMode = mode)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(snackbarMessage = userFacingErrorText(failure, "定位批注失败"))
            }
        }
    }

    fun jumpToArchiveItem(item: CompanionArchiveItem) {
        val ordinal = item.ordinal ?: return
        val mode = resolveReaderMode(_uiState.value.summary)
        if (mode != ReadingSurfaceMode.REFLOWABLE) return
        if (navigationJob?.isActive == true) return
        navigationJob = viewModelScope.launch {
            try {
                val engine = readerEngine
                engine.open(workId, mode)
                engine.goTo(resolveAnchorFor(mode, ordinal), highlightPulseMs = 0L)
                engine.flushPendingProgress()
                _uiState.value = _uiState.value.copy(
                    currentOrdinal = ordinal,
                    pendingCompanionOpen = PendingArchiveJump(
                        ordinal = ordinal,
                        toolId = item.toolId,
                        isDesktopNote = item.isDesktopNote,
                        scopeKey = item.scopeKey,
                    ),
                    selectedTab = BookDetailTab.ARCHIVE,
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "直达伴读归档失败"),
                )
            }
        }
    }

    fun consumePendingCompanionOpen() {
        _uiState.value = _uiState.value.copy(pendingCompanionOpen = null)
    }

    fun cycleHighlightColor(entry: NoteLogEntry) {
        if (AnnotationTokens.isBookmark(entry.colorToken)) return
        viewModelScope.launch {
            try {
                val engine = activeEngineFor(resolveReaderMode(_uiState.value.summary))
                val keys = listOf("YELLOW", "GREEN", "BLUE", "PINK", "PURPLE")
                val style = AnnotationTokens.parseStyle(entry.colorToken)
                val current = keys.indexOf(AnnotationTokens.parseColorKey(entry.colorToken))
                val next = keys[(current + 1).coerceAtLeast(0) % keys.size]
                val token = AnnotationTokens.encode(style, next)
                val updated = engine.updateAnnotation(workId, entry.noteId, token, entry.comment)
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = if (updated) "已换为${colorLabel(next)}高亮" else "换色失败",
                    notes = if (updated) {
                        _uiState.value.notes.map {
                            if (it.noteId == entry.noteId) it.copy(colorToken = token) else it
                        }
                    } else {
                        _uiState.value.notes
                    },
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "换色失败"),
                )
            }
        }
    }

    fun openNoteEditor(entry: NoteLogEntry) {
        _uiState.value = _uiState.value.copy(editingNote = entry)
    }

    fun dismissNoteEditor() {
        _uiState.value = _uiState.value.copy(editingNote = null)
    }

    fun saveNote(comment: String) {
        val entry = _uiState.value.editingNote ?: return
        viewModelScope.launch {
            try {
                val engine = activeEngineFor(resolveReaderMode(_uiState.value.summary))
                val updated = engine.updateAnnotation(workId, entry.noteId, entry.colorToken, comment)
                _uiState.value = _uiState.value.copy(
                    editingNote = null,
                    snackbarMessage = if (updated) "笔记已保存" else "保存笔记失败",
                    notes = if (updated) {
                        _uiState.value.notes.map {
                            if (it.noteId == entry.noteId) it.copy(comment = comment) else it
                        }
                    } else {
                        _uiState.value.notes
                    },
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    editingNote = null,
                    snackbarMessage = userFacingErrorText(failure, "保存笔记失败"),
                )
            }
        }
    }

    fun deleteAnnotation(entry: NoteLogEntry) {
        viewModelScope.launch {
            try {
                val engine = activeEngineFor(resolveReaderMode(_uiState.value.summary))
                engine.deleteAnnotation(workId, entry.noteId)
                _uiState.value = _uiState.value.copy(
                    notes = _uiState.value.notes.filterNot { it.noteId == entry.noteId },
                    snackbarMessage = "已删除批注",
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "删除批注失败"),
                )
            }
        }
    }

    fun exportAnnotations() {
        val state = _uiState.value
        val outline = state.outline ?: return
        val titles = buildMap {
            (outline.bodyChapters + outline.notesChapters + outline.frontBackChapters).forEach {
                put(it.ordinal, it.title)
            }
        }
        _uiState.value = state.copy(
            exportedMarkdown = formatAnnotationsAsMarkdown(
                state.summary?.title ?: outline.title,
                state.filteredNotes,
                titles,
            ),
        )
    }

    fun consumeExportedMarkdown() {
        _uiState.value = _uiState.value.copy(exportedMarkdown = null)
    }

    fun toggleArchivePin(item: CompanionArchiveItem) {
        val engine = companionEngine ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isCompanionBusy = true)
            try {
                val updated = engine.setArtifactPinnedByKey(
                    workId = workId,
                    scopeKey = item.scopeKey,
                    toolId = item.toolId,
                    pinned = !item.isPinned,
                )
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = when {
                        !updated -> "更新置顶状态失败"
                        item.isPinned -> "已取消置顶"
                        else -> "已置顶，清理缓存时会保留"
                    },
                    archiveItems = if (updated) {
                        _uiState.value.archiveItems
                            .map {
                                if (it.scopeKey == item.scopeKey && it.toolId == item.toolId) {
                                    it.copy(isPinned = !item.isPinned)
                                } else {
                                    it
                                }
                            }
                            .sortedWith(
                                compareByDescending<CompanionArchiveItem> { it.isPinned }
                                    .thenByDescending { it.updatedAtMs },
                            )
                    } else {
                        _uiState.value.archiveItems
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "更新置顶状态失败"),
                )
            } finally {
                _uiState.value = _uiState.value.copy(isCompanionBusy = false)
            }
        }
    }

    fun deleteArchiveItem(item: CompanionArchiveItem) {
        val engine = companionEngine ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isCompanionBusy = true)
            try {
                val deleted = engine.deleteCachedArtifact(workId, item.scopeKey, item.toolId)
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = if (deleted) "已删除该伴读记录" else "删除失败",
                    archiveItems = if (deleted) {
                        _uiState.value.archiveItems.filterNot {
                            it.scopeKey == item.scopeKey && it.toolId == item.toolId
                        }
                    } else {
                        _uiState.value.archiveItems
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "删除伴读记录失败"),
                )
            } finally {
                _uiState.value = _uiState.value.copy(isCompanionBusy = false)
            }
        }
    }

    fun clearUnpinnedCompanionCache() {
        val engine = companionEngine ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isCompanionBusy = true)
            try {
                val removed = engine.clearUnpinnedWorkCache(workId)
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = if (removed > 0) "已清理 $removed 条未置顶伴读缓存" else "没有可清理的未置顶缓存",
                )
                refresh()
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "清理伴读缓存失败"),
                )
            } finally {
                _uiState.value = _uiState.value.copy(isCompanionBusy = false)
            }
        }
    }

    fun openEditMetadata() {
        _uiState.value = _uiState.value.copy(showEditMetadata = true)
    }

    fun dismissEditMetadata() {
        _uiState.value = _uiState.value.copy(showEditMetadata = false)
    }

    fun saveMetadata(
        title: String,
        author: String,
        clothColor: String?,
        coverSourceUri: String?,
        clearCover: Boolean,
    ) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSavingMetadata = true)
            try {
                libraryVault.updateWorkMetadata(workId, title, author, clothColor, coverSourceUri, clearCover).fold(
                    onSuccess = { updated ->
                        _uiState.value = _uiState.value.copy(
                            showEditMetadata = false,
                            summary = updated,
                            snackbarMessage = "已更新《${updated.title}》",
                        )
                        refresh()
                    },
                    onFailure = { failure ->
                        _uiState.value = _uiState.value.copy(
                            snackbarMessage = userFacingErrorText(failure, "保存书籍信息失败"),
                        )
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "保存书籍信息失败"),
                )
            } finally {
                _uiState.value = _uiState.value.copy(isSavingMetadata = false)
            }
        }
    }

    fun deleteBook() {
        viewModelScope.launch {
            try {
                libraryVault.deleteWork(workId).fold(
                    onSuccess = {
                        try {
                            onPurgeWorkState(workId)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                        }
                        _uiState.value = _uiState.value.copy(bookDeleted = true)
                    },
                    onFailure = { failure ->
                        _uiState.value = _uiState.value.copy(
                            snackbarMessage = userFacingErrorText(failure, "移出书架失败"),
                        )
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    snackbarMessage = userFacingErrorText(failure, "移出书架失败"),
                )
            }
        }
    }

    fun consumeBookDeleted() {
        if (_uiState.value.bookDeleted) {
            _uiState.value = _uiState.value.copy(bookDeleted = false)
        }
    }

    fun consumePendingNavigation() {
        _uiState.value = _uiState.value.copy(pendingNavigationMode = null)
    }

    fun consumeSnackbar() {
        _uiState.value = _uiState.value.copy(snackbarMessage = null)
    }

    private fun activeEngineFor(mode: ReadingSurfaceMode): ReaderEngine =
        if (mode == ReadingSurfaceMode.PDF_FIXED) (pdfReaderEngine ?: readerEngine) else readerEngine

    private suspend fun resolveAnchorFor(mode: ReadingSurfaceMode, ordinal: ChapterOrdinal): ReadingAnchor =
        try {
            libraryVault.resolveAnchor(workId, ordinal, BlockId("B01"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            if (mode == ReadingSurfaceMode.PDF_FIXED) {
                ReadingAnchor.PdfPage(
                    ordinal = ordinal,
                    pageIndex = (ordinal.value - 1).coerceAtLeast(0),
                    normalizedBoxes = emptyList(),
                )
            } else {
                ReadingAnchor.ReflowCfi(
                    ordinal = ordinal,
                    href = "OEBPS/ch_${ordinal.twoDigit()}.xhtml",
                    progression = 0f,
                    totalProgression = 0f,
                    cfi = "",
                    textQuote = TextQuote("", "", ""),
                    blockId = null,
                )
            }
        }

    private fun resolveReaderMode(summary: WorkSummary?): ReadingSurfaceMode {
        return if (summary != null && ReadingSurfaceMode.REFLOWABLE !in summary.supportedModes &&
            ReadingSurfaceMode.PDF_FIXED in summary.supportedModes
        ) {
            ReadingSurfaceMode.PDF_FIXED
        } else {
            ReadingSurfaceMode.REFLOWABLE
        }
    }

    private fun colorLabel(key: String): String = when (key) {
        "GREEN" -> "竹青"
        "BLUE" -> "群青"
        "PINK" -> "胭脂"
        "PURPLE" -> "丁香"
        else -> "鹅黄"
    }

    companion object {
        fun factory(
            workId: WorkId,
            libraryVault: LibraryVault,
            readerEngine: ReaderEngine,
            profileRegistry: ProfileRegistry,
            pdfReaderEngine: ReaderEngine? = null,
            companionEngine: CompanionEngine? = null,
            onPurgeWorkState: suspend (WorkId) -> Unit = {},
            pdfPageCountResolver: suspend (WorkId) -> Int = { 0 },
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                BookDetailViewModel(
                    workId,
                    libraryVault,
                    readerEngine,
                    profileRegistry,
                    pdfReaderEngine,
                    companionEngine,
                    onPurgeWorkState,
                    pdfPageCountResolver,
                ) as T
        }
    }
}
