package app.banread.app.ui.reader

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.RemoteCursorBannerCard
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ChapterOrdinal
import app.banread.model.FootnoteDetail
import app.banread.model.HighlightStyle
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingAnchor
import app.banread.model.ToolId
import app.banread.reader.FoliateWebAdapter
import app.banread.reader.TextSelectionEvent

@SuppressLint("ClickableViewAccessibility")
@Composable
fun ReflowReaderScreen(
    viewModel: ReflowReaderViewModel,
    foliateWebAdapter: FoliateWebAdapter,
    onBackToDetail: () -> Unit,
    onOpenCompanion: (
        currentOrdinal: app.banread.model.ChapterOrdinal,
        selectionAnchor: ReadingAnchor?,
        selectedText: String,
        toolId: ToolId?,
        selectedBlockIds: List<app.banread.model.BlockId>,
    ) -> Unit,
    onReaderChapterChanged: (app.banread.model.ChapterOrdinal) -> Unit = {},
    companionRunningCount: Int = 0,
    companionHasUnreadDone: Boolean = false,
    companionPinsJson: String = "[]",
    onOpenCompanionPin: (
        ordinal: app.banread.model.ChapterOrdinal,
        blockId: app.banread.model.BlockId,
        toolId: ToolId?,
    ) -> Unit = { _, _, _ -> },
    companionOverlay: @Composable () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    BackHandler(enabled = state.activeSheet != ReaderSheet.NONE) {
        viewModel.dismissSheet()
    }
    val palette = BanReadTheme.palette
    val systemFontScale = LocalConfiguration.current.fontScale
    LaunchedEffect(systemFontScale) {
        viewModel.updateSystemFontScale(systemFontScale)
    }
    val activeOrdinal = state.sessionState.currentCursor?.ordinal
    LaunchedEffect(activeOrdinal) {
        if (activeOrdinal != null) onReaderChapterChanged(activeOrdinal)
    }
    LaunchedEffect(companionPinsJson) {
        foliateWebAdapter.setCompanionPins(companionPinsJson)
    }
    LaunchedEffect(foliateWebAdapter) {
        foliateWebAdapter.companionPinEvents.collect { pin ->
            onOpenCompanionPin(pin.ordinal, pin.blockId, pin.toolId?.let { ToolId(it) })
        }
    }
    var hadActiveHighlight by remember { mutableStateOf(false) }
    LaunchedEffect(state.activeHighlightBlockId) {
        val blockId = state.activeHighlightBlockId
        if (blockId != null) {
            hadActiveHighlight = true
            foliateWebAdapter.setActiveBlock(blockId.value)
        } else if (hadActiveHighlight) {
            hadActiveHighlight = false
            foliateWebAdapter.setActiveBlock(null)
        }
    }
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val systemInDark = isSystemInDarkTheme()
    LaunchedEffect(systemInDark) {
        viewModel.onSystemDarkModeChanged(systemInDark)
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importCustomFont(uri.toString())
        }
    }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusBanner()
    }

    DisposableEffect(viewModel) {
        viewModel.onSurfaceAttached()
        onDispose { viewModel.onSurfaceDetached() }
    }

    DisposableEffect(state.keepScreenOn) {
        val window = (context as? Activity)?.window
        if (state.keepScreenOn && window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.paperReading),
    ) {
        val currentViewModel by rememberUpdatedState(viewModel)
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(top = 28.dp, bottom = 32.dp),
            factory = { ctx ->
                val webView = foliateWebAdapter.acquireWebView(ctx)
                webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                currentViewModel.onWebViewAttached(System.identityHashCode(webView))
                webView
            },
            update = { webView ->
                if (!webView.isAttachedToWindow) return@AndroidView
                webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            },
            onRelease = { webView ->
                foliateWebAdapter.releaseToPool(webView)
            },
        )

        if (!state.hudVisible && state.loadState == ReaderLoadState.READY) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.currentChapterTitle.ifBlank { state.bookTitle },
                    color = palette.ink3,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (state.isCurrentLocationBookmarked) {
                    Icon(
                        imageVector = banReadBookmarkIcon(filled = true),
                        contentDescription = "已加书签",
                        tint = palette.cinnabar,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        append("${state.progressPercent}%")
                        if (state.chapterRemainingMinutes > 0) {
                            append(" · 本章剩余约 ${state.chapterRemainingMinutes} 分钟")
                        }
                    },
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                )
                CompanionPill(
                    runningCount = companionRunningCount,
                    hasUnreadDone = companionHasUnreadDone,
                    onClick = {
                        val ord = state.sessionState.currentCursor?.ordinal ?: ChapterOrdinal(1)
                        viewModel.setActiveHighlightBlock(null)
                        onOpenCompanion(ord, null, "", null, emptyList())
                    },
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(start = 14.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (state.preFootnoteReturnAnchor != null) {
                Surface(
                    modifier = Modifier.clickable { viewModel.returnToPreFootnoteLocation() },
                    color = palette.pine,
                    shape = RoundedCornerShape(palette.cornerChip),
                    shadowElevation = palette.hudElevation,
                ) {
                    Text(
                        text = "↩ 返回原阅读处",
                        color = palette.onPine,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            if (state.showReturnToCompanionPill) {
                Surface(
                    modifier = Modifier.clickable {
                        viewModel.clearReturnToCompanionPill()
                        viewModel.setActiveHighlightBlock(null)
                        val ord = state.sessionState.currentCursor?.ordinal ?: ChapterOrdinal(1)
                        onOpenCompanion(ord, null, "", null, emptyList())
                    },
                    color = palette.indigo,
                    shape = RoundedCornerShape(palette.cornerChip),
                    shadowElevation = palette.hudElevation,
                ) {
                    Text(
                        text = "↩ 返回伴读图谱",
                        color = palette.onIndigo,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }

        when (state.loadState) {
            ReaderLoadState.LOADING -> LoadingSkeleton(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp),
            )
            ReaderLoadState.ERROR -> ReaderErrorCard(
                message = state.loadErrorMessage,
                onRetry = viewModel::retryOpen,
                onBackToDetail = onBackToDetail,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp),
            )
            ReaderLoadState.READY -> Unit
        }

        val remoteBanner = state.remoteCursorBanner
        if (remoteBanner != null) {
            RemoteCursorBannerCard(
                message = remoteBanner.message,
                onJump = viewModel::jumpToRemoteCursor,
                onIgnore = viewModel::dismissRemoteCursorBanner,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = if (state.hudVisible) 56.dp else 30.dp, start = 12.dp, end = 12.dp),
            )
        }

        val activeSel = state.activeSelection
        if (activeSel != null) {
            SelectionFloatingActionBar(
                selection = activeSel,
                selectedStyle = state.selectedHighlightStyle,
                onSelectStyle = viewModel::selectHighlightStyle,
                onHighlightColor = viewModel::highlightSelectionWithStyle,
                onNoteClick = viewModel::openNoteComposer,
                onAiAction = { toolId ->
                    val ord = activeSel.anchor.ordinal
                    val text = activeSel.selectedText
                    val blockIds = activeSel.blockIds
                    viewModel.setActiveHighlightForAnchor(activeSel.anchor)
                    viewModel.clearSelection()
                    onOpenCompanion(ord, activeSel.anchor, text, toolId, blockIds)
                },
                onCopyClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("banread_quote", activeSel.selectedText))
                    viewModel.clearSelection()
                    viewModel.showStatusBanner("已复制选中文本")
                },
                onDismiss = viewModel::clearSelection,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(top = 48.dp, bottom = 44.dp, start = 12.dp, end = 12.dp),
            )
        }

        val editingAnnotation = state.editingAnnotation
        if (editingAnnotation != null && state.activeSelection == null) {
            AnnotationEditBar(
                entry = editingAnnotation,
                onSelectStyle = viewModel::updateEditingAnnotationStyle,
                onSelectColor = viewModel::updateEditingAnnotationColor,
                onEditNote = { viewModel.openEditNoteForAnnotation() },
                onDelete = { viewModel.deleteAnnotationById(editingAnnotation.noteId) },
                onDismiss = viewModel::dismissEditAnnotation,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 44.dp),
            )
        }

        val activeFn = state.activeFootnote
        if (activeFn != null) {
            FootnotePopoverCard(
                detail = activeFn,
                onJumpFullNote = viewModel::jumpToFullFootnoteNote,
                onAskAi = {
                    val ord = activeFn.link.sourceChapterOrdinal
                    val query = "原注 [${activeFn.link.marker}]：${activeFn.fullNoteText}"
                    viewModel.dismissFootnotePopover()
                    onOpenCompanion(ord, state.sessionState.currentCursor, query, ToolId("explain"), emptyList())
                },
                onDismiss = viewModel::dismissFootnotePopover,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 12.dp, vertical = 56.dp),
            )
        }

        val panelVisible = state.hudVisible &&
            state.activeSheet != ReaderSheet.TOC &&
            state.activeSheet != ReaderSheet.SEARCH

        AnimatedVisibility(
            visible = panelVisible,
            enter = fadeIn(animationSpec = palette.tweenSpec()),
            exit = fadeOut(animationSpec = palette.tweenSpec()),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ReaderTopHud(
                title = state.currentChapterTitle.ifBlank { state.bookTitle },
                isBookmarked = state.isCurrentLocationBookmarked,
                onBack = onBackToDetail,
                onSearch = viewModel::openSearch,
                onToggleBookmark = viewModel::toggleBookmark,
                onShare = {
                    shareAnnotationsMarkdown(
                        context = context,
                        markdown = viewModel.exportAnnotationsMarkdown(),
                        onFallbackCopied = { viewModel.showStatusBanner("已复制批注 Markdown") },
                    )
                },
            )
        }

        val sheetFraction = state.activeSheet.panelHeightFraction()
        AnimatedVisibility(
            visible = panelVisible,
            enter = fadeIn(animationSpec = palette.tweenSpec()),
            exit = fadeOut(animationSpec = palette.tweenSpec()),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(
                    if (sheetFraction != null) Modifier.fillMaxHeight(sheetFraction) else Modifier,
                ),
        ) {
            Column(
                modifier = if (sheetFraction != null) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
            ) {
                when (state.activeSheet) {
                    ReaderSheet.TYPOGRAPHY -> TypographySheet(
                        state = state,
                        onUpdateTypography = viewModel::updateTypography,
                        onPreviewTypography = viewModel::previewTypography,
                        onCommitTypography = viewModel::commitTypography,
                        onSelectAlignment = viewModel::setTextAlignment,
                        onClose = viewModel::dismissSheet,
                        modifier = Modifier.weight(1f),
                    )
                    ReaderSheet.THEME -> ThemeSheet(
                        state = state,
                        onSelectTheme = viewModel::applyTheme,
                        onToggleFollowSystemDark = viewModel::setFollowSystemDark,
                        onClose = viewModel::dismissSheet,
                        modifier = Modifier.weight(1f),
                    )
                    ReaderSheet.MORE -> MoreSheet(
                        state = state,
                        onUpdateTypography = viewModel::updateTypography,
                        onSelectPagination = viewModel::setPaginationMode,
                        onToggleVolumeTurn = viewModel::setVolumeKeyPageTurn,
                        onToggleKeepScreenOn = viewModel::setKeepScreenOn,
                        onPickCustomFont = {
                            fontPickerLauncher.launch(arrayOf("font/*", "application/octet-stream", "*/*"))
                        },
                        onClose = viewModel::dismissSheet,
                        modifier = Modifier.weight(1f),
                    )
                    ReaderSheet.NONE, ReaderSheet.TOC, ReaderSheet.SEARCH -> Unit
                }
                ReaderBottomHud(
                    state = state,
                    activeSheet = state.activeSheet,
                    onToggleToc = { viewModel.openSheet(ReaderSheet.TOC) },
                    onToggleTypography = viewModel::toggleTypographySheet,
                    onToggleTheme = viewModel::toggleThemeSheet,
                    onToggleMore = viewModel::toggleMoreSheet,
                    onPrevChapter = viewModel::goToPreviousChapter,
                    onNextChapter = viewModel::goToNextChapter,
                    onSeekProgress = viewModel::jumpToBookProgress,
                    onOpenCompanion = {
                        val ord = state.sessionState.currentCursor?.ordinal ?: ChapterOrdinal(1)
                        viewModel.setActiveHighlightBlock(null)
                        onOpenCompanion(ord, null, "", null, emptyList())
                    },
                )
            }
        }

        if (state.hudVisible && state.activeSheet == ReaderSheet.TOC) {
            ReaderTocDrawer(
                state = state,
                onClose = viewModel::dismissSheet,
                onSelectTab = viewModel::setTocTab,
                onJumpToChapter = { ordinal ->
                    viewModel.jumpToChapter(ordinal)
                    viewModel.dismissSheet()
                },
                onJumpToAnnotation = { entry ->
                    viewModel.jumpToAnnotation(entry)
                    viewModel.dismissSheet()
                },
                onEditAnnotation = viewModel::openEditAnnotation,
                onDeleteAnnotation = viewModel::deleteAnnotationById,
                onExportMarkdown = {
                    shareAnnotationsMarkdown(
                        context = context,
                        markdown = viewModel.exportAnnotationsMarkdown(),
                        onFallbackCopied = { viewModel.showStatusBanner("已复制批注 Markdown") },
                    )
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        if (state.hudVisible && state.activeSheet == ReaderSheet.SEARCH) {
            ReaderSearchOverlay(
                query = state.searchQuery,
                results = state.searchResults,
                isSearching = state.isSearching,
                onQueryChange = viewModel::updateSearchQuery,
                onSearch = viewModel::searchInBook,
                onJumpToHit = viewModel::jumpToSearchHit,
                onClose = viewModel::dismissSheet,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(bottom = if (state.hudVisible) 118.dp else 44.dp),
        )

        companionOverlay()
    }

    val noteSel = state.activeSelection
    if (state.showNoteComposerForSelection && noteSel != null) {
        SelectionNoteDialog(
            excerpt = noteSel.selectedText,
            onSave = viewModel::saveSelectionNote,
            onDismiss = viewModel::dismissNoteComposer,
        )
    }

    val editing = state.editingAnnotation
    if (state.showNoteEditorForAnnotation && editing != null) {
        SelectionNoteDialog(
            excerpt = editing.anchor.let { anchorSnippetOf(it) },
            initialText = editing.comment,
            title = "编辑批注笔记",
            allowBlank = true,
            onSave = viewModel::saveEditingAnnotationComment,
            onDismiss = { viewModel.closeEditNoteForAnnotation() },
        )
    }
}

@Composable
private fun CompanionPill(
    runningCount: Int,
    hasUnreadDone: Boolean,
    onClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val fabBg = when {
        runningCount > 0 -> palette.indigo
        hasUnreadDone -> palette.pine
        else -> palette.cinnabar
    }
    val fabFg = when {
        runningCount > 0 -> palette.onIndigo
        hasUnreadDone -> palette.onPine
        else -> palette.onAccent
    }
    val fabText = when {
        runningCount > 0 -> "伴读生成中 ($runningCount)"
        hasUnreadDone -> "已生成 · 查看"
        else -> "伴读"
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(RoundedCornerShape(palette.cornerChip))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = fabBg,
            shape = RoundedCornerShape(palette.cornerChip),
            shadowElevation = palette.hudElevation,
            border = if (palette.isEink) BorderStroke(1.dp, Color.Black) else null,
        ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (runningCount > 0 && !palette.isEink) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.8.dp,
                    color = fabFg,
                )
            } else {
                Icon(
                    imageVector = BanReadIcons.Sparkles,
                    contentDescription = null,
                    tint = fabFg,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = fabText,
                color = fabFg,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
            }
        }
    }
}

@Composable
private fun LoadingSkeleton(modifier: Modifier = Modifier) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier,
        color = palette.surface.copy(alpha = 0.94f),
        shape = RoundedCornerShape(palette.shapeMd),
        border = BorderStroke(palette.borderWidth, palette.line),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = palette.cinnabar,
            )
            Text(text = "正在打开这本书…", color = palette.ink2, fontSize = 13.sp)
        }
    }
}

@Composable
private fun ReaderErrorCard(
    message: String,
    onRetry: () -> Unit,
    onBackToDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier,
        color = palette.surface,
        shape = RoundedCornerShape(palette.shapeMd),
        border = BorderStroke(palette.borderWidth, palette.lineStrong),
        shadowElevation = palette.sheetElevation,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "这本书暂时打不开",
                color = palette.ink,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            )
            Text(
                text = message.ifBlank { "文件可能已损坏，或阅读引擎没有响应。" },
                color = palette.ink2,
                fontSize = 12.5.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.cinnabar,
                        contentColor = palette.onAccent,
                    ),
                ) {
                    Text("重试")
                }
                TextButton(onClick = onBackToDetail) {
                    Text("返回目录", color = palette.ink2)
                }
            }
        }
    }
}

@Composable
private fun ReaderTopHud(
    title: String,
    isBookmarked: Boolean,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onToggleBookmark: () -> Unit,
    onShare: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.surface.copy(alpha = 0.96f),
        shadowElevation = palette.hudElevation,
    ) {
        Column(
            modifier = Modifier
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回目录",
                        tint = palette.ink,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = title,
                    color = palette.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onSearch, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = "书内搜索",
                        tint = palette.ink,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onToggleBookmark, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = banReadBookmarkIcon(filled = isBookmarked),
                        contentDescription = if (isBookmarked) "取消书签" else "添加书签",
                        tint = if (isBookmarked) palette.cinnabar else palette.ink,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onShare, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = "分享批注",
                        tint = palette.ink,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
        }
    }
}

@Composable
private fun ReaderBottomHud(
    state: ReflowReaderUiState,
    activeSheet: ReaderSheet,
    onToggleToc: () -> Unit,
    onToggleTypography: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleMore: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSeekProgress: (Float) -> Unit,
    onOpenCompanion: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var sliderFraction by remember { mutableStateOf(state.progressPercent / 100f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(state.progressPercent, dragging) {
        if (!dragging) sliderFraction = state.progressPercent / 100f
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.surface.copy(alpha = 0.96f),
        shadowElevation = palette.hudElevation,
    ) {
        Column {
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            if (activeSheet == ReaderSheet.NONE) {
                ProgressSeekRow(
                    state = state,
                    sliderFraction = sliderFraction,
                    dragging = dragging,
                    onDragChange = {
                        dragging = true
                        sliderFraction = it
                    },
                    onDragFinished = {
                        dragging = false
                        onSeekProgress(sliderFraction)
                    },
                    onPrevChapter = onPrevChapter,
                    onNextChapter = onNextChapter,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactActionButton(
                    label = "目录与批注",
                    primary = activeSheet == ReaderSheet.TOC,
                    onClick = onToggleToc,
                )
                CompactActionButton(
                    label = "Aa 排版",
                    primary = activeSheet == ReaderSheet.TYPOGRAPHY,
                    onClick = onToggleTypography,
                )
                CompactActionButton(
                    label = "主题",
                    primary = activeSheet == ReaderSheet.THEME,
                    onClick = onToggleTheme,
                )
                CompactActionButton(
                    label = "伴读",
                    primary = false,
                    onClick = onOpenCompanion,
                )
                CompactActionButton(
                    label = "更多",
                    primary = activeSheet == ReaderSheet.MORE,
                    onClick = onToggleMore,
                )
            }
        }
    }
}

@Composable
private fun ProgressSeekRow(
    state: ReflowReaderUiState,
    sliderFraction: Float,
    dragging: Boolean,
    onDragChange: (Float) -> Unit,
    onDragFinished: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
) {
    val palette = BanReadTheme.palette
    if (dragging) {
        Text(
            text = "跳转到 ${chapterTitleForFraction(state, sliderFraction)} · ${(sliderFraction * 100).toInt()}%",
            color = palette.cinnabar,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "‹ 上一章",
            color = if (state.hasPreviousChapter) palette.ink else palette.disabledContent,
            fontSize = 11.5.sp,
            modifier = Modifier
                .defaultMinSize(minHeight = 44.dp)
                .clickable(enabled = state.hasPreviousChapter, onClick = onPrevChapter)
                .padding(horizontal = 12.dp, vertical = 12.dp),
        )
        Slider(
            value = sliderFraction,
            onValueChange = onDragChange,
            onValueChangeFinished = onDragFinished,
            colors = SliderDefaults.colors(
                thumbColor = palette.cinnabar,
                activeTrackColor = palette.cinnabar,
                inactiveTrackColor = palette.line,
            ),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
        )
        Text(
            text = "下一章 ›",
            color = if (state.hasNextChapter) palette.ink else palette.disabledContent,
            fontSize = 11.5.sp,
            modifier = Modifier
                .defaultMinSize(minHeight = 44.dp)
                .clickable(enabled = state.hasNextChapter, onClick = onNextChapter)
                .padding(horizontal = 12.dp, vertical = 12.dp),
        )
    }
}

private fun chapterTitleForFraction(state: ReflowReaderUiState, fraction: Float): String {
    val outline = state.outline ?: return "第 ${(fraction * 100).toInt()}%"
    val ordered = (outline.frontBackChapters + outline.bodyChapters + outline.notesChapters)
        .distinctBy { it.ordinal.value }
        .sortedBy { it.ordinal.value }
    if (ordered.isEmpty()) return "第 ${(fraction * 100).toInt()}%"
    val index = (fraction * ordered.size).toInt().coerceIn(0, ordered.size - 1)
    return ordered[index].title
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionFloatingActionBar(
    selection: TextSelectionEvent,
    selectedStyle: HighlightStyle,
    onSelectStyle: (HighlightStyle) -> Unit,
    onHighlightColor: (String) -> Unit,
    onNoteClick: () -> Unit,
    onAiAction: (ToolId) -> Unit,
    onCopyClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface,
        shape = RoundedCornerShape(palette.cornerCard),
        border = BorderStroke(palette.borderWidth, palette.lineStrong),
        shadowElevation = palette.sheetElevation,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HighlightStyle.entries.forEach { style ->
                        val label = when (style) {
                            HighlightStyle.BACKGROUND -> "荧光块"
                            HighlightStyle.SOLID -> "下划线"
                            HighlightStyle.WAVY -> "波浪线"
                        }
                        SingleLinePill(
                            text = label,
                            containerColor = if (style == selectedStyle) palette.cinnabar else palette.surfaceSubtle,
                            contentColor = if (style == selectedStyle) palette.onAccent else palette.ink,
                            borderColor = if (style == selectedStyle) palette.cinnabar else palette.lineStrong,
                            onClick = { onSelectStyle(style) },
                        )
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "取消划词",
                        tint = palette.ink3,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                highlightColorKeys.forEach { key ->
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clickable { onHighlightColor(key) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(swatchColor(key))
                                .border(1.dp, palette.ink3, CircleShape),
                        )
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SingleLinePill(text = "笔记", onClick = onNoteClick)
                SingleLinePill(
                    text = "细读",
                    containerColor = palette.cinnabarSoft,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                    leadingIcon = BanReadIcons.Sparkles,
                    onClick = { onAiAction(ToolId("critique")) },
                )
                SingleLinePill(
                    text = "解释",
                    containerColor = palette.cinnabarSoft,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                    leadingIcon = BanReadIcons.Sparkles,
                    onClick = { onAiAction(ToolId("explain")) },
                )
                SingleLinePill(
                    text = "翻译",
                    containerColor = palette.cinnabarSoft,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                    leadingIcon = BanReadIcons.Sparkles,
                    onClick = { onAiAction(ToolId("translate")) },
                )
                SingleLinePill(
                    text = "图解",
                    containerColor = palette.cinnabarSoft,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                    leadingIcon = BanReadIcons.Sparkles,
                    onClick = { onAiAction(ToolId("diagram")) },
                )
                SingleLinePill(
                    text = "追问",
                    containerColor = palette.indigo,
                    contentColor = palette.onIndigo,
                    borderColor = palette.indigo,
                    leadingIcon = BanReadIcons.Sparkles,
                    onClick = { onAiAction(ToolId("ask")) },
                )
                SingleLinePill(text = "复制", onClick = onCopyClick)
            }
            val spanLabel = when {
                selection.blockIds.size > 1 ->
                    "跨 ${selection.blockIds.size} 段 [${selection.blockIds.first().value}–${selection.blockIds.last().value}] · "
                selection.blockIds.size == 1 -> "[${selection.blockIds.first().value}] · "
                else -> ""
            }
            Text(
                text = "${spanLabel}“${selection.selectedText.take(44)}${if (selection.selectedText.length > 44) "…" else ""}”",
                color = palette.ink3,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FootnotePopoverCard(
    detail: FootnoteDetail,
    onJumpFullNote: () -> Unit,
    onAskAi: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    BanReadSurfaceCard(
        modifier = modifier,
        highlighted = true,
        padding = PaddingValues(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "原注 ${detail.link.marker} · 原地查看",
                color = palette.cinnabar,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp,
            )
            IconButton(onClick = onDismiss, modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "关闭脚注",
                    tint = palette.ink3,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .heightIn(max = 220.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = detail.fullNoteText,
                color = palette.ink,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            if (detail.targetChapterTitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "出处：${detail.targetChapterTitle}",
                    color = palette.ink3,
                    fontSize = 11.sp,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactActionButton(
                label = "跳转原注",
                onClick = onJumpFullNote,
                modifier = Modifier.weight(1f),
            )
            CompactActionButton(
                label = "AI 延伸解释",
                primary = true,
                onClick = onAskAi,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SelectionNoteDialog(
    excerpt: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    initialText: String = "",
    title: String = "添加阅读笔记",
    allowBlank: Boolean = false,
) {
    val palette = BanReadTheme.palette
    var noteText by remember(initialText) { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = { Text(title, color = palette.ink, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier.imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "摘录：“${excerpt.take(80)}${if (excerpt.length > 80) "…" else ""}”",
                    color = palette.ink3,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("笔记内容") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(noteText) },
                enabled = allowBlank || noteText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.cinnabar,
                    contentColor = palette.onAccent,
                ),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = palette.ink2)
            }
        },
    )
}

private fun shareAnnotationsMarkdown(
    context: Context,
    markdown: String,
    onFallbackCopied: () -> Unit,
) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, markdown)
    }
    val shared = runCatching {
        context.startActivity(Intent.createChooser(sendIntent, "导出批注"))
    }.isSuccess
    if (shared) return
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("banread_annotations", markdown))
    }
    onFallbackCopied()
}

private fun anchorSnippetOf(anchor: ReadingAnchor): String = when (anchor) {
    is ReadingAnchor.BlockOffset -> anchor.snippet
    is ReadingAnchor.ReflowCfi -> anchor.textQuote.exact
    is ReadingAnchor.PdfPage -> ""
}
