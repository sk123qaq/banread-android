package app.banread.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
import app.banread.sync.CloudSyncBackend

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudSyncConfigPage(
    state: SettingsUiState,
    contentPadding: PaddingValues,
    onSelectCategory: (CloudSyncCategory) -> Unit,
    onSelectPreset: (String) -> Unit,
    onUpdateFields: ((DesktopSyncPanelState) -> DesktopSyncPanelState) -> Unit,
    onDisableCloud: () -> Unit,
    onSaveAndSync: () -> Unit,
    onSyncNow: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val sync = state.syncStatus
    val panel = state.desktopSync
    val hasStoredSecret = sync?.hasCloudSecret == true
    val activeBackend = sync?.cloudBackend ?: CloudSyncBackend.NONE
    val activePreset = CloudStoragePresetCatalog.findById(panel.selectedCloudPresetId)
        ?: CloudStoragePresetCatalog.presets.first()
    var secretVisible by remember { mutableStateOf(false) }

    val statusLabel = when (activeBackend) {
        CloudSyncBackend.NONE -> "未启用"
        CloudSyncBackend.WEBDAV -> activePreset.takeIf { it.backend == CloudSyncBackend.WEBDAV }?.name ?: "WebDAV"
        CloudSyncBackend.S3_R2 -> activePreset.takeIf { it.backend == CloudSyncBackend.S3_R2 }?.name ?: "S3 / R2"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BanReadSurfaceCard(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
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
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (activeBackend != CloudSyncBackend.NONE) palette.pine else palette.lineStrong),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = statusLabel,
                                color = palette.ink,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = sync?.lastSyncSummary ?: if (activeBackend == CloudSyncBackend.NONE) "选择下方平台完成配置" else "已就绪",
                                color = palette.ink3,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if ((sync?.pendingOpCount ?: 0) > 0) {
                            SingleLinePill(
                                text = "待重试 ${sync?.pendingOpCount}",
                                containerColor = palette.amberSoft,
                                contentColor = palette.amber,
                                borderColor = palette.amber,
                            )
                        }
                        Surface(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .clickable(enabled = !panel.isSyncingAll, onClick = onSyncNow),
                            color = palette.surfaceSubtle,
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(palette.borderWidth, palette.line),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "立即同步",
                                    tint = if (panel.isSyncingAll) palette.cinnabar else palette.ink2,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = palette.surfaceSubtle,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(palette.borderWidth, palette.line),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    CloudSyncCategory.entries.forEach { cat ->
                        val active = panel.selectedCloudCategory == cat
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) palette.surface else Color.Transparent)
                                .clickable { onSelectCategory(cat) }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = cat.labelZh,
                                color = if (active) palette.cinnabar else palette.ink2,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            val presetsInCat = CloudStoragePresetCatalog.byCategory(panel.selectedCloudCategory)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                presetsInCat.forEach { preset ->
                    val selected = panel.selectedCloudPresetId == preset.id
                    SingleLinePill(
                        text = preset.name,
                        containerColor = if (selected) palette.cinnabarSoft else palette.surface,
                        contentColor = if (selected) palette.cinnabar else palette.ink2,
                        borderColor = if (selected) palette.cinnabar else palette.lineStrong,
                        onClick = { onSelectPreset(preset.id) },
                    )
                }
            }

            BanReadSurfaceCard {
                when (panel.selectedCloudCategory) {
                    CloudSyncCategory.WEBDAV, CloudSyncCategory.MAINSTREAM_DRIVE -> {
                        if (panel.selectedCloudCategory == CloudSyncCategory.MAINSTREAM_DRIVE) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = activePreset.name,
                                    color = palette.ink,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                )
                                SingleLinePill(
                                    text = activePreset.tag,
                                    containerColor = palette.pineSoft,
                                    contentColor = palette.pine,
                                    borderColor = palette.pine,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        OutlinedTextField(
                            value = panel.webDavUrlInput,
                            onValueChange = { v ->
                                onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.WEBDAV, webDavUrlInput = v) }
                            },
                            label = { Text("WebDAV 地址") },
                            placeholder = { Text(activePreset.defaultEndpoint.ifBlank { "https://..." }, fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = panel.webDavUserInput,
                            onValueChange = { v ->
                                onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.WEBDAV, webDavUserInput = v) }
                            },
                            label = { Text("账号") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = panel.webDavSecretInput,
                            onValueChange = { v ->
                                onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.WEBDAV, webDavSecretInput = v) }
                            },
                            label = {
                                Text(if (hasStoredSecret) "密码 / 令牌（留空保留）" else activePreset.secretHint)
                            },
                            leadingIcon = {
                                Icon(Icons.Filled.Lock, contentDescription = null, tint = palette.pine, modifier = Modifier.size(15.dp))
                            },
                            trailingIcon = {
                                TextButton(onClick = { secretVisible = !secretVisible }) {
                                    Text(if (secretVisible) "隐藏" else "显示", fontSize = 11.sp)
                                }
                            },
                            singleLine = true,
                            visualTransformation = if (secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Bearer 令牌鉴权", color = palette.ink2, fontSize = 12.5.sp)
                            Switch(
                                checked = panel.webDavUseBearer,
                                onCheckedChange = { b ->
                                    onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.WEBDAV, webDavUseBearer = b) }
                                },
                            )
                        }
                    }

                    CloudSyncCategory.OBJECT_STORAGE -> {
                        OutlinedTextField(
                            value = panel.s3EndpointInput,
                            onValueChange = { v ->
                                onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.S3_R2, s3EndpointInput = v) }
                            },
                            label = { Text("Endpoint") },
                            placeholder = { Text(activePreset.defaultEndpoint.ifBlank { "https://..." }, fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = panel.s3BucketInput,
                                onValueChange = { v ->
                                    onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.S3_R2, s3BucketInput = v) }
                                },
                                label = { Text("Bucket") },
                                singleLine = true,
                                modifier = Modifier.weight(1.3f),
                            )
                            OutlinedTextField(
                                value = panel.s3RegionInput,
                                onValueChange = { v ->
                                    onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.S3_R2, s3RegionInput = v) }
                                },
                                label = { Text("Region") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = panel.s3AccessKeyInput,
                            onValueChange = { v ->
                                onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.S3_R2, s3AccessKeyInput = v) }
                            },
                            label = { Text("Access Key") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = panel.s3SecretKeyInput,
                            onValueChange = { v ->
                                onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.S3_R2, s3SecretKeyInput = v) }
                            },
                            label = { Text(if (hasStoredSecret) "Secret Key（留空保留）" else "Secret Key") },
                            leadingIcon = {
                                Icon(Icons.Filled.Lock, contentDescription = null, tint = palette.pine, modifier = Modifier.size(15.dp))
                            },
                            trailingIcon = {
                                TextButton(onClick = { secretVisible = !secretVisible }) {
                                    Text(if (secretVisible) "隐藏" else "显示", fontSize = 11.sp)
                                }
                            },
                            singleLine = true,
                            visualTransformation = if (secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            BanReadSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("同步内容", color = palette.ink2, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        CloudSyncFrequency.entries.forEach { freq ->
                            val active = panel.syncFrequency == freq
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (active) palette.ink else palette.surfaceSubtle)
                                    .clickable { onUpdateFields { it.copy(syncFrequency = freq) } }
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = freq.labelZh,
                                    color = if (active) palette.paper else palette.ink3,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val scopes = listOf(
                        Triple("进度", panel.syncProgress) { s: DesktopSyncPanelState -> s.copy(syncProgress = !s.syncProgress) },
                        Triple("批注", panel.syncNotes) { s: DesktopSyncPanelState -> s.copy(syncNotes = !s.syncNotes) },
                        Triple("问答", panel.syncQa) { s: DesktopSyncPanelState -> s.copy(syncQa = !s.syncQa) },
                        Triple("导图", panel.syncMaps) { s: DesktopSyncPanelState -> s.copy(syncMaps = !s.syncMaps) },
                    )
                    scopes.forEach { (label, enabled, toggle) ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (enabled) palette.cinnabarSoft else palette.surfaceSubtle)
                                .clickable { onUpdateFields(toggle) }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (enabled) palette.cinnabar else palette.ink3,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            if (activeBackend != CloudSyncBackend.NONE) {
                TextButton(
                    onClick = onDisableCloud,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("关闭云端同步", color = palette.danger, fontSize = 12.sp)
                }
            }
        }

        Surface(color = palette.surface, shadowElevation = 0.dp) {
            Column(modifier = Modifier.navigationBarsPadding()) {
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    CompactActionButton(
                        label = if (panel.isSyncingAll) "同步中…" else "保存并立即同步",
                        primary = true,
                        enabled = !panel.isSyncingAll,
                        onClick = onSaveAndSync,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
