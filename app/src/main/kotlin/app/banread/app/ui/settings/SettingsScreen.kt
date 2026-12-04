package app.banread.app.ui.settings

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.banread.app.ui.components.BanReadBottomNav
import app.banread.app.ui.components.BanReadCenteredLazyColumn
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadTopBar
import androidx.compose.ui.graphics.vector.ImageVector
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.IconAdd
import app.banread.app.ui.components.MainTab
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.SmallIconPillButton
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ProviderSummary
import app.banread.model.ReaderTheme
import app.banread.sync.CloudSyncBackend
import app.banread.sync.ShareChannel
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SettingsSubPage {
    MAIN,
    MODELS,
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
    viewModel: SettingsViewModel,
    onOpenBookshelf: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    var subPage by rememberSaveable { mutableStateOf(SettingsSubPage.MAIN) }
    var transferTab by rememberSaveable { mutableStateOf(TransferHubTab.SCAN) }
    var catalogSearchOpen by remember { mutableStateOf(false) }
    var healthStartScan by remember { mutableStateOf(false) }

    val localWorkIds = remember(state.shareWorks) { state.shareWorks.map { it.workId }.toSet() }

    fun openTransferTab(tab: TransferHubTab) {
        transferTab = tab
        when (tab) {
            TransferHubTab.SCAN -> viewModel.openShareReceiveDialog()
            TransferHubTab.QR -> viewModel.openShareSendDialog(ShareChannel.LAN_DIRECT, SharePresentationMode.QR)
            TransferHubTab.LINK -> viewModel.openShareSendDialog(ShareChannel.LAN_DIRECT, SharePresentationMode.LINK)
            TransferHubTab.OFFLINE -> viewModel.openShareSendDialog(ShareChannel.OFFLINE_PACKAGE, SharePresentationMode.LINK)
        }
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
            transferTab = TransferHubTab.SCAN
            subPage = SettingsSubPage.TRANSFER_HUB
        }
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

    LaunchedEffect(state.shareSend.isOpen) {
        if (state.shareSend.isOpen &&
            subPage != SettingsSubPage.TRANSFER_HUB &&
            subPage != SettingsSubPage.BOOK_PICKER
        ) {
            transferTab = when {
                state.shareSend.channel == ShareChannel.OFFLINE_PACKAGE -> TransferHubTab.OFFLINE
                state.shareSend.presentationMode == SharePresentationMode.QR -> TransferHubTab.QR
                else -> TransferHubTab.LINK
            }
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
                SettingsSubPage.MODELS -> {
                    BanReadTopBar(
                        title = "AI 模型",
                        onBack = { subPage = SettingsSubPage.MAIN },
                        actions = {
                            SmallIconPillButton(
                                label = "添加",
                                icon = IconAdd,
                                onClick = viewModel::openAddByokDialog,
                            )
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
                    onOpenScanReceive = { openTransferTab(TransferHubTab.SCAN) },
                    onOpenQrShare = { openTransferTab(TransferHubTab.QR) },
                    onOpenLinkShare = { openTransferTab(TransferHubTab.LINK) },
                    onOpenOfflineShare = { openTransferTab(TransferHubTab.OFFLINE) },
                    onSelectTheme = viewModel::selectTheme,
                    onImportFont = { fontPickerLauncher.launch(arrayOf("font/*", "application/octet-stream", "*/*")) },
                    onToggleVolumeKey = viewModel::toggleVolumeKeyPageTurn,
                    onOpenModels = { subPage = SettingsSubPage.MODELS },
                    onOpenDesktop = ::openDesktopHome,
                    onOpenCloudSync = {
                        viewModel.openCloudSyncPage()
                        subPage = SettingsSubPage.CLOUD_SYNC
                    },
                )
            }
            SettingsSubPage.MODELS -> {
                SettingsModelsSubpage(
                    state = state,
                    contentPadding = innerPadding,
                    onAddModel = viewModel::openAddByokDialog,
                    onSetDefaultCompanion = viewModel::setDefaultCompanion,
                    onSetDefaultVision = viewModel::setDefaultVision,
                    onEdit = viewModel::openEditByokDialog,
                    onTest = viewModel::testProviderConnection,
                    onSwipeRemove = viewModel::deleteProvider,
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
                    onSaveAndSync = viewModel::saveCloudConfigAndSync,
                    onSyncNow = viewModel::syncAllBooksNow,
                )
            }
            SettingsSubPage.TRANSFER_HUB -> {
                TransferHubContent(
                    activeTab = transferTab,
                    onSelectTab = { nextTab -> openTransferTab(nextTab) },
                    state = state,
                    contentPadding = innerPadding,
                    onOpenBookPicker = { subPage = SettingsSubPage.BOOK_PICKER },
                    onUpdateSendOptions = viewModel::updateShareSendOptions,
                    onOpenCloudSync = {
                        viewModel.dismissShareSendDialog()
                        viewModel.dismissShareReceiveDialog()
                        viewModel.openCloudSyncPage()
                        subPage = SettingsSubPage.CLOUD_SYNC
                    },
                    onSyncWebDavNow = viewModel::syncAllBooksNow,
                    onStartLan = viewModel::startLanDirectShareNow,
                    onStopLan = viewModel::stopLanDirectShare,
                    onExportOffline = viewModel::exportOfflinePackageNow,
                    onUpdateReceiveInput = viewModel::updateReceiveInput,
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

    if (state.editor.isOpen) {
        ByokEditorDialog(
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
            onRemove = viewModel::removeEditingProvider,
            onSave = viewModel::saveByokEditor,
            onDismiss = viewModel::dismissByokDialog,
        )
    }
}

@Composable
private fun SettingsMainContent(
    state: SettingsUiState,
    contentPadding: PaddingValues,
    onOpenScanReceive: () -> Unit,
    onOpenQrShare: () -> Unit,
    onOpenLinkShare: () -> Unit,
    onOpenOfflineShare: () -> Unit,
    onSelectTheme: (ReaderTheme) -> Unit,
    onImportFont: () -> Unit,
    onToggleVolumeKey: (Boolean) -> Unit,
    onOpenModels: () -> Unit,
    onOpenDesktop: () -> Unit,
    onOpenCloudSync: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val defaultModel = state.providers.firstOrNull { it.isDefaultCompanion } ?: state.providers.firstOrNull()
    val modelSummary = defaultModel?.let { SettingsViewModel.formatProviderCardTitle(it).second } ?: "未配置"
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
    val fontSummary = when {
        state.customFonts.isEmpty() -> "默认"
        state.customFonts.size == 1 -> state.customFonts.first().displayName
        else -> "${state.customFonts.first().displayName} 等 ${state.customFonts.size} 款"
    }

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
                SettingsNavRow(
                    glyph = "字",
                    title = "字体",
                    value = fontSummary,
                    onClick = onImportFont,
                )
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
                        SettingsRowIconBox(glyph = "↕")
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
            }
        }

        item(key = "models_and_sync_card") {
            BanReadSurfaceCard(padding = PaddingValues(0.dp)) {
                SettingsNavRow(
                    icon = BanReadIcons.Sparkles,
                    title = "AI 模型",
                    value = modelSummary,
                    statusDotColor = if (defaultModel != null) palette.pine else null,
                    onClick = onOpenModels,
                )
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsModelsSubpage(
    state: SettingsUiState,
    contentPadding: PaddingValues,
    onAddModel: () -> Unit,
    onSetDefaultCompanion: (String) -> Unit,
    onSetDefaultVision: (String) -> Unit,
    onEdit: (ProviderSummary) -> Unit,
    onTest: (String) -> Unit,
    onSwipeRemove: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    BanReadCenteredLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.providers.isEmpty()) {
            item(key = "models_empty") {
                BanReadSurfaceCard(padding = PaddingValues(20.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "尚未添加模型",
                            color = palette.ink,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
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
                    onEdit = { onEdit(summary) },
                    onTest = { onTest(summary.id) },
                    onSwipeRemove = { onSwipeRemove(summary.id) },
                )
            }
            item(key = "models_footer") {
                Text(
                    text = "密钥已加密存储 · 右滑卡片可移除",
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            }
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
    onSwipeRemove: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.StartToEnd) {
                onSwipeRemove()
                true
            } else {
                false
            }
        },
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = true,
        enableDismissFromEndToStart = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.dangerSoft)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "右滑移除",
                        tint = palette.danger,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "松手移除",
                        color = palette.danger,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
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
                Column(modifier = Modifier.weight(1f)) {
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
                Spacer(Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactActionButton(label = "编辑", onClick = onEdit)
                    CompactActionButton(
                        label = if (isTesting) "测试中" else "测速",
                        enabled = !isTesting,
                        onClick = onTest,
                    )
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
