package app.banread.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadCenteredLazyColumn
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadTag
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ByteSizeFormatter

@Composable
internal fun StorageManagementPage(
    stats: StorageStatsState,
    contentPadding: PaddingValues,
    onCleanStorage: (StorageCleanKind) -> Unit,
    diagnosticLogBytes: Long = 0L,
    isExportingDiagnostics: Boolean = false,
    onExportDiagnostics: () -> Unit = {},
    onClearDiagnostics: () -> Unit = {},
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
                        Text("总占用", color = palette.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (stats.isLoading) "统计中…" else ByteSizeFormatter.formatCompact(stats.totalBytes),
                            color = palette.ink,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    BanReadTag(text = "${stats.booksCount} 本书籍")
                }
            }
        }

        item(key = "storage_breakdown") {
            val limit = stats.l3LimitBytes.coerceAtLeast(1L)
            val progress = (stats.l3TotalBytes.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
            BanReadSurfaceCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(BanReadIcons.Lock, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                        Column {
                            Text("原始书籍文件", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(ByteSizeFormatter.formatCompact(stats.originalBooksBytes), color = palette.ink3, fontSize = 11.5.sp)
                        }
                    }
                    BanReadTag(
                        text = "受保护",
                        containerColor = palette.pineSoft,
                        contentColor = palette.pine,
                        borderColor = palette.pine,
                    )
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
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(BanReadIcons.ListBullet, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                        Column {
                            Text("排版编译缓存", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "${ByteSizeFormatter.formatCompact(stats.compiledCacheBytes)} · 可重建",
                                color = palette.cinnabar,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    CompactActionButton(
                        label = if (stats.isCleaningKind == StorageCleanKind.COMPILED) "清理中…" else "清理",
                        enabled = stats.isCleaningKind == null && stats.compiledCacheBytes > 0L,
                        onClick = { pendingClean = StorageCleanKind.COMPILED },
                    )
                }
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Column(modifier = Modifier.padding(vertical = 12.dp)) {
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
                            Icon(BanReadIcons.Sparkles, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                            Column {
                                Text("AI 伴读缓存", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "${ByteSizeFormatter.formatCompact(stats.l3TotalBytes)} / ${ByteSizeFormatter.formatCompact(stats.l3LimitBytes)} · 已固定 ${stats.l3PinnedCount} 条",
                                    color = palette.ink3,
                                    fontSize = 11.5.sp,
                                )
                            }
                        }
                        CompactActionButton(
                            label = if (stats.isCleaningKind == StorageCleanKind.L3_UNPINNED) "清理中…" else "清理未固定",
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
                            .padding(start = 28.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp)),
                    )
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
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(BanReadIcons.Trash, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(18.dp))
                        Column {
                            Text("临时残留", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(ByteSizeFormatter.formatCompact(stats.tempResidualBytes), color = palette.ink3, fontSize = 11.5.sp)
                        }
                    }
                    CompactActionButton(
                        label = if (stats.isCleaningKind == StorageCleanKind.TEMP_RESIDUALS) "清理中…" else "清理",
                        enabled = stats.isCleaningKind == null && stats.tempResidualBytes > 0L,
                        onClick = { pendingClean = StorageCleanKind.TEMP_RESIDUALS },
                    )
                }
            }
        }

        item(key = "storage_diagnostics") {
            BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("诊断日志", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        BanReadTag(text = ByteSizeFormatter.formatCompact(diagnosticLogBytes))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CompactActionButton(
                            label = if (isExportingDiagnostics) "导出中…" else "导出日志",
                            primary = true,
                            enabled = !isExportingDiagnostics,
                            onClick = onExportDiagnostics,
                            modifier = Modifier.weight(1.25f),
                        )
                        CompactActionButton(
                            label = "清空",
                            enabled = !isExportingDiagnostics && diagnosticLogBytes > 0L,
                            onClick = onClearDiagnostics,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }

    pendingClean?.let { kind ->
        val (title, body) = when (kind) {
            StorageCleanKind.COMPILED -> "清理排版编译缓存" to
                "确定清理 ${ByteSizeFormatter.formatCompact(stats.compiledCacheBytes)} 编译缓存吗？打开书籍时会自动按需重建，不影响阅读进度和批注。"
            StorageCleanKind.L3_UNPINNED -> "清理未固定 AI 缓存" to
                "将清除所有未固定的伴读缓存（${ByteSizeFormatter.formatCompact(stats.l3UnpinnedBytes)}），已手动固定的 ${stats.l3PinnedCount} 条重要 AI 结果将完整保留。"
            StorageCleanKind.TEMP_RESIDUALS -> "清理临时文件与导出包残留" to
                "将移除未完成的下载分片及历史分享导出文件（${ByteSizeFormatter.formatCompact(stats.tempResidualBytes)}）。"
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
