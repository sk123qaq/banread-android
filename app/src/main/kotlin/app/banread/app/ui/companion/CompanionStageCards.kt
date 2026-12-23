@file:OptIn(ExperimentalLayoutApi::class)

package app.banread.app.ui.companion

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.banread.app.reader.VizHostController
import app.banread.app.ui.common.userFacingFailureText
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.ClickableBlockMarkdownText
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadPalette
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.AppFailure
import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.DesktopCompanionNote
import app.banread.model.ExtItem
import app.banread.model.Provenance
import kotlinx.coroutines.delay

@Composable
internal fun CompanionStageBody(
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
                                fontSize = 11.5.sp,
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

        is AuditedArtifact.CompanionGuide -> {
            BanReadSurfaceCard {
                ArtifactHeader(
                    caption = artifact.caption,
                    state = state,
                    onTogglePin = onTogglePin,
                    onExport = onExport,
                    onSaveNote = onSaveNote,
                    onRetryTool = onRetryTool,
                )
                if (artifact.pre.opening.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = artifact.pre.opening,
                        color = palette.ink2,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                    )
                }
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
    palette: BanReadPalette,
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
                            fontSize = 11.5.sp,
                        )
                        if (estimateLabel != null) {
                            Text(
                                text = estimateLabel,
                                color = if (overContextWindow) palette.danger else palette.ink3,
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                    if (overContextWindow) {
                        Text(
                            text = "预估超出当前模型上下文窗口，可能被截断",
                            color = palette.danger,
                            fontSize = 11.5.sp,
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
                    fontSize = 11.5.sp,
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
internal fun ThinkingCollapsibleCard(thinkingText: String) {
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
                                fontSize = 11.5.sp,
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
    is AuditedArtifact.StructuredDiagram,
    is AuditedArtifact.MarkdownReadCard,
    is AuditedArtifact.CompanionGuide,
    -> emptyList()
}
