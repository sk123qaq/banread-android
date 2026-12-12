package app.banread.app.ui.settings

import androidx.compose.foundation.layout.imePadding
import app.banread.app.ui.theme.contrastOnColor
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.banReadCenteredContent
import app.banread.app.ui.components.BanReadCenteredLazyColumn
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
import app.banread.app.ui.theme.parseHexColorOrFallback
import app.banread.model.WorkId
import app.banread.model.WorkSummary
import app.banread.sync.ShareChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class TransferHubTab(val label: String, val icon: ImageVector) {
    SEND("发送", BanReadIcons.Upload),
    RECEIVE("接收", BanReadIcons.Download),
}

private data class MultiBookSummary(
    val selectedBooks: List<WorkSummary>,
    val noteOnlyCount: Int,
    val fullBookCount: Int,
    val totalBytes: Long?,
) {
    val sizeText: String?
        get() = formatShareSizeText(totalBytes)
}

/** 按真实字节数格式化；未知（null/0）时返回 null，让界面省略而不是编数字。 */
internal fun formatShareSizeText(totalBytes: Long?): String? {
    if (totalBytes == null || totalBytes <= 0L) return null
    return when {
        totalBytes < 1024L -> "$totalBytes B"
        totalBytes < 1024L * 1024L -> "${oneDecimal(totalBytes / 1024.0)} KB"
        totalBytes < 1024L * 1024L * 1024L -> "${oneDecimal(totalBytes / (1024.0 * 1024.0))} MB"
        else -> "${oneDecimal(totalBytes / (1024.0 * 1024.0 * 1024.0))} GB"
    }
}

private fun oneDecimal(value: Double): String {
    val text = String.format(java.util.Locale.ROOT, "%.1f", value)
    return if (text.endsWith(".0")) text.dropLast(2) else text
}

/** 当前主书籍（selectedWorkId）按其分享模式估算的体积；云端/局域网单次只分享这一本。 */
private fun primaryBookSizeBytes(sendState: ShareSendDialogState): Long? {
    val workId = sendState.selectedWorkId ?: return null
    val manifest = sendState.bookManifests[workId]
        ?: sendState.previewManifest?.takeIf { it.workId == workId }
        ?: return null
    val includeBook = when (sendState.channel) {
        ShareChannel.LAN_DIRECT -> sendState.includeBody || sendState.lanIncludeBook
        ShareChannel.R2_RELAY -> sendState.includeBody || sendState.r2IncludeBook
        ShareChannel.OFFLINE_PACKAGE -> sendState.includeBody || sendState.exportAsBcShare
    }
    return manifest.companionSizeBytes + (if (includeBook) manifest.bookSizeBytes else 0L)
}

private fun primaryBookLine(sendState: ShareSendDialogState): String? {
    val workId = sendState.selectedWorkId ?: return null
    val manifest = sendState.bookManifests[workId]
        ?: sendState.previewManifest?.takeIf { it.workId == workId }
        ?: return null
    val bytes = primaryBookSizeBytes(sendState) ?: return null
    return "《${manifest.title}》 · ${formatShareSizeText(bytes) ?: "—"}"
}

@Composable
private fun MultiBookScanHint(summary: MultiBookSummary) {
    if (summary.selectedBooks.size <= 1) return
    val palette = BanReadTheme.palette
    Text(
        text = "已选 ${summary.selectedBooks.size} 本：局域网二维码 / 链接每次仅传输主选一本书，批量打包请使用下方「离线资料包」",
        color = palette.ink3,
        fontSize = 11.5.sp,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

private fun summarizeSelection(
    works: List<WorkSummary>,
    state: ShareSendDialogState,
): MultiBookSummary {
    val selected = mutableListOf<WorkSummary>()
    var noteCount = 0
    var fullCount = 0
    var totalBytes: Long? = 0L
    works.forEach { w ->
        val sel = state.bookSelections[w.workId]
        val isSelected = sel?.selected ?: (w.workId == state.selectedWorkId)
        if (isSelected) {
            selected += w
            val manifest = state.bookManifests[w.workId]
                ?: state.previewManifest?.takeIf { it.workId == w.workId }
            val isFull = sel?.mode == BookShareMode.FULL_BOOK
            if (isFull) {
                fullCount++
            } else {
                noteCount++
            }
            val bytes = manifest?.let { it.companionSizeBytes + if (isFull) it.bookSizeBytes else 0L }
            val previous = totalBytes
            totalBytes = if (previous == null || bytes == null) null else previous + bytes
        }
    }
    return MultiBookSummary(
        selectedBooks = selected,
        noteOnlyCount = noteCount,
        fullBookCount = fullCount,
        totalBytes = totalBytes,
    )
}

@Composable
internal fun TransferHubContent(
    activeTab: TransferHubTab,
    onSelectTab: (TransferHubTab) -> Unit,
    state: SettingsUiState,
    contentPadding: PaddingValues,
    onOpenBookPicker: () -> Unit,
    onUpdateSendOptions: ((ShareSendDialogState) -> ShareSendDialogState) -> Unit,
    onToggleSendIncludeBody: () -> Unit,
    onStartLan: () -> Unit,
    onStopLan: () -> Unit,
    onExportOffline: () -> Unit,
    onConfigureR2Relay: () -> Unit,
    onClearR2Relay: () -> Unit,
    onSendViaR2Relay: () -> Unit,
    onUpdateReceiveInput: (String?, String?) -> Unit,
    onUpdateReceiveImportProgress: (Boolean) -> Unit,
    onParseReceive: (String?) -> Unit,
    onConfirmImport: () -> Unit,
    onClearReceivePreview: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val sendState = state.shareSend
    val receiveState = state.shareReceive
    val summary = remember(state.shareWorks, sendState.bookSelections, sendState.bookManifests, sendState.selectedWorkId, sendState.previewManifest) {
        summarizeSelection(state.shareWorks, sendState)
    }

    var torchEnabled by remember { mutableStateOf(false) }
    var scannerExpanded by remember { mutableStateOf(false) }
    var showManualPaste by remember { mutableStateOf(false) }
    var showAdvancedR2 by remember { mutableStateOf(state.syncStatus?.r2RelayConfig != null) }
    val appScope = rememberCoroutineScope()

    val albumQrLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri != null) {
            appScope.launch {
                val decoded = decodeQrFromAlbumUri(context, uri)
                if (!decoded.isNullOrBlank()) {
                    onParseReceive(decoded)
                } else {
                    onNotify("未在所选图片中识别到二维码")
                }
            }
        }
    }

    val offlinePkgLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            onParseReceive(uri.toString())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.paper)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TransferHubTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            scannerExpanded = false
                            showManualPaste = false
                            onSelectTab(tab)
                        }
                        .semantics {
                            this.role = Role.Tab
                            this.selected = selected
                        },
                    color = if (selected) palette.surface else Color.Transparent,
                    shape = RoundedCornerShape(10.dp),
                    border = if (selected) BorderStroke(palette.borderWidth, palette.lineStrong) else null,
                    shadowElevation = if (selected && !palette.isEink) 1.dp else 0.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = null,
                            tint = if (selected) palette.cinnabar else palette.ink3,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = tab.label,
                            color = if (selected) palette.cinnabar else palette.ink3,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        HorizontalDivider(thickness = palette.borderWidth, color = palette.line)

        if (activeTab == TransferHubTab.RECEIVE) {
            if (scannerExpanded) {
                BackHandler { scannerExpanded = false }
            }
            if (showManualPaste) {
                BackHandler { showManualPaste = false }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (scannerExpanded) {
                    QrCameraScannerStage(
                        paused = receiveState.preview != null || receiveState.isParsing || showManualPaste,
                        torchEnabled = torchEnabled,
                        onToggleTorch = { torchEnabled = !torchEnabled },
                        onPickAlbumQr = { albumQrLauncher.launch("image/*") },
                        onPickOfflinePackage = {
                            offlinePkgLauncher.launch(arrayOf("application/octet-stream", "application/zip", "*/*"))
                        },
                        onOpenManualPaste = {
                            scannerExpanded = false
                            showManualPaste = true
                        },
                        onQrDetected = { raw ->
                            scannerExpanded = false
                            onParseReceive(raw)
                        },
                    )
                    Surface(
                        color = Color.Black.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(14.dp)
                            .clickable { scannerExpanded = false },
                    ) {
                        Text(
                            text = "收起相机",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .banReadCenteredContent()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                            Text(
                                text = "接收伴读资料与书籍",
                                color = palette.ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "若本机已有同源原书，将自动跳过整书下载，仅无损合并批注、导图、问答与阅读进度。",
                                color = palette.ink3,
                                fontSize = 12.sp,
                            )
                            Spacer(Modifier.height(12.dp))
                            CompactActionButton(
                                label = "扫描分享二维码",
                                primary = true,
                                onClick = { scannerExpanded = true },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CompactActionButton(
                                    label = "输入链接 / 配对码",
                                    onClick = { showManualPaste = true },
                                    modifier = Modifier.weight(1f),
                                )
                                CompactActionButton(
                                    label = "选离线资料包",
                                    onClick = {
                                        offlinePkgLauncher.launch(arrayOf("application/octet-stream", "application/zip", "*/*"))
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            CompactActionButton(
                                label = "从相册图片识别二维码",
                                onClick = { albumQrLauncher.launch("image/*") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        if (!state.lastShareLog.isNullOrBlank()) {
                            BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
                                Text(
                                    text = state.lastShareLog,
                                    color = palette.ink2,
                                    fontSize = 12.sp,
                                )
                            }
                        }

                        if (receiveState.errorMessage != null && receiveState.preview == null && !showManualPaste) {
                            Surface(
                                color = palette.danger.copy(alpha = 0.1f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(palette.borderWidth, palette.danger),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = receiveState.errorMessage,
                                    color = palette.danger,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                }

                if (showManualPaste) {
                    ManualReceiveOverlay(
                        state = receiveState,
                        onUpdateInput = onUpdateReceiveInput,
                        onPickFile = {
                            showManualPaste = false
                            offlinePkgLauncher.launch(arrayOf("application/octet-stream", "application/zip", "*/*"))
                        },
                        onParse = {
                            showManualPaste = false
                            onParseReceive(null)
                        },
                        onClose = { showManualPaste = false },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .widthIn(max = 640.dp)
                            .fillMaxWidth(),
                    )
                }

                receiveState.preview?.let { preview ->
                    ScanImportConfirmCard(
                        preview = preview,
                        importProgress = receiveState.importProgress,
                        isImporting = receiveState.isImporting,
                        onToggleImportProgress = onUpdateReceiveImportProgress,
                        onConfirm = onConfirmImport,
                        onDismiss = onClearReceivePreview,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .widthIn(max = 640.dp)
                            .fillMaxWidth()
                            .padding(12.dp),
                    )
                }
            }
        } else {
            val r2Config = state.syncStatus?.r2RelayConfig
            Column(
                modifier = Modifier
                    .weight(1f)
                    .banReadCenteredContent()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BookSummarySelectorCard(
                    summary = summary,
                    onClick = onOpenBookPicker,
                )

                BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
                    Text(
                        text = "发送内容范围",
                        color = palette.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "统一筛选下方全部渠道实际打包与传输的数据内容",
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    ContentScopeChips(
                        sendState = sendState,
                        onToggleIncludeBody = onToggleSendIncludeBody,
                        onUpdateOptions = onUpdateSendOptions,
                    )
                }

                LanDirectShareCard(
                    sendState = sendState,
                    summary = summary,
                    onStartLan = onStartLan,
                    onStopLan = onStopLan,
                    onCopy = { url -> copyShareText(context, url, onNotify) },
                    onSystemShare = { url -> shareTextViaSystem(context, url) },
                )

                OfflinePackageShareCard(
                    sendState = sendState,
                    summary = summary,
                    onOpenBookPicker = onOpenBookPicker,
                    onExportOffline = onExportOffline,
                )

                if (r2Config != null) {
                    R2RelayShareCard(
                        relayBaseUrl = r2Config.relayBaseUrl,
                        sendState = sendState,
                        hasSelection = summary.selectedBooks.isNotEmpty(),
                        onSendR2 = onSendViaR2Relay,
                        onCopy = { url -> copyShareText(context, url, onNotify) },
                        onSystemShare = { url -> shareTextViaSystem(context, url) },
                    )
                }

                BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAdvancedR2 = !showAdvancedR2 },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "高级：自定义 R2 / Worker 24h 临时链接中转",
                                color = palette.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (r2Config != null) "已启用第三渠道 · ${r2Config.relayBaseUrl}" else "可选：填入自建 Cloudflare Worker 地址后解锁第三发送渠道",
                                color = palette.ink3,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = if (showAdvancedR2) BanReadIcons.ChevronUp else BanReadIcons.ChevronDown,
                            contentDescription = if (showAdvancedR2) "收起" else "展开",
                            tint = palette.ink3,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    if (showAdvancedR2) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = sendState.r2RelayUrlInput,
                            onValueChange = { v -> onUpdateSendOptions { it.copy(r2RelayUrlInput = v) } },
                            label = { Text("自定义 R2 / Worker 中转地址") },
                            placeholder = { Text("https://relay.example.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = sendState.r2RelayTokenInput,
                            onValueChange = { v -> onUpdateSendOptions { it.copy(r2RelayTokenInput = v) } },
                            label = { Text("上传认证令牌（可选）") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompactActionButton(
                                label = "保存中转地址",
                                primary = true,
                                onClick = onConfigureR2Relay,
                                modifier = Modifier.weight(1f),
                            )
                            if (r2Config != null) {
                                CompactActionButton(
                                    label = "移除中转",
                                    onClick = onClearR2Relay,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                sendState.errorMessage?.let { err ->
                    Text(
                        text = err,
                        color = palette.danger,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ShareBookPickerPage(
    works: List<WorkSummary>,
    sendState: ShareSendDialogState,
    contentPadding: PaddingValues,
    onToggleAll: () -> Unit,
    onSetAllMode: (BookShareMode) -> Unit,
    onToggleBook: (WorkId) -> Unit,
    onSetBookMode: (WorkId, BookShareMode) -> Unit,
    onConfirm: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val summary = remember(works, sendState.bookSelections, sendState.bookManifests, sendState.selectedWorkId) {
        summarizeSelection(works, sendState)
    }
    val allSelected = works.isNotEmpty() && summary.selectedBooks.size == works.size
    val allNote = summary.selectedBooks.isNotEmpty() && summary.fullBookCount == 0
    val allFull = summary.selectedBooks.isNotEmpty() && summary.noteOnlyCount == 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surface)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SingleLinePill(
                text = if (allSelected) "取消全选" else "全选所有",
                containerColor = if (allSelected) palette.ink else palette.surfaceSubtle,
                contentColor = if (allSelected) palette.surface else palette.ink,
                borderColor = if (allSelected) palette.ink else palette.lineStrong,
                onClick = onToggleAll,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SingleLinePill(
                    text = "全部仅资料",
                    containerColor = if (allNote) palette.pineSoft else palette.surfaceSubtle,
                    contentColor = if (allNote) palette.pine else palette.ink2,
                    borderColor = if (allNote) palette.pine else palette.lineStrong,
                    onClick = { onSetAllMode(BookShareMode.NOTE_ONLY) },
                )
                SingleLinePill(
                    text = "全部整书+资料",
                    containerColor = if (allFull) palette.cinnabarSoft else palette.surfaceSubtle,
                    contentColor = if (allFull) palette.cinnabar else palette.ink2,
                    borderColor = if (allFull) palette.cinnabar else palette.lineStrong,
                    onClick = { onSetAllMode(BookShareMode.FULL_BOOK) },
                )
            }
        }
        HorizontalDivider(thickness = palette.borderWidth, color = palette.line)

        if (works.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text("书架暂无可分享书籍", color = palette.ink3, fontSize = 13.sp)
            }
        } else {
            BanReadCenteredLazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(works, key = { it.workId.raw }) { book ->
                    val sel = sendState.bookSelections[book.workId]
                        ?: BookShareSelection(selected = book.workId == sendState.selectedWorkId)
                    val manifest = sendState.bookManifests[book.workId]
                    val sizeLabel = manifest?.let {
                        formatShareSizeText(
                            it.companionSizeBytes +
                                if (sel.mode == BookShareMode.FULL_BOOK) it.bookSizeBytes else 0L,
                        )
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.surface,
                        shape = RoundedCornerShape(13.dp),
                        border = BorderStroke(
                            palette.borderWidth,
                            if (sel.selected) palette.lineStrong else palette.line,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 11.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onToggleBook(book.workId) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (sel.selected) palette.cinnabar else Color.Transparent)
                                        .border(
                                            1.5.dp,
                                            if (sel.selected) palette.cinnabar else palette.lineStrong,
                                            RoundedCornerShape(6.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (sel.selected) {
                                        Icon(Icons.Filled.Check, contentDescription = null, tint = palette.onAccent, modifier = Modifier.size(13.dp))
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(width = 28.dp, height = 38.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(parseHexColorOrFallback(book.clothColor)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = book.title.take(1).ifBlank { "书" },
                                        color = contrastOnColor(parseHexColorOrFallback(book.clothColor)),
                                        fontFamily = FontFamily.Serif,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = book.title,
                                        color = if (sel.selected) palette.ink else palette.ink3,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (sizeLabel != null) {
                                        Text(
                                            text = sizeLabel,
                                            color = palette.ink3,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }

                            Surface(
                                color = palette.surfaceSubtle,
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Row(modifier = Modifier.padding(2.dp)) {
                                    val isNote = sel.selected && sel.mode == BookShareMode.NOTE_ONLY
                                    val isFull = sel.selected && sel.mode == BookShareMode.FULL_BOOK
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isNote) palette.surface else Color.Transparent)
                                            .clickable { onSetBookMode(book.workId, BookShareMode.NOTE_ONLY) }
                                            .padding(horizontal = 7.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = "仅资料",
                                            color = if (isNote) palette.pine else palette.ink3,
                                            fontSize = 10.5.sp,
                                            fontWeight = if (isNote) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isFull) palette.cinnabar else Color.Transparent)
                                            .clickable { onSetBookMode(book.workId, BookShareMode.FULL_BOOK) }
                                            .padding(horizontal = 7.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = "整书+资料",
                                            color = if (isFull) palette.onAccent else palette.ink3,
                                            fontSize = 10.5.sp,
                                            fontWeight = if (isFull) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Surface(
            color = palette.surface,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.navigationBarsPadding().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Row(
                    modifier = Modifier
                        .banReadCenteredContent()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = buildString {
                                append("已选 ${summary.selectedBooks.size} 本")
                                summary.sizeText?.let { append(" · $it") }
                            },
                            color = palette.ink,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Text(
                            text = "${summary.noteOnlyCount} 本仅资料 · ${summary.fullBookCount} 本整书",
                            color = palette.ink3,
                            fontSize = 11.sp,
                        )
                    }
                    CompactActionButton(
                        label = "确定",
                        primary = true,
                        enabled = summary.selectedBooks.isNotEmpty(),
                        onClick = onConfirm,
                    )
                }
            }
        }
    }
}

@Composable
private fun BookSummarySelectorCard(
    summary: MultiBookSummary,
    onClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val count = summary.selectedBooks.size
    val headline = when {
        count == 0 -> "未选择书籍"
        count == 1 -> "《${summary.selectedBooks.first().title}》"
        else -> "已选 $count 本书"
    }
    BanReadSurfaceCard(
        padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                    summary.selectedBooks.take(3).forEach { b ->
                        Box(
                            modifier = Modifier
                                .size(width = 24.dp, height = 32.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(parseHexColorOrFallback(b.clothColor))
                                .border(1.dp, palette.surface, RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = b.title.take(1).ifBlank { "书" },
                                color = contrastOnColor(parseHexColorOrFallback(b.clothColor)),
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.5.sp,
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        color = palette.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append("${summary.noteOnlyCount} 仅资料 · ${summary.fullBookCount} 整书")
                            summary.sizeText?.let { append(" · $it") }
                        },
                        color = palette.ink3,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "选书",
                color = palette.cinnabar,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContentScopeChips(
    sendState: ShareSendDialogState,
    onToggleIncludeBody: () -> Unit,
    onUpdateOptions: ((ShareSendDialogState) -> ShareSendDialogState) -> Unit,
) {
    val palette = BanReadTheme.palette
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SingleLinePill(
            text = "含正文",
            containerColor = if (sendState.includeBody) palette.cinnabarSoft else palette.surfaceSubtle,
            contentColor = if (sendState.includeBody) palette.cinnabar else palette.ink2,
            borderColor = if (sendState.includeBody) palette.cinnabar else palette.line,
            onClick = onToggleIncludeBody,
        )
        SingleLinePill(
            text = "笔记与批注",
            containerColor = if (sendState.includeNotes) palette.cinnabarSoft else palette.surfaceSubtle,
            contentColor = if (sendState.includeNotes) palette.cinnabar else palette.ink2,
            borderColor = if (sendState.includeNotes) palette.cinnabar else palette.line,
            onClick = { onUpdateOptions { it.copy(includeNotes = !it.includeNotes) } },
        )
        val companionActive = sendState.includeMaps || sendState.includeQa
        SingleLinePill(
            text = "伴读图谱与档案",
            containerColor = if (companionActive) palette.cinnabarSoft else palette.surfaceSubtle,
            contentColor = if (companionActive) palette.cinnabar else palette.ink2,
            borderColor = if (companionActive) palette.cinnabar else palette.line,
            onClick = {
                onUpdateOptions {
                    val next = !(it.includeMaps || it.includeQa)
                    it.copy(includeMaps = next, includeQa = next)
                }
            },
        )
        SingleLinePill(
            text = "阅读进度",
            containerColor = if (sendState.includeProgress) palette.cinnabarSoft else palette.surfaceSubtle,
            contentColor = if (sendState.includeProgress) palette.cinnabar else palette.ink2,
            borderColor = if (sendState.includeProgress) palette.cinnabar else palette.line,
            onClick = { onUpdateOptions { it.copy(includeProgress = !it.includeProgress) } },
        )
    }
}

@Composable
private fun LanDirectShareCard(
    sendState: ShareSendDialogState,
    summary: MultiBookSummary,
    onStartLan: () -> Unit,
    onStopLan: () -> Unit,
    onCopy: (String) -> Unit,
    onSystemShare: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    val activeUrl = sendState.activeLanSession?.baseUrl
    val pairingCode = sendState.activeLanSession?.pairingCode
    var qrBitmap by remember(activeUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(activeUrl) {
        qrBitmap = if (activeUrl == null) {
            null
        } else {
            withContext(Dispatchers.Default) {
                QrCodeGenerator.encodeBitmap(activeUrl, 420)?.asImageBitmap()
            }
        }
    }

    BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "局域网直传（扫码 / 链接）",
                        color = palette.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                    )
                    primaryBookLine(sendState)?.let {
                        Text(
                            text = it,
                            color = palette.ink3,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                SingleLinePill(
                    text = "零流量免配置",
                    containerColor = palette.pineSoft,
                    contentColor = palette.pine,
                    borderColor = palette.pine,
                )
            }

            MultiBookScanHint(summary = summary)

            val currentQrBitmap = qrBitmap
            if (currentQrBitmap != null && activeUrl != null) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.line),
                    ) {
                        Image(
                            bitmap = currentQrBitmap,
                            contentDescription = "分享二维码",
                            modifier = Modifier
                                .size(180.dp)
                                .padding(8.dp),
                        )
                    }
                    if (!pairingCode.isNullOrBlank()) {
                        Surface(
                            color = palette.surfaceSubtle,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = pairingCode.chunked(3).joinToString(" "),
                                color = palette.ink,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.surfaceSubtle,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = activeUrl,
                            color = palette.ink2,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactActionButton(
                        label = "复制链接",
                        primary = true,
                        onClick = { onCopy(activeUrl) },
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionButton(
                        label = "发给好友",
                        onClick = { onSystemShare(activeUrl) },
                        modifier = Modifier.weight(1f),
                    )
                }
                CompactActionButton(
                    label = "停止直传服务",
                    onClick = onStopLan,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                CompactActionButton(
                    label = if (sendState.isBusy) "准备中…" else "开启局域网直传（二维码与链接）",
                    primary = true,
                    enabled = !sendState.isBusy && summary.selectedBooks.isNotEmpty(),
                    onClick = onStartLan,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun OfflinePackageShareCard(
    sendState: ShareSendDialogState,
    summary: MultiBookSummary,
    onOpenBookPicker: () -> Unit,
    onExportOffline: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val ext = if (summary.fullBookCount > 0) ".bcshare" else ".bcnote"

    BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("离线资料包（.bcnote / .bcshare）", color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
            Text(
                text = listOfNotNull(ext, summary.sizeText).joinToString(" · "),
                color = palette.cinnabar,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(8.dp))
        val previewBooks = summary.selectedBooks.take(5)
        previewBooks.forEachIndexed { idx, b ->
            if (idx > 0) {
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            }
            val isFull = sendState.bookSelections[b.workId]?.mode == BookShareMode.FULL_BOOK
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = b.title,
                    color = palette.ink,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isFull) "含正文" else "仅资料",
                    color = if (isFull) palette.cinnabar else palette.pine,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (summary.selectedBooks.size > 5) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "等共 ${summary.selectedBooks.size} 本 · 点击调整书目",
                color = palette.ink3,
                fontSize = 11.5.sp,
                modifier = Modifier.clickable(onClick = onOpenBookPicker),
            )
        }
        Spacer(Modifier.height(10.dp))
        CompactActionButton(
            label = if (sendState.isBusy) {
                "打包中…"
            } else {
                buildString {
                    append("导出并分享（${summary.selectedBooks.size} 本")
                    summary.sizeText?.let { append(" · $it") }
                    append("）")
                }
            },
            primary = false,
            enabled = !sendState.isBusy && summary.selectedBooks.isNotEmpty(),
            onClick = onExportOffline,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun R2RelayShareCard(
    relayBaseUrl: String,
    sendState: ShareSendDialogState,
    hasSelection: Boolean,
    onSendR2: () -> Unit,
    onCopy: (String) -> Unit,
    onSystemShare: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("24h 加密链接（自定义 R2 中转）", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    Text(relayBaseUrl, color = palette.ink3, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SingleLinePill(
                    text = "端到端加密",
                    containerColor = palette.cinnabarSoft,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                )
            }
            val url = sendState.r2ShareUrl
            if (url != null) {
                Surface(
                    color = palette.surfaceSubtle,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = url,
                        color = palette.ink,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactActionButton(label = "复制加密链接", primary = true, onClick = { onCopy(url) }, modifier = Modifier.weight(1f))
                    CompactActionButton(label = "发给好友", onClick = { onSystemShare(url) }, modifier = Modifier.weight(1f))
                }
            } else {
                CompactActionButton(
                    label = if (sendState.isBusy) "加密上传中…" else "生成 24h 加密分享链接",
                    primary = true,
                    enabled = !sendState.isBusy && hasSelection,
                    onClick = onSendR2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ManualReceiveOverlay(
    state: ShareReceiveDialogState,
    onUpdateInput: (String?, String?) -> Unit,
    onPickFile: () -> Unit,
    onParse: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.paper,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        border = if (palette.isEink) BorderStroke(1.dp, palette.lineStrong) else null,
        shadowElevation = if (palette.isEink) 0.dp else 12.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("粘贴链接或选择离线包", color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = palette.ink3,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            OutlinedTextField(
                value = state.linkOrUriInput,
                onValueChange = { onUpdateInput(it, null) },
                label = { Text("分享链接") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.lanCodeInput,
                onValueChange = { onUpdateInput(null, it) },
                label = { Text("6 位配对码（局域网可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactActionButton(label = "选离线包", onClick = onPickFile, modifier = Modifier.weight(1f))
                CompactActionButton(
                    label = if (state.isParsing) "解析中…" else "解析连接",
                    primary = true,
                    enabled = !state.isParsing,
                    onClick = onParse,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ScanImportConfirmCard(
    preview: app.banread.sync.SharePreview,
    importProgress: Boolean,
    isImporting: Boolean,
    onToggleImportProgress: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    val m = preview.manifest
    val bookSizeText = formatShareSizeText(m.bookSizeBytes)
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, palette.pine),
        shadowElevation = if (palette.isEink) 0.dp else 10.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "《${m.title}》",
                    color = palette.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = palette.ink3,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = if (preview.matchedLocalWorkId != null) {
                    "✓ 本地已有同书，自动跳过原书${bookSizeText?.let { "（$it）" }.orEmpty()}，仅合并资料"
                } else {
                    "＋ 本地无此书，将导入新书${bookSizeText?.let { "（$it）" }.orEmpty()}与伴读资料"
                },
                color = palette.pine,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "导图 ${m.mapCount} · 批注 ${m.noteCount} · 问答 ${m.qaCount}",
                color = palette.ink3,
                fontSize = 11.5.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "同步导入阅读进度",
                        color = palette.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (m.includeProgress) "来源包含阅读位置，仅当来源较新或本机未读时合并更新" else "发送方未携带阅读进度（开启后若含进度将一并导入）",
                        color = palette.ink3,
                        fontSize = 11.sp,
                    )
                }
                Switch(
                    checked = importProgress,
                    onCheckedChange = onToggleImportProgress,
                )
            }
            CompactActionButton(
                label = if (isImporting) "导入中…" else "确认导入",
                primary = true,
                enabled = !isImporting,
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun copyShareText(context: Context, text: String, onNotify: (String) -> Unit) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("banread_share", text))
    onNotify("已复制分享链接")
}

private fun shareTextViaSystem(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "分享伴读链接"))
}

private suspend fun decodeQrFromAlbumUri(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val opts = BitmapFactory.Options().apply { inSampleSize = albumQrSampleSize(bounds) }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)?.let { bmp ->
                try {
                    QrCodeGenerator.decodeFromBitmap(bmp)
                } finally {
                    bmp.recycle()
                }
            }
        }
    }.getOrNull()
}

/** 相册原图可能非常大：按最长边 ≤ 1024px 降采样解码，避免主线程卡顿与 OOM。 */
private fun albumQrSampleSize(opts: BitmapFactory.Options, maxDim: Int = 1024): Int {
    val largest = maxOf(opts.outWidth, opts.outHeight)
    if (largest <= maxDim) return 1
    var sample = 1
    while (largest / (sample * 2) >= maxDim) sample *= 2
    return sample
}
