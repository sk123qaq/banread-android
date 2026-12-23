package app.banread.app.ui.settings

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadTag
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.banReadCenteredContent
import app.banread.app.ui.theme.BanReadTheme
import app.banread.app.ui.theme.contrastOnColor
import app.banread.app.ui.theme.parseHexColorOrFallback
import app.banread.model.ByteSizeFormatter
import app.banread.model.WorkSummary
import app.banread.sync.ShareChannel
import kotlinx.coroutines.launch

internal data class MultiBookSummary(
    val selectedBooks: List<WorkSummary>,
    val noteOnlyCount: Int,
    val fullBookCount: Int,
    val totalBytes: Long?,
) {
    val sizeText: String?
        get() = formatShareSizeText(totalBytes)
}

/** 按真实字节数格式化；未知（null/0）时返回 null，让界面省略而不是编数字。 */
internal fun formatShareSizeText(totalBytes: Long?): String? =
    ByteSizeFormatter.formatNullableOneDecimal(totalBytes)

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

internal fun primaryBookLine(sendState: ShareSendDialogState): String? {
    val workId = sendState.selectedWorkId ?: return null
    val manifest = sendState.bookManifests[workId]
        ?: sendState.previewManifest?.takeIf { it.workId == workId }
        ?: return null
    val bytes = primaryBookSizeBytes(sendState) ?: return null
    return "《${manifest.title}》 · ${formatShareSizeText(bytes) ?: "—"}"
}

@Composable
internal fun MultiBookScanHint(summary: MultiBookSummary) {
    if (summary.selectedBooks.size <= 1) return
    val palette = BanReadTheme.palette
    Text(
        text = "局域网每次仅传主选 1 本，批量请用离线包",
        color = palette.ink3,
        fontSize = 11.5.sp,
    )
}

internal fun summarizeSelection(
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
internal fun TransferReceivePage(
    state: ShareHubUiState,
    contentPadding: PaddingValues,
    onUpdateReceiveInput: (String?, String?) -> Unit,
    onUpdateReceiveImportProgress: (Boolean) -> Unit,
    onParseReceive: (String?) -> Unit,
    onConfirmImport: () -> Unit,
    onClearReceivePreview: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val receiveState = state.shareReceive
    var torchEnabled by remember { mutableStateOf(false) }
    var scannerExpanded by remember { mutableStateOf(false) }
    var showManualPaste by remember { mutableStateOf(false) }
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

    if (scannerExpanded) {
        BackHandler { scannerExpanded = false }
    }
    if (showManualPaste) {
        BackHandler { showManualPaste = false }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
    ) {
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
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                BanReadSurfaceCard(padding = PaddingValues(18.dp)) {
                    Text(
                        text = "接收书籍与伴读资料",
                        color = palette.ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(16.dp))
                    CompactActionButton(
                        label = "扫描分享二维码",
                        primary = true,
                        onClick = { scannerExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                    Spacer(Modifier.height(10.dp))
                    CompactActionButton(
                        label = "从相册图片识别二维码",
                        onClick = { albumQrLauncher.launch("image/*") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Text(
                    text = "支持格式",
                    color = palette.ink3,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
                BanReadSurfaceCard(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(BanReadIcons.QrCode, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                            Text("局域网直传", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        }
                        BanReadTag(text = "二维码 · 配对码")
                    }
                    HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(BanReadIcons.PackageBox, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                            Text("离线资料包", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            BanReadTag(text = ".bcnote")
                            BanReadTag(text = ".bcshare")
                        }
                    }
                }

                Text(
                    text = "最近记录",
                    color = palette.ink3,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
                BanReadSurfaceCard(padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                    Text(
                        text = state.lastShareLog?.takeIf { it.isNotBlank() } ?: "暂无记录",
                        color = if (state.lastShareLog.isNullOrBlank()) palette.ink3 else palette.ink2,
                        fontSize = 12.5.sp,
                    )
                }

                if (receiveState.errorMessage != null && receiveState.preview == null && !showManualPaste) {
                    Surface(
                        color = palette.danger.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(12.dp),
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
}

@Composable
internal fun TransferSendPage(
    state: ShareHubUiState,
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
    onNotify: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val sendState = state.shareSend
    val summary = remember(
        state.shareWorks,
        sendState.bookSelections,
        sendState.bookManifests,
        sendState.selectedWorkId,
        sendState.previewManifest,
    ) {
        summarizeSelection(state.shareWorks, sendState)
    }
    val r2Config = state.r2RelayConfig
    var showAdvancedR2 by remember { mutableStateOf(r2Config != null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .banReadCenteredContent()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "待发送",
            color = palette.ink3,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
            val count = summary.selectedBooks.size
            val primaryBook = summary.selectedBooks.firstOrNull()
            val headline = when {
                count == 0 -> "未选择书籍"
                count == 1 -> "《${primaryBook?.title.orEmpty()}》"
                else -> "已选 $count 本书"
            }
            val meta = buildString {
                if (count > 0) append("已选 $count 本")
                if (summary.fullBookCount > 0) append(" · 含整书") else if (count > 0) append(" · 仅资料")
                summary.sizeText?.let { append(" · 约 $it") }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val badgeBg = primaryBook?.clothColor?.let { parseHexColorOrFallback(it) } ?: palette.ink
                Box(
                    modifier = Modifier
                        .size(width = 38.dp, height = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = primaryBook?.title?.take(1)?.ifBlank { "书" } ?: "书",
                        color = contrastOnColor(badgeBg),
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        color = palette.ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            color = palette.ink3,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                CompactActionButton(label = "更换", onClick = onOpenBookPicker)
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            Spacer(Modifier.height(10.dp))

            Text(
                text = "包含内容",
                color = palette.ink3,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            ContentScopeChips(
                sendState = sendState,
                onToggleIncludeBody = onToggleSendIncludeBody,
                onUpdateOptions = onUpdateSendOptions,
            )
        }

        Text(
            text = "发送方式",
            color = palette.ink3,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
        )
        BanReadSurfaceCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            LanDirectShareSection(
                sendState = sendState,
                summary = summary,
                lanStartLabel = "生成二维码与链接",
                onStartLan = onStartLan,
                onStopLan = onStopLan,
                onCopy = { url -> copyShareText(context, url, onNotify) },
                onSystemShare = { url -> shareTextViaSystem(context, url) },
            )
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            OfflinePackageShareSection(
                sendState = sendState,
                summary = summary,
                onExportOffline = onExportOffline,
            )
        }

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

        Text(
            text = "高级",
            color = palette.ink3,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
        )
        BanReadSurfaceCard(padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAdvancedR2 = !showAdvancedR2 },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(BanReadIcons.CloudSync, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                    Text(
                        text = "自定义中转服务",
                        color = palette.ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (r2Config != null) "已配置" else "未配置",
                        color = palette.ink3,
                        fontSize = 12.sp,
                    )
                    Icon(
                        imageVector = if (showAdvancedR2) BanReadIcons.ChevronUp else BanReadIcons.ChevronRight,
                        contentDescription = if (showAdvancedR2) "收起" else "展开",
                        tint = palette.ink3,
                        modifier = Modifier.size(16.dp),
                    )
                }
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
                            danger = true,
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
