package app.banread.app.ui.bookshelf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.banread.app.ui.components.BanReadBottomNav
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadTopBar
import app.banread.app.ui.components.EditBookMetadataDialog
import app.banread.app.ui.components.MainTab
import app.banread.app.ui.components.PerspectivePickerDialog
import app.banread.app.ui.theme.parseHexColorOrFallback
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.resolveClothPreviewInks
import app.banread.app.ui.components.SmallIconPillButton
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.CoverDisplayMode
import app.banread.model.WorkId
import app.banread.model.WorkSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BookshelfScreen(
    viewModel: BookshelfViewModel,
    onOpenBook: (WorkSummary) -> Unit,
    onOpenSettings: () -> Unit,
    onShareBooks: (List<WorkId>) -> Unit = {},
    onOpenDetail: (WorkSummary) -> Unit = onOpenBook,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var menuWork by remember { mutableStateOf<WorkSummary?>(null) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val items = uris.map { uri ->
                uri.toString() to resolveDocumentDisplayName(context, uri)
            }
            viewModel.importLocalUris(items)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearStatusMessage()
    }

    Scaffold(
        containerColor = palette.paper,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            BanReadTopBar(
                title = "伴读",
                showSeal = true,
                actions = {
                    if (!state.batchMode) {
                        SmallIconPillButton(
                            label = if (state.isImporting) "导入中…" else "导入",
                            icon = Icons.Filled.Add,
                            onClick = {
                                if (state.isImporting) return@SmallIconPillButton
                                importLauncher.launch(
                                    arrayOf(
                                        "application/epub+zip",
                                        "application/pdf",
                                        "application/x-mobipocket-ebook",
                                        "application/vnd.amazon.ebook",
                                        "text/plain",
                                        "text/markdown",
                                        "*/*",
                                    ),
                                )
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        SingleLinePill(
                            text = "管理",
                            containerColor = palette.surface,
                            contentColor = palette.ink2,
                            borderColor = palette.line,
                            onClick = { viewModel.enterBatchMode() },
                        )
                    }
                },
            )
        },
        bottomBar = {
            BanReadBottomNav(
                activeTab = MainTab.BOOKSHELF,
                onSelectTab = { tab ->
                    if (tab == MainTab.SETTINGS) onOpenSettings()
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(
                    WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal),
                ),
        ) {
            if (state.batchMode) {
                BatchActionBar(
                    selectedCount = state.selectedWorkIds.size,
                    onSelectAll = { viewModel.toggleSelectAllFiltered() },
                    onPerspective = { viewModel.openBatchPerspectivePicker() },
                    onShare = {
                        val ids = state.selectedWorkIds.toList()
                        viewModel.exitBatchMode()
                        onShareBooks(ids)
                    },
                    onDelete = { viewModel.requestBatchDelete() },
                    onCancel = { viewModel.exitBatchMode() },
                )
            }

            Column(modifier = Modifier.padding(horizontal = 14.dp)) {
                Spacer(Modifier.height(8.dp))
                SearchBarField(
                    query = state.searchQuery,
                    onQueryChange = viewModel::updateSearchQuery,
                )
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        SingleLinePill(
                            text = "全部视角",
                            containerColor = if (state.selectedProfileFilter == null) palette.selectedContainer else palette.surface,
                            contentColor = if (state.selectedProfileFilter == null) palette.selectedContent else palette.ink2,
                            borderColor = if (state.selectedProfileFilter == null) palette.cinnabar else palette.line,
                            selected = state.selectedProfileFilter == null,
                            role = Role.Tab,
                            onClick = { viewModel.selectProfileFilter(null) },
                        )
                    }
                    items(state.profiles) { profile ->
                        SingleLinePill(
                            text = profile.name,
                            containerColor = if (state.selectedProfileFilter == profile.readType) palette.selectedContainer else palette.surface,
                            contentColor = if (state.selectedProfileFilter == profile.readType) palette.selectedContent else palette.ink2,
                            borderColor = if (state.selectedProfileFilter == profile.readType) palette.cinnabar else palette.line,
                            selected = state.selectedProfileFilter == profile.readType,
                            role = Role.Tab,
                            onClick = { viewModel.selectProfileFilter(profile.readType) },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "个人藏书（${state.filteredWorks.size}/${state.allWorks.size}）",
                        modifier = Modifier.weight(1f),
                        color = palette.ink2,
                        fontSize = 12.sp,
                    )
                    if (state.isImporting) {
                        Text("正在导入…", color = palette.cinnabar, fontSize = 12.sp)
                    } else {
                        Box {
                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .clip(RoundedCornerShape(palette.cornerButton))
                                    .border(1.dp, palette.line, RoundedCornerShape(palette.cornerButton))
                                    .combinedClickable(onClick = { sortMenuOpen = true }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = BanReadIcons.Sort,
                                    contentDescription = "排序",
                                    tint = palette.ink2,
                                    modifier = Modifier
                                        .padding(start = 8.dp, end = 2.dp)
                                        .size(14.dp),
                                )
                                Text(
                                    text = state.sortOption.labelZh(),
                                    color = palette.ink2,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(end = 8.dp, top = 8.dp, bottom = 8.dp),
                                )
                            }
                            DropdownMenu(
                                expanded = sortMenuOpen,
                                onDismissRequest = { sortMenuOpen = false },
                                containerColor = palette.surface,
                            ) {
                                BookshelfSortOption.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                option.labelZh(),
                                                color = if (option == state.sortOption) palette.cinnabar else palette.ink,
                                            )
                                        },
                                        onClick = {
                                            viewModel.updateSortOption(option)
                                            sortMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(BookshelfStatusFilter.entries) { filter ->
                        SingleLinePill(
                            text = filter.labelZh(),
                            containerColor = if (state.statusFilter == filter) palette.selectedContainer else palette.surface,
                            contentColor = if (state.statusFilter == filter) palette.selectedContent else palette.ink3,
                            borderColor = if (state.statusFilter == filter) palette.cinnabar else palette.line,
                            selected = state.statusFilter == filter,
                            role = Role.Tab,
                            onClick = { viewModel.updateStatusFilter(filter) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            if (state.filteredWorks.isEmpty()) {
                EmptyBookshelfPlaceholder(
                    hasAnyBooks = state.allWorks.isNotEmpty(),
                    isImporting = state.isImporting,
                    onImportClick = {
                        if (!state.isImporting) importLauncher.launch(arrayOf("*/*"))
                    },
                    onClearFilters = {
                        viewModel.resetFilters()
                    },
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 152.dp),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    gridItems(state.filteredWorks, key = { it.workId.raw }) { work ->
                        BookshelfCoverCard(
                            work = work,
                            profileLabel = viewModel.profileDisplayName(work.readProfileId),
                            progress = state.progressByWork[work.workId],
                            batchMode = state.batchMode,
                            selected = work.workId in state.selectedWorkIds,
                            onClick = {
                                if (state.batchMode) {
                                    viewModel.toggleSelectWork(work.workId)
                                } else {
                                    onOpenBook(work)
                                }
                            },
                            onLongClick = {
                                if (state.batchMode) {
                                    viewModel.toggleSelectWork(work.workId)
                                } else {
                                    menuWork = work
                                }
                            },
                            onOverflow = { menuWork = work },
                        )
                    }
                }
            }
        }
    }

    menuWork?.let { work ->
        BookCardActionSheet(
            work = work,
            profileLabel = viewModel.profileDisplayName(work.readProfileId),
            onDismiss = { menuWork = null },
            onOpenDetail = {
                menuWork = null
                onOpenDetail(work)
            },
            onSwitchPerspective = {
                menuWork = null
                viewModel.openPerspectivePicker(work)
            },
            onEditMetadata = {
                menuWork = null
                viewModel.openEditDialog(work)
            },
            onShare = {
                menuWork = null
                onShareBooks(listOf(work.workId))
            },
            onRemove = {
                menuWork = null
                viewModel.requestDeleteWork(work)
            },
        )
    }

    state.editingWork?.let { work ->
        EditBookMetadataDialog(
            work = work,
            isSaving = state.isSavingMetadata,
            onDismiss = { viewModel.dismissEditDialog() },
            onSave = { title, author, cloth, coverUri, clearCover ->
                viewModel.saveMetadata(title, author, cloth, coverUri, clearCover)
            },
        )
    }

    val perspectiveWork = state.perspectiveTarget?.let { target ->
        state.allWorks.firstOrNull { it.workId == target }
    }
    if (perspectiveWork != null) {
        PerspectivePickerDialog(
            profiles = state.profiles,
            currentProfileId = perspectiveWork.readProfileId,
            currentSubKind = perspectiveWork.literatureSubKind,
            literatureSubKindHints = state.literatureSubKindHints,
            onSelect = { profileId, subKind ->
                viewModel.overrideWorkProfile(perspectiveWork.workId, profileId, subKind)
            },
            onDismiss = { viewModel.dismissPerspectivePicker() },
        )
    }
    if (state.batchPerspectiveOpen) {
        PerspectivePickerDialog(
            profiles = state.profiles,
            currentProfileId = state.profiles.firstOrNull()?.readType
                ?: app.banread.model.ReadProfileId("general"),
            currentSubKind = null,
            literatureSubKindHints = state.literatureSubKindHints,
            onSelect = { profileId, subKind ->
                viewModel.applyBatchPerspective(profileId, subKind)
            },
            onDismiss = { viewModel.dismissPerspectivePicker() },
        )
    }

    val importErrorTitle = state.importErrorTitle
    if (importErrorTitle != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissImportError() },
            containerColor = palette.surface,
            title = { Text(importErrorTitle) },
            text = { Text(state.importErrorDetail.orEmpty()) },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissImportError() }) { Text("知道了") }
            },
        )
    }

    state.pendingDeleteWork?.let { work ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissDeleteDialog() },
            containerColor = palette.surface,
            title = { Text("移出书架") },
            text = { Text("将《${work.title}》移出书架？阅读进度与批注会一并清理。") },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmDeleteWork() }) {
                    Text("移出", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissDeleteDialog() }) { Text("取消") }
            },
        )
    }

    if (state.pendingBatchDelete) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissBatchDelete() },
            containerColor = palette.surface,
            title = { Text("批量移出书架") },
            text = { Text("将已选的 ${state.selectedWorkIds.size} 本书移出书架？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmBatchDelete() }) {
                    Text("移出", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissBatchDelete() }) { Text("取消") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchActionBar(
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onPerspective: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.cinnabarSoft,
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "已选 $selectedCount 本",
                color = palette.cinnabar,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .padding(end = 2.dp),
            )
            BatchActionButton("全选", onSelectAll)
            BatchActionButton("改视角", onPerspective, enabled = selectedCount > 0)
            BatchActionButton("分享", onShare, enabled = selectedCount > 0)
            BatchActionButton("删除", onDelete, danger = true, enabled = selectedCount > 0)
            BatchActionButton("取消", onCancel)
        }
    }
}

@Composable
private fun BatchActionButton(
    label: String,
    onClick: () -> Unit,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    val palette = BanReadTheme.palette
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        modifier = Modifier.sizeIn(minHeight = 44.dp),
    ) {
        Text(
            text = label,
            color = when {
                !enabled -> palette.ink3.copy(alpha = 0.5f)
                danger -> palette.danger
                else -> palette.ink2
            },
            fontSize = 12.sp,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookCardActionSheet(
    work: WorkSummary,
    profileLabel: String,
    onDismiss: () -> Unit,
    onOpenDetail: () -> Unit,
    onSwitchPerspective: () -> Unit,
    onEditMetadata: () -> Unit,
    onShare: () -> Unit,
    onRemove: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(
                text = work.title,
                color = palette.ink,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
            SheetActionRow("读书档案（笔记与伴读）", onOpenDetail)
            SheetActionRow("切换阅读视角（$profileLabel）", onSwitchPerspective)
            SheetActionRow("编辑书名 / 作者 / 封面", onEditMetadata)
            SheetActionRow("分享此书", onShare)
            HorizontalDivider(color = palette.line)
            SheetActionRow("移出书架", onRemove, danger = true)
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SheetActionRow(
    label: String,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    val palette = BanReadTheme.palette
    Text(
        text = label,
        color = if (danger) palette.danger else palette.ink,
        fontSize = 14.sp,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
    )
}

@Composable
private fun SearchBarField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier.defaultMinSize(minHeight = 44.dp),
        color = palette.surface,
        shape = RoundedCornerShape(palette.cornerCard),
        border = BorderStroke(palette.borderWidth, palette.lineStrong),
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 44.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = "搜索",
                tint = palette.ink3,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "搜索书名、作者…",
                        color = palette.ink3,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = palette.ink,
                        fontSize = 13.sp,
                    ),
                    cursorBrush = SolidColor(palette.cinnabar),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bookshelf_search_input"),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "清空搜索",
                        tint = palette.ink3,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun BookshelfCoverCard(
    work: WorkSummary,
    profileLabel: String,
    progress: WorkProgressSnapshot?,
    batchMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onOverflow: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        color = palette.surface,
        shape = RoundedCornerShape(palette.cornerCard),
        border = BorderStroke(
            width = if (selected) 1.5.dp else palette.borderWidth,
            color = if (selected) palette.cinnabar else palette.line,
        ),
        shadowElevation = palette.cardElevation,
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box {
                AdaptiveBookCover(
                    work = work,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f),
                    progressPercent = progress?.percent,
                )
                if (batchMode) {
                    SelectionBadge(
                        selected = selected,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Text(
                text = work.title,
                color = palette.ink,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = work.author.ifBlank { "未知作者" },
                color = palette.ink3,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(4.dp))

            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SingleLinePill(
                    text = profileLabel,
                    containerColor = palette.paperDeep,
                    contentColor = palette.ink3,
                    borderColor = palette.line,
                )
                if (work.isScannedPdf) {
                    SingleLinePill(
                        text = "扫描PDF",
                        containerColor = palette.cinnabarSoft,
                        contentColor = palette.cinnabar,
                        borderColor = palette.cinnabar,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = statusLabel(progress),
                    color = if ((progress?.percent ?: 0) >= 100) palette.pine else palette.ink3,
                    fontSize = 11.sp,
                )
                if (!batchMode) {
                    IconButton(
                        onClick = onOverflow,
                        modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "${work.title} 更多操作",
                            tint = palette.ink3,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionBadge(selected: Boolean, modifier: Modifier = Modifier) {
    val palette = BanReadTheme.palette
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (selected) palette.cinnabar else Color.Black.copy(alpha = 0.45f))
            .border(
                1.dp,
                if (selected) palette.onAccent.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.9f),
                CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = "已选择",
                tint = palette.onAccent,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

private fun statusLabel(progress: WorkProgressSnapshot?): String {
    val percent = progress?.percent ?: 0
    return when {
        percent >= 100 -> "已读 100%"
        percent > 0 -> "在读 $percent%"
        else -> "未读 0%"
    }
}

private fun BookshelfStatusFilter.labelZh(): String = when (this) {
    BookshelfStatusFilter.ALL -> "全部"
    BookshelfStatusFilter.READING -> "在读"
    BookshelfStatusFilter.UNREAD -> "未读"
    BookshelfStatusFilter.FINISHED -> "已读"
}

private fun BookshelfSortOption.labelZh(): String = when (this) {
    BookshelfSortOption.LAST_READ -> "最近阅读"
    BookshelfSortOption.RECENTLY_IMPORTED -> "最近导入"
    BookshelfSortOption.TITLE -> "书名"
    BookshelfSortOption.PROGRESS -> "进度"
}

/**
 * Renders a 2:3 adaptive cover according to [CoverDisplayMode].
 * [progressPercent] draws a thin 4.dp reading-progress bar along the bottom edge.
 */
@Composable
fun AdaptiveBookCover(
    work: WorkSummary,
    modifier: Modifier = Modifier,
    progressPercent: Int? = null,
) {
    val palette = BanReadTheme.palette
    val initialCached = remember(work.coverFilePath, work.coverDisplayMode) {
        if (work.coverDisplayMode != CoverDisplayMode.CLOTH_FALLBACK) {
            BookshelfCoverCache.peek(work.coverFilePath)
        } else {
            null
        }
    }
    var coverBitmap by remember(work.coverFilePath, work.coverDisplayMode) {
        mutableStateOf(initialCached)
    }
    LaunchedEffect(work.coverFilePath, work.coverDisplayMode) {
        coverBitmap = if (work.coverDisplayMode != CoverDisplayMode.CLOTH_FALLBACK && !work.coverFilePath.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                BookshelfCoverCache.getOrDecode(work.coverFilePath!!)
            }
        } else {
            null
        }
    }

    val effectiveMode = if (coverBitmap == null) CoverDisplayMode.CLOTH_FALLBACK else work.coverDisplayMode
    val shape = RoundedCornerShape(palette.shapeSm)

    Box(
        modifier = modifier
            .clip(shape)
            .border(1.dp, palette.lineStrong, shape),
    ) {
        when (effectiveMode) {
            CoverDisplayMode.PORTRAIT_CROP -> {
                Image(
                    bitmap = coverBitmap!!,
                    contentDescription = "${work.title} 封面",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            CoverDisplayMode.WIDE_PAPER_MAT -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(palette.paperDeep)
                        .padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = coverBitmap!!,
                        contentDescription = "${work.title} 宽幅封面",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .border(0.75.dp, palette.lineStrong),
                    )
                }
            }
            CoverDisplayMode.CLOTH_FALLBACK -> {
                val cloth = parseHexColorOrFallback(work.clothColor)
                val (clothPrimary, clothSecondary) = resolveClothPreviewInks(cloth)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(cloth),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(8.dp)
                            .background(Color.Black.copy(alpha = 0.22f)),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Text(
                            text = work.title,
                            color = clothPrimary,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (work.author.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = work.author,
                                color = clothSecondary,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(5.dp),
            color = Color.Black.copy(alpha = 0.65f),
            shape = RoundedCornerShape(4.dp),
        ) {
            Text(
                text = work.format.uppercase(),
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }

        if (progressPercent != null && progressPercent > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(Color.Black.copy(alpha = 0.28f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progressPercent.coerceIn(0, 100) / 100f)
                        .background(palette.cinnabar),
                )
            }
        }
    }
}

@Composable
private fun EmptyBookshelfPlaceholder(
    hasAnyBooks: Boolean,
    isImporting: Boolean,
    onImportClick: () -> Unit,
    onClearFilters: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (hasAnyBooks) "未找到匹配的藏书" else "书架尚空",
                color = palette.ink,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (hasAnyBooks) {
                    "当前筛选条件下没有书籍，可清空筛选重新查看全部藏书。"
                } else {
                    "支持本地导入 EPUB、MOBI、AZW3、PDF、TXT、Markdown 与 .bcbook 伴读包（离线解析，自动提取封面与结构）"
                },
                color = palette.ink3,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            if (hasAnyBooks) {
                Button(
                    onClick = onClearFilters,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.cinnabar,
                        contentColor = palette.onAccent,
                    ),
                ) {
                    Text("清空筛选")
                }
            } else {
                Button(
                    onClick = onImportClick,
                    enabled = !isImporting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.cinnabar,
                        contentColor = palette.onAccent,
                    ),
                ) {
                    Text(if (isImporting) "导入中…" else "+ 导入本地图书")
                }
            }
        }
    }
}

internal class CoverMemoryCache(
    maxBytes: Int = DEFAULT_MAX_CACHE_BYTES,
) {
    private data class Entry(
        val lastModified: Long,
        val bitmap: ImageBitmap,
        val byteCount: Int,
    )

    private val lru = object : LruCache<String, Entry>(maxBytes.coerceAtLeast(1024)) {
        override fun sizeOf(key: String, value: Entry): Int = value.byteCount
    }

    fun peek(filePath: String?): ImageBitmap? {
        if (filePath.isNullOrBlank()) return null
        return lru.get(filePath)?.bitmap
    }

    fun getOrDecode(
        filePath: String,
        decoder: (File) -> Bitmap? = { decodeSampledCover(it.absolutePath) },
    ): ImageBitmap? {
        val file = File(filePath)
        if (!file.isFile) {
            lru.remove(filePath)
            return null
        }
        val modTime = file.lastModified()
        val existing = lru.get(filePath)
        if (existing != null && existing.lastModified == modTime) {
            return existing.bitmap
        }
        val decoded = decoder(file) ?: return null
        val imageBitmap = decoded.asImageBitmap()
        val byteCount = decoded.allocationByteCount.coerceAtLeast(1)
        lru.put(filePath, Entry(lastModified = modTime, bitmap = imageBitmap, byteCount = byteCount))
        return imageBitmap
    }

    fun clear() {
        lru.evictAll()
    }

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES = 24 * 1024 * 1024
    }
}

internal object BookshelfCoverCache {
    private val delegate = CoverMemoryCache()

    fun peek(filePath: String?): ImageBitmap? = delegate.peek(filePath)

    fun getOrDecode(filePath: String): ImageBitmap? = delegate.getOrDecode(filePath)

    fun clear() = delegate.clear()
}

private fun decodeSampledCover(filePath: String, maxDimPx: Int = 512): Bitmap? {
    val file = File(filePath)
    if (!file.isFile) return null
    return runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        var sample = 1
        val maxSide = maxOf(opts.outWidth, opts.outHeight)
        while (maxSide / sample > maxDimPx) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
    }.getOrNull()
}

private fun resolveDocumentDisplayName(context: android.content.Context, uri: Uri): String? {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
    }
    return uri.lastPathSegment
}
