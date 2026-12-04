@file:OptIn(ExperimentalLayoutApi::class)

package app.banread.app.ui.companion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import app.banread.app.reader.VizHostController
import app.banread.app.ui.common.userFacingFailureText
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.ClickableBlockMarkdownText
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.PerspectivePickerDialog
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.formatProfileBadge
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.AppFailure
import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.DesktopCompanionNote
import app.banread.model.ExtItem
import app.banread.model.Provenance
import app.banread.model.ReaderTheme
import app.banread.model.ToolId
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompanionSheetOverlay(
    viewModel: CompanionViewModel,
    vizHostController: VizHostController,
    onOpenProviderConfig: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(palette.readerTheme) {
        viewModel.setTheme(palette.readerTheme)
    }

    DisposableEffect(viewModel, vizHostController) {
        viewModel.bindVizHost()
        onDispose {}
    }

    if (state.detent == CompanionDetent.CLOSED) return

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        val density = LocalDensity.current
        val configuration = LocalConfiguration.current
        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val totalHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val maxSheetHeightDp = maxHeight
        val fullFraction = CompanionArtifactFormatter.detentFraction(CompanionDetent.FULL, isLandscape)
        val maxSheetPx = totalHeightPx * fullFraction
        val dismissThresholdPx = with(density) { 64.dp.toPx() }

        var isDragging by remember { mutableStateOf(false) }
        var dragDeltaPx by remember { mutableFloatStateOf(0f) }
        var dragHeightPx by remember {
            mutableFloatStateOf(
                totalHeightPx * CompanionArtifactFormatter.detentFraction(CompanionDetent.HALF, isLandscape),
            )
        }

        LaunchedEffect(state.detent, totalHeightPx, isLandscape) {
            if (!isDragging) {
                dragHeightPx = totalHeightPx *
                    CompanionArtifactFormatter.detentFraction(state.detent, isLandscape)
                dragDeltaPx = 0f
            }
        }

        val targetHeightPx = if (isDragging) {
            dragHeightPx
        } else {
            totalHeightPx * CompanionArtifactFormatter.detentFraction(state.detent, isLandscape)
        }
        val targetDp = with(density) { targetHeightPx.coerceIn(0f, maxSheetPx).toDp() }
        val animatedHeightDp by animateDpAsState(
            targetValue = targetDp,
            animationSpec = if (palette.isEink) snap() else palette.tweenSpec(),
            label = "companion_sheet_height",
        )
        val sheetHeightDp = if (isDragging) targetDp else animatedHeightDp

        if (state.detent != CompanionDetent.PEEK) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (palette.isEink) 0.10f else 0.22f))
                    .clickable { viewModel.setDetent(CompanionDetent.PEEK) },
            )
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(sheetHeightDp)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
            color = palette.paper,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            border = BorderStroke(palette.borderWidth, palette.lineStrong),
            shadowElevation = if (palette.isEink) 0.dp else 10.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                CompanionDragHandleHeader(
                    state = state,
                    isLandscape = isLandscape,
                    onDragStart = {
                        isDragging = true
                        dragDeltaPx = 0f
                        dragHeightPx = totalHeightPx *
                            CompanionArtifactFormatter.detentFraction(state.detent, isLandscape)
                    },
                    onDragDelta = { dy ->
                        dragDeltaPx += dy
                        dragHeightPx = (dragHeightPx - dy).coerceIn(0f, maxSheetPx)
                    },
                    onDragEnd = {
                        isDragging = false
                        val next = CompanionArtifactFormatter.snapCompanionDetent(
                            ratio = dragHeightPx / totalHeightPx,
                            startDetent = state.detent,
                            dragDeltaPx = dragDeltaPx,
                            dismissThresholdPx = dismissThresholdPx,
                            isLandscape = isLandscape,
                        )
                        dragDeltaPx = 0f
                        viewModel.setDetent(next)
                    },
                    onPerspectiveClick = viewModel::openPerspectivePicker,
                    onSnapClick = viewModel::setDetent,
                    onCloseClick = { viewModel.setDetent(CompanionDetent.CLOSED) },
                )

                if (state.detent != CompanionDetent.PEEK) {
                    if (state.scopeChoice == CompanionScopeChoice.SELECTION && state.selectedText.isNotBlank()) {
                        CompanionSelectionBanner(
                            state = state,
                            onSelectChapter = { viewModel.selectScope(CompanionScopeChoice.CHAPTER) },
                            onJumpToBlock = viewModel::jumpToBlock,
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CompanionToolMatrix(
                            tools = state.tools,
                            activeToolId = state.activeToolId,
                            greenToolIds = state.readyToolIds + state.cachedToolIds,
                            runningToolIds = state.runningToolIds,
                            onSelectTool = { viewModel.selectTool(it) },
                        )

                        CompanionStageBody(
                            state = state,
                            vizHostController = vizHostController,
                            sheetMaxHeightDp = maxSheetHeightDp,
                            onJumpToBlock = viewModel::jumpToBlock,
                            onOpenFullscreen = { viewModel.setFullscreenVizOpen(true) },
                            onStartTool = { viewModel.startActiveTool(forceRefresh = false) },
                            onPauseTool = viewModel::pauseActiveTool,
                            onBackgroundRun = { viewModel.setDetent(CompanionDetent.PEEK) },
                            onRetryTool = { viewModel.startActiveTool(forceRefresh = true) },
                            onSwitchToSelection = { viewModel.selectScope(CompanionScopeChoice.SELECTION) },
                            onOpenProviderConfig = onOpenProviderConfig,
                            onTogglePin = viewModel::toggleActiveArtifactPin,
                            onSaveNote = viewModel::saveActiveArtifactAsNote,
                            onExport = {
                                scope.launch {
                                    val ok = exportActiveArtifact(
                                        context = context,
                                        vizHostController = vizHostController,
                                        artifact = state.activeArtifact,
                                        theme = palette.readerTheme,
                                    )
                                    viewModel.showToast(
                                        if (ok) "已导出，正在打开分享面板" else "导出失败，请稍后重试",
                                    )
                                }
                            },
                            onToggleChecklistItem = viewModel::toggleChecklistItem,
                        )

                        if (state.qaThreads.isNotEmpty() || state.qaMessages.isNotEmpty()) {
                            QaThreadSelector(
                                threads = state.qaThreads,
                                activeThreadId = state.activeQaThreadId,
                                onSelectThread = viewModel::selectQaThread,
                                onDeleteThread = viewModel::deleteQaThread,
                                onNewThread = viewModel::startNewQaThread,
                            )
                        }

                        state.qaMessages.forEach { msg ->
                            QaTurnCard(
                                message = msg,
                                onJumpToBlock = viewModel::jumpToBlock,
                                onCopy = {
                                    copyToClipboard(context, msg.answerMarkdown)
                                    viewModel.showToast("已复制回答")
                                },
                                onSaveNote = { viewModel.saveQaAnswerAsNote(msg.answerMarkdown) },
                            )
                        }

                    }

                    CompanionQaInputBar(
                        state = state,
                        activeToolLabel = state.tools.firstOrNull { it.toolId == state.activeToolId }?.label,
                        onSubmit = viewModel::askFollowUp,
                        onStop = viewModel::stopFollowUp,
                        onClearContext = viewModel::clearAttachedContext,
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .clickable { viewModel.setDetent(CompanionDetent.HALF) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "第 ${state.currentChapterOrdinal.value} 章 · " +
                                "${(state.readyToolIds + state.cachedToolIds).size}/${state.tools.size} 项已就绪",
                            color = palette.ink2,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "展开 ↑",
                            color = palette.cinnabar,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        CompanionToastBanner(
            message = state.toastMessage,
            onDismiss = viewModel::clearToast,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }

    if (state.showPerspectivePicker && state.activeProfile != null) {
        PerspectivePickerDialog(
            profiles = state.allProfiles,
            currentProfileId = state.activeProfile!!.readType,
            currentSubKind = state.literatureSubKind,
            literatureSubKindHints = state.literatureSubKindHints,
            onSelect = { pId, sub -> viewModel.switchPerspective(pId, sub) },
            onDismiss = viewModel::closePerspectivePicker,
        )
    }

    if (state.isFullscreenVizOpen) {
        FullscreenVizDialog(
            title = state.activeArtifact?.caption ?: "全屏图解",
            vizHostController = vizHostController,
            onDismiss = { viewModel.setFullscreenVizOpen(false) },
        )
    }
}

@Composable
private fun CompanionToastBanner(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    if (message == null) {
        return
    }
    LaunchedEffect(message) {
        delay(3_500)
        onDismiss()
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.ink,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = message,
                color = palette.paper,
                fontSize = 12.5.sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "关闭提示",
                    tint = palette.paper,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun CompanionDragHandleHeader(
    state: CompanionUiState,
    isLandscape: Boolean,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onPerspectiveClick: () -> Unit,
    onSnapClick: (CompanionDetent) -> Unit,
    onCloseClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val profile = state.activeProfile
    val badgeLabel = if (profile != null) {
        formatProfileBadge(profile.name, profile.readType, state.literatureSubKind)
    } else {
        "伴读"
    }
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragDelta by rememberUpdatedState(onDragDelta)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.paper)
            .pointerInput(isLandscape) {
                detectVerticalDragGestures(
                    onDragStart = { latestOnDragStart() },
                    onVerticalDrag = { _, dragAmount -> latestOnDragDelta(dragAmount) },
                    onDragEnd = { latestOnDragEnd() },
                    onDragCancel = { latestOnDragEnd() },
                )
            }
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .width(34.dp)
                .height(3.5.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(palette.lineStrong),
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onPerspectiveClick)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = badgeLabel,
                        color = palette.ink,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "视角",
                        color = palette.ink3,
                        fontSize = 11.sp,
                    )
                }
                Surface(
                    color = palette.surfaceSubtle,
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = "第 ${state.currentChapterOrdinal.value} 章",
                        color = palette.ink3,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Surface(
                    color = palette.surfaceSubtle,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        listOf(
                            CompanionDetent.PEEK to if (isLandscape) "收起 32%" else "收起 20%",
                            CompanionDetent.HALF to if (isLandscape) "半屏 74%" else "半屏 60%",
                            CompanionDetent.FULL to if (isLandscape) "全屏 95%" else "全屏 92%",
                        ).forEach { (detent, label) ->
                            val active = state.detent == detent
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (active) palette.surface else Color.Transparent)
                                    .clickable { onSnapClick(detent) }
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) palette.ink else palette.ink3,
                                    fontSize = 10.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                IconButton(
                    onClick = onCloseClick,
                    modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "收起伴读抽屉",
                        tint = palette.ink3,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CompanionSelectionBanner(
    state: CompanionUiState,
    onSelectChapter: () -> Unit,
    onJumpToBlock: (BlockId) -> Unit,
) {
    val palette = BanReadTheme.palette
    val blockLabel = when {
        state.selectedBlockIds.size > 1 ->
            "跨 ${state.selectedBlockIds.size} 段 [${state.selectedBlockIds.first().value}–${state.selectedBlockIds.last().value}]"
        state.selectedBlockIds.size == 1 -> "[${state.selectedBlockIds.first().value}]"
        else -> "所选内容"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.surfaceSubtle)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "选文精读 · $blockLabel（${state.selectedText.length} 字）",
                color = palette.indigo,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val primaryBlock = state.selectedBlockIds.firstOrNull()
                if (primaryBlock != null) {
                    SingleLinePill(
                        text = "定位原文",
                        containerColor = palette.surface,
                        contentColor = palette.indigo,
                        borderColor = palette.indigo,
                        onClick = { onJumpToBlock(primaryBlock) },
                    )
                }
                SingleLinePill(
                    text = "切到章节",
                    containerColor = palette.surface,
                    contentColor = palette.ink2,
                    borderColor = palette.lineStrong,
                    onClick = onSelectChapter,
                )
            }
        }
        Text(
            text = "“${state.selectedText.take(160)}${if (state.selectedText.length > 160) "…" else ""}”",
            color = palette.ink2,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompanionToolMatrix(
    tools: List<CompanionToolItem>,
    activeToolId: ToolId,
    greenToolIds: Set<ToolId>,
    runningToolIds: Set<ToolId>,
    onSelectTool: (ToolId) -> Unit,
) {
    val palette = BanReadTheme.palette
    val columns = 3
    val rows = tools.chunked(columns)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowItems.forEach { tool ->
                    val selected = tool.toolId == activeToolId
                    val isReady = tool.toolId in greenToolIds
                    val isRunning = tool.toolId in runningToolIds
                    val bgColor = if (selected) palette.ink else palette.surface
                    val fgColor = if (selected) palette.surface else palette.ink
                    val borderColor = when {
                        selected -> palette.ink
                        isReady -> palette.pine.copy(alpha = 0.45f)
                        else -> palette.line
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp)
                            .clickable { onSelectTool(tool.toolId) },
                        color = bgColor,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(palette.borderWidth, borderColor),
                        shadowElevation = 0.dp,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp, vertical = 7.dp),
                        ) {
                            if (isReady || isRunning) {
                                val dotColor = when {
                                    isRunning -> palette.amber
                                    selected && palette.isEink -> Color.White
                                    selected -> Color(0xFF6EE7B7)
                                    else -> palette.pine
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            }
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = toolIcon(tool.toolId.raw),
                                    contentDescription = null,
                                    tint = if (selected) fgColor else if (isReady) palette.pine else palette.ink2,
                                    modifier = Modifier.size(17.dp),
                                )
                                Text(
                                    text = tool.label,
                                    color = fgColor,
                                    fontSize = 10.8.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    lineHeight = 13.5.sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                repeat(columns - rowItems.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

private fun toolIcon(toolId: String): ImageVector = when (toolId) {
    "chapter_map" -> BanReadIcons.ListBullet
    "causal_loop", "historical_causality", "system_flow", "flow_swimlane" -> BanReadIcons.GraphNodes
    "concept_matrix", "element_matrix", "quadrant_matrix", "term_contrast" -> BanReadIcons.MatrixGrid
    "metric_chart", "sensitivity_chart", "tension_curve", "parallel_timeline" -> BanReadIcons.TrendChart
    "relation_graph", "power_hierarchy", "lineage_dag", "derivation_dag", "argument_map", "decision_tree" ->
        BanReadIcons.GraphNodes
    "spatial_route" -> BanReadIcons.LinkArrow
    "method_audit", "boundary_check", "counterexample_lab", "critique" -> BanReadIcons.ShieldAudit
    "actor_incentives", "sparring_dossier", "compare_context" -> BanReadIcons.ShieldAudit
    "checklist", "historical_dossier", "concept_glossary", "craft_notes" -> BanReadIcons.ListBullet
    "explain", "translate", "ask" -> BanReadIcons.Sparkles
    else -> BanReadIcons.ListBullet
}

@Composable
private fun CompanionStageBody(
    state: CompanionUiState,
    vizHostController: VizHostController,
    sheetMaxHeightDp: Dp,
    onJumpToBlock: (BlockId) -> Unit,
    onOpenFullscreen: () -> Unit,
    onStartTool: () -> Unit,
    onPauseTool: () -> Unit,
    onBackgroundRun: () -> Unit,
    onRetryTool: () -> Unit,
    onSwitchToSelection: () -> Unit,
    onOpenProviderConfig: () -> Unit,
    onTogglePin: () -> Unit,
    onSaveNote: () -> Unit,
    onExport: () -> Unit,
    onToggleChecklistItem: (Int, Int, String) -> Unit,
) {
    val palette = BanReadTheme.palette
    val vizMaxHeight = remember(sheetMaxHeightDp) {
        minOf(460.dp, (sheetMaxHeightDp * 0.52f).coerceAtLeast(240.dp))
    }
    val vizViewportHeight = remember(state.vizContentHeightDp, vizMaxHeight) {
        val reported = state.vizContentHeightDp
        val base = if (reported <= 0) 280.dp else reported.dp
        base.coerceIn(200.dp, vizMaxHeight)
    }

    if (state.streamingThinking.isNotBlank()) {
        ThinkingCollapsibleCard(thinkingText = state.streamingThinking)
    }

    val failure = state.toolFailure
    if (failure != null) {
        BanReadSurfaceCard {
            Text(
                text = "生成未完成",
                color = palette.danger,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = userFacingFailureText(failure, "伴读生成未完成，请重试"),
                color = palette.ink2,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactActionButton(label = "重试", onClick = onRetryTool)
                if (failure is AppFailure.ProviderAuthOrQuota) {
                    CompactActionButton(label = "前往配置模型", onClick = onOpenProviderConfig)
                }
            }
        }
        return
    }

    if (state.isRunningTool) {
        RunningToolCard(
            state = state,
            palette = palette,
            onPauseTool = onPauseTool,
            onBackgroundRun = onBackgroundRun,
        )
        return
    }

    if (state.isPausedTool) {
        BanReadSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "已暂停",
                    color = palette.amber,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                )
                SingleLinePill(
                    text = "重新生成",
                    containerColor = palette.cinnabar,
                    contentColor = palette.onAccent,
                    borderColor = palette.cinnabar,
                    onClick = onRetryTool,
                    leadingIcon = BanReadIcons.Sparkles,
                )
            }
            if (state.streamingMarkdown.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                ClickableBlockMarkdownText(
                    markdown = state.streamingMarkdown,
                    onBlockJump = onJumpToBlock,
                )
            }
        }
        return
    }

    val artifact = state.activeArtifact
    if (artifact == null) {
        if (state.activeToolId.raw == "ask") {
            BanReadSurfaceCard {
                Text(
                    text = "在下方输入框直接追问；回答按章隔离保存",
                    color = palette.ink2,
                    fontSize = 12.5.sp,
                )
            }
            if (state.desktopNotes.isNotEmpty()) {
                DesktopNotesCard(notes = state.desktopNotes, onJumpToBlock = onJumpToBlock)
            }
            return
        }
        val activeLabel = state.tools.firstOrNull { it.toolId == state.activeToolId }?.label ?: "伴读分析"
        BanReadSurfaceCard(padding = PaddingValues(horizontal = 16.dp, vertical = 22.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.surfaceSubtle),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = toolIcon(state.activeToolId.raw),
                        contentDescription = null,
                        tint = palette.ink2,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Text(
                    text = activeLabel,
                    color = palette.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        modifier = Modifier.clickable(onClick = onStartTool),
                        color = palette.cinnabar,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = BanReadIcons.Sparkles,
                                contentDescription = null,
                                tint = palette.onAccent,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "开始生成",
                                color = palette.onAccent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (state.selectedText.isNotBlank() && state.scopeChoice != CompanionScopeChoice.SELECTION) {
                        SingleLinePill(
                            text = "切到选文",
                            containerColor = palette.surfaceSubtle,
                            contentColor = palette.indigo,
                            borderColor = palette.lineStrong,
                            onClick = onSwitchToSelection,
                        )
                    }
                }
            }
        }
        if (state.desktopNotes.isNotEmpty()) {
            DesktopNotesCard(notes = state.desktopNotes, onJumpToBlock = onJumpToBlock)
        }
        return
    }

    if (state.isActiveArtifactStale) {
        StaleCacheBanner(onRetryTool = onRetryTool)
    }

    when (artifact) {
        is AuditedArtifact.StructuredDiagram,
        is AuditedArtifact.FallbackList,
        -> {
            BanReadSurfaceCard(padding = PaddingValues(10.dp)) {
                ArtifactHeader(
                    caption = artifact.caption,
                    state = state,
                    onTogglePin = onTogglePin,
                    onExport = onExport,
                    onSaveNote = onSaveNote,
                    onRetryTool = onRetryTool,
                )
                if (artifact.readingNote.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = artifact.readingNote,
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (!state.isFullscreenVizOpen) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(vizViewportHeight)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, palette.line, RoundedCornerShape(8.dp)),
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                FrameLayout(ctx).apply {
                                    val wv = vizHostController.acquireWebView(ctx)
                                    addView(
                                        wv,
                                        ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                        ),
                                    )
                                }
                            },
                            onRelease = { container ->
                                if (container.childCount > 0) {
                                    vizHostController.detachWebView()
                                }
                            },
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (vizViewportHeight >= vizMaxHeight) {
                            Text(
                                text = "内容较长，可在容器内滚动",
                                color = palette.ink3,
                                fontSize = 10.5.sp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        SingleLinePill(
                            text = "全屏",
                            containerColor = palette.cinnabarSoft,
                            contentColor = palette.cinnabar,
                            borderColor = palette.cinnabar,
                            onClick = onOpenFullscreen,
                        )
                    }
                }
                if (artifact.summary.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    ClickableBlockMarkdownText(
                        markdown = artifact.summary,
                        onBlockJump = onJumpToBlock,
                    )
                }
            }
        }

        is AuditedArtifact.ExtensionDossier -> {
            ExtensionDossierCard(
                artifact = artifact,
                state = state,
                onJumpToBlock = onJumpToBlock,
                onRetry = onRetryTool,
                onTogglePin = onTogglePin,
                onExport = onExport,
                onSaveNote = onSaveNote,
                onToggleChecklistItem = onToggleChecklistItem,
            )
        }

        is AuditedArtifact.MarkdownReadCard -> {
            BanReadSurfaceCard {
                ArtifactHeader(
                    caption = artifact.caption,
                    state = state,
                    onTogglePin = onTogglePin,
                    onExport = onExport,
                    onSaveNote = onSaveNote,
                    onRetryTool = onRetryTool,
                )
                if (artifact.readingNote.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = artifact.readingNote,
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                    )
                }
                Spacer(Modifier.height(8.dp))
                ClickableBlockMarkdownText(
                    markdown = artifact.markdown,
                    onBlockJump = onJumpToBlock,
                )
            }
        }
    }

    if (state.desktopNotes.isNotEmpty()) {
        DesktopNotesCard(notes = state.desktopNotes, onJumpToBlock = onJumpToBlock)
    }
}

@Composable
private fun RunningToolCard(
    state: CompanionUiState,
    palette: app.banread.app.ui.theme.BanReadPalette,
    onPauseTool: () -> Unit,
    onBackgroundRun: () -> Unit,
) {
    val activeLabel = state.tools.firstOrNull { it.toolId == state.activeToolId }?.label ?: "伴读分析"
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.isRunningTool, state.activeWaitingStartedAtMs) {
        while (state.isRunningTool) {
            nowMs = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val startedAt = state.activeWaitingStartedAtMs
    val elapsedSeconds = if (startedAt == null) 0L else ((nowMs - startedAt) / 1000L).coerceAtLeast(0L)
    val estimate = state.activeTokenEstimate
    val estimateLabel = CompanionArtifactFormatter.formatTokenEstimateLabel(estimate)
    val overContextWindow = estimate != null && !estimate.withinContextWindow

    BanReadSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = palette.cinnabar,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "正在生成「$activeLabel」…",
                        color = palette.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "已用时 ${elapsedSeconds}s",
                            color = palette.ink3,
                            fontSize = 10.5.sp,
                        )
                        if (estimateLabel != null) {
                            Text(
                                text = estimateLabel,
                                color = if (overContextWindow) palette.danger else palette.ink3,
                                fontSize = 10.5.sp,
                            )
                        }
                    }
                    if (overContextWindow) {
                        Text(
                            text = "预估超出当前模型上下文窗口，可能被截断",
                            color = palette.danger,
                            fontSize = 10.5.sp,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SingleLinePill(
                    text = "⏸ 暂停",
                    containerColor = palette.amberSoft,
                    contentColor = palette.amber,
                    borderColor = palette.amber,
                    onClick = onPauseTool,
                )
                SingleLinePill(
                    text = "后台",
                    containerColor = palette.surfaceSubtle,
                    contentColor = palette.ink2,
                    borderColor = palette.lineStrong,
                    onClick = onBackgroundRun,
                )
            }
        }
        if (state.streamingMarkdown.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            ClickableBlockMarkdownText(
                markdown = state.streamingMarkdown,
                onBlockJump = {},
            )
        }
    }
}

@Composable
private fun StaleCacheBanner(onRetryTool: () -> Unit) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.amberSoft,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, palette.amber),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "章节正文已更新，当前为历史缓存快照",
                color = palette.ink,
                fontSize = 11.5.sp,
                modifier = Modifier.weight(1f),
            )
            SingleLinePill(
                text = "重新生成",
                containerColor = palette.surface,
                contentColor = palette.cinnabar,
                borderColor = palette.cinnabar,
                onClick = onRetryTool,
            )
        }
    }
}

@Composable
private fun ArtifactHeader(
    caption: String,
    state: CompanionUiState,
    onTogglePin: () -> Unit,
    onExport: () -> Unit,
    onSaveNote: () -> Unit,
    onRetryTool: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = caption,
                color = palette.ink,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state.activeArtifactTokenCost > 0L) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${CompanionArtifactFormatter.formatTokenCount(state.activeArtifactTokenCost)} tokens",
                    color = palette.ink3,
                    fontSize = 10.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SingleLinePill(
                text = if (state.isActiveArtifactPinned) "已置顶" else "置顶防清理",
                containerColor = if (state.isActiveArtifactPinned) palette.pineSoft else palette.surfaceSubtle,
                contentColor = if (state.isActiveArtifactPinned) palette.pine else palette.ink2,
                borderColor = if (state.isActiveArtifactPinned) palette.pine else palette.lineStrong,
                onClick = onTogglePin,
            )
            SingleLinePill(
                text = "导出",
                containerColor = palette.surfaceSubtle,
                contentColor = palette.ink2,
                borderColor = palette.line,
                onClick = onExport,
            )
            SingleLinePill(
                text = "存为笔记",
                containerColor = palette.surfaceSubtle,
                contentColor = palette.ink2,
                borderColor = palette.line,
                onClick = onSaveNote,
            )
            SingleLinePill(
                text = "重新生成",
                containerColor = palette.surfaceSubtle,
                contentColor = palette.ink2,
                borderColor = palette.line,
                onClick = onRetryTool,
            )
        }
    }
}

@Composable
private fun ThinkingCollapsibleCard(thinkingText: String) {
    val palette = BanReadTheme.palette
    var expanded by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded },
        color = palette.surfaceSubtle,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, palette.line),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "思考过程",
                    color = palette.ink2,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起思考" else "展开思考",
                    tint = palette.ink3,
                    modifier = Modifier.size(16.dp),
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = palette.tweenSpec()),
                exit = shrinkVertically(animationSpec = palette.tweenSpec()),
            ) {
                Text(
                    text = thinkingText,
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun ExtensionDossierCard(
    artifact: AuditedArtifact.ExtensionDossier,
    state: CompanionUiState,
    onJumpToBlock: (BlockId) -> Unit,
    onRetry: () -> Unit,
    onTogglePin: () -> Unit,
    onExport: () -> Unit,
    onSaveNote: () -> Unit,
    onToggleChecklistItem: (Int, Int, String) -> Unit,
) {
    val palette = BanReadTheme.palette
    val isChecklist = artifact.blueprint == "extension_checklist"
    val hasSections = artifact.sections.isNotEmpty()
    BanReadSurfaceCard {
        ArtifactHeader(
            caption = artifact.caption,
            state = state,
            onTogglePin = onTogglePin,
            onExport = onExport,
            onSaveNote = onSaveNote,
            onRetryTool = onRetry,
        )
        if (artifact.readingNote.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(text = artifact.readingNote, color = palette.ink3, fontSize = 11.5.sp)
        }
        if (artifact.summary.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(text = artifact.summary, color = palette.ink2, fontSize = 12.5.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.height(8.dp))

        if (hasSections) {
            artifact.sections.forEachIndexed { sectionIndex, section ->
                Text(
                    text = section.title,
                    color = palette.cinnabar,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp,
                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                )
                section.items.forEachIndexed { itemIndex, item ->
                    ExtItemRow(
                        item = item,
                        checkable = isChecklist,
                        onToggle = { onToggleChecklistItem(sectionIndex, itemIndex, item.title) },
                        onJumpToBlock = onJumpToBlock,
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        } else {
            artifact.items.forEachIndexed { itemIndex, item ->
                ExtItemRow(
                    item = item,
                    checkable = isChecklist,
                    onToggle = { onToggleChecklistItem(0, itemIndex, item.title) },
                    onJumpToBlock = onJumpToBlock,
                )
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtItemRow(
    item: ExtItem,
    checkable: Boolean,
    onToggle: () -> Unit,
    onJumpToBlock: (BlockId) -> Unit,
) {
    val palette = BanReadTheme.palette
    val checked = item.checked == true
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.paper,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, palette.line),
    ) {
        Column(
            modifier = Modifier.padding(9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (checkable) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onToggle() },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp, maxWidth = 48.dp, maxHeight = 48.dp),
                    )
                }
                val heading = item.title.ifBlank { item.text }
                if (heading.isNotBlank()) {
                    Text(
                        text = heading,
                        color = if (checked) palette.ink3 else palette.ink,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp,
                        textDecoration = if (checked) TextDecoration.LineThrough else null,
                        modifier = Modifier.weight(1f),
                    )
                }
                SingleLinePill(
                    text = "[${item.source.wireValue}]",
                    containerColor = if (item.source == Provenance.SOURCE_TEXT) palette.pineSoft else palette.amberSoft,
                    contentColor = if (item.source == Provenance.SOURCE_TEXT) palette.pine else palette.amber,
                    borderColor = if (item.source == Provenance.SOURCE_TEXT) palette.pine else palette.amber,
                )
            }
            val body = item.detail.ifBlank { item.body }
            if (body.isNotBlank()) {
                Text(
                    text = body,
                    color = if (checked) palette.ink3 else palette.ink2,
                    fontSize = 12.sp,
                    lineHeight = 17.5.sp,
                    textDecoration = if (checked) TextDecoration.LineThrough else null,
                )
            }
            val extraEntries = remember(item.extraFields) {
                item.extraFields.mapNotNull { (key, value) ->
                    val label = CompanionArtifactFormatter.extraFieldDisplayLabel(key)
                    if (label != null && value.isNotBlank()) label to value else null
                }
            }
            if (extraEntries.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    extraEntries.forEach { (label, value) ->
                        Surface(
                            color = palette.surfaceSubtle,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, palette.line),
                        ) {
                            Text(
                                text = "$label：$value",
                                color = palette.ink2,
                                fontSize = 10.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            if (item.blocks.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item.blocks.forEach { bid ->
                        SingleLinePill(
                            text = bid.value,
                            leadingIcon = BanReadIcons.LinkArrow,
                            containerColor = palette.cinnabarSoft,
                            contentColor = palette.cinnabar,
                            borderColor = palette.cinnabar,
                            onClick = { onJumpToBlock(bid) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopNotesCard(
    notes: List<DesktopCompanionNote>,
    onJumpToBlock: (BlockId) -> Unit,
) {
    val palette = BanReadTheme.palette
    var expanded by remember(notes.size) { mutableStateOf(true) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.surfaceSubtle,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, palette.line),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "桌面同步旁批 (${notes.size})",
                    color = palette.indigo,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起旁批" else "展开旁批",
                    tint = palette.ink3,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (expanded) {
                notes.forEach { note ->
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = palette.paper,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, palette.line),
                    ) {
                        Column(
                            modifier = Modifier.padding(9.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = note.artifact.caption.ifBlank { "桌面旁批" },
                                    color = palette.ink,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (note.isPinned) {
                                    SingleLinePill(
                                        text = "置顶",
                                        containerColor = palette.pineSoft,
                                        contentColor = palette.pine,
                                        borderColor = palette.pine,
                                    )
                                }
                            }
                            val fullMarkdown = (note.artifact as? AuditedArtifact.MarkdownReadCard)
                                ?.markdown
                                ?.takeIf { it.isNotBlank() }
                            if (fullMarkdown != null) {
                                ClickableBlockMarkdownText(
                                    markdown = fullMarkdown,
                                    onBlockJump = onJumpToBlock,
                                )
                            } else if (note.artifact.summary.isNotBlank()) {
                                Text(
                                    text = note.artifact.summary,
                                    color = palette.ink2,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                            val blocks = remember(note.artifact) { artifactBlocks(note.artifact) }
                            if (blocks.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    blocks.forEach { bid ->
                                        SingleLinePill(
                                            text = bid.value,
                                            leadingIcon = BanReadIcons.LinkArrow,
                                            containerColor = palette.cinnabarSoft,
                                            contentColor = palette.cinnabar,
                                            borderColor = palette.cinnabar,
                                            onClick = { onJumpToBlock(bid) },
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

private fun artifactBlocks(artifact: AuditedArtifact): List<BlockId> = when (artifact) {
    is AuditedArtifact.ExtensionDossier -> artifact.sections.flatMap { it.items }.plus(artifact.items)
        .flatMap { it.blocks }
        .distinct()
    is AuditedArtifact.FallbackList -> artifact.items.flatMap { it.blocks }.distinct()
    is AuditedArtifact.StructuredDiagram, is AuditedArtifact.MarkdownReadCard -> emptyList()
}

@Composable
private fun QaThreadSelector(
    threads: List<app.banread.model.CompanionQaThreadSummary>,
    activeThreadId: String?,
    onSelectThread: (String) -> Unit,
    onDeleteThread: (String) -> Unit,
    onNewThread: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            SingleLinePill(
                text = "历史对话 (${threads.size}) ▾",
                containerColor = palette.surface,
                contentColor = palette.ink2,
                borderColor = palette.lineStrong,
                onClick = { menuOpen = true },
            )
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                if (threads.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("本章暂无历史对话", fontSize = 12.sp) },
                        onClick = { menuOpen = false },
                    )
                }
                threads.forEach { thread ->
                    val active = thread.threadId == activeThreadId
                    DropdownMenuItem(
                        text = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = thread.previewTitle.ifBlank { "未命名对话" },
                                        fontSize = 12.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${thread.turnCount} 轮",
                                        fontSize = 10.sp,
                                        color = palette.ink3,
                                    )
                                }
                                Text(
                                    text = "删除",
                                    fontSize = 11.sp,
                                    color = palette.danger,
                                    modifier = Modifier
                                        .clickable { onDeleteThread(thread.threadId) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                        },
                        onClick = {
                            menuOpen = false
                            onSelectThread(thread.threadId)
                        },
                    )
                }
            }
        }
        SingleLinePill(
            text = "+ 新开对话",
            containerColor = palette.surfaceSubtle,
            contentColor = palette.indigo,
            borderColor = palette.lineStrong,
            onClick = onNewThread,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = "按章隔离",
            color = palette.ink3,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun QaTurnCard(
    message: CompanionQaMessage,
    onJumpToBlock: (BlockId) -> Unit,
    onCopy: () -> Unit,
    onSaveNote: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (message.question.isNotBlank()) {
            Surface(
                color = palette.cinnabarSoft,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, palette.cinnabar.copy(alpha = 0.35f)),
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(
                    text = message.question,
                    color = palette.ink,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
        }

        if (message.thinkingText.isNotBlank()) {
            ThinkingCollapsibleCard(thinkingText = message.thinkingText)
        }

        BanReadSurfaceCard {
            when {
                message.errorText != null -> {
                    Text(text = message.errorText, color = palette.danger, fontSize = 12.5.sp)
                }
                message.isStreaming && message.answerMarkdown.isBlank() -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = palette.cinnabar,
                        )
                        Text("正在思考回答…", color = palette.ink3, fontSize = 12.sp)
                    }
                }
                else -> {
                    ClickableBlockMarkdownText(
                        markdown = message.answerMarkdown,
                        onBlockJump = onJumpToBlock,
                    )
                    if (!message.isStreaming && message.answerMarkdown.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SingleLinePill(
                                text = "复制",
                                containerColor = palette.surfaceSubtle,
                                contentColor = palette.ink2,
                                borderColor = palette.line,
                                onClick = onCopy,
                            )
                            SingleLinePill(
                                text = "存为笔记",
                                containerColor = palette.surfaceSubtle,
                                contentColor = palette.ink2,
                                borderColor = palette.line,
                                onClick = onSaveNote,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompanionQaInputBar(
    state: CompanionUiState,
    activeToolLabel: String?,
    onSubmit: (String) -> Unit,
    onStop: () -> Unit,
    onClearContext: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var inputText by remember { mutableStateOf("") }
    val isStreaming = state.qaMessages.any { it.isStreaming }
    val attachedLabel = state.attachedContextLabel
        ?.takeIf { !state.attachedContextDismissed && it.isNotBlank() }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.surface,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            if (attachedLabel != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceSubtle)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        color = palette.paper,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, palette.line),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 32.dp)
                            .clickable(onClick = onClearContext),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "附带：$attachedLabel",
                                color = palette.indigo,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "×",
                                color = palette.ink3,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                                    .wrapContentSize(Alignment.Center),
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "按章隔离",
                        color = palette.ink3,
                        fontSize = 10.sp,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp),
                    color = palette.paper,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, palette.line),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 44.dp)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = CompanionArtifactFormatter.dynamicQaPlaceholder(
                                    state.scopeChoice,
                                    activeToolLabel,
                                ),
                                color = palette.ink3,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            singleLine = true,
                            textStyle = TextStyle(color = palette.ink, fontSize = 12.5.sp),
                            cursorBrush = SolidColor(palette.cinnabar),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                val canSend = inputText.isNotBlank()
                if (isStreaming) {
                    Surface(
                        modifier = Modifier
                            .height(44.dp)
                            .clickable(onClick = onStop),
                        color = palette.danger,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "停止",
                                color = palette.onDanger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                } else {
                    Surface(
                        modifier = Modifier
                            .size(44.dp)
                            .clickable(enabled = canSend) {
                                val q = inputText.trim()
                                if (q.isNotEmpty()) {
                                    inputText = ""
                                    onSubmit(q)
                                }
                            },
                        color = if (canSend) palette.ink else palette.surfaceSubtle,
                        shape = CircleShape,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "↑",
                                color = if (canSend) palette.surface else palette.ink3,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

private suspend fun exportActiveArtifact(
    context: Context,
    vizHostController: VizHostController,
    artifact: AuditedArtifact?,
    theme: ReaderTheme,
): Boolean {
    if (artifact == null) return false
    val dir = File(context.cacheDir, "share_exports").apply { mkdirs() }
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val file: File
    val mimeType: String
    when (artifact) {
        is AuditedArtifact.StructuredDiagram, is AuditedArtifact.FallbackList -> {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { vizHostController.captureDiagramPng(theme) }.getOrNull()
            } ?: return false
            file = File(dir, "companion_$stamp.png")
            withContext(Dispatchers.IO) { file.writeBytes(bytes) }
            mimeType = "image/png"
        }
        is AuditedArtifact.ExtensionDossier,
        is AuditedArtifact.MarkdownReadCard,
        -> {
            file = File(dir, "companion_$stamp.md")
            val markdown = CompanionArtifactFormatter.formatArtifactAsMarkdown(artifact)
            withContext(Dispatchers.IO) { file.writeText(markdown) }
            mimeType = "text/markdown"
        }
    }
    val uri = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull() ?: return false
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(shareIntent, "导出伴读产物")
    chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(chooser) }.isSuccess
}

private fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return
    manager.setPrimaryClip(ClipData.newPlainText("伴读回答", text))
}

@Composable
fun FullscreenVizDialog(
    title: String,
    vizHostController: VizHostController,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    DisposableEffect(vizHostController) {
        vizHostController.setFullscreenMode(true)
        onDispose {
            vizHostController.setFullscreenMode(false)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = palette.paper,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surface)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = title,
                        color = palette.ink,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionButton(label = "退出全屏", onClick = onDismiss)
                }
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            val wv = vizHostController.acquireWebView(ctx)
                            addView(
                                wv,
                                ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                    },
                    onRelease = { container ->
                        if (container.childCount > 0) {
                            vizHostController.detachWebView()
                        }
                    },
                )
            }
        }
    }
}
