package app.banread.app.ui.companion

import android.content.res.Configuration
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.reader.VizHostController
import app.banread.app.ui.components.PerspectivePickerDialog
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ReadProfileId
import app.banread.model.registry.CompanionProfileSpecs
import kotlinx.coroutines.launch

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

    val activeSpec = state.activeSpec ?: CompanionProfileSpecs.forReadType(
        state.activeProfile?.readType ?: ReadProfileId("social"),
        state.literatureSubKind,
    )
    val (displayGuide, isCurated) = remember(state.companionGuide, state.companionGuideSkeleton, state.isCompanionGuideStale, state.activeProfile) {
        displayGuideFor(state)
    }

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
                    .clickable { viewModel.setDetent(CompanionDetent.CLOSED) },
            )
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(sheetHeightDp)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
            color = palette.surface,
            shape = RoundedCornerShape(topStart = palette.shapeLg, topEnd = palette.shapeLg),
            border = BorderStroke(palette.borderWidth, palette.lineStrong),
            shadowElevation = palette.sheetElevation,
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
                    CompanionStageNavBar(
                        activeStage = state.stage,
                        showGlossary = state.showGlossary,
                        inToolDetail = state.inToolDetail,
                        glossaryCount = state.glossaryEntries.size,
                        onSelectStage = viewModel::selectStage,
                        onToggleGlossary = viewModel::toggleGlossary,
                    )

                    if (state.inToolDetail && state.scopeChoice == CompanionScopeChoice.SELECTION && state.selectedText.isNotBlank()) {
                        CompanionSelectionBanner(
                            state = state,
                            onSelectChapter = viewModel::exitToolDetail,
                            onJumpToBlock = viewModel::jumpToBlock,
                        )
                    }

                    val scrollState = rememberScrollState()
                    LaunchedEffect(state.stage, state.showGlossary, state.inToolDetail, state.activeNoteIndex) {
                        scrollState.scrollTo(0)
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(palette.surface)
                            .verticalScroll(scrollState)
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        when {
                            state.inToolDetail -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 44.dp)
                                            .clickable(onClick = viewModel::exitToolDetail)
                                            .padding(end = 8.dp),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text(
                                            text = if (state.scopeChoice == CompanionScopeChoice.SELECTION) "← 返回伴读" else "← 返回读后",
                                            color = palette.cinnabar,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    Text(
                                        text = activeSpec.name,
                                        color = palette.ink3,
                                        fontSize = 11.5.sp,
                                    )
                                }

                                CompanionStageBody(
                                    state = state,
                                    vizHostController = vizHostController,
                                    sheetMaxHeightDp = maxSheetHeightDp,
                                    onJumpToBlock = viewModel::jumpToBlock,
                                    onOpenFullscreen = { viewModel.setFullscreenVizOpen(true) },
                                    onStartTool = { viewModel.startActiveTool(forceRefresh = false) },
                                    onPauseTool = viewModel::pauseActiveTool,
                                    onBackgroundRun = { viewModel.setDetent(CompanionDetent.CLOSED) },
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
                            }

                            state.showGlossary -> {
                                CompanionGlossaryView(
                                    spec = activeSpec,
                                    entries = state.glossaryEntries,
                                    focusedTerm = state.focusedTerm,
                                    onClose = viewModel::closeGlossary,
                                    onJumpToReaderBlock = viewModel::jumpToBlockFromStage,
                                )
                            }

                            state.stage == CompanionStage.PRE -> {
                                CompanionPreStageView(
                                    spec = activeSpec,
                                    guide = displayGuide,
                                    isCurated = isCurated,
                                    isStale = state.isCompanionGuideStale,
                                    isGenerating = state.isGeneratingGuide,
                                    startedAtMs = state.guideWaitingStartedAtMs,
                                    thinkingText = state.guideThinkingText,
                                    failure = state.guideFailure,
                                    estimateLabel = CompanionArtifactFormatter.formatTokenEstimateLabel(state.guideTokenEstimate),
                                    revealedHints = state.revealedHints,
                                    onGenerate = viewModel::generateCompanionGuide,
                                    onCancelGenerate = viewModel::cancelCompanionGuideGeneration,
                                    onOpenProviderConfig = onOpenProviderConfig,
                                    onToggleHint = viewModel::toggleHint,
                                    onJumpToDuringForBlock = viewModel::jumpToDuringForBlock,
                                    onJumpToReaderBlock = viewModel::jumpToBlockFromStage,
                                    onGoDuring = { viewModel.selectStage(CompanionStage.DURING) },
                                )
                            }

                            state.stage == CompanionStage.DURING -> {
                                CompanionDuringStageView(
                                    spec = activeSpec,
                                    guide = displayGuide,
                                    activeNoteIndex = state.activeNoteIndex,
                                    quietMode = state.quietMode,
                                    focusedTerm = state.focusedTerm,
                                    onToggleQuiet = viewModel::toggleQuietMode,
                                    onSelectNote = viewModel::selectNoteIndex,
                                    onStepNote = viewModel::stepNote,
                                    onJumpToReaderBlock = viewModel::jumpToBlockFromStage,
                                    onGoPost = { viewModel.selectStage(CompanionStage.POST) },
                                )
                            }

                            else -> {
                                CompanionPostStageView(
                                    spec = activeSpec,
                                    guide = displayGuide,
                                    isCurated = isCurated,
                                    readyToolIds = state.readyToolIds + state.cachedToolIds,
                                    runningToolIds = state.runningToolIds,
                                    onOpenPostTool = viewModel::openPostTool,
                                    onJumpToReaderBlock = viewModel::jumpToBlockFromStage,
                                    onRegenerateGuide = { viewModel.generateCompanionGuide(forceRefresh = true) },
                                )
                            }
                        }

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

                    val qaContextLabel = when {
                        state.inToolDetail -> state.tools.firstOrNull { it.toolId == state.activeToolId }?.label
                        state.showGlossary -> "本章术语"
                        state.stage == CompanionStage.PRE -> "读前"
                        state.stage == CompanionStage.DURING -> "读中第 ${state.activeNoteIndex + 1} 站"
                        else -> "读后"
                    }
                    CompanionQaInputBar(
                        state = state,
                        activeToolLabel = qaContextLabel,
                        onSubmit = viewModel::askFollowUp,
                        onStop = viewModel::stopFollowUp,
                        onClearContext = viewModel::clearAttachedContext,
                    )
                } else {
                    val ptCount = activeSpec.postTools.size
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
                                (if (isCurated) "已精编三态" else "自动骨架") +
                                (if (ptCount > 0) " · 读后 $ptCount 工具" else ""),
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
