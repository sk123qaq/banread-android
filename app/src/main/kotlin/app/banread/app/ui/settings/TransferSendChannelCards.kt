package app.banread.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ContentScopeChips(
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
            containerColor = if (sendState.includeBody) palette.selectedContainer else palette.surfaceSubtle,
            contentColor = if (sendState.includeBody) palette.selectedContent else palette.ink2,
            borderColor = if (sendState.includeBody) palette.cinnabar else palette.line,
            onClick = onToggleIncludeBody,
        )
        SingleLinePill(
            text = "笔记与批注",
            containerColor = if (sendState.includeNotes) palette.selectedContainer else palette.surfaceSubtle,
            contentColor = if (sendState.includeNotes) palette.selectedContent else palette.ink2,
            borderColor = if (sendState.includeNotes) palette.cinnabar else palette.line,
            onClick = { onUpdateOptions { it.copy(includeNotes = !it.includeNotes) } },
        )
        val companionActive = sendState.includeMaps || sendState.includeQa
        SingleLinePill(
            text = "伴读图谱与档案",
            containerColor = if (companionActive) palette.selectedContainer else palette.surfaceSubtle,
            contentColor = if (companionActive) palette.selectedContent else palette.ink2,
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
            containerColor = if (sendState.includeProgress) palette.selectedContainer else palette.surfaceSubtle,
            contentColor = if (sendState.includeProgress) palette.selectedContent else palette.ink2,
            borderColor = if (sendState.includeProgress) palette.cinnabar else palette.line,
            onClick = { onUpdateOptions { it.copy(includeProgress = !it.includeProgress) } },
        )
    }
}

@Composable
internal fun LanDirectShareCard(
    sendState: ShareSendDialogState,
    summary: MultiBookSummary,
    lanStartLabel: String,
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
                    label = if (sendState.isBusy) "准备中…" else lanStartLabel,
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
internal fun OfflinePackageShareCard(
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
internal fun R2RelayShareCard(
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
