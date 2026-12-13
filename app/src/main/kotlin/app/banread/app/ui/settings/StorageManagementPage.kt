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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.BorderStroke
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
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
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
                        Text("伴读总存储占用", color = palette.ink3, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (stats.isLoading) "正在统计…" else ByteSizeFormatter.formatCompact(stats.totalBytes),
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
                            text = "占用 ${ByteSizeFormatter.formatCompact(stats.originalBooksBytes)} · 包含 EPUB / PDF / TXT / .bcbook 原件",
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
                            text = "占用 ${ByteSizeFormatter.formatCompact(stats.compiledCacheBytes)}",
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
                            text = "${ByteSizeFormatter.formatCompact(stats.l3TotalBytes)} / ${ByteSizeFormatter.formatCompact(stats.l3LimitBytes)} 上限",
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
                    text = "已固定（Pin）保留 ${stats.l3PinnedCount} 条（${ByteSizeFormatter.formatCompact(stats.l3PinnedBytes)}）· 可安全清理 ${ByteSizeFormatter.formatCompact(stats.l3UnpinnedBytes)}",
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
                            text = "占用 ${ByteSizeFormatter.formatCompact(stats.tempResidualBytes)} · downloads / share_exports",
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

        item(key = "storage_diagnostics") {
            BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("诊断日志", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(
                                text = "本地脱敏运行日志（自动隐藏密钥、密码与正文内容）",
                                color = palette.ink3,
                                fontSize = 12.sp,
                            )
                        }
                        SingleLinePill(
                            text = ByteSizeFormatter.formatCompact(diagnosticLogBytes),
                            containerColor = palette.surfaceSubtle,
                            contentColor = palette.ink2,
                            borderColor = palette.line,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onExportDiagnostics,
                            enabled = !isExportingDiagnostics,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.cinnabar,
                                contentColor = palette.onAccent,
                            ),
                        ) {
                            Text(
                                text = if (isExportingDiagnostics) "导出中…" else "导出诊断日志",
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        OutlinedButton(
                            onClick = onClearDiagnostics,
                            enabled = !isExportingDiagnostics && diagnosticLogBytes > 0L,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, palette.lineStrong),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.surface,
                                contentColor = palette.ink,
                            ),
                        ) {
                            Text(
                                text = "清空日志",
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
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
                "将清除所有未固定的 L3 伴读缓存（${ByteSizeFormatter.formatCompact(stats.l3UnpinnedBytes)}），已手动固定的 ${stats.l3PinnedCount} 条重要 AI 结果将完整保留。"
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
