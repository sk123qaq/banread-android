package app.banread.app.ui.settings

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.banReadCenteredContent
import app.banread.app.ui.theme.BanReadTheme

@Composable
internal fun DesktopHealthAndPairPage(
    state: SyncSettingsUiState,
    initialScanMode: Boolean,
    contentPadding: PaddingValues,
    onPairUriChange: (String) -> Unit,
    onPairDesktop: () -> Unit,
    onCheckHealth: () -> Unit,
    onUnpair: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    val desktop = state.syncStatus?.desktop
    val panel = state.desktopSync
    val isPaired = desktop?.isPaired == true
    val isReachable = desktop?.isReachable == true

    var scanMode by remember(initialScanMode) { mutableStateOf(initialScanMode) }
    var torchEnabled by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            modifier = Modifier
                .banReadCenteredContent()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            color = palette.surfaceSubtle,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(palette.borderWidth, palette.line),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (scanMode) palette.surface else Color.Transparent)
                        .clickable { scanMode = true }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "扫码配对",
                        color = if (scanMode) palette.cinnabar else palette.ink2,
                        fontSize = 12.sp,
                        fontWeight = if (scanMode) FontWeight.Bold else FontWeight.Medium,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (!scanMode) palette.surface else Color.Transparent)
                        .clickable { scanMode = false }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "链接 / 诊断",
                        color = if (!scanMode) palette.cinnabar else palette.ink2,
                        fontSize = 12.sp,
                        fontWeight = if (!scanMode) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }

        if (scanMode) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                QrCameraScannerStage(
                    paused = panel.isPairing,
                    torchEnabled = torchEnabled,
                    onToggleTorch = { torchEnabled = !torchEnabled },
                    onPickAlbumQr = null,
                    onPickOfflinePackage = null,
                    onOpenManualPaste = { scanMode = false },
                    onQrDetected = { raw ->
                        onPairUriChange(raw)
                        onPairDesktop()
                        scanMode = false
                    },
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .banReadCenteredContent()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BanReadSurfaceCard {
                    OutlinedTextField(
                        value = panel.pairUriInput,
                        onValueChange = onPairUriChange,
                        placeholder = { Text("bc-pair://v1?base=http://...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    CompactActionButton(
                        label = if (panel.isPairing) "配对中…" else "验证并连接",
                        primary = true,
                        enabled = !panel.isPairing,
                        onClick = onPairDesktop,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (isPaired) {
                    BanReadSurfaceCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "当前桌面网关",
                                    color = palette.ink3,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = desktop?.baseUrl.orEmpty(),
                                    color = palette.ink,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            SingleLinePill(
                                text = if (isReachable) "● 在线" else "● 待检",
                                containerColor = if (isReachable) palette.pineSoft else palette.surfaceSubtle,
                                contentColor = if (isReachable) palette.pine else palette.ink3,
                                borderColor = if (isReachable) palette.pine else palette.line,
                            )
                        }
                        panel.healthStatusText?.let { status ->
                            Spacer(Modifier.height(6.dp))
                            Text(status, color = if (isReachable) palette.pine else palette.ink2, fontSize = 11.5.sp)
                        }
                        Spacer(Modifier.height(10.dp))
                        var confirmHealthUnpair by remember { mutableStateOf(false) }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompactActionButton(
                                label = if (panel.isCheckingHealth) "检测中…" else "检查连接",
                                enabled = !panel.isCheckingHealth,
                                onClick = onCheckHealth,
                                modifier = Modifier.weight(1f),
                            )
                            CompactActionButton(
                                label = "解除配对",
                                onClick = { confirmHealthUnpair = true },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (confirmHealthUnpair) {
                            AlertDialog(
                                onDismissRequest = { confirmHealthUnpair = false },
                                containerColor = palette.surface,
                                titleContentColor = palette.ink,
                                textContentColor = palette.ink2,
                                title = { Text("解除桌面配对") },
                                text = { Text("解除后将清除桌面配对令牌，本地书籍与笔记进度不受影响。") },
                                confirmButton = {
                                    TextButton(
                                        onClick = {
                                            confirmHealthUnpair = false
                                            onUnpair()
                                        },
                                    ) {
                                        Text("确认解除", color = palette.danger)
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { confirmHealthUnpair = false }) {
                                        Text("取消")
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
