package app.banread.app.ui.pdf

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.app.data.AppPreferencesPort
import app.banread.app.ui.common.userFacingErrorText
import app.banread.app.reader.PdfSurfaceController
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.AuditedArtifact
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionEngine
import app.banread.model.CompanionEvent
import app.banread.model.LibraryVault
import app.banread.model.NormalizedRect
import app.banread.model.ReaderEngine
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.RemoteCursorBanner
import app.banread.model.SyncCoordinator
import app.banread.sync.DefaultSyncCoordinator
import app.banread.model.WorkId
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import app.banread.reader.PdfViewportState
import app.banread.reader.RenderedPdfPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

data class PdfVlmMessage(
    val id: String,
    val question: String,
    val thinking: String = "",
    val answer: String = "",
)

data class PdfReaderUiState(
    val workId: WorkId,
    val title: String = "",
    val isScannedPdf: Boolean = false,
    val canReflow: Boolean = false,
    val viewportState: PdfViewportState = PdfViewportState(),
    val renderedPage: RenderedPdfPage? = null,
    val cropModeEnabled: Boolean = false,
    val pendingCropRect: NormalizedRect? = null,
    val activeCropPngBytes: ByteArray? = null,
    val showVlmPromptDialog: Boolean = false,
    val isVlmStreaming: Boolean = false,
    val vlmThinkingText: String = "",
    val vlmAnswerMarkdown: String = "",
    val vlmFailure: AppFailure? = null,
    val showVlmResultSheet: Boolean = false,
    val remoteCursorBanner: RemoteCursorBanner? = null,
    val statusBanner: String? = null,
    val shouldSwitchToReflowScreen: Boolean = false,
    val isLoading: Boolean = true,
    val renderErrorMessage: String? = null,
    val hudVisible: Boolean = false,
    val showPageJumpDialog: Boolean = false,
    val showThemeSheet: Boolean = false,
    val currentTheme: ReaderTheme = ReaderTheme.SEPIA_WARM,
    val bookmarkedPages: Set<Int> = emptySet(),
    val isCurrentPageBookmarked: Boolean = false,
    val vlmTurns: List<PdfVlmMessage> = emptyList(),
    val activeVlmQuestion: String = "",
    val vlmFollowUpInput: String = "",
    val lastSubmittedCropRect: NormalizedRect? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PdfReaderUiState) return false
        return workId == other.workId &&
            title == other.title &&
            isScannedPdf == other.isScannedPdf &&
            canReflow == other.canReflow &&
            viewportState == other.viewportState &&
            renderedPage == other.renderedPage &&
            cropModeEnabled == other.cropModeEnabled &&
            pendingCropRect == other.pendingCropRect &&
            activeCropPngBytes.contentEquals(other.activeCropPngBytes) &&
            showVlmPromptDialog == other.showVlmPromptDialog &&
            isVlmStreaming == other.isVlmStreaming &&
            vlmThinkingText == other.vlmThinkingText &&
            vlmAnswerMarkdown == other.vlmAnswerMarkdown &&
            vlmFailure == other.vlmFailure &&
            showVlmResultSheet == other.showVlmResultSheet &&
            remoteCursorBanner == other.remoteCursorBanner &&
            statusBanner == other.statusBanner &&
            shouldSwitchToReflowScreen == other.shouldSwitchToReflowScreen &&
            isLoading == other.isLoading &&
            renderErrorMessage == other.renderErrorMessage &&
            hudVisible == other.hudVisible &&
            showPageJumpDialog == other.showPageJumpDialog &&
            showThemeSheet == other.showThemeSheet &&
            currentTheme == other.currentTheme &&
            bookmarkedPages == other.bookmarkedPages &&
            isCurrentPageBookmarked == other.isCurrentPageBookmarked &&
            vlmTurns == other.vlmTurns &&
            activeVlmQuestion == other.activeVlmQuestion &&
            vlmFollowUpInput == other.vlmFollowUpInput &&
            lastSubmittedCropRect == other.lastSubmittedCropRect
    }

    override fun hashCode(): Int {
        var result = workId.hashCode()
        result = 31 * result + title.hashCode()
        result = 31 * result + isScannedPdf.hashCode()
        result = 31 * result + canReflow.hashCode()
        result = 31 * result + viewportState.hashCode()
        result = 31 * result + (renderedPage?.hashCode() ?: 0)
        result = 31 * result + cropModeEnabled.hashCode()
        result = 31 * result + (pendingCropRect?.hashCode() ?: 0)
        result = 31 * result + (activeCropPngBytes?.contentHashCode() ?: 0)
        result = 31 * result + showVlmPromptDialog.hashCode()
        result = 31 * result + isVlmStreaming.hashCode()
        result = 31 * result + vlmThinkingText.hashCode()
        result = 31 * result + vlmAnswerMarkdown.hashCode()
        result = 31 * result + (vlmFailure?.hashCode() ?: 0)
        result = 31 * result + showVlmResultSheet.hashCode()
        result = 31 * result + (remoteCursorBanner?.hashCode() ?: 0)
        result = 31 * result + (statusBanner?.hashCode() ?: 0)
        result = 31 * result + shouldSwitchToReflowScreen.hashCode()
        result = 31 * result + isLoading.hashCode()
        result = 31 * result + (renderErrorMessage?.hashCode() ?: 0)
        result = 31 * result + hudVisible.hashCode()
        result = 31 * result + showPageJumpDialog.hashCode()
        result = 31 * result + showThemeSheet.hashCode()
        result = 31 * result + currentTheme.hashCode()
        result = 31 * result + bookmarkedPages.hashCode()
        result = 31 * result + isCurrentPageBookmarked.hashCode()
        result = 31 * result + vlmTurns.hashCode()
        result = 31 * result + activeVlmQuestion.hashCode()
        result = 31 * result + vlmFollowUpInput.hashCode()
        result = 31 * result + (lastSubmittedCropRect?.hashCode() ?: 0)
        return result
    }
}

class PdfReaderViewModel(
    private val workId: WorkId,
    private val libraryVault: LibraryVault,
    private val readerEngine: ReaderEngine,
    private val pdfSurfaceController: PdfSurfaceController,
    private val companionEngine: CompanionEngine,
    private val appPreferences: AppPreferencesPort,
    private val syncCoordinator: SyncCoordinator? = null,
    private val onExitSync: ((WorkId) -> Unit)? = null,
) : ViewModel() {

    private var lastTargetWidthPx: Int = 1080
    private var lastRenderedPixelWidth: Int = 0
    private var vlmJob: Job? = null
    private var renderJob: Job? = null
    private var openJob: Job? = null
    private var bookmarkJob: Job? = null
    private var zoomRenderJob: Job? = null
    private var needsSurfaceRehydrate = false
    private var surfaceRehydrateJob: Job? = null
    private var vlmMessageSeq = 0
    private val bookmarkNoteIds = mutableMapOf<Int, String>()

    private val _uiState = MutableStateFlow(PdfReaderUiState(workId = workId))
    val uiState: StateFlow<PdfReaderUiState> = _uiState.asStateFlow()

    init {
        observeViewport()
        openSession()
    }

    private fun observeViewport() {
        viewModelScope.launch {
            pdfSurfaceController.viewportState.collect { vp ->
                val current = _uiState.value
                _uiState.value = current.copy(
                    viewportState = vp,
                    isCurrentPageBookmarked = current.bookmarkedPages.contains(vp.pageIndex),
                )
            }
        }
        viewModelScope.launch {
            appPreferences.state.collect { prefs ->
                readerEngine.applyTheme(prefs.theme)
                _uiState.value = _uiState.value.copy(currentTheme = prefs.theme)
            }
        }
        viewModelScope.launch {
            pdfSurfaceController.overlayRevision.drop(1).collect {
                refreshVisiblePageOverlaysAndBookmarks()
            }
        }
    }

    private suspend fun refreshVisiblePageOverlaysAndBookmarks() {
        val bookmarks = loadBookmarkNoteIds()
        bookmarkNoteIds.clear()
        bookmarkNoteIds.putAll(bookmarks)
        val rendered = _uiState.value.renderedPage
        val pageIndex = rendered?.pageIndex ?: pdfSurfaceController.viewportState.value.pageIndex
        val updatedRendered = rendered?.copy(
            overlays = pdfSurfaceController.annotationsForPage(rendered.pageIndex),
        )
        _uiState.value = _uiState.value.copy(
            renderedPage = updatedRendered,
            bookmarkedPages = bookmarks.keys.toSet(),
            isCurrentPageBookmarked = bookmarks.containsKey(pageIndex),
        )
    }

    private fun openSession() {
        openJob?.cancel()
        openJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, renderErrorMessage = null)
            try {
                val summary = libraryVault.getWorkSummary(workId)
                readerEngine.open(workId, ReadingSurfaceMode.PDF_FIXED)
                readerEngine.applyTheme(appPreferences.state.value.theme)
                val page = pdfSurfaceController.renderCurrentPage(lastTargetWidthPx)
                page?.let { lastRenderedPixelWidth = it.bitmap.width }
                val bookmarks = loadBookmarkNoteIds()
                bookmarkNoteIds.clear()
                bookmarkNoteIds.putAll(bookmarks)
                val pageIndex = page?.pageIndex ?: pdfSurfaceController.viewportState.value.pageIndex
                val pageCount = pdfSurfaceController.viewportState.value.pageCount
                _uiState.value = _uiState.value.copy(
                    title = summary?.title ?: workId.raw,
                    isScannedPdf = summary?.isScannedPdf ?: false,
                    canReflow = summary != null && ReadingSurfaceMode.REFLOWABLE in summary.supportedModes,
                    renderedPage = page,
                    isLoading = false,
                    renderErrorMessage = if (page == null && pageCount <= 0) {
                        "无法解析或渲染该 PDF 页面，请检查文件是否损坏"
                    } else {
                        null
                    },
                    bookmarkedPages = bookmarks.keys.toSet(),
                    isCurrentPageBookmarked = bookmarks.containsKey(pageIndex),
                )
                reconcileRemoteProgress()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    renderErrorMessage = readableRenderError(e),
                )
            }
        }
    }

    fun retryLoadOrRender() {
        _uiState.value = _uiState.value.copy(renderErrorMessage = null, isLoading = true)
        openSession()
    }

    private suspend fun loadBookmarkNoteIds(): Map<Int, String> {
        val entries = try {
            readerEngine.listNoteLogEntries(workId, includeDeleted = false)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            BanReadLog.w("PdfReaderViewModel", "listNoteLogEntries failed workId=${workId.raw}", t)
            emptyList()
        }
        return buildMap {
            entries.forEach { entry ->
                if (entry.colorToken != BOOKMARK_COLOR_TOKEN) return@forEach
                val anchor = entry.anchor as? ReadingAnchor.PdfPage ?: return@forEach
                put(anchor.pageIndex, entry.noteId)
            }
        }
    }

    private fun readableRenderError(e: Exception): String = when (e) {
        is AppFailureException -> when (e.failure) {
            is AppFailure.ScannedPdfNeedsOcr -> "该 PDF 为扫描版，暂无可重排的文字层"
            is AppFailure.UnsupportedDrmOrFormat -> "无法读取该 PDF，文件可能已损坏或受保护"
            else -> "无法读取 PDF 文件，请重试"
        }
        else -> "无法读取 PDF 文件，请检查文件是否损坏"
    }

    fun onSurfaceAttached() {
        maybeRehydrateSurface()
    }

    fun onSurfaceDetached() {
        needsSurfaceRehydrate = true
    }

    private fun maybeRehydrateSurface() {
        if (!needsSurfaceRehydrate) return
        if (surfaceRehydrateJob?.isActive == true) return
        needsSurfaceRehydrate = false
        onSurfaceRecreated()
    }

    fun onSurfaceRecreated() {
        if (surfaceRehydrateJob?.isActive == true) return
        renderJob?.cancel()
        zoomRenderJob?.cancel()
        val job = viewModelScope.launch {
            try {
                openJob?.join()
                val active = readerEngine.activeState.value
                if (active.workId == workId && active.mode == ReadingSurfaceMode.PDF_FIXED) {
                    active.currentCursor?.let { cursor -> readerEngine.goTo(cursor) }
                }
                val page = pdfSurfaceController.renderCurrentPage(lastTargetWidthPx)
                page?.let { lastRenderedPixelWidth = it.bitmap.width }
                _uiState.value = _uiState.value.copy(renderedPage = page)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    renderErrorMessage = readableRenderError(e),
                )
            }
        }
        renderJob = job
        surfaceRehydrateJob = job
    }

    fun reconcileRemoteProgress() {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            coord.reconcileWork(workId).onSuccess { outcome ->
                if (outcome.remoteCursorBanner != null) {
                    _uiState.value = _uiState.value.copy(remoteCursorBanner = outcome.remoteCursorBanner)
                }
            }
        }
    }

    fun jumpToRemoteCursor() {
        val banner = _uiState.value.remoteCursorBanner ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(remoteCursorBanner = null)
            readerEngine.goTo(banner.remoteCursor, highlightPulseMs = 1_500L)
            val page = pdfSurfaceController.renderCurrentPage(lastTargetWidthPx)
            page?.let { lastRenderedPixelWidth = it.bitmap.width }
            _uiState.value = _uiState.value.copy(renderedPage = page)
        }
    }

    fun dismissRemoteCursorBanner() {
        _uiState.value = _uiState.value.copy(remoteCursorBanner = null)
    }

    fun onRenderViewportWidth(widthPx: Int) {
        val clamped = widthPx.coerceAtLeast(320)
        if (abs(clamped - lastTargetWidthPx) >= 48 || _uiState.value.renderedPage == null) {
            lastTargetWidthPx = clamped
            rerenderCurrentPage()
        }
    }

    fun rerenderCurrentPage() {
        launchRender {
            pdfSurfaceController.renderCurrentPage(lastTargetWidthPx)
        }
    }

    fun nextPage() {
        launchPageTurn(resetZoom = true) {
            pdfSurfaceController.nextPage()
        }
    }

    fun prevPage() {
        launchPageTurn(resetZoom = true) {
            pdfSurfaceController.prevPage()
        }
    }

    fun syncActivePageFromEngine() {
        renderJob?.cancel()
        zoomRenderJob?.cancel()
        renderJob = viewModelScope.launch {
            try {
                openJob?.join()
                val active = readerEngine.activeState.value
                if (active.workId != workId || active.mode != ReadingSurfaceMode.PDF_FIXED) return@launch
                val cursor = active.currentCursor as? ReadingAnchor.PdfPage ?: return@launch
                val pageCount = _uiState.value.viewportState.pageCount
                val target = if (pageCount > 0) {
                    cursor.pageIndex.coerceIn(0, pageCount - 1)
                } else {
                    cursor.pageIndex
                }
                if (target < 0) return@launch
                pdfSurfaceController.setZoomAndPan(1f, 0f, 0f)
                pdfSurfaceController.goToPage(target)
                val page = pdfSurfaceController.renderCurrentPage(lastTargetWidthPx)
                page?.let { lastRenderedPixelWidth = it.bitmap.width }
                val bookmarks = loadBookmarkNoteIds()
                bookmarkNoteIds.clear()
                bookmarkNoteIds.putAll(bookmarks)
                _uiState.value = _uiState.value.copy(
                    renderedPage = page?.copy(
                        overlays = pdfSurfaceController.annotationsForPage(target),
                    ),
                    bookmarkedPages = bookmarks.keys.toSet(),
                    isCurrentPageBookmarked = bookmarks.containsKey(target),
                    pendingCropRect = null,
                    isLoading = false,
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    statusBanner = userFacingErrorText(failure, "跳转到批注页码失败"),
                )
            }
        }
    }

    fun jumpToPage(targetPageIndex: Int) {
        val pageCount = _uiState.value.viewportState.pageCount
        if (pageCount <= 0) {
            _uiState.value = _uiState.value.copy(statusBanner = "PDF 页数尚未加载完成")
            return
        }
        val clamped = targetPageIndex.coerceIn(0, pageCount - 1)
        launchPageTurn(resetZoom = true) {
            pdfSurfaceController.goToPage(clamped)
        }
    }

    private fun launchRender(block: suspend () -> RenderedPdfPage?) {
        renderJob?.cancel()
        zoomRenderJob?.cancel()
        renderJob = viewModelScope.launch {
            try {
                val page = block()
                page?.let { lastRenderedPixelWidth = it.bitmap.width }
                _uiState.value = _uiState.value.copy(renderedPage = page, isLoading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    renderErrorMessage = readableRenderError(e),
                )
            }
        }
    }

    private fun launchPageTurn(resetZoom: Boolean, turn: suspend () -> Unit) {
        renderJob?.cancel()
        zoomRenderJob?.cancel()
        renderJob = viewModelScope.launch {
            try {
                if (resetZoom) pdfSurfaceController.setZoomAndPan(1f, 0f, 0f)
                turn()
                val page = pdfSurfaceController.renderCurrentPage(lastTargetWidthPx)
                page?.let { lastRenderedPixelWidth = it.bitmap.width }
                val pageIndex = page?.pageIndex ?: pdfSurfaceController.viewportState.value.pageIndex
                _uiState.value = _uiState.value.copy(
                    renderedPage = page,
                    pendingCropRect = null,
                    isLoading = false,
                    renderErrorMessage = null,
                    isCurrentPageBookmarked = _uiState.value.bookmarkedPages.contains(pageIndex),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    renderErrorMessage = readableRenderError(e),
                )
            }
        }
    }

    fun toggleAutoCrop() {
        val next = !_uiState.value.viewportState.autoCropEnabled
        pdfSurfaceController.setAutoCrop(next)
        rerenderCurrentPage()
    }

    fun setZoomAndPan(scale: Float, panX: Float, panY: Float) {
        pdfSurfaceController.setZoomAndPan(scale, panX, panY)
        scheduleHighResolutionRender(scale)
    }

    private fun scheduleHighResolutionRender(scale: Float) {
        val state = _uiState.value
        val box = effectiveContentBox(state.viewportState.contentBox, state.viewportState.autoCropEnabled)
        val targetWidthPx = if (scale <= 1.02f) {
            lastTargetWidthPx.coerceIn(320, 2880)
        } else {
            computeRenderTargetWidthPx(lastTargetWidthPx, scale, box)
        }
        val baseline = if (lastRenderedPixelWidth <= 0) lastTargetWidthPx else lastRenderedPixelWidth
        val diff = abs(targetWidthPx - baseline)
        if (diff < baseline * 0.25) return
        zoomRenderJob?.cancel()
        zoomRenderJob = viewModelScope.launch {
            delay(180)
            val page = runCatchingCancellable { pdfSurfaceController.renderCurrentPage(targetWidthPx) }
                .logFailure("PdfReaderViewModel", "renderCurrentPage zoom workId=${workId.raw}")
                .getOrNull()
            if (page != null && page.pageIndex == _uiState.value.viewportState.pageIndex) {
                lastRenderedPixelWidth = page.bitmap.width
                _uiState.value = _uiState.value.copy(renderedPage = page)
            }
        }
    }

    fun toggleHud() {
        _uiState.value = _uiState.value.copy(hudVisible = !_uiState.value.hudVisible)
    }

    fun setHudVisible(visible: Boolean) {
        _uiState.value = _uiState.value.copy(hudVisible = visible)
    }

    fun openPageJumpDialog() {
        _uiState.value = _uiState.value.copy(showPageJumpDialog = true)
    }

    fun dismissPageJumpDialog() {
        _uiState.value = _uiState.value.copy(showPageJumpDialog = false)
    }

    fun openThemeSheet() {
        _uiState.value = _uiState.value.copy(showThemeSheet = true)
    }

    fun dismissThemeSheet() {
        _uiState.value = _uiState.value.copy(showThemeSheet = false)
    }

    fun toggleInvertColors() {
        val next = !_uiState.value.viewportState.invertColors
        pdfSurfaceController.setInvertColors(next)
        _uiState.value = _uiState.value.copy(
            viewportState = _uiState.value.viewportState.copy(invertColors = next),
        )
    }

    fun applyTheme(theme: ReaderTheme) {
        appPreferences.setTheme(theme)
    }

    fun toggleCurrentPageBookmark() {
        if (bookmarkJob?.isActive == true) return
        val pageIndex = _uiState.value.viewportState.pageIndex
        val existingNoteId = bookmarkNoteIds[pageIndex]
        bookmarkJob = viewModelScope.launch {
            if (existingNoteId != null) {
                runCatchingCancellable { readerEngine.deleteAnnotation(workId, existingNoteId) }
                    .logFailure("PdfReaderViewModel", "deleteAnnotation bookmark workId=${workId.raw}")
                bookmarkNoteIds.remove(pageIndex)
                _uiState.value = _uiState.value.copy(
                    bookmarkedPages = bookmarkNoteIds.keys.toSet(),
                    isCurrentPageBookmarked = false,
                    statusBanner = "已取消第 ${pageIndex + 1} 页书签",
                )
            } else {
                val anchor = ReadingAnchor.PdfPage(ChapterOrdinal(pageIndex + 1), pageIndex, emptyList())
                val result = runCatchingCancellable {
                    readerEngine.saveAnnotation(
                        workId = workId,
                        anchor = anchor,
                        colorToken = BOOKMARK_COLOR_TOKEN,
                        comment = "第 ${pageIndex + 1} 页书签",
                    )
                }.logFailure("PdfReaderViewModel", "saveAnnotation bookmark workId=${workId.raw}")
                if (result.isSuccess) {
                    val reloaded = loadBookmarkNoteIds()
                    bookmarkNoteIds.clear()
                    bookmarkNoteIds.putAll(reloaded)
                    _uiState.value = _uiState.value.copy(
                        bookmarkedPages = bookmarkNoteIds.keys.toSet(),
                        isCurrentPageBookmarked = bookmarkNoteIds.containsKey(pageIndex),
                        statusBanner = "已添加第 ${pageIndex + 1} 页书签",
                    )
                } else {
                    _uiState.value = _uiState.value.copy(statusBanner = "书签保存失败，请重试")
                }
            }
        }
    }

    fun switchToTextReflowMode() {
        val state = _uiState.value
        if (!state.canReflow) {
            _uiState.value = state.copy(
                statusBanner = "该 PDF 暂无可重排的文字资产，可使用「框选图问 (VLM)」直接识图问答",
            )
            return
        }
        viewModelScope.launch {
            try {
                libraryVault.prepareTextPdfReflow(workId).collect { }
                readerEngine.switchPdfSurface(workId, ReadingSurfaceMode.REFLOWABLE).fold(
                    onSuccess = {
                        _uiState.value = _uiState.value.copy(shouldSwitchToReflowScreen = true)
                    },
                    onFailure = { err ->
                        _uiState.value = _uiState.value.copy(
                            statusBanner = userFacingErrorText(err, "该 PDF 尚未准备流式重排文本资产"),
                        )
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    statusBanner = "流式重排准备失败，请稍后重试",
                )
            }
        }
    }

    fun consumeSwitchToReflowScreen() {
        _uiState.value = _uiState.value.copy(shouldSwitchToReflowScreen = false)
    }

    fun toggleCropMode() {
        val next = !_uiState.value.cropModeEnabled
        _uiState.value = _uiState.value.copy(
            cropModeEnabled = next,
            hudVisible = if (next) false else _uiState.value.hudVisible,
            pendingCropRect = if (!next) null else _uiState.value.pendingCropRect,
        )
    }

    fun setPendingCropRect(rect: NormalizedRect?) {
        _uiState.value = _uiState.value.copy(pendingCropRect = rect)
    }

    fun clearCropSelection() {
        _uiState.value = _uiState.value.copy(
            pendingCropRect = null,
            activeCropPngBytes = null,
            showVlmPromptDialog = false,
        )
    }

    fun onCropRegionPngReady(pngBytes: ByteArray) {
        if (pngBytes.isEmpty()) {
            _uiState.value = _uiState.value.copy(statusBanner = "裁剪区域无效，请重新框选")
            return
        }
        _uiState.value = _uiState.value.copy(
            activeCropPngBytes = pngBytes,
            showVlmPromptDialog = true,
        )
    }

    fun dismissVlmPromptDialog() {
        _uiState.value = _uiState.value.copy(showVlmPromptDialog = false)
    }

    fun submitScannedRegionQuestion(question: String, pngBytesOverride: ByteArray? = null) {
        val cleanQuestion = question.trim()
        val png = pngBytesOverride ?: _uiState.value.activeCropPngBytes
        if (cleanQuestion.isEmpty() || png == null || png.isEmpty()) {
            _uiState.value = _uiState.value.copy(statusBanner = "请先框选区域并输入问题")
            return
        }

        val pageIndex = _uiState.value.viewportState.pageIndex
        val submittedCrop = if (pngBytesOverride != null) null else _uiState.value.pendingCropRect
        _uiState.value = _uiState.value.copy(
            showVlmPromptDialog = false,
            showVlmResultSheet = true,
            isVlmStreaming = true,
            vlmThinkingText = "",
            vlmAnswerMarkdown = "",
            vlmFailure = null,
            vlmTurns = emptyList(),
            activeVlmQuestion = cleanQuestion,
            vlmFollowUpInput = "",
            lastSubmittedCropRect = submittedCrop,
        )

        vlmJob?.cancel()
        vlmJob = viewModelScope.launch {
            val thinkingBuf = StringBuilder()
            val answerBuf = StringBuilder()
            try {
                companionEngine.askScannedRegion(
                    workId = workId,
                    pageIndex = pageIndex,
                    pngBytes = png,
                    question = cleanQuestion,
                ).collect { event ->
                    when (event) {
                        is CompanionEvent.StreamingDelta -> {
                            if (event.isThinking) thinkingBuf.append(event.delta) else answerBuf.append(event.delta)
                            _uiState.value = _uiState.value.copy(
                                vlmThinkingText = thinkingBuf.toString(),
                                vlmAnswerMarkdown = answerBuf.toString(),
                            )
                        }
                        is CompanionEvent.Done -> {
                            val md = (event.artifact as? AuditedArtifact.MarkdownReadCard)?.markdown
                                ?: answerBuf.toString()
                            completeVlmTurn(cleanQuestion, thinkingBuf.toString(), md)
                        }
                        is CompanionEvent.CachedHit -> {
                            val md = (event.artifact as? AuditedArtifact.MarkdownReadCard)?.markdown
                                ?: event.artifact.summary
                            completeVlmTurn(cleanQuestion, thinkingBuf.toString(), md)
                        }
                        is CompanionEvent.Failure -> {
                            _uiState.value = _uiState.value.copy(
                                isVlmStreaming = false,
                                vlmFailure = event.error,
                            )
                        }
                    }
                }
                if (_uiState.value.isVlmStreaming) {
                    _uiState.value = _uiState.value.copy(isVlmStreaming = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isVlmStreaming = false,
                    statusBanner = "图问请求异常中断，请重试",
                )
            }
        }
    }

    private fun completeVlmTurn(question: String, thinking: String, answer: String) {
        val message = PdfVlmMessage(
            id = "vlm_${++vlmMessageSeq}",
            question = question,
            thinking = thinking,
            answer = answer,
        )
        _uiState.value = _uiState.value.copy(
            isVlmStreaming = false,
            vlmThinkingText = thinking,
            vlmAnswerMarkdown = answer,
            vlmTurns = _uiState.value.vlmTurns + message,
        )
    }

    fun updateVlmFollowUpInput(text: String) {
        _uiState.value = _uiState.value.copy(vlmFollowUpInput = text)
    }

    fun submitVlmFollowUp(question: String = _uiState.value.vlmFollowUpInput) {
        val cleanQuestion = question.trim()
        val state = _uiState.value
        val png = state.activeCropPngBytes
        if (cleanQuestion.isEmpty() || png == null || png.isEmpty()) {
            _uiState.value = state.copy(statusBanner = "请先框选区域并输入追问")
            return
        }
        if (state.isVlmStreaming) return

        val pageIndex = state.viewportState.pageIndex
        val contextualPrompt = buildString {
            val priorTurns = state.vlmTurns.takeLast(MAX_VLM_CONTEXT_TURNS)
            if (priorTurns.isNotEmpty()) {
                appendLine("以下是同一框选区域之前的问答：")
                priorTurns.forEach { turn ->
                    appendLine("问：${turn.question}")
                    appendLine("答：${turn.answer}")
                }
                appendLine()
            }
            append("当前追问：").append(cleanQuestion)
        }

        _uiState.value = state.copy(
            isVlmStreaming = true,
            vlmThinkingText = "",
            vlmAnswerMarkdown = "",
            vlmFailure = null,
            activeVlmQuestion = cleanQuestion,
            vlmFollowUpInput = "",
        )

        vlmJob?.cancel()
        vlmJob = viewModelScope.launch {
            val thinkingBuf = StringBuilder()
            val answerBuf = StringBuilder()
            try {
                companionEngine.askScannedRegion(
                    workId = workId,
                    pageIndex = pageIndex,
                    pngBytes = png,
                    question = contextualPrompt,
                ).collect { event ->
                    when (event) {
                        is CompanionEvent.StreamingDelta -> {
                            if (event.isThinking) thinkingBuf.append(event.delta) else answerBuf.append(event.delta)
                            _uiState.value = _uiState.value.copy(
                                vlmThinkingText = thinkingBuf.toString(),
                                vlmAnswerMarkdown = answerBuf.toString(),
                            )
                        }
                        is CompanionEvent.Done -> {
                            val md = (event.artifact as? AuditedArtifact.MarkdownReadCard)?.markdown
                                ?: answerBuf.toString()
                            completeVlmTurn(cleanQuestion, thinkingBuf.toString(), md)
                        }
                        is CompanionEvent.CachedHit -> {
                            val md = (event.artifact as? AuditedArtifact.MarkdownReadCard)?.markdown
                                ?: event.artifact.summary
                            completeVlmTurn(cleanQuestion, thinkingBuf.toString(), md)
                        }
                        is CompanionEvent.Failure -> {
                            _uiState.value = _uiState.value.copy(
                                isVlmStreaming = false,
                                vlmFailure = event.error,
                            )
                        }
                    }
                }
                if (_uiState.value.isVlmStreaming) {
                    _uiState.value = _uiState.value.copy(isVlmStreaming = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isVlmStreaming = false,
                    statusBanner = "图问追问异常中断，请重试",
                )
            }
        }
    }

    fun saveVlmAnswerAsBookNote() {
        val state = _uiState.value
        val turns = state.vlmTurns
        val fallbackAnswer = state.vlmAnswerMarkdown
        if (turns.isEmpty() && fallbackAnswer.isBlank()) {
            _uiState.value = state.copy(statusBanner = "暂无可保存的图问解析")
            return
        }
        val formattedNote = buildString {
            if (turns.isEmpty()) {
                appendLine("问：${state.activeVlmQuestion}")
                append("答：$fallbackAnswer")
            } else {
                turns.forEachIndexed { index, turn ->
                    appendLine("问：${turn.question}")
                    if (index == turns.lastIndex) append("答：${turn.answer}") else appendLine("答：${turn.answer}")
                }
            }
        }
        val pageIndex = state.viewportState.pageIndex
        val anchor = ReadingAnchor.PdfPage(
            ChapterOrdinal(pageIndex + 1),
            pageIndex,
            listOfNotNull(state.lastSubmittedCropRect),
        )
        viewModelScope.launch {
            val result = runCatchingCancellable {
                readerEngine.saveAnnotation(workId, anchor, "YELLOW", formattedNote)
            }.logFailure("PdfReaderViewModel", "saveAnnotation VLM note workId=${workId.raw}")
            if (result.isSuccess) {
                val overlays = pdfSurfaceController.annotationsForPage(pageIndex)
                val rendered = _uiState.value.renderedPage
                _uiState.value = _uiState.value.copy(
                    renderedPage = if (rendered != null && rendered.pageIndex == pageIndex) {
                        rendered.copy(overlays = overlays)
                    } else {
                        rendered
                    },
                    statusBanner = "已存入本书第 ${pageIndex + 1} 页笔记",
                )
            } else {
                _uiState.value = _uiState.value.copy(statusBanner = "笔记保存失败，请重试")
            }
        }
    }

    fun notifyCopiedVlmAnswer() {
        _uiState.value = _uiState.value.copy(statusBanner = "已复制图问解析全文")
    }

    fun dismissVlmResultSheet() {
        _uiState.value = _uiState.value.copy(showVlmResultSheet = false)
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
                        .logFailure("PdfReaderViewModel", "flushPendingProgress on exit workId=${workId.raw}")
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
        private const val BOOKMARK_COLOR_TOKEN = "BOOKMARK"
        private const val MAX_VLM_CONTEXT_TURNS = 6

        fun factory(
            workId: WorkId,
            libraryVault: LibraryVault,
            readerEngine: ReaderEngine,
            pdfSurfaceController: PdfSurfaceController,
            companionEngine: CompanionEngine,
            appPreferences: AppPreferencesPort,
            syncCoordinator: SyncCoordinator? = null,
            onExitSync: ((WorkId) -> Unit)? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                PdfReaderViewModel(
                    workId = workId,
                    libraryVault = libraryVault,
                    readerEngine = readerEngine,
                    pdfSurfaceController = pdfSurfaceController,
                    companionEngine = companionEngine,
                    appPreferences = appPreferences,
                    syncCoordinator = syncCoordinator,
                    onExitSync = onExitSync,
                ) as T
        }
    }
}
