package app.banread.app.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.app.data.AppPreferencesPort
import app.banread.app.reader.ReflowSurfaceController
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.FootnoteDetail
import app.banread.model.LibraryVault
import app.banread.model.ReaderEngine
import app.banread.model.ReaderSessionState
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.RemoteCursorBanner
import app.banread.model.SyncCoordinator
import app.banread.model.TypographyProfile
import app.banread.model.WorkId
import app.banread.model.WorkOutline
import app.banread.reader.FontManager
import app.banread.reader.PaginationMode
import app.banread.reader.RegisteredFont
import app.banread.reader.TextSelectionEvent
import app.banread.app.ui.common.userFacingErrorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
) : ViewModel() {

    private var cachedOutline: WorkOutline? = null
    private var activeSessionJob: Job? = null
    private var needsSurfaceRehydrate = false
    private var lastWebViewIdentity: Int? = null
    private var rehydrateJob: Job? = null
    private var lastSyncedAppearance: Triple<ReaderTheme, TypographyProfile, PaginationMode>? = null
    private var typoThrottleJob: Job? = null
    private var pendingThrottledTypography: TypographyProfile? = null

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
                )
            }
        }
        viewModelScope.launch {
            appPreferences.state.collect { prefs ->
                _uiState.value = _uiState.value.copy(
                    theme = prefs.theme,
                    typography = prefs.typography,
                    paginationMode = prefs.paginationMode,
                    volumeKeyPageTurn = prefs.volumeKeyPageTurn,
                )
            }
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
            val appearance = Triple(prefs.theme, prefs.typography, prefs.paginationMode)
            if (cachedOutline != null && lastSyncedAppearance == appearance) {
                return@launch
            }
            val outline = runCatching { libraryVault.getWorkOutline(workId) }.getOrNull()
            if (outline != null) {
                cachedOutline = outline
            }
            val fonts = runCatching { fontManager?.listFonts().orEmpty() }.getOrDefault(emptyList())
            readerEngine.applyAppearance(prefs.theme, prefs.typography, prefs.paginationMode)
            lastSyncedAppearance = appearance
            val chTitle = resolveChapterTitle(readerEngine.activeState.value.currentCursor?.ordinal)
            _uiState.value = _uiState.value.copy(
                bookTitle = (outline ?: cachedOutline)?.title.orEmpty(),
                currentChapterTitle = chTitle,
                registeredFonts = fonts,
            )
        }
    }

    private suspend fun openOrSyncSession(callOpen: Boolean) {
        val outline = runCatching { libraryVault.getWorkOutline(workId) }.getOrNull()
        cachedOutline = outline
        val fonts = runCatching { fontManager?.listFonts().orEmpty() }.getOrDefault(emptyList())
        val prefs = appPreferences.state.value

        if (callOpen) {
            try {
                readerEngine.open(workId, ReadingSurfaceMode.REFLOWABLE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    bookTitle = outline?.title.orEmpty(),
                    statusBanner = userFacingErrorText(e, "无法打开阅读界面"),
                )
                return
            }
        }
        readerEngine.applyAppearance(prefs.theme, prefs.typography, prefs.paginationMode)
        lastSyncedAppearance = Triple(prefs.theme, prefs.typography, prefs.paginationMode)

        val chTitle = resolveChapterTitle(readerEngine.activeState.value.currentCursor?.ordinal)
        _uiState.value = _uiState.value.copy(
            bookTitle = outline?.title.orEmpty(),
            currentChapterTitle = chTitle,
            registeredFonts = fonts,
        )
        reconcileRemoteProgress()
    }

    fun updateSystemFontScale(fontScale: Float) {
        viewModelScope.launch {
            try {
                readerEngine.applySystemFontScale(fontScale)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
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
        appPreferences.setTheme(theme)
        val cur = appPreferences.state.value
        lastSyncedAppearance = Triple(theme, cur.typography, cur.paginationMode)
        viewModelScope.launch {
            readerEngine.applyTheme(theme)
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
            lastSyncedAppearance = Triple(cur.theme, latest, cur.paginationMode)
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
        lastSyncedAppearance = Triple(cur.theme, clamped, cur.paginationMode)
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
        lastSyncedAppearance = Triple(cur.theme, clamped, cur.paginationMode)
        viewModelScope.launch {
            readerEngine.applyTypography(clamped)
        }
    }

    fun setPaginationMode(mode: PaginationMode) {
        appPreferences.setPaginationMode(mode)
        val cur = appPreferences.state.value
        lastSyncedAppearance = Triple(cur.theme, cur.typography, mode)
        surfaceController.setPaginationMode(mode)
        viewModelScope.launch {
            readerEngine.applyAppearance(cur.theme, cur.typography, mode)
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
        viewModelScope.launch {
            readerEngine.saveAnnotation(workId, sel.anchor, "YELLOW", comment.trim())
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

    companion object {
        const val DEFAULT_TYPO_THROTTLE_MS = 60L

        fun factory(
            workId: WorkId,
            libraryVault: LibraryVault,
            readerEngine: ReaderEngine,
            surfaceController: ReflowSurfaceController,
            fontManager: FontManager?,
            appPreferences: AppPreferencesPort,
            syncCoordinator: SyncCoordinator? = null,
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
                ) as T
        }
    }
}
