package app.banread.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadCenteredLazyColumn
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadTag
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme

@Composable
internal fun DesktopConnectionHomePage(
    state: SyncSettingsUiState,
    contentPadding: PaddingValues,
    onPairUriChange: (String) -> Unit,
    onPairDesktop: () -> Unit,
    onOpenPullPage: () -> Unit,
    onOpenCatalogPage: () -> Unit,
    onOpenHealthPage: (startInScanMode: Boolean) -> Unit,
    onUnpair: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val desktop = state.syncStatus?.desktop
    val panel = state.desktopSync
    val isPaired = desktop?.isPaired == true
    val isReachable = desktop?.isReachable == true
    val outboxCount = panel.outboxTickets.size
    val catalogCount = panel.catalogBooks.size
    val cachedCount = panel.catalogBooks.count { it.hasCompanionCache }
    var confirmUnpairOpen by remember { mutableStateOf(false) }

    BanReadCenteredLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .imePadding(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!isPaired) {
            item(key = "desktop_unpaired") {
                BanReadSurfaceCard(padding = PaddingValues(0.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenHealthPage(true) }
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(palette.cinnabarSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(BanReadIcons.MatrixGrid, contentDescription = null, tint = palette.cinnabar, modifier = Modifier.size(16.dp))
                            }
                            Text(
                                text = "扫描桌面二维码",
                                color = palette.ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Icon(BanReadIcons.ChevronRight, contentDescription = null, tint = palette.cinnabar, modifier = Modifier.size(16.dp))
                    }
                    HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = panel.pairUriInput,
                            onValueChange = onPairUriChange,
                            placeholder = { Text("粘贴 bc-pair:// 配对链接", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        CompactActionButton(
                            label = if (panel.isPairing) "连接中" else "连接",
                            primary = true,
                            enabled = !panel.isPairing,
                            onClick = onPairDesktop,
                        )
                    }
                }
            }

            item(key = "desktop_bind_command") {
                val bindCmd = "python -m bookcorpus.mobile_gateway --mobile-bind"
                BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "桌面端配对命令",
                            color = palette.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Surface(
                            modifier = Modifier
                                .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("banread_bind_cmd", bindCmd))
                                    onNotify("已复制桌面端启动命令")
                                },
                            color = palette.surfaceSubtle,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(palette.borderWidth, palette.line),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(BanReadIcons.Copy, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(13.dp))
                                Text("复制", color = palette.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        color = palette.surfaceSubtle,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(palette.borderWidth, palette.line),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = bindCmd,
                            color = palette.ink,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            softWrap = true,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            item(key = "desktop_unlock_label") {
                Text(
                    text = "配对后解锁",
                    color = palette.ink3,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                )
            }

            item(key = "desktop_mode_comparison") {
                BanReadSurfaceCard(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                    listOf(
                        BanReadIcons.Bookshelf to "桌面书库浏览",
                        BanReadIcons.Sparkles to "预计算伴读缓存",
                        BanReadIcons.Upload to "待读列表推送",
                    ).forEachIndexed { idx, (icon, label) ->
                        if (idx > 0) {
                            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                        }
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
                                Icon(icon, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                                Text(label, color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            }
                            BanReadTag(text = "待配对")
                        }
                    }
                }
            }
        } else {
            item(key = "desktop_dashboard") {
                BanReadSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (isReachable) palette.pine else palette.amber),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isReachable) "桌面已在线" else "已配对桌面",
                                    color = palette.ink,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                )
                                Text(
                                    text = desktop?.baseUrl.orEmpty(),
                                    color = palette.ink3,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        SingleLinePill(
                            text = if (isReachable) "在线" else "待检测",
                            containerColor = if (isReachable) palette.pineSoft else palette.surfaceSubtle,
                            contentColor = if (isReachable) palette.pine else palette.ink3,
                            borderColor = if (isReachable) palette.pine else palette.line,
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DesktopMetricTile(
                            value = outboxCount.toString(),
                            label = "待拉取",
                            accentColor = if (outboxCount > 0) palette.cinnabar else palette.ink,
                            modifier = Modifier.weight(1f),
                        )
                        DesktopMetricTile(
                            value = catalogCount.toString(),
                            label = "桌面书库",
                            accentColor = palette.ink,
                            modifier = Modifier.weight(1f),
                        )
                        DesktopMetricTile(
                            value = cachedCount.toString(),
                            label = "预置伴读",
                            accentColor = palette.pine,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            item(key = "desktop_nav_list") {
                BanReadSurfaceCard(padding = PaddingValues(0.dp)) {
                    DesktopNavRow(
                        glyph = "",
                        icon = BanReadIcons.Download,
                        glyphBg = palette.cinnabarSoft,
                        glyphTint = palette.cinnabar,
                        title = "拉取新书",
                        badge = if (outboxCount > 0) outboxCount.toString() else null,
                        badgePrimary = outboxCount > 0,
                        valueText = if (outboxCount > 0) null else "查看队列",
                        onClick = onOpenPullPage,
                    )
                    HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    DesktopNavRow(
                        glyph = "",
                        icon = BanReadIcons.ListBullet,
                        glyphBg = palette.surfaceSubtle,
                        glyphTint = palette.ink2,
                        title = "桌面书目",
                        valueText = if (catalogCount > 0) "$catalogCount 本" else "浏览",
                        onClick = onOpenCatalogPage,
                    )
                    HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    DesktopNavRow(
                        glyph = "",
                        icon = BanReadIcons.ShieldAudit,
                        glyphBg = palette.surfaceSubtle,
                        glyphTint = palette.ink2,
                        title = "连接诊断与配对",
                        valueText = if (isReachable) "正常" else "检测",
                        valueColor = if (isReachable) palette.pine else palette.ink3,
                        onClick = { onOpenHealthPage(false) },
                    )
                }
            }

            item(key = "desktop_unpair_card") {
                BanReadSurfaceCard(
                    padding = PaddingValues(vertical = 12.dp),
                    onClick = { confirmUnpairOpen = true },
                ) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "解除桌面配对",
                            color = palette.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }

    if (confirmUnpairOpen) {
        AlertDialog(
            onDismissRequest = { confirmUnpairOpen = false },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink2,
            title = { Text("解除桌面配对") },
            text = { Text("解除后将停止与该桌面网关的通信并清除本机配对令牌，已导入本地的书籍、笔记与进度完整保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmUnpairOpen = false
                        onUnpair()
                    },
                ) {
                    Text("确认解除", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnpairOpen = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun DesktopMetricTile(
    value: String,
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier,
        color = palette.surfaceSubtle,
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                color = accentColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = label,
                color = palette.ink3,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun DesktopNavRow(
    glyph: String,
    icon: ImageVector? = null,
    glyphBg: Color,
    glyphTint: Color,
    title: String,
    badge: String? = null,
    badgePrimary: Boolean = false,
    valueText: String? = null,
    valueColor: Color? = null,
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
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(glyphBg),
                contentAlignment = Alignment.Center,
            ) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, tint = glyphTint, modifier = Modifier.size(15.dp))
                } else {
                    Text(glyph, color = glyphTint, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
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
            if (!badge.isNullOrBlank()) {
                Surface(
                    color = if (badgePrimary) palette.cinnabar else palette.surfaceSubtle,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = badge,
                        color = if (badgePrimary) palette.onAccent else palette.ink2,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            if (!valueText.isNullOrBlank()) {
                Text(
                    text = valueText,
                    color = valueColor ?: palette.ink3,
                    fontSize = 12.sp,
                )
            }
            Icon(BanReadIcons.ChevronRight, contentDescription = null, tint = palette.ink3, modifier = Modifier.size(16.dp))
        }
    }
}
