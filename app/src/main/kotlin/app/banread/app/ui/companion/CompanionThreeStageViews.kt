package app.banread.app.ui.companion

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.common.userFacingFailureText
import app.banread.app.ui.theme.BanReadPalette
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.AppFailure
import app.banread.model.AuditedArtifact
import app.banread.model.ToolId
import app.banread.model.registry.CompanionProfileSpec
import app.banread.model.registry.PostToolHint
import kotlinx.coroutines.delay

@Composable
internal fun CompanionGenStatusBanner(
    isCurated: Boolean,
    isStale: Boolean,
    isGenerating: Boolean,
    startedAtMs: Long?,
    thinkingText: String,
    failure: AppFailure?,
    estimateLabel: String?,
    onGenerate: (forceRefresh: Boolean) -> Unit,
    onCancel: () -> Unit,
    onOpenProviderConfig: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val hairline = if (palette.isEink) palette.borderWidth else 0.75.dp

    if (isGenerating) {
        var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(isGenerating, startedAtMs) {
            while (isGenerating) {
                nowMs = System.currentTimeMillis()
                delay(1_000L)
            }
        }
        val elapsedSec = if (startedAtMs == null) 0L else ((nowMs - startedAtMs) / 1_000L).coerceAtLeast(0L)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(palette.cornerCard))
                .background(palette.surfaceSubtle)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = palette.cinnabar,
                )
                Text(
                    text = "正在生成三态伴读…",
                    color = palette.ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = listOfNotNull("已用时 ${elapsedSec} 秒", estimateLabel, "可先切回正文继续阅读").joinToString(" · "),
                color = palette.ink3,
                fontSize = 12.sp,
            )
            if (thinkingText.isNotBlank()) {
                ThinkingCollapsibleCard(thinkingText = thinkingText)
            }
            EditorialGhostButton(
                label = "取消生成",
                onClick = onCancel,
            )
        }
        return
    }

    if (failure != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(palette.cornerCard))
                .background(palette.dangerSoft)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "三态伴读未能生成",
                color = palette.danger,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = userFacingFailureText(failure, "请检查模型配置或稍后重试"),
                color = palette.ink2,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditorialPrimaryButton(
                    label = "重试",
                    onClick = { onGenerate(true) },
                )
                if (failure is AppFailure.ProviderAuthOrQuota) {
                    EditorialGhostButton(
                        label = "配置模型",
                        onClick = onOpenProviderConfig,
                    )
                }
            }
        }
        return
    }

    if (isCurated && !isStale) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(palette.cornerCard))
            .background(if (isStale) palette.amberSoft else palette.surfaceSubtle)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (isStale) "章节正文已更新，需重新生成" else "本章尚未生成精编三态伴读",
            color = palette.ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = if (isStale) {
                "当前先展示实时自动骨架；重新生成后将同步更新读前、读中、读后与术语表。"
            } else {
                "调用当前 BYOK 模型一次生成「读前 · 读中 · 读后」，并同步补全术语表与引文锚点。"
            },
            color = palette.ink2,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        HorizontalDivider(thickness = hairline, color = palette.line)
        EditorialPrimaryButton(
            label = if (isStale) "重新生成三态伴读" else "生成三态伴读",
            onClick = { onGenerate(isStale) },
            fillMaxWidth = true,
        )
    }
}

@Composable
internal fun CompanionPreStageView(
    spec: CompanionProfileSpec,
    guide: AuditedArtifact.CompanionGuide,
    isCurated: Boolean,
    isStale: Boolean,
    isGenerating: Boolean,
    startedAtMs: Long?,
    thinkingText: String,
    failure: AppFailure?,
    estimateLabel: String?,
    revealedHints: Set<Int>,
    onGenerate: (Boolean) -> Unit,
    onCancelGenerate: () -> Unit,
    onOpenProviderConfig: () -> Unit,
    onToggleHint: (Int) -> Unit,
    onJumpToDuringForBlock: (String) -> Unit,
    onJumpToReaderBlock: (String) -> Unit,
    onGoDuring: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val pre = guide.pre

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        CompanionGenStatusBanner(
            isCurated = isCurated,
            isStale = isStale,
            isGenerating = isGenerating,
            startedAtMs = startedAtMs,
            thinkingText = thinkingText,
            failure = failure,
            estimateLabel = estimateLabel,
            onGenerate = onGenerate,
            onCancel = onCancelGenerate,
            onOpenProviderConfig = onOpenProviderConfig,
        )

        if (pre.opening.isNotBlank()) {
            EditorialSection(kicker = "开卷一句话", meta = guide.readMinutes) {
                EditorialLeadQuote(
                    text = pre.opening,
                    accent = palette.cinnabar,
                    meta = guide.genreLabel,
                )
            }
        }

        if (pre.stops.isNotEmpty()) {
            EditorialSection(kicker = "阅读路标", meta = "按原书顺序") {
                val segColors = listOf(palette.indigo, palette.pine, palette.amber, palette.cinnabar)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    pre.stops.forEachIndexed { idx, stop ->
                        Box(
                            modifier = Modifier
                                .weight(stop.pctSpan.coerceAtLeast(12).toFloat())
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(999.dp))
                                .background(segColors[idx % segColors.size]),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Column(modifier = Modifier.fillMaxWidth()) {
                    pre.stops.forEachIndexed { idx, stop ->
                        if (idx > 0) EditorialHairline()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable { onJumpToDuringForBlock(stop.blockId) }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = (idx + 1).toString().padStart(2, '0'),
                                color = palette.ink3,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stop.title,
                                        color = palette.ink,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (stop.pctLabel.isNotBlank()) {
                                        Text(
                                            text = stop.pctLabel,
                                            color = palette.ink3,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                }
                                if (stop.desc.isNotBlank()) {
                                    Text(
                                        text = stop.desc,
                                        color = palette.ink2,
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.5.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (guide.people.isNotEmpty()) {
            EditorialSection(kicker = spec.peopleLabel, meta = "${guide.people.size} 位") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    guide.people.forEachIndexed { idx, p ->
                        if (idx > 0) EditorialHairline()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 44.dp)
                                .clickable { onJumpToDuringForBlock(p.blockId) }
                                .padding(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = p.name,
                                    color = palette.ink,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (p.stance.isNotBlank()) {
                                    EditorialSoftTag(text = p.stance, kind = "primary")
                                }
                            }
                            Text(
                                text = p.role,
                                color = palette.ink2,
                                fontSize = 12.5.sp,
                                lineHeight = 18.5.sp,
                            )
                        }
                    }
                }
            }
        }

        if (pre.questions.isNotEmpty()) {
            EditorialSection(kicker = "带着问题读", meta = spec.questionsBadge) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    pre.questions.forEachIndexed { idx, q ->
                        if (idx > 0) EditorialHairline()
                        val open = idx in revealedHints
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = q.q,
                                    color = palette.ink,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                EditorialGhostButton(
                                    label = if (open) "收起" else "线索",
                                    onClick = { onToggleHint(idx) },
                                )
                            }
                            AnimatedVisibility(visible = open) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(palette.surfaceSubtle)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (q.hint.isNotBlank()) {
                                        Text(
                                            text = q.hint,
                                            color = palette.ink2,
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.5.sp,
                                        )
                                    }
                                    if (q.blockId.isNotBlank()) {
                                        EditorialLinkButton(
                                            label = "定位原文 →",
                                            onClick = { onJumpToReaderBlock(q.blockId) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (pre.glossary.isNotEmpty()) {
            EditorialSection(kicker = "读前先认这几个词", meta = "伴读补充") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    pre.glossary.forEachIndexed { idx, g ->
                        if (idx > 0) EditorialHairline()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = g.term,
                                color = palette.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = g.def,
                                color = palette.ink2,
                                fontSize = 12.5.sp,
                                lineHeight = 18.5.sp,
                            )
                        }
                    }
                }
            }
        }

        if (pre.scopeNote.isNotBlank()) {
            EditorialFootnote(label = "诚实边界：", body = pre.scopeNote)
        }

        EditorialPrimaryButton(
            label = "进入读中随查 →",
            onClick = onGoDuring,
            fillMaxWidth = true,
        )
    }
}

@Composable
internal fun CompanionDuringStageView(
    spec: CompanionProfileSpec,
    guide: AuditedArtifact.CompanionGuide,
    activeNoteIndex: Int,
    quietMode: Boolean,
    focusedTerm: String,
    onToggleQuiet: () -> Unit,
    onSelectNote: (Int) -> Unit,
    onStepNote: (Int) -> Unit,
    onJumpToReaderBlock: (String) -> Unit,
    onGoPost: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val notes = guide.during.notes
    if (notes.isEmpty()) {
        Text(
            text = "本章暂无随查卡片。",
            color = palette.ink2,
            fontSize = 13.sp,
        )
        return
    }
    val idx = activeNoteIndex.coerceIn(0, notes.lastIndex)
    val note = notes[idx]
    val preTerms = remember(guide.pre.glossary) { guide.pre.glossary.map { it.term }.toSet() }
    val terms = remember(note.terms, preTerms, focusedTerm) {
        note.terms.filter { it.key !in preTerms || it.key == focusedTerm }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                LegendDot(color = palette.cinnabar, label = "原话")
                LegendDot(color = palette.amber, label = "存疑")
                LegendDot(color = palette.indigo, label = "补充")
            }
            EditorialGhostButton(
                label = if (quietMode) "极简" else "完整",
                onClick = onToggleQuiet,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = note.title,
                    color = palette.ink,
                    fontFamily = FontFamily.Serif,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (note.pctLabel.isNotBlank()) {
                    Text(
                        text = note.pctLabel,
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (note.action.isNotBlank()) {
                    EditorialSoftTag(text = note.action, kind = note.actionKind)
                }
                Text(
                    text = "第 ${idx + 1} / ${notes.size} 站",
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                )
            }
            if (note.move.isNotBlank()) {
                Text(
                    text = note.move,
                    color = palette.ink,
                    fontSize = 13.5.sp,
                    lineHeight = 22.sp,
                )
            }
        }

        if (!quietMode && terms.isNotEmpty()) {
            EditorialSection(kicker = "卡点扫障", meta = "") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    terms.forEachIndexed { tIdx, t ->
                        if (tIdx > 0) EditorialHairline()
                        val isFocused = t.key == focusedTerm
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isFocused) palette.cinnabarSoft else Color.Transparent)
                                .padding(vertical = 9.dp, horizontal = if (isFocused) 8.dp else 0.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = t.key,
                                    color = palette.ink,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                EditorialSoftTag(
                                    text = t.label.ifBlank { if (t.group == "concept") "核心概念" else spec.termBadge },
                                    kind = t.kind,
                                )
                            }
                            Text(
                                text = t.def,
                                color = palette.ink2,
                                fontSize = 12.5.sp,
                                lineHeight = 18.5.sp,
                            )
                        }
                    }
                }
            }
        }

        if (note.uncertain.isNotBlank()) {
            EditorialLeftBarNote(label = "作者保留：", body = note.uncertain, accent = palette.amber)
        }

        if (note.quotes.isNotEmpty()) {
            EditorialSection(kicker = "原味原句", meta = "点击跳原文") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    note.quotes.forEach { q ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            EditorialPullQuote(
                                text = q.text,
                                onClick = { onJumpToReaderBlock(q.blockId) },
                            )
                            if (q.note.isNotBlank()) {
                                Text(
                                    text = q.note,
                                    color = palette.ink3,
                                    fontSize = 11.5.sp,
                                    modifier = Modifier.padding(start = 13.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!quietMode && note.nextTip.isNotBlank()) {
            EditorialFootnote(label = "往下读留意：", body = note.nextTip)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditorialGhostButton(
                label = "← 上一站",
                enabled = idx > 0,
                onClick = { onStepNote(-1) },
            )
            if (idx < notes.lastIndex) {
                EditorialGhostButton(
                    label = "下一站 →",
                    onClick = { onStepNote(1) },
                )
            } else {
                EditorialPrimaryButton(
                    label = "去读后复盘 →",
                    onClick = onGoPost,
                )
            }
        }

        if (notes.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                notes.forEachIndexed { i, item ->
                    val selected = i == idx
                    Surface(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .clickable { onSelectNote(i) },
                        color = if (selected) palette.selectedContainer else palette.surfaceSubtle,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${i + 1} ${item.title}",
                                color = if (selected) palette.selectedContent else palette.ink2,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CompanionPostStageView(
    spec: CompanionProfileSpec,
    guide: AuditedArtifact.CompanionGuide,
    isCurated: Boolean,
    readyToolIds: Set<ToolId>,
    runningToolIds: Set<ToolId>,
    onOpenPostTool: (PostToolHint) -> Unit,
    onJumpToReaderBlock: (String) -> Unit,
    onRegenerateGuide: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val post = guide.post
    val hasThesis = spec.showCoreThesis && post.coreThesis.isNotBlank()
    val hasTensions = spec.tensionsLabel.isNotEmpty() && post.tensions.isNotEmpty()
    val hasDebunked = spec.debunkedLabel.isNotEmpty() && post.debunked.isNotEmpty()
    val hasEvidence = spec.showEvidenceNote && post.evidence != null
    val hasUncert = spec.uncertainLabel.isNotEmpty() && post.uncertainties.isNotEmpty()
    var scopeExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        if (!hasThesis && post.hooks.isEmpty() && !hasTensions && !hasDebunked && !hasEvidence && !hasUncert) {
            Text(
                text = "本章暂无精编复盘内容；生成三态伴读后将按「${spec.name}」专属结构呈现。",
                color = palette.ink2,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
        }

        if (hasThesis) {
            EditorialSection(kicker = spec.coreThesisLabel, meta = "全章主旨") {
                EditorialLeadQuote(text = post.coreThesis, accent = palette.cinnabar)
            }
        }

        if (post.hooks.isNotEmpty()) {
            EditorialSection(kicker = "三天后还能记住的锚点", meta = "") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    post.hooks.forEachIndexed { idx, hook ->
                        if (idx > 0) EditorialHairline()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                EditorialSoftTag(text = hook.kindLabel, kind = hook.kind)
                                if (hook.sectionLabel.isNotBlank()) {
                                    Text(
                                        text = hook.sectionLabel,
                                        color = palette.ink3,
                                        fontSize = 11.5.sp,
                                    )
                                }
                            }
                            Text(
                                text = hook.headline,
                                color = palette.ink,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 20.sp,
                            )
                            if (hook.quote.isNotBlank()) {
                                EditorialPullQuote(
                                    text = hook.quote,
                                    onClick = { onJumpToReaderBlock(hook.blockId) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (hasTensions) {
            EditorialSection(kicker = spec.tensionsLabel, meta = "") {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    post.tensions.forEachIndexed { idx, t ->
                        if (idx > 0) EditorialHairline()
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = t.title,
                                    color = palette.ink,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                if (t.tag.isNotBlank()) {
                                    EditorialSoftTag(text = t.tag, kind = t.tagKind)
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = t.leftTitle,
                                        color = palette.ink,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = t.leftBody,
                                        color = palette.ink2,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .width(if (palette.isEink) palette.borderWidth else 0.75.dp)
                                        .fillMaxHeight()
                                        .background(palette.line),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = t.rightTitle,
                                        color = palette.ink,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = t.rightBody,
                                        color = palette.ink2,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = t.deadlock,
                                    color = palette.ink3,
                                    fontSize = 12.sp,
                                    lineHeight = 17.5.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                EditorialLinkButton(
                                    label = "核对 →",
                                    onClick = { onJumpToReaderBlock(t.blockId) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (hasDebunked) {
            EditorialSection(kicker = spec.debunkedLabel, meta = spec.debunkedBadge) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    post.debunked.forEachIndexed { idx, d ->
                        if (idx > 0) EditorialHairline()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = d.claim,
                                color = palette.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = d.finding,
                                color = palette.ink2,
                                fontSize = 12.5.sp,
                                lineHeight = 18.5.sp,
                            )
                            if (d.quote.isNotBlank()) {
                                EditorialPullQuote(
                                    text = d.quote,
                                    onClick = { onJumpToReaderBlock(d.blockId) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (hasEvidence) {
            val ev = post.evidence!!
            EditorialSection(kicker = spec.evidenceNoteLabel, meta = "审视提示") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (ev.method.isNotBlank()) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = spec.evidenceMethodLabel,
                                color = palette.ink,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = ev.method,
                                color = palette.ink2,
                                fontSize = 12.5.sp,
                                lineHeight = 18.5.sp,
                            )
                        }
                    }
                    if (ev.limits.isNotEmpty()) {
                        if (ev.method.isNotBlank()) EditorialHairline()
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = spec.evidenceLimitsLabel,
                                color = palette.ink,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            ev.limits.forEach { limit ->
                                Text(
                                    text = limit,
                                    color = palette.ink2,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.5.sp,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (hasUncert) {
            EditorialSection(kicker = spec.uncertainLabel, meta = "作者保留") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    post.uncertainties.forEachIndexed { idx, u ->
                        if (idx > 0) EditorialHairline()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = u.topic,
                                color = palette.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = u.note,
                                color = palette.ink2,
                                fontSize = 12.5.sp,
                                lineHeight = 18.5.sp,
                            )
                            if (u.quote.isNotBlank()) {
                                EditorialPullQuote(
                                    text = u.quote,
                                    onClick = { onJumpToReaderBlock(u.blockId) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (spec.postTools.isNotEmpty()) {
            EditorialSection(kicker = "本章按需工具", meta = "${spec.postTools.size} 项") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    spec.postTools.forEach { pt ->
                        val isReady = pt.toolId in readyToolIds
                        val isRunning = pt.toolId in runningToolIds
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .clickable { onOpenPostTool(pt) },
                            color = palette.surfaceSubtle,
                            shape = RoundedCornerShape(palette.cornerButton),
                            border = if (palette.isEink) BorderStroke(palette.borderWidth, palette.lineStrong) else null,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = pt.label,
                                        color = palette.ink,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = when {
                                            isRunning -> "生成中…"
                                            isReady -> "已就绪"
                                            else -> "按需生成"
                                        },
                                        color = if (isReady) palette.pine else palette.ink3,
                                        fontSize = 11.5.sp,
                                    )
                                }
                                Text(
                                    text = "↗",
                                    color = palette.cinnabar,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (post.scopeNote.isNotBlank()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                EditorialHairline()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .clickable { scopeExpanded = !scopeExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "内容范围说明",
                        color = palette.ink3,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = if (scopeExpanded) "收起" else "展开",
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                    )
                }
                AnimatedVisibility(visible = scopeExpanded) {
                    Text(
                        text = post.scopeNote,
                        color = palette.ink2,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }
        }

        if (isCurated) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                EditorialLinkButton(
                    label = "↻ 重新生成三态伴读",
                    onClick = onRegenerateGuide,
                )
            }
        }
    }
}

@Composable
internal fun CompanionGlossaryView(
    spec: CompanionProfileSpec,
    entries: List<CompanionGlossaryEntry>,
    focusedTerm: String,
    onClose: () -> Unit,
    onJumpToReaderBlock: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    val concepts = remember(entries) { entries.filter { it.group == "concept" } }
    val bgs = remember(entries) { entries.filter { it.group != "concept" } }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditorialLinkButton(label = "← 返回伴读", onClick = onClose)
            Text(
                text = "共 ${entries.size} 词",
                color = palette.ink3,
                fontSize = 12.sp,
            )
        }

        if (entries.isEmpty()) {
            Text(
                text = "本章尚未提取出术语；生成精编三态伴读后将自动汇总。",
                color = palette.ink2,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
            return
        }

        if (concepts.isNotEmpty()) {
            GlossaryGroupSection(
                title = "作者核心概念",
                items = concepts,
                tagKind = "primary",
                focusedTerm = focusedTerm,
                onJumpToReaderBlock = onJumpToReaderBlock,
            )
        }
        if (bgs.isNotEmpty()) {
            GlossaryGroupSection(
                title = spec.termBadge,
                items = bgs,
                tagKind = "context",
                focusedTerm = focusedTerm,
                onJumpToReaderBlock = onJumpToReaderBlock,
            )
        }
    }
}

@Composable
private fun GlossaryGroupSection(
    title: String,
    items: List<CompanionGlossaryEntry>,
    tagKind: String,
    focusedTerm: String,
    onJumpToReaderBlock: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    EditorialSection(kicker = title, meta = items.size.toString()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { idx, item ->
                if (idx > 0) EditorialHairline()
                val focused = item.term == focusedTerm
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (focused) palette.cinnabarSoft else Color.Transparent)
                        .padding(vertical = 10.dp, horizontal = if (focused) 8.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = item.term,
                            color = palette.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        EditorialSoftTag(text = item.badge, kind = tagKind)
                    }
                    Text(
                        text = item.def,
                        color = palette.ink2,
                        fontSize = 12.5.sp,
                        lineHeight = 18.5.sp,
                    )
                    if (item.blocks.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            item.blocks.take(2).forEachIndexed { bi, bid ->
                                EditorialLinkButton(
                                    label = "定位第 ${bi + 1} 处 ↗",
                                    onClick = { onJumpToReaderBlock(bid) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorialSection(
    kicker: String,
    meta: String,
    content: @Composable () -> Unit,
) {
    val palette = BanReadTheme.palette
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = kicker,
                color = palette.ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
            )
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                )
            }
        }
        content()
    }
}

@Composable
private fun EditorialLeadQuote(
    text: String,
    accent: Color,
    meta: String = "",
) {
    val palette = BanReadTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(accent),
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = text,
                color = palette.ink,
                fontFamily = FontFamily.Serif,
                fontSize = 14.5.sp,
                lineHeight = 23.sp,
            )
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    color = palette.ink3,
                    fontSize = 11.5.sp,
                )
            }
        }
    }
}

@Composable
private fun EditorialPullQuote(
    text: String,
    onClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .background(palette.lineStrong),
        )
        Text(
            text = "“$text”",
            color = palette.ink2,
            fontFamily = FontFamily.Serif,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun EditorialLeftBarNote(
    label: String,
    body: String,
    accent: Color,
) {
    val palette = BanReadTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .fillMaxHeight()
                .background(accent),
        )
        Text(
            text = "$label$body",
            color = palette.ink2,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
        )
    }
}

@Composable
private fun EditorialFootnote(label: String, body: String) {
    val palette = BanReadTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EditorialHairline()
        Text(
            text = "$label$body",
            color = palette.ink3,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun EditorialHairline() {
    val palette = BanReadTheme.palette
    HorizontalDivider(
        thickness = if (palette.isEink) palette.borderWidth else 0.75.dp,
        color = palette.line,
    )
}

@Composable
private fun EditorialSoftTag(text: String, kind: String) {
    val palette = BanReadTheme.palette
    val (bg, fg) = when (kind) {
        "quote" -> palette.cinnabarSoft to palette.cinnabar
        "uncertain" -> palette.amberSoft to palette.amber
        "context" -> palette.surfaceSubtle to palette.indigo
        "rescued" -> palette.pineSoft to palette.pine
        "err" -> palette.dangerSoft to palette.danger
        else -> palette.surfaceSubtle to palette.ink2
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    val palette = BanReadTheme.palette
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            color = palette.ink3,
            fontSize = 11.5.sp,
        )
    }
}

@Composable
private fun EditorialPrimaryButton(
    label: String,
    onClick: () -> Unit,
    fillMaxWidth: Boolean = false,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier
            .then(if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier)
            .defaultMinSize(minHeight = 44.dp)
            .clickable(onClick = onClick),
        color = palette.cinnabar,
        shape = RoundedCornerShape(palette.cornerButton),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = palette.onAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun EditorialGhostButton(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .clickable(enabled = enabled, onClick = onClick),
        color = palette.surfaceSubtle,
        shape = RoundedCornerShape(palette.cornerButton),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = if (enabled) palette.ink2 else palette.disabledContent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun EditorialLinkButton(
    label: String,
    onClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = palette.cinnabar,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

internal fun displayGuideFor(state: CompanionUiState): Pair<AuditedArtifact.CompanionGuide, Boolean> {
    val curated = state.companionGuide
    if (curated != null && !state.isCompanionGuideStale) {
        return curated to true
    }
    val skeleton = state.companionGuideSkeleton ?: AuditedArtifact.CompanionGuide(
        readType = state.activeProfile?.readType?.raw.orEmpty(),
        genreLabel = if (state.isCompanionGuideStale) "自动骨架（正文已更新）" else "自动骨架（尚未精编）",
        pre = app.banread.model.CompanionPre(
            opening = if (state.isCompanionGuideStale) {
                "检测到本章正文已更新，原有精编稿已过期；点击上方按钮重新生成。"
            } else {
                "本章尚未生成精编三态伴读。你仍可直接阅读正文、生成三态伴读，或在划选句子后随文追问。"
            },
            scopeNote = "未生成精编稿前，不做无依据的全局概括或张力推断。",
        ),
        during = app.banread.model.CompanionDuring(
            notes = listOf(
                app.banread.model.CompanionDuringNote(
                    title = "随文阅读",
                    pctLabel = "全章",
                    action = "安静阅读",
                    actionKind = "context",
                    move = "划选任意段落即可说透这句、查词义/译注、拆解前提或直接提问。",
                    nextTip = "生成精编三态伴读后，可按站随查卡点扫障与原句高亮。",
                ),
            ),
        ),
    )
    return skeleton to false
}
