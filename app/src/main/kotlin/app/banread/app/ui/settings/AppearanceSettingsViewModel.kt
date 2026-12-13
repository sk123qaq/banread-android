package app.banread.app.ui.settings

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.banread.app.BuildConfig
import app.banread.app.data.AppPreferencesPort
import app.banread.app.diagnostics.FileDiagnosticLogSink
import app.banread.app.ui.common.userFacingErrorText
import app.banread.model.CompanionEngine
import app.banread.model.LibraryVault
import app.banread.model.ReaderEngine
import app.banread.model.ReaderTheme
import app.banread.model.TextAlignment
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.runCatchingCancellable
import app.banread.reader.FontManager
import app.banread.reader.RegisteredFont
import app.banread.sync.DefaultSyncCoordinator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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

data class AppearanceSettingsUiState(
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
    val diagnosticLogBytes: Long = 0L,
    val isExportingDiagnostics: Boolean = false,
    val pendingDiagnosticExportPath: String? = null,
    val snackbarMessage: String? = null,
)

class AppearanceSettingsViewModel(
    private val appPreferences: AppPreferencesPort,
    private val fontManager: FontManager? = null,
    private val readerEngine: ReaderEngine? = null,
    private val companionEngine: CompanionEngine? = null,
    private val libraryVault: LibraryVault? = null,
    private val syncCoordinator: DefaultSyncCoordinator? = null,
    private val filesRoot: File? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val diagnosticLogSink: FileDiagnosticLogSink? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        AppearanceSettingsUiState(
            theme = appPreferences.state.value.theme,
            volumeKeyPageTurn = appPreferences.state.value.volumeKeyPageTurn,
            deviceId = appPreferences.state.value.deviceId.raw,
            deviceName = appPreferences.state.value.deviceName,
            keepScreenOn = appPreferences.state.value.keepScreenOn,
            defaultAlignment = appPreferences.state.value.typography.textAlignment,
            defaultFontFamily = appPreferences.state.value.typography.fontFamily,
        ),
    )
    val uiState: StateFlow<AppearanceSettingsUiState> = _uiState.asStateFlow()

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
            val fonts = withContext(ioDispatcher) {
                runCatching { fontManager?.listFonts().orEmpty() }.getOrDefault(emptyList())
            }
            _uiState.update { it.copy(customFonts = fonts) }
            refreshStorageStatsInternal()
        }
    }

    fun clearSnackbarMessage() {
        _uiState.value = _uiState.value.copy(snackbarMessage = null)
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
        val (booksCount, l3Stats, sizes, diagBytes) = withContext(ioDispatcher) {
            val count = runCatchingCancellable { libraryVault?.observeWorks()?.firstOrNull()?.size }
                .onFailure { BanReadLog.w("AppearanceSettings", "Failed to observe works count", it) }
                .getOrNull() ?: 0
            val l3 = runCatchingCancellable { companionEngine?.getL3CacheStats() }
                .onFailure { BanReadLog.w("AppearanceSettings", "Failed to read L3 cache stats", it) }
                .getOrNull()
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
            val logBytes = diagnosticLogSink?.currentLogBytes() ?: 0L
            Quad(count, l3, diskSizes, logBytes)
        }
        val (booksBytes, compiledBytes, tempBytes) = sizes
        _uiState.update { state ->
            state.copy(
                diagnosticLogBytes = diagBytes,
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

    fun exportDiagnosticLogs(
        appVersion: String = BuildConfig.VERSION_NAME,
        buildType: String = BuildConfig.BUILD_TYPE,
        apiLevel: Int = Build.VERSION.SDK_INT,
        deviceModel: String = listOfNotNull(Build.MANUFACTURER, Build.MODEL)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(" ")
            .ifBlank { "Android" },
    ) {
        val sink = diagnosticLogSink ?: run {
            _uiState.update { it.copy(snackbarMessage = "诊断日志服务尚未就绪") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isExportingDiagnostics = true) }
            val result = withContext(ioDispatcher) {
                runCatchingCancellable {
                    sink.exportDiagnosticBundle(
                        appVersion = appVersion,
                        buildType = buildType,
                        apiLevel = apiLevel,
                        deviceModel = deviceModel,
                    )
                }
            }
            val updatedBytes = withContext(ioDispatcher) { sink.currentLogBytes() }
            result.fold(
                onSuccess = { exported ->
                    _uiState.update { state ->
                        state.copy(
                            isExportingDiagnostics = false,
                            diagnosticLogBytes = updatedBytes,
                            pendingDiagnosticExportPath = exported.absolutePath,
                        )
                    }
                },
                onFailure = { err ->
                    BanReadLog.w("AppearanceSettings", "Failed to export diagnostic logs", err)
                    _uiState.update { state ->
                        state.copy(
                            isExportingDiagnostics = false,
                            diagnosticLogBytes = updatedBytes,
                            snackbarMessage = "导出诊断日志失败：${userFacingErrorText(err, "请稍后重试")}",
                        )
                    }
                },
            )
        }
    }

    fun consumePendingDiagnosticExport() {
        _uiState.update { it.copy(pendingDiagnosticExportPath = null) }
    }

    fun notifyDiagnosticShareFailed(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun clearDiagnosticLogs() {
        val sink = diagnosticLogSink ?: return
        viewModelScope.launch {
            val remainingBytes = withContext(ioDispatcher) {
                sink.clearLogs()
                sink.currentLogBytes()
            }
            _uiState.update { state ->
                state.copy(
                    diagnosticLogBytes = remainingBytes,
                    snackbarMessage = "已清空本地诊断日志",
                )
            }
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

    companion object {
        fun factory(
            appPreferences: AppPreferencesPort,
            fontManager: FontManager?,
            readerEngine: ReaderEngine? = null,
            companionEngine: CompanionEngine? = null,
            libraryVault: LibraryVault? = null,
            syncCoordinator: DefaultSyncCoordinator? = null,
            filesRoot: File? = null,
            diagnosticLogSink: FileDiagnosticLogSink? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AppearanceSettingsViewModel(
                    appPreferences = appPreferences,
                    fontManager = fontManager,
                    readerEngine = readerEngine,
                    companionEngine = companionEngine,
                    libraryVault = libraryVault,
                    syncCoordinator = syncCoordinator,
                    filesRoot = filesRoot,
                    diagnosticLogSink = diagnosticLogSink,
                ) as T
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)
