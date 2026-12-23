package app.banread.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import app.banread.app.ui.components.BanReadChip
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadTag
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.banReadFloatingShadow
import app.banread.app.ui.theme.BanReadTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ContentScopeChips(
    sendState: ShareSendDialogState,
    onToggleIncludeBody: () -> Unit,
    onUpdateOptions: ((ShareSendDialogState) -> ShareSendDialogState) -> Unit,
) {
    val palette = BanReadTheme.palette
    val companionActive = sendState.includeMaps || sendState.includeQa
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BanReadChip(
                text = "正文",
                selected = sendState.includeBody,
                containerColor = if (sendState.includeBody) palette.selectedContainer else palette.surfaceSubtle,
                contentColor = if (sendState.includeBody) palette.selectedContent else palette.ink2,
                borderColor = if (sendState.includeBody) palette.cinnabar else palette.line,
                onClick = onToggleIncludeBody,
                fillWidth = true,
                onCard = true,
                modifier = Modifier.weight(1f),
            )
            BanReadChip(
                text = "笔记与批注",
                selected = sendState.includeNotes,
                containerColor = if (sendState.includeNotes) palette.selectedContainer else palette.surfaceSubtle,
                contentColor = if (sendState.includeNotes) palette.selectedContent else palette.ink2,
                borderColor = if (sendState.includeNotes) palette.cinnabar else palette.line,
                onClick = { onUpdateOptions { it.copy(includeNotes = !it.includeNotes) } },
                fillWidth = true,
                onCard = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BanReadChip(
                text = "伴读图谱与档案",
                selected = companionActive,
                containerColor = if (companionActive) palette.selectedContainer else palette.surfaceSubtle,
                contentColor = if (companionActive) palette.selectedContent else palette.ink2,
                borderColor = if (companionActive) palette.cinnabar else palette.line,
                onClick = {
                    onUpdateOptions {
                        val next = !(it.includeMaps || it.includeQa)
                        it.copy(includeMaps = next, includeQa = next)
                    }
                },
                fillWidth = true,
                onCard = true,
                modifier = Modifier.weight(1f),
            )
            BanReadChip(
                text = "阅读进度",
                selected = sendState.includeProgress,
                containerColor = if (sendState.includeProgress) palette.selectedContainer else palette.surfaceSubtle,
                contentColor = if (sendState.includeProgress) palette.selectedContent else palette.ink2,
                borderColor = if (sendState.includeProgress) palette.cinnabar else palette.line,
                onClick = { onUpdateOptions { it.copy(includeProgress = !it.includeProgress) } },
                fillWidth = true,
                onCard = true,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun LanDirectShareSection(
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(BanReadIcons.QrCode, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                Text(
                    text = "局域网直传",
                    color = palette.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
            BanReadTag(text = if (activeUrl != null) "直传中" else "同一网络")
        }

        MultiBookScanHint(summary = summary)

        val currentQrBitmap = qrBitmap
        if (currentQrBitmap != null && activeUrl != null) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val qrShape = RoundedCornerShape(14.dp)
                Surface(
                    modifier = if (palette.floatingStyle) {
                        Modifier.banReadFloatingShadow(3.dp, qrShape, palette)
                    } else {
                        Modifier
                    },
                    color = Color.White,
                    shape = qrShape,
                    border = if (palette.floatingStyle) null else BorderStroke(1.dp, palette.line),
                ) {
                    Image(
                        bitmap = currentQrBitmap,
                        contentDescription = "分享二维码",
                        modifier = Modifier
                            .size(180.dp)
                            .padding(10.dp),
                    )
                }
                if (!pairingCode.isNullOrBlank()) {
                    Text(
                        text = "6 位配对码",
                        color = palette.ink3,
                        fontSize = 11.sp,
                    )
                    Surface(
                        color = palette.surfaceSubtle,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = pairingCode.chunked(3).joinToString(" "),
                            color = palette.ink,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            letterSpacing = 2.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompactActionButton(
                    label = "复制链接",
                    primary = true,
                    onClick = { onCopy(activeUrl) },
                    modifier = Modifier.weight(1f),
                )
                CompactActionButton(
                    label = "系统分享",
                    onClick = { onSystemShare(activeUrl) },
                    modifier = Modifier.weight(1f),
                )
            }
            CompactActionButton(
                label = "停止直传服务",
                danger = true,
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

@Composable
internal fun OfflinePackageShareSection(
    sendState: ShareSendDialogState,
    summary: MultiBookSummary,
    onExportOffline: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val ext = if (summary.fullBookCount > 0) ".bcshare" else ".bcnote"
    val meta = listOfNotNull(ext, summary.sizeText).joinToString(" · ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(BanReadIcons.PackageBox, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                Text(
                    text = "离线资料包",
                    color = palette.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
            BanReadTag(text = meta)
        }
        CompactActionButton(
            label = if (sendState.isBusy) "打包中…" else "导出离线包",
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
                    Text("临时中转链接", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    Text(relayBaseUrl, color = palette.ink3, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BanReadTag(text = "24h 加密")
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
                    CompactActionButton(label = "系统分享", onClick = { onSystemShare(url) }, modifier = Modifier.weight(1f))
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
