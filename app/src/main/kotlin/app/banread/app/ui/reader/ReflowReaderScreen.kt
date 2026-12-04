package app.banread.app.ui.reader

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import app.banread.model.FootnoteDetail
import app.banread.model.ReadingAnchor
import app.banread.model.ToolId
import app.banread.reader.FoliateWebAdapter
import app.banread.reader.TextSelectionEvent
import kotlin.math.hypot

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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.paperReading),
    ) {
        val readerWebViewRef = remember { java.util.concurrent.atomic.AtomicReference<WebView?>(null) }
        val currentViewModel by rememberUpdatedState(viewModel)
        val tapListener = remember(context) {
            val tapSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            ReaderTapZoneTouchListener(
                tapSlopPx = tapSlop,
                hasOverlayActive = {
                    val curState = currentViewModel.uiState.value
                    curState.activeSelection != null ||
                        curState.activeFootnote != null ||
                        curState.activeSheet != ReaderSheet.NONE
                },
                onPrevPage = { currentViewModel.onPrevPage() },
                onNextPage = { currentViewModel.onNextPage() },
                onTapCenterZone = { currentViewModel.onTapCenterZone() },
                overlayTouchedSince = { foliateWebAdapter.overlayTouchedSince(it) },
            )
        }
        DisposableEffect(tapListener) {
            onDispose {
                readerWebViewRef.get()?.let(tapListener::cancelPendingPageTurns)
            }
        }
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(top = 30.dp, bottom = 64.dp),
            factory = { ctx ->
                val webView = foliateWebAdapter.acquireWebView(ctx)
                webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                webView.setOnTouchListener(tapListener)
                readerWebViewRef.set(webView)
                currentViewModel.onWebViewAttached(System.identityHashCode(webView))
                webView
            },
            update = { webView ->
                webView.setOnTouchListener(tapListener)
            },
            onRelease = {
                readerWebViewRef.getAndSet(null)?.let { webView ->
                    tapListener.cancelPendingPageTurns(webView)
                    foliateWebAdapter.releaseToPool(webView)
                }
            },
        )

        if (!state.hudVisible) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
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
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(end = 14.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val fabBg = when {
                    companionRunningCount > 0 -> palette.indigo
                    companionHasUnreadDone -> palette.pine
                    else -> palette.cinnabar
                }
                val fabFg = when {
                    companionRunningCount > 0 -> palette.onIndigo
                    companionHasUnreadDone -> palette.onPine
                    else -> palette.onAccent
                }
                val fabText = when {
                    companionRunningCount > 0 -> "伴读生成中 ($companionRunningCount)"
                    companionHasUnreadDone -> "已生成 · 查看"
                    else -> "伴读"
                }
                Surface(
                    modifier = Modifier.clickable {
                        val ord = state.sessionState.currentCursor?.ordinal
                            ?: app.banread.model.ChapterOrdinal(1)
                        viewModel.setActiveHighlightBlock(null)
                        onOpenCompanion(ord, null, "", null, emptyList())
                    },
                    color = fabBg,
                    shape = RoundedCornerShape(999.dp),
                    shadowElevation = if (palette.isEink) 0.dp else 4.dp,
                    border = if (palette.isEink) BorderStroke(1.dp, Color.Black) else null,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (companionRunningCount > 0 && !palette.isEink) {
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
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(start = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (state.preFootnoteReturnAnchor != null) {
                Surface(
                    modifier = Modifier.clickable { viewModel.returnToPreFootnoteLocation() },
                    color = palette.pine,
                    shape = RoundedCornerShape(999.dp),
                    shadowElevation = if (palette.isEink) 0.dp else 3.dp,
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
                        val ord = state.sessionState.currentCursor?.ordinal
                            ?: app.banread.model.ChapterOrdinal(1)
                        onOpenCompanion(ord, null, "", null, emptyList())
                    },
                    color = palette.indigo,
                    shape = RoundedCornerShape(999.dp),
                    shadowElevation = if (palette.isEink) 0.dp else 3.dp,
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
                onHighlightColor = viewModel::highlightSelection,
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
                },
                onDismiss = viewModel::clearSelection,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 48.dp, start = 12.dp, end = 12.dp),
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

        AnimatedVisibility(
            visible = state.hudVisible,
            enter = fadeIn(animationSpec = palette.tweenSpec()),
            exit = fadeOut(animationSpec = palette.tweenSpec()),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ReaderTopHud(
                title = state.currentChapterTitle.ifBlank { state.bookTitle },
                onBack = onBackToDetail,
            )
        }

        val sheetFraction = state.activeSheet.panelHeightFraction()
        AnimatedVisibility(
            visible = state.hudVisible,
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
                        onClose = viewModel::dismissSheet,
                        modifier = Modifier.weight(1f),
                    )
                    ReaderSheet.THEME -> ThemeSheet(
                        state = state,
                        onSelectTheme = viewModel::applyTheme,
                        onClose = viewModel::dismissSheet,
                        modifier = Modifier.weight(1f),
                    )
                    ReaderSheet.MORE -> MoreSheet(
                        state = state,
                        onUpdateTypography = viewModel::updateTypography,
                        onSelectPagination = viewModel::setPaginationMode,
                        onToggleVolumeTurn = viewModel::setVolumeKeyPageTurn,
                        onPickCustomFont = {
                            fontPickerLauncher.launch(arrayOf("font/*", "application/octet-stream", "*/*"))
                        },
                        onClose = viewModel::dismissSheet,
                        modifier = Modifier.weight(1f),
                    )
                    ReaderSheet.NONE, ReaderSheet.TOC -> Unit
                }
                ReaderBottomHud(
                    activeSheet = state.activeSheet,
                    onBackToToc = {
                        viewModel.dismissSheet()
                        onBackToDetail()
                    },
                    onToggleTypography = viewModel::toggleTypographySheet,
                    onToggleTheme = viewModel::toggleThemeSheet,
                    onToggleMore = viewModel::toggleMoreSheet,
                    onOpenCompanion = {
                        val ord = state.sessionState.currentCursor?.ordinal
                            ?: app.banread.model.ChapterOrdinal(1)
                        viewModel.setActiveHighlightBlock(null)
                        onOpenCompanion(ord, null, "", null, emptyList())
                    },
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(bottom = 68.dp),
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
}

@Composable
private fun ReaderTopHud(
    title: String,
    onBack: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.surface.copy(alpha = 0.96f),
        shadowElevation = if (palette.isEink) 0.dp else 3.dp,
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
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回目录",
                        tint = palette.ink,
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = title,
                    color = palette.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
        }
    }
}

@Composable
private fun ReaderBottomHud(
    activeSheet: ReaderSheet,
    onBackToToc: () -> Unit,
    onToggleTypography: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleMore: () -> Unit,
    onOpenCompanion: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.surface.copy(alpha = 0.96f),
        shadowElevation = if (palette.isEink) 0.dp else 4.dp,
    ) {
        Column {
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactActionButton(label = "目录", onClick = onBackToToc)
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
                    primary = true,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionFloatingActionBar(
    selection: TextSelectionEvent,
    onHighlightColor: (String) -> Unit,
    onNoteClick: () -> Unit,
    onAiAction: (ToolId) -> Unit,
    onCopyClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    val colors = listOf(
        "YELLOW" to Color(0xFFFDE047),
        "GREEN" to Color(0xFF86EFAC),
        "BLUE" to Color(0xFF93C5FD),
        "PINK" to Color(0xFFF9A8D4),
        "PURPLE" to Color(0xFFD8B4FE),
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(palette.borderWidth, palette.lineStrong),
        shadowElevation = if (palette.isEink) 0.dp else 6.dp,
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
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    colors.forEach { (token, swatch) ->
                        val colorLabel = when (token) {
                            "YELLOW" -> "黄色高亮"
                            "GREEN" -> "绿色高亮"
                            "BLUE" -> "蓝色高亮"
                            "PINK" -> "粉色高亮"
                            else -> "紫色高亮"
                        }
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClickLabel = colorLabel) { onHighlightColor(token) }
                                .semantics { contentDescription = colorLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(1.dp, palette.ink3, CircleShape),
                            )
                        }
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
                    text = "关联",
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
) {
    val palette = BanReadTheme.palette
    var noteText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = { Text("添加阅读笔记", color = palette.ink, style = MaterialTheme.typography.titleMedium) },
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
                enabled = noteText.isNotBlank(),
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

internal class ReaderTapZoneTouchListener(
    private val tapSlopPx: Float,
    private val hasOverlayActive: () -> Boolean,
    private val onPrevPage: () -> Unit,
    private val onNextPage: () -> Unit,
    private val onTapCenterZone: () -> Unit,
    private val overlayTouchedSince: (Long) -> Boolean = { false },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val tapTimeoutMs: Long = 300L,
    private val overlayGuardMs: Long = 120L,
) : View.OnTouchListener {
    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private val pendingPageTurns = mutableSetOf<Runnable>()

    fun cancelPendingPageTurns(view: View) {
        val pending = pendingPageTurns.toList()
        pendingPageTurns.clear()
        pending.forEach { view.removeCallbacks(it) }
    }

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downTimeMs = clockMs()
            }
            MotionEvent.ACTION_UP -> {
                val dt = clockMs() - downTimeMs
                val dist = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                if (dt <= tapTimeoutMs && dist <= tapSlopPx && view.width > 0 && view.height > 0) {
                    val hitType = (view as? WebView)?.hitTestResult?.type
                    if (hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                        hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                    ) {
                        return false
                    }
                    if (hasOverlayActive()) {
                        onTapCenterZone()
                        return false
                    }
                    // 落在阅读器自绘浮层（钉住 chip 等）上的点击交给 WebView，不再当作翻页热区。
                    if (overlayTouchedSince(downTimeMs)) return false
                    val nx = event.x / view.width.toFloat()
                    val ny = event.y / view.height.toFloat()
                    val pageTurn: () -> Unit = when {
                        nx < 0.30f || (ny > 0.66f && nx < 0.42f) -> onPrevPage
                        nx > 0.70f || (ny > 0.66f && nx > 0.58f) -> onNextPage
                        else -> {
                            onTapCenterZone()
                            return false
                        }
                    }
                    // 翻页留一个很短的窗口：JS 的 touchstart 通常早于 ACTION_UP，但桥线程偶尔晚一步，
                    // 这期间上报了浮层触摸就作废本次翻页，避免 chip 点击既开伴读又翻页。
                    // 取快照：窗口内新的 ACTION_DOWN 会改写 downTimeMs，不能污染本次判定。
                    val downTimeAtUpMs = downTimeMs
                    val runnable = object : Runnable {
                        override fun run() {
                            if (!pendingPageTurns.remove(this)) return
                            if (!view.isAttachedToWindow) return
                            if (hasOverlayActive()) return
                            if (!overlayTouchedSince(downTimeAtUpMs)) pageTurn()
                        }
                    }
                    pendingPageTurns.add(runnable)
                    if (!view.postDelayed(runnable, overlayGuardMs)) {
                        pendingPageTurns.remove(runnable)
                    }
                }
            }
        }
        return false
    }
}
