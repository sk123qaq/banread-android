package app.banread.app.ui.settings

import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.banReadCenteredContent
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.banReadSwitchColors
import app.banread.app.ui.theme.BanReadTheme
import app.banread.sync.CloudSyncBackend
import app.banread.sync.PendingSyncOpDetail
import app.banread.sync.SyncErrorCategory
import app.banread.sync.SyncOpKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun CloudSyncConfigPage(
    state: SyncSettingsUiState,
    contentPadding: PaddingValues,
    onSelectCategory: (CloudSyncCategory) -> Unit,
    onSelectPreset: (String) -> Unit,
    onUpdateFields: ((DesktopSyncPanelState) -> DesktopSyncPanelState) -> Unit,
    onDisableCloud: () -> Unit,
    onTestConnection: () -> Unit,
    onSaveAndSync: () -> Unit,
    onSyncNow: () -> Unit,
    onRefreshPendingDetails: () -> Unit,
    onRetryPendingOp: (String) -> Unit,
    onClearPendingQueue: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val sync = state.syncStatus
    val panel = state.desktopSync
    val hasStoredSecret = hasStoredSecretFor(panel.selectedCloudCategory, sync)
    val activeBackend = sync?.cloudBackend ?: CloudSyncBackend.NONE
    val activePreset = CloudStoragePresetCatalog.findById(panel.selectedCloudPresetId)
        ?: CloudStoragePresetCatalog.presets.first()
    var secretVisible by remember { mutableStateOf(false) }
    var alistGuideExpanded by remember { mutableStateOf(false) }
    var pendingSheetOpen by remember { mutableStateOf(false) }
    var confirmDisableOpen by remember { mutableStateOf(false) }

    val statusLabel = when (activeBackend) {
        CloudSyncBackend.NONE -> "未启用"
        CloudSyncBackend.WEBDAV -> activePreset.takeIf { it.backend == CloudSyncBackend.WEBDAV }?.name ?: "WebDAV"
        CloudSyncBackend.S3_R2 -> activePreset.takeIf { it.backend == CloudSyncBackend.S3_R2 }?.name ?: "S3 / R2"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .banReadCenteredContent()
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
                                onClick = {
                                    onRefreshPendingDetails()
                                    pendingSheetOpen = true
                                },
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
                        containerColor = if (selected) palette.selectedContainer else palette.surface,
                        contentColor = if (selected) palette.selectedContent else palette.ink2,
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
                                    text = "需自建 Alist WebDAV 桥接",
                                    containerColor = palette.amberSoft,
                                    contentColor = palette.amber,
                                    borderColor = palette.amber,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Surface(
                                color = palette.surfaceSubtle,
                                shape = RoundedCornerShape(9.dp),
                                border = BorderStroke(palette.borderWidth, palette.line),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(9.dp))
                                    .clickable { alistGuideExpanded = !alistGuideExpanded },
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Alist WebDAV 桥接配置指引",
                                            color = palette.ink2,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Icon(
                                            imageVector = if (alistGuideExpanded) BanReadIcons.ChevronUp else BanReadIcons.ChevronDown,
                                            contentDescription = if (alistGuideExpanded) "收起指引" else "展开指引",
                                            tint = palette.ink3,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                    if (alistGuideExpanded) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = "1. 在桌面或 NAS 部署 Alist 并挂载「${activePreset.name}」存储\n2. 在 Alist 后台开启用户 WebDAV 读写权限，创建 /BanRead 同步目录\n3. 在下方填入 https://你的域名/dav/<网盘目录>/BanRead/ 与 Alist 账号密码",
                                            color = palette.ink3,
                                            fontSize = 11.5.sp,
                                            lineHeight = 18.sp,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        OutlinedTextField(
                            value = panel.webDavUrlInput,
                            onValueChange = { v ->
                                onUpdateFields { it.copy(selectedCloudBackend = CloudSyncBackend.WEBDAV, webDavUrlInput = v) }
                            },
                            label = { Text("WebDAV 地址") },
                            placeholder = { Text(activePreset.defaultEndpoint.ifBlank { "https://..." }, fontSize = 12.sp) },
                            isError = panel.cloudConfigFieldErrors.containsKey(CloudConfigFieldKeys.WEBDAV_URL),
                            supportingText = panel.cloudConfigFieldErrors[CloudConfigFieldKeys.WEBDAV_URL]
                                ?.let { msg -> { Text(msg) } },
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
                            isError = panel.cloudConfigFieldErrors.containsKey(CloudConfigFieldKeys.WEBDAV_SECRET),
                            supportingText = panel.cloudConfigFieldErrors[CloudConfigFieldKeys.WEBDAV_SECRET]
                                ?.let { msg -> { Text(msg) } },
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
                                colors = banReadSwitchColors(),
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
                            isError = panel.cloudConfigFieldErrors.containsKey(CloudConfigFieldKeys.S3_ENDPOINT),
                            supportingText = panel.cloudConfigFieldErrors[CloudConfigFieldKeys.S3_ENDPOINT]
                                ?.let { msg -> { Text(msg) } },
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
                                isError = panel.cloudConfigFieldErrors.containsKey(CloudConfigFieldKeys.S3_BUCKET),
                                supportingText = panel.cloudConfigFieldErrors[CloudConfigFieldKeys.S3_BUCKET]
                                    ?.let { msg -> { Text(msg) } },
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
                            isError = panel.cloudConfigFieldErrors.containsKey(CloudConfigFieldKeys.S3_ACCESS_KEY),
                            supportingText = panel.cloudConfigFieldErrors[CloudConfigFieldKeys.S3_ACCESS_KEY]
                                ?.let { msg -> { Text(msg) } },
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
                            isError = panel.cloudConfigFieldErrors.containsKey(CloudConfigFieldKeys.S3_SECRET),
                            supportingText = panel.cloudConfigFieldErrors[CloudConfigFieldKeys.S3_SECRET]
                                ?.let { msg -> { Text(msg) } },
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

            when (val testState = panel.cloudTestState) {
                CloudTestBannerState.Idle -> Unit
                CloudTestBannerState.Testing -> {
                    CloudTestCallout(
                        title = "正在探测连通性与目录权限…",
                        detail = "发起轻量 PROPFIND / ListObjectsV2 校验（0 本书亦可检测）",
                        bgColor = palette.surfaceSubtle,
                        fgColor = palette.ink2,
                        borderColor = palette.line,
                        loading = true,
                    )
                }
                is CloudTestBannerState.Success -> {
                    CloudTestCallout(
                        title = "连通性测试通过",
                        detail = testState.message,
                        bgColor = palette.pineSoft,
                        fgColor = palette.pine,
                        borderColor = palette.pine,
                    )
                }
                is CloudTestBannerState.AuthFailed -> {
                    CloudTestCallout(
                        title = "鉴权失败（请核对账号 / 密码 / 密钥）",
                        detail = testState.message,
                        bgColor = palette.danger.copy(alpha = 0.08f),
                        fgColor = palette.danger,
                        borderColor = palette.danger,
                    )
                }
                is CloudTestBannerState.NetworkFailed -> {
                    CloudTestCallout(
                        title = "网络连接或 TLS 异常",
                        detail = testState.message,
                        bgColor = palette.amberSoft,
                        fgColor = palette.amber,
                        borderColor = palette.amber,
                    )
                }
            }

            if (activeBackend != CloudSyncBackend.NONE) {
                TextButton(
                    onClick = { confirmDisableOpen = true },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("关闭云端同步", color = palette.danger, fontSize = 12.sp)
                }
            }
        }

        Surface(
            color = palette.surface,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        ) {
            Column(
                modifier = Modifier.navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Row(
                    modifier = Modifier
                        .banReadCenteredContent()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CompactActionButton(
                        label = if (panel.cloudTestState is CloudTestBannerState.Testing) "测试中…" else "测试连接",
                        enabled = panel.cloudTestState !is CloudTestBannerState.Testing && !panel.isSyncingAll,
                        onClick = onTestConnection,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionButton(
                        label = if (panel.isSyncingAll) "同步中…" else "保存并立即同步",
                        primary = true,
                        enabled = !panel.isSyncingAll,
                        onClick = onSaveAndSync,
                        modifier = Modifier.weight(1.4f),
                    )
                }
            }
        }
    }

    if (pendingSheetOpen) {
        PendingSyncQueueBottomSheet(
            details = panel.pendingSyncDetails,
            worksById = state.workTitlesById,
            retryingOpIds = panel.retryingOpIds,
            onRetry = onRetryPendingOp,
            onClearAll = {
                onClearPendingQueue()
                pendingSheetOpen = false
            },
            onDismiss = { pendingSheetOpen = false },
        )
    }

    if (confirmDisableOpen) {
        AlertDialog(
            onDismissRequest = { confirmDisableOpen = false },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink2,
            title = { Text("关闭云端同步") },
            text = { Text("关闭后将暂停阅读进度与笔记的跨设备云端分片同步，本地数据与已保存书籍不受影响。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDisableOpen = false
                        onDisableCloud()
                    },
                ) {
                    Text("确认关闭", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisableOpen = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun CloudTestCallout(
    title: String,
    detail: String,
    bgColor: Color,
    fgColor: Color,
    borderColor: Color,
    loading: Boolean = false,
) {
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(BanReadTheme.palette.borderWidth, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = fgColor)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = fgColor, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Text(detail, color = fgColor.copy(alpha = 0.9f), fontSize = 11.5.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PendingSyncQueueBottomSheet(
    details: List<PendingSyncOpDetail>,
    worksById: Map<app.banread.model.WorkId, String>,
    retryingOpIds: Set<String>,
    onRetry: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmClearOpen by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.paper,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("待重试同步队列", color = palette.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("共 ${details.size} 条待处理分片/拉取任务", color = palette.ink3, fontSize = 12.sp)
                }
                if (details.isNotEmpty()) {
                    TextButton(onClick = { confirmClearOpen = true }) {
                        Text("清空队列", color = palette.danger, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (details.isEmpty()) {
                BanReadSurfaceCard(padding = PaddingValues(16.dp)) {
                    Text(
                        text = "当前无待重试的失败任务，全部同步队列已清空。",
                        color = palette.ink3,
                        fontSize = 13.sp,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(details, key = { it.id }) { op ->
                        val bookTitle = worksById[op.workId] ?: op.workId.raw
                        val isRetrying = op.id in retryingOpIds
                        val badgeSpec = when (op.errorCategory) {
                            SyncErrorCategory.AUTH_ERROR -> Triple("401/403 账号或密码失效", palette.danger, palette.danger.copy(alpha = 0.08f))
                            SyncErrorCategory.TIMEOUT -> Triple("请求超时", palette.amber, palette.amberSoft)
                            SyncErrorCategory.NETWORK_ERROR -> Triple("网络不可达", palette.amber, palette.amberSoft)
                            else -> Triple("待重试", palette.ink2, palette.surfaceSubtle)
                        }
                        val opKindLabel = when (op.opKind) {
                            SyncOpKind.RECONCILE_WORK -> "分片对账"
                            SyncOpKind.PULL_STUDY_PACK -> "桌面伴读包拉取"
                        }
                        val timeText = remember(op.lastAttemptAtMs, op.enqueuedAtMs) {
                            val ts = op.lastAttemptAtMs ?: op.enqueuedAtMs
                            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
                        }
                        BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = bookTitle,
                                        color = palette.ink,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "$opKindLabel · 最近尝试 $timeText · 已试 ${op.retryCount} 次",
                                        color = palette.ink3,
                                        fontSize = 11.5.sp,
                                    )
                                }
                                CompactActionButton(
                                    label = if (isRetrying) "重试中…" else "立即重试",
                                    enabled = !isRetrying,
                                    onClick = { onRetry(op.id) },
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            SingleLinePill(
                                text = badgeSpec.first,
                                containerColor = badgeSpec.third,
                                contentColor = badgeSpec.second,
                                borderColor = badgeSpec.second,
                            )
                            op.errorMessage?.takeIf { it.isNotBlank() }?.let { errText ->
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = errText,
                                    color = palette.ink3,
                                    fontSize = 11.5.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClearOpen) {
        AlertDialog(
            onDismissRequest = { confirmClearOpen = false },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink2,
            title = { Text("清空待重试队列") },
            text = { Text("确定丢弃所有尚未成功同步的队列任务吗？下次手动全量同步时仍会重新比对本地书籍状态。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearOpen = false
                        onClearAll()
                    },
                ) {
                    Text("确认清空", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearOpen = false }) {
                    Text("取消")
                }
            },
        )
    }
}
