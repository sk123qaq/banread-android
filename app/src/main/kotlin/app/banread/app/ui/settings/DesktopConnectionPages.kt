package app.banread.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import app.banread.app.ui.theme.contrastOnColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadCenteredLazyColumn
import app.banread.app.ui.components.banReadCenteredContent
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
import app.banread.app.ui.theme.parseHexColorOrFallback
import app.banread.model.DesktopBookSummary
import app.banread.model.WorkId

@Composable
internal fun DesktopConnectionHomePage(
    state: SettingsUiState,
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
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "在桌面端生成配对二维码",
                                color = palette.ink,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "与手机处于同一局域网下运行以下命令后扫码或粘贴链接",
                                color = palette.ink3,
                                fontSize = 11.5.sp,
                            )
                        }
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

            item(key = "desktop_mode_comparison") {
                BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                    Text(
                        text = "独立阅读 vs 桌面协同说明",
                        color = palette.ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "不连接桌面端亦可完整使用本地导入 EPUB/PDF/TXT、离线 L3 缓存、BYOK AI 伴读问答与云端分片同步。",
                        color = palette.ink2,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "配对桌面网关后额外解锁：",
                        color = palette.cinnabar,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "• 一键浏览桌面全库并无线拉取 .bcbook 与预计算伴读图谱\n• 拉取桌面端预生成的伴读档案、导图与书摘缓存，离线零消耗查阅\n• 增量推送待读列表并无损更新本地伴读缓存",
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                        lineHeight = 18.sp,
                    )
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
                        fontSize = 10.5.sp,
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

@Composable
internal fun DesktopCatalogPage(
    panel: DesktopSyncPanelState,
    localWorkIds: Set<WorkId>,
    searchOpen: Boolean,
    contentPadding: PaddingValues,
    onQueryChange: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onSelectFilterTab: (DesktopCatalogFilterTab) -> Unit,
    onToggleSelectBook: (WorkId) -> Unit,
    onSelectAllVisible: (List<WorkId>) -> Unit,
    onDeselectAllVisible: (List<WorkId>) -> Unit,
    onPullSingleBook: (WorkId) -> Unit,
    onUpdateCompanionCache: (WorkId) -> Unit,
    onPullSelectedBooks: (List<WorkId>) -> Unit,
) {
    val palette = BanReadTheme.palette
    val allBooks = panel.catalogBooks
    val query = panel.catalogQuery.trim().lowercase()

    val searchedBooks = remember(allBooks, query) {
        if (query.isEmpty()) {
            allBooks
        } else {
            allBooks.filter {
                it.title.lowercase().contains(query) ||
                    it.author.lowercase().contains(query) ||
                    it.uid.raw.lowercase().contains(query)
            }
        }
    }

    val cacheCount = searchedBooks.count { it.hasCompanionCache }
    val unpulledCount = searchedBooks.count { it.uid !in localWorkIds }

    val visibleBooks = remember(searchedBooks, panel.catalogFilterTab, localWorkIds) {
        when (panel.catalogFilterTab) {
            DesktopCatalogFilterTab.ALL -> searchedBooks
            DesktopCatalogFilterTab.WITH_CACHE -> searchedBooks.filter { it.hasCompanionCache }
            DesktopCatalogFilterTab.UNPULLED -> searchedBooks.filter { it.uid !in localWorkIds }
        }
    }

    val visibleIds = remember(visibleBooks) { visibleBooks.map { it.uid } }
    val visibleSelectedCount = visibleIds.count { it in panel.selectedCatalogWorkIds }
    val allVisibleSelected = visibleIds.isNotEmpty() && visibleSelectedCount == visibleIds.size
    val totalSelectedIds = remember(allBooks, panel.selectedCatalogWorkIds) {
        allBooks.map { it.uid }.filter { it in panel.selectedCatalogWorkIds }
    }
    val selectedWithCacheCount = allBooks.count { it.uid in panel.selectedCatalogWorkIds && it.hasCompanionCache }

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
                .banReadCenteredContent()
                .background(palette.paper)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (searchOpen) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = panel.catalogQuery,
                        onValueChange = onQueryChange,
                        placeholder = { Text("搜索书名 / 作者", fontSize = 12.sp) },
                        leadingIcon = {
                            Icon(Icons.Filled.Search, contentDescription = null, tint = palette.ink3, modifier = Modifier.size(16.dp))
                        },
                        trailingIcon = if (panel.catalogQuery.isNotEmpty()) {
                            {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "清除",
                                    tint = palette.ink3,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onQueryChange("") },
                                )
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionButton(label = "搜索", primary = true, onClick = onSearchSubmit)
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
                    val tabs = listOf(
                        Triple(DesktopCatalogFilterTab.ALL, "全部 ${searchedBooks.size}", panel.catalogFilterTab == DesktopCatalogFilterTab.ALL),
                        Triple(DesktopCatalogFilterTab.WITH_CACHE, "伴读 $cacheCount", panel.catalogFilterTab == DesktopCatalogFilterTab.WITH_CACHE),
                        Triple(DesktopCatalogFilterTab.UNPULLED, "未拉取 $unpulledCount", panel.catalogFilterTab == DesktopCatalogFilterTab.UNPULLED),
                    )
                    tabs.forEach { (tab, label, active) ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) palette.surface else Color.Transparent)
                                .clickable { onSelectFilterTab(tab) }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (active) palette.cinnabar else palette.ink2,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SingleLinePill(
                        text = "全选",
                        leadingIcon = Icons.Filled.Check,
                        containerColor = if (allVisibleSelected) palette.cinnabarSoft else palette.surface,
                        contentColor = if (allVisibleSelected) palette.cinnabar else if (visibleIds.isEmpty()) palette.ink3 else palette.ink,
                        borderColor = if (allVisibleSelected) palette.cinnabar else palette.lineStrong,
                        onClick = if (visibleIds.isNotEmpty() && !allVisibleSelected) {
                            { onSelectAllVisible(visibleIds) }
                        } else {
                            null
                        },
                    )
                    SingleLinePill(
                        text = "取消全选",
                        containerColor = palette.surface,
                        contentColor = if (visibleSelectedCount > 0) palette.ink else palette.ink3,
                        borderColor = if (visibleSelectedCount > 0) palette.lineStrong else palette.line,
                        onClick = if (visibleSelectedCount > 0) {
                            { onDeselectAllVisible(visibleIds) }
                        } else {
                            null
                        },
                    )
                }
                Text(
                    text = "当前已选 $visibleSelectedCount/${visibleIds.size}",
                    color = if (visibleSelectedCount > 0) palette.cinnabar else palette.ink3,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        HorizontalDivider(thickness = palette.borderWidth, color = palette.line)

        if (panel.isLoadingCatalog) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.cinnabar)
                    Text("加载桌面书目…", color = palette.ink3, fontSize = 12.5.sp)
                }
            }
        } else if (visibleBooks.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (panel.catalogFilterTab == DesktopCatalogFilterTab.UNPULLED) "全部书目均已入库" else "暂无匹配书目",
                    color = palette.ink3,
                    fontSize = 13.sp,
                )
            }
        } else {
            BanReadCenteredLazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(
                    items = visibleBooks,
                    key = { _, book -> book.uid.raw },
                ) { _, book ->
                    CatalogBookRow(
                        book = book,
                        selected = book.uid in panel.selectedCatalogWorkIds,
                        alreadyInLibrary = book.uid in localWorkIds,
                        isPulling = panel.isPullingBundles,
                        isUpdatingCache = book.uid in panel.updatingCacheWorkIds,
                        onToggleSelect = { onToggleSelectBook(book.uid) },
                        onPullSingle = { onPullSingleBook(book.uid) },
                        onUpdateCache = { onUpdateCompanionCache(book.uid) },
                    )
                }
            }
        }

        Surface(
            color = palette.surface,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.navigationBarsPadding().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Row(
                    modifier = Modifier
                        .banReadCenteredContent()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (totalSelectedIds.isNotEmpty()) "已选 ${totalSelectedIds.size} 本" else "未选择书籍",
                            color = palette.ink,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Text(
                            text = if (totalSelectedIds.isNotEmpty()) {
                                "含 $selectedWithCacheCount 本预置伴读缓存"
                            } else {
                                "点击书目或「全选」批量拉取"
                            },
                            color = palette.ink3,
                            fontSize = 11.sp,
                        )
                    }
                    CompactActionButton(
                        label = if (panel.isPullingBundles) "拉取中…" else "拉取 (${totalSelectedIds.size})",
                        primary = true,
                        enabled = totalSelectedIds.isNotEmpty() && !panel.isPullingBundles,
                        onClick = { onPullSelectedBooks(totalSelectedIds) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogBookRow(
    book: DesktopBookSummary,
    selected: Boolean,
    alreadyInLibrary: Boolean,
    isPulling: Boolean,
    isUpdatingCache: Boolean,
    onToggleSelect: () -> Unit,
    onPullSingle: () -> Unit,
    onUpdateCache: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        color = if (selected) palette.cinnabarSoft else palette.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(palette.borderWidth, if (selected) palette.cinnabar else palette.line),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleSelect)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) palette.cinnabar else palette.surface)
                    .border(
                        1.5.dp,
                        if (selected) palette.cinnabar else palette.lineStrong,
                        RoundedCornerShape(6.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = palette.onAccent, modifier = Modifier.size(13.dp))
                }
            }

            Box(
                modifier = Modifier
                    .size(width = 28.dp, height = 38.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(parseHexColorOrFallback(book.clothColor)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = book.title.take(1).ifBlank { "书" },
                    color = contrastOnColor(parseHexColorOrFallback(book.clothColor)),
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = book.title,
                        color = palette.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (book.hasCompanionCache) {
                        Icon(BanReadIcons.Sparkles, contentDescription = "含伴读", tint = palette.pine, modifier = Modifier.size(12.dp))
                    }
                }
                Text(
                    text = "${book.author.ifBlank { "未知作者" }} · ${book.logicalChapterCount} 章",
                    color = palette.ink3,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (alreadyInLibrary) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SingleLinePill(
                        text = if (isUpdatingCache) "更新中…" else "更新伴读缓存",
                        containerColor = palette.surfaceSubtle,
                        contentColor = if (isUpdatingCache || isPulling) palette.ink3 else palette.cinnabar,
                        borderColor = palette.lineStrong,
                        onClick = if (!isUpdatingCache && !isPulling) onUpdateCache else null,
                    )
                    SingleLinePill(
                        text = "已入库",
                        containerColor = palette.pineSoft,
                        contentColor = palette.pine,
                        borderColor = palette.pine,
                    )
                }
            } else {
                Surface(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !isPulling, onClick = onPullSingle),
                    color = palette.cinnabarSoft,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(BanReadIcons.Download, contentDescription = null, tint = palette.cinnabar, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopPullOutboxPage(
    panel: DesktopSyncPanelState,
    localWorkIds: Set<WorkId>,
    contentPadding: PaddingValues,
    onRefreshOutbox: () -> Unit,
    onPullOutboxAll: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val catalogById = remember(panel.catalogBooks) { panel.catalogBooks.associateBy { it.uid } }
    val newBooks = panel.outboxTickets.filter { it.uid !in localWorkIds }
    val cacheUpdates = panel.outboxTickets.filter { it.uid in localWorkIds }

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
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SingleLinePill(
                    text = "整书+伴读 · ${newBooks.size}",
                    containerColor = palette.cinnabarSoft,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                )
                SingleLinePill(
                    text = "仅伴读更新 · ${cacheUpdates.size}",
                    containerColor = palette.pineSoft,
                    contentColor = palette.pine,
                    borderColor = palette.pine,
                )
            }

            panel.pullingStatusText?.let { status ->
                BanReadSurfaceCard(highlighted = panel.isPullingBundles) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (panel.isPullingBundles) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = palette.cinnabar)
                        }
                        Text(status, color = palette.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (panel.outboxTickets.isEmpty()) {
                BanReadSurfaceCard(padding = PaddingValues(20.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("待接收队列为空", color = palette.ink2, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        CompactActionButton(label = "刷新队列", onClick = onRefreshOutbox)
                    }
                }
            } else {
                if (newBooks.isNotEmpty()) {
                    BanReadSurfaceCard {
                        Text("整书与伴读资料", color = palette.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        newBooks.forEachIndexed { i, ticket ->
                            if (i > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    thickness = palette.borderWidth,
                                    color = palette.line,
                                )
                            }
                            val meta = catalogById[ticket.uid]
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
                                            .size(width = 24.dp, height = 32.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(parseHexColorOrFallback(meta?.clothColor)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = (meta?.title ?: ticket.uid.raw).take(1),
                                            color = contrastOnColor(parseHexColorOrFallback(meta?.clothColor)),
                                            fontFamily = FontFamily.Serif,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    Text(
                                        text = meta?.title ?: ticket.uid.raw,
                                        color = palette.ink,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (ticket.includeCache) {
                                    Text("含伴读", color = palette.pine, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                if (cacheUpdates.isNotEmpty()) {
                    BanReadSurfaceCard {
                        Text("仅合并伴读缓存", color = palette.pine, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        cacheUpdates.forEachIndexed { i, ticket ->
                            if (i > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    thickness = palette.borderWidth,
                                    color = palette.line,
                                )
                            }
                            val meta = catalogById[ticket.uid]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = meta?.title ?: ticket.uid.raw,
                                    color = palette.ink,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("增量合并", color = palette.pine, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        Surface(color = palette.surface, shadowElevation = 0.dp) {
            Column(
                modifier = Modifier.navigationBarsPadding().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Box(modifier = Modifier.banReadCenteredContent().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    CompactActionButton(
                        label = if (panel.isPullingBundles) "入架中…" else "一键入架 (${panel.outboxTickets.size})",
                        primary = true,
                        enabled = panel.outboxTickets.isNotEmpty() && !panel.isPullingBundles,
                        onClick = onPullOutboxAll,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DesktopHealthAndPairPage(
    state: SettingsUiState,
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
