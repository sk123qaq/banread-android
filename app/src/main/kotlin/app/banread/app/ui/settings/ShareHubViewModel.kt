package app.banread.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.app.ui.common.userFacingErrorText
import app.banread.model.ByteSizeFormatter
import app.banread.model.LibraryVault
import app.banread.model.WorkId
import app.banread.model.WorkSummary
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import app.banread.sync.LanShareSession
import app.banread.sync.R2RelayConfig
import app.banread.sync.ShareChannel
import app.banread.sync.ShareCoordinator
import app.banread.sync.ShareManifest
import app.banread.sync.SharePreview
import app.banread.sync.ShareScopeSelection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BookShareMode {
    NOTE_ONLY,
    FULL_BOOK,
}

data class BookShareSelection(
    val selected: Boolean = true,
    val mode: BookShareMode = BookShareMode.NOTE_ONLY,
)

data class ShareSendDialogState(
    val isOpen: Boolean = false,
    val channel: ShareChannel = ShareChannel.LAN_DIRECT,
    val selectedWorkId: WorkId? = null,
    val bookSelections: Map<WorkId, BookShareSelection> = emptyMap(),
    val bookManifests: Map<WorkId, ShareManifest> = emptyMap(),
    val includeBody: Boolean = false,
    val includeMaps: Boolean = true,
    val includeNotes: Boolean = true,
    val includeQa: Boolean = true,
    val includeProgress: Boolean = false,
    val r2IncludeBook: Boolean = false,
    val lanIncludeBook: Boolean = false,
    val exportAsBcShare: Boolean = false,
    val r2RelayUrlInput: String = "",
    val r2RelayTokenInput: String = "",
    val r2ShareUrl: String? = null,
    val previewManifest: ShareManifest? = null,
    val activeLanSession: LanShareSession? = null,
    val exportedPackagePath: String? = null,
    val pendingSystemSharePaths: List<String> = emptyList(),
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
)

data class ShareReceiveDialogState(
    val isOpen: Boolean = false,
    val linkOrUriInput: String = "",
    val lanCodeInput: String = "",
    val importProgress: Boolean = true,
    val isParsing: Boolean = false,
    val isImporting: Boolean = false,
    val preview: SharePreview? = null,
    val errorMessage: String? = null,
)

data class ShareHubUiState(
    val shareWorks: List<WorkSummary> = emptyList(),
    val r2RelayConfig: R2RelayConfig? = null,
    val shareSend: ShareSendDialogState = ShareSendDialogState(),
    val shareReceive: ShareReceiveDialogState = ShareReceiveDialogState(),
    val lastShareLog: String = "尚未发起双机互传",
    val snackbarMessage: String? = null,
)

class ShareHubViewModel(
    private val shareCoordinator: ShareCoordinator? = null,
    private val libraryVault: LibraryVault? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ShareHubUiState())
    val uiState: StateFlow<ShareHubUiState> = _uiState.asStateFlow()

    private var bookManifestsJob: Job? = null
    private var bookManifestsScopeKey: String? = null

    init {
        if (libraryVault != null) {
            viewModelScope.launch {
                libraryVault.observeWorks().collect { works ->
                    _uiState.update { state ->
                        state.copy(
                            shareWorks = works,
                            shareSend = state.shareSend.copy(
                                selectedWorkId = state.shareSend.selectedWorkId
                                    ?.takeIf { sel -> works.any { it.workId == sel } }
                                    ?: works.firstOrNull()?.workId,
                            ),
                        )
                    }
                }
            }
        }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            refreshInternal()
        }
    }

    private suspend fun refreshInternal() {
        val (works, r2Config) = withContext(ioDispatcher) {
            val workList = runCatchingCancellable { libraryVault?.observeWorks()?.firstOrNull().orEmpty() }
                .logFailure("ShareHubViewModel", "observeWorks on refresh")
                .getOrDefault(emptyList())
            val relay = runCatchingCancellable { shareCoordinator?.currentR2RelayConfig() }
                .logFailure("ShareHubViewModel", "currentR2RelayConfig on refresh")
                .getOrNull()
            workList to relay
        }
        val r2Url = r2Config?.relayBaseUrl.orEmpty()
        _uiState.update { state ->
            state.copy(
                shareWorks = if (works.isNotEmpty()) works else state.shareWorks,
                r2RelayConfig = r2Config,
                shareSend = state.shareSend.copy(
                    selectedWorkId = state.shareSend.selectedWorkId
                        ?.takeIf { sel -> works.any { it.workId == sel } }
                        ?: works.firstOrNull()?.workId,
                    r2RelayUrlInput = state.shareSend.r2RelayUrlInput.ifBlank { r2Url },
                ),
            )
        }
    }

    fun clearSnackbarMessage() {
        _uiState.value = _uiState.value.copy(snackbarMessage = null)
    }

    fun openShareSendDialog(
        channel: ShareChannel = ShareChannel.LAN_DIRECT,
        preselectedWorkIds: List<WorkId> = emptyList(),
    ) {
        viewModelScope.launch {
            val fallbackWorks = _uiState.value.shareWorks
            val fallbackR2 = _uiState.value.r2RelayConfig
            val (works, r2Config) = withContext(ioDispatcher) {
                val w = runCatchingCancellable { libraryVault?.observeWorks()?.firstOrNull().orEmpty() }
                    .logFailure("ShareHubViewModel", "observeWorks on openShareSendDialog")
                    .getOrDefault(fallbackWorks)
                val relay = runCatchingCancellable { shareCoordinator?.currentR2RelayConfig() }
                    .logFailure("ShareHubViewModel", "currentR2RelayConfig on openShareSendDialog")
                    .getOrNull() ?: fallbackR2
                w to relay
            }
            _uiState.update { state ->
                val validPreselected = preselectedWorkIds.filter { id -> works.any { it.workId == id } }
                val chosenWork = validPreselected.firstOrNull()
                    ?: state.shareSend.selectedWorkId
                        ?.takeIf { id -> works.any { it.workId == id } }
                    ?: works.firstOrNull()?.workId
                val effectiveChannel = if (channel == ShareChannel.R2_RELAY && r2Config == null) {
                    ShareChannel.LAN_DIRECT
                } else {
                    channel
                }
                val prevSelections = state.shareSend.bookSelections
                val mergedSelections = LinkedHashMap<WorkId, BookShareSelection>()
                works.forEach { w ->
                    val prev = prevSelections[w.workId]
                    val preselected = validPreselected.isEmpty() && w.workId == chosenWork ||
                        w.workId in validPreselected
                    mergedSelections[w.workId] = prev ?: BookShareSelection(
                        selected = preselected,
                        mode = BookShareMode.NOTE_ONLY,
                    )
                }
                if (validPreselected.isNotEmpty()) {
                    works.forEach { w ->
                        val prev = prevSelections[w.workId]
                        mergedSelections[w.workId] = BookShareSelection(
                            selected = w.workId in validPreselected,
                            mode = prev?.mode ?: BookShareMode.NOTE_ONLY,
                        )
                    }
                }
                if (mergedSelections.values.none { it.selected } && chosenWork != null) {
                    mergedSelections[chosenWork] = BookShareSelection(selected = true, mode = BookShareMode.NOTE_ONLY)
                }
                val selectedIds = works.map { it.workId }.filter { mergedSelections[it]?.selected == true }
                val anyFull = selectedIds.any { mergedSelections[it]?.mode == BookShareMode.FULL_BOOK }
                state.copy(
                    shareWorks = works,
                    r2RelayConfig = r2Config,
                    shareSend = state.shareSend.copy(
                        isOpen = true,
                        channel = effectiveChannel,
                        selectedWorkId = chosenWork,
                        bookSelections = mergedSelections,
                        includeBody = anyFull,
                        r2IncludeBook = anyFull,
                        lanIncludeBook = anyFull,
                        exportAsBcShare = anyFull,
                        errorMessage = null,
                        exportedPackagePath = null,
                        pendingSystemSharePaths = emptyList(),
                    ),
                    shareReceive = state.shareReceive.copy(isOpen = false),
                )
            }
            refreshShareManifestPreview()
            refreshAllBookManifests(works)
        }
    }

    fun dismissShareSendDialog() {
        shareCoordinator?.stopLanShareServer()
        _uiState.value = _uiState.value.copy(
            shareSend = _uiState.value.shareSend.copy(
                isOpen = false,
                activeLanSession = null,
                pendingSystemSharePaths = emptyList(),
                errorMessage = null,
            ),
        )
    }

    fun updateShareSendOptions(transform: (ShareSendDialogState) -> ShareSendDialogState) {
        val previous = _uiState.value.shareSend
        val next = transform(previous).copy(errorMessage = null)
        val scopeChanged = previous.includeBody != next.includeBody ||
            previous.includeMaps != next.includeMaps ||
            previous.includeNotes != next.includeNotes ||
            previous.includeQa != next.includeQa ||
            previous.includeProgress != next.includeProgress
        val finalNext = if (scopeChanged) {
            shareCoordinator?.stopLanShareServer()
            next.copy(
                activeLanSession = null,
                r2ShareUrl = null,
                exportedPackagePath = null,
            )
        } else {
            next
        }
        _uiState.value = _uiState.value.copy(shareSend = finalNext)
        refreshShareManifestPreview()
        if (scopeChanged) refreshAllBookManifests(_uiState.value.shareWorks)
    }

    fun toggleShareBook(workId: WorkId) {
        val cur = _uiState.value.shareSend
        val existing = cur.bookSelections[workId] ?: BookShareSelection(selected = false)
        val nextMap = cur.bookSelections.toMutableMap()
        nextMap[workId] = existing.copy(selected = !existing.selected)
        applyBookSelections(nextMap)
    }

    fun setShareBookMode(workId: WorkId, mode: BookShareMode) {
        val cur = _uiState.value.shareSend
        val nextMap = cur.bookSelections.toMutableMap()
        nextMap[workId] = BookShareSelection(selected = true, mode = mode)
        applyBookSelections(nextMap)
    }

    fun toggleSelectAllShareBooks() {
        val works = _uiState.value.shareWorks
        if (works.isEmpty()) return
        val cur = _uiState.value.shareSend.bookSelections
        val allSelected = works.all { cur[it.workId]?.selected == true }
        val nextMap = LinkedHashMap<WorkId, BookShareSelection>()
        works.forEach { w ->
            val prevMode = cur[w.workId]?.mode ?: BookShareMode.NOTE_ONLY
            nextMap[w.workId] = BookShareSelection(selected = !allSelected, mode = prevMode)
        }
        applyBookSelections(nextMap)
    }

    fun setAllSelectedShareBooksMode(mode: BookShareMode) {
        val works = _uiState.value.shareWorks
        if (works.isEmpty()) return
        val cur = _uiState.value.shareSend.bookSelections
        val anySelected = works.any { cur[it.workId]?.selected == true }
        val nextMap = LinkedHashMap<WorkId, BookShareSelection>()
        works.forEach { w ->
            val sel = if (!anySelected) true else (cur[w.workId]?.selected == true)
            val nextMode = if (sel) mode else (cur[w.workId]?.mode ?: BookShareMode.NOTE_ONLY)
            nextMap[w.workId] = BookShareSelection(selected = sel, mode = nextMode)
        }
        applyBookSelections(nextMap)
    }

    fun confirmShareBookSelection() {
        val cur = _uiState.value.shareSend
        applyBookSelections(cur.bookSelections)
        refreshShareManifestPreview()
    }

    fun toggleSendIncludeBody() {
        shareCoordinator?.stopLanShareServer()
        val cur = _uiState.value.shareSend
        val nextIncludeBody = !cur.includeBody
        val targetMode = if (nextIncludeBody) BookShareMode.FULL_BOOK else BookShareMode.NOTE_ONLY
        val nextMap = cur.bookSelections.mapValues { (_, sel) ->
            if (sel.selected) sel.copy(mode = targetMode) else sel
        }
        _uiState.value = _uiState.value.copy(
            shareSend = cur.copy(
                includeBody = nextIncludeBody,
                bookSelections = nextMap,
                r2IncludeBook = nextIncludeBody,
                lanIncludeBook = nextIncludeBody,
                exportAsBcShare = nextIncludeBody,
                activeLanSession = null,
                r2ShareUrl = null,
                exportedPackagePath = null,
                errorMessage = null,
            ),
        )
        refreshShareManifestPreview()
    }

    fun configureCustomR2Relay() {
        val share = shareCoordinator ?: return
        val cur = _uiState.value.shareSend
        val url = cur.r2RelayUrlInput.trim()
        if (url.isEmpty()) {
            _uiState.value = _uiState.value.copy(snackbarMessage = "请先填写自定义 R2 / Worker 中转地址")
            return
        }
        viewModelScope.launch {
            val result = runCatchingCancellable {
                withContext(ioDispatcher) {
                    share.configureR2Relay(
                        relayBaseUrl = url,
                        uploadToken = cur.r2RelayTokenInput.takeIf { it.isNotBlank() },
                    )
                }
            }.logFailure(
                "ShareHubViewModel",
                "configureCustomR2Relay",
                extraSecrets = listOfNotNull(cur.r2RelayTokenInput.takeIf { it.isNotBlank() }),
            )
            result.onSuccess {
                refreshInternal()
                _uiState.update { state ->
                    state.copy(
                        shareSend = state.shareSend.copy(r2RelayTokenInput = ""),
                        snackbarMessage = "已保存自定义 R2 临时链接中转",
                    )
                }
            }.onFailure { err ->
                _uiState.update { state ->
                    state.copy(
                        snackbarMessage = "保存 R2 地址失败：${userFacingErrorText(err, "地址无效")}",
                    )
                }
            }
        }
    }

    fun clearCustomR2Relay() {
        val share = shareCoordinator ?: return
        viewModelScope.launch {
            withContext(ioDispatcher) { share.clearR2Relay() }
            refreshInternal()
            _uiState.update { state ->
                val cur = state.shareSend
                state.copy(
                    r2RelayConfig = null,
                    shareSend = cur.copy(
                        channel = if (cur.channel == ShareChannel.R2_RELAY) ShareChannel.LAN_DIRECT else cur.channel,
                        r2RelayUrlInput = "",
                        r2RelayTokenInput = "",
                        r2ShareUrl = null,
                    ),
                    snackbarMessage = "已清除自定义 R2 中转配置",
                )
            }
        }
    }

    fun sendViaR2RelayNow() {
        val share = shareCoordinator ?: return
        val cur = _uiState.value.shareSend
        val workId = cur.selectedWorkId ?: return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(shareSend = state.shareSend.copy(isBusy = true, errorMessage = null))
            }
            val result = withContext(ioDispatcher) {
                share.sendViaR2Relay(
                    workId = workId,
                    selection = ShareScopeSelection(
                        includeMaps = cur.includeMaps,
                        includeNotes = cur.includeNotes,
                        includeQa = cur.includeQa,
                        includeProgress = cur.includeProgress,
                        includeBookFile = cur.includeBody || cur.r2IncludeBook,
                    ),
                )
            }
            result.fold(
                onSuccess = { res ->
                    _uiState.update { state ->
                        state.copy(
                            shareSend = state.shareSend.copy(
                                isBusy = false,
                                r2ShareUrl = res.shareUrl,
                                previewManifest = res.manifest,
                                errorMessage = null,
                            ),
                            lastShareLog = "最近传输：已生成 24h 加密链接 · 《${res.manifest.title}》(${ByteSizeFormatter.formatCompact(res.uploadedBytes)})",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            shareSend = state.shareSend.copy(
                                isBusy = false,
                                errorMessage = userFacingErrorText(err, "生成 24h 加密链接失败"),
                            ),
                        )
                    }
                },
            )
        }
    }

    private fun applyBookSelections(nextMap: Map<WorkId, BookShareSelection>) {
        val cur = _uiState.value.shareSend
        val selectedIds = _uiState.value.shareWorks
            .map { it.workId }
            .filter { nextMap[it]?.selected == true }
        val primaryId = cur.selectedWorkId?.takeIf { it in selectedIds } ?: selectedIds.firstOrNull()
        val anyFull = selectedIds.any { nextMap[it]?.mode == BookShareMode.FULL_BOOK }
        _uiState.value = _uiState.value.copy(
            shareSend = cur.copy(
                selectedWorkId = primaryId,
                bookSelections = nextMap,
                includeBody = anyFull,
                r2IncludeBook = anyFull,
                lanIncludeBook = anyFull,
                exportAsBcShare = anyFull,
                exportedPackagePath = null,
                errorMessage = null,
            ),
        )
    }

    private fun refreshAllBookManifests(works: List<WorkSummary>) {
        val share = shareCoordinator ?: return
        val cur = _uiState.value.shareSend
        val scopeKey = listOf(cur.includeMaps, cur.includeNotes, cur.includeQa, cur.includeProgress).toString()
        val covered = works.isNotEmpty() && works.all { cur.bookManifests.containsKey(it.workId) }
        if (covered && bookManifestsScopeKey == scopeKey) return
        bookManifestsJob?.cancel()
        bookManifestsJob = viewModelScope.launch {
            val map = withContext(ioDispatcher) {
                LinkedHashMap<WorkId, ShareManifest>().also { map ->
                    for (w in works) {
                        if (!isActive) break
                        runCatchingCancellable {
                            share.estimateShareManifest(
                                workId = w.workId,
                                selection = ShareScopeSelection(
                                    includeMaps = cur.includeMaps,
                                    includeNotes = cur.includeNotes,
                                    includeQa = cur.includeQa,
                                    includeProgress = cur.includeProgress,
                                    includeBookFile = true,
                                ),
                            )
                        }.logFailure("ShareHubViewModel", "estimateShareManifest book=${w.workId.raw}")
                            .onSuccess { m -> map[w.workId] = m }
                    }
                }
            }
            if (map.isNotEmpty()) {
                bookManifestsScopeKey = if (map.size == works.size) scopeKey else null
                _uiState.update { state ->
                    state.copy(shareSend = state.shareSend.copy(bookManifests = map))
                }
            }
        }
    }

    private fun refreshShareManifestPreview() {
        val share = shareCoordinator ?: return
        val cur = _uiState.value.shareSend
        val workId = cur.selectedWorkId ?: return
        val includeBook = when (cur.channel) {
            ShareChannel.R2_RELAY -> cur.includeBody || cur.r2IncludeBook
            ShareChannel.LAN_DIRECT -> cur.includeBody || cur.lanIncludeBook
            ShareChannel.OFFLINE_PACKAGE -> cur.includeBody || cur.exportAsBcShare
        }
        viewModelScope.launch {
            runCatchingCancellable {
                withContext(ioDispatcher) {
                    share.estimateShareManifest(
                        workId = workId,
                        selection = ShareScopeSelection(
                            includeMaps = cur.includeMaps,
                            includeNotes = cur.includeNotes,
                            includeQa = cur.includeQa,
                            includeProgress = cur.includeProgress,
                            includeBookFile = includeBook,
                        ),
                    )
                }
            }.logFailure("ShareHubViewModel", "refreshShareManifestPreview workId=${workId.raw}")
                .onSuccess { manifest ->
                _uiState.update { state ->
                    state.copy(shareSend = state.shareSend.copy(previewManifest = manifest))
                }
            }
        }
    }

    fun startLanDirectShareNow() {
        val share = shareCoordinator ?: return
        val cur = _uiState.value.shareSend
        val workId = cur.selectedWorkId ?: return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(shareSend = state.shareSend.copy(isBusy = true, errorMessage = null))
            }
            val result = withContext(ioDispatcher) {
                share.startLanShareServer(
                    workId = workId,
                    selection = ShareScopeSelection(
                        includeMaps = cur.includeMaps,
                        includeNotes = cur.includeNotes,
                        includeQa = cur.includeQa,
                        includeProgress = cur.includeProgress,
                        includeBookFile = cur.includeBody || cur.lanIncludeBook,
                    ),
                )
            }
            result.fold(
                onSuccess = { session ->
                    _uiState.update { state ->
                        state.copy(
                            shareSend = state.shareSend.copy(
                                isBusy = false,
                                activeLanSession = session,
                                previewManifest = session.manifest,
                            ),
                            lastShareLog = "最近传输：局域网直连已就绪 · 《${session.manifest.title}》(${session.pairingCode})",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            shareSend = state.shareSend.copy(
                                isBusy = false,
                                errorMessage = userFacingErrorText(err, "无法启动局域网直连服务"),
                            ),
                        )
                    }
                },
            )
        }
    }

    fun stopLanDirectShare() {
        shareCoordinator?.stopLanShareServer()
        _uiState.update { state ->
            state.copy(shareSend = state.shareSend.copy(activeLanSession = null))
        }
    }

    fun exportOfflinePackageNow() {
        val share = shareCoordinator ?: return
        val cur = _uiState.value.shareSend
        val selectedPairs = cur.bookSelections.entries
            .filter { it.value.selected }
            .map { it.key to (it.value.mode == BookShareMode.FULL_BOOK) }
            .ifEmpty {
                val wid = cur.selectedWorkId ?: return
                listOf(wid to cur.exportAsBcShare)
            }
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(shareSend = state.shareSend.copy(isBusy = true, errorMessage = null))
            }
            val titleById = _uiState.value.shareWorks.associate { it.workId to it.title }
            val outcome = withContext(ioDispatcher) {
                var lastPath: String? = null
                var lastManifest: ShareManifest? = null
                var lastSuccessAsBcShare = false
                var totalBytes = 0L
                var exportedCount = 0
                var firstError: String? = null
                val successfulPaths = mutableListOf<String>()
                val failedTitles = mutableListOf<String>()
                for ((workId, asBcShare) in selectedPairs) {
                    share.exportOfflinePackage(
                        workId = workId,
                        selection = ShareScopeSelection(
                            includeMaps = cur.includeMaps,
                            includeNotes = cur.includeNotes,
                            includeQa = cur.includeQa,
                            includeProgress = cur.includeProgress,
                            includeBookFile = asBcShare,
                        ),
                        exportAsBcShare = asBcShare,
                    ).fold(
                        onSuccess = { res ->
                            exportedCount++
                            totalBytes += res.uploadedBytes
                            lastPath = res.packageFilePath
                            lastManifest = res.manifest
                            lastSuccessAsBcShare = asBcShare
                            res.packageFilePath?.let { successfulPaths += it }
                        },
                        onFailure = { err ->
                            failedTitles += titleById[workId] ?: workId.raw
                            if (firstError == null) firstError = userFacingErrorText(err, "导出离线包失败")
                        },
                    )
                }
                OfflineExportOutcome(
                    lastPath = lastPath,
                    lastManifest = lastManifest,
                    lastSuccessAsBcShare = lastSuccessAsBcShare,
                    totalBytes = totalBytes,
                    exportedCount = exportedCount,
                    firstError = firstError,
                    successfulPaths = successfulPaths,
                    failedTitles = failedTitles,
                )
            }
            when {
                outcome.exportedCount > 0 && outcome.failedTitles.isEmpty() && outcome.lastPath != null -> {
                    val summaryLog = if (outcome.exportedCount == 1 && outcome.lastManifest != null) {
                        val ext = if (outcome.lastSuccessAsBcShare) ".bcshare" else ".bcnote"
                        "最近传输：已导出《${outcome.lastManifest.title}》$ext (${ByteSizeFormatter.formatCompact(outcome.totalBytes)})"
                    } else {
                        "最近传输：已批量导出 ${outcome.exportedCount} 本书离线包 (${ByteSizeFormatter.formatCompact(outcome.totalBytes)})"
                    }
                    _uiState.update { state ->
                        state.copy(
                            shareSend = state.shareSend.copy(
                                isBusy = false,
                                exportedPackagePath = outcome.lastPath,
                                pendingSystemSharePaths = outcome.successfulPaths,
                                previewManifest = outcome.lastManifest ?: cur.previewManifest,
                                errorMessage = null,
                            ),
                            lastShareLog = summaryLog,
                            snackbarMessage = if (outcome.exportedCount > 1) "已导出 ${outcome.exportedCount} 本书离线包" else null,
                        )
                    }
                }
                outcome.exportedCount > 0 -> {
                    _uiState.update { state ->
                        state.copy(
                            shareSend = state.shareSend.copy(
                                isBusy = false,
                                exportedPackagePath = outcome.lastPath,
                                pendingSystemSharePaths = outcome.successfulPaths,
                                previewManifest = outcome.lastManifest ?: cur.previewManifest,
                                errorMessage = "已导出 ${outcome.exportedCount} 本；${outcome.failedTitles.size} 本失败：《${outcome.failedTitles.joinToString("》《")}》· ${outcome.firstError ?: "导出失败"}",
                            ),
                            lastShareLog = "最近传输：批量导出 ${outcome.exportedCount} 成功 / ${outcome.failedTitles.size} 失败",
                            snackbarMessage = "已导出 ${outcome.exportedCount} 本，${outcome.failedTitles.size} 本失败",
                        )
                    }
                }
                else -> {
                    _uiState.update { state ->
                        state.copy(
                            shareSend = state.shareSend.copy(
                                isBusy = false,
                                pendingSystemSharePaths = emptyList(),
                                errorMessage = outcome.firstError ?: "导出离线包失败",
                            ),
                        )
                    }
                }
            }
        }
    }

    private data class OfflineExportOutcome(
        val lastPath: String?,
        val lastManifest: ShareManifest?,
        val lastSuccessAsBcShare: Boolean,
        val totalBytes: Long,
        val exportedCount: Int,
        val firstError: String?,
        val successfulPaths: List<String>,
        val failedTitles: List<String>,
    )

    fun consumePendingSystemSharePaths() {
        _uiState.value = _uiState.value.copy(
            shareSend = _uiState.value.shareSend.copy(pendingSystemSharePaths = emptyList()),
        )
    }

    fun openShareReceiveDialog(initialInput: String? = null) {
        shareCoordinator?.stopLanShareServer()
        _uiState.value = _uiState.value.copy(
            shareSend = _uiState.value.shareSend.copy(
                isOpen = false,
                activeLanSession = null,
                pendingSystemSharePaths = emptyList(),
                errorMessage = null,
            ),
            shareReceive = ShareReceiveDialogState(
                isOpen = true,
                linkOrUriInput = initialInput.orEmpty(),
            ),
        )
        if (!initialInput.isNullOrBlank()) {
            parseIncomingShare(initialInput)
        }
    }

    fun dismissShareReceiveDialog() {
        _uiState.value = _uiState.value.copy(shareReceive = ShareReceiveDialogState(isOpen = false))
    }

    fun updateReceiveInput(linkOrUri: String? = null, lanCode: String? = null) {
        val cur = _uiState.value.shareReceive
        _uiState.value = _uiState.value.copy(
            shareReceive = cur.copy(
                linkOrUriInput = linkOrUri ?: cur.linkOrUriInput,
                lanCodeInput = lanCode ?: cur.lanCodeInput,
                errorMessage = null,
            ),
        )
    }

    fun parseIncomingShare(overrideInput: String? = null) {
        val share = shareCoordinator ?: return
        val cur = _uiState.value.shareReceive
        val target = (overrideInput ?: cur.linkOrUriInput).trim()
        if (target.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                shareReceive = cur.copy(errorMessage = "请输入分享链接或选择 .bcnote / .bcshare 文件"),
            )
            return
        }
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    shareReceive = state.shareReceive.copy(
                        linkOrUriInput = target,
                        isParsing = true,
                        errorMessage = null,
                    ),
                )
            }
            val result = withContext(ioDispatcher) {
                share.previewIncomingShare(
                    sourceInput = target,
                    lanCodeOverride = cur.lanCodeInput.takeIf { it.isNotBlank() },
                )
            }
            result.fold(
                onSuccess = { preview ->
                    _uiState.update { state ->
                        state.copy(
                            shareReceive = state.shareReceive.copy(
                                isParsing = false,
                                preview = preview,
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            shareReceive = state.shareReceive.copy(
                                isParsing = false,
                                preview = null,
                                errorMessage = userFacingErrorText(err, "解析分享内容失败"),
                            ),
                        )
                    }
                },
            )
        }
    }

    fun updateReceiveImportProgress(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(shareReceive = state.shareReceive.copy(importProgress = enabled))
        }
    }

    fun confirmIncomingShareImport() {
        val share = shareCoordinator ?: return
        val cur = _uiState.value.shareReceive
        val preview = cur.preview ?: return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(shareReceive = state.shareReceive.copy(isImporting = true, errorMessage = null))
            }
            val result = withContext(ioDispatcher) {
                share.confirmReceiveShare(
                    preview = preview,
                    lanCodeOverride = cur.lanCodeInput.takeIf { it.isNotBlank() },
                    importProgress = cur.importProgress,
                )
            }
            result.fold(
                onSuccess = { res ->
                    refreshInternal()
                    val progressNote = if (res.importedProgress) {
                        "（含阅读进度）"
                    } else {
                        ""
                    }
                    val msg = if (res.skippedBookBinary) {
                        "已跳过原书，无损合并《${res.title}》导图 ${res.importedArtifacts} / 批注 ${res.importedNotes} / 问答 ${res.importedQaTurns}$progressNote"
                    } else {
                        "已导入新书《${res.title}》并合并伴读资料$progressNote"
                    }
                    _uiState.update { state ->
                        state.copy(
                            shareReceive = ShareReceiveDialogState(isOpen = false),
                            lastShareLog = "最近传输：$msg",
                            snackbarMessage = msg,
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            shareReceive = state.shareReceive.copy(
                                isImporting = false,
                                errorMessage = userFacingErrorText(err, "接收导入失败"),
                            ),
                        )
                    }
                },
            )
        }
    }

    companion object {
        fun factory(
            shareCoordinator: ShareCoordinator?,
            libraryVault: LibraryVault?,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ShareHubViewModel(
                    shareCoordinator = shareCoordinator,
                    libraryVault = libraryVault,
                ) as T
        }
    }
}
