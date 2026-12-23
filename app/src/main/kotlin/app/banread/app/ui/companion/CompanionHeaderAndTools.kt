@file:OptIn(ExperimentalLayoutApi::class)

package app.banread.app.ui.companion

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSealDot
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.banReadFloatingShadow
import app.banread.app.ui.components.formatProfileBadge
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.BlockId
import app.banread.model.ToolId
import kotlinx.coroutines.delay

@Composable
internal fun CompanionToastBanner(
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
internal fun CompanionDragHandleHeader(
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
                        .clip(RoundedCornerShape(palette.cornerButton))
                        .clickable(onClick = onPerspectiveClick)
                        .defaultMinSize(minHeight = 44.dp)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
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
                        fontSize = 11.5.sp,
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
                Box(contentAlignment = Alignment.Center) {
                    Surface(
                        modifier = Modifier
                            .matchParentSize()
                            .padding(vertical = 5.dp),
                        color = palette.surfaceSubtle,
                        shape = RoundedCornerShape(palette.shapeSm),
                        border = BorderStroke(palette.borderWidth, palette.line),
                    ) {}
                    Row(
                        modifier = Modifier.padding(horizontal = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf(
                            CompanionDetent.PEEK to "收起",
                            CompanionDetent.HALF to "半屏",
                            CompanionDetent.FULL to "全屏",
                        ).forEach { (detent, label) ->
                            val active = state.detent == detent
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .clip(RoundedCornerShape(palette.shapeXs))
                                    .selectable(selected = active, role = Role.RadioButton) { onSnapClick(detent) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(palette.shapeXs))
                                        .background(if (active) palette.selectedContainer else Color.Transparent)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        color = if (active) palette.selectedContent else palette.ink3,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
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
internal fun CompanionSelectionBanner(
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
internal fun CompanionToolMatrix(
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
                    val useFloating = palette.floatingStyle
                    val tileShape = RoundedCornerShape(palette.cornerCard)
                    val bgColor = when {
                        useFloating -> palette.surface
                        selected -> palette.selectedContainer
                        else -> palette.surface
                    }
                    val fgColor = if (selected) palette.selectedContent else palette.ink
                    val border = when {
                        useFloating -> null
                        selected -> BorderStroke(palette.borderWidth, palette.cinnabar)
                        isReady -> BorderStroke(palette.borderWidth, palette.pine.copy(alpha = 0.45f))
                        else -> BorderStroke(palette.borderWidth, palette.line)
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp)
                            .then(
                                if (useFloating) {
                                    Modifier.banReadFloatingShadow(if (selected) 6.dp else 2.dp, tileShape, palette)
                                } else {
                                    Modifier
                                },
                            )
                            .clip(tileShape)
                            .clickable { onSelectTool(tool.toolId) },
                        color = bgColor,
                        shape = tileShape,
                        border = border,
                        shadowElevation = 0.dp,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp, vertical = 7.dp),
                        ) {
                            if (isReady || isRunning) {
                                val dotColor = if (isRunning) palette.amber else palette.pine
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            } else if (useFloating && selected) {
                                BanReadSealDot(
                                    color = palette.cinnabar,
                                    size = 5.dp,
                                    modifier = Modifier.align(Alignment.TopEnd),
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
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    lineHeight = 15.sp,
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

internal fun toolIcon(toolId: String): ImageVector = when (toolId) {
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
