package app.banread.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadCenteredLazyColumn
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.banReadCenteredContent
import app.banread.app.ui.theme.BanReadTheme
import app.banread.app.ui.theme.contrastOnColor
import app.banread.app.ui.theme.parseHexColorOrFallback
import app.banread.model.DesktopBookSummary
import app.banread.model.WorkId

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
                        containerColor = if (allVisibleSelected) palette.selectedContainer else palette.surface,
                        contentColor = if (allVisibleSelected) palette.selectedContent else if (visibleIds.isEmpty()) palette.ink3 else palette.ink,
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
        color = if (selected) palette.selectedContainer else palette.surface,
        shape = RoundedCornerShape(palette.cornerCard),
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
