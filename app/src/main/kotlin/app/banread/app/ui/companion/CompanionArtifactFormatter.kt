package app.banread.app.ui.companion

import app.banread.model.AuditedArtifact
import app.banread.model.ExtItem
import app.banread.model.Provenance
import app.banread.model.TokenEstimate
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
                append("```json\n").append(artifact.data.toString()).append("\n```\n")
            }
        }
        if (artifact.readingNote.isNotBlank() && artifact !is AuditedArtifact.StructuredDiagram) {
            append("\n---\n\n> ").append(artifact.readingNote.trim()).append('\n')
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
            is AuditedArtifact.StructuredDiagram -> listOf(artifact.caption, artifact.summary, artifact.data.toString())
                .filter { it.isNotBlank() }
                .joinToString("\n")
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
}
