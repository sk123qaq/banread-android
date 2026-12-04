package app.banread.app.ui.companion

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import app.banread.app.ui.components.BanReadIcons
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.banread.app.reader.VizHostController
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
import app.banread.model.ExtItem
import app.banread.model.Provenance
import app.banread.model.ToolId
import app.banread.app.ui.common.userFacingFailureText

@Composable
fun CompanionSheetOverlay(
    viewModel: CompanionViewModel,
    vizHostController: VizHostController,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()
    val palette = BanReadTheme.palette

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
        val totalHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val minSheetPx = totalHeightPx * 0.18f
        val maxSheetPx = totalHeightPx * 0.94f

        val targetFraction = when (state.detent) {
            CompanionDetent.CLOSED -> 0f
            CompanionDetent.PEEK -> 0.20f
            CompanionDetent.HALF -> 0.62f
            CompanionDetent.FULL -> 0.92f
        }
        var isDragging by remember { mutableStateOf(false) }
        var dragHeightPx by remember { mutableFloatStateOf(totalHeightPx * targetFraction) }

        LaunchedEffect(state.detent, totalHeightPx) {
            if (!isDragging) {
                dragHeightPx = (totalHeightPx * targetFraction).coerceIn(minSheetPx, maxSheetPx)
            }
        }

        val targetDp = with(density) {
            (if (isDragging) dragHeightPx else totalHeightPx * targetFraction)
                .coerceIn(minSheetPx, maxSheetPx)
                .toDp()
        }
        val animatedHeight by animateDpAsState(
            targetValue = targetDp,
            animationSpec = palette.tweenSpec(),
            label = "companion_sheet_height",
        )

        if (state.detent == CompanionDetent.HALF || state.detent == CompanionDetent.FULL) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (palette.isEink) 0.12f else 0.22f))
                    .clickable { viewModel.setDetent(CompanionDetent.PEEK) },
            )
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(animatedHeight),
            color = palette.paper,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            border = BorderStroke(palette.borderWidth, palette.lineStrong),
            shadowElevation = if (palette.isEink) 0.dp else 10.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                CompanionDragHandleHeader(
                    state = state,
                    onDragStart = {
                        isDragging = true
                        dragHeightPx = totalHeightPx * targetFraction
                    },
                    onDragDelta = { dy ->
                        dragHeightPx = (dragHeightPx - dy).coerceIn(minSheetPx, maxSheetPx)
                    },
                    onDragEnd = {
                        isDragging = false
                        val ratio = dragHeightPx / totalHeightPx
                        val nextDetent = when {
                            ratio < 0.36f -> CompanionDetent.PEEK
                            ratio < 0.76f -> CompanionDetent.HALF
                            else -> CompanionDetent.FULL
                        }
                        viewModel.setDetent(nextDetent)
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
                            readyToolIds = state.readyToolIds,
                            runningToolIds = state.runningToolIds,
                            onSelectTool = { viewModel.selectTool(it) },
                        )

                        CompanionStageBody(
                            state = state,
                            vizHostController = vizHostController,
                            onJumpToBlock = viewModel::jumpToBlock,
                            onOpenFullscreen = { viewModel.setFullscreenVizOpen(true) },
                            onStartTool = { viewModel.startActiveTool(forceRefresh = false) },
                            onPauseTool = viewModel::pauseActiveTool,
                            onBackgroundRun = { viewModel.setDetent(CompanionDetent.CLOSED) },
                            onRetryTool = { viewModel.startActiveTool(forceRefresh = true) },
                            onSwitchToSelection = { viewModel.selectScope(CompanionScopeChoice.SELECTION) },
                        )

                        state.qaMessages.forEach { msg ->
                            QaTurnCard(
                                message = msg,
                                onJumpToBlock = viewModel::jumpToBlock,
                            )
                        }
                    }

                    CompanionQaInputBar(
                        onSubmit = viewModel::askFollowUp,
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
                            text = "第 ${state.currentChapterOrdinal.value} 章 · ${state.readyToolIds.size}/${state.tools.size} 项已就绪",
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
private fun CompanionDragHandleHeader(
    state: CompanionUiState,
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
            .pointerInput(Unit) {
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
                horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                            CompanionDetent.PEEK to "20%",
                            CompanionDetent.HALF to "55%",
                            CompanionDetent.FULL to "92%",
                        ).forEach { (detent, label) ->
                            val active = state.detent == detent
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (active) palette.surface else Color.Transparent)
                                    .clickable { onSnapClick(detent) }
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) palette.ink else palette.ink3,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = onCloseClick, modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)) {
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
    readyToolIds: Set<ToolId>,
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
                    val isReady = tool.toolId in readyToolIds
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
                                    selected && !palette.isDark -> Color(0xFF6EE7B7)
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
    onJumpToBlock: (BlockId) -> Unit,
    onOpenFullscreen: () -> Unit,
    onStartTool: () -> Unit,
    onPauseTool: () -> Unit,
    onBackgroundRun: () -> Unit,
    onRetryTool: () -> Unit,
    onSwitchToSelection: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val vizViewportHeight = remember(state.vizContentHeightDp) {
        val reported = state.vizContentHeightDp
        if (reported <= 0) 280.dp else reported.dp.coerceAtLeast(200.dp)
    }

    if (state.streamingThinking.isNotBlank()) {
        ThinkingCollapsibleCard(thinkingText = state.streamingThinking)
    }

    val failure = state.toolFailure
    if (failure != null) {
        when (failure) {
            is AppFailure.DesktopConnectionRequired -> {
                BanReadSurfaceCard(highlighted = false) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = palette.amber,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "需连接桌面网关",
                            color = palette.ink,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "「${failure.featureName}」需要连接桌面伴读网关后方可使用。",
                        color = palette.ink2,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
            else -> {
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
                    CompactActionButton(label = "重试", onClick = onRetryTool)
                }
            }
        }
        return
    }

    if (state.activeToolId.raw == "ask") {
        if (state.qaMessages.isEmpty()) {
            BanReadSurfaceCard {
                Text(
                    text = "在下方输入框直接追问",
                    color = palette.ink2,
                    fontSize = 12.5.sp,
                )
            }
        }
        return
    }

    if (state.isRunningTool) {
        val activeLabel = state.tools.firstOrNull { it.toolId == state.activeToolId }?.label ?: "伴读分析"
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
                    Text(
                        text = "正在生成「$activeLabel」…",
                        color = palette.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
                    onBlockJump = onJumpToBlock,
                )
            }
        }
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

    if (state.activeArtifact == null) {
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
        return
    }

    when (val artifact = state.activeArtifact) {
        is AuditedArtifact.StructuredDiagram,
        is AuditedArtifact.FallbackList,
        -> {
            BanReadSurfaceCard(padding = PaddingValues(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = artifact.caption,
                        color = palette.ink,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        SingleLinePill(
                            text = "重生成",
                            containerColor = palette.surfaceSubtle,
                            contentColor = palette.ink2,
                            borderColor = palette.line,
                            onClick = onRetryTool,
                        )
                        SingleLinePill(
                            text = "全屏",
                            containerColor = palette.cinnabarSoft,
                            contentColor = palette.cinnabar,
                            borderColor = palette.cinnabar,
                            onClick = onOpenFullscreen,
                        )
                    }
                }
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
                onJumpToBlock = onJumpToBlock,
                onRetry = onRetryTool,
            )
        }

        is AuditedArtifact.MarkdownReadCard -> {
            BanReadSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = artifact.caption,
                        color = palette.ink,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    SingleLinePill(
                        text = "重生成",
                        containerColor = palette.surfaceSubtle,
                        contentColor = palette.ink2,
                        borderColor = palette.line,
                        onClick = onRetryTool,
                    )
                }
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

        null -> Unit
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
    onJumpToBlock: (BlockId) -> Unit,
    onRetry: () -> Unit,
) {
    val palette = BanReadTheme.palette
    BanReadSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = artifact.caption,
                color = palette.ink,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 14.5.sp,
                modifier = Modifier.weight(1f),
            )
            SingleLinePill(
                text = "重生成",
                containerColor = palette.surfaceSubtle,
                contentColor = palette.ink2,
                borderColor = palette.line,
                onClick = onRetry,
            )
        }
        if (artifact.readingNote.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(text = artifact.readingNote, color = palette.ink3, fontSize = 11.5.sp)
        }
        if (artifact.summary.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(text = artifact.summary, color = palette.ink2, fontSize = 12.5.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.height(8.dp))

        artifact.sections.forEach { section ->
            Text(
                text = section.title,
                color = palette.cinnabar,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
            )
            section.items.forEach { item ->
                ExtItemRow(item = item, onJumpToBlock = onJumpToBlock)
                Spacer(Modifier.height(6.dp))
            }
        }

        artifact.items.forEach { item ->
            ExtItemRow(item = item, onJumpToBlock = onJumpToBlock)
            Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtItemRow(
    item: ExtItem,
    onJumpToBlock: (BlockId) -> Unit,
) {
    val palette = BanReadTheme.palette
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
                val heading = item.title.ifBlank { item.text }
                if (heading.isNotBlank()) {
                    Text(
                        text = heading,
                        color = palette.ink,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp,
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
                Text(text = body, color = palette.ink2, fontSize = 12.sp, lineHeight = 17.5.sp)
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
private fun QaTurnCard(
    message: CompanionQaMessage,
    onJumpToBlock: (BlockId) -> Unit,
) {
    val palette = BanReadTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                }
            }
        }
    }
}

@Composable
private fun CompanionQaInputBar(
    onSubmit: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    var inputText by remember { mutableStateOf("") }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.surface,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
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
                                text = "继续追问本章…",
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
