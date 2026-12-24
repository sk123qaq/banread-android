package app.banread.app.ui.detail

import app.banread.app.ui.companion.CompanionArtifactFormatter
import app.banread.model.AnnotationTokens
import app.banread.model.CompanionQaTurn
import app.banread.model.HighlightStyle
import app.banread.model.WorkOutline

fun formatBookArchiveAsMarkdown(
    bookTitle: String,
    outline: WorkOutline?,
    entries: List<BookArchiveEntry>,
    sortOrder: ArchiveSortOrder,
    isPdfOnly: Boolean,
    qaTurnsByThread: Map<String, List<CompanionQaTurn>> = emptyMap(),
): String {
    val title = bookTitle.ifBlank { outline?.title.orEmpty() }.ifBlank { "未命名书目" }
    return buildString {
        append("# 《").append(title).append("》读书档案\n")
        if (entries.isEmpty()) {
            append("\n暂无可导出的档案内容。\n")
            return@buildString
        }
        val groups = groupBookArchiveEntries(entries, outline, sortOrder, isPdfOnly)
        groups.forEach { group ->
            append("\n## ").append(group.title).append('\n')
            group.items.forEach { item ->
                append('\n')
                when (item) {
                    is BookArchiveEntry.Annotation -> appendAnnotationMarkdown(item, outline, includeLocation = sortOrder == ArchiveSortOrder.BY_TIME)
                    is BookArchiveEntry.CompanionItem -> appendCompanionMarkdown(item, outline, includeLocation = sortOrder == ArchiveSortOrder.BY_TIME)
                    is BookArchiveEntry.QaThread -> appendQaMarkdown(
                        item = item,
                        outline = outline,
                        turns = qaTurnsByThread[item.thread.threadId].orEmpty(),
                        includeLocation = sortOrder == ArchiveSortOrder.BY_TIME,
                    )
                }
            }
        }
    }
}

private fun StringBuilder.appendAnnotationMarkdown(
    item: BookArchiveEntry.Annotation,
    outline: WorkOutline?,
    includeLocation: Boolean,
) {
    val entry = item.entry
    val snippet = archiveAnchorSnippet(entry)
    val locPrefix = if (includeLocation) {
        "[${resolveArchiveGroupTitle(outline, item.ordinal, item.pdfPageIndex)}] "
    } else {
        ""
    }
    if (item.isBookmark) {
        append("- ").append(locPrefix).append("**书签**")
        if (snippet.isNotBlank()) append("：").append(snippet)
    } else {
        val style = when (AnnotationTokens.parseStyle(entry.colorToken)) {
            HighlightStyle.BACKGROUND -> "荧光块"
            HighlightStyle.SOLID -> "下划线"
            HighlightStyle.WAVY -> "波浪线"
        }
        val color = archiveColorLabel(AnnotationTokens.parseColorKey(entry.colorToken))
        append("- ").append(locPrefix).append("**").append(style).append(" · ").append(color).append("**")
        if (snippet.isNotBlank()) append("：「").append(snippet).append("」")
    }
    append('\n')
    if (entry.comment.isNotBlank()) {
        val formatted = normalizeMultiline(entry.comment, "    ")
        append("  - 笔记：").append(formatted).append('\n')
    }
}

private fun StringBuilder.appendCompanionMarkdown(
    item: BookArchiveEntry.CompanionItem,
    outline: WorkOutline?,
    includeLocation: Boolean,
) {
    val archive = item.item
    val label = when {
        archive.isDesktopNote -> "桌面置顶笔记"
        archive.isDiagram -> "伴读图谱"
        else -> "伴读档案"
    }
    val pinTag = if (archive.isPinned) " · 已置顶" else ""
    val locPrefix = if (includeLocation) {
        "[${resolveArchiveGroupTitle(outline, item.ordinal, null)}] "
    } else {
        ""
    }
    append("### ").append(locPrefix).append(label).append(pinTag)
    val caption = archive.caption.ifBlank { archive.toolId.raw }
    append("：").append(caption).append("\n\n")
    val body = CompanionArtifactFormatter.formatArtifactAsMarkdown(archive.artifact)
        .lineSequence()
        .drop(1) // caption already emitted in section heading
        .joinToString("\n")
        .trim()
        .ifBlank { archive.summary.trim() }
    if (body.isNotBlank()) {
        val demoted = body.lineSequence().joinToString("\n") { line ->
            if (line.startsWith("#")) {
                val hashes = line.takeWhile { it == '#' }.length
                val rest = line.substring(hashes)
                "#".repeat((hashes + 3).coerceAtMost(6)) + rest
            } else {
                line
            }
        }
        append(demoted).append('\n')
    }
}

private fun StringBuilder.appendQaMarkdown(
    item: BookArchiveEntry.QaThread,
    outline: WorkOutline?,
    turns: List<CompanionQaTurn>,
    includeLocation: Boolean,
) {
    val thread = item.thread
    val locPrefix = if (includeLocation) {
        "[${resolveArchiveGroupTitle(outline, item.ordinal, null)}] "
    } else {
        ""
    }
    append("### ").append(locPrefix).append("历史追问：")
        .append(thread.previewTitle.ifBlank { "未命名对话" })
        .append("（").append(thread.turnCount).append(" 条）\n")
    if (turns.isEmpty()) {
        append("\n- ").append(thread.previewTitle).append('\n')
        return
    }
    turns.sortedBy { it.turnIndex }.forEach { turn ->
        val roleLabel = if (turn.role == "user") "问" else "答"
        append("\n**").append(roleLabel).append("**：").append(turn.content.trim()).append('\n')
    }
}

private fun normalizeMultiline(text: String, indent: String): String =
    text.replace("\r\n", "\n")
        .replace('\r', '\n')
        .trim()
        .replace("\n", "\n$indent")
