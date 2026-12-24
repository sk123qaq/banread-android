package app.banread.app.ui.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadTopBar
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.EditBookMetadataDialog
import app.banread.app.ui.components.PerspectivePickerDialog
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.formatProfileBadge
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.AnnotationTokens
import app.banread.model.CompanionArchiveItem
import app.banread.model.CompanionQaThreadSummary
import app.banread.model.CompanionQaTurn
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingSurfaceMode
import app.banread.model.WorkId

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookDetailScreen(
    viewModel: BookDetailViewModel,
    onBack: () -> Unit,
    onNavigateToReader: (ReadingSurfaceMode) -> Unit,
    onShareBook: (WorkId) -> Unit = {},
    onOpenCompanionArchiveItem: (PendingArchiveJump) -> Unit = {},
    showContinueReadingButton: Boolean = true,
    onBookDeleted: () -> Unit = onBack,
) {
    val state by viewModel.uiState.collectAsState()
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var shareMenuExpanded by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmClearCache by remember { mutableStateOf(false) }

    LaunchedEffect(state.pendingNavigationMode) {
        val mode = state.pendingNavigationMode ?: return@LaunchedEffect
        viewModel.consumePendingNavigation()
        onNavigateToReader(mode)
    }

    LaunchedEffect(state.pendingCompanionOpen) {
        val target = state.pendingCompanionOpen ?: return@LaunchedEffect
        viewModel.consumePendingCompanionOpen()
        onOpenCompanionArchiveItem(target)
    }

    LaunchedEffect(state.bookDeleted) {
        if (state.bookDeleted) {
            viewModel.consumeBookDeleted()
            onBookDeleted()
        }
    }

    LaunchedEffect(state.snackbarMessage) {
        val message = state.snackbarMessage ?: return@LaunchedEffect
        viewModel.consumeSnackbar()
        snackbarHostState.showSnackbar(message)
    }

    LaunchedEffect(state.exportedMarkdown) {
        val markdown = state.exportedMarkdown ?: return@LaunchedEffect
        viewModel.consumeExportedMarkdown()
        shareOrCopyMarkdown(context, state.summary?.title ?: "读书档案", markdown)
    }

    val outline = state.outline
    val summary = state.summary
    val activeProfile = state.activeProfile
    val badgeText = if (activeProfile != null) {
        formatProfileBadge(
            profileName = activeProfile.name,
            profileId = activeProfile.readType,
            literatureSubKind = outline?.literatureSubKind ?: summary?.literatureSubKind,
        )
    } else {
        "阅读视角"
    }

    val allEntriesCount = state.allArchiveEntries.size
    val filteredEntries = state.filteredArchiveEntries
    val groupedEntries = state.groupedArchiveEntries
    val hasActiveFilter = state.archiveFilter != ArchiveFilter.ALL ||
        state.highlightColorFilter != null ||
        state.searchQuery.isNotBlank()
    val showColorFilters = (
        state.archiveFilter == ArchiveFilter.ALL ||
            state.archiveFilter == ArchiveFilter.HIGHLIGHT ||
            state.archiveFilter == ArchiveFilter.WITH_NOTE
        ) && state.notes.any { !AnnotationTokens.isBookmark(it.colorToken) }
    val canOpenCompanion = summary?.supportedModes?.contains(ReadingSurfaceMode.REFLOWABLE) == true

    Scaffold(
        containerColor = palette.paper,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            BanReadTopBar(
                title = "读书档案",
                onBack = onBack,
                actions = {
                    Box {
                        IconButton(
                            onClick = { shareMenuExpanded = true },
                            enabled = summary != null && !state.isExportingArchive,
                            modifier = Modifier.size(44.dp),
                        ) {
                            if (state.isExportingArchive) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.cinnabar,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Share,
                                    contentDescription = "导出与分享",
                                    tint = palette.ink2,
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = shareMenuExpanded,
                            onDismissRequest = { shareMenuExpanded = false },
                            containerColor = palette.surface,
                        ) {
                            DropdownMenuItem(
                                text = { Text("导出当前视图 Markdown（${filteredEntries.size} 条）") },
                                enabled = filteredEntries.isNotEmpty(),
                                onClick = {
                                    shareMenuExpanded = false
                                    viewModel.exportArchive(filteredOnly = true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("导出全书档案 Markdown（$allEntriesCount 条）") },
                                enabled = allEntriesCount > 0,
                                onClick = {
                                    shareMenuExpanded = false
                                    viewModel.exportArchive(filteredOnly = false)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("仅导出批注与书签 Markdown（${state.notes.size} 条）") },
                                enabled = state.notes.isNotEmpty(),
                                onClick = {
                                    shareMenuExpanded = false
                                    viewModel.exportAnnotations()
                                },
                            )
                            HorizontalDivider(color = palette.line)
                            DropdownMenuItem(
                                text = { Text("分享此书文件") },
                                enabled = summary != null,
                                onClick = {
                                    shareMenuExpanded = false
                                    summary?.workId?.let(onShareBook)
                                },
                            )
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = "更多操作",
                                tint = palette.ink2,
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = palette.surface,
                        ) {
                            DropdownMenuItem(
                                text = { Text("编辑书名 / 作者 / 封面") },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.openEditMetadata()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("切换阅读视角（$badgeText）") },
                                enabled = activeProfile != null,
                                onClick = {
                                    menuExpanded = false
                                    viewModel.openPerspectivePicker()
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    val suffix = if (state.unpinnedCompanionCount > 0) {
                                        "（${state.unpinnedCompanionCount} 条可清）"
                                    } else {
                                        ""
                                    }
                                    Text("清理未置顶伴读缓存$suffix")
                                },
                                onClick = {
                                    menuExpanded = false
                                    confirmClearCache = true
                                },
                            )
                            HorizontalDivider(color = palette.line)
                            DropdownMenuItem(
                                text = { Text("移出书架", color = palette.danger) },
                                onClick = {
                                    menuExpanded = false
                                    confirmDelete = true
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        when {
            state.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = palette.cinnabar)
                }
            }

            outline == null -> {
                ErrorStateCard(
                    message = state.errorMessage ?: "无法加载读书档案",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    onRetry = viewModel::refresh,
                )
            }

            else -> {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .windowInsetsPadding(
                            WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal),
                        ),
                ) {
                    val extraSide = ((this.maxWidth - 640.dp) / 2).coerceAtLeast(0.dp)
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 12.dp + extraSide,
                            end = 12.dp + extraSide,
                            top = 12.dp,
                            bottom = 28.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item(key = "header_summary") {
                            CompactBookArchiveHeader(
                                state = state,
                                badgeText = badgeText,
                                showContinueButton = showContinueReadingButton,
                                onOpenPerspective = viewModel::openPerspectivePicker,
                                onContinue = viewModel::onContinueReadingClicked,
                            )
                        }

                        item(key = "archive_toolbar") {
                            ArchiveToolbarSection(
                                state = state,
                                allCount = allEntriesCount,
                                filteredCount = filteredEntries.size,
                                showColorFilters = showColorFilters,
                                hasActiveFilter = hasActiveFilter,
                                showCollapseAll = state.sortOrder == ArchiveSortOrder.BY_CHAPTER && groupedEntries.size > 1,
                                onQueryChange = viewModel::updateSearchQuery,
                                onSelectFilter = viewModel::setArchiveFilter,
                                onToggleColor = viewModel::toggleHighlightColorFilter,
                                onResetFilters = viewModel::resetArchiveFilters,
                                onToggleSort = {
                                    val next = if (state.sortOrder == ArchiveSortOrder.BY_CHAPTER) {
                                        ArchiveSortOrder.BY_TIME
                                    } else {
                                        ArchiveSortOrder.BY_CHAPTER
                                    }
                                    viewModel.setSortOrder(next)
                                },
                                onToggleCollapseAll = viewModel::toggleCollapseAllGroups,
                            )
                        }

                        when {
                            allEntriesCount == 0 -> {
                                item(key = "archive_all_empty") {
                                    EmptyArchiveCard(
                                        title = "还没有读书档案",
                                        detail = if (state.isPdfOnly) {
                                            "在 PDF 阅读器中添加书签或保存框选图问笔记后，会汇总到这里。"
                                        } else {
                                            "阅读时的高亮、笔记、书签，以及 AI 伴读、桌面旁批和历史追问都会汇总到这里。"
                                        },
                                    )
                                }
                            }

                            filteredEntries.isEmpty() -> {
                                item(key = "archive_filter_empty") {
                                    EmptyArchiveCard(
                                        title = "未找到匹配的档案内容",
                                        detail = "当前搜索词或筛选条件下没有记录。",
                                        actionLabel = "重置筛选",
                                        onAction = viewModel::resetArchiveFilters,
                                    )
                                }
                            }

                            else -> {
                                groupedEntries.forEach { group ->
                                    val isByChapter = state.sortOrder == ArchiveSortOrder.BY_CHAPTER
                                    val collapsed = isByChapter && group.groupKey in state.collapsedGroupKeys
                                    if (isByChapter) {
                                        item(key = "grp_${group.groupKey}") {
                                            ArchiveGroupHeader(
                                                group = group,
                                                collapsed = collapsed,
                                                onToggle = { viewModel.toggleGroupCollapsed(group.groupKey) },
                                            )
                                        }
                                    }
                                    if (!collapsed) {
                                        items(group.items, key = { it.key }) { item ->
                                            val locationTag = if (state.sortOrder == ArchiveSortOrder.BY_TIME) {
                                                resolveArchiveGroupTitle(outline, item.ordinal, item.pdfPageIndex)
                                            } else {
                                                null
                                            }
                                            when (item) {
                                                is BookArchiveEntry.Annotation -> {
                                                    ArchiveAnnotationCard(
                                                        entry = item.entry,
                                                        locationTag = locationTag,
                                                        onJump = { viewModel.jumpToAnnotation(item.entry) },
                                                        onCycleColor = { viewModel.cycleHighlightColor(item.entry) },
                                                        onEditNote = { viewModel.openNoteEditor(item.entry) },
                                                        onDelete = { viewModel.deleteAnnotation(item.entry) },
                                                    )
                                                }

                                                is BookArchiveEntry.CompanionItem -> {
                                                    ArchiveCompanionCard(
                                                        item = item.item,
                                                        locationTag = locationTag,
                                                        canJump = canOpenCompanion && item.item.ordinal != null,
                                                        busy = state.isCompanionBusy,
                                                        onJump = { viewModel.jumpToArchiveItem(item.item) },
                                                        onTogglePin = { viewModel.toggleArchivePin(item.item) },
                                                        onDelete = { viewModel.deleteArchiveItem(item.item) },
                                                    )
                                                }

                                                is BookArchiveEntry.QaThread -> {
                                                    val expanded = state.expandedQaThreadId == item.thread.threadId
                                                    ArchiveQaThreadCard(
                                                        thread = item.thread,
                                                        locationTag = locationTag,
                                                        expanded = expanded,
                                                        loading = state.loadingQaThreadId == item.thread.threadId,
                                                        turns = state.qaTurnsByThread[item.thread.threadId].orEmpty(),
                                                        canJump = canOpenCompanion && item.thread.ordinal != null,
                                                        busy = state.isCompanionBusy,
                                                        onToggleExpand = { viewModel.toggleExpandQaThread(item.thread.threadId) },
                                                        onJump = { viewModel.jumpToQaThread(item.thread) },
                                                        onDelete = { viewModel.deleteQaThread(item.thread.threadId) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (state.showPerspectivePicker && activeProfile != null) {
        PerspectivePickerDialog(
            profiles = state.allProfiles,
            currentProfileId = activeProfile.readType,
            currentSubKind = outline?.literatureSubKind ?: summary?.literatureSubKind,
            literatureSubKindHints = state.literatureSubKindHints,
            onSelect = viewModel::selectPerspective,
            onDismiss = viewModel::closePerspectivePicker,
        )
    }

    if (state.showEditMetadata && summary != null) {
        EditBookMetadataDialog(
            work = summary,
            isSaving = state.isSavingMetadata,
            onDismiss = viewModel::dismissEditMetadata,
            onSave = viewModel::saveMetadata,
        )
    }

    val editingNote = state.editingNote
    if (editingNote != null) {
        NoteEditorDialog(
            initialComment = editingNote.comment,
            onDismiss = viewModel::dismissNoteEditor,
            onSave = viewModel::saveNote,
        )
    }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            containerColor = palette.surface,
            title = { Text("清理未置顶伴读缓存？") },
            text = { Text("将释放本书未置顶的伴读缓存产物，已置顶的笔记与图谱以及历史追问都会保留。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearCache = false
                    viewModel.clearUnpinnedCompanionCache()
                }) {
                    Text("清理", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) {
                    Text("取消", color = palette.ink2)
                }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = palette.surface,
            title = { Text("移出书架") },
            text = { Text("将《${outline?.title ?: summary?.title ?: "这本书"}》及其阅读进度、批注移出本机？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteBook()
                }) {
                    Text("移出", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactBookArchiveHeader(
    state: BookDetailUiState,
    badgeText: String,
    showContinueButton: Boolean,
    onOpenPerspective: () -> Unit,
    onContinue: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val summary = state.summary
    val outline = state.outline ?: return
    val progress = state.progressPercent.coerceIn(0, 100)
    val isPdf = state.isPdfOnly
    val metaLine = buildString {
        val author = summary?.author?.ifBlank { "未知作者" }.orEmpty()
        if (author.isNotBlank()) append(author).append(" · ")
        append("已读 ").append(progress).append('%')
        when {
            isPdf && state.totalPdfPages > 0 -> {
                val page = (state.currentPageIndex ?: 0) + 1
                append(" · 第 ").append(page).append(" / ").append(state.totalPdfPages).append(" 页")
            }
            isPdf -> append(" · PDF 文档")
            progress >= 100 -> append(" · 共 ").append(state.totalBodyChapters).append(" 章")
            else -> append(" · 剩约 ").append(state.remainingMinutes).append(" / ").append(state.totalMinutes).append(" 分钟")
        }
    }
    val ctaLabel = when {
        progress <= 0 -> "开始阅读 →"
        isPdf -> "继续阅读 · 第 ${(state.currentPageIndex ?: 0) + 1} 页 →"
        state.currentOrdinal != null -> "继续阅读 · 第 ${state.currentOrdinal.value} 章 →"
        else -> "继续阅读 →"
    }

    BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "《${outline.title}》",
                    color = palette.ink,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (summary != null) {
                    SingleLinePill(
                        text = summary.format.uppercase() + if (summary.isScannedPdf) " · 扫描" else "",
                        containerColor = palette.surfaceSubtle,
                        contentColor = palette.ink2,
                        borderColor = palette.lineStrong,
                    )
                }
            }
            Text(
                text = metaLine,
                color = palette.ink3,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = palette.cinnabar,
                trackColor = palette.surfaceSubtle,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SingleLinePill(
                    text = "视角 · $badgeText ▾",
                    containerColor = palette.cinnabarSoft,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                    onClick = onOpenPerspective,
                )
                if (showContinueButton) {
                    CompactActionButton(
                        label = ctaLabel,
                        primary = true,
                        onClick = onContinue,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArchiveToolbarSection(
    state: BookDetailUiState,
    allCount: Int,
    filteredCount: Int,
    showColorFilters: Boolean,
    hasActiveFilter: Boolean,
    showCollapseAll: Boolean,
    onQueryChange: (String) -> Unit,
    onSelectFilter: (ArchiveFilter) -> Unit,
    onToggleColor: (String) -> Unit,
    onResetFilters: () -> Unit,
    onToggleSort: () -> Unit,
    onToggleCollapseAll: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ArchiveSearchField(
            query = state.searchQuery,
            onQueryChange = onQueryChange,
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ArchiveFilter.entries, key = { it.name }) { filter ->
                val selected = filter == state.archiveFilter
                val label = if (filter == ArchiveFilter.ALL && allCount > 0) {
                    "${filter.label} ($allCount)"
                } else {
                    filter.label
                }
                SingleLinePill(
                    text = label,
                    containerColor = if (selected) palette.selectedContainer else palette.surface,
                    contentColor = if (selected) palette.selectedContent else palette.ink2,
                    borderColor = if (selected) palette.cinnabar else palette.line,
                    selected = selected,
                    role = Role.Tab,
                    onClick = { onSelectFilter(filter) },
                )
            }
        }

        AnimatedVisibility(
            visible = showColorFilters,
            enter = expandVertically(animationSpec = palette.tweenSpec()),
            exit = shrinkVertically(animationSpec = palette.tweenSpec()),
        ) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(archiveHighlightColorKeys, key = { it }) { colorKey ->
                    val selected = state.highlightColorFilter == colorKey
                    val dotColor = archiveAnnotationColor(colorKey, palette.isEink)
                    Surface(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onToggleColor(colorKey) },
                        color = if (selected) palette.selectedContainer else palette.surface,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(
                            if (selected) 1.5.dp else palette.borderWidth,
                            if (selected) palette.cinnabar else palette.line,
                        ),
                        shadowElevation = 0.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .background(dotColor, CircleShape)
                                    .border(0.75.dp, palette.ink3.copy(alpha = 0.4f), CircleShape),
                            )
                            Text(
                                text = archiveColorLabel(colorKey),
                                color = if (selected) palette.selectedContent else palette.ink2,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (hasActiveFilter) "筛选结果 $filteredCount / $allCount" else "共 $allCount 条",
                    color = palette.ink3,
                    fontSize = 12.sp,
                )
                if (hasActiveFilter) {
                    Text(
                        text = "重置",
                        color = palette.cinnabar,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable(onClick = onResetFilters)
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showCollapseAll) {
                    SingleLinePill(
                        text = if (state.allGroupsCollapsed) "全部展开" else "全部折叠",
                        containerColor = palette.surface,
                        contentColor = palette.ink2,
                        borderColor = palette.line,
                        onClick = onToggleCollapseAll,
                    )
                }
                val sortLabel = if (state.sortOrder == ArchiveSortOrder.BY_CHAPTER) {
                    if (state.isPdfOnly) "按页码" else "按章节"
                } else {
                    "按时间"
                }
                SingleLinePill(
                    text = sortLabel,
                    leadingIcon = BanReadIcons.Sort,
                    containerColor = palette.surface,
                    contentColor = palette.ink2,
                    borderColor = palette.lineStrong,
                    onClick = onToggleSort,
                )
            }
        }
    }
}

@Composable
private fun ArchiveSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp),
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
                        text = "搜索摘录、笔记、伴读、追问…",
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
                    textStyle = TextStyle(color = palette.ink, fontSize = 13.sp),
                    cursorBrush = SolidColor(palette.cinnabar),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("archive_search_input"),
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

@Composable
private fun ArchiveGroupHeader(
    group: BookArchiveGroup,
    collapsed: Boolean,
    onToggle: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(palette.cornerButton))
            .clickable(onClick = onToggle),
        color = palette.surfaceSubtle,
        shape = RoundedCornerShape(palette.cornerButton),
        border = BorderStroke(palette.borderWidth, palette.line),
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 44.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (collapsed) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                contentDescription = if (collapsed) "展开分组" else "折叠分组",
                tint = palette.ink2,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = group.title,
                color = palette.ink,
                fontFamily = FontFamily.Serif,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (group.badgeSummary.isNotBlank()) {
                Text(
                    text = group.badgeSummary,
                    color = palette.ink3,
                    fontSize = 11.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun AccentArchiveCard(
    accentColor: Color,
    content: @Composable () -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.surface,
        shape = RoundedCornerShape(palette.cornerCard),
        border = BorderStroke(palette.borderWidth, palette.line),
        shadowElevation = palette.cardElevation,
    ) {
        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .fillMaxHeight()
                    .background(accentColor),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                content()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchiveAnnotationCard(
    entry: NoteLogEntry,
    locationTag: String?,
    onJump: () -> Unit,
    onCycleColor: () -> Unit,
    onEditNote: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val isBookmark = AnnotationTokens.isBookmark(entry.colorToken)
    val colorKey = AnnotationTokens.parseColorKey(entry.colorToken)
    val snippet = archiveAnchorSnippet(entry)
    val accent = if (isBookmark) palette.cinnabar else archiveAnnotationColor(colorKey, palette.isEink)

    AccentArchiveCard(accentColor = accent) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isBookmark) {
                    SingleLinePill(
                        text = "书签",
                        containerColor = palette.cinnabarSoft,
                        contentColor = palette.cinnabar,
                        borderColor = palette.cinnabar,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .background(accent, CircleShape),
                    )
                    Text(
                        text = archiveColorLabel(colorKey),
                        color = palette.ink2,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (locationTag != null) {
                    Text(
                        text = locationTag,
                        color = palette.ink3,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(
                text = snippet.ifBlank { if (isBookmark) "整章书签" else "（无原文摘录）" },
                color = palette.ink,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.comment.isNotBlank()) {
                Surface(
                    color = palette.surfaceSubtle,
                    shape = RoundedCornerShape(palette.shapeSm),
                ) {
                    Text(
                        text = entry.comment,
                        color = palette.ink2,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SmallAction("直跳原文", onJump)
                if (!isBookmark) SmallAction("换色", onCycleColor)
                SmallAction("编辑笔记", onEditNote)
                SmallAction("删除", onDelete, danger = true)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchiveCompanionCard(
    item: CompanionArchiveItem,
    locationTag: String?,
    canJump: Boolean,
    busy: Boolean,
    onJump: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val badge = when {
        item.isDesktopNote -> "桌面置顶笔记"
        item.isDiagram -> "伴读图谱"
        else -> "伴读档案"
    }
    AccentArchiveCard(accentColor = palette.pine) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SingleLinePill(
                    text = badge,
                    containerColor = palette.pineSoft,
                    contentColor = palette.pine,
                    borderColor = palette.pine,
                )
                if (locationTag != null) {
                    Text(
                        text = locationTag,
                        color = palette.ink3,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (item.isPinned) {
                    SingleLinePill(
                        text = "已置顶",
                        containerColor = palette.cinnabarSoft,
                        contentColor = palette.cinnabar,
                        borderColor = palette.cinnabar,
                        leadingIcon = BanReadIcons.Pin,
                    )
                }
            }
            Text(
                text = item.caption.ifBlank { item.toolId.raw },
                color = palette.ink,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.summary.isNotBlank()) {
                Text(
                    text = item.summary,
                    color = palette.ink2,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SmallAction("直达查看", onJump, enabled = canJump && !busy)
                SmallAction(
                    label = if (item.isPinned) "取消置顶" else "置顶防清理",
                    onClick = onTogglePin,
                    enabled = !busy,
                    leadingIcon = BanReadIcons.Pin,
                )
                SmallAction("删除", onDelete, danger = true, enabled = !busy)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchiveQaThreadCard(
    thread: CompanionQaThreadSummary,
    locationTag: String?,
    expanded: Boolean,
    loading: Boolean,
    turns: List<CompanionQaTurn>,
    canJump: Boolean,
    busy: Boolean,
    onToggleExpand: () -> Unit,
    onJump: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = BanReadTheme.palette
    AccentArchiveCard(accentColor = palette.indigo) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SingleLinePill(
                    text = "追问",
                    containerColor = palette.surfaceSubtle,
                    contentColor = palette.indigo,
                    borderColor = palette.indigo,
                )
                Text(
                    text = "${thread.turnCount} 条对话",
                    color = palette.ink3,
                    fontSize = 11.sp,
                    maxLines = 1,
                    softWrap = false,
                )
                if (locationTag != null) {
                    Text(
                        text = locationTag,
                        color = palette.ink3,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起追问" else "展开追问",
                    tint = palette.ink3,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = thread.previewTitle.ifBlank { "未命名追问对话" },
                color = palette.ink,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = if (expanded) 4 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand),
            )
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = palette.tweenSpec()),
                exit = shrinkVertically(animationSpec = palette.tweenSpec()),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when {
                        loading -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 4.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.8.dp,
                                color = palette.indigo,
                            )
                            Text("正在加载对话…", color = palette.ink3, fontSize = 12.sp)
                        }
                        turns.isEmpty() -> Text(
                            text = "暂无详细对话内容",
                            color = palette.ink3,
                            fontSize = 12.sp,
                        )
                        else -> turns.sortedBy { it.turnIndex }.forEach { turn ->
                            val isUser = turn.role == "user"
                            Surface(
                                color = if (isUser) palette.surfaceSubtle else palette.paper,
                                shape = RoundedCornerShape(palette.shapeSm),
                                border = BorderStroke(palette.borderWidth, palette.line),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 9.dp, vertical = 7.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = if (isUser) "问" else "答",
                                        color = if (isUser) palette.indigo else palette.pine,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = turn.content.trim(),
                                        color = palette.ink2,
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SmallAction("直达追问", onJump, enabled = canJump && !busy)
                SmallAction(if (expanded) "收起" else "展开全文", onToggleExpand)
                SmallAction("删除", onDelete, danger = true, enabled = !busy)
            }
        }
    }
}

@Composable
private fun SmallAction(
    label: String,
    onClick: () -> Unit,
    danger: Boolean = false,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val palette = BanReadTheme.palette
    val contentColor = when {
        !enabled -> palette.ink3
        danger -> palette.danger
        else -> palette.cinnabar
    }
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = label,
            color = contentColor,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun EmptyArchiveCard(
    title: String,
    detail: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val palette = BanReadTheme.palette
    BanReadSurfaceCard(padding = PaddingValues(18.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                color = palette.ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = detail,
                color = palette.ink3,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            if (actionLabel != null && onAction != null) {
                CompactActionButton(label = actionLabel, onClick = onAction)
            }
        }
    }
}

@Composable
private fun ErrorStateCard(message: String, modifier: Modifier = Modifier, onRetry: () -> Unit) {
    val palette = BanReadTheme.palette
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        BanReadSurfaceCard(padding = PaddingValues(18.dp)) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = palette.danger,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = message,
                    color = palette.ink2,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                CompactActionButton(label = "重试加载", primary = true, onClick = onRetry)
            }
        }
    }
}

@Composable
private fun NoteEditorDialog(
    initialComment: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    var text by remember(initialComment) { mutableStateOf(initialComment) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = { Text("编辑笔记") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 8,
                placeholder = { Text("写下这段原文给你的想法…") },
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim()) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun archiveAnnotationColor(key: String, isEink: Boolean): Color = when (key) {
    "GREEN" -> if (isEink) Color(0xFF4A6B58) else Color(0xFF7FA98F)
    "BLUE" -> if (isEink) Color(0xFF44586F) else Color(0xFF8FA6C2)
    "PINK" -> if (isEink) Color(0xFF6E4A52) else Color(0xFFC79BA4)
    "PURPLE" -> if (isEink) Color(0xFF55496B) else Color(0xFFA99BC4)
    else -> if (isEink) Color(0xFF8A7A3E) else Color(0xFFE2C86B)
}

private fun shareOrCopyMarkdown(context: Context, title: String, markdown: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/markdown"
        putExtra(Intent.EXTRA_SUBJECT, "《$title》读书档案")
        putExtra(Intent.EXTRA_TEXT, markdown)
    }
    val chooser = Intent.createChooser(intent, "导出读书档案").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(chooser) }.onFailure {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("读书档案", markdown))
        android.widget.Toast.makeText(context, "已复制读书档案 Markdown 到剪贴板", android.widget.Toast.LENGTH_SHORT).show()
    }
}
