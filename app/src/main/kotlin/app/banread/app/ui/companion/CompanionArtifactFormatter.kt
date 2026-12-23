package app.banread.app.ui.companion

import app.banread.model.AuditedArtifact
import app.banread.model.ExtItem
import app.banread.model.Provenance
import app.banread.model.TokenEstimate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.Locale

/**
 * 纯函数投影层：把伴读产物转成可导出的 Markdown、追问上下文摘要，以及抽屉手势/文案的数值常量。
 * 所有函数保持无副作用，方便直接单测。
 */
object CompanionArtifactFormatter {

    fun formatArtifactAsMarkdown(artifact: AuditedArtifact): String = buildString {
        append("# ").append(artifact.caption.ifBlank { "伴读产物" }).append("\n\n")
        if (artifact.summary.isNotBlank()) {
            append(artifact.summary.trim()).append("\n\n")
        }
        when (artifact) {
            is AuditedArtifact.MarkdownReadCard -> append(artifact.markdown.trim()).append('\n')
            is AuditedArtifact.ExtensionDossier -> {
                if (artifact.sections.isNotEmpty()) {
                    artifact.sections.forEach { section ->
                        append("## ").append(section.title).append("\n\n")
                        section.items.forEach { item -> appendExtensionItem(item) }
                    }
                } else {
                    artifact.items.forEach { item -> appendExtensionItem(item) }
                }
            }
            is AuditedArtifact.FallbackList -> {
                artifact.items.forEach { item ->
                    append("- **").append(item.label.trim()).append("** ").append(item.detail.trim())
                    appendProvenance(item.source, item.blocks.map { it.value })
                    append('\n')
                }
            }
            is AuditedArtifact.StructuredDiagram -> {
                if (artifact.readingNote.isNotBlank()) {
                    append("> ").append(artifact.readingNote.trim()).append("\n\n")
                }
                appendStructuredDiagramBody(artifact)
            }
            is AuditedArtifact.CompanionGuide -> appendCompanionGuide(artifact)
        }
        if (artifact.readingNote.isNotBlank() && artifact !is AuditedArtifact.StructuredDiagram && artifact !is AuditedArtifact.CompanionGuide) {
            append("\n---\n\n> ").append(artifact.readingNote.trim()).append('\n')
        }
    }

    private fun StringBuilder.appendCompanionGuide(guide: AuditedArtifact.CompanionGuide) {
        if (guide.genreLabel.isNotBlank() || guide.readMinutes.isNotBlank()) {
            append(listOf(guide.genreLabel, guide.readMinutes).filter { it.isNotBlank() }.joinToString(" · "))
            append("\n\n")
        }
        if (guide.pre.opening.isNotBlank()) {
            append("## 读前\n\n").append(guide.pre.opening).append("\n\n")
        }
        if (guide.pre.stops.isNotEmpty()) {
            append("### 阅读路标\n\n")
            guide.pre.stops.forEachIndexed { idx, s ->
                append(idx + 1).append(". **").append(s.title).append("**")
                if (s.pctLabel.isNotBlank()) append("（").append(s.pctLabel).append('）')
                if (s.desc.isNotBlank()) append("：").append(s.desc)
                append('\n')
            }
            append('\n')
        }
        if (guide.during.notes.isNotEmpty()) {
            append("## 读中\n\n")
            guide.during.notes.forEach { n ->
                append("### ").append(n.title)
                if (n.pctLabel.isNotBlank()) append("（").append(n.pctLabel).append('）')
                append('\n')
                if (n.move.isNotBlank()) append(n.move).append('\n')
                n.quotes.forEach { q -> append("> “").append(q.text).append("”\n") }
                append('\n')
            }
        }
        append("## 读后\n\n")
        if (guide.post.coreThesis.isNotBlank()) {
            append("**核心论点**：").append(guide.post.coreThesis).append("\n\n")
        }
        guide.post.hooks.forEach { h ->
            append("- **").append(h.headline).append("**")
            if (h.quote.isNotBlank()) append(" — “").append(h.quote).append('”')
            append('\n')
        }
    }

    fun formatArtifactContextSummary(artifact: AuditedArtifact, maxChars: Int = 1200): String {
        val full = when (artifact) {
            is AuditedArtifact.MarkdownReadCard -> artifact.markdown
            is AuditedArtifact.ExtensionDossier -> buildString {
                append(artifact.caption).append('\n')
                val all = if (artifact.sections.isNotEmpty()) {
                    artifact.sections.flatMap { section -> section.items.map { section.title to it } }
                } else {
                    artifact.items.map { null to it }
                }
                all.forEach { (sectionTitle, item) ->
                    if (sectionTitle != null) append('[').append(sectionTitle).append("] ")
                    append(item.title.trim())
                    if (item.body.isNotBlank()) append("：").append(item.body.trim())
                    if (item.blocks.isNotEmpty()) append(' ').append(item.blocks.joinToString(" ") { "[${it.value}]" })
                    append('\n')
                }
            }
            is AuditedArtifact.FallbackList -> artifact.items.joinToString("\n") { "${it.label}：${it.detail}" }
            is AuditedArtifact.StructuredDiagram -> formatArtifactAsMarkdown(artifact)
            is AuditedArtifact.CompanionGuide -> buildString {
                if (artifact.pre.opening.isNotBlank()) append("开卷：").append(artifact.pre.opening).append('\n')
                if (artifact.post.coreThesis.isNotBlank()) append("核心论点：").append(artifact.post.coreThesis).append('\n')
                artifact.pre.stops.take(5).forEach { append("路标：").append(it.title).append(" — ").append(it.desc).append('\n') }
                artifact.post.hooks.take(3).forEach { append("锚点：").append(it.headline).append('\n') }
            }
        }
        val clean = full.trim()
        if (clean.length <= maxChars) return clean
        return clean.take(maxChars).trimEnd() + "…"
    }

    fun extraFieldDisplayLabel(key: String): String? = when (key.trim()) {
        "work_ref" -> "对照著作"
        "stance" -> "立场"
        "method_type" -> "研究方法"
        "bias_tag" -> "识别局限"
        "bias_type" -> "视角盲区"
        "era_region" -> "时空坐标"
        "role_badge", "role_tag" -> "角色"
        "pitfall" -> "常见误区"
        "root_cause" -> "根因"
        "fix" -> "修正"
        "symbol" -> "符号"
        "term" -> "术语"
        "intuition" -> "直觉"
        "incentive" -> "激励"
        "constraint" -> "约束"
        "strategy" -> "策略"
        "case" -> "案例"
        "definition" -> "定义"
        "section" -> null
        else -> null
    }

    fun formatTokenCount(tokens: Long): String {
        if (tokens <= 0L) return "0"
        return when {
            tokens < 1_000L -> tokens.toString()
            tokens < 1_000_000L -> String.format(Locale.US, "%.1fK", tokens / 1_000.0)
            else -> String.format(Locale.US, "%.1fM", tokens / 1_000_000.0)
        }
    }

    fun formatTokenEstimateLabel(estimate: TokenEstimate?): String? {
        estimate ?: return null
        val total = estimate.estimatedInputTokens + estimate.estimatedOutputTokens
        return "约 ${formatTokenCount(total)} tokens"
    }

    fun detentFraction(detent: CompanionDetent, isLandscape: Boolean): Float = when (detent) {
        CompanionDetent.CLOSED -> 0f
        CompanionDetent.PEEK -> if (isLandscape) 0.32f else 0.20f
        CompanionDetent.HALF -> if (isLandscape) 0.74f else 0.60f
        CompanionDetent.FULL -> if (isLandscape) 0.95f else 0.92f
    }

    /**
     * 拖拽结束时吸附到最近档位；从 PEEK 继续下滑或拖到极低高度直接关闭抽屉。
     */
    fun snapCompanionDetent(
        ratio: Float,
        startDetent: CompanionDetent,
        dragDeltaPx: Float,
        dismissThresholdPx: Float,
        isLandscape: Boolean,
    ): CompanionDetent {
        if (startDetent == CompanionDetent.CLOSED) return CompanionDetent.CLOSED
        if (dragDeltaPx > 0f && dragDeltaPx >= dismissThresholdPx) {
            val peek = detentFraction(CompanionDetent.PEEK, isLandscape)
            if (startDetent == CompanionDetent.PEEK || ratio < peek) return CompanionDetent.CLOSED
        }
        if (ratio <= 0.12f) return CompanionDetent.CLOSED
        val candidates = listOf(CompanionDetent.PEEK, CompanionDetent.HALF, CompanionDetent.FULL)
        return candidates.minByOrNull { detent ->
            kotlin.math.abs(detentFraction(detent, isLandscape) - ratio)
        } ?: CompanionDetent.HALF
    }

    fun dynamicQaPlaceholder(scopeChoice: CompanionScopeChoice, activeToolLabel: String?): String =
        when (scopeChoice) {
            CompanionScopeChoice.SELECTION -> "就所选段落追问…"
            CompanionScopeChoice.CHAPTER -> activeToolLabel
                ?.takeIf { it.isNotBlank() }
                ?.let { "就「$it」继续追问…" }
                ?: "就本章追问…"
        }

    private fun StringBuilder.appendExtensionItem(item: ExtItem) {
        append("### ").append(item.title.trim()).append('\n')
        if (item.body.isNotBlank()) {
            append(item.body.trim()).append('\n')
        } else if (item.text.isNotBlank()) {
            append(item.text.trim()).append('\n')
        }
        val extras = item.extraFields.entries.mapNotNull { (key, value) ->
            val label = extraFieldDisplayLabel(key) ?: return@mapNotNull null
            "$label：$value"
        }
        if (extras.isNotEmpty()) {
            append("- ").append(extras.joinToString(" · ")).append('\n')
        }
        if (item.checked != null) {
            append("- 完成状态：").append(if (item.checked == true) "已勾选" else "未勾选").append('\n')
        }
        appendProvenance(item.source, item.blocks.map { it.value })
        append('\n')
    }

    private fun StringBuilder.appendProvenance(source: Provenance, blocks: List<String>) {
        val badge = when (source) {
            Provenance.SOURCE_TEXT -> "[原文]"
            Provenance.SUPPLEMENT -> "[补充]"
        }
        append(badge)
        if (blocks.isNotEmpty()) {
            append(' ').append(blocks.joinToString(" ") { "[$it]" })
        }
    }

    private fun StringBuilder.appendStructuredDiagramBody(artifact: AuditedArtifact.StructuredDiagram) {
        val data = artifact.data
        val bp = artifact.blueprint.trim()
        when {
            bp == "chapter_map" || ("sections" in data && ("terms" in data || hasSectionNodes(data))) ->
                appendChapterMap(data)
            bp == "parallel_timeline" || ("lanes" in data && "rows" in data) ->
                appendParallelTimeline(data)
            "columns" in data && "rows" in data ->
                appendMatrix(data)
            "quadrants" in data ->
                appendQuadrant(data)
            bp == "sensitivity_chart" || "regimes" in data ->
                appendSensitivity(data)
            bp == "metric_chart" || "series" in data ->
                appendMetric(data)
            "nodes" in data || "edges" in data ->
                appendDagOrSpatial(data)
            "points" in data || "items" in data ->
                appendCurve(data)
            data.str("mode").equals("not_applicable", ignoreCase = true) ||
                data.str("not_applicable_reason").isNotBlank() ||
                data.str("reason").isNotBlank() ->
                appendNotApplicable(data)
            else -> appendGenericJsonObject(data, indent = 0)
        }
    }

    private fun hasSectionNodes(data: JsonObject): Boolean {
        val sections = data["sections"] as? JsonArray ?: return false
        return sections.any { (it as? JsonObject)?.containsKey("nodes") == true }
    }

    private fun StringBuilder.appendChapterMap(data: JsonObject) {
        val sections = (data["sections"] as? JsonArray).orEmpty()
        val terms = (data["terms"] as? JsonArray).orEmpty()
        for (secEl in sections) {
            val sec = secEl as? JsonObject ?: continue
            val title = sec.str("title").ifBlank { "章节小节" }
            append("## ").append(title)
            val secBlocks = sec.blockList()
            val hasSource = sec.containsKey("source")
            if (hasSource || secBlocks.isNotEmpty()) {
                append(' ')
                appendProvenance(sec.provenanceOrNull() ?: Provenance.SOURCE_TEXT, secBlocks)
            }
            append("\n\n")
            val secSummary = sec.str("summary")
            if (secSummary.isNotBlank()) {
                append(secSummary).append("\n\n")
            }
            val nodes = (sec["nodes"] as? JsonArray).orEmpty()
            for (nodeEl in nodes) {
                val nd = nodeEl as? JsonObject ?: continue
                val nodeSummary = nd.str("summary").ifBlank { nd.str("label") }
                if (nodeSummary.isBlank()) continue
                val isCore = nd.str("importance").equals("core", ignoreCase = true)
                append("- ")
                if (isCore) append("**核心** · ")
                append(nodeSummary)
                appendJsonProvenance(nd, leadingSpace = true)
                append('\n')
            }
            if (nodes.isNotEmpty()) append('\n')
        }
        if (terms.isNotEmpty()) {
            append("## 核心术语\n\n")
            for (termEl in terms) {
                val termObj = termEl as? JsonObject ?: continue
                val termName = termObj.str("term")
                if (termName.isBlank()) continue
                val def = termObj.str("definition")
                append("- **").append(termName).append("**")
                if (def.isNotBlank()) append("：").append(def)
                appendJsonProvenance(termObj, leadingSpace = true)
                append('\n')
            }
            append('\n')
        }
        if (sections.isEmpty() && terms.isEmpty()) {
            appendNotApplicable(data)
        }
    }

    private fun StringBuilder.appendDagOrSpatial(data: JsonObject) {
        val mode = data.str("mode").lowercase()
        val nodes = (data["nodes"] as? JsonArray).orEmpty()
        val edges = (data["edges"] as? JsonArray).orEmpty()
        if (mode == "not_applicable" || (nodes.isEmpty() && edges.isEmpty())) {
            appendNotApplicable(data)
            return
        }
        val stageNote = data.str("stage_desc").ifBlank { data.str("scope_note") }
        if (stageNote.isNotBlank()) {
            append(stageNote).append("\n\n")
        }
        val idToLabel = linkedMapOf<String, String>()
        if (nodes.isNotEmpty()) {
            append("## 要点\n\n")
            for (el in nodes) {
                val nd = el as? JsonObject ?: continue
                val id = nd.str("id")
                val label = nd.str("label").ifBlank { nd.str("title") }.ifBlank { id }
                if (id.isNotBlank() && label.isNotBlank()) idToLabel[id] = label
                if (label.isBlank()) continue
                val detail = nd.str("detail").ifBlank { nd.str("note") }
                append("- **").append(label).append("**")
                if (detail.isNotBlank()) append("：").append(detail)
                appendJsonProvenance(nd, leadingSpace = true)
                append('\n')
            }
            append('\n')
        }
        if (edges.isNotEmpty()) {
            append("## 关系\n\n")
            for (el in edges) {
                val edge = el as? JsonObject ?: continue
                val fromRaw = edge.str("from")
                val toRaw = edge.str("to")
                val fromLabel = idToLabel[fromRaw] ?: fromRaw
                val toLabel = idToLabel[toRaw] ?: toRaw
                if (fromLabel.isBlank() && toLabel.isBlank()) continue
                val edgeLabel = edge.str("label")
                val edgeNote = edge.str("note")
                append("- ").append(fromLabel).append(" → ").append(toLabel)
                if (edgeLabel.isNotBlank()) append("（").append(edgeLabel).append("）")
                if (edgeNote.isNotBlank()) append("：").append(edgeNote)
                append('\n')
            }
            append('\n')
        }
        val loops = (data["loops"] as? JsonArray).orEmpty()
        if (loops.isNotEmpty()) {
            append("## 反馈环\n\n")
            for (el in loops) {
                val lbl = when (el) {
                    is JsonObject -> el.str("label").ifBlank { el.str("name") }
                    is JsonPrimitive -> el.contentOrNull?.trim().orEmpty()
                    else -> ""
                }
                if (lbl.isNotBlank()) append("- ").append(lbl).append('\n')
            }
            append('\n')
        }
    }

    private fun StringBuilder.appendMatrix(data: JsonObject) {
        val cols = (data["columns"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
        val rows = (data["rows"] as? JsonArray).orEmpty()
        if (rows.isEmpty()) {
            appendNotApplicable(data)
            return
        }
        for (rowEl in rows) {
            val row = rowEl as? JsonObject ?: continue
            val key = row.str("key").ifBlank { row.str("term") }.ifBlank { "条目" }
            val origTerm = row.str("original_term").ifBlank { row.str("orig_term") }
            append("- **").append(key).append("**")
            if (origTerm.isNotBlank()) append("（").append(origTerm).append("）")
            appendJsonProvenance(row, leadingSpace = true)
            append('\n')
            val fieldValues = listOf(
                (cols.getOrNull(1) ?: "说明") to row.str("everyday").ifBlank { row.str("col1") },
                (cols.getOrNull(2) ?: "作者界定") to row.str("author").ifBlank { row.str("col2") },
                (cols.getOrNull(3) ?: "补充") to row.str("extra").ifBlank { row.str("col3") },
            )
            for ((colLabel, value) in fieldValues) {
                if (value.isNotBlank()) {
                    append("  - ").append(colLabel).append("：").append(value).append('\n')
                }
            }
        }
        append('\n')
    }

    private fun StringBuilder.appendSensitivity(data: JsonObject) {
        if (data.str("mode").equals("not_applicable", ignoreCase = true)) {
            appendNotApplicable(data)
            return
        }
        val regimes = (data["regimes"] as? JsonArray).orEmpty()
        if (regimes.isNotEmpty()) {
            val parameter = data.str("parameter")
            if (parameter.isNotBlank()) {
                append("控制参数：").append(parameter).append("\n\n")
            }
            for (el in regimes) {
                val rg = el as? JsonObject ?: continue
                val range = rg.str("range").ifBlank { rg.str("condition") }
                val threshold = rg.str("threshold")
                val stateText = rg.str("state").ifBlank { rg.str("outcome") }
                val mechanism = rg.str("mechanism").ifBlank { rg.str("detail") }
                append("- **").append(range.ifBlank { stateText.ifBlank { "区间" } }).append("**")
                if (threshold.isNotBlank()) append("（阈值：").append(threshold).append("）")
                if (stateText.isNotBlank() && stateText != range) append("：").append(stateText)
                if (mechanism.isNotBlank()) append(" — ").append(mechanism)
                appendJsonProvenance(rg, leadingSpace = true)
                append('\n')
            }
            append('\n')
            return
        }
        appendCurve(data)
    }

    private fun StringBuilder.appendMetric(data: JsonObject) {
        if (data.str("mode").equals("not_applicable", ignoreCase = true)) {
            appendNotApplicable(data)
            return
        }
        val yLabel = data.str("yLabel")
        val unit = data.str("unit")
        if (yLabel.isNotBlank()) {
            append("指标维度：").append(yLabel)
            if (unit.isNotBlank()) append("（单位：").append(unit).append("）")
            append("\n\n")
        }
        val series = (data["series"] as? JsonArray).orEmpty()
        if (series.isEmpty()) {
            appendNotApplicable(data)
            return
        }
        for (sEl in series) {
            val sObj = sEl as? JsonObject ?: continue
            val name = sObj.str("name").ifBlank { sObj.str("label") }.ifBlank { "数据序列" }
            append("## ").append(name).append("\n\n")
            val pts = (sObj["points"] as? JsonArray).orEmpty()
            for (pEl in pts) {
                val pt = pEl as? JsonObject ?: continue
                val x = pt.str("x").ifBlank { pt.str("beat") }.ifBlank { pt.str("label") }
                val value = formatJsonNumber(pt["value"] ?: pt["tension"])
                val note = pt.str("note")
                append("- **").append(x).append("**：").append(value)
                if (unit.isNotBlank()) append(unit)
                if (note.isNotBlank()) append("（").append(note).append("）")
                appendJsonProvenance(pt, leadingSpace = true)
                append('\n')
            }
            append('\n')
        }
    }

    private fun StringBuilder.appendCurve(data: JsonObject) {
        val xLabel = data.str("xLabel")
        val yLabel = data.str("yLabel")
        val unit = data.str("unit")
        if (xLabel.isNotBlank() || yLabel.isNotBlank()) {
            val axis = listOf(xLabel, yLabel).filter { it.isNotBlank() }.joinToString(" × ")
            append("维度：").append(axis)
            if (unit.isNotBlank()) append("（单位：").append(unit).append("）")
            append("\n\n")
        }
        val points = (data["points"] as? JsonArray) ?: (data["items"] as? JsonArray)
        if (points == null || points.isEmpty()) {
            appendNotApplicable(data)
            return
        }
        for (pEl in points) {
            val pt = pEl as? JsonObject ?: continue
            val beat = pt.str("beat").ifBlank { pt.str("x") }.ifBlank { pt.str("label") }.ifBlank { "节点" }
            val value = formatJsonNumber(pt["y"] ?: pt["tension"] ?: pt["value"])
            val emotion = pt.str("emotion")
            val note = pt.str("note")
            append("- **").append(beat).append("**")
            if (value.isNotBlank()) {
                append("（").append(value).append(unit).append("）")
            }
            if (emotion.isNotBlank()) append("：").append(emotion)
            if (note.isNotBlank() && note != emotion) {
                append(if (emotion.isNotBlank()) " · " else "：").append(note)
            }
            appendJsonProvenance(pt, leadingSpace = true)
            append('\n')
        }
        append('\n')
    }

    private fun StringBuilder.appendParallelTimeline(data: JsonObject) {
        val lanes = (data["lanes"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
            .orEmpty()
        val rows = (data["rows"] as? JsonArray).orEmpty()
        for (rEl in rows) {
            val row = rEl as? JsonObject ?: continue
            val time = row.str("time").ifBlank { "时间点" }
            append("## ").append(time).append("\n\n")
            val cells = (row["cells"] as? JsonArray).orEmpty()
            cells.forEachIndexed { idx, cEl ->
                val cell = cEl as? JsonObject ?: return@forEachIndexed
                val lane = lanes.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: "泳道${idx + 1}"
                val title = cell.str("title").ifBlank { "事件" }
                val note = cell.str("note")
                append("- **").append(lane).append("**：").append(title)
                if (note.isNotBlank()) append(" — ").append(note)
                appendJsonProvenance(cell, leadingSpace = true)
                append('\n')
            }
            append('\n')
        }
        val aftermath = (data["aftermath"] as? JsonArray).orEmpty()
        if (aftermath.isNotEmpty()) {
            append("## 后续影响\n\n")
            for (aEl in aftermath) {
                val af = aEl as? JsonObject ?: continue
                val title = af.str("title")
                val body = af.str("body").ifBlank { af.str("detail") }
                append("- ")
                if (title.isNotBlank()) append("**").append(title).append("**")
                if (body.isNotBlank()) {
                    if (title.isNotBlank()) append("：")
                    append(body)
                }
                appendJsonProvenance(af, leadingSpace = true)
                append('\n')
            }
            append('\n')
        }
    }

    private fun StringBuilder.appendQuadrant(data: JsonObject) {
        val xAxis = data.str("xAxis")
        val yAxis = data.str("yAxis")
        if (xAxis.isNotBlank() || yAxis.isNotBlank()) {
            append("坐标：").append(listOf(xAxis, yAxis).filter { it.isNotBlank() }.joinToString(" × ")).append("\n\n")
        }
        val quadrants = (data["quadrants"] as? JsonArray).orEmpty()
        for (qEl in quadrants) {
            val q = qEl as? JsonObject ?: continue
            val title = q.str("title").ifBlank { q.str("pos") }.ifBlank { "象限" }
            val actionHint = q.str("action_hint")
            append("## ").append(title)
            if (actionHint.isNotBlank()) append("（").append(actionHint).append("）")
            append("\n\n")
            val items = (q["items"] as? JsonArray).orEmpty()
            for (itEl in items) {
                val item = itEl as? JsonObject ?: continue
                val text = item.str("text")
                if (text.isBlank()) continue
                append("- ").append(text)
                appendJsonProvenance(item, leadingSpace = true)
                append('\n')
            }
            append('\n')
        }
    }

    private fun StringBuilder.appendNotApplicable(data: JsonObject) {
        val reason = data.str("not_applicable_reason")
            .ifBlank { data.str("reason") }
            .ifBlank { data.str("note") }
            .ifBlank { "当前章节暂无适用的结构化图表。" }
        append(reason).append("\n\n")
        val highlights = (data["highlights"] as? JsonArray).orEmpty()
        for (hEl in highlights) {
            val hl = hEl as? JsonObject ?: continue
            val title = hl.str("title")
            val text = hl.str("detail").ifBlank { hl.str("text") }
            if (title.isBlank() && text.isBlank()) continue
            append("- ")
            if (title.isNotBlank()) append("**").append(title).append("**")
            if (text.isNotBlank()) {
                if (title.isNotBlank()) append("：")
                append(text)
            }
            appendJsonProvenance(hl, leadingSpace = true)
            append('\n')
        }
        if (highlights.isNotEmpty()) append('\n')
    }

    private const val MAX_GENERIC_JSON_DEPTH = 6

    private fun StringBuilder.appendGenericJsonObject(obj: JsonObject, indent: Int) {
        val pad = "  ".repeat(indent)
        if (indent >= MAX_GENERIC_JSON_DEPTH) {
            append(pad).append("- …（深层结构已截断）\n")
            return
        }
        for ((k, v) in obj) {
            when (v) {
                is JsonNull -> Unit
                is JsonPrimitive -> {
                    val txt = v.contentOrNull?.trim().orEmpty()
                    if (txt.isNotEmpty()) {
                        append(pad).append("- **").append(k).append("**：").append(txt).append('\n')
                    }
                }
                is JsonObject -> {
                    if (v.isNotEmpty()) {
                        append(pad).append("- **").append(k).append("**\n")
                        appendGenericJsonObject(v, indent + 1)
                    }
                }
                is JsonArray -> {
                    if (v.isNotEmpty()) {
                        append(pad).append("- **").append(k).append("**\n")
                        appendGenericJsonArray(v, indent + 1)
                    }
                }
            }
        }
    }

    private fun StringBuilder.appendGenericJsonArray(arr: JsonArray, indent: Int) {
        val pad = "  ".repeat(indent)
        if (indent >= MAX_GENERIC_JSON_DEPTH) {
            append(pad).append("- …（深层结构已截断）\n")
            return
        }
        for (el in arr) {
            when (el) {
                is JsonNull -> Unit
                is JsonPrimitive -> {
                    val txt = el.contentOrNull?.trim().orEmpty()
                    if (txt.isNotEmpty()) append(pad).append("- ").append(txt).append('\n')
                }
                is JsonObject -> appendGenericJsonObject(el, indent)
                is JsonArray -> appendGenericJsonArray(el, indent + 1)
            }
        }
    }

    private fun StringBuilder.appendJsonProvenance(obj: JsonObject, leadingSpace: Boolean) {
        val blocks = obj.blockList()
        val prov = obj.provenanceOrNull()
        if (prov == null && blocks.isEmpty()) return
        if (leadingSpace) append(' ')
        appendProvenance(prov ?: Provenance.SOURCE_TEXT, blocks)
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.blockList(): List<String> =
        when (val raw = this["blocks"]) {
            is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            is JsonPrimitive -> listOfNotNull(raw.contentOrNull?.trim()?.takeIf { it.isNotEmpty() })
            else -> emptyList()
        }

    private fun JsonObject.provenanceOrNull(): Provenance? {
        val raw = (this["source"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return if (raw in setOf("补充", "ext", "external", "SUPPLEMENT")) {
            Provenance.SUPPLEMENT
        } else {
            Provenance.SOURCE_TEXT
        }
    }

    private fun formatJsonNumber(el: JsonElement?): String {
        val prim = el as? JsonPrimitive ?: return ""
        val d = prim.doubleOrNull ?: prim.contentOrNull?.trim()?.toDoubleOrNull()
        if (d != null) {
            return if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()
        }
        return prim.contentOrNull?.trim().orEmpty()
    }
}
