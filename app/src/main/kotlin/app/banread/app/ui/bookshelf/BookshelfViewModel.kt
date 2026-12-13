package app.banread.app.ui.bookshelf

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.app.ui.common.userFacingErrorText
import app.banread.model.LibraryVault
import app.banread.model.ReadProfileId
import app.banread.model.ReadingAnchor
import app.banread.model.ReaderEngine
import app.banread.model.WorkId
import app.banread.model.WorkSummary
import app.banread.model.ImportedWork
import app.banread.model.observability.BanReadLog
import app.banread.model.registry.ProfileRegistry
import app.banread.model.registry.ReadProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class BookshelfUiState(
    val allWorks: List<WorkSummary> = emptyList(),
    val filteredWorks: List<WorkSummary> = emptyList(),
    val profiles: List<ReadProfile> = emptyList(),
    val selectedProfileFilter: app.banread.model.ReadProfileId? = null,
    val searchQuery: String = "",
    val isImporting: Boolean = false,
    val statusMessage: String? = null,
    val importErrorTitle: String? = null,
    val importErrorDetail: String? = null,
    val pendingDeleteWork: WorkSummary? = null,
    val statusFilter: BookshelfStatusFilter = BookshelfStatusFilter.ALL,
    val sortOption: BookshelfSortOption = BookshelfSortOption.LAST_READ,
    val progressByWork: Map<WorkId, WorkProgressSnapshot> = emptyMap(),
    val batchMode: Boolean = false,
    val selectedWorkIds: Set<WorkId> = emptySet(),
    val pendingBatchDelete: Boolean = false,
    val editingWork: WorkSummary? = null,
    val isSavingMetadata: Boolean = false,
    val perspectiveTarget: WorkId? = null,
    val batchPerspectiveOpen: Boolean = false,
    val literatureSubKindHints: Map<String, String> = emptyMap(),
)

class BookshelfViewModel(
    private val libraryVault: LibraryVault,
    private val profileRegistry: ProfileRegistry,
    private val onPurgeWorkState: suspend (WorkId) -> Unit = {},
    private val readerEngine: ReaderEngine? = null,
    private val pdfPageCountResolver: suspend (WorkId) -> Int = { 0 },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private data class LocalBookshelfOverlay(
        val isImporting: Boolean = false,
        val statusMessage: String? = null,
        val importErrorTitle: String? = null,
        val importErrorDetail: String? = null,
        val pendingDeleteWork: WorkSummary? = null,
        val statusFilter: BookshelfStatusFilter = BookshelfStatusFilter.ALL,
        val sortOption: BookshelfSortOption = BookshelfSortOption.LAST_READ,
        val batchMode: Boolean = false,
        val selectedWorkIds: Set<WorkId> = emptySet(),
        val pendingBatchDelete: Boolean = false,
        val editingWork: WorkSummary? = null,
        val isSavingMetadata: Boolean = false,
        val perspectiveTarget: WorkId? = null,
        val batchPerspectiveOpen: Boolean = false,
    )

    private val overlay = MutableStateFlow(LocalBookshelfOverlay())
    private val selectedFilter = MutableStateFlow<app.banread.model.ReadProfileId?>(null)
    private val searchQuery = MutableStateFlow("")
    private val chapterCountCache = mutableMapOf<WorkId, Int>()
    private val pdfPageCache = mutableMapOf<WorkId, Int>()
    private val chapterCountLock = Mutex()
    private val importLock = Mutex()

    private val progressByWork = MutableStateFlow<Map<WorkId, WorkProgressSnapshot>>(emptyMap())

    private val baseFlow = combine(
        libraryVault.observeWorks(),
        selectedFilter,
        searchQuery,
    ) { works, filter, query ->
        BaseSnapshot(works, filter, query)
    }

    init {
        if (readerEngine != null) {
            viewModelScope.launch {
                readerEngine.observeAllProgress()
                    .collectLatest { shards ->
                        progressByWork.value = if (shards.isEmpty()) {
                            emptyMap()
                        } else {
                            withContext(ioDispatcher) {
                                shards.associate { shard -> shard.workId to progressFor(shard) }
                            }
                        }
                    }
            }
        }
    }

    val uiState: StateFlow<BookshelfUiState> = combine(
        baseFlow,
        overlay,
        progressByWork,
    ) { base, local, progress ->
        val filtered = sortAndFilterWorks(
            works = base.works,
            filter = local.statusFilter,
            sort = local.sortOption,
            progressByWork = progress,
            profileFilter = { work -> base.filter == null || work.readProfileId == base.filter },
            query = base.query,
        )
        BookshelfUiState(
            allWorks = base.works,
            filteredWorks = filtered,
            profiles = profileRegistry.profiles,
            selectedProfileFilter = base.filter,
            searchQuery = base.query,
            isImporting = local.isImporting,
            statusMessage = local.statusMessage,
            importErrorTitle = local.importErrorTitle,
            importErrorDetail = local.importErrorDetail,
            pendingDeleteWork = local.pendingDeleteWork,
            statusFilter = local.statusFilter,
            sortOption = local.sortOption,
            progressByWork = progress,
            batchMode = local.batchMode,
            selectedWorkIds = local.selectedWorkIds,
            pendingBatchDelete = local.pendingBatchDelete,
            editingWork = local.editingWork,
            isSavingMetadata = local.isSavingMetadata,
            perspectiveTarget = local.perspectiveTarget,
            batchPerspectiveOpen = local.batchPerspectiveOpen,
            literatureSubKindHints = profileRegistry.literatureSubKindHints,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, BookshelfUiState())

    private class BaseSnapshot(
        val works: List<WorkSummary>,
        val filter: app.banread.model.ReadProfileId?,
        val query: String,
    )

    private suspend fun progressFor(shard: app.banread.model.DeviceProgressShard): WorkProgressSnapshot {
        val totalChapters = chapterCountLock.withLock {
            chapterCountCache[shard.workId] ?: try {
                libraryVault.getWorkOutline(shard.workId).bodyChapters.size.also { count ->
                    if (count > 0) chapterCountCache[shard.workId] = count
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                0
            }
        }
        val pageCount = if (shard.cursor is ReadingAnchor.PdfPage) {
            chapterCountLock.withLock {
                pdfPageCache[shard.workId] ?: try {
                    pdfPageCountResolver(shard.workId).also { count ->
                        if (count > 0) pdfPageCache[shard.workId] = count
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    0
                }
            }
        } else {
            0
        }
        return computeWorkReadingProgress(shard, totalChapters, pageCount)
    }

    private suspend fun evictProgressCache(workId: WorkId) {
        chapterCountLock.withLock {
            chapterCountCache.remove(workId)
            pdfPageCache.remove(workId)
        }
    }

    fun selectProfileFilter(filter: app.banread.model.ReadProfileId?) {
        selectedFilter.value = filter
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun updateStatusFilter(filter: BookshelfStatusFilter) {
        overlay.value = overlay.value.copy(statusFilter = filter)
    }

    fun updateSortOption(option: BookshelfSortOption) {
        overlay.value = overlay.value.copy(sortOption = option)
    }

    fun resetFilters() {
        searchQuery.value = ""
        selectedFilter.value = null
        overlay.value = overlay.value.copy(statusFilter = BookshelfStatusFilter.ALL)
    }

    fun profileDisplayName(profileId: app.banread.model.ReadProfileId?): String =
        profileRegistry.profiles.firstOrNull { it.readType == profileId }?.name ?: "通用"

    fun importLocalUri(sourceUri: String, displayName: String? = null) {
        importLocalUris(listOf(sourceUri to displayName))
    }

    fun importLocalUris(items: List<Pair<String, String?>>) {
        if (items.isEmpty()) return
        if (overlay.value.isImporting) return
        viewModelScope.launch {
            importLock.withLock {
                overlay.value = overlay.value.copy(isImporting = true)
                var successCount = 0
                var duplicateCount = 0
                var importedTitle = ""
                var duplicateTitle = ""
                val failures = mutableListOf<String>()
                var singleFailure: Throwable? = null
                try {
                    items.forEachIndexed { index, (sourceUri, displayName) ->
                        if (items.size > 1) {
                            overlay.value = overlay.value.copy(
                                statusMessage = "正在导入 ${index + 1}/${items.size}…",
                            )
                        }
                        val result = try {
                            Result.success(importItem(sourceUri, displayName))
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (failure: Throwable) {
                            Result.failure(failure)
                        }
                        result.fold(
                            onSuccess = { work ->
                                if (work.alreadyExisted) {
                                    duplicateCount++
                                    duplicateTitle = work.title
                                } else {
                                    successCount++
                                    importedTitle = work.title
                                }
                            },
                            onFailure = { failure ->
                                failures += "${displayName ?: sourceUri.substringAfterLast('/')}：" +
                                    userFacingErrorText(failure, "导入失败")
                                if (items.size == 1) singleFailure = failure
                            },
                        )
                    }
                } finally {
                    overlay.value = overlay.value.copy(isImporting = false)
                }
                val summaryParts = buildList {
                    if (successCount > 0) add("新增 $successCount 本")
                    if (duplicateCount > 0) add("跳过重复 $duplicateCount 本")
                    if (failures.isNotEmpty()) add("失败 ${failures.size} 本")
                }
                val singleMessage = when {
                    items.size != 1 || failures.isNotEmpty() -> null
                    duplicateCount == 1 -> "《$duplicateTitle》已在书架中（跳过重复导入）"
                    successCount == 1 -> "已导入《$importedTitle》"
                    else -> null
                }
                when {
                    items.size == 1 && singleFailure != null -> showImportFailure(singleFailure!!)
                    else -> overlay.value = overlay.value.copy(
                        statusMessage = singleMessage
                            ?: if (summaryParts.isEmpty()) null else "导入完成：${summaryParts.joinToString("，")}",
                        importErrorTitle = if (failures.isEmpty()) null else "部分图书导入失败",
                        importErrorDetail = failures.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                    )
                }
            }
        }
    }

    private suspend fun importItem(sourceUri: String, displayName: String?): ImportedWork {
        val name = displayName ?: sourceUri
        return when {
            name.endsWith(".bcbook", ignoreCase = true) ->
                libraryVault.ingestStudyPack(sourceUri).getOrThrow()
            name.endsWith(".zip", ignoreCase = true) -> {
                val pack = libraryVault.ingestStudyPack(sourceUri)
                pack.recoverCatching { failure ->
                    if (failure.message.orEmpty().contains("manifest.json")) {
                        libraryVault.importLocalBook(sourceUri, displayName).getOrThrow()
                    } else {
                        throw failure
                    }
                }.getOrThrow()
            }
            else -> libraryVault.importLocalBook(sourceUri, displayName).getOrThrow()
        }
    }

    private fun showImportFailure(failure: Throwable) {
        val appFailure = (failure as? AppFailureException)?.failure
        overlay.value = overlay.value.copy(
            isImporting = false,
            importErrorTitle = when (appFailure) {
                is AppFailure.UnsupportedDrmOrFormat -> "检测到 DRM 或不受支持的格式"
                else -> "导入失败"
            },
            importErrorDetail = when (appFailure) {
                is AppFailure.UnsupportedDrmOrFormat ->
                    if (appFailure.reason.contains("DRM", ignoreCase = true) ||
                        appFailure.reason.contains("KFX", ignoreCase = true) ||
                        appFailure.reason.contains("rights", ignoreCase = true) ||
                        appFailure.reason.contains("encrypt", ignoreCase = true)
                    ) {
                        "检测到 Kindle KFX / Adobe DRM 等受保护格式，伴读不会绕过 DRM。请导入无 DRM 的 EPUB、MOBI、AZW3、PDF 或 TXT。"
                    } else {
                        "不支持或损坏的图书格式。请确认文件完整后重试。"
                    }
                else -> userFacingErrorText(failure, "导入时发生未知错误")
            },
        )
    }

    fun requestDeleteWork(work: WorkSummary) {
        overlay.value = overlay.value.copy(pendingDeleteWork = work)
    }

    fun dismissDeleteDialog() {
        overlay.value = overlay.value.copy(pendingDeleteWork = null)
    }

    fun confirmDeleteWork() {
        val work = overlay.value.pendingDeleteWork ?: return
        viewModelScope.launch {
            try {
                libraryVault.deleteWork(work.workId).fold(
                    onSuccess = {
                        try {
                            onPurgeWorkState(work.workId)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            BanReadLog.w("BookshelfViewModel", "onPurgeWorkState failed workId=${work.workId.raw}", t)
                        }
                        evictProgressCache(work.workId)
                        overlay.value = overlay.value.copy(
                            statusMessage = "已移除《${work.title}》",
                            selectedWorkIds = overlay.value.selectedWorkIds - work.workId,
                        )
                    },
                    onFailure = { failure ->
                        overlay.value = overlay.value.copy(
                            statusMessage = "移除失败：${userFacingErrorText(failure, "无法移出书架")}",
                        )
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                overlay.value = overlay.value.copy(
                    statusMessage = "移除失败：${userFacingErrorText(failure, "无法移出书架")}",
                )
            } finally {
                overlay.value = overlay.value.copy(pendingDeleteWork = null)
            }
        }
    }

    fun openEditDialog(work: WorkSummary) {
        overlay.value = overlay.value.copy(editingWork = work)
    }

    fun dismissEditDialog() {
        overlay.value = overlay.value.copy(editingWork = null)
    }

    fun saveMetadata(
        title: String,
        author: String,
        clothColor: String?,
        coverSourceUri: String?,
        clearCover: Boolean,
    ) {
        val work = overlay.value.editingWork ?: return
        viewModelScope.launch {
            overlay.value = overlay.value.copy(isSavingMetadata = true)
            try {
                val result = libraryVault.updateWorkMetadata(
                    workId = work.workId,
                    title = title,
                    author = author,
                    clothColor = clothColor,
                    coverSourceUri = coverSourceUri,
                    clearCover = clearCover,
                )
                result.fold(
                    onSuccess = { updated ->
                        overlay.value = overlay.value.copy(
                            editingWork = null,
                            statusMessage = "已更新《${updated.title}》",
                        )
                    },
                    onFailure = { failure ->
                        overlay.value = overlay.value.copy(
                            importErrorTitle = "保存失败",
                            importErrorDetail = userFacingErrorText(failure, "无法保存书籍信息"),
                        )
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                overlay.value = overlay.value.copy(
                    importErrorTitle = "保存失败",
                    importErrorDetail = userFacingErrorText(failure, "无法保存书籍信息"),
                )
            } finally {
                overlay.value = overlay.value.copy(isSavingMetadata = false)
            }
        }
    }

    fun openPerspectivePicker(work: WorkSummary) {
        overlay.value = overlay.value.copy(perspectiveTarget = work.workId)
    }

    fun openBatchPerspectivePicker() {
        if (overlay.value.selectedWorkIds.isEmpty()) return
        overlay.value = overlay.value.copy(batchPerspectiveOpen = true)
    }

    fun dismissPerspectivePicker() {
        overlay.value = overlay.value.copy(perspectiveTarget = null, batchPerspectiveOpen = false)
    }

    fun overrideWorkProfile(workId: WorkId, profileId: ReadProfileId, subKind: String? = null) {
        viewModelScope.launch {
            val next = profileRegistry.profileById(profileId) ?: return@launch
            val effectiveSubKind = subKind.takeIf { profileId.raw == "literature" }
            try {
                libraryVault.overrideProfile(workId, next.readType, effectiveSubKind)
                overlay.value = overlay.value.copy(
                    statusMessage = "已切换为${next.name}视角",
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: Throwable) {
                overlay.value = overlay.value.copy(
                    importErrorTitle = "切换视角失败",
                    importErrorDetail = userFacingErrorText(failure, "无法切换阅读视角"),
                )
            } finally {
                overlay.value = overlay.value.copy(perspectiveTarget = null)
            }
        }
    }

    fun enterBatchMode() {
        overlay.value = overlay.value.copy(batchMode = true)
    }

    fun exitBatchMode() {
        overlay.value = overlay.value.copy(batchMode = false, selectedWorkIds = emptySet())
    }

    fun toggleSelectWork(workId: WorkId) {
        val current = overlay.value.selectedWorkIds
        overlay.value = overlay.value.copy(
            selectedWorkIds = if (workId in current) current - workId else current + workId,
        )
    }

    fun toggleSelectAllFiltered() {
        val current = uiState.value
        val filteredIds = current.filteredWorks.map { it.workId }.toSet()
        val allSelected = filteredIds.isNotEmpty() && current.selectedWorkIds.containsAll(filteredIds)
        overlay.value = overlay.value.copy(
            selectedWorkIds = if (allSelected) current.selectedWorkIds - filteredIds else current.selectedWorkIds + filteredIds,
        )
    }

    fun applyBatchPerspective(profileId: ReadProfileId, subKind: String? = null) {
        val state = uiState.value
        val targets = state.allWorks.filter { it.workId in state.selectedWorkIds }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val next = profileRegistry.profileById(profileId) ?: return@launch
            val effectiveSubKind = subKind.takeIf { profileId.raw == "literature" }
            var success = 0
            try {
                targets.forEach { work ->
                    try {
                        libraryVault.overrideProfile(work.workId, next.readType, effectiveSubKind)
                        success++
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        BanReadLog.w("BookshelfViewModel", "batch overrideProfile failed workId=${work.workId.raw}", t)
                    }
                }
                overlay.value = overlay.value.copy(
                    statusMessage = "已为 $success 本书切换为${next.name}视角",
                )
            } finally {
                overlay.value = overlay.value.copy(
                    selectedWorkIds = emptySet(),
                    batchPerspectiveOpen = false,
                    batchMode = false,
                )
            }
        }
    }

    fun requestBatchDelete() {
        if (overlay.value.selectedWorkIds.isEmpty()) return
        overlay.value = overlay.value.copy(pendingBatchDelete = true)
    }

    fun dismissBatchDelete() {
        overlay.value = overlay.value.copy(pendingBatchDelete = false)
    }

    fun confirmBatchDelete() {
        val ids = overlay.value.selectedWorkIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            var removed = 0
            var failed = 0
            try {
                ids.forEach { id ->
                    try {
                        libraryVault.deleteWork(id).fold(
                            onSuccess = {
                                try {
                                    onPurgeWorkState(id)
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (t: Throwable) {
                                    BanReadLog.w("BookshelfViewModel", "batch onPurgeWorkState failed workId=${id.raw}", t)
                                }
                                evictProgressCache(id)
                                removed++
                            },
                            onFailure = { failed++ },
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        failed++
                    }
                }
                overlay.value = overlay.value.copy(
                    statusMessage = if (failed > 0) {
                        "已移出 $removed 本书，$failed 本失败"
                    } else {
                        "已移出 $removed 本书"
                    },
                )
            } finally {
                overlay.value = overlay.value.copy(
                    pendingBatchDelete = false,
                    batchMode = false,
                    selectedWorkIds = emptySet(),
                )
            }
        }
    }

    fun dismissImportError() {
        overlay.value = overlay.value.copy(importErrorTitle = null, importErrorDetail = null)
    }

    fun clearStatusMessage() {
        overlay.value = overlay.value.copy(statusMessage = null)
    }

    companion object {
        fun factory(
            libraryVault: LibraryVault,
            profileRegistry: ProfileRegistry,
            onPurgeWorkState: suspend (WorkId) -> Unit = {},
            readerEngine: ReaderEngine? = null,
            pdfPageCountResolver: suspend (WorkId) -> Int = { 0 },
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return BookshelfViewModel(
                    libraryVault,
                    profileRegistry,
                    onPurgeWorkState,
                    readerEngine,
                    pdfPageCountResolver,
                ) as T
            }
        }
    }
}
