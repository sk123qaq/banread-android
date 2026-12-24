package app.banread.app.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.app.data.AppPreferencesPort
import app.banread.app.data.resolveEffectiveReaderTheme
import app.banread.app.reader.ReflowSurfaceController
import app.banread.model.AnnotationTokens
import app.banread.model.BlockId
import app.banread.model.BookSearchHit
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterOutlineItem
import app.banread.model.HighlightStyle
import app.banread.model.NoteLogEntry
import app.banread.model.TextAlignment
import app.banread.model.TextQuote
import app.banread.model.FootnoteDetail
import app.banread.model.LibraryVault
import app.banread.model.ReaderEngine
import app.banread.model.ReaderSessionState
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.RemoteCursorBanner
import app.banread.model.SyncCoordinator
import app.banread.sync.DefaultSyncCoordinator
import app.banread.model.TypographyProfile
import app.banread.model.WorkId
import app.banread.model.WorkOutline
import app.banread.reader.AnnotationClickEvent
import app.banread.reader.FontManager
import app.banread.reader.PaginationMode
import app.banread.reader.ReaderTapZone
import app.banread.reader.RegisteredFont
import app.banread.reader.TextSelectionEvent
import app.banread.app.ui.common.userFacingErrorText
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ReaderLoadState {
    LOADING,
    READY,
    ERROR,
}

enum class ReaderTocTab {
    TOC,
    ANNOTATIONS,
    BOOKMARKS,
}

data class ReflowReaderUiState(
    val workId: WorkId,
    val bookTitle: String = "",
    val currentChapterTitle: String = "",
    val sessionState: ReaderSessionState = ReaderSessionState(),
    val hudVisible: Boolean = false,
    val activeSheet: ReaderSheet = ReaderSheet.NONE,
    val theme: ReaderTheme = ReaderTheme.SEPIA_WARM,
    val typography: TypographyProfile = TypographyProfile(
        fontFamily = "Noto Serif CJK SC",
        fontSizeSp = 17f,
        lineHeightMultiplier = 1.84f,
        paragraphSpacingDp = 12f,
        horizontalMarginDp = 20f,
        squeezeChinesePunctuation = true,
    ),
    val paginationMode: PaginationMode = PaginationMode.SLIDE,
    val volumeKeyPageTurn: Boolean = true,
    val registeredFonts: List<RegisteredFont> = emptyList(),
    val activeSelection: TextSelectionEvent? = null,
    val activeHighlightBlockId: BlockId? = null,
    val showNoteComposerForSelection: Boolean = false,
    val activeFootnote: FootnoteDetail? = null,
    val preFootnoteReturnAnchor: ReadingAnchor? = null,
    val preFootnoteReturnLabel: String? = null,
    val showReturnToCompanionPill: Boolean = false,
    val remoteCursorBanner: RemoteCursorBanner? = null,
    val statusBanner: String? = null,
    val loadState: ReaderLoadState = ReaderLoadState.LOADING,
    val loadErrorMessage: String = "",
    val outline: WorkOutline? = null,
    val annotations: List<NoteLogEntry> = emptyList(),
    val bookmarks: List<NoteLogEntry> = emptyList(),
    val isCurrentLocationBookmarked: Boolean = false,
    val progressPercent: Int = 0,
    val chapterRemainingMinutes: Int = 0,
    val hasPreviousChapter: Boolean = false,
    val hasNextChapter: Boolean = false,
    val selectedHighlightStyle: HighlightStyle = HighlightStyle.BACKGROUND,
    val editingAnnotation: NoteLogEntry? = null,
    val showNoteEditorForAnnotation: Boolean = false,
    val tocTab: ReaderTocTab = ReaderTocTab.TOC,
    val searchQuery: String = "",
    val searchResults: List<BookSearchHit> = emptyList(),
    val isSearching: Boolean = false,
    val keepScreenOn: Boolean = false,
    val followSystemDark: Boolean = false,
)

class ReflowReaderViewModel(
    private val workId: WorkId,
    private val libraryVault: LibraryVault,
    private val readerEngine: ReaderEngine,
    private val surfaceController: ReflowSurfaceController,
    private val fontManager: FontManager?,
    private val appPreferences: AppPreferencesPort,
    private val syncCoordinator: SyncCoordinator? = null,
    private val typoThrottleMs: Long = DEFAULT_TYPO_THROTTLE_MS,
    private val onExitSync: ((WorkId) -> Unit)? = null,
) : ViewModel() {

    private var cachedOutline: WorkOutline? = null
    private var activeSessionJob: Job? = null
    private var needsSurfaceRehydrate = false
    private var lastWebViewIdentity: Int? = null
    private var rehydrateJob: Job? = null
    private var lastSyncedAppearance: Triple<ReaderTheme, TypographyProfile, PaginationMode>? = null
    private var typoThrottleJob: Job? = null
    private var pendingThrottledTypography: TypographyProfile? = null
    private var searchJob: Job? = null
    private var systemIsDark: Boolean = false

    private val _uiState = MutableStateFlow(
        ReflowReaderUiState(
            workId = workId,
            theme = appPreferences.state.value.theme,
            typography = appPreferences.state.value.typography,
            paginationMode = appPreferences.state.value.paginationMode,
            volumeKeyPageTurn = appPreferences.state.value.volumeKeyPageTurn,
        ),
    )
    val uiState: StateFlow<ReflowReaderUiState> = _uiState.asStateFlow()

    init {
        observeEngineAndSurface()
        openSession()
    }

    private fun observeEngineAndSurface() {
        var lastObservedCursor: ReadingAnchor? = readerEngine.activeState.value.currentCursor
        viewModelScope.launch {
            readerEngine.activeState.collect { session ->
                val chTitle = resolveChapterTitle(session.currentCursor?.ordinal)
                val cursorChanged = session.currentCursor != lastObservedCursor
                lastObservedCursor = session.currentCursor
                _uiState.value = _uiState.value.copy(
                    sessionState = session,
                    currentChapterTitle = chTitle,
                    activeHighlightBlockId = if (cursorChanged) null else _uiState.value.activeHighlightBlockId,
                    isCurrentLocationBookmarked = findBookmarkAt(session.currentCursor) != null,
                )
                refreshLocationMeta()
            }
        }
        viewModelScope.launch {
            appPreferences.state.collect { prefs ->
                _uiState.value = _uiState.value.copy(
                    theme = resolveEffectiveReaderTheme(prefs.theme, prefs.followSystemDark, systemIsDark),
                    typography = prefs.typography,
                    paginationMode = prefs.paginationMode,
                    volumeKeyPageTurn = prefs.volumeKeyPageTurn,
                    keepScreenOn = prefs.keepScreenOn,
                    followSystemDark = prefs.followSystemDark,
                )
            }
        }
        viewModelScope.launch {
            surfaceController.tapZoneEvents.collect { zone -> onSurfaceTapZone(zone) }
        }
        viewModelScope.launch {
            surfaceController.annotationClickEvents.collect { event -> onAnnotationClicked(event) }
        }
        viewModelScope.launch {
            surfaceController.footnoteEvents.collect { event ->
                val detail = libraryVault.resolveFootnote(workId, event.ordinal, event.markerOrHref)
                if (detail != null) {
                    _uiState.value = _uiState.value.copy(
                        activeFootnote = detail,
                        hudVisible = false,
                        activeSheet = ReaderSheet.NONE,
                        activeSelection = null,
                    )
                }
            }
        }
        viewModelScope.launch {
            surfaceController.selectionEvents.collect { sel ->
                _uiState.value = _uiState.value.copy(
                    activeSelection = sel,
                    hudVisible = false,
                    activeSheet = ReaderSheet.NONE,
                )
            }
        }
    }

    private fun openSession() {
        activeSessionJob = viewModelScope.launch {
            val active = readerEngine.activeState.value
            val needsOpen = active.workId != workId || active.mode != ReadingSurfaceMode.REFLOWABLE
            openOrSyncSession(callOpen = needsOpen)
        }
    }

    fun reopenSurface() {
        activeSessionJob?.cancel()
        val job = viewModelScope.launch {
            openOrSyncSession(callOpen = true)
        }
        activeSessionJob = job
        rehydrateJob = job
    }

    fun rehydrateSurface() {
        reopenSurface()
    }

    fun onSurfaceAttached() {
        maybeRehydrateSurface()
    }

    fun onSurfaceDetached() {
        needsSurfaceRehydrate = true
    }

    fun onWebViewAttached(identity: Int) {
        val previous = lastWebViewIdentity
        lastWebViewIdentity = identity
        if (previous == null || previous == identity) return
        needsSurfaceRehydrate = true
        maybeRehydrateSurface()
    }

    // A recreated surface and a replaced WebView usually both report for the same rotation; the flag
    // makes them collapse into one open, and the first attach of a fresh screen leaves it untouched.
    private fun maybeRehydrateSurface() {
        if (!needsSurfaceRehydrate) return
        if (rehydrateJob?.isActive == true) return
        needsSurfaceRehydrate = false
        reopenSurface()
    }

    fun syncPreferencesAndOutline() {
        viewModelScope.launch {
            activeSessionJob?.join()
            val prefs = appPreferences.state.value
            val effectiveTheme = resolveEffectiveReaderTheme(prefs.theme, prefs.followSystemDark, systemIsDark)
            val appearance = Triple(effectiveTheme, prefs.typography, prefs.paginationMode)
            if (cachedOutline != null && lastSyncedAppearance == appearance) {
                refreshAnnotations()
                return@launch
            }
            val outline = runCatchingCancellable { libraryVault.getWorkOutline(workId) }
                .logFailure("ReflowReaderViewModel", "getWorkOutline on appearance refresh workId=${workId.raw}")
                .getOrNull()
            if (outline != null) {
                cachedOutline = outline
            }
            val fonts = runCatchingCancellable { fontManager?.listFonts().orEmpty() }
                .logFailure("ReflowReaderViewModel", "listFonts on appearance refresh")
                .getOrDefault(emptyList())
            readerEngine.applyAppearance(effectiveTheme, prefs.typography, prefs.paginationMode)
            lastSyncedAppearance = appearance
            refreshAnnotations()
            val chTitle = resolveChapterTitle(readerEngine.activeState.value.currentCursor?.ordinal)
            _uiState.value = _uiState.value.copy(
                bookTitle = (outline ?: cachedOutline)?.title.orEmpty(),
                currentChapterTitle = chTitle,
                registeredFonts = fonts,
                theme = effectiveTheme,
                followSystemDark = prefs.followSystemDark,
            )
        }
    }

    private suspend fun openOrSyncSession(callOpen: Boolean) {
        val outline = runCatchingCancellable { libraryVault.getWorkOutline(workId) }
            .logFailure("ReflowReaderViewModel", "getWorkOutline on openOrSyncSession workId=${workId.raw}")
            .getOrNull()
        cachedOutline = outline
        val fonts = runCatchingCancellable { fontManager?.listFonts().orEmpty() }
            .logFailure("ReflowReaderViewModel", "listFonts on openOrSyncSession")
            .getOrDefault(emptyList())
        val prefs = appPreferences.state.value
        val effectiveTheme = resolveEffectiveReaderTheme(prefs.theme, prefs.followSystemDark, systemIsDark)

        if (callOpen) {
            _uiState.value = _uiState.value.copy(
                loadState = ReaderLoadState.LOADING,
                loadErrorMessage = "",
                bookTitle = outline?.title.orEmpty(),
            )
            try {
                readerEngine.open(workId, ReadingSurfaceMode.REFLOWABLE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    loadState = ReaderLoadState.ERROR,
                    loadErrorMessage = e.message ?: "无法打开阅读界面",
                    bookTitle = outline?.title.orEmpty(),
                    statusBanner = userFacingErrorText(e, "无法打开阅读界面"),
                )
                return
            }
        }
        readerEngine.applyAppearance(effectiveTheme, prefs.typography, prefs.paginationMode)
        lastSyncedAppearance = Triple(effectiveTheme, prefs.typography, prefs.paginationMode)

        val chTitle = resolveChapterTitle(readerEngine.activeState.value.currentCursor?.ordinal)
        _uiState.value = _uiState.value.copy(
            loadState = ReaderLoadState.READY,
            loadErrorMessage = "",
            bookTitle = outline?.title.orEmpty(),
            currentChapterTitle = chTitle,
            registeredFonts = fonts,
            outline = outline ?: cachedOutline,
        )
        refreshAnnotations()
        refreshLocationMeta()
        reconcileRemoteProgress()
    }

    fun retryOpen() {
        activeSessionJob?.cancel()
        _uiState.value = _uiState.value.copy(loadState = ReaderLoadState.LOADING, loadErrorMessage = "")
        activeSessionJob = viewModelScope.launch {
            openOrSyncSession(callOpen = true)
        }
    }

    private suspend fun refreshAnnotations() {
        val entries = runCatchingCancellable { readerEngine.listNoteLogEntries(workId, includeDeleted = false) }
            .logFailure("ReflowReaderViewModel", "listNoteLogEntries workId=${workId.raw}")
            .getOrDefault(emptyList())
        val bookmarks = entries.filter { AnnotationTokens.isBookmark(it.colorToken) }
        val highlights = entries.filterNot { AnnotationTokens.isBookmark(it.colorToken) }
        val cursor = readerEngine.activeState.value.currentCursor
        _uiState.value = _uiState.value.copy(
            annotations = highlights,
            bookmarks = bookmarks,
            isCurrentLocationBookmarked = bookmarks.any { cursor != null && sameLocation(cursor, it.anchor) },
        )
    }

    private fun refreshLocationMeta() {
        val outline = cachedOutline
        val cursor = readerEngine.activeState.value.currentCursor
        val ordered = orderedChapters(outline)
        val index = ordered.indexOfFirst { it.ordinal == cursor?.ordinal }
        val current = ordered.getOrNull(index)
        val progression = anchorProgression(cursor)
        val total = when (cursor) {
            is ReadingAnchor.ReflowCfi -> cursor.totalProgression.takeIf { it > 0f }
            null -> null
            else -> null
        } ?: if (ordered.isEmpty() || index < 0) {
            0f
        } else {
            (index + progression) / ordered.size.toFloat()
        }
        val remaining = current?.let {
            kotlin.math.round(it.estimatedMinutes * (1f - progression.coerceIn(0f, 1f))).toInt()
        } ?: 0
        _uiState.value = _uiState.value.copy(
            progressPercent = (total.coerceIn(0f, 1f) * 100f).toInt(),
            chapterRemainingMinutes = remaining,
            hasPreviousChapter = index > 0,
            hasNextChapter = index >= 0 && index < ordered.lastIndex,
        )
    }

    private fun orderedChapters(outline: WorkOutline?): List<ChapterOutlineItem> {
        val work = outline ?: return emptyList()
        return (work.frontBackChapters + work.bodyChapters + work.notesChapters)
            .distinctBy { it.ordinal.value }
            .sortedBy { it.ordinal.value }
    }

    private fun anchorProgression(anchor: ReadingAnchor?): Float = when (anchor) {
        is ReadingAnchor.ReflowCfi -> anchor.progression.coerceIn(0f, 1f)
        is ReadingAnchor.BlockOffset -> if (anchor.charEnd > anchor.charStart) 0.5f else 0f
        is ReadingAnchor.PdfPage -> 0f
        null -> 0f
    }

    private fun sameLocation(a: ReadingAnchor?, b: ReadingAnchor): Boolean {
        if (a == null || a.ordinal != b.ordinal) return false
        return when {
            a is ReadingAnchor.ReflowCfi && b is ReadingAnchor.ReflowCfi ->
                when {
                    a.blockId != null && b.blockId != null -> a.blockId == b.blockId
                    a.cfi.isNotBlank() && b.cfi.isNotBlank() && a.cfi == b.cfi -> true
                    else -> kotlin.math.abs(a.progression - b.progression) <= 0.05f
                }
            a is ReadingAnchor.BlockOffset && b is ReadingAnchor.BlockOffset -> a.blockId == b.blockId
            a is ReadingAnchor.PdfPage && b is ReadingAnchor.PdfPage -> a.pageIndex == b.pageIndex
            else -> false
        }
    }

    private fun findBookmarkAt(anchor: ReadingAnchor?): NoteLogEntry? {
        if (anchor == null) return null
        return _uiState.value.bookmarks.firstOrNull { sameLocation(anchor, it.anchor) }
    }

    fun toggleBookmark() {
        val cursor = readerEngine.activeState.value.currentCursor ?: return
        viewModelScope.launch {
            val existing = findBookmarkAt(cursor)
            if (existing != null) {
                readerEngine.deleteAnnotation(workId, existing.noteId)
                _uiState.value = _uiState.value.copy(statusBanner = "已取消书签")
            } else {
                readerEngine.saveAnnotation(
                    workId,
                    cursor,
                    AnnotationTokens.BOOKMARK,
                    resolveChapterTitle(cursor.ordinal),
                )
                _uiState.value = _uiState.value.copy(statusBanner = "已添加书签")
            }
            refreshAnnotations()
        }
    }

    fun selectHighlightStyle(style: HighlightStyle) {
        _uiState.value = _uiState.value.copy(selectedHighlightStyle = style)
    }

    fun highlightSelectionWithStyle(colorKey: String) {
        val style = _uiState.value.selectedHighlightStyle
        highlightSelection(AnnotationTokens.encode(style, colorKey))
    }

    fun openEditAnnotation(entry: NoteLogEntry) {
        _uiState.value = _uiState.value.copy(
            editingAnnotation = entry,
            showNoteEditorForAnnotation = false,
            activeSelection = null,
            hudVisible = false,
        )
    }

    fun onAnnotationClicked(event: AnnotationClickEvent) {
        val entry = _uiState.value.annotations.firstOrNull { it.noteId == event.noteId } ?: return
        openEditAnnotation(entry)
    }

    fun dismissEditAnnotation() {
        _uiState.value = _uiState.value.copy(editingAnnotation = null, showNoteEditorForAnnotation = false)
    }

    fun updateEditingAnnotationStyle(style: HighlightStyle) {
        val entry = _uiState.value.editingAnnotation ?: return
        val colorKey = AnnotationTokens.parseColorKey(entry.colorToken)
        applyEditingAnnotation(AnnotationTokens.encode(style, colorKey))
    }

    fun updateEditingAnnotationColor(colorKey: String) {
        val entry = _uiState.value.editingAnnotation ?: return
        val style = AnnotationTokens.parseStyle(entry.colorToken)
        applyEditingAnnotation(AnnotationTokens.encode(style, colorKey))
    }

    private fun applyEditingAnnotation(colorToken: String) {
        val entry = _uiState.value.editingAnnotation ?: return
        viewModelScope.launch {
            readerEngine.updateAnnotation(workId, entry.noteId, colorToken, entry.comment)
            refreshAnnotations()
            _uiState.value = _uiState.value.copy(
                editingAnnotation = _uiState.value.annotations.firstOrNull { it.noteId == entry.noteId },
            )
        }
    }

    fun saveEditingAnnotationComment(comment: String) {
        val entry = _uiState.value.editingAnnotation ?: return
        viewModelScope.launch {
            readerEngine.updateAnnotation(workId, entry.noteId, entry.colorToken, comment.trim())
            refreshAnnotations()
            _uiState.value = _uiState.value.copy(
                editingAnnotation = _uiState.value.annotations.firstOrNull { it.noteId == entry.noteId },
                showNoteEditorForAnnotation = false,
                statusBanner = "已保存笔记",
            )
        }
    }

    fun openEditNoteForAnnotation() {
        if (_uiState.value.editingAnnotation == null) return
        _uiState.value = _uiState.value.copy(showNoteEditorForAnnotation = true)
    }

    fun closeEditNoteForAnnotation() {
        _uiState.value = _uiState.value.copy(showNoteEditorForAnnotation = false)
    }

    fun deleteAnnotationById(noteId: String) {
        viewModelScope.launch {
            readerEngine.deleteAnnotation(workId, noteId)
            refreshAnnotations()
            _uiState.value = _uiState.value.copy(
                editingAnnotation = null,
                showNoteEditorForAnnotation = false,
                statusBanner = "已删除批注",
            )
        }
    }

    fun exportAnnotationsMarkdown(): String = formatAnnotationsAsMarkdown(
        bookTitle = _uiState.value.bookTitle.ifBlank { cachedOutline?.title.orEmpty() },
        annotations = _uiState.value.annotations,
        chapterTitles = orderedChapters(cachedOutline).associate { it.ordinal to it.title },
    )

    fun jumpToChapter(ordinal: ChapterOrdinal, hideHud: Boolean = true) {
        viewModelScope.launch {
            readerEngine.goTo(
                ReadingAnchor.ReflowCfi(
                    ordinal = ordinal,
                    href = chapterHref(ordinal),
                    progression = 0f,
                    totalProgression = 0f,
                    cfi = "",
                    textQuote = TextQuote(prefix = "", exact = "", suffix = ""),
                ),
            )
            _uiState.value = _uiState.value.copy(
                activeSheet = ReaderSheet.NONE,
                hudVisible = if (hideHud) false else _uiState.value.hudVisible,
            )
        }
    }

    private fun chapterHref(ordinal: ChapterOrdinal): String =
        "OEBPS/ch_${ordinal.value.toString().padStart(2, '0')}.xhtml"

    fun goToPreviousChapter() {
        val ordered = orderedChapters(cachedOutline)
        val index = ordered.indexOfFirst { it.ordinal == readerEngine.activeState.value.currentCursor?.ordinal }
        ordered.getOrNull(index - 1)?.let { jumpToChapter(it.ordinal, hideHud = false) }
    }

    fun goToNextChapter() {
        val ordered = orderedChapters(cachedOutline)
        val index = ordered.indexOfFirst { it.ordinal == readerEngine.activeState.value.currentCursor?.ordinal }
        ordered.getOrNull(index + 1)?.let { jumpToChapter(it.ordinal, hideHud = false) }
    }

    fun jumpToBookProgress(fraction: Float) {
        val ordered = orderedChapters(cachedOutline)
        if (ordered.isEmpty()) return
        val clamped = fraction.coerceIn(0f, 1f)
        val scaled = clamped * ordered.size
        val index = scaled.toInt().coerceIn(0, ordered.lastIndex)
        val inChapter = (scaled - index).coerceIn(0f, 1f)
        viewModelScope.launch {
            readerEngine.goTo(
                ReadingAnchor.ReflowCfi(
                    ordinal = ordered[index].ordinal,
                    href = chapterHref(ordered[index].ordinal),
                    progression = inChapter,
                    totalProgression = clamped,
                    cfi = "",
                    textQuote = TextQuote(prefix = "", exact = "", suffix = ""),
                ),
            )
        }
    }

    fun jumpToAnnotation(entry: NoteLogEntry) {
        viewModelScope.launch {
            readerEngine.goTo(entry.anchor, highlightPulseMs = 1_600L)
            _uiState.value = _uiState.value.copy(
                activeSheet = ReaderSheet.NONE,
                hudVisible = false,
                editingAnnotation = null,
            )
        }
    }

    fun openSearch() {
        _uiState.value = _uiState.value.copy(hudVisible = true, activeSheet = ReaderSheet.SEARCH)
    }

    fun updateSearchQuery(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
        searchJob?.cancel()
        val clean = query.trim()
        if (clean.isEmpty()) {
            _uiState.value = _uiState.value.copy(searchResults = emptyList(), isSearching = false)
            surfaceController.clearSearch()
            return
        }
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            searchInBook(clean)
        }
    }

    fun searchInBook(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        searchJob?.cancel()
        _uiState.value = _uiState.value.copy(searchQuery = query, isSearching = true)
        searchJob = viewModelScope.launch {
            val results = runCatchingCancellable { readerEngine.searchInBook(workId, clean) }
                .logFailure("ReflowReaderViewModel", "searchInBook workId=${workId.raw}")
                .getOrDefault(emptyList())
            if (_uiState.value.searchQuery.trim() != clean) return@launch
            _uiState.value = _uiState.value.copy(searchResults = results, isSearching = false)
        }
    }

    fun jumpToSearchHit(hit: BookSearchHit) {
        val anchor = when {
            hit.cfi.isNotBlank() -> ReadingAnchor.ReflowCfi(
                ordinal = hit.ordinal,
                href = chapterHref(hit.ordinal),
                progression = 0f,
                totalProgression = 0f,
                cfi = hit.cfi,
                textQuote = TextQuote(prefix = "", exact = "", suffix = ""),
                blockId = hit.blockId,
            )
            hit.blockId != null -> ReadingAnchor.BlockOffset(
                ordinal = hit.ordinal,
                blockId = requireNotNull(hit.blockId),
                charStart = hit.matchStart,
                charEnd = hit.matchEnd,
                snippet = hit.snippet,
            )
            else -> ReadingAnchor.ReflowCfi(
                ordinal = hit.ordinal,
                href = chapterHref(hit.ordinal),
                progression = 0f,
                totalProgression = 0f,
                cfi = "",
                textQuote = TextQuote(prefix = "", exact = "", suffix = ""),
                blockId = null,
            )
        }
        viewModelScope.launch {
            readerEngine.goTo(anchor, highlightPulseMs = 1_600L)
            surfaceController.clearSearch()
            _uiState.value = _uiState.value.copy(
                activeSheet = ReaderSheet.NONE,
                hudVisible = false,
                searchResults = emptyList(),
                searchQuery = "",
                isSearching = false,
            )
        }
    }

    fun setTocTab(tab: ReaderTocTab) {
        _uiState.value = _uiState.value.copy(tocTab = tab)
    }

    fun setTextAlignment(alignment: TextAlignment) {
        updateTypography(_uiState.value.typography.copy(textAlignment = alignment))
    }

    fun setKeepScreenOn(enabled: Boolean) {
        appPreferences.setKeepScreenOn(enabled)
        _uiState.value = _uiState.value.copy(keepScreenOn = enabled)
    }

    fun setFollowSystemDark(enabled: Boolean) {
        appPreferences.setFollowSystemDark(enabled)
        applyEffectiveTheme()
    }

    fun onSystemDarkModeChanged(systemIsDark: Boolean) {
        if (this.systemIsDark == systemIsDark) return
        this.systemIsDark = systemIsDark
        if (_uiState.value.followSystemDark) {
            applyEffectiveTheme()
        }
    }

    private fun applyEffectiveTheme() {
        val prefs = appPreferences.state.value
        val effective = resolveEffectiveReaderTheme(prefs.theme, prefs.followSystemDark, systemIsDark)
        _uiState.value = _uiState.value.copy(theme = effective, followSystemDark = prefs.followSystemDark)
        lastSyncedAppearance = Triple(effective, prefs.typography, prefs.paginationMode)
        viewModelScope.launch { readerEngine.applyTheme(effective) }
    }

    fun onSurfaceTapZone(zone: ReaderTapZone) {
        val state = _uiState.value
        val overlayOpen = state.activeSelection != null ||
            state.editingAnnotation != null ||
            state.activeFootnote != null ||
            state.activeSheet != ReaderSheet.NONE ||
            state.hudVisible
        if (overlayOpen) {
            onTapCenterZone()
            return
        }
        when (zone) {
            ReaderTapZone.PREV -> if (state.paginationMode != PaginationMode.VERTICAL_SCROLL) onPrevPage()
            ReaderTapZone.NEXT -> if (state.paginationMode != PaginationMode.VERTICAL_SCROLL) onNextPage()
            ReaderTapZone.CENTER -> onTapCenterZone()
        }
    }

    fun showStatusBanner(message: String) {
        _uiState.value = _uiState.value.copy(statusBanner = message)
    }

    fun updateSystemFontScale(fontScale: Float) {
        viewModelScope.launch {
            try {
                readerEngine.applySystemFontScale(fontScale)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BanReadLog.w("ReflowReaderViewModel", "applySystemFontScale failed", e)
            }
        }
    }

    fun reconcileRemoteProgress() {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            coord.reconcileWork(workId).onSuccess { outcome ->
                if (outcome.remoteCursorBanner != null) {
                    _uiState.value = _uiState.value.copy(remoteCursorBanner = outcome.remoteCursorBanner)
                }
                if (outcome.mergedNoteCount > 0) {
                    refreshAnnotations()
                }
            }
        }
    }

    fun jumpToRemoteCursor() {
        val banner = _uiState.value.remoteCursorBanner ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(remoteCursorBanner = null)
            readerEngine.goTo(banner.remoteCursor, highlightPulseMs = 1_500L)
        }
    }

    fun dismissRemoteCursorBanner() {
        _uiState.value = _uiState.value.copy(remoteCursorBanner = null)
    }

    private fun resolveChapterTitle(ordinal: ChapterOrdinal?): String {
        val outline = cachedOutline ?: return ""
        val ord = ordinal ?: return outline.bodyChapters.firstOrNull()?.title.orEmpty()
        val all = outline.bodyChapters + outline.notesChapters + outline.frontBackChapters
        return all.firstOrNull { it.ordinal == ord }?.title ?: "第 ${ord.value} 章"
    }

    fun onTapCenterZone() {
        if (_uiState.value.editingAnnotation != null) {
            _uiState.value = _uiState.value.copy(
                editingAnnotation = null,
                showNoteEditorForAnnotation = false,
            )
            return
        }
        if (_uiState.value.activeSelection != null) {
            _uiState.value = _uiState.value.copy(activeSelection = null, showNoteComposerForSelection = false)
            return
        }
        if (_uiState.value.activeFootnote != null) {
            _uiState.value = _uiState.value.copy(activeFootnote = null)
            return
        }
        if (_uiState.value.activeSheet != ReaderSheet.NONE) {
            _uiState.value = _uiState.value.copy(activeSheet = ReaderSheet.NONE)
            return
        }
        val nextHud = !_uiState.value.hudVisible
        _uiState.value = _uiState.value.copy(
            hudVisible = nextHud,
            activeSheet = if (nextHud) _uiState.value.activeSheet else ReaderSheet.NONE,
        )
    }

    fun onPrevPage() {
        setActiveHighlightBlock(null)
        surfaceController.prevPage()
    }

    fun onNextPage() {
        setActiveHighlightBlock(null)
        surfaceController.nextPage()
    }

    fun setActiveHighlightBlock(blockId: BlockId?) {
        if (_uiState.value.activeHighlightBlockId != blockId) {
            _uiState.value = _uiState.value.copy(activeHighlightBlockId = blockId)
        }
    }

    fun setActiveHighlightForAnchor(anchor: ReadingAnchor?) {
        setActiveHighlightBlock(extractBlockId(anchor))
    }

    private fun extractBlockId(anchor: ReadingAnchor?): BlockId? = when (anchor) {
        is ReadingAnchor.ReflowCfi -> anchor.blockId
        is ReadingAnchor.BlockOffset -> anchor.blockId
        is ReadingAnchor.PdfPage, null -> null
    }

    fun openSheet(sheet: ReaderSheet) {
        if (sheet == ReaderSheet.NONE) {
            dismissSheet()
            return
        }
        val next = if (_uiState.value.activeSheet == sheet) ReaderSheet.NONE else sheet
        _uiState.value = _uiState.value.copy(hudVisible = true, activeSheet = next)
    }

    fun dismissSheet() {
        if (_uiState.value.activeSheet == ReaderSheet.SEARCH) {
            searchJob?.cancel()
            searchJob = null
            surfaceController.clearSearch()
            _uiState.value = _uiState.value.copy(
                activeSheet = ReaderSheet.NONE,
                isSearching = false,
            )
            return
        }
        _uiState.value = _uiState.value.copy(activeSheet = ReaderSheet.NONE)
    }

    fun toggleTypographySheet() {
        openSheet(ReaderSheet.TYPOGRAPHY)
    }

    fun toggleThemeSheet() {
        openSheet(ReaderSheet.THEME)
    }

    fun toggleMoreSheet() {
        openSheet(ReaderSheet.MORE)
    }

    fun applyTheme(theme: ReaderTheme) {
        val current = appPreferences.state.value
        if (theme == ReaderTheme.EINK_HIGH_CONTRAST ||
            (current.followSystemDark &&
                resolveEffectiveReaderTheme(theme, true, systemIsDark) != theme)
        ) {
            appPreferences.setFollowSystemDark(false)
        }
        appPreferences.setTheme(theme)
        val cur = appPreferences.state.value
        val effective = resolveEffectiveReaderTheme(theme, cur.followSystemDark, systemIsDark)
        _uiState.value = _uiState.value.copy(theme = effective, followSystemDark = cur.followSystemDark)
        lastSyncedAppearance = Triple(effective, cur.typography, cur.paginationMode)
        viewModelScope.launch {
            readerEngine.applyTheme(effective)
        }
    }

    private fun clampTypography(profile: TypographyProfile): TypographyProfile = profile.copy(
        fontSizeSp = profile.fontSizeSp.coerceIn(12f, 36f),
        lineHeightMultiplier = profile.lineHeightMultiplier.coerceIn(1.2f, 2.4f),
        paragraphSpacingDp = profile.paragraphSpacingDp.coerceIn(0f, 28f),
        horizontalMarginDp = profile.horizontalMarginDp.coerceIn(8f, 40f),
    )

    fun previewTypography(profile: TypographyProfile) {
        val clamped = clampTypography(profile)
        _uiState.value = _uiState.value.copy(typography = clamped)
        pendingThrottledTypography = clamped
        if (typoThrottleJob?.isActive == true) return
        typoThrottleJob = viewModelScope.launch {
            if (typoThrottleMs > 0L) {
                delay(typoThrottleMs)
            }
            val latest = pendingThrottledTypography ?: return@launch
            pendingThrottledTypography = null
            appPreferences.updateTypography(latest)
            val cur = appPreferences.state.value
            val effective = resolveEffectiveReaderTheme(cur.theme, cur.followSystemDark, systemIsDark)
            lastSyncedAppearance = Triple(effective, latest, cur.paginationMode)
            readerEngine.applyTypography(latest)
        }
    }

    fun commitTypography() {
        typoThrottleJob?.cancel()
        typoThrottleJob = null
        val finalProfile = pendingThrottledTypography ?: _uiState.value.typography
        pendingThrottledTypography = null
        val clamped = clampTypography(finalProfile)
        appPreferences.updateTypography(clamped)
        val cur = appPreferences.state.value
        val effective = resolveEffectiveReaderTheme(cur.theme, cur.followSystemDark, systemIsDark)
        lastSyncedAppearance = Triple(effective, clamped, cur.paginationMode)
        viewModelScope.launch {
            readerEngine.applyTypography(clamped)
        }
    }

    fun updateTypography(profile: TypographyProfile) {
        typoThrottleJob?.cancel()
        typoThrottleJob = null
        pendingThrottledTypography = null
        val clamped = clampTypography(profile)
        appPreferences.updateTypography(clamped)
        val cur = appPreferences.state.value
        val effective = resolveEffectiveReaderTheme(cur.theme, cur.followSystemDark, systemIsDark)
        lastSyncedAppearance = Triple(effective, clamped, cur.paginationMode)
        viewModelScope.launch {
            readerEngine.applyTypography(clamped)
        }
    }

    fun setPaginationMode(mode: PaginationMode) {
        appPreferences.setPaginationMode(mode)
        val cur = appPreferences.state.value
        val effective = resolveEffectiveReaderTheme(cur.theme, cur.followSystemDark, systemIsDark)
        lastSyncedAppearance = Triple(effective, cur.typography, mode)
        surfaceController.setPaginationMode(mode)
        viewModelScope.launch {
            readerEngine.applyAppearance(effective, cur.typography, mode)
        }
    }

    fun setVolumeKeyPageTurn(enabled: Boolean) {
        appPreferences.setVolumeKeyPageTurn(enabled)
    }

    fun importCustomFont(sourceUri: String) {
        val fm = fontManager ?: return
        viewModelScope.launch {
            fm.importFont(sourceUri).fold(
                onSuccess = { registered ->
                    val updatedList = fm.listFonts()
                    readerEngine.invalidateFontCache()
                    _uiState.value = _uiState.value.copy(
                        registeredFonts = updatedList,
                        statusBanner = "已导入字体：${registered.displayName}",
                    )
                    updateTypography(_uiState.value.typography.copy(fontFamily = registered.cssFontFamily))
                },
                onFailure = { err ->
                    _uiState.value = _uiState.value.copy(
                        statusBanner = "字体导入失败：${userFacingErrorText(err, "无效字体文件")}",
                    )
                },
            )
        }
    }

    fun highlightSelection(colorToken: String) {
        val sel = _uiState.value.activeSelection ?: return
        viewModelScope.launch {
            readerEngine.saveAnnotation(workId, sel.anchor, colorToken, "")
            refreshAnnotations()
            _uiState.value = _uiState.value.copy(
                activeSelection = null,
                showNoteComposerForSelection = false,
                statusBanner = "已添加高亮批注",
            )
        }
    }

    fun openNoteComposer() {
        if (_uiState.value.activeSelection != null) {
            _uiState.value = _uiState.value.copy(showNoteComposerForSelection = true)
        }
    }

    fun dismissNoteComposer() {
        _uiState.value = _uiState.value.copy(showNoteComposerForSelection = false)
    }

    fun saveSelectionNote(comment: String) {
        val sel = _uiState.value.activeSelection ?: return
        val colorToken = AnnotationTokens.encode(_uiState.value.selectedHighlightStyle, "YELLOW")
        viewModelScope.launch {
            readerEngine.saveAnnotation(workId, sel.anchor, colorToken, comment.trim())
            refreshAnnotations()
            _uiState.value = _uiState.value.copy(
                activeSelection = null,
                showNoteComposerForSelection = false,
                statusBanner = "已保存阅读笔记",
            )
        }
    }

    fun clearSelection() {
        _uiState.value = _uiState.value.copy(
            activeSelection = null,
            showNoteComposerForSelection = false,
        )
    }

    fun dismissFootnotePopover() {
        _uiState.value = _uiState.value.copy(activeFootnote = null)
    }

    fun jumpToFullFootnoteNote() {
        val detail = _uiState.value.activeFootnote ?: return
        val returnAnchor = _uiState.value.sessionState.currentCursor
        viewModelScope.launch {
            val targetAnchor = libraryVault.resolveAnchor(
                workId,
                detail.link.targetChapterOrdinal,
                detail.link.targetBlockId,
            )
            readerEngine.goTo(targetAnchor, highlightPulseMs = 1_500L)
            _uiState.value = _uiState.value.copy(
                activeFootnote = null,
                preFootnoteReturnAnchor = returnAnchor,
                preFootnoteReturnLabel = detail.link.marker,
            )
        }
    }

    fun returnToPreFootnoteLocation() {
        val anchor = _uiState.value.preFootnoteReturnAnchor ?: return
        viewModelScope.launch {
            readerEngine.goTo(anchor, highlightPulseMs = 800L)
            _uiState.value = _uiState.value.copy(
                preFootnoteReturnAnchor = null,
                preFootnoteReturnLabel = null,
            )
        }
    }

    fun markJumpedFromCompanion() {
        _uiState.value = _uiState.value.copy(showReturnToCompanionPill = true)
    }

    fun clearReturnToCompanionPill() {
        _uiState.value = _uiState.value.copy(showReturnToCompanionPill = false)
    }

    fun clearStatusBanner() {
        _uiState.value = _uiState.value.copy(statusBanner = null)
    }

    fun onExitReader() {
        if (viewModelScope.isActive) {
            viewModelScope.launch {
                withContext(NonCancellable) {
                    val seqBefore = (syncCoordinator as? DefaultSyncCoordinator)?.scheduledWorkSyncCount(workId)
                    runCatchingCancellable { readerEngine.flushPendingProgress() }
                        .logFailure("ReflowReaderViewModel", "flushPendingProgress on exit workId=${workId.raw}")
                    val alreadyScheduledByFlush = seqBefore != null &&
                        (syncCoordinator as? DefaultSyncCoordinator)?.scheduledWorkSyncCount(workId) != seqBefore
                    dispatchExitSync(alreadyScheduledByFlush)
                }
            }
        } else {
            dispatchExitSync(alreadyScheduledByFlush = false)
        }
    }

    private fun dispatchExitSync(alreadyScheduledByFlush: Boolean) {
        if (alreadyScheduledByFlush) return
        if (onExitSync != null) {
            onExitSync.invoke(workId)
        } else {
            syncCoordinator?.scheduleWorkSync(workId)
        }
    }

    companion object {
        const val DEFAULT_TYPO_THROTTLE_MS = 60L
        const val SEARCH_DEBOUNCE_MS = 250L

        fun factory(
            workId: WorkId,
            libraryVault: LibraryVault,
            readerEngine: ReaderEngine,
            surfaceController: ReflowSurfaceController,
            fontManager: FontManager?,
            appPreferences: AppPreferencesPort,
            syncCoordinator: SyncCoordinator? = null,
            onExitSync: ((WorkId) -> Unit)? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ReflowReaderViewModel(
                    workId = workId,
                    libraryVault = libraryVault,
                    readerEngine = readerEngine,
                    surfaceController = surfaceController,
                    fontManager = fontManager,
                    appPreferences = appPreferences,
                    syncCoordinator = syncCoordinator,
                    onExitSync = onExitSync,
                ) as T
        }
    }
}
