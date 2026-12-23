@file:OptIn(ExperimentalLayoutApi::class)

package app.banread.app.ui.companion

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.formatProfileBadge
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.BlockId
import kotlinx.coroutines.delay

@Composable
internal fun CompanionToastBanner(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    if (message == null) return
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
            .background(palette.surface)
            .pointerInput(isLandscape) {
                detectVerticalDragGestures(
                    onDragStart = { latestOnDragStart() },
                    onVerticalDrag = { _, dragAmount -> latestOnDragDelta(dragAmount) },
                    onDragEnd = { latestOnDragEnd() },
                    onDragCancel = { latestOnDragEnd() },
                )
            }
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 0.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(end = 10.dp)
                .width(34.dp)
                .height(3.5.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(palette.lineStrong),
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(palette.cornerButton))
                        .clickable(onClick = onPerspectiveClick)
                        .defaultMinSize(minHeight = 44.dp)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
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
                        text = "▾",
                        color = palette.ink3,
                        fontSize = 11.sp,
                    )
                }
                Text(
                    text = "·",
                    color = palette.ink3,
                    fontSize = 12.sp,
                )
                Text(
                    text = "第 ${state.currentChapterOrdinal.value} 章",
                    color = palette.ink3,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Surface(
                        modifier = Modifier
                            .matchParentSize()
                            .padding(vertical = 6.dp),
                        color = palette.surfaceSubtle,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(palette.borderWidth, palette.line),
                    ) {}
                    Row(
                        modifier = Modifier.padding(horizontal = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf(
                            CompanionDetent.HALF to "半屏",
                            CompanionDetent.FULL to "全屏",
                        ).forEach { (detent, label) ->
                            val active = state.detent == detent
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .selectable(selected = active, role = Role.RadioButton) { onSnapClick(detent) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (active) palette.selectedContainer else Color.Transparent)
                                        .padding(horizontal = 11.dp, vertical = 4.dp),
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
                        contentDescription = "关闭伴读抽屉",
                        tint = palette.ink3,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun CompanionStageNavBar(
    activeStage: CompanionStage,
    showGlossary: Boolean,
    inToolDetail: Boolean,
    glossaryCount: Int,
    onSelectStage: (CompanionStage) -> Unit,
    onToggleGlossary: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val hairline = if (palette.isEink) palette.borderWidth else 0.75.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompanionStage.entries.forEach { stage ->
                    val selected = !showGlossary && !inToolDetail && stage == activeStage
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                            .semantics { this.selected = selected }
                            .clickable(role = Role.Tab) { onSelectStage(stage) },
                    ) {
                        Text(
                            text = stage.labelZh,
                            color = if (selected) palette.ink else palette.ink3,
                            fontSize = 13.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(bottom = 2.dp),
                        )
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .width(28.dp)
                                    .height(2.dp)
                                    .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                                    .background(palette.cinnabar),
                            )
                        }
                    }
                }
            }

            val glossaryActive = showGlossary && !inToolDetail
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 44.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onToggleGlossary)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "术语",
                    color = if (glossaryActive) palette.cinnabar else palette.ink2,
                    fontSize = 12.5.sp,
                    fontWeight = if (glossaryActive) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
                if (glossaryCount > 0) {
                    Text(
                        text = glossaryCount.toString(),
                        color = if (glossaryActive) palette.cinnabar else palette.ink3,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        HorizontalDivider(thickness = hairline, color = palette.line)
    }
}

@Composable
internal fun CompanionSelectionBanner(
    state: CompanionUiState,
    onSelectChapter: () -> Unit,
    onJumpToBlock: (BlockId) -> Unit,
) {
    val palette = BanReadTheme.palette
    val hairline = if (palette.isEink) palette.borderWidth else 0.75.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.surfaceSubtle)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "选段精读 · ${state.selectedText.length} 字",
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
                    text = "返回本章",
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
    HorizontalDivider(thickness = hairline, color = palette.line)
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
    "actor_incentives", "sparring_dossier" -> BanReadIcons.ShieldAudit
    "checklist", "historical_dossier", "concept_glossary", "craft_notes" -> BanReadIcons.ListBullet
    "explain", "translate", "ask" -> BanReadIcons.Sparkles
    else -> BanReadIcons.ListBullet
}
