package app.banread.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import app.banread.model.DesktopBookSummary
import app.banread.model.WorkId
import app.banread.model.WorkSummary
import app.banread.sync.CloudSyncBackend
import app.banread.sync.R2RelayConfig
import app.banread.sync.ShareChannel

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopCatalogDialog(
    panel: DesktopSyncPanelState,
    onQueryChange: (String) -> Unit,
    onToggleOnlyWithCache: (Boolean) -> Unit,
    onSearch: () -> Unit,
    onPullBook: (WorkId) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = {
            Text("桌面书库目录", color = palette.ink, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = panel.catalogQuery,
                        onValueChange = onQueryChange,
                        label = { Text("搜索书名 / 作者 / UID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionButton(label = "搜索", primary = true, onClick = onSearch)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("仅显示已有预置伴读缓存", color = palette.ink2, fontSize = 12.sp)
                    Switch(
                        checked = panel.catalogOnlyWithCache,
                        onCheckedChange = onToggleOnlyWithCache,
                    )
                }
                if (panel.isLoadingCatalog) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("正在查询桌面书目…", color = palette.ink3, fontSize = 12.sp)
                    }
                } else if (panel.catalogBooks.isEmpty()) {
                    Text("未找到匹配书目", color = palette.ink3, fontSize = 12.sp)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        panel.catalogBooks.take(40).forEach { book: DesktopBookSummary ->
                            BanReadSurfaceCard(padding = PaddingValues(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = book.title,
                                            color = palette.ink,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${book.uid.raw} · ${book.author.ifBlank { "未知作者" }} · ${book.logicalChapterCount} 章",
                                            color = palette.ink3,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(Modifier.size(6.dp))
                                    CompactActionButton(
                                        label = "拉取",
                                        enabled = !panel.isPullingBundles,
                                        onClick = { onPullBook(book.uid) },
                                    )
                                }
                                if (book.hasCompanionCache) {
                                    Spacer(Modifier.height(4.dp))
                                    SingleLinePill(
                                        text = "含桌面预置伴读缓存",
                                        containerColor = palette.pineSoft,
                                        contentColor = palette.pine,
                                        borderColor = palette.pine,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = palette.ink2)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudShardConfigDialog(
    panel: DesktopSyncPanelState,
    hasStoredSecret: Boolean,
    onUpdateFields: ((DesktopSyncPanelState) -> DesktopSyncPanelState) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = {
            Text("云端轻状态分片同步", color = palette.ink, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "仅同步 progress/<uid>/<device>.json 与 notes/<uid>/<device>.jsonl（<= 2 MiB，严禁上传原书或大图谱）。",
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        CloudSyncBackend.NONE to "关闭",
                        CloudSyncBackend.WEBDAV to "WebDAV",
                        CloudSyncBackend.S3_R2 to "S3 / R2",
                    ).forEach { (backend, label) ->
                        val selected = panel.selectedCloudBackend == backend
                        SingleLinePill(
                            text = label,
                            containerColor = if (selected) palette.cinnabar else palette.surfaceSubtle,
                            contentColor = if (selected) Color.White else palette.ink,
                            borderColor = if (selected) palette.cinnabar else palette.lineStrong,
                            onClick = { onUpdateFields { it.copy(selectedCloudBackend = backend) } },
                        )
                    }
                }

                when (panel.selectedCloudBackend) {
                    CloudSyncBackend.NONE -> {
                        Text("已关闭云端分片同步，仅保留本机或桌面网关同步。", color = palette.ink2, fontSize = 12.sp)
                    }
                    CloudSyncBackend.WEBDAV -> {
                        OutlinedTextField(
                            value = panel.webDavUrlInput,
                            onValueChange = { v -> onUpdateFields { it.copy(webDavUrlInput = v) } },
                            label = { Text("WebDAV 根地址 (https://...)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = panel.webDavUserInput,
                            onValueChange = { v -> onUpdateFields { it.copy(webDavUserInput = v) } },
                            label = { Text("用户名（Bearer 模式可留空）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = panel.webDavSecretInput,
                            onValueChange = { v -> onUpdateFields { it.copy(webDavSecretInput = v) } },
                            label = {
                                Text(if (hasStoredSecret) "密码 / Token（留空保留原密钥）" else "密码 / Token（Tink 加密）")
                            },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("使用 Bearer Token 鉴权", color = palette.ink, fontSize = 12.5.sp)
                            Switch(
                                checked = panel.webDavUseBearer,
                                onCheckedChange = { b -> onUpdateFields { it.copy(webDavUseBearer = b) } },
                            )
                        }
                    }
                    CloudSyncBackend.S3_R2 -> {
                        OutlinedTextField(
                            value = panel.s3EndpointInput,
                            onValueChange = { v -> onUpdateFields { it.copy(s3EndpointInput = v) } },
                            label = { Text("Endpoint (https://<id>.r2.cloudflarestorage.com)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = panel.s3BucketInput,
                            onValueChange = { v -> onUpdateFields { it.copy(s3BucketInput = v) } },
                            label = { Text("Bucket 名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = panel.s3RegionInput,
                            onValueChange = { v -> onUpdateFields { it.copy(s3RegionInput = v) } },
                            label = { Text("Region (R2 默认 auto)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = panel.s3AccessKeyInput,
                            onValueChange = { v -> onUpdateFields { it.copy(s3AccessKeyInput = v) } },
                            label = { Text("Access Key ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = panel.s3SecretKeyInput,
                            onValueChange = { v -> onUpdateFields { it.copy(s3SecretKeyInput = v) } },
                            label = {
                                Text(if (hasStoredSecret) "Secret Key（留空保留原密钥）" else "Secret Access Key（Tink 加密）")
                            },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSave,
                colors = ButtonDefaults.buttonColors(containerColor = palette.cinnabar, contentColor = Color.White),
            ) {
                Text("保存配置")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = palette.ink2)
            }
        },
    )
}

