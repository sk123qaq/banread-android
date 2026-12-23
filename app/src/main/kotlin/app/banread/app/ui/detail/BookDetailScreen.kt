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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.bookshelf.AdaptiveBookCover
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSealDot
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadTopBar
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.EditBookMetadataDialog
import app.banread.app.ui.components.PerspectivePickerDialog
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.banReadFloatingShadow
import app.banread.app.ui.components.formatProfileBadge
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.AnnotationTokens
import app.banread.model.ChapterOutlineItem
import app.banread.model.CompanionArchiveItem
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.WorkId
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookDetailScreen(
    viewModel: BookDetailViewModel,
    onBack: () -> Unit,
    onNavigateToReader: (ReadingSurfaceMode) -> Unit,
    onShareBook: (WorkId) -> Unit = {},
    onOpenCompanionArchiveItem: (PendingArchiveJump) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var menuExpanded by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmClearCache by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var didAutoScroll by rememberSaveable { mutableStateOf(false) }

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
            onBack()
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
        shareOrCopyMarkdown(context, state.summary?.title ?: "批注导出", markdown)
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

    LaunchedEffect(state.currentOrdinal, outline, state.selectedTab, state.frontBackExpanded) {
        if (state.selectedTab != BookDetailTab.TOC) return@LaunchedEffect
        val ordinal = state.currentOrdinal ?: return@LaunchedEffect
        val current = outline ?: return@LaunchedEffect
        val inFrontBack = current.frontBackChapters.any { it.ordinal == ordinal }
        if (inFrontBack && !state.frontBackExpanded) {
            viewModel.toggleFrontBackExpanded()
            return@LaunchedEffect
        }
        if (!didAutoScroll) {
            val bodyIndex = current.bodyChapters.indexOfFirst { it.ordinal == ordinal }
            val notesIndex = current.notesChapters.indexOfFirst { it.ordinal == ordinal }
            val frontBackIndex = current.frontBackChapters.indexOfFirst { it.ordinal == ordinal }
            val target = when {
                bodyIndex >= 0 -> TOC_BODY_START_INDEX + bodyIndex
                notesIndex >= 0 -> TOC_BODY_START_INDEX + current.bodyChapters.size +
                    (if (current.notesChapters.isNotEmpty()) 1 else 0) + notesIndex
                frontBackIndex >= 0 -> TOC_BODY_START_INDEX + current.bodyChapters.size +
                    (if (current.notesChapters.isNotEmpty()) 1 + current.notesChapters.size else 0)
                else -> -1
            }
            if (target >= 0) {
                try {
                    listState.scrollToItem(target)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
                didAutoScroll = true
            }
        }
    }

    Scaffold(
        containerColor = palette.paper,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            BanReadTopBar(
                title = "书页详情与目录",
                onBack = onBack,
                actions = {
                    IconButton(
                        onClick = { summary?.workId?.let(onShareBook) },
                        enabled = summary != null,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = "分享此书",
                            tint = palette.ink2,
                        )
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
                                text = { Text("清理本书伴读缓存") },
                                onClick = {
                                    menuExpanded = false
                                    confirmClearCache = true
                                },
                            )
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
                    message = state.errorMessage ?: "无法加载书籍目录",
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
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 12.dp + extraSide,
                            end = 12.dp + extraSide,
                            top = 12.dp,
                            bottom = 28.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                    item(key = "hero") {
                        DetailHeroCard(
                            state = state,
                            badgeText = badgeText,
                            onOpenPerspective = viewModel::openPerspectivePicker,
                            onContinue = viewModel::onContinueReadingClicked,
                        )
                    }

                    item(key = "tabs") {
                        DetailTabBar(
                            selectedTab = state.selectedTab,
                            annotationCount = state.notes.size,
                            archiveCount = state.archiveItems.size,
                            onSelect = viewModel::selectTab,
                        )
                    }

                    when (state.selectedTab) {
                        BookDetailTab.TOC -> {
                            items(outline.bodyChapters, key = { "body_${it.ordinal.value}" }) { chapter ->
                                ChapterOutlineRow(
                                    item = chapter,
                                    isCurrent = chapter.ordinal == state.currentOrdinal,
                                    onClick = { viewModel.onChapterClicked(chapter) },
                                )
                            }
                            if (outline.notesChapters.isNotEmpty()) {
                                item(key = "notes_header") {
                                    Text(
                                        text = "全书注释与考据（${outline.notesChapters.size}）",
                                        color = palette.ink2,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                                items(outline.notesChapters, key = { "notes_${it.ordinal.value}" }) { noteCh ->
                                    ChapterOutlineRow(
                                        item = noteCh,
                                        isCurrent = noteCh.ordinal == state.currentOrdinal,
                                        badgeOverride = "注释",
                                        onClick = { viewModel.onChapterClicked(noteCh) },
                                    )
                                }
                            }
                            if (outline.frontBackChapters.isNotEmpty()) {
                                item(key = "front_back_capsule") {
                                    FrontBackCollapsibleSection(
                                        items = outline.frontBackChapters,
                                        expanded = state.frontBackExpanded,
                                        currentOrdinal = state.currentOrdinal,
                                        onToggle = viewModel::toggleFrontBackExpanded,
                                        onItemClick = viewModel::onChapterClicked,
                                    )
                                }
                            }
                        }

                        BookDetailTab.ANNOTATIONS -> {
                            item(key = "annotation_filters") {
                                AnnotationFilterRow(
                                    selected = state.annotationFilter,
                                    onSelect = viewModel::setAnnotationFilter,
                                    onExport = viewModel::exportAnnotations,
                                )
                            }
                            if (state.filteredNotes.isEmpty()) {
                                item(key = "annotations_empty") {
                                    EmptyTabCard(
                                        title = "还没有批注或书签",
                                        detail = "阅读时选中文字即可高亮、写笔记或添加书签。",
                                    )
                                }
                            } else {
                                items(state.filteredNotes, key = { "note_${it.noteId}" }) { entry ->
                                    AnnotationCard(
                                        entry = entry,
                                        ordinalLabel = ordinalLabel(outline, entry),
                                        chapterLabel = chapterTitle(outline, entry),
                                        onJump = { viewModel.jumpToAnnotation(entry) },
                                        onCycleColor = { viewModel.cycleHighlightColor(entry) },
                                        onEditNote = { viewModel.openNoteEditor(entry) },
                                        onDelete = { viewModel.deleteAnnotation(entry) },
                                    )
                                }
                            }
                        }

                        BookDetailTab.ARCHIVE -> {
                            if (state.archiveItems.isEmpty()) {
                                item(key = "archive_empty") {
                                    EmptyTabCard(
                                        title = "还没有伴读归档",
                                        detail = "在阅读器中运行细读、图解或追问后，结果会汇总到这里。",
                                    )
                                }
                            } else {
                                items(
                                    state.archiveItems,
                                    key = { "archive_${it.scopeKey}_${it.toolId.raw}_${it.promptVersion}" },
                                ) { item ->
                                    val canJump = item.ordinal != null &&
                                        state.summary?.supportedModes?.contains(ReadingSurfaceMode.REFLOWABLE) == true
                                    val chapterLabel = item.ordinal?.let { ord ->
                                        val chapterName = (outline.bodyChapters + outline.notesChapters + outline.frontBackChapters)
                                            .firstOrNull { it.ordinal == ord }
                                            ?.title
                                        if (!chapterName.isNullOrBlank()) {
                                            "第 ${ord.value} 章 · $chapterName"
                                        } else {
                                            "第 ${ord.value} 章"
                                        }
                                    }
                                    ArchiveCard(
                                        item = item,
                                        chapterLabel = chapterLabel,
                                        canJump = canJump,
                                        busy = state.isCompanionBusy,
                                        onJump = { viewModel.jumpToArchiveItem(item) },
                                        onTogglePin = { viewModel.toggleArchivePin(item) },
                                        onDelete = { viewModel.deleteArchiveItem(item) },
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
            title = { Text("清理本书伴读缓存？") },
            text = { Text("将释放本书未置顶的伴读缓存产物（置顶笔记与图谱保持豁免）。") },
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
            text = { Text("将《${outline?.title ?: summary?.title ?: "这本书"}》及其阅读进度移出本机？") },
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

private const val TOC_BODY_START_INDEX = 2

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailHeroCard(
    state: BookDetailUiState,
    badgeText: String,
    onOpenPerspective: () -> Unit,
    onContinue: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val summary = state.summary
    val outline = state.outline ?: return
    val progress = state.progressPercent.coerceIn(0, 100)
    val isPdf = summary != null && ReadingSurfaceMode.PDF_FIXED in summary.supportedModes &&
        ReadingSurfaceMode.REFLOWABLE !in summary.supportedModes
    val ctaLabel = when {
        progress <= 0 -> "开始阅读 →"
        isPdf -> {
            val page = (state.currentPageIndex ?: 0) + 1
            "继续阅读 · 第 $page 页 ($progress%) →"
        }
        state.currentOrdinal != null ->
            "继续阅读 · 第 ${state.currentOrdinal.value} 章 ($progress%) →"
        else -> "继续阅读 ($progress%) →"
    }

    BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (summary != null) {
                AdaptiveBookCover(
                    work = summary,
                    progressPercent = progress,
                    modifier = Modifier
                        .width(96.dp)
                        .aspectRatio(2f / 3f),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "《${outline.title}》",
                    color = palette.ink,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = summary?.author?.ifBlank { "未知作者" } ?: "",
                    color = palette.ink2,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (summary != null) {
                        SingleLinePill(
                            text = summary.format.uppercase() + if (summary.isScannedPdf) " · 扫描版" else "",
                            containerColor = palette.surfaceSubtle,
                            contentColor = palette.ink2,
                            borderColor = palette.lineStrong,
                        )
                    }
                    SingleLinePill(
                        text = "阅读视角 · $badgeText ▾",
                        containerColor = palette.cinnabarSoft,
                        contentColor = palette.cinnabar,
                        borderColor = palette.cinnabar,
                        onClick = onOpenPerspective,
                    )
                }
                Spacer(Modifier.height(2.dp))
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp),
                    color = palette.cinnabar,
                    trackColor = palette.surfaceSubtle,
                )
                Text(
                    text = if (isPdf) {
                        if (state.totalPdfPages > 0) "已读 $progress% · 共 ${state.totalPdfPages} 页" else "已读 $progress% · PDF 文档"
                    } else {
                        "已读 $progress% · 正文 ${state.totalBodyChapters} 章"
                    },
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                )
                Text(
                    text = when {
                        progress >= 100 && !isPdf -> "已通读 · 总 ${state.totalMinutes} 分钟"
                        progress >= 100 && isPdf -> "已通读 · 共 ${state.totalPdfPages.coerceAtLeast(1)} 页"
                        isPdf && state.totalPdfPages > 0 -> "第 ${(state.currentPageIndex ?: 0) + 1} / ${state.totalPdfPages} 页"
                        isPdf -> "PDF 文档"
                        else -> "预计剩余 ${state.remainingMinutes} 分钟 / 总 ${state.totalMinutes} 分钟"
                    },
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                )
                Spacer(Modifier.height(2.dp))
                CompactActionButton(
                    label = ctaLabel,
                    primary = true,
                    onClick = onContinue,
                )
            }
        }
    }
}

@Composable
private fun DetailTabBar(
    selectedTab: BookDetailTab,
    annotationCount: Int,
    archiveCount: Int,
    onSelect: (BookDetailTab) -> Unit,
) {
    val palette = BanReadTheme.palette
    val tabs = listOf(
        BookDetailTab.TOC to "目录",
        BookDetailTab.ANNOTATIONS to "批注与书签 ($annotationCount)",
        BookDetailTab.ARCHIVE to "伴读归档 ($archiveCount)",
    )
    val useFloating = palette.floatingStyle
    val tabShape = RoundedCornerShape(palette.cornerButton)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(if (useFloating) 8.dp else 6.dp),
    ) {
        tabs.forEach { (tab, label) ->
            val selected = tab == selectedTab
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 44.dp)
                    .then(
                        if (useFloating) {
                            Modifier.banReadFloatingShadow(if (selected) 6.dp else 2.dp, tabShape, palette)
                        } else {
                            Modifier
                        },
                    )
                    .clip(tabShape)
                    .selectable(
                        selected = selected,
                        onClick = { onSelect(tab) },
                        role = Role.Tab,
                    ),
                color = if (useFloating) palette.surface else if (selected) palette.selectedContainer else palette.surface,
                shape = tabShape,
                border = if (useFloating) {
                    null
                } else {
                    BorderStroke(
                        if (selected) 1.5.dp else palette.borderWidth,
                        if (selected) palette.cinnabar else palette.line,
                    )
                },
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (useFloating && selected) {
                        BanReadSealDot(color = palette.cinnabar, size = 6.5.dp)
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        text = label,
                        color = if (selected) palette.selectedContent else palette.ink2,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnnotationFilterRow(
    selected: AnnotationFilter,
    onSelect: (AnnotationFilter) -> Unit,
    onExport: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "批注筛选",
                color = palette.ink2,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            CompactActionButton(label = "导出 Markdown", onClick = onExport)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(AnnotationFilter.entries, key = { it.name }) { filter ->
                SingleLinePill(
                    text = filter.label,
                    containerColor = if (filter == selected) palette.selectedContainer else palette.surface,
                    contentColor = if (filter == selected) palette.selectedContent else palette.ink2,
                    borderColor = if (filter == selected) palette.cinnabar else palette.line,
                    selected = filter == selected,
                    role = Role.Tab,
                    onClick = { onSelect(filter) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnnotationCard(
    entry: NoteLogEntry,
    ordinalLabel: String,
    chapterLabel: String,
    onJump: () -> Unit,
    onCycleColor: () -> Unit,
    onEditNote: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val isBookmark = AnnotationTokens.isBookmark(entry.colorToken)
    val colorKey = AnnotationTokens.parseColorKey(entry.colorToken)
    val snippet = anchorSnippet(entry)
    val chipColor = if (isBookmark) palette.cinnabar else annotationColor(colorKey, palette.isEink)
    val locationText = if (entry.anchor is ReadingAnchor.PdfPage) {
        ordinalLabel
    } else {
        "$ordinalLabel · $chapterLabel"
    }
    BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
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
                            .size(10.dp)
                            .background(chipColor, RoundedCornerShape(999.dp)),
                    )
                    Text(
                        text = colorLabelOf(colorKey),
                        color = palette.ink2,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = locationText,
                    color = palette.ink3,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = snippet.ifBlank { if (isBookmark) "整章书签" else "（无原文摘录）" },
                color = palette.ink,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.comment.isNotBlank()) {
                Text(
                    text = entry.comment,
                    color = palette.ink2,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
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
private fun ArchiveCard(
    item: CompanionArchiveItem,
    chapterLabel: String?,
    canJump: Boolean,
    busy: Boolean,
    onJump: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val badge = when {
        item.isDesktopNote -> "桌面置顶笔记"
        item.isDiagram -> "章节图谱"
        else -> "伴读档案"
    }
    BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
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
                if (chapterLabel != null) {
                    Text(
                        text = chapterLabel,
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
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SmallAction("直达查看", onJump, enabled = canJump && !busy)
                SmallAction(
                    label = if (item.isPinned) "已置顶防清理" else "置顶防清理",
                    onClick = onTogglePin,
                    enabled = !busy,
                    leadingIcon = BanReadIcons.Pin,
                )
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
    TextButton(onClick = onClick, enabled = enabled) {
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
private fun EmptyTabCard(title: String, detail: String) {
    val palette = BanReadTheme.palette
    BanReadSurfaceCard(padding = PaddingValues(16.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                color = palette.ink,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = detail,
                color = palette.ink3,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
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

@Composable
private fun ChapterOutlineRow(
    item: ChapterOutlineItem,
    isCurrent: Boolean,
    badgeOverride: String? = null,
    onClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val borderColor = when {
        isCurrent -> palette.cinnabar
        palette.isEink -> Color.Black
        else -> palette.line
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        color = if (isCurrent) palette.selectedContainer else palette.surface,
        shape = RoundedCornerShape(palette.cornerCard),
        border = BorderStroke(if (isCurrent) 1.5.dp else palette.borderWidth, borderColor),
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = item.ordinal.twoDigit(),
                color = if (isCurrent) palette.selectedContent else palette.ink3,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp,
                maxLines = 1,
                softWrap = false,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    color = palette.ink,
                    fontSize = 13.5.sp,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.estimatedMinutes > 0 || item.merged) {
                    Text(
                        text = buildString {
                            if (item.estimatedMinutes > 0) append("约 ${item.estimatedMinutes} 分钟")
                            if (item.merged) {
                                if (isNotEmpty()) append(" · ")
                                append("合并节")
                            }
                        },
                        color = palette.ink3,
                        fontSize = 11.sp,
                    )
                }
            }
            when {
                isCurrent -> SingleLinePill(
                    text = "在读",
                    containerColor = palette.cinnabar,
                    contentColor = palette.onAccent,
                    borderColor = palette.cinnabar,
                )
                badgeOverride != null -> SingleLinePill(
                    text = badgeOverride,
                    containerColor = palette.pineSoft,
                    contentColor = palette.pine,
                    borderColor = palette.pine,
                )
            }
        }
    }
}

@Composable
private fun FrontBackCollapsibleSection(
    items: List<ChapterOutlineItem>,
    expanded: Boolean,
    currentOrdinal: app.banread.model.ChapterOrdinal?,
    onToggle: () -> Unit,
    onItemClick: (ChapterOutlineItem) -> Unit,
) {
    val palette = BanReadTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle),
            color = palette.surfaceSubtle,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(palette.borderWidth, palette.lineStrong),
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "扉页与附录 · ${items.size} 节 [${if (expanded) "收起" else "展开"}]",
                    color = palette.ink2,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = palette.ink2,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = palette.tweenSpec()),
            exit = shrinkVertically(animationSpec = palette.tweenSpec()),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEach { fb ->
                    ChapterOutlineRow(
                        item = fb,
                        isCurrent = fb.ordinal == currentOrdinal,
                        badgeOverride = "附录",
                        onClick = { onItemClick(fb) },
                    )
                }
            }
        }
    }
}

private fun ordinalLabel(outline: app.banread.model.WorkOutline, entry: NoteLogEntry): String {
    val pdfAnchor = entry.anchor as? ReadingAnchor.PdfPage
    if (pdfAnchor != null) {
        return "第 ${pdfAnchor.pageIndex + 1} 页"
    }
    val ordinal = entry.anchor.ordinal
    val all = outline.bodyChapters + outline.notesChapters + outline.frontBackChapters
    return when {
        outline.bodyChapters.any { it.ordinal == ordinal } -> "第 ${ordinal.value} 章"
        outline.notesChapters.any { it.ordinal == ordinal } -> "注释 ${ordinal.twoDigit()}"
        outline.frontBackChapters.any { it.ordinal == ordinal } -> "附录 ${ordinal.twoDigit()}"
        all.isEmpty() -> "第 ${ordinal.value} 章"
        else -> "第 ${ordinal.value} 节"
    }
}

private fun chapterTitle(outline: app.banread.model.WorkOutline, entry: NoteLogEntry): String {
    if (entry.anchor is ReadingAnchor.PdfPage) {
        return outline.title
    }
    val ordinal = entry.anchor.ordinal
    return (outline.bodyChapters + outline.notesChapters + outline.frontBackChapters)
        .firstOrNull { it.ordinal == ordinal }
        ?.title
        ?: "未命名章节"
}

private fun anchorSnippet(entry: NoteLogEntry): String = when (val anchor = entry.anchor) {
    is app.banread.model.ReadingAnchor.BlockOffset -> anchor.snippet
    is app.banread.model.ReadingAnchor.ReflowCfi -> anchor.textQuote.exact
    is app.banread.model.ReadingAnchor.PdfPage -> "第 ${anchor.pageIndex + 1} 页"
}

private fun colorLabelOf(key: String): String = when (key) {
    "GREEN" -> "竹青"
    "BLUE" -> "群青"
    "PINK" -> "胭脂"
    "PURPLE" -> "丁香"
    else -> "鹅黄"
}

private fun annotationColor(key: String, isEink: Boolean): Color = when (key) {
    "GREEN" -> if (isEink) Color(0xFF4A6B58) else Color(0xFF7FA98F)
    "BLUE" -> if (isEink) Color(0xFF44586F) else Color(0xFF8FA6C2)
    "PINK" -> if (isEink) Color(0xFF6E4A52) else Color(0xFFC79BA4)
    "PURPLE" -> if (isEink) Color(0xFF55496B) else Color(0xFFA99BC4)
    else -> if (isEink) Color(0xFF8A7A3E) else Color(0xFFE2C86B)
}

private fun shareOrCopyMarkdown(context: Context, title: String, markdown: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/markdown"
        putExtra(Intent.EXTRA_SUBJECT, "《$title》批注")
        putExtra(Intent.EXTRA_TEXT, markdown)
    }
    val chooser = Intent.createChooser(intent, "导出批注").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(chooser) }.onFailure {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("批注导出", markdown))
        android.widget.Toast.makeText(context, "已复制批注 Markdown 到剪贴板", android.widget.Toast.LENGTH_SHORT).show()
    }
}
