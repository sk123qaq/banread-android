package app.banread.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.app.ui.common.isEndpointFailure
import app.banread.app.ui.common.userFacingErrorText
import app.banread.app.ui.common.userFacingFailureText
import app.banread.model.BundleTransferState
import app.banread.model.DesktopBookSummary
import app.banread.model.LibraryVault
import app.banread.model.OutboxTicket
import app.banread.model.WorkId
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import app.banread.sync.CloudSyncBackend
import app.banread.sync.DefaultSyncCoordinator
import app.banread.sync.PendingSyncOpDetail
import app.banread.sync.S3R2Config
import app.banread.sync.SyncErrorCategory
import app.banread.sync.SyncStatusSnapshot
import app.banread.sync.WebDavConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DesktopCatalogFilterTab {
    ALL,
    WITH_CACHE,
    UNPULLED,
}

enum class CloudSyncCategory(val labelZh: String) {
    WEBDAV("WebDAV"),
    MAINSTREAM_DRIVE("主流网盘"),
    OBJECT_STORAGE("对象存储"),
}

data class CloudStoragePreset(
    val id: String,
    val name: String,
    val category: CloudSyncCategory,
    val backend: CloudSyncBackend,
    val defaultEndpoint: String,
    val tag: String,
    val secretHint: String,
    val defaultRegion: String = "auto",
)

object CloudStoragePresetCatalog {
    val presets: List<CloudStoragePreset> = listOf(
        CloudStoragePreset("jianguoyun", "坚果云", CloudSyncCategory.WEBDAV, CloudSyncBackend.WEBDAV, "https://dav.jianguoyun.com/dav/BanRead/", "推荐", "应用专用密码"),
        CloudStoragePreset("nextcloud", "Nextcloud", CloudSyncCategory.WEBDAV, CloudSyncBackend.WEBDAV, "https://cloud.example.com/remote.php/dav/files/user/", "自建", "密码 / 应用令牌"),
        CloudStoragePreset("nas_alist", "NAS / Alist", CloudSyncCategory.WEBDAV, CloudSyncBackend.WEBDAV, "https://nas.local:5006/banread/", "局域网", "WebDAV 密码"),
        CloudStoragePreset("webdav_custom", "自定义 WebDAV", CloudSyncCategory.WEBDAV, CloudSyncBackend.WEBDAV, "", "通用", "密码 / Token"),
        CloudStoragePreset("gdrive", "Google Drive", CloudSyncCategory.MAINSTREAM_DRIVE, CloudSyncBackend.WEBDAV, "https://your-alist.example/dav/google-drive/BanRead/", "WebDAV 桥接", "访问令牌 / 密码"),
        CloudStoragePreset("onedrive", "OneDrive", CloudSyncCategory.MAINSTREAM_DRIVE, CloudSyncBackend.WEBDAV, "https://your-alist.example/dav/onedrive/BanRead/", "WebDAV 桥接", "访问令牌 / 密码"),
        CloudStoragePreset("dropbox", "Dropbox", CloudSyncCategory.MAINSTREAM_DRIVE, CloudSyncBackend.WEBDAV, "https://your-alist.example/dav/dropbox/BanRead/", "WebDAV 桥接", "访问令牌 / 密码"),
        CloudStoragePreset("aliyundrive", "阿里云盘", CloudSyncCategory.MAINSTREAM_DRIVE, CloudSyncBackend.WEBDAV, "https://your-alist.example/dav/aliyundrive/BanRead/", "WebDAV 桥接", "访问令牌 / 密码"),
        CloudStoragePreset("baidupan", "百度网盘", CloudSyncCategory.MAINSTREAM_DRIVE, CloudSyncBackend.WEBDAV, "https://your-alist.example/dav/baidupan/BanRead/", "WebDAV 桥接", "访问令牌 / 密码"),
        CloudStoragePreset("r2", "Cloudflare R2", CloudSyncCategory.OBJECT_STORAGE, CloudSyncBackend.S3_R2, "https://<account-id>.r2.cloudflarestorage.com", "R2", "Secret Access Key", "auto"),
        CloudStoragePreset("aliyun_oss", "阿里云 OSS", CloudSyncCategory.OBJECT_STORAGE, CloudSyncBackend.S3_R2, "https://oss-cn-hangzhou.aliyuncs.com", "OSS", "AccessKey Secret", "cn-hangzhou"),
        CloudStoragePreset("s3_custom", "自定义 S3", CloudSyncCategory.OBJECT_STORAGE, CloudSyncBackend.S3_R2, "", "S3", "Secret Access Key", "us-east-1"),
    )

    fun byCategory(category: CloudSyncCategory): List<CloudStoragePreset> =
        presets.filter { it.category == category }

    fun findById(id: String): CloudStoragePreset? =
        presets.firstOrNull { it.id == id }
}

data class DesktopSyncPanelState(
    val pairUriInput: String = "",
    val isPairing: Boolean = false,
    val isCheckingHealth: Boolean = false,
    val healthStatusText: String? = null,
    val catalogDialogOpen: Boolean = false,
    val catalogQuery: String = "",
    val catalogOnlyWithCache: Boolean = false,
    val isLoadingCatalog: Boolean = false,
    val catalogBooks: List<DesktopBookSummary> = emptyList(),
    val outboxTickets: List<OutboxTicket> = emptyList(),
    val isPullingBundles: Boolean = false,
    val pullingStatusText: String? = null,
    val cloudConfigDialogOpen: Boolean = false,
    val selectedCloudBackend: CloudSyncBackend = CloudSyncBackend.NONE,
    val webDavUrlInput: String = "",
    val webDavUserInput: String = "",
    val webDavSecretInput: String = "",
    val webDavUseBearer: Boolean = false,
    val s3EndpointInput: String = "",
    val s3BucketInput: String = "",
    val s3RegionInput: String = "auto",
    val s3AccessKeyInput: String = "",
    val s3SecretKeyInput: String = "",
    val isSyncingAll: Boolean = false,
    val catalogFilterTab: DesktopCatalogFilterTab = DesktopCatalogFilterTab.ALL,
    val selectedCatalogWorkIds: Set<WorkId> = emptySet(),
    val selectedCloudCategory: CloudSyncCategory = CloudSyncCategory.WEBDAV,
    val selectedCloudPresetId: String = "jianguoyun",
    /** 云端配置的字段级校验错误；键见 [CloudConfigFieldKeys]。 */
    val cloudConfigFieldErrors: Map<String, String> = emptyMap(),
    val updatingCacheWorkIds: Set<WorkId> = emptySet(),
    val cloudTestState: CloudTestBannerState = CloudTestBannerState.Idle,
    val pendingSyncDetails: List<PendingSyncOpDetail> = emptyList(),
    val retryingOpIds: Set<String> = emptySet(),
)

sealed interface CloudTestBannerState {
    data object Idle : CloudTestBannerState
    data object Testing : CloudTestBannerState
    data class Success(val message: String) : CloudTestBannerState
    data class AuthFailed(val message: String) : CloudTestBannerState
    data class NetworkFailed(val message: String) : CloudTestBannerState
}

internal object CloudConfigFieldKeys {
    const val WEBDAV_URL = "webdavUrl"
    const val WEBDAV_SECRET = "webdavSecret"
    const val S3_ENDPOINT = "s3Endpoint"
    const val S3_BUCKET = "s3Bucket"
    const val S3_ACCESS_KEY = "s3AccessKey"
    const val S3_SECRET = "s3Secret"
}

internal fun cloudBackendFor(category: CloudSyncCategory): CloudSyncBackend = when (category) {
    CloudSyncCategory.WEBDAV, CloudSyncCategory.MAINSTREAM_DRIVE -> CloudSyncBackend.WEBDAV
    CloudSyncCategory.OBJECT_STORAGE -> CloudSyncBackend.S3_R2
}

/**
 * 已保存的密钥只属于当时那个 backend：切到另一类后端时不能沿用，
 * 否则校验会漏掉必填的 secret，直到同步时才失败。
 */
internal fun hasStoredSecretFor(category: CloudSyncCategory, status: SyncStatusSnapshot?): Boolean =
    status != null && status.hasCloudSecret && status.cloudBackend == cloudBackendFor(category)

data class SyncSettingsUiState(
    val syncStatus: SyncStatusSnapshot? = null,
    val desktopSync: DesktopSyncPanelState = DesktopSyncPanelState(),
    val localWorkIds: Set<WorkId> = emptySet(),
    val workTitlesById: Map<WorkId, String> = emptyMap(),
    val snackbarMessage: String? = null,
)

class SyncSettingsViewModel(
    private val syncCoordinator: DefaultSyncCoordinator? = null,
    private val libraryVault: LibraryVault? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SyncSettingsUiState())
    val uiState: StateFlow<SyncSettingsUiState> = _uiState.asStateFlow()

    init {
        if (libraryVault != null) {
            viewModelScope.launch {
                libraryVault.observeWorks().collect { works ->
                    _uiState.update { state ->
                        state.copy(
                            localWorkIds = works.map { it.workId }.toSet(),
                            workTitlesById = works.associate { it.workId to it.title },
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
        val (syncSnap, pendingDetails, works) = withContext(ioDispatcher) {
            val sync = runCatchingCancellable { syncCoordinator?.getSyncStatus() }
                .logFailure("SyncSettingsViewModel", "getSyncStatus")
                .getOrNull()
            val pending = runCatchingCancellable { syncCoordinator?.listPendingSyncDetails().orEmpty() }
                .logFailure("SyncSettingsViewModel", "listPendingSyncDetails")
                .getOrDefault(emptyList())
            val workList = runCatchingCancellable { libraryVault?.observeWorks()?.firstOrNull().orEmpty() }
                .logFailure("SyncSettingsViewModel", "observeWorks")
                .getOrDefault(emptyList())
            Triple(sync, pending, workList)
        }
        _uiState.update { state ->
            val curDesktop = state.desktopSync
            val nextDesktop = if (syncSnap != null) {
                curDesktop.copy(
                    selectedCloudBackend = syncSnap.cloudBackend,
                    webDavUrlInput = curDesktop.webDavUrlInput.ifBlank { syncSnap.webDavConfig?.baseUrl.orEmpty() },
                    webDavUserInput = curDesktop.webDavUserInput.ifBlank { syncSnap.webDavConfig?.username.orEmpty() },
                    webDavUseBearer = syncSnap.webDavConfig?.useBearerAuth ?: curDesktop.webDavUseBearer,
                    s3EndpointInput = curDesktop.s3EndpointInput.ifBlank { syncSnap.s3R2Config?.endpointUrl.orEmpty() },
                    s3BucketInput = curDesktop.s3BucketInput.ifBlank { syncSnap.s3R2Config?.bucket.orEmpty() },
                    s3RegionInput = curDesktop.s3RegionInput.ifBlank { syncSnap.s3R2Config?.region ?: "auto" },
                    s3AccessKeyInput = curDesktop.s3AccessKeyInput.ifBlank { syncSnap.s3R2Config?.accessKeyId.orEmpty() },
                    pendingSyncDetails = pendingDetails,
                )
            } else {
                curDesktop.copy(pendingSyncDetails = pendingDetails)
            }
            state.copy(
                syncStatus = syncSnap,
                desktopSync = nextDesktop,
                localWorkIds = if (works.isNotEmpty()) works.map { it.workId }.toSet() else state.localWorkIds,
                workTitlesById = if (works.isNotEmpty()) works.associate { it.workId to it.title } else state.workTitlesById,
            )
        }
    }

    fun clearSnackbarMessage() {
        _uiState.value = _uiState.value.copy(snackbarMessage = null)
    }

    fun updatePairUriInput(value: String) {
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(pairUriInput = value),
        )
    }

    fun pairFromIncomingUri(uri: String) {
        val clean = uri.trim()
        if (clean.startsWith("bc-pair://", ignoreCase = true)) {
            updatePairUriInput(clean)
            pairDesktop()
        }
    }

    fun pairDesktop() {
        val coord = syncCoordinator ?: return
        val raw = _uiState.value.desktopSync.pairUriInput.trim()
        if (raw.isEmpty()) {
            _uiState.value = _uiState.value.copy(snackbarMessage = "请先粘贴 bc-pair://v1?... 配对链接")
            return
        }
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(desktopSync = state.desktopSync.copy(isPairing = true))
            }
            val outcome = withContext(ioDispatcher) {
                coord.pairDesktopViaQr(raw).map { info ->
                    val snap = coord.getSyncStatus()
                    val healthy = coord.checkDesktopHealth().getOrNull()
                    Triple(info, snap, healthy)
                }
            }
            outcome.fold(
                onSuccess = { (info, snap, healthy) ->
                    _uiState.update { state ->
                        state.copy(
                            syncStatus = snap.copy(desktop = snap.desktop.copy(isReachable = healthy)),
                            desktopSync = state.desktopSync.copy(
                                isPairing = false,
                                pairUriInput = "",
                                healthStatusText = when (healthy) {
                                    true -> "桌面网关在线 (${info.baseUrl})"
                                    false -> "桌面网关返回异常"
                                    null -> "已配对（暂未连上 ${info.baseUrl}）"
                                },
                            ),
                            snackbarMessage = "已配对桌面网关：${info.baseUrl}",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            desktopSync = state.desktopSync.copy(isPairing = false),
                            snackbarMessage = "配对失败：${userFacingErrorText(err, "无效的配对二维码")}",
                        )
                    }
                },
            )
        }
    }

    fun unpairDesktop() {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            withContext(ioDispatcher) { coord.unpairDesktop() }
            refreshInternal()
            _uiState.update { state ->
                state.copy(
                    desktopSync = state.desktopSync.copy(healthStatusText = null),
                    snackbarMessage = "已解除桌面网关配对",
                )
            }
        }
    }

    fun checkDesktopHealth() {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(desktopSync = state.desktopSync.copy(isCheckingHealth = true))
            }
            val result = withContext(ioDispatcher) {
                coord.checkDesktopHealth().map { ok -> ok to coord.getSyncStatus() }
            }
            val fallbackSnap = if (result.isFailure) withContext(ioDispatcher) { coord.getSyncStatus() } else null
            result.fold(
                onSuccess = { (ok, snap) ->
                    _uiState.update { state ->
                        state.copy(
                            syncStatus = snap.copy(desktop = snap.desktop.copy(isReachable = ok)),
                            desktopSync = state.desktopSync.copy(
                                isCheckingHealth = false,
                                healthStatusText = if (ok) "连接正常 · /api/mobile/v1/health OK" else "网关未就绪",
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    val snap = fallbackSnap!!
                    _uiState.update { state ->
                        state.copy(
                            syncStatus = snap.copy(desktop = snap.desktop.copy(isReachable = false)),
                            desktopSync = state.desktopSync.copy(
                                isCheckingHealth = false,
                                healthStatusText = "离线：${userFacingErrorText(err, "无法连接")}",
                            ),
                        )
                    }
                },
            )
        }
    }

    fun openDesktopCatalogDialog() {
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(catalogDialogOpen = true),
        )
        loadDesktopCatalog()
    }

    fun dismissDesktopCatalogDialog() {
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(catalogDialogOpen = false),
        )
    }

    fun updateDesktopCatalogQuery(query: String) {
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(catalogQuery = query),
        )
    }

    fun toggleDesktopCatalogOnlyWithCache(onlyWithCache: Boolean) {
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(catalogOnlyWithCache = onlyWithCache),
        )
        loadDesktopCatalog()
    }

    fun loadDesktopCatalog() {
        val coord = syncCoordinator ?: return
        val cur = _uiState.value.desktopSync
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(desktopSync = state.desktopSync.copy(isLoadingCatalog = true))
            }
            val result = withContext(ioDispatcher) {
                coord.fetchDesktopCatalog(
                    query = cur.catalogQuery.takeIf { it.isNotBlank() },
                    onlyWithCache = cur.catalogOnlyWithCache,
                )
            }
            result.fold(
                onSuccess = { books ->
                    _uiState.update { state ->
                        state.copy(
                            desktopSync = state.desktopSync.copy(
                                isLoadingCatalog = false,
                                catalogBooks = books,
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            desktopSync = state.desktopSync.copy(isLoadingCatalog = false),
                            snackbarMessage = "拉取桌面书目失败：${userFacingErrorText(err, "请检查配对与网络")}",
                        )
                    }
                },
            )
        }
    }

    fun pullDesktopOutbox() {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    desktopSync = state.desktopSync.copy(
                        isPullingBundles = true,
                        pullingStatusText = "正在查询桌面待接收队列…",
                    ),
                )
            }
            val result = withContext(ioDispatcher) { coord.fetchDesktopOutbox() }
            result.fold(
                onSuccess = { tickets ->
                    if (tickets.isEmpty()) {
                        _uiState.update { state ->
                            state.copy(
                                desktopSync = state.desktopSync.copy(
                                    isPullingBundles = false,
                                    outboxTickets = emptyList(),
                                    pullingStatusText = "待接收队列为空",
                                ),
                                snackbarMessage = "桌面待接收队列为空",
                            )
                        }
                    } else {
                        _uiState.update { state ->
                            state.copy(desktopSync = state.desktopSync.copy(outboxTickets = tickets))
                        }
                        pullStudyPackList(tickets.map { it.uid })
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            desktopSync = state.desktopSync.copy(
                                isPullingBundles = false,
                                pullingStatusText = "拉取 Outbox 失败：${userFacingErrorText(err, "离线")}",
                            ),
                        )
                    }
                },
            )
        }
    }

    fun setDesktopCatalogFilterTab(tab: DesktopCatalogFilterTab) {
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(catalogFilterTab = tab),
        )
    }

    fun toggleCatalogBookSelection(workId: WorkId) {
        val cur = _uiState.value.desktopSync.selectedCatalogWorkIds
        val next = if (workId in cur) cur - workId else cur + workId
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(selectedCatalogWorkIds = next),
        )
    }

    fun selectAllCatalogBooks(visibleIds: List<WorkId>) {
        if (visibleIds.isEmpty()) return
        val next = _uiState.value.desktopSync.selectedCatalogWorkIds + visibleIds
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(selectedCatalogWorkIds = next),
        )
    }

    fun deselectAllCatalogBooks(visibleIds: List<WorkId>) {
        if (visibleIds.isEmpty()) return
        val next = _uiState.value.desktopSync.selectedCatalogWorkIds - visibleIds.toSet()
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(selectedCatalogWorkIds = next),
        )
    }

    fun pullSelectedStudyPacks(workIds: List<WorkId>) {
        if (workIds.isEmpty()) return
        viewModelScope.launch {
            pullStudyPackList(workIds)
            _uiState.update { state ->
                state.copy(
                    desktopSync = state.desktopSync.copy(
                        selectedCatalogWorkIds = state.desktopSync.selectedCatalogWorkIds - workIds.toSet(),
                    ),
                )
            }
        }
    }

    fun refreshDesktopOutboxPreview() {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            val result = withContext(ioDispatcher) { coord.fetchDesktopOutbox() }
            result.fold(
                onSuccess = { tickets ->
                    _uiState.update { state ->
                        state.copy(desktopSync = state.desktopSync.copy(outboxTickets = tickets))
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            snackbarMessage = "刷新待拉取队列失败：${userFacingErrorText(err, "网络不可达")}",
                        )
                    }
                },
            )
        }
    }

    fun pullSingleStudyPack(workId: WorkId) {
        viewModelScope.launch {
            pullStudyPackList(listOf(workId))
            _uiState.update { state ->
                state.copy(
                    desktopSync = state.desktopSync.copy(
                        selectedCatalogWorkIds = state.desktopSync.selectedCatalogWorkIds - workId,
                    ),
                )
            }
        }
    }

    fun updateDesktopCompanionCache(workId: WorkId) {
        val cur = _uiState.value.desktopSync
        if (workId in cur.updatingCacheWorkIds) return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    desktopSync = state.desktopSync.copy(
                        updatingCacheWorkIds = state.desktopSync.updatingCacheWorkIds + workId,
                    ),
                )
            }
            pullStudyPackList(listOf(workId))
            _uiState.update { state ->
                state.copy(
                    desktopSync = state.desktopSync.copy(
                        updatingCacheWorkIds = state.desktopSync.updatingCacheWorkIds - workId,
                    ),
                )
            }
        }
    }

    private suspend fun pullStudyPackList(workIds: List<WorkId>) {
        val coord = syncCoordinator ?: return
        _uiState.update { state ->
            state.copy(
                desktopSync = state.desktopSync.copy(
                    isPullingBundles = true,
                    pullingStatusText = "准备拉取 ${workIds.size} 本 .bcbook…",
                ),
            )
        }
        var ingestedCount = 0
        var lastError: String? = null
        coord.pullStudyPacks(workIds).flowOn(ioDispatcher).collect { state ->
            when (state) {
                is BundleTransferState.Downloading -> {
                    val kb = maxOf(1L, state.bytesReceived / 1024L)
                    _uiState.update { cur ->
                        cur.copy(
                            desktopSync = cur.desktopSync.copy(
                                pullingStatusText = "下载 ${state.workId.raw}：已接收 ${kb} KB…",
                            ),
                        )
                    }
                }
                is BundleTransferState.Ingested -> {
                    ingestedCount++
                    _uiState.update { cur ->
                        cur.copy(
                            desktopSync = cur.desktopSync.copy(
                                pullingStatusText = "已入库并核销 ${state.workId.raw} ($ingestedCount/${workIds.size})",
                            ),
                        )
                    }
                }
                is BundleTransferState.Failed -> {
                    lastError = userFacingFailureText(state.failure, "同步失败")
                }
            }
        }
        refreshInternal()
        val finalMsg = if (lastError != null) {
            "部分拉取中断（已入库 $ingestedCount/${workIds.size}）：$lastError"
        } else {
            "已完成拉取并核销 $ingestedCount 本伴读包"
        }
        _uiState.update { state ->
            state.copy(
                desktopSync = state.desktopSync.copy(
                    isPullingBundles = false,
                    pullingStatusText = finalMsg,
                ),
                snackbarMessage = finalMsg,
            )
        }
    }

    fun openCloudConfigDialog() {
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(cloudConfigDialogOpen = true),
        )
    }

    fun dismissCloudConfigDialog() {
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(cloudConfigDialogOpen = false),
        )
    }

    fun updateCloudConfigFields(transform: (DesktopSyncPanelState) -> DesktopSyncPanelState) {
        _uiState.value = _uiState.value.copy(
            desktopSync = transform(_uiState.value.desktopSync).copy(
                cloudConfigFieldErrors = emptyMap(),
                cloudTestState = CloudTestBannerState.Idle,
            ),
        )
    }

    fun selectCloudCategory(category: CloudSyncCategory) {
        val firstPreset = CloudStoragePresetCatalog.byCategory(category).firstOrNull()
        val cur = _uiState.value.desktopSync
        val nextBackend = cloudBackendFor(category)
        _uiState.value = _uiState.value.copy(
            desktopSync = cur.copy(
                selectedCloudCategory = category,
                selectedCloudPresetId = firstPreset?.id ?: cur.selectedCloudPresetId,
                selectedCloudBackend = nextBackend,
                cloudConfigFieldErrors = emptyMap(),
                cloudTestState = CloudTestBannerState.Idle,
                webDavUrlInput = if (nextBackend == CloudSyncBackend.WEBDAV && cur.webDavUrlInput.isBlank()) {
                    firstPreset?.defaultEndpoint.orEmpty()
                } else {
                    cur.webDavUrlInput
                },
                s3EndpointInput = if (nextBackend == CloudSyncBackend.S3_R2 && cur.s3EndpointInput.isBlank()) {
                    firstPreset?.defaultEndpoint.orEmpty()
                } else {
                    cur.s3EndpointInput
                },
            ),
        )
    }

    fun applyCloudStoragePreset(presetId: String) {
        val preset = CloudStoragePresetCatalog.findById(presetId) ?: return
        val cur = _uiState.value.desktopSync
        _uiState.value = _uiState.value.copy(
            desktopSync = cur.copy(
                selectedCloudCategory = preset.category,
                selectedCloudPresetId = preset.id,
                selectedCloudBackend = preset.backend,
                cloudConfigFieldErrors = emptyMap(),
                cloudTestState = CloudTestBannerState.Idle,
                webDavUrlInput = if (preset.backend == CloudSyncBackend.WEBDAV) preset.defaultEndpoint else cur.webDavUrlInput,
                s3EndpointInput = if (preset.backend == CloudSyncBackend.S3_R2) preset.defaultEndpoint else cur.s3EndpointInput,
                s3RegionInput = if (preset.backend == CloudSyncBackend.S3_R2) preset.defaultRegion else cur.s3RegionInput,
            ),
        )
    }

    fun openCloudSyncPage() {
        val snap = _uiState.value.syncStatus
        val cur = _uiState.value.desktopSync
        val targetCategory = when (snap?.cloudBackend) {
            CloudSyncBackend.S3_R2 -> CloudSyncCategory.OBJECT_STORAGE
            CloudSyncBackend.WEBDAV ->
                if (cur.selectedCloudCategory == CloudSyncCategory.OBJECT_STORAGE) {
                    CloudSyncCategory.WEBDAV
                } else {
                    cur.selectedCloudCategory
                }
            else -> cur.selectedCloudCategory
        }
        val targetPresetId = if (targetCategory == cur.selectedCloudCategory) {
            cur.selectedCloudPresetId
        } else {
            when (targetCategory) {
                CloudSyncCategory.OBJECT_STORAGE ->
                    inferCloudStoragePresetId(snap?.s3R2Config?.endpointUrl.orEmpty())
                        ?: CloudStoragePresetCatalog.byCategory(targetCategory).first().id
                else -> CloudStoragePresetCatalog.byCategory(targetCategory).first().id
            }
        }
        _uiState.value = _uiState.value.copy(
            desktopSync = cur.copy(
                selectedCloudCategory = targetCategory,
                selectedCloudPresetId = targetPresetId,
            ),
        )
    }

    private fun inferCloudStoragePresetId(endpoint: String): String? {
        val host = endpoint.substringAfter("://").substringBefore('/').lowercase()
        return when {
            host.endsWith(".r2.cloudflarestorage.com") -> "r2"
            host.contains("aliyuncs.com") -> "aliyun_oss"
            else -> null
        }
    }

    fun disableCloudSyncNow() {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            runCatchingCancellable { withContext(ioDispatcher) { coord.disableCloudSync() } }
                .logFailure("SyncSettingsViewModel", "disableCloudSync")
                .onSuccess {
                refreshInternal()
                _uiState.update { state ->
                    state.copy(
                        desktopSync = state.desktopSync.copy(
                            selectedCloudBackend = CloudSyncBackend.NONE,
                            cloudTestState = CloudTestBannerState.Idle,
                        ),
                        snackbarMessage = "已关闭云端同步",
                    )
                }
            }
        }
    }

    fun saveCloudConfigAndSync() {
        val cfg = _uiState.value.desktopSync
        persistCloudConfig(backend = cloudBackendFor(cfg.selectedCloudCategory), syncAfter = true)
    }

    fun saveCloudShardConfig() {
        val cfg = _uiState.value.desktopSync
        persistCloudConfig(backend = cfg.selectedCloudBackend, syncAfter = false)
    }

    private sealed interface CloudConfigDraft {
        data object None : CloudConfigDraft
        data class WebDav(val config: WebDavConfig, val rawSecret: String?) : CloudConfigDraft
        data class S3R2(val config: S3R2Config, val rawSecretKey: String?) : CloudConfigDraft
    }

    private fun buildCloudDraft(cfg: DesktopSyncPanelState, backend: CloudSyncBackend): CloudConfigDraft =
        when (backend) {
            CloudSyncBackend.NONE -> CloudConfigDraft.None
            CloudSyncBackend.WEBDAV -> CloudConfigDraft.WebDav(
                config = WebDavConfig(
                    baseUrl = cfg.webDavUrlInput,
                    username = cfg.webDavUserInput.trim(),
                    useBearerAuth = cfg.webDavUseBearer,
                ),
                rawSecret = cfg.webDavSecretInput.takeIf { it.isNotBlank() },
            )
            CloudSyncBackend.S3_R2 -> CloudConfigDraft.S3R2(
                config = S3R2Config(
                    endpointUrl = cfg.s3EndpointInput,
                    bucket = cfg.s3BucketInput,
                    region = cfg.s3RegionInput.ifBlank { "auto" },
                    accessKeyId = cfg.s3AccessKeyInput,
                ),
                rawSecretKey = cfg.s3SecretKeyInput.takeIf { it.isNotBlank() },
            )
        }

    private fun persistCloudConfig(backend: CloudSyncBackend, syncAfter: Boolean) {
        val coord = syncCoordinator ?: return
        val cfg = _uiState.value.desktopSync
        val fieldErrors = validateCloudConfig(cfg)
        if (fieldErrors.isNotEmpty()) {
            _uiState.update { state ->
                state.copy(desktopSync = state.desktopSync.copy(cloudConfigFieldErrors = fieldErrors))
            }
            return
        }
        val draft = buildCloudDraft(cfg, backend)
        viewModelScope.launch {
            runCatchingCancellable {
                withContext(ioDispatcher) {
                    when (draft) {
                        CloudConfigDraft.None -> coord.disableCloudSync()
                        is CloudConfigDraft.WebDav -> coord.configureWebDav(draft.config, rawSecret = draft.rawSecret)
                        is CloudConfigDraft.S3R2 -> coord.configureS3R2(draft.config, rawSecretAccessKey = draft.rawSecretKey)
                    }
                }
            }.logFailure("SyncSettingsViewModel", "persistCloudConfig backend=${backend.name}").onSuccess {
                refreshInternal()
                _uiState.update { state ->
                    state.copy(
                        desktopSync = state.desktopSync.copy(
                            selectedCloudBackend = backend,
                            cloudConfigDialogOpen = false,
                            cloudConfigFieldErrors = emptyMap(),
                            webDavSecretInput = "",
                            s3SecretKeyInput = "",
                        ),
                        snackbarMessage = if (syncAfter) state.snackbarMessage else "云端分片配置已加密保存",
                    )
                }
                if (syncAfter) syncAllBooksNow()
            }.onFailure { err ->
                showCloudSaveFailure(err, backend)
            }
        }
    }

    /** 必填项按表单顺序校验；地址格式由 coordinator 在必填齐全后校验。 */
    private fun validateCloudConfig(cfg: DesktopSyncPanelState): Map<String, String> {
        val errors = linkedMapOf<String, String>()
        val hasStoredSecret = hasStoredSecretFor(cfg.selectedCloudCategory, _uiState.value.syncStatus)
        when (cfg.selectedCloudCategory) {
            CloudSyncCategory.OBJECT_STORAGE -> {
                if (cfg.s3EndpointInput.isBlank()) {
                    errors[CloudConfigFieldKeys.S3_ENDPOINT] = "请填写 Endpoint"
                }
                if (cfg.s3BucketInput.isBlank()) {
                    errors[CloudConfigFieldKeys.S3_BUCKET] = "请填写 Bucket"
                }
                if (cfg.s3AccessKeyInput.isBlank()) {
                    errors[CloudConfigFieldKeys.S3_ACCESS_KEY] = "请填写 Access Key"
                }
                if (!hasStoredSecret && cfg.s3SecretKeyInput.isBlank()) {
                    errors[CloudConfigFieldKeys.S3_SECRET] = "请填写 Secret Key"
                }
            }
            CloudSyncCategory.WEBDAV, CloudSyncCategory.MAINSTREAM_DRIVE -> {
                if (cfg.webDavUrlInput.isBlank()) {
                    errors[CloudConfigFieldKeys.WEBDAV_URL] = "请填写 WebDAV 地址"
                }
                if (!hasStoredSecret && cfg.webDavSecretInput.isBlank()) {
                    errors[CloudConfigFieldKeys.WEBDAV_SECRET] = "请填写密码或令牌"
                }
            }
        }
        return errors
    }

    private fun showCloudSaveFailure(err: Throwable, backend: CloudSyncBackend) {
        val endpointField = when (backend) {
            CloudSyncBackend.WEBDAV -> CloudConfigFieldKeys.WEBDAV_URL
            CloudSyncBackend.S3_R2 -> CloudConfigFieldKeys.S3_ENDPOINT
            CloudSyncBackend.NONE -> null
        }
        val fieldErrors = if (endpointField != null && isEndpointFailure(err)) {
            mapOf(endpointField to userFacingErrorText(err, "请检查地址"))
        } else {
            emptyMap()
        }
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(cloudConfigFieldErrors = fieldErrors),
            snackbarMessage = if (fieldErrors.isEmpty()) {
                "保存失败：${userFacingErrorText(err, "请检查配置")}"
            } else {
                null
            },
        )
    }

    fun testCloudConnection() {
        val coord = syncCoordinator ?: return
        val cfg = _uiState.value.desktopSync
        val fieldErrors = validateCloudConfig(cfg)
        if (fieldErrors.isNotEmpty()) {
            _uiState.value = _uiState.value.copy(
                desktopSync = cfg.copy(
                    cloudConfigFieldErrors = fieldErrors,
                    cloudTestState = CloudTestBannerState.AuthFailed("请先补全标红的必填配置项"),
                ),
            )
            return
        }
        val backend = cloudBackendFor(cfg.selectedCloudCategory)
        if (backend == CloudSyncBackend.NONE) return
        val draft = buildCloudDraft(cfg, backend)
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    desktopSync = state.desktopSync.copy(
                        cloudConfigFieldErrors = emptyMap(),
                        cloudTestState = CloudTestBannerState.Testing,
                    ),
                )
            }
            val result = withContext(ioDispatcher) {
                when (draft) {
                    is CloudConfigDraft.WebDav -> coord.testWebDavConnection(
                        config = draft.config,
                        rawSecret = draft.rawSecret,
                    )
                    is CloudConfigDraft.S3R2 -> coord.testS3R2Connection(
                        config = draft.config,
                        rawSecretAccessKey = draft.rawSecretKey,
                    )
                    CloudConfigDraft.None -> error("unreachable")
                }
            }
            val banner = when {
                result.ok -> CloudTestBannerState.Success(result.message)
                result.errorCategory == SyncErrorCategory.AUTH_ERROR ->
                    CloudTestBannerState.AuthFailed(result.message)
                else -> CloudTestBannerState.NetworkFailed(result.message)
            }
            _uiState.update { state ->
                state.copy(desktopSync = state.desktopSync.copy(cloudTestState = banner))
            }
        }
    }

    fun refreshPendingSyncDetails() {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            val (snap, details) = withContext(ioDispatcher) {
                runCatchingCancellable { coord.getSyncStatus() }
                    .logFailure("SyncSettingsViewModel", "refreshPendingSyncDetails getSyncStatus")
                    .getOrNull() to coord.listPendingSyncDetails()
            }
            _uiState.update { state ->
                state.copy(
                    syncStatus = snap ?: state.syncStatus,
                    desktopSync = state.desktopSync.copy(pendingSyncDetails = details),
                )
            }
        }
    }

    fun retryPendingSyncOp(opId: String) {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    desktopSync = state.desktopSync.copy(
                        retryingOpIds = state.desktopSync.retryingOpIds + opId,
                    ),
                )
            }
            val (res, snap, details) = withContext(ioDispatcher) {
                val r = coord.retryPendingOp(opId)
                val s = runCatchingCancellable { coord.getSyncStatus() }
                    .logFailure("SyncSettingsViewModel", "retryPendingSyncOp getSyncStatus")
                    .getOrNull()
                val d = coord.listPendingSyncDetails()
                Triple(r, s, d)
            }
            _uiState.update { state ->
                state.copy(
                    syncStatus = snap ?: state.syncStatus,
                    desktopSync = state.desktopSync.copy(
                        retryingOpIds = state.desktopSync.retryingOpIds - opId,
                        pendingSyncDetails = details,
                    ),
                    snackbarMessage = if (res.isSuccess) {
                        "已重传并清除该待重试项"
                    } else {
                        "重试失败：${userFacingErrorText(res.exceptionOrNull()!!, "请检查网络或鉴权")}"
                    },
                )
            }
        }
    }

    fun clearPendingSyncQueue() {
        val coord = syncCoordinator ?: return
        viewModelScope.launch {
            val snap = withContext(ioDispatcher) {
                coord.clearPendingQueue()
                runCatchingCancellable { coord.getSyncStatus() }
                    .logFailure("SyncSettingsViewModel", "clearPendingSyncQueue getSyncStatus")
                    .getOrNull()
            }
            _uiState.update { state ->
                state.copy(
                    syncStatus = snap ?: state.syncStatus,
                    desktopSync = state.desktopSync.copy(pendingSyncDetails = emptyList()),
                    snackbarMessage = "已清空待重试同步队列",
                )
            }
        }
    }

    fun syncAllBooksNow() {
        val coord = syncCoordinator ?: return
        val vault = libraryVault ?: return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(desktopSync = state.desktopSync.copy(isSyncingAll = true))
            }
            val (synced, queued, snap, pendingDetails) = withContext(ioDispatcher) {
                coord.flushPendingQueue()
                val works = vault.listWorks()
                var okCount = 0
                var queuedCount = 0
                for (w in works) {
                    val res = coord.reconcileWork(w.workId)
                    if (res.isSuccess) okCount++ else queuedCount++
                }
                val status = coord.getSyncStatus()
                val details = coord.listPendingSyncDetails()
                SyncAllResult(okCount, queuedCount, status, details)
            }
            _uiState.update { state ->
                state.copy(
                    syncStatus = snap,
                    desktopSync = state.desktopSync.copy(
                        isSyncingAll = false,
                        pendingSyncDetails = pendingDetails,
                    ),
                    snackbarMessage = if (queued == 0) {
                        "已完成 $synced 本书分片同步"
                    } else {
                        "已同步 $synced 本，$queued 本已加入联网自动重试队列"
                    },
                )
            }
        }
    }

    private data class SyncAllResult(
        val synced: Int,
        val queued: Int,
        val snap: SyncStatusSnapshot,
        val pendingDetails: List<PendingSyncOpDetail>,
    )

    companion object {
        fun factory(
            syncCoordinator: DefaultSyncCoordinator?,
            libraryVault: LibraryVault?,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SyncSettingsViewModel(
                    syncCoordinator = syncCoordinator,
                    libraryVault = libraryVault,
                ) as T
        }
    }
}
