package app.banread.app.ui.settings

import android.content.ClipData
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.banread.app.ui.components.BanReadBottomNav
import app.banread.app.ui.components.BanReadCenteredLazyColumn
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadTopBar
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.IconAdd
import app.banread.app.ui.components.MainTab
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.SmallIconPillButton
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ProviderSummary
import app.banread.model.ReaderTheme
import app.banread.model.TextAlignment
import app.banread.reader.RegisteredFont
import app.banread.sync.CloudSyncBackend
import app.banread.sync.ShareChannel
import java.io.File
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SettingsSubPage {
    MAIN,
    FONTS,
    STORAGE,
    DESKTOP,
    DESKTOP_CATALOG,
    DESKTOP_PULL,
    DESKTOP_HEALTH,
    CLOUD_SYNC,
    TRANSFER_HUB,
    BOOK_PICKER,
}

internal data class SystemFontOption(
    val fontFamily: String,
    val title: String,
    val subtitle: String,
)

internal val SYSTEM_FONT_OPTIONS: List<SystemFontOption> = listOf(
    SystemFontOption("", "系统默认", "跟随系统与阅读主题渲染"),
    SystemFontOption("Noto Serif CJK SC", "系统宋体", "适合文学、历史与长篇精读"),
    SystemFontOption("Noto Sans CJK SC", "系统黑体", "适合教材、文档与快速浏览"),
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenBookshelf: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    var subPage by rememberSaveable { mutableStateOf(SettingsSubPage.MAIN) }
    var transferTab by rememberSaveable { mutableStateOf(TransferHubTab.SEND) }
    var catalogSearchOpen by remember { mutableStateOf(false) }
    var healthStartScan by remember { mutableStateOf(false) }

    val localWorkIds = remember(state.shareWorks) { state.shareWorks.map { it.workId }.toSet() }

    fun openSendHub(channel: ShareChannel, mode: SharePresentationMode) {
        transferTab = TransferHubTab.SEND
        viewModel.openShareSendDialog(channel, mode)
        subPage = SettingsSubPage.TRANSFER_HUB
    }

    fun openReceiveHub() {
        transferTab = TransferHubTab.RECEIVE
        viewModel.openShareReceiveDialog()
        subPage = SettingsSubPage.TRANSFER_HUB
    }

    fun closeTransferHub() {
        viewModel.dismissShareSendDialog()
        viewModel.dismissShareReceiveDialog()
        subPage = SettingsSubPage.MAIN
    }

    fun openDesktopHome() {
        subPage = SettingsSubPage.DESKTOP
        if (state.syncStatus?.desktop?.isPaired == true) {
            viewModel.refreshDesktopOutboxPreview()
            viewModel.loadDesktopCatalog()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val isConfigChange = (context as? android.app.Activity)?.isChangingConfigurations == true
            if (!isConfigChange) {
                viewModel.dismissShareSendDialog()
                viewModel.dismissShareReceiveDialog()
            }
        }
    }

    LaunchedEffect(state.shareReceive.isOpen) {
        if (state.shareReceive.isOpen && subPage != SettingsSubPage.TRANSFER_HUB) {
            transferTab = TransferHubTab.RECEIVE
            subPage = SettingsSubPage.TRANSFER_HUB
        }
    }

    LaunchedEffect(state.shareSend.isOpen) {
        if (state.shareSend.isOpen &&
            subPage != SettingsSubPage.TRANSFER_HUB &&
            subPage != SettingsSubPage.BOOK_PICKER
        ) {
            transferTab = TransferHubTab.SEND
            subPage = SettingsSubPage.TRANSFER_HUB
        }
    }

    LaunchedEffect(state.shareSend.pendingSystemSharePaths) {
        val paths = state.shareSend.pendingSystemSharePaths
        if (paths.isEmpty()) return@LaunchedEffect
        val uris = paths.mapNotNull { path ->
            val file = File(path)
            if (!file.isFile) return@mapNotNull null
            runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull()
        }
        if (uris.isNotEmpty()) {
            runCatching {
                val multiple = uris.size > 1
                val sendIntent = Intent(
                    if (multiple) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND,
                ).apply {
                    type = if (multiple) "*/*" else "application/octet-stream"
                    if (multiple) {
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                        clipData = ClipData.newRawUri("banread_share", uris.first()).apply {
                            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
                        }
                    } else {
                        putExtra(Intent.EXTRA_STREAM, uris.first())
                        clipData = ClipData.newRawUri("banread_share", uris.first())
                    }
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(sendIntent, "分享伴读资料包"))
            }
        }
        viewModel.consumePendingSystemSharePaths()
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importCustomFont(uri.toString())
        }
    }

    LaunchedEffect(state.pendingUndoSnapshot, state.snackbarMessage) {
        val undoSnap = state.pendingUndoSnapshot
        val msg = state.snackbarMessage ?: return@LaunchedEffect
        if (undoSnap != null) {
            val timeoutJob = launch {
                delay(5_000L)
                snackbarHostState.currentSnackbarData?.dismiss()
            }
            val res = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = "撤销",
                duration = SnackbarDuration.Indefinite,
            )
            timeoutJob.cancel()
            if (res == SnackbarResult.ActionPerformed) {
                viewModel.undoDeleteProvider()
            } else {
                viewModel.clearUndoSnapshot()
            }
            viewModel.clearSnackbarMessage()
        } else {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbarMessage()
        }
    }

    if (state.editor.isOpen) {
        ByokEditorPage(
            editor = state.editor,
            onApplyPreset = viewModel::applyPreset,
            onKindChange = viewModel::updateEditorKind,
            onEndpointChange = viewModel::updateEditorEndpoint,
            onApiKeyChange = viewModel::updateEditorApiKey,
            onToggleKeyVisibility = viewModel::toggleEditorApiKeyVisibility,
            onModelIdChange = viewModel::updateEditorModelId,
            onFetchModels = viewModel::fetchAvailableModels,
            onSelectDiscoveredModel = viewModel::selectDiscoveredModel,
            onThinkingLevelChange = viewModel::updateEditorThinkingLevel,
            onDisplayNameChange = viewModel::updateEditorDisplayName,
            onVisionChange = viewModel::updateEditorSupportsVision,
            onDefaultCompanionChange = viewModel::updateEditorDefaultCompanion,
            onDefaultVisionChange = viewModel::updateEditorDefaultVision,
            onRemove = viewModel::removeEditingProvider,
            onSave = viewModel::saveByokEditor,
            onDismiss = viewModel::dismissByokDialog,
        )
        return
    }

    BackHandler(enabled = subPage != SettingsSubPage.MAIN) {
        when (subPage) {
            SettingsSubPage.BOOK_PICKER -> subPage = SettingsSubPage.TRANSFER_HUB
            SettingsSubPage.TRANSFER_HUB -> closeTransferHub()
            SettingsSubPage.DESKTOP_CATALOG,
            SettingsSubPage.DESKTOP_PULL,
            SettingsSubPage.DESKTOP_HEALTH,
            -> subPage = SettingsSubPage.DESKTOP
            else -> subPage = SettingsSubPage.MAIN
        }
    }

    Scaffold(
        containerColor = palette.paper,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            when (subPage) {
                SettingsSubPage.MAIN -> {
                    BanReadTopBar(
                        title = "设置",
                        showSeal = false,
                    )
                }
                SettingsSubPage.FONTS -> {
                    BanReadTopBar(
                        title = "字体管理",
                        onBack = { subPage = SettingsSubPage.MAIN },
                        actions = {
                            SmallIconPillButton(
                                label = "导入",
                                icon = IconAdd,
                                onClick = {
                                    fontPickerLauncher.launch(arrayOf("font/*", "application/octet-stream", "*/*"))
                                },
                            )
                        },
                    )
                }
                SettingsSubPage.STORAGE -> {
                    BanReadTopBar(
                        title = "存储与缓存管理",
                        onBack = { subPage = SettingsSubPage.MAIN },
                        actions = {
                            IconButton(
                                onClick = viewModel::refreshStorageStats,
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "重新统计存储",
                                    tint = palette.ink2,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                    )
                }
                SettingsSubPage.DESKTOP -> {
                    BanReadTopBar(
                        title = "桌面连接",
                        onBack = { subPage = SettingsSubPage.MAIN },
                        actions = {
                            if (state.syncStatus?.desktop?.isPaired == true) {
                                IconButton(
                                    onClick = {
                                        viewModel.checkDesktopHealth()
                                        viewModel.refreshDesktopOutboxPreview()
                                    },
                                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "刷新",
                                        tint = palette.ink2,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                    )
                }
                SettingsSubPage.DESKTOP_CATALOG -> {
                    BanReadTopBar(
                        title = "桌面书目",
                        onBack = { subPage = SettingsSubPage.DESKTOP },
                        actions = {
                            IconButton(
                                onClick = {
                                    catalogSearchOpen = !catalogSearchOpen
                                    if (!catalogSearchOpen) viewModel.updateDesktopCatalogQuery("")
                                },
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = "搜索",
                                    tint = if (catalogSearchOpen) palette.cinnabar else palette.ink2,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                    )
                }
                SettingsSubPage.DESKTOP_PULL -> {
                    BanReadTopBar(
                        title = "拉取新书",
                        onBack = { subPage = SettingsSubPage.DESKTOP },
                        actions = {
                            IconButton(
                                onClick = viewModel::refreshDesktopOutboxPreview,
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "刷新队列",
                                    tint = palette.ink2,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                    )
                }
                SettingsSubPage.DESKTOP_HEALTH -> {
                    BanReadTopBar(
                        title = "连接诊断与配对",
                        onBack = { subPage = SettingsSubPage.DESKTOP },
                    )
                }
                SettingsSubPage.CLOUD_SYNC -> {
                    BanReadTopBar(
                        title = "云端同步",
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }
                SettingsSubPage.TRANSFER_HUB -> {
                    BanReadTopBar(
                        title = "传书与分享",
                        onBack = { closeTransferHub() },
                    )
                }
                SettingsSubPage.BOOK_PICKER -> {
                    val selectedCount = state.shareWorks.count {
                        state.shareSend.bookSelections[it.workId]?.selected == true
                    }
                    BanReadTopBar(
                        title = "选择分享书籍",
                        onBack = { subPage = SettingsSubPage.TRANSFER_HUB },
                        actions = {
                            Text(
                                text = "$selectedCount/${state.shareWorks.size}",
                                color = palette.ink3,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        },
                    )
                }
            }
        },
        bottomBar = {
            if (subPage == SettingsSubPage.MAIN) {
                BanReadBottomNav(
                    activeTab = MainTab.SETTINGS,
                    onSelectTab = { tab ->
                        if (tab == MainTab.BOOKSHELF) onOpenBookshelf()
                    },
                )
            }
        },
    ) { innerPadding ->
        when (subPage) {
            SettingsSubPage.MAIN -> {
                SettingsMainContent(
                    state = state,
                    contentPadding = innerPadding,
                    onOpenScanReceive = ::openReceiveHub,
                    onOpenQrShare = { openSendHub(ShareChannel.LAN_DIRECT, SharePresentationMode.QR) },
                    onOpenLinkShare = { openSendHub(ShareChannel.LAN_DIRECT, SharePresentationMode.LINK) },
                    onOpenOfflineShare = { openSendHub(ShareChannel.OFFLINE_PACKAGE, SharePresentationMode.LINK) },
                    onUpdateDeviceName = viewModel::updateDeviceName,
                    onSelectTheme = viewModel::selectTheme,
                    onToggleKeepScreenOn = viewModel::toggleKeepScreenOn,
                    onSelectAlignment = viewModel::setDefaultAlignment,
                    onToggleVolumeKey = viewModel::toggleVolumeKeyPageTurn,
                    onOpenFonts = { subPage = SettingsSubPage.FONTS },
                    onOpenStorage = {
                        viewModel.refreshStorageStats()
                        subPage = SettingsSubPage.STORAGE
                    },
                    onOpenDesktop = ::openDesktopHome,
                    onOpenCloudSync = {
                        viewModel.openCloudSyncPage()
                        subPage = SettingsSubPage.CLOUD_SYNC
                    },
                    onAddModel = viewModel::openAddByokDialog,
                    onSetDefaultCompanion = viewModel::setDefaultCompanion,
                    onSetDefaultVision = viewModel::setDefaultVision,
                    onEditModel = viewModel::openEditByokDialog,
                    onTestModel = viewModel::testProviderConnection,
                    onDeleteModel = viewModel::deleteProvider,
                )
            }
            SettingsSubPage.FONTS -> {
                FontsManagementPage(
                    defaultFontFamily = state.defaultFontFamily,
                    customFonts = state.customFonts,
                    feedback = state.fontFeedback,
                    contentPadding = innerPadding,
                    onSelectFont = viewModel::selectDefaultFont,
                    onImportFont = { fontPickerLauncher.launch(arrayOf("font/*", "application/octet-stream", "*/*")) },
                    onDeleteFont = viewModel::deleteCustomFont,
                    onDismissFeedback = viewModel::clearFontFeedback,
                )
            }
            SettingsSubPage.STORAGE -> {
                StorageManagementPage(
                    stats = state.storageStats,
                    contentPadding = innerPadding,
                    onCleanStorage = viewModel::cleanStorage,
                )
            }
            SettingsSubPage.DESKTOP -> {
                DesktopConnectionHomePage(
                    state = state,
                    contentPadding = innerPadding,
                    onPairUriChange = viewModel::updatePairUriInput,
                    onPairDesktop = viewModel::pairDesktop,
                    onOpenPullPage = {
                        viewModel.refreshDesktopOutboxPreview()
                        subPage = SettingsSubPage.DESKTOP_PULL
                    },
                    onOpenCatalogPage = {
                        viewModel.loadDesktopCatalog()
                        subPage = SettingsSubPage.DESKTOP_CATALOG
                    },
                    onOpenHealthPage = { startScan ->
                        healthStartScan = startScan
                        subPage = SettingsSubPage.DESKTOP_HEALTH
                    },
                    onUnpair = viewModel::unpairDesktop,
                    onNotify = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } },
                )
            }
            SettingsSubPage.DESKTOP_CATALOG -> {
                DesktopCatalogPage(
                    panel = state.desktopSync,
                    localWorkIds = localWorkIds,
                    searchOpen = catalogSearchOpen,
                    contentPadding = innerPadding,
                    onQueryChange = viewModel::updateDesktopCatalogQuery,
                    onSearchSubmit = viewModel::loadDesktopCatalog,
                    onSelectFilterTab = viewModel::setDesktopCatalogFilterTab,
                    onToggleSelectBook = viewModel::toggleCatalogBookSelection,
                    onSelectAllVisible = viewModel::selectAllCatalogBooks,
                    onDeselectAllVisible = viewModel::deselectAllCatalogBooks,
                    onPullSingleBook = viewModel::pullSingleStudyPack,
                    onUpdateCompanionCache = viewModel::updateDesktopCompanionCache,
                    onPullSelectedBooks = viewModel::pullSelectedStudyPacks,
                )
            }
            SettingsSubPage.DESKTOP_PULL -> {
                DesktopPullOutboxPage(
                    panel = state.desktopSync,
                    localWorkIds = localWorkIds,
                    contentPadding = innerPadding,
                    onRefreshOutbox = viewModel::refreshDesktopOutboxPreview,
                    onPullOutboxAll = viewModel::pullDesktopOutbox,
                )
            }
            SettingsSubPage.DESKTOP_HEALTH -> {
                DesktopHealthAndPairPage(
                    state = state,
                    initialScanMode = healthStartScan,
                    contentPadding = innerPadding,
                    onPairUriChange = viewModel::updatePairUriInput,
                    onPairDesktop = viewModel::pairDesktop,
                    onCheckHealth = viewModel::checkDesktopHealth,
                    onUnpair = viewModel::unpairDesktop,
                    onNotify = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } },
                )
            }
            SettingsSubPage.CLOUD_SYNC -> {
                CloudSyncConfigPage(
                    state = state,
                    contentPadding = innerPadding,
                    onSelectCategory = viewModel::selectCloudCategory,
                    onSelectPreset = viewModel::applyCloudStoragePreset,
                    onUpdateFields = viewModel::updateCloudConfigFields,
                    onDisableCloud = viewModel::disableCloudSyncNow,
                    onTestConnection = viewModel::testCloudConnection,
                    onSaveAndSync = viewModel::saveCloudConfigAndSync,
                    onSyncNow = viewModel::syncAllBooksNow,
                    onRefreshPendingDetails = viewModel::refreshPendingSyncDetails,
                    onRetryPendingOp = viewModel::retryPendingSyncOp,
                    onClearPendingQueue = viewModel::clearPendingSyncQueue,
                )
            }
            SettingsSubPage.TRANSFER_HUB -> {
                TransferHubContent(
                    activeTab = transferTab,
                    onSelectTab = { nextTab ->
                        transferTab = nextTab
                        when (nextTab) {
                            TransferHubTab.SEND -> viewModel.openShareSendDialog(ShareChannel.LAN_DIRECT, SharePresentationMode.QR)
                            TransferHubTab.RECEIVE -> viewModel.openShareReceiveDialog()
                        }
                    },
                    state = state,
                    contentPadding = innerPadding,
                    onOpenBookPicker = { subPage = SettingsSubPage.BOOK_PICKER },
                    onUpdateSendOptions = viewModel::updateShareSendOptions,
                    onToggleSendIncludeBody = viewModel::toggleSendIncludeBody,
                    onStartLan = viewModel::startLanDirectShareNow,
                    onStopLan = viewModel::stopLanDirectShare,
                    onExportOffline = viewModel::exportOfflinePackageNow,
                    onConfigureR2Relay = viewModel::configureCustomR2Relay,
                    onClearR2Relay = viewModel::clearCustomR2Relay,
                    onSendViaR2Relay = viewModel::sendViaR2RelayNow,
                    onUpdateReceiveInput = viewModel::updateReceiveInput,
                    onUpdateReceiveImportProgress = viewModel::updateReceiveImportProgress,
                    onParseReceive = viewModel::parseIncomingShare,
                    onConfirmImport = viewModel::confirmIncomingShareImport,
                    onClearReceivePreview = {
                        viewModel.dismissShareReceiveDialog()
                        viewModel.openShareReceiveDialog()
                    },
                    onNotify = { msg ->
                        uiScope.launch { snackbarHostState.showSnackbar(msg) }
                    },
                )
            }
            SettingsSubPage.BOOK_PICKER -> {
                ShareBookPickerPage(
                    works = state.shareWorks,
                    sendState = state.shareSend,
                    contentPadding = innerPadding,
                    onToggleAll = viewModel::toggleSelectAllShareBooks,
                    onSetAllMode = viewModel::setAllSelectedShareBooksMode,
                    onToggleBook = viewModel::toggleShareBook,
                    onSetBookMode = viewModel::setShareBookMode,
                    onConfirm = {
                        viewModel.confirmShareBookSelection()
                        subPage = SettingsSubPage.TRANSFER_HUB
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsMainContent(
    state: SettingsUiState,
    contentPadding: PaddingValues,
    onOpenScanReceive: () -> Unit,
    onOpenQrShare: () -> Unit,
    onOpenLinkShare: () -> Unit,
    onOpenOfflineShare: () -> Unit,
    onUpdateDeviceName: (String) -> Unit,
    onSelectTheme: (ReaderTheme) -> Unit,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onSelectAlignment: (TextAlignment) -> Unit,
    onToggleVolumeKey: (Boolean) -> Unit,
    onOpenFonts: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenDesktop: () -> Unit,
    onOpenCloudSync: () -> Unit,
    onAddModel: () -> Unit,
    onSetDefaultCompanion: (String) -> Unit,
    onSetDefaultVision: (String) -> Unit,
    onEditModel: (ProviderSummary) -> Unit,
    onTestModel: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    var deviceDialogOpen by remember { mutableStateOf(false) }
    var deviceNameDraft by remember(state.deviceName) { mutableStateOf(state.deviceName) }

    val desktopSync = state.syncStatus?.desktop
    val isPaired = desktopSync?.isPaired == true
    val desktopSummary = when {
        isPaired && desktopSync?.isReachable == true -> "已连接"
        isPaired -> "已配对"
        else -> "未连接"
    }
    val cloudSummary = when (state.syncStatus?.cloudBackend ?: CloudSyncBackend.NONE) {
        CloudSyncBackend.NONE -> "未配置"
        CloudSyncBackend.WEBDAV -> "WebDAV"
        CloudSyncBackend.S3_R2 -> "S3 / R2"
    }
    val activeFontLabel = SYSTEM_FONT_OPTIONS.firstOrNull { it.fontFamily == state.defaultFontFamily }?.title
        ?: state.customFonts.firstOrNull {
            it.displayName == state.defaultFontFamily ||
                it.fontId == state.defaultFontFamily ||
                it.filePath == state.defaultFontFamily
        }?.displayName
        ?: "系统默认"
    val fontSummary = if (state.customFonts.isEmpty()) {
        activeFontLabel
    } else {
        "$activeFontLabel · 已导入 ${state.customFonts.size}"
    }
    val storageSummary = "${formatStorageBytes(state.storageStats.totalBytes)} · L3 ${formatStorageBytes(state.storageStats.l3TotalBytes)}"

    BanReadCenteredLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "quick_share_bar") {
            BanReadSurfaceCard(padding = PaddingValues(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    QuickActionTile(
                        icon = BanReadIcons.QrScan,
                        label = "扫码",
                        onClick = onOpenScanReceive,
                        modifier = Modifier.weight(1f),
                    )
                    QuickActionTile(
                        icon = BanReadIcons.QrCode,
                        label = "二维码",
                        onClick = onOpenQrShare,
                        modifier = Modifier.weight(1f),
                    )
                    QuickActionTile(
                        icon = BanReadIcons.LinkArrow,
                        label = "链接",
                        onClick = onOpenLinkShare,
                        modifier = Modifier.weight(1f),
                    )
                    QuickActionTile(
                        icon = BanReadIcons.Download,
                        label = "离线包",
                        onClick = onOpenOfflineShare,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item(key = "device_identity_card") {
            BanReadSurfaceCard(padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsRowIconBox(icon = BanReadIcons.Smartphone)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.deviceName.ifBlank { state.deviceId.ifBlank { "我的伴读设备" } },
                                color = palette.ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "本机名称 · 跨端进度提示显示此名（ID：${state.deviceId.ifBlank { "-" }}）",
                                color = palette.ink3,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            deviceNameDraft = state.deviceName
                            deviceDialogOpen = true
                        },
                        modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                    ) {
                        Icon(
                            imageVector = BanReadIcons.Edit,
                            contentDescription = "编辑本机设备名称",
                            tint = palette.cinnabar,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        item(key = "reading_card") {
            BanReadSurfaceCard(padding = PaddingValues(0.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ReaderTheme.entries.forEach { themeOption ->
                        val pal = BanReadPalettes.forTheme(themeOption)
                        val selected = state.theme == themeOption
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) palette.cinnabarSoft else Color.Transparent)
                                .border(
                                    width = if (selected) 1.5.dp else 0.dp,
                                    color = if (selected) palette.cinnabar else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .clickable { onSelectTheme(themeOption) }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(pal.paperReading)
                                    .border(1.dp, pal.lineStrong, CircleShape),
                            )
                            Text(
                                text = pal.labelZh,
                                color = if (selected) palette.cinnabar else palette.ink2,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsRowIconBox(icon = BanReadIcons.Sun)
                        Text(
                            text = "阅读时屏幕常亮",
                            color = palette.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Switch(
                        checked = state.keepScreenOn,
                        onCheckedChange = onToggleKeepScreenOn,
                    )
                }
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsRowIconBox(icon = BanReadIcons.AlignJustify)
                        Text(
                            text = "正文对齐",
                            color = palette.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Surface(
                        color = palette.surfaceSubtle,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(palette.borderWidth, palette.line),
                    ) {
                        Row(
                            modifier = Modifier.padding(2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            listOf(
                                TextAlignment.JUSTIFY to "两端对齐",
                                TextAlignment.LEFT to "左对齐",
                            ).forEach { (align, label) ->
                                val selected = state.defaultAlignment == align
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(if (selected) palette.surface else Color.Transparent)
                                        .clickable { onSelectAlignment(align) }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) palette.cinnabar else palette.ink2,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingsRowIconBox(icon = BanReadIcons.VolumeKeys)
                        Text(
                            text = "音量键翻页",
                            color = palette.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Switch(
                        checked = state.volumeKeyPageTurn,
                        onCheckedChange = onToggleVolumeKey,
                    )
                }
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                SettingsNavRow(
                    icon = BanReadIcons.Font,
                    title = "字体管理",
                    value = fontSummary,
                    onClick = onOpenFonts,
                )
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                SettingsNavRow(
                    icon = BanReadIcons.Storage,
                    title = "存储与缓存管理",
                    value = storageSummary,
                    onClick = onOpenStorage,
                )
            }
        }

        item(key = "sync_card") {
            BanReadSurfaceCard(padding = PaddingValues(0.dp)) {
                SettingsNavRow(
                    icon = BanReadIcons.DesktopTerminal,
                    title = "桌面连接",
                    value = desktopSummary,
                    statusDotColor = if (isPaired) palette.pine else palette.lineStrong,
                    onClick = onOpenDesktop,
                )
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                SettingsNavRow(
                    icon = BanReadIcons.CloudSync,
                    title = "云端同步",
                    value = cloudSummary,
                    statusDotColor = if ((state.syncStatus?.cloudBackend ?: CloudSyncBackend.NONE) != CloudSyncBackend.NONE) {
                        palette.pine
                    } else {
                        null
                    },
                    onClick = onOpenCloudSync,
                )
            }
        }

        item(key = "byok_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = BanReadIcons.Sparkles,
                        contentDescription = null,
                        tint = palette.cinnabar,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "AI 模型（BYOK）",
                        color = palette.ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                SmallIconPillButton(
                    label = "添加模型",
                    icon = IconAdd,
                    onClick = onAddModel,
                )
            }
        }

        if (state.providers.isEmpty()) {
            item(key = "byok_empty") {
                BanReadSurfaceCard(padding = PaddingValues(18.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "尚未配置自定义模型",
                            color = palette.ink,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        Text(
                            text = "支持 DeepSeek、OpenRouter、OpenCode Zen、Gemini、Claude 与本地 Ollama，密钥由本机 Keystore 加密存储。",
                            color = palette.ink3,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                        CompactActionButton(
                            label = "+ 添加模型",
                            primary = true,
                            onClick = onAddModel,
                        )
                    }
                }
            }
        } else {
            items(state.providers, key = { it.id }) { summary ->
                SwipeToDeleteProviderCard(
                    summary = summary,
                    connectionStatus = state.connectionStatuses[summary.id],
                    isTesting = summary.id in state.testingProviderIds,
                    onSetDefaultCompanion = { onSetDefaultCompanion(summary.id) },
                    onSetDefaultVision = { onSetDefaultVision(summary.id) },
                    onEdit = { onEditModel(summary) },
                    onTest = { onTestModel(summary.id) },
                    onDelete = { onDeleteModel(summary.id) },
                )
            }
            item(key = "models_footer") {
                Text(
                    text = "密钥已由 Keystore 加密保管 · 向左滑卡片或点垃圾桶可移除",
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (deviceDialogOpen) {
        AlertDialog(
            onDismissRequest = { deviceDialogOpen = false },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink2,
            title = { Text("修改本机设备名称") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "用于在多端进度提示与分片同步中标识本设备（例如 Boox Leaf3、主力机）。",
                        color = palette.ink3,
                        fontSize = 12.sp,
                    )
                    OutlinedTextField(
                        value = deviceNameDraft,
                        onValueChange = { deviceNameDraft = it },
                        label = { Text("设备名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deviceDialogOpen = false
                        onUpdateDeviceName(deviceNameDraft)
                    },
                ) {
                    Text("保存", color = palette.cinnabar)
                }
            },
            dismissButton = {
                TextButton(onClick = { deviceDialogOpen = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun FontsManagementPage(
    defaultFontFamily: String,
    customFonts: List<RegisteredFont>,
    feedback: FontFeedbackBanner?,
    contentPadding: PaddingValues,
    onSelectFont: (fontFamily: String, displayName: String) -> Unit,
    onImportFont: () -> Unit,
    onDeleteFont: (String) -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var pendingDeleteFont by remember { mutableStateOf<RegisteredFont?>(null) }

    val selectedCustom = remember(defaultFontFamily, customFonts) {
        customFonts.firstOrNull {
            it.displayName == defaultFontFamily ||
                it.fontId == defaultFontFamily ||
                it.filePath == defaultFontFamily
        }
    }
    val previewFontFamily: FontFamily = remember(defaultFontFamily, selectedCustom?.filePath) {
        val customPath = selectedCustom?.filePath.orEmpty()
        if (customPath.isNotBlank() && File(customPath).isFile) {
            runCatching { FontFamily(Typeface.createFromFile(customPath)) }.getOrDefault(FontFamily.Serif)
        } else {
            when (defaultFontFamily) {
                "Noto Serif CJK SC" -> FontFamily.Serif
                "Noto Sans CJK SC" -> FontFamily.SansSerif
                else -> FontFamily.Default
            }
        }
    }
    val activeLabel = SYSTEM_FONT_OPTIONS.firstOrNull { it.fontFamily == defaultFontFamily }?.title
        ?: selectedCustom?.displayName
        ?: "系统默认"

    BanReadCenteredLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "font_preview") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = palette.paperReading,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(palette.borderWidth, palette.line),
                shadowElevation = palette.cardElevation,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "实时排版字样预览",
                            color = palette.ink3,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        SingleLinePill(
                            text = activeLabel,
                            containerColor = palette.cinnabarSoft,
                            contentColor = palette.cinnabar,
                            borderColor = palette.cinnabar,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "春江潮水连海平，海上明月共潮生。文字承载思绪，慢读自有回甘。",
                        color = palette.ink,
                        fontFamily = previewFontFamily,
                        fontSize = 16.sp,
                        lineHeight = 25.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Good typography preserves calm attention across long chapters and bilingual notes.",
                        color = palette.ink2,
                        fontFamily = previewFontFamily,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
        }

        if (feedback != null) {
            item(key = "font_feedback") {
                val (fg, bg) = when (feedback.tone) {
                    FeedbackTone.SUCCESS -> palette.pine to palette.pineSoft
                    FeedbackTone.WARNING -> palette.amber to palette.amberSoft
                    FeedbackTone.ERROR -> palette.danger to palette.danger.copy(alpha = 0.08f)
                }
                Surface(
                    color = bg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(palette.borderWidth, fg),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = feedback.message,
                            color = fg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        IconButton(
                            onClick = onDismissFeedback,
                            modifier = Modifier.sizeIn(minWidth = 36.dp, minHeight = 36.dp),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭提示", tint = fg, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        item(key = "system_fonts_header") {
            Text(
                text = "系统内置字族",
                color = palette.ink3,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item(key = "system_fonts_card") {
            BanReadSurfaceCard(padding = PaddingValues(0.dp)) {
                SYSTEM_FONT_OPTIONS.forEachIndexed { idx, opt ->
                    if (idx > 0) {
                        HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    }
                    val selected = defaultFontFamily == opt.fontFamily
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectFont(opt.fontFamily, opt.title) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(opt.title, color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(opt.subtitle, color = palette.ink3, fontSize = 11.5.sp)
                        }
                        if (selected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "已选中",
                                tint = palette.cinnabar,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        item(key = "custom_fonts_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已导入自定义字体（${customFonts.size}）",
                    color = palette.ink3,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                SmallIconPillButton(
                    label = "导入 .ttf/.otf/.ttc",
                    icon = IconAdd,
                    onClick = onImportFont,
                )
            }
        }

        if (customFonts.isEmpty()) {
            item(key = "custom_fonts_empty") {
                BanReadSurfaceCard(padding = PaddingValues(16.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("尚未导入自定义字体", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "导入时将校验真实 SFNT 文件头并按 SHA-256 指纹与字族名自动去重。",
                            color = palette.ink3,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                        CompactActionButton(
                            label = "+ 从本机选择字体文件",
                            primary = true,
                            onClick = onImportFont,
                        )
                    }
                }
            }
        } else {
            items(customFonts, key = { it.fontId }) { font ->
                val isSelected = defaultFontFamily == font.displayName ||
                    defaultFontFamily == font.fontId ||
                    defaultFontFamily == font.filePath
                BanReadSurfaceCard(highlighted = isSelected, padding = PaddingValues(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onSelectFont(font.displayName, font.displayName) }
                                .padding(end = 8.dp),
                        ) {
                            Text(
                                text = font.displayName,
                                color = palette.ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = buildList {
                                if (font.fileSizeBytes > 0L) add(formatStorageBytes(font.fileSizeBytes))
                                if (font.sha256.isNotBlank()) add("SHA-256 ${font.sha256.take(8)}")
                            }.joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(meta, color = palette.ink3, fontSize = 11.5.sp)
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SingleLinePill(
                                text = if (isSelected) "使用中" else "选用",
                                containerColor = if (isSelected) palette.cinnabarSoft else palette.surfaceSubtle,
                                contentColor = if (isSelected) palette.cinnabar else palette.ink2,
                                borderColor = if (isSelected) palette.cinnabar else palette.line,
                                onClick = { onSelectFont(font.displayName, font.displayName) },
                            )
                            IconButton(
                                onClick = { pendingDeleteFont = font },
                                modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                            ) {
                                Icon(
                                    imageVector = BanReadIcons.Trash,
                                    contentDescription = "删除字体 ${font.displayName}",
                                    tint = palette.danger,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteFont?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteFont = null },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink2,
            title = { Text("删除自定义字体") },
            text = {
                Text("确定移除字体「${target.displayName}」？若当前正文正在使用该字体，将自动安全回退为「系统默认」。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteFont = null
                        onDeleteFont(target.fontId)
                    },
                ) {
                    Text("确认删除", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFont = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun StorageManagementPage(
    stats: StorageStatsState,
    contentPadding: PaddingValues,
    onCleanStorage: (StorageCleanKind) -> Unit,
) {
    val palette = BanReadTheme.palette
    var pendingClean by remember { mutableStateOf<StorageCleanKind?>(null) }

    BanReadCenteredLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "storage_summary") {
            BanReadSurfaceCard(padding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("伴读总存储占用", color = palette.ink3, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (stats.isLoading) "正在统计…" else formatStorageBytes(stats.totalBytes),
                            color = palette.ink,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    SingleLinePill(
                        text = "${stats.booksCount} 本书籍",
                        containerColor = palette.surfaceSubtle,
                        contentColor = palette.ink2,
                        borderColor = palette.line,
                    )
                }
            }
        }

        item(key = "storage_books") {
            BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("原始书籍文件", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "占用 ${formatStorageBytes(stats.originalBooksBytes)} · 包含 EPUB / PDF / TXT / .bcbook 原件",
                            color = palette.ink3,
                            fontSize = 12.sp,
                        )
                    }
                    SingleLinePill(
                        text = "只读受保护",
                        containerColor = palette.pineSoft,
                        contentColor = palette.pine,
                        borderColor = palette.pine,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "为防止误删重要藏书，原文件不可从设置页批量清理；如需移除某本书，请在书架长按或进入详情页删除。",
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                )
            }
        }

        item(key = "storage_compiled") {
            BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("排版编译缓存（compiled）", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "占用 ${formatStorageBytes(stats.compiledCacheBytes)}",
                            color = palette.cinnabar,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    CompactActionButton(
                        label = if (stats.isCleaningKind == StorageCleanKind.COMPILED) "清理中…" else "安全清理",
                        enabled = stats.isCleaningKind == null && stats.compiledCacheBytes > 0L,
                        onClick = { pendingClean = StorageCleanKind.COMPILED },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "清空后下次打开书籍时会自动无损重新编译，绝不丢失划线、笔记与当前阅读位置。",
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                )
            }
        }

        item(key = "storage_l3") {
            val limit = stats.l3LimitBytes.coerceAtLeast(1L)
            val progress = (stats.l3TotalBytes.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
            BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("L3 AI 伴读缓存", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "${formatStorageBytes(stats.l3TotalBytes)} / ${formatStorageBytes(stats.l3LimitBytes)} 上限",
                            color = palette.ink2,
                            fontSize = 12.sp,
                        )
                    }
                    CompactActionButton(
                        label = if (stats.isCleaningKind == StorageCleanKind.L3_UNPINNED) "清理中…" else "清理未固定缓存",
                        enabled = stats.isCleaningKind == null && stats.l3UnpinnedBytes > 0L,
                        onClick = { pendingClean = StorageCleanKind.L3_UNPINNED },
                    )
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    color = palette.cinnabar,
                    trackColor = palette.surfaceSubtle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "已固定（Pin）保留 ${stats.l3PinnedCount} 条（${formatStorageBytes(stats.l3PinnedBytes)}）· 可安全清理 ${formatStorageBytes(stats.l3UnpinnedBytes)}",
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                )
            }
        }

        item(key = "storage_temp") {
            BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("临时下载与导出包残留", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "占用 ${formatStorageBytes(stats.tempResidualBytes)} · downloads / share_exports",
                            color = palette.ink3,
                            fontSize = 12.sp,
                        )
                    }
                    CompactActionButton(
                        label = if (stats.isCleaningKind == StorageCleanKind.TEMP_RESIDUALS) "清理中…" else "一键清理",
                        enabled = stats.isCleaningKind == null && stats.tempResidualBytes > 0L,
                        onClick = { pendingClean = StorageCleanKind.TEMP_RESIDUALS },
                    )
                }
            }
        }
    }

    pendingClean?.let { kind ->
        val (title, body) = when (kind) {
            StorageCleanKind.COMPILED -> "清理排版编译缓存" to
                "确定清理 ${formatStorageBytes(stats.compiledCacheBytes)} 编译缓存吗？打开书籍时会自动按需重建，不影响阅读进度和批注。"
            StorageCleanKind.L3_UNPINNED -> "清理未固定 AI 缓存" to
                "将清除所有未固定的 L3 伴读缓存（${formatStorageBytes(stats.l3UnpinnedBytes)}），已手动固定的 ${stats.l3PinnedCount} 条重要 AI 结果将完整保留。"
            StorageCleanKind.TEMP_RESIDUALS -> "清理临时文件与导出包残留" to
                "将移除未完成的下载分片及历史分享导出文件（${formatStorageBytes(stats.tempResidualBytes)}）。"
        }
        AlertDialog(
            onDismissRequest = { pendingClean = null },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink2,
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingClean = null
                        onCleanStorage(kind)
                    },
                ) {
                    Text("确认清理", color = palette.cinnabar)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingClean = null }) {
                    Text("取消")
                }
            },
        )
    }
}

private fun formatStorageBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${maxOf(1L, bytes / 1024L)} KB"
    bytes < 1024L * 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        color = palette.surfaceSubtle,
        shape = RoundedCornerShape(11.dp),
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.ink,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                color = palette.ink,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun SettingsRowIconBox(glyph: String? = null, icon: ImageVector? = null) {
    val palette = BanReadTheme.palette
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(palette.surfaceSubtle),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.ink2,
                modifier = Modifier.size(16.dp),
            )
        } else {
            Text(
                text = glyph.orEmpty(),
                color = palette.ink2,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector? = null,
    glyph: String? = null,
    title: String,
    value: String,
    statusDotColor: Color? = null,
    onClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsRowIconBox(glyph = glyph, icon = icon)
            Text(
                text = title,
                color = palette.ink,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (statusDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(statusDotColor),
                )
            }
            Text(
                text = value,
                color = palette.ink3,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = BanReadIcons.ChevronRight,
                contentDescription = null,
                tint = palette.ink3,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SwipeToDeleteProviderCard(
    summary: ProviderSummary,
    connectionStatus: String?,
    isTesting: Boolean,
    onSetDefaultCompanion: () -> Unit,
    onSetDefaultVision: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onDelete()
                true
            } else {
                false
            }
        },
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.dangerSoft)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "松手删除",
                        color = palette.danger,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                    )
                    Icon(
                        imageVector = BanReadIcons.Trash,
                        contentDescription = "左滑删除",
                        tint = palette.danger,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
    ) {
        val (presetBadge, cleanTitle) = SettingsViewModel.formatProviderCardTitle(summary)
        val metaParts = buildList {
            if (presetBadge != null) add(presetBadge)
            if (summary.capabilities.supportsVision) add("支持识图")
            add("思考:${summary.thinkingLevel.labelZh}")
        }.joinToString(" · ")

        BanReadSurfaceCard(highlighted = summary.isDefaultCompanion) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onEdit)
                        .padding(end = 6.dp),
                ) {
                    Text(
                        text = cleanTitle,
                        color = palette.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = metaParts,
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactActionButton(label = "编辑", onClick = onEdit)
                    CompactActionButton(
                        label = if (isTesting) "测试中" else "测速",
                        enabled = !isTesting,
                        onClick = onTest,
                    )
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.sizeIn(minWidth = 40.dp, minHeight = 40.dp),
                    ) {
                        Icon(
                            imageVector = BanReadIcons.Trash,
                            contentDescription = "删除 ${cleanTitle}",
                            tint = palette.danger,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }

            if (!connectionStatus.isNullOrBlank()) {
                Spacer(Modifier.height(5.dp))
                Text(
                    text = connectionStatus,
                    color = if (connectionStatus.startsWith("连接失败")) palette.danger else palette.pine,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Spacer(Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SingleLinePill(
                    text = if (summary.isDefaultCompanion) "● 默认伴读" else "○ 默认伴读",
                    containerColor = if (summary.isDefaultCompanion) palette.cinnabarSoft else palette.surfaceSubtle,
                    contentColor = if (summary.isDefaultCompanion) palette.cinnabar else palette.ink2,
                    borderColor = if (summary.isDefaultCompanion) palette.cinnabar else palette.line,
                    onClick = onSetDefaultCompanion,
                )
                if (summary.capabilities.supportsVision) {
                    SingleLinePill(
                        text = if (summary.isDefaultVision) "● 默认识图" else "○ 默认识图",
                        containerColor = if (summary.isDefaultVision) palette.pineSoft else palette.surfaceSubtle,
                        contentColor = if (summary.isDefaultVision) palette.pine else palette.ink2,
                        borderColor = if (summary.isDefaultVision) palette.pine else palette.line,
                        onClick = onSetDefaultVision,
                    )
                }
            }
        }
    }
}
