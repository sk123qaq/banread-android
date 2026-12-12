package app.banread.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.app.data.AppPreferencesPort
import app.banread.model.AiRuntime
import app.banread.model.ApiKeyDraft
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.BundleTransferState
import app.banread.model.CompanionCacheStats
import app.banread.model.CompanionEngine
import app.banread.model.DeletedProviderSnapshot
import app.banread.model.DesktopBookSummary
import app.banread.model.DiscoveredModel
import app.banread.model.EndpointUrlPolicy
import app.banread.model.LibraryVault
import app.banread.model.MaskedSecret
import app.banread.model.OutboxTicket
import app.banread.model.ProviderCapabilities
import app.banread.model.ProviderConfig
import app.banread.model.ProviderKind
import app.banread.model.ProviderPreset
import app.banread.model.ProviderPresetCatalog
import app.banread.model.ProviderPresetGroup
import app.banread.model.ProviderSummary
import app.banread.model.ReaderEngine
import app.banread.model.ReaderTheme
import app.banread.model.TextAlignment
import app.banread.model.ThinkingLevel
import app.banread.model.WorkId
import app.banread.model.WorkSummary
import app.banread.model.resolveModelsEndpoint
import app.banread.reader.FontManager
import app.banread.reader.RegisteredFont
import app.banread.sync.CloudSyncBackend
import app.banread.sync.DefaultSyncCoordinator
import app.banread.sync.LanShareSession
import app.banread.sync.PendingSyncOpDetail
import app.banread.sync.S3R2Config
import app.banread.sync.ShareChannel
import app.banread.sync.ShareCoordinator
import app.banread.sync.ShareManifest
import app.banread.sync.SharePreview
import app.banread.sync.ShareScopeSelection
import app.banread.sync.SyncErrorCategory
import app.banread.sync.SyncStatusSnapshot
import app.banread.sync.WebDavConfig
import app.banread.app.ui.common.userFacingErrorText
import app.banread.app.ui.common.userFacingFailureText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.util.UUID

data class ByokEditorState(
    val isOpen: Boolean = false,
    val editingProviderId: String? = null,
    val selectedPresetId: String = "deepseek",
    val kind: ProviderKind = ProviderKind.OPENAI_COMPAT,
    val endpoint: String = "https://api.deepseek.com/v1",
    val apiKeyInput: ApiKeyDraft = ApiKeyDraft.Empty,
    val apiKeyVisible: Boolean = false,
    val existingKey: MaskedSecret = MaskedSecret.notConfigured(),
    val modelId: String = "deepseek-reasoner",
    val displayName: String = "DeepSeek Reasoner",
    val thinkingLevel: ThinkingLevel = ThinkingLevel.HIGH,
    val supportsVision: Boolean = false,
    val isDefaultCompanion: Boolean = false,
    val isDefaultVision: Boolean = false,
    val requiresApiKey: Boolean = true,
    val isFetchingModels: Boolean = false,
    val discoveredModels: List<DiscoveredModel> = emptyList(),
    val modelFilterQuery: String = "",
    val fetchStatusMessage: String? = null,
    val fetchErrorMessage: String? = null,
    val validationError: String? = null,
    val isSaving: Boolean = false,
) {
    val isEditMode: Boolean get() = editingProviderId != null

    val hasExistingStoredKey: Boolean get() = existingKey.isConfigured

    val modelsEndpointPreview: String
        get() = "模型查询：GET ${resolveModelsEndpoint(kind, endpoint.ifBlank { "https://api.openai.com/v1" })}"

    val thinkingMappingHint: String
        get() = when (kind) {
            ProviderKind.OPENAI_COMPAT -> "OpenAI / OpenCode 映射 → reasoning_effort"
            ProviderKind.GEMINI -> "Gemini 映射 → generationConfig.thinkingConfig"
            ProviderKind.ANTHROPIC -> "Anthropic 映射 → thinking: { type, budget_tokens }"
            ProviderKind.OLLAMA -> "Ollama 映射 → think / options.reasoning"
        }

    val filteredDiscoveredModels: List<DiscoveredModel>
        get() {
            val q = modelFilterQuery.trim().lowercase()
            if (q.isEmpty()) return discoveredModels
            return discoveredModels.filter {
                it.id.lowercase().contains(q) || it.displayName.lowercase().contains(q)
            }
        }
}

enum class BookShareMode {
    NOTE_ONLY,
    FULL_BOOK,
}

data class BookShareSelection(
    val selected: Boolean = true,
    val mode: BookShareMode = BookShareMode.NOTE_ONLY,
)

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

enum class StorageCleanKind {
    COMPILED,
    L3_UNPINNED,
    TEMP_RESIDUALS,
}

data class StorageStatsState(
    val isLoading: Boolean = false,
    val isCleaningKind: StorageCleanKind? = null,
    val booksCount: Int = 0,
    val originalBooksBytes: Long = 0L,
    val compiledCacheBytes: Long = 0L,
    val l3PinnedCount: Int = 0,
    val l3PinnedBytes: Long = 0L,
    val l3UnpinnedBytes: Long = 0L,
    val l3LimitBytes: Long = 200L * 1024L * 1024L,
    val tempResidualBytes: Long = 0L,
) {
    val l3TotalBytes: Long get() = l3PinnedBytes + l3UnpinnedBytes
    val totalBytes: Long get() = originalBooksBytes + compiledCacheBytes + l3TotalBytes + tempResidualBytes
}

enum class FeedbackTone {
    SUCCESS,
    WARNING,
    ERROR,
}

data class FontFeedbackBanner(
    val tone: FeedbackTone,
    val message: String,
)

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

data class SettingsUiState(
    val providers: List<ProviderSummary> = emptyList(),
    val connectionStatuses: Map<String, String> = emptyMap(),
    val testingProviderIds: Set<String> = emptySet(),
    val theme: ReaderTheme = ReaderTheme.SEPIA_WARM,
    val volumeKeyPageTurn: Boolean = true,
    val deviceId: String = "",
    val deviceName: String = "",
    val keepScreenOn: Boolean = false,
    val defaultAlignment: TextAlignment = TextAlignment.JUSTIFY,
    val defaultFontFamily: String = "Noto Serif CJK SC",
    val customFonts: List<RegisteredFont> = emptyList(),
    val fontFeedback: FontFeedbackBanner? = null,
    val storageStats: StorageStatsState = StorageStatsState(),
    val editor: ByokEditorState = ByokEditorState(),
    val pendingUndoSnapshot: DeletedProviderSnapshot? = null,
    val snackbarMessage: String? = null,
    val syncStatus: SyncStatusSnapshot? = null,
    val desktopSync: DesktopSyncPanelState = DesktopSyncPanelState(),
    val shareWorks: List<WorkSummary> = emptyList(),
    val shareSend: ShareSendDialogState = ShareSendDialogState(),
    val shareReceive: ShareReceiveDialogState = ShareReceiveDialogState(),
    val lastShareLog: String = "尚未发起双机互传",
)

class SettingsViewModel(
    private val aiRuntime: AiRuntime,
    private val fontManager: FontManager?,
    private val appPreferences: AppPreferencesPort,
    private val syncCoordinator: DefaultSyncCoordinator? = null,
    private val shareCoordinator: ShareCoordinator? = null,
    private val libraryVault: LibraryVault? = null,
    private val readerEngine: ReaderEngine? = null,
    private val companionEngine: CompanionEngine? = null,
    private val filesRoot: File? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            theme = appPreferences.state.value.theme,
            volumeKeyPageTurn = appPreferences.state.value.volumeKeyPageTurn,
            deviceId = appPreferences.state.value.deviceId.raw,
            deviceName = appPreferences.state.value.deviceName,
            keepScreenOn = appPreferences.state.value.keepScreenOn,
            defaultAlignment = appPreferences.state.value.typography.textAlignment,
            defaultFontFamily = appPreferences.state.value.typography.fontFamily,
        ),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        appPreferences.state.value.deviceName.takeIf { it.isNotBlank() }?.let {
            viewModelScope.launch(ioDispatcher) { syncCoordinator?.updateDeviceName(it) }
        }
        viewModelScope.launch {
            appPreferences.state.collect { prefs ->
                _uiState.update { state ->
                    state.copy(
                        theme = prefs.theme,
                        volumeKeyPageTurn = prefs.volumeKeyPageTurn,
                        deviceId = prefs.deviceId.raw,
                        deviceName = prefs.deviceName,
                        keepScreenOn = prefs.keepScreenOn,
                        defaultAlignment = prefs.typography.textAlignment,
                        defaultFontFamily = prefs.typography.fontFamily,
                    )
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
        val (list, fonts, syncSnap, pendingDetails, works) = withContext(ioDispatcher) {
            val profiles = aiRuntime.listProviderProfiles()
            val fontList = runCatching { fontManager?.listFonts().orEmpty() }.getOrDefault(emptyList())
            val sync = runCatching { syncCoordinator?.getSyncStatus() }.getOrNull()
            val pending = runCatching { syncCoordinator?.listPendingSyncDetails().orEmpty() }.getOrDefault(emptyList())
            val workList = runCatching { libraryVault?.observeWorks()?.firstOrNull().orEmpty() }.getOrDefault(emptyList())
            RefreshSnapshot(profiles, fontList, sync, pending, workList)
        }
        val r2Url = syncSnap?.r2RelayConfig?.relayBaseUrl.orEmpty()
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
                providers = list,
                customFonts = fonts,
                syncStatus = syncSnap,
                desktopSync = nextDesktop,
                shareWorks = works,
                shareSend = state.shareSend.copy(
                    selectedWorkId = state.shareSend.selectedWorkId
                        ?.takeIf { sel -> works.any { it.workId == sel } }
                        ?: works.firstOrNull()?.workId,
                    r2RelayUrlInput = state.shareSend.r2RelayUrlInput.ifBlank { r2Url },
                ),
            )
        }
        refreshStorageStatsInternal()
    }

    private data class RefreshSnapshot(
        val providers: List<ProviderSummary>,
        val fonts: List<RegisteredFont>,
        val syncSnap: SyncStatusSnapshot?,
        val pendingDetails: List<PendingSyncOpDetail>,
        val works: List<WorkSummary>,
    )

    fun setDefaultCompanion(providerId: String) {
        viewModelScope.launch {
            withContext(ioDispatcher) { aiRuntime.setDefaultCompanion(providerId) }
            refreshInternal()
            _uiState.update { it.copy(snackbarMessage = "已设为默认伴读模型") }
        }
    }

    fun setDefaultVision(providerId: String) {
        viewModelScope.launch {
            runCatching { withContext(ioDispatcher) { aiRuntime.setDefaultVision(providerId) } }
                .onSuccess {
                    refreshInternal()
                    _uiState.update { it.copy(snackbarMessage = "已设为默认视觉 VLM 模型") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = userFacingErrorText(err, "无法设为默认视觉模型")) }
                }
        }
    }

    fun testProviderConnection(providerId: String) {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(testingProviderIds = state.testingProviderIds + providerId)
            }
            val result = withContext(ioDispatcher) { aiRuntime.testProviderConnection(providerId) }
            val statusText = result.fold(
                onSuccess = { status -> "${status.latencyMs}ms · ${status.message}" },
                onFailure = { err -> "连接失败：${userFacingErrorText(err, "网络不可达")}" },
            )
            _uiState.update { state ->
                state.copy(
                    testingProviderIds = state.testingProviderIds - providerId,
                    connectionStatuses = state.connectionStatuses + (providerId to statusText),
                )
            }
        }
    }

    fun deleteProvider(providerId: String) {
        viewModelScope.launch {
            val (snapshot, list) = withContext(ioDispatcher) {
                val snap = aiRuntime.deleteProviderConfig(providerId) ?: return@withContext null to emptyList()
                snap to aiRuntime.listProviderProfiles()
            }
            snapshot ?: return@launch
            _uiState.update { state ->
                state.copy(
                    providers = list,
                    pendingUndoSnapshot = snapshot,
                    snackbarMessage = "已移除「${snapshot.summary.displayName}」",
                )
            }
        }
    }

    fun undoDeleteProvider() {
        val snap = _uiState.value.pendingUndoSnapshot ?: return
        viewModelScope.launch {
            val list = withContext(ioDispatcher) {
                aiRuntime.restoreDeletedProvider(snap)
                aiRuntime.listProviderProfiles()
            }
            _uiState.update { state ->
                state.copy(
                    providers = list,
                    pendingUndoSnapshot = null,
                    snackbarMessage = "已恢复模型：${snap.summary.displayName}",
                )
            }
        }
    }

    fun clearUndoSnapshot() {
        _uiState.value = _uiState.value.copy(pendingUndoSnapshot = null)
    }

    fun clearSnackbarMessage() {
        _uiState.value = _uiState.value.copy(snackbarMessage = null)
    }


    fun openAddByokDialog() {
        val preset = ProviderPresetCatalog.findById("deepseek") ?: ProviderPresetCatalog.presets.first()
        val firstHint = preset.suggestedModels.firstOrNull()
        _uiState.value = _uiState.value.copy(
            editor = ByokEditorState(
                isOpen = true,
                editingProviderId = null,
                selectedPresetId = preset.id,
                kind = preset.kind,
                endpoint = preset.defaultEndpoint,
                apiKeyInput = ApiKeyDraft.Empty,
                modelId = firstHint?.modelId ?: preset.defaultModelId,
                displayName = firstHint?.displayName ?: preset.displayName,
                thinkingLevel = firstHint?.defaultThinkingLevel ?: ThinkingLevel.OFF,
                supportsVision = firstHint?.supportsVision ?: false,
                requiresApiKey = preset.requiresApiKey,
            ),
        )
    }

    fun openEditByokDialog(summary: ProviderSummary) {
        val presetId = summary.providerPresetId ?: when (summary.kind) {
            ProviderKind.GEMINI -> "gemini"
            ProviderKind.ANTHROPIC -> "anthropic"
            ProviderKind.OLLAMA -> "ollama"
            ProviderKind.OPENAI_COMPAT -> "custom"
        }
        val preset = ProviderPresetCatalog.findById(presetId)
        _uiState.value = _uiState.value.copy(
            editor = ByokEditorState(
                isOpen = true,
                editingProviderId = summary.id,
                selectedPresetId = preset?.id ?: "custom",
                kind = summary.kind,
                endpoint = summary.endpoint.ifBlank { preset?.defaultEndpoint.orEmpty() },
                apiKeyInput = ApiKeyDraft.Empty,
                existingKey = summary.maskedApiKey,
                modelId = summary.modelId,
                displayName = summary.displayName,
                thinkingLevel = summary.thinkingLevel,
                supportsVision = summary.capabilities.supportsVision,
                isDefaultCompanion = summary.isDefaultCompanion,
                isDefaultVision = summary.isDefaultVision,
                requiresApiKey = summary.requiresApiKey,
            ),
        )
    }

    fun dismissByokDialog() {
        _uiState.value = _uiState.value.copy(editor = ByokEditorState(isOpen = false))
    }

    fun applyPreset(presetId: String) {
        val preset = ProviderPresetCatalog.findById(presetId) ?: return
        val firstHint = preset.suggestedModels.firstOrNull()
        val cur = _uiState.value.editor
        _uiState.value = _uiState.value.copy(
            editor = cur.copy(
                selectedPresetId = preset.id,
                kind = preset.kind,
                endpoint = preset.defaultEndpoint,
                requiresApiKey = preset.requiresApiKey,
                modelId = firstHint?.modelId ?: preset.defaultModelId,
                displayName = firstHint?.displayName ?: preset.displayName,
                thinkingLevel = firstHint?.defaultThinkingLevel ?: cur.thinkingLevel,
                supportsVision = firstHint?.supportsVision ?: false,
                discoveredModels = emptyList(),
                fetchStatusMessage = null,
                fetchErrorMessage = null,
                validationError = null,
            ),
        )
    }

    fun updateEditorKind(kind: ProviderKind) {
        val cur = _uiState.value.editor
        val requiresKey = kind != ProviderKind.OLLAMA
        _uiState.value = _uiState.value.copy(
            editor = cur.copy(
                kind = kind,
                requiresApiKey = requiresKey,
                discoveredModels = emptyList(),
                fetchStatusMessage = null,
                fetchErrorMessage = null,
            ),
        )
    }

    fun updateEditorEndpoint(endpoint: String) {
        _uiState.value = _uiState.value.copy(
            editor = _uiState.value.editor.copy(endpoint = endpoint, validationError = null),
        )
    }

    fun updateEditorApiKey(apiKey: String) {
        _uiState.value = _uiState.value.copy(
            editor = _uiState.value.editor.copy(apiKeyInput = ApiKeyDraft.of(apiKey), validationError = null),
        )
    }

    fun toggleEditorApiKeyVisibility() {
        val cur = _uiState.value.editor
        _uiState.value = _uiState.value.copy(
            editor = cur.copy(apiKeyVisible = !cur.apiKeyVisible),
        )
    }

    fun updateEditorModelId(modelId: String) {
        _uiState.value = _uiState.value.copy(
            editor = _uiState.value.editor.copy(
                modelId = modelId,
                modelFilterQuery = modelId,
                validationError = null,
            ),
        )
    }

    fun updateEditorDisplayName(name: String) {
        _uiState.value = _uiState.value.copy(
            editor = _uiState.value.editor.copy(displayName = name, validationError = null),
        )
    }

    fun updateEditorThinkingLevel(level: ThinkingLevel) {
        _uiState.value = _uiState.value.copy(
            editor = _uiState.value.editor.copy(thinkingLevel = level),
        )
    }

    fun updateEditorSupportsVision(supportsVision: Boolean) {
        val cur = _uiState.value.editor
        _uiState.value = _uiState.value.copy(
            editor = cur.copy(
                supportsVision = supportsVision,
                isDefaultVision = if (supportsVision) cur.isDefaultVision else false,
            ),
        )
    }

    fun updateEditorDefaultCompanion(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(
            editor = _uiState.value.editor.copy(isDefaultCompanion = enabled),
        )
    }

    fun updateEditorDefaultVision(enabled: Boolean) {
        val cur = _uiState.value.editor
        _uiState.value = _uiState.value.copy(
            editor = cur.copy(
                isDefaultVision = enabled,
                supportsVision = if (enabled) true else cur.supportsVision,
            ),
        )
    }

    fun selectDiscoveredModel(model: DiscoveredModel) {
        val cur = _uiState.value.editor
        val presetName = ProviderPresetCatalog.findById(cur.selectedPresetId)?.displayName
        val nextName = if (cur.displayName.isBlank() || cur.displayName == presetName || !cur.isEditMode) {
            model.displayName.ifBlank { model.id }
        } else {
            cur.displayName
        }
        _uiState.value = _uiState.value.copy(
            editor = cur.copy(
                modelId = model.id,
                displayName = nextName,
                supportsVision = if (model.supportsVision) true else cur.supportsVision,
                modelFilterQuery = "",
                validationError = null,
            ),
        )
    }

    fun fetchAvailableModels() {
        val cur = _uiState.value.editor
        val endpointErr = validateByokEndpoint(cur.endpoint)
        if (endpointErr != null) {
            _uiState.value = _uiState.value.copy(
                editor = cur.copy(
                    isFetchingModels = false,
                    fetchStatusMessage = null,
                    fetchErrorMessage = endpointErr,
                ),
            )
            return
        }
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    editor = state.editor.copy(
                        isFetchingModels = true,
                        fetchStatusMessage = null,
                        fetchErrorMessage = null,
                    ),
                )
            }
            val result = withContext(ioDispatcher) {
                aiRuntime.listAvailableModels(
                    kind = cur.kind,
                    endpoint = cur.endpoint,
                    rawApiKey = cur.apiKeyInput.trimmedOrNull(),
                    existingProviderId = cur.editingProviderId,
                )
            }
            result.fold(
                onSuccess = { models ->
                    _uiState.update { state ->
                        state.copy(
                            editor = state.editor.copy(
                                isFetchingModels = false,
                                discoveredModels = models,
                                modelFilterQuery = "",
                                fetchStatusMessage = "已拉取 ${models.size} 个可用模型 · 点击条目直接填入",
                                fetchErrorMessage = null,
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    val failure = (err as? AppFailureException)?.failure
                    val msg = when (failure) {
                        is AppFailure.ProviderAuthOrQuota ->
                            "拉取失败${failure.httpCode?.let { " (HTTP $it)" }.orEmpty()}：${failure.message}"
                        else -> "拉取失败：${userFacingErrorText(err, "请检查网络或 Endpoint")}"
                    }
                    _uiState.update { state ->
                        state.copy(
                            editor = state.editor.copy(
                                isFetchingModels = false,
                                discoveredModels = emptyList(),
                                fetchStatusMessage = null,
                                fetchErrorMessage = msg,
                            ),
                        )
                    }
                },
            )
        }
    }

    fun saveByokEditor() {
        val cur = _uiState.value.editor
        val cleanEndpoint = cur.endpoint.trim()
        val cleanModelId = cur.modelId.trim()
        val cleanDisplayName = cur.displayName.trim().ifBlank { cleanModelId }

        val endpointErr = validateByokEndpoint(cleanEndpoint)
        if (endpointErr != null) {
            _uiState.value = _uiState.value.copy(
                editor = cur.copy(validationError = endpointErr),
            )
            return
        }
        if (cleanModelId.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                editor = cur.copy(validationError = "模型 ID 不能为空"),
            )
            return
        }

        viewModelScope.launch {
            _uiState.update { state -> state.copy(editor = state.editor.copy(isSaving = true)) }
            val existing = cur.editingProviderId?.let { id ->
                _uiState.value.providers.firstOrNull { it.id == id }
            }
            val id = existing?.id ?: "${cur.selectedPresetId}_${UUID.randomUUID().toString().take(8)}"
            val config = ProviderConfig(
                id = id,
                displayName = cleanDisplayName,
                kind = cur.kind,
                endpoint = cleanEndpoint,
                modelId = cleanModelId,
                capabilities = ProviderCapabilities(
                    supportsJsonSchema = cur.kind != ProviderKind.ANTHROPIC,
                    supportsVision = cur.supportsVision,
                    contextWindow = existing?.capabilities?.contextWindow ?: defaultContextWindowFor(cur.kind),
                ),
                providerPresetId = cur.selectedPresetId,
                thinkingLevel = cur.thinkingLevel,
                isDefaultCompanion = cur.isDefaultCompanion,
                isDefaultVision = if (cur.supportsVision) cur.isDefaultVision else false,
                requiresApiKey = cur.requiresApiKey,
            )

            val rawKeyToSave = cur.apiKeyInput.trimmedOrNull()
            runCatching {
                withContext(ioDispatcher) {
                    aiRuntime.saveProviderConfig(config, rawApiKey = rawKeyToSave)
                    aiRuntime.listProviderProfiles()
                }
            }.onSuccess { list ->
                _uiState.update { state ->
                    state.copy(
                        providers = list,
                        editor = ByokEditorState(isOpen = false),
                        snackbarMessage = if (cur.isEditMode) "已更新模型配置：$cleanDisplayName" else "已加密保存模型：$cleanDisplayName",
                    )
                }
            }.onFailure { err ->
                _uiState.update { state ->
                    state.copy(
                        editor = state.editor.copy(
                            isSaving = false,
                            validationError = userFacingErrorText(err, "保存配置失败"),
                        ),
                    )
                }
            }
        }
    }

    fun removeEditingProvider() {
        val targetId = _uiState.value.editor.editingProviderId ?: return
        dismissByokDialog()
        deleteProvider(targetId)
    }


    fun selectTheme(theme: ReaderTheme) {
        appPreferences.setTheme(theme)
    }

    fun toggleVolumeKeyPageTurn(enabled: Boolean) {
        appPreferences.setVolumeKeyPageTurn(enabled)
    }

    fun updateDeviceName(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) {
            _uiState.value = _uiState.value.copy(snackbarMessage = "设备名称不能为空")
            return
        }
        appPreferences.setDeviceName(clean)
        viewModelScope.launch(ioDispatcher) { syncCoordinator?.updateDeviceName(clean) }
        _uiState.value = _uiState.value.copy(
            deviceName = clean,
            snackbarMessage = "已更新本机名称：$clean",
        )
    }

    fun toggleKeepScreenOn(enabled: Boolean) {
        appPreferences.setKeepScreenOn(enabled)
    }

    fun setDefaultAlignment(alignment: TextAlignment) {
        val current = appPreferences.state.value.typography
        appPreferences.updateTypography(current.copy(textAlignment = alignment))
    }

    fun selectDefaultFont(fontFamily: String, displayName: String) {
        val current = appPreferences.state.value.typography
        appPreferences.updateTypography(current.copy(fontFamily = fontFamily))
        viewModelScope.launch(ioDispatcher) {
            readerEngine?.invalidateFontCache()
        }
        _uiState.value = _uiState.value.copy(
            defaultFontFamily = fontFamily,
            fontFeedback = FontFeedbackBanner(
                tone = FeedbackTone.SUCCESS,
                message = "已设为默认正文字体：$displayName",
            ),
            snackbarMessage = "已切换默认字体：$displayName",
        )
    }

    fun clearFontFeedback() {
        _uiState.value = _uiState.value.copy(fontFeedback = null)
    }

    fun importCustomFont(sourceUri: String) {
        val fm = fontManager ?: return
        viewModelScope.launch {
            val result = withContext(ioDispatcher) {
                fm.importFontDetailed(sourceUri).map { outcome ->
                    readerEngine?.invalidateFontCache()
                    outcome to fm.listFonts()
                }
            }
            result.fold(
                onSuccess = { (outcome, fonts) ->
                    val msg = if (outcome.isDuplicate) {
                        "已跳过重复字体「${outcome.font.displayName}」（${outcome.duplicateReason ?: "已存在"}）"
                    } else {
                        "已校验并导入字体：${outcome.font.displayName}"
                    }
                    _uiState.update { state ->
                        state.copy(
                            customFonts = fonts,
                            fontFeedback = FontFeedbackBanner(
                                tone = if (outcome.isDuplicate) FeedbackTone.WARNING else FeedbackTone.SUCCESS,
                                message = msg,
                            ),
                            snackbarMessage = msg,
                        )
                    }
                },
                onFailure = { err ->
                    val detail = userFacingErrorText(err, "不支持的字体格式")
                    _uiState.update { state ->
                        state.copy(
                            fontFeedback = FontFeedbackBanner(
                                tone = FeedbackTone.ERROR,
                                message = "字体校验失败：$detail",
                            ),
                            snackbarMessage = "字体导入失败：$detail",
                        )
                    }
                },
            )
        }
    }

    fun deleteCustomFont(fontId: String) {
        val fm = fontManager ?: return
        viewModelScope.launch {
            val target = _uiState.value.customFonts.firstOrNull { it.fontId == fontId }
            val fonts = withContext(ioDispatcher) {
                fm.deleteFont(fontId)
                readerEngine?.invalidateFontCache()
                fm.listFonts()
            }
            var resetNotice = ""
            if (target != null) {
                val activeFont = appPreferences.state.value.typography.fontFamily
                if (activeFont == target.displayName || activeFont == target.fontId || activeFont == target.filePath) {
                    appPreferences.updateTypography(appPreferences.state.value.typography.copy(fontFamily = ""))
                    resetNotice = "，已自动回退为系统默认字体"
                }
            }
            val msg = if (target != null) {
                "已删除字体「${target.displayName}」$resetNotice"
            } else {
                "字体已移除"
            }
            _uiState.update { state ->
                state.copy(
                    customFonts = fonts,
                    fontFeedback = FontFeedbackBanner(tone = FeedbackTone.WARNING, message = msg),
                    snackbarMessage = msg,
                )
            }
        }
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            refreshStorageStatsInternal()
        }
    }

    private suspend fun refreshStorageStatsInternal() {
        _uiState.update { state ->
            state.copy(storageStats = state.storageStats.copy(isLoading = true))
        }
        val fallbackBooksCount = _uiState.value.shareWorks.size
        val (booksCount, l3Stats, sizes) = withContext(ioDispatcher) {
            val count = runCatching { libraryVault?.observeWorks()?.firstOrNull()?.size }.getOrNull()
                ?: fallbackBooksCount
            val l3 = runCatching { companionEngine?.getL3CacheStats() }.getOrNull()
            val root = filesRoot
            val diskSizes = if (root == null) {
                Triple(0L, 0L, 0L)
            } else {
                Triple(
                    dirSizeBytes(File(root, "books")),
                    dirSizeBytes(File(root, "compiled")),
                    dirSizeBytes(File(root, "tmp")) +
                        dirSizeBytes(File(root, "sync/downloads")) +
                        dirSizeBytes(File(root, "share_exports")),
                )
            }
            Triple(count, l3, diskSizes)
        }
        val (booksBytes, compiledBytes, tempBytes) = sizes
        _uiState.update { state ->
            state.copy(
                storageStats = StorageStatsState(
                    isLoading = false,
                    booksCount = booksCount,
                    originalBooksBytes = booksBytes,
                    compiledCacheBytes = compiledBytes,
                    l3PinnedCount = l3Stats?.pinnedCount ?: 0,
                    l3PinnedBytes = l3Stats?.pinnedBytes ?: 0L,
                    l3UnpinnedBytes = l3Stats?.unpinnedBytes ?: 0L,
                    l3LimitBytes = l3Stats?.limitBytes ?: (200L * 1024L * 1024L),
                    tempResidualBytes = tempBytes,
                ),
            )
        }
    }

    fun cleanStorage(kind: StorageCleanKind) {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(storageStats = state.storageStats.copy(isCleaningKind = kind))
            }
            val resultMsg = withContext(ioDispatcher) {
                when (kind) {
                    StorageCleanKind.COMPILED -> {
                        filesRoot?.let { root ->
                            val compiled = File(root, "compiled")
                            compiled.deleteRecursively()
                            compiled.mkdirs()
                        }
                        "已清理排版编译缓存，再次打开书籍时会自动无损重编译"
                    }
                    StorageCleanKind.L3_UNPINNED -> {
                        val freed = runCatching { companionEngine?.clearAllUnpinnedCache() ?: 0 }.getOrDefault(0)
                        if (freed > 0) {
                            "已清理 $freed 条未固定 AI 伴读缓存，已固定条目完整保留"
                        } else {
                            "当前无可清理的未固定 AI 缓存（已固定条目已受保护）"
                        }
                    }
                    StorageCleanKind.TEMP_RESIDUALS -> {
                        filesRoot?.let { root ->
                            File(root, "tmp").deleteRecursively()
                            File(root, "sync/downloads").deleteRecursively()
                            File(root, "share_exports").deleteRecursively()
                        }
                        "已清理临时下载与过期分享导出残留"
                    }
                }
            }
            _uiState.update { state ->
                state.copy(
                    storageStats = state.storageStats.copy(isCleaningKind = null),
                    snackbarMessage = resultMsg,
                )
            }
            refreshStorageStatsInternal()
        }
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }


    fun updatePairUriInput(value: String) {
        _uiState.value = _uiState.value.copy(
            desktopSync = _uiState.value.desktopSync.copy(pairUriInput = value),
        )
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
        val nextBackend = when (category) {
            CloudSyncCategory.WEBDAV, CloudSyncCategory.MAINSTREAM_DRIVE -> CloudSyncBackend.WEBDAV
            CloudSyncCategory.OBJECT_STORAGE -> CloudSyncBackend.S3_R2
        }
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
            runCatching { withContext(ioDispatcher) { coord.disableCloudSync() } }.onSuccess {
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
        val coord = syncCoordinator ?: return
        val cfg = _uiState.value.desktopSync
        val effectiveBackend = cloudBackendFor(cfg.selectedCloudCategory)
        val fieldErrors = validateCloudConfig(cfg)
        if (fieldErrors.isNotEmpty()) {
            _uiState.update { state ->
                state.copy(desktopSync = state.desktopSync.copy(cloudConfigFieldErrors = fieldErrors))
            }
            return
        }
        viewModelScope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    when (effectiveBackend) {
                        CloudSyncBackend.NONE -> coord.disableCloudSync()
                        CloudSyncBackend.WEBDAV -> coord.configureWebDav(
                            WebDavConfig(
                                baseUrl = cfg.webDavUrlInput,
                                username = cfg.webDavUserInput.trim(),
                                useBearerAuth = cfg.webDavUseBearer,
                            ),
                            rawSecret = cfg.webDavSecretInput.takeIf { it.isNotBlank() },
                        )
                        CloudSyncBackend.S3_R2 -> coord.configureS3R2(
                            S3R2Config(
                                endpointUrl = cfg.s3EndpointInput,
                                bucket = cfg.s3BucketInput,
                                region = cfg.s3RegionInput.ifBlank { "auto" },
                                accessKeyId = cfg.s3AccessKeyInput,
                            ),
                            rawSecretAccessKey = cfg.s3SecretKeyInput.takeIf { it.isNotBlank() },
                        )
                    }
                }
            }.onSuccess {
                refreshInternal()
                _uiState.update { state ->
                    state.copy(
                        desktopSync = state.desktopSync.copy(
                            selectedCloudBackend = effectiveBackend,
                            cloudConfigDialogOpen = false,
                            cloudConfigFieldErrors = emptyMap(),
                            webDavSecretInput = "",
                            s3SecretKeyInput = "",
                        ),
                    )
                }
                syncAllBooksNow()
            }.onFailure { err ->
                showCloudSaveFailure(err, effectiveBackend)
            }
        }
    }

    fun saveCloudShardConfig() {
        val coord = syncCoordinator ?: return
        val cfg = _uiState.value.desktopSync
        val fieldErrors = validateCloudConfig(cfg)
        if (fieldErrors.isNotEmpty()) {
            _uiState.update { state ->
                state.copy(desktopSync = state.desktopSync.copy(cloudConfigFieldErrors = fieldErrors))
            }
            return
        }
        viewModelScope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    when (cfg.selectedCloudBackend) {
                        CloudSyncBackend.NONE -> coord.disableCloudSync()
                        CloudSyncBackend.WEBDAV -> coord.configureWebDav(
                            WebDavConfig(
                                baseUrl = cfg.webDavUrlInput,
                                username = cfg.webDavUserInput.trim(),
                                useBearerAuth = cfg.webDavUseBearer,
                            ),
                            rawSecret = cfg.webDavSecretInput.takeIf { it.isNotBlank() },
                        )
                        CloudSyncBackend.S3_R2 -> coord.configureS3R2(
                            S3R2Config(
                                endpointUrl = cfg.s3EndpointInput,
                                bucket = cfg.s3BucketInput,
                                region = cfg.s3RegionInput.ifBlank { "auto" },
                                accessKeyId = cfg.s3AccessKeyInput,
                            ),
                            rawSecretAccessKey = cfg.s3SecretKeyInput.takeIf { it.isNotBlank() },
                        )
                    }
                }
            }.onSuccess {
                refreshInternal()
                _uiState.update { state ->
                    state.copy(
                        desktopSync = state.desktopSync.copy(
                            cloudConfigDialogOpen = false,
                            cloudConfigFieldErrors = emptyMap(),
                            webDavSecretInput = "",
                            s3SecretKeyInput = "",
                        ),
                        snackbarMessage = "云端分片配置已加密保存",
                    )
                }
            }.onFailure { err ->
                showCloudSaveFailure(err, cfg.selectedCloudBackend)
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
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    desktopSync = state.desktopSync.copy(
                        cloudConfigFieldErrors = emptyMap(),
                        cloudTestState = CloudTestBannerState.Testing,
                    ),
                )
            }
            val backend = cloudBackendFor(cfg.selectedCloudCategory)
            if (backend == CloudSyncBackend.NONE) return@launch
            val result = withContext(ioDispatcher) {
                when (backend) {
                    CloudSyncBackend.WEBDAV -> coord.testWebDavConnection(
                        config = WebDavConfig(
                            baseUrl = cfg.webDavUrlInput,
                            username = cfg.webDavUserInput.trim(),
                            useBearerAuth = cfg.webDavUseBearer,
                        ),
                        rawSecret = cfg.webDavSecretInput.takeIf { it.isNotBlank() },
                    )
                    CloudSyncBackend.S3_R2 -> coord.testS3R2Connection(
                        config = S3R2Config(
                            endpointUrl = cfg.s3EndpointInput,
                            bucket = cfg.s3BucketInput,
                            region = cfg.s3RegionInput.ifBlank { "auto" },
                            accessKeyId = cfg.s3AccessKeyInput,
                        ),
                        rawSecretAccessKey = cfg.s3SecretKeyInput.takeIf { it.isNotBlank() },
                    )
                    CloudSyncBackend.NONE -> error("unreachable")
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
                runCatching { coord.getSyncStatus() }.getOrNull() to coord.listPendingSyncDetails()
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
                val s = runCatching { coord.getSyncStatus() }.getOrNull()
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
                runCatching { coord.getSyncStatus() }.getOrNull()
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


    fun openShareSendDialog(
        channel: ShareChannel = ShareChannel.LAN_DIRECT,
        preselectedWorkIds: List<WorkId> = emptyList(),
    ) {
        viewModelScope.launch {
            val fallbackWorks = _uiState.value.shareWorks
            val fallbackSync = _uiState.value.syncStatus
            val (works, syncSnap) = withContext(ioDispatcher) {
                val w = runCatching { libraryVault?.observeWorks()?.firstOrNull().orEmpty() }.getOrDefault(fallbackWorks)
                val s = runCatching { syncCoordinator?.getSyncStatus() }.getOrNull() ?: fallbackSync
                w to s
            }
            _uiState.update { state ->
                val validPreselected = preselectedWorkIds.filter { id -> works.any { it.workId == id } }
                val chosenWork = validPreselected.firstOrNull()
                    ?: state.shareSend.selectedWorkId
                        ?.takeIf { id -> works.any { it.workId == id } }
                    ?: works.firstOrNull()?.workId
                val effectiveChannel = if (channel == ShareChannel.R2_RELAY && syncSnap?.r2RelayConfig == null) {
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
                    syncStatus = syncSnap,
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
            val result = runCatching {
                withContext(ioDispatcher) {
                    share.configureR2Relay(
                        relayBaseUrl = url,
                        uploadToken = cur.r2RelayTokenInput.takeIf { it.isNotBlank() },
                    )
                }
            }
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
                            lastShareLog = "最近传输：已生成 24h 加密链接 · 《${res.manifest.title}》(${formatBytesShort(res.uploadedBytes)})",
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

    private var bookManifestsJob: Job? = null
    private var bookManifestsScopeKey: String? = null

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
                        runCatching {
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
                        }.onSuccess { m -> map[w.workId] = m }
                    }
                }
            }
            if (map.isNotEmpty()) {
                if (map.size == works.size) bookManifestsScopeKey = scopeKey else bookManifestsScopeKey = null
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
            runCatching {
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
            }.onSuccess { manifest ->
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
                        "最近传输：已导出《${outcome.lastManifest.title}》$ext (${formatBytesShort(outcome.totalBytes)})"
                    } else {
                        "最近传输：已批量导出 ${outcome.exportedCount} 本书离线包 (${formatBytesShort(outcome.totalBytes)})"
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

    fun handleIncomingExternalUri(rawUriOrPayload: String) {
        val clean = rawUriOrPayload.trim()
        if (clean.startsWith("bc-pair://", ignoreCase = true)) {
            updatePairUriInput(clean)
            pairDesktop()
        } else if (clean.isNotEmpty()) {
            openShareReceiveDialog(clean)
        }
    }

    private fun formatBytesShort(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${maxOf(1L, bytes / 1024L)} KB"
        else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }

    private fun defaultContextWindowFor(kind: ProviderKind): Int = when (kind) {
        ProviderKind.GEMINI -> 1_000_000
        ProviderKind.ANTHROPIC -> 200_000
        ProviderKind.OPENAI_COMPAT -> 128_000
        ProviderKind.OLLAMA -> 32_768
    }

    companion object {
        internal fun validateByokEndpoint(endpoint: String): String? {
            val clean = endpoint.trim()
            if (clean.isEmpty()) return "Base URL 不能为空"
            return try {
                EndpointUrlPolicy.normalizeHttpBaseUrl(clean)
                null
            } catch (ex: AppFailureException) {
                val message = ex.message.orEmpty()
                if (message.contains("Public endpoint must use https://")) {
                    val host = runCatching { URI(clean).host }.getOrNull().orEmpty()
                    "公网地址必须使用 https://（$host）"
                } else {
                    "Base URL 须以 http:// 或 https:// 开头"
                }
            }
        }

        fun presetsByGroup(): Map<ProviderPresetGroup, List<ProviderPreset>> = mapOf(
            ProviderPresetGroup.AGGREGATOR to ProviderPresetCatalog.byGroup(ProviderPresetGroup.AGGREGATOR),
            ProviderPresetGroup.OFFICIAL_OR_LOCAL to ProviderPresetCatalog.byGroup(ProviderPresetGroup.OFFICIAL_OR_LOCAL),
        )

        fun formatProviderCardTitle(summary: ProviderSummary): Pair<String?, String> {
            val preset = summary.providerPresetId?.let { ProviderPresetCatalog.findById(it) }
            val badgeLabel = preset?.displayName ?: when (summary.kind) {
                ProviderKind.OPENAI_COMPAT -> "OpenAI 兼容"
                ProviderKind.GEMINI -> "Gemini"
                ProviderKind.ANTHROPIC -> "Anthropic"
                ProviderKind.OLLAMA -> "Ollama"
            }
            val name = summary.displayName.trim()
            val normalizedBadge = badgeLabel.substringBefore(' ').trim()
            val shouldOmitBadge = name.startsWith(badgeLabel, ignoreCase = true) ||
                (normalizedBadge.length >= 2 && name.startsWith(normalizedBadge, ignoreCase = true))
            return if (shouldOmitBadge) null to name else badgeLabel to name
        }

        fun factory(
            aiRuntime: AiRuntime,
            fontManager: FontManager?,
            appPreferences: AppPreferencesPort,
            syncCoordinator: DefaultSyncCoordinator? = null,
            shareCoordinator: ShareCoordinator? = null,
            libraryVault: LibraryVault? = null,
            readerEngine: ReaderEngine? = null,
            companionEngine: CompanionEngine? = null,
            filesRoot: File? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SettingsViewModel(
                    aiRuntime = aiRuntime,
                    fontManager = fontManager,
                    appPreferences = appPreferences,
                    syncCoordinator = syncCoordinator,
                    shareCoordinator = shareCoordinator,
                    libraryVault = libraryVault,
                    readerEngine = readerEngine,
                    companionEngine = companionEngine,
                    filesRoot = filesRoot,
                ) as T
        }
    }
}
