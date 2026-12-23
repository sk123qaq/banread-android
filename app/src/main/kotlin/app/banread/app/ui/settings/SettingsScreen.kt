package app.banread.app.ui.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.runCatchingCancellable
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import app.banread.app.ui.components.BanReadThemeDots
import app.banread.app.ui.components.banReadSwitchColors
import app.banread.app.ui.components.BanReadTopBar
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.IconAdd
import app.banread.app.ui.components.MainTab
import app.banread.app.ui.components.SmallIconPillButton
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ByteSizeFormatter
import app.banread.model.ProviderSummary
import app.banread.model.ReaderTheme
import app.banread.model.TextAlignment
import app.banread.sync.CloudSyncBackend
import java.io.File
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    byokViewModel: ByokSettingsViewModel,
    syncViewModel: SyncSettingsViewModel,
    shareViewModel: ShareHubViewModel,
    appearanceViewModel: AppearanceSettingsViewModel,
    onOpenBookshelf: () -> Unit,
) {
    val viewModel = shareViewModel
    val byokState by byokViewModel.uiState.collectAsState()
    val syncState by syncViewModel.uiState.collectAsState()
    val shareState by shareViewModel.uiState.collectAsState()
    val appearanceState by appearanceViewModel.uiState.collectAsState()
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val mainListState = rememberLazyListState()
    val uiScope = rememberCoroutineScope()
    var subPage by rememberSaveable { mutableStateOf(SettingsSubPage.MAIN) }
    var transferTab by rememberSaveable { mutableStateOf(TransferHubTab.SEND) }
    var catalogSearchOpen by remember { mutableStateOf(false) }
    var healthStartScan by remember { mutableStateOf(false) }

    val localWorkIds = syncState.localWorkIds

    fun openSendHub() {
        transferTab = TransferHubTab.SEND
        viewModel.openShareSendDialog()
        subPage = SettingsSubPage.TRANSFER_HUB
    }

    fun openReceiveHub() {
        transferTab = TransferHubTab.RECEIVE
        viewModel.openShareReceiveDialog()
        subPage = SettingsSubPage.TRANSFER_HUB
    }

    fun closeTransferHub() {
        shareViewModel.dismissShareSendDialog()
        shareViewModel.dismissShareReceiveDialog()
        subPage = SettingsSubPage.MAIN
    }

    fun openDesktopHome() {
        subPage = SettingsSubPage.DESKTOP
        if (syncState.syncStatus?.desktop?.isPaired == true) {
            syncViewModel.refreshDesktopOutboxPreview()
            syncViewModel.loadDesktopCatalog()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val isConfigChange = (context as? android.app.Activity)?.isChangingConfigurations == true
            if (!isConfigChange) {
                shareViewModel.dismissShareSendDialog()
                shareViewModel.dismissShareReceiveDialog()
            }
        }
    }

    LaunchedEffect(subPage) {
        if (subPage == SettingsSubPage.STORAGE) {
            appearanceViewModel.refreshStorageStats()
        }
    }

    LaunchedEffect(shareState.shareReceive.isOpen) {
        if (shareState.shareReceive.isOpen && subPage != SettingsSubPage.TRANSFER_HUB) {
            transferTab = TransferHubTab.RECEIVE
            subPage = SettingsSubPage.TRANSFER_HUB
        }
    }

    LaunchedEffect(shareState.shareSend.isOpen) {
        if (shareState.shareSend.isOpen &&
            subPage != SettingsSubPage.TRANSFER_HUB &&
            subPage != SettingsSubPage.BOOK_PICKER
        ) {
            transferTab = TransferHubTab.SEND
            subPage = SettingsSubPage.TRANSFER_HUB
        }
    }

    LaunchedEffect(shareState.shareSend.pendingSystemSharePaths) {
        val paths = shareState.shareSend.pendingSystemSharePaths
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
        shareViewModel.consumePendingSystemSharePaths()
    }

    LaunchedEffect(appearanceState.pendingDiagnosticExportPath) {
        val exportPath = appearanceState.pendingDiagnosticExportPath ?: return@LaunchedEffect
        val file = File(exportPath)
        if (file.isFile) {
            val uri = runCatchingCancellable {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.onFailure { err ->
                BanReadLog.w("SettingsScreen", "Failed to build FileProvider URI for diagnostic export", err)
            }.getOrNull()
            if (uri != null) {
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("banread_diagnostics", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    context.startActivity(Intent.createChooser(sendIntent, "导出诊断日志"))
                } catch (e: ActivityNotFoundException) {
                    BanReadLog.w("SettingsScreen", "No activity found to share diagnostic log bundle", e)
                    appearanceViewModel.notifyDiagnosticShareFailed("未找到可接收文本日志的分享应用，文件已保存至应用诊断目录")
                }
            } else {
                appearanceViewModel.notifyDiagnosticShareFailed("诊断日志导出 URI 创建失败")
            }
        }
        appearanceViewModel.consumePendingDiagnosticExport()
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            appearanceViewModel.importCustomFont(uri.toString())
        }
    }

    LaunchedEffect(byokState.pendingUndoSnapshot, byokState.snackbarMessage) {
        val undoSnap = byokState.pendingUndoSnapshot
        val msg = byokState.snackbarMessage ?: return@LaunchedEffect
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
                byokViewModel.undoDeleteProvider()
            } else {
                byokViewModel.clearUndoSnapshot()
            }
            byokViewModel.clearSnackbarMessage()
        } else {
            snackbarHostState.showSnackbar(msg)
            byokViewModel.clearSnackbarMessage()
        }
    }

    LaunchedEffect(syncState.snackbarMessage) {
        val msg = syncState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        syncViewModel.clearSnackbarMessage()
    }

    LaunchedEffect(shareState.snackbarMessage) {
        val msg = shareState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        shareViewModel.clearSnackbarMessage()
    }

    LaunchedEffect(appearanceState.snackbarMessage) {
        val msg = appearanceState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        appearanceViewModel.clearSnackbarMessage()
    }

    if (byokState.editor.isOpen) {
        ByokEditorPage(
            editor = byokState.editor,
            onApplyPreset = byokViewModel::applyPreset,
            onKindChange = byokViewModel::updateEditorKind,
            onEndpointChange = byokViewModel::updateEditorEndpoint,
            onApiKeyChange = byokViewModel::updateEditorApiKey,
            onToggleKeyVisibility = byokViewModel::toggleEditorApiKeyVisibility,
            onModelIdChange = byokViewModel::updateEditorModelId,
            onFetchModels = byokViewModel::fetchAvailableModels,
            onSelectDiscoveredModel = byokViewModel::selectDiscoveredModel,
            onThinkingLevelChange = byokViewModel::updateEditorThinkingLevel,
            onDisplayNameChange = byokViewModel::updateEditorDisplayName,
            onVisionChange = byokViewModel::updateEditorSupportsVision,
            onDefaultCompanionChange = byokViewModel::updateEditorDefaultCompanion,
            onDefaultVisionChange = byokViewModel::updateEditorDefaultVision,
            onRemove = byokViewModel::removeEditingProvider,
            onSave = byokViewModel::saveByokEditor,
            onDismiss = byokViewModel::dismissByokDialog,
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
                                onClick = appearanceViewModel::refreshStorageStats,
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
                            if (syncState.syncStatus?.desktop?.isPaired == true) {
                                IconButton(
                                    onClick = {
                                        syncViewModel.checkDesktopHealth()
                                        syncViewModel.refreshDesktopOutboxPreview()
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
                                    if (!catalogSearchOpen) syncViewModel.updateDesktopCatalogQuery("")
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
                                onClick = syncViewModel::refreshDesktopOutboxPreview,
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
                    val selectedCount = shareState.shareWorks.count {
                        shareState.shareSend.bookSelections[it.workId]?.selected == true
                    }
                    BanReadTopBar(
                        title = "选择分享书籍",
                        onBack = { subPage = SettingsSubPage.TRANSFER_HUB },
                        actions = {
                            Text(
                                text = "$selectedCount/${shareState.shareWorks.size}",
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
                    byokState = byokState,
                    syncState = syncState,
                    appearanceState = appearanceState,
                    listState = mainListState,
                    contentPadding = innerPadding,
                    onOpenScanReceive = ::openReceiveHub,
                    onOpenSendShare = ::openSendHub,
                    onUpdateDeviceName = appearanceViewModel::updateDeviceName,
                    onSelectTheme = appearanceViewModel::selectTheme,
                    onToggleKeepScreenOn = appearanceViewModel::toggleKeepScreenOn,
                    onSelectAlignment = appearanceViewModel::setDefaultAlignment,
                    onToggleVolumeKey = appearanceViewModel::toggleVolumeKeyPageTurn,
                    onOpenFonts = { subPage = SettingsSubPage.FONTS },
                    onOpenStorage = {
                        appearanceViewModel.refreshStorageStats()
                        subPage = SettingsSubPage.STORAGE
                    },
                    onOpenDesktop = ::openDesktopHome,
                    onOpenCloudSync = {
                        syncViewModel.openCloudSyncPage()
                        subPage = SettingsSubPage.CLOUD_SYNC
                    },
                    onAddModel = byokViewModel::openAddByokDialog,
                    onSetDefaultCompanion = byokViewModel::setDefaultCompanion,
                    onSetDefaultVision = byokViewModel::setDefaultVision,
                    onEditModel = byokViewModel::openEditByokDialog,
                    onTestModel = byokViewModel::testProviderConnection,
                    onDeleteModel = byokViewModel::deleteProvider,
                )
            }
            SettingsSubPage.FONTS -> {
                FontsManagementPage(
                    defaultFontFamily = appearanceState.defaultFontFamily,
                    customFonts = appearanceState.customFonts,
                    feedback = appearanceState.fontFeedback,
                    contentPadding = innerPadding,
                    onSelectFont = appearanceViewModel::selectDefaultFont,
                    onImportFont = { fontPickerLauncher.launch(arrayOf("font/*", "application/octet-stream", "*/*")) },
                    onDeleteFont = appearanceViewModel::deleteCustomFont,
                    onDismissFeedback = appearanceViewModel::clearFontFeedback,
                )
            }
            SettingsSubPage.STORAGE -> {
                StorageManagementPage(
                    stats = appearanceState.storageStats,
                    contentPadding = innerPadding,
                    onCleanStorage = appearanceViewModel::cleanStorage,
                    diagnosticLogBytes = appearanceState.diagnosticLogBytes,
                    isExportingDiagnostics = appearanceState.isExportingDiagnostics,
                    onExportDiagnostics = { appearanceViewModel.exportDiagnosticLogs() },
                    onClearDiagnostics = appearanceViewModel::clearDiagnosticLogs,
                )
            }
            SettingsSubPage.DESKTOP -> {
                DesktopConnectionHomePage(
                    state = syncState,
                    contentPadding = innerPadding,
                    onPairUriChange = syncViewModel::updatePairUriInput,
                    onPairDesktop = syncViewModel::pairDesktop,
                    onOpenPullPage = {
                        syncViewModel.refreshDesktopOutboxPreview()
                        subPage = SettingsSubPage.DESKTOP_PULL
                    },
                    onOpenCatalogPage = {
                        syncViewModel.loadDesktopCatalog()
                        subPage = SettingsSubPage.DESKTOP_CATALOG
                    },
                    onOpenHealthPage = { startScan ->
                        healthStartScan = startScan
                        subPage = SettingsSubPage.DESKTOP_HEALTH
                    },
                    onUnpair = syncViewModel::unpairDesktop,
                    onNotify = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } },
                )
            }
            SettingsSubPage.DESKTOP_CATALOG -> {
                DesktopCatalogPage(
                    panel = syncState.desktopSync,
                    localWorkIds = localWorkIds,
                    searchOpen = catalogSearchOpen,
                    contentPadding = innerPadding,
                    onQueryChange = syncViewModel::updateDesktopCatalogQuery,
                    onSearchSubmit = syncViewModel::loadDesktopCatalog,
                    onSelectFilterTab = syncViewModel::setDesktopCatalogFilterTab,
                    onToggleSelectBook = syncViewModel::toggleCatalogBookSelection,
                    onSelectAllVisible = syncViewModel::selectAllCatalogBooks,
                    onDeselectAllVisible = syncViewModel::deselectAllCatalogBooks,
                    onPullSingleBook = syncViewModel::pullSingleStudyPack,
                    onUpdateCompanionCache = syncViewModel::updateDesktopCompanionCache,
                    onPullSelectedBooks = syncViewModel::pullSelectedStudyPacks,
                )
            }
            SettingsSubPage.DESKTOP_PULL -> {
                DesktopPullOutboxPage(
                    panel = syncState.desktopSync,
                    localWorkIds = localWorkIds,
                    contentPadding = innerPadding,
                    onRefreshOutbox = syncViewModel::refreshDesktopOutboxPreview,
                    onPullOutboxAll = syncViewModel::pullDesktopOutbox,
                )
            }
            SettingsSubPage.DESKTOP_HEALTH -> {
                DesktopHealthAndPairPage(
                    state = syncState,
                    initialScanMode = healthStartScan,
                    contentPadding = innerPadding,
                    onPairUriChange = syncViewModel::updatePairUriInput,
                    onPairDesktop = syncViewModel::pairDesktop,
                    onCheckHealth = syncViewModel::checkDesktopHealth,
                    onUnpair = syncViewModel::unpairDesktop,
                    onNotify = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } },
                )
            }
            SettingsSubPage.CLOUD_SYNC -> {
                CloudSyncConfigPage(
                    state = syncState,
                    contentPadding = innerPadding,
                    onSelectCategory = syncViewModel::selectCloudCategory,
                    onSelectPreset = syncViewModel::applyCloudStoragePreset,
                    onUpdateFields = syncViewModel::updateCloudConfigFields,
                    onDisableCloud = syncViewModel::disableCloudSyncNow,
                    onTestConnection = syncViewModel::testCloudConnection,
                    onSaveAndSync = syncViewModel::saveCloudConfigAndSync,
                    onSyncNow = syncViewModel::syncAllBooksNow,
                    onRefreshPendingDetails = syncViewModel::refreshPendingSyncDetails,
                    onRetryPendingOp = syncViewModel::retryPendingSyncOp,
                    onClearPendingQueue = syncViewModel::clearPendingSyncQueue,
                )
            }
            SettingsSubPage.TRANSFER_HUB -> {
                TransferHubContent(
                    activeTab = transferTab,
                    onSelectTab = { nextTab ->
                        transferTab = nextTab
                        when (nextTab) {
                            TransferHubTab.SEND -> shareViewModel.openShareSendDialog()
                            TransferHubTab.RECEIVE -> shareViewModel.openShareReceiveDialog()
                        }
                    },
                    state = shareState,
                    contentPadding = innerPadding,
                    onOpenBookPicker = { subPage = SettingsSubPage.BOOK_PICKER },
                    onUpdateSendOptions = shareViewModel::updateShareSendOptions,
                    onToggleSendIncludeBody = shareViewModel::toggleSendIncludeBody,
                    onStartLan = shareViewModel::startLanDirectShareNow,
                    onStopLan = shareViewModel::stopLanDirectShare,
                    onExportOffline = shareViewModel::exportOfflinePackageNow,
                    onConfigureR2Relay = shareViewModel::configureCustomR2Relay,
                    onClearR2Relay = shareViewModel::clearCustomR2Relay,
                    onSendViaR2Relay = shareViewModel::sendViaR2RelayNow,
                    onUpdateReceiveInput = shareViewModel::updateReceiveInput,
                    onUpdateReceiveImportProgress = shareViewModel::updateReceiveImportProgress,
                    onParseReceive = shareViewModel::parseIncomingShare,
                    onConfirmImport = shareViewModel::confirmIncomingShareImport,
                    onClearReceivePreview = {
                        shareViewModel.dismissShareReceiveDialog()
                        shareViewModel.openShareReceiveDialog()
                    },
                    onNotify = { msg ->
                        uiScope.launch { snackbarHostState.showSnackbar(msg) }
                    },
                )
            }
            SettingsSubPage.BOOK_PICKER -> {
                ShareBookPickerPage(
                    works = shareState.shareWorks,
                    sendState = shareState.shareSend,
                    contentPadding = innerPadding,
                    onToggleAll = shareViewModel::toggleSelectAllShareBooks,
                    onSetAllMode = shareViewModel::setAllSelectedShareBooksMode,
                    onToggleBook = shareViewModel::toggleShareBook,
                    onSetBookMode = shareViewModel::setShareBookMode,
                    onConfirm = {
                        shareViewModel.confirmShareBookSelection()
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
    byokState: ByokUiState,
    syncState: SyncSettingsUiState,
    appearanceState: AppearanceSettingsUiState,
    listState: LazyListState,
    contentPadding: PaddingValues,
    onOpenScanReceive: () -> Unit,
    onOpenSendShare: () -> Unit,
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
    var deviceNameDraft by remember(appearanceState.deviceName) { mutableStateOf(appearanceState.deviceName) }

    val desktopSync = syncState.syncStatus?.desktop
    val isPaired = desktopSync?.isPaired == true
    val desktopSummary = when {
        isPaired && desktopSync?.isReachable == true -> "已连接"
        isPaired -> "已配对"
        else -> "未连接"
    }
    val cloudSummary = when (syncState.syncStatus?.cloudBackend ?: CloudSyncBackend.NONE) {
        CloudSyncBackend.NONE -> "未配置"
        CloudSyncBackend.WEBDAV -> "WebDAV"
        CloudSyncBackend.S3_R2 -> "S3 / R2"
    }
    val activeFontLabel = SYSTEM_FONT_OPTIONS.firstOrNull { it.fontFamily == appearanceState.defaultFontFamily }?.title
        ?: appearanceState.customFonts.firstOrNull {
            it.displayName == appearanceState.defaultFontFamily ||
                it.fontId == appearanceState.defaultFontFamily ||
                it.filePath == appearanceState.defaultFontFamily
        }?.displayName
        ?: "系统默认"
    val fontSummary = if (appearanceState.customFonts.isEmpty()) {
        activeFontLabel
    } else {
        "$activeFontLabel · 已导入 ${appearanceState.customFonts.size}"
    }
    val storageSummary = "${ByteSizeFormatter.formatCompact(appearanceState.storageStats.totalBytes)} · 伴读缓存 ${ByteSizeFormatter.formatCompact(appearanceState.storageStats.l3TotalBytes)}"

    BanReadCenteredLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        state = listState,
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
                        label = "扫码接收",
                        onClick = onOpenScanReceive,
                        modifier = Modifier.weight(1f),
                    )
                    QuickActionTile(
                        icon = BanReadIcons.Upload,
                        label = "发送书籍 / 笔记",
                        onClick = onOpenSendShare,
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
                                text = appearanceState.deviceName.ifBlank { appearanceState.deviceId.ifBlank { "我的伴读设备" } },
                                color = palette.ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "本机名称 · 跨端进度提示显示此名",
                                color = palette.ink3,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            deviceNameDraft = appearanceState.deviceName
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
                Text(
                    text = "阅读主题",
                    color = palette.ink2,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 2.dp),
                )
                ReaderTheme.entries.chunked(4).forEachIndexed { rowIndex, rowThemes ->
                    if (rowIndex > 0) {
                        HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        rowThemes.forEach { themeOption ->
                            val pal = BanReadPalettes.forTheme(themeOption)
                            val selected = appearanceState.theme == themeOption
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(palette.cornerButton))
                                    .background(if (selected) palette.selectedContainer else Color.Transparent)
                                    .border(
                                        width = if (selected) 1.5.dp else 0.dp,
                                        color = if (selected) palette.cinnabar else Color.Transparent,
                                        shape = RoundedCornerShape(palette.cornerButton),
                                    )
                                    .selectable(selected = selected, role = Role.RadioButton) { onSelectTheme(themeOption) }
                                    .padding(vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(pal.paperReading)
                                            .border(1.dp, pal.lineStrong, CircleShape),
                                    )
                                    Text(
                                        text = pal.labelZh,
                                        color = if (selected) palette.selectedContent else palette.ink2,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                BanReadThemeDots(
                                    paperReading = pal.paperReading,
                                    paper = pal.paper,
                                    ink = pal.ink,
                                    cinnabar = pal.cinnabar,
                                )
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
                        SettingsRowIconBox(icon = BanReadIcons.Sun)
                        Text(
                            text = "阅读时屏幕常亮",
                            color = palette.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Switch(
                        checked = appearanceState.keepScreenOn,
                        onCheckedChange = onToggleKeepScreenOn,
                        colors = banReadSwitchColors(),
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
                    Box(contentAlignment = Alignment.Center) {
                        Surface(
                            modifier = Modifier
                                .matchParentSize()
                                .padding(vertical = 5.dp),
                            color = palette.surfaceSubtle,
                            shape = RoundedCornerShape(palette.shapeSm),
                            border = BorderStroke(palette.borderWidth, palette.line),
                        ) {}
                        Row(
                            modifier = Modifier.padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf(
                                TextAlignment.JUSTIFY to "两端对齐",
                                TextAlignment.LEFT to "左对齐",
                            ).forEach { (align, label) ->
                                val selected = appearanceState.defaultAlignment == align
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 44.dp)
                                        .clip(RoundedCornerShape(palette.shapeXs))
                                        .selectable(selected = selected, role = Role.RadioButton) { onSelectAlignment(align) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(palette.shapeXs))
                                            .background(if (selected) palette.selectedContainer else Color.Transparent)
                                            .padding(horizontal = 10.dp, vertical = 2.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (selected) palette.selectedContent else palette.ink2,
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
                        checked = appearanceState.volumeKeyPageTurn,
                        onCheckedChange = onToggleVolumeKey,
                        colors = banReadSwitchColors(),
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
                    statusDotColor = if ((syncState.syncStatus?.cloudBackend ?: CloudSyncBackend.NONE) != CloudSyncBackend.NONE) {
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

        if (byokState.providers.isEmpty()) {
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
            items(byokState.providers, key = { it.id }) { summary ->
                SwipeToDeleteProviderCard(
                    summary = summary,
                    connectionStatus = byokState.connectionStatuses[summary.id],
                    isTesting = summary.id in byokState.testingProviderIds,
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
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        color = palette.surfaceSubtle,
        shape = RoundedCornerShape(11.dp),
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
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
