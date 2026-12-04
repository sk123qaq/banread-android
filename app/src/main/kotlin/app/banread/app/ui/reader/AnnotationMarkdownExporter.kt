package app.banread.app.ui.reader

import app.banread.model.AnnotationTokens
import app.banread.model.ChapterOrdinal
import app.banread.model.HighlightStyle
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingAnchor

private val colorLabels = mapOf(
    "YELLOW" to "黄色",
    "GREEN" to "绿色",
    "BLUE" to "蓝色",
    "PINK" to "粉色",
    "PURPLE" to "紫色",
)

fun formatAnnotationsAsMarkdown(
    bookTitle: String,
    annotations: List<NoteLogEntry>,
    chapterTitles: Map<ChapterOrdinal, String>,
): String {
    val title = bookTitle.ifBlank { "未命名书目" }
    val builder = StringBuilder()
    builder.append("# 《").append(title).append("》批注\n")
    if (annotations.isEmpty()) {
        builder.append("\n暂无批注。\n")
        return builder.toString()
    }
    val ordered = annotations.sortedWith(
        compareBy({ it.anchor.ordinal.value }, { it.updatedAtEpochMs }),
    )
    ordered.groupBy { it.anchor.ordinal }.forEach { (ordinal, entries) ->
        val pdfPage = entries.firstOrNull()?.anchor as? ReadingAnchor.PdfPage
        val chapterTitle = if (pdfPage != null) {
            "第 ${pdfPage.pageIndex + 1} 页"
        } else {
            chapterTitles[ordinal].orEmpty().ifBlank { "第 ${ordinal.value} 章" }
        }
        builder.append("\n## ").append(chapterTitle).append('\n')
        entries.forEach { entry ->
            builder.append('\n')
            val snippet = anchorSnippet(entry.anchor)
            if (AnnotationTokens.isBookmark(entry.colorToken)) {
                builder.append("- **书签**")
                if (snippet.isNotBlank()) {
                    builder.append("：").append(snippet)
                }
            } else {
                builder.append("- **").append(styleLabel(entry.colorToken)).append("**")
                if (snippet.isNotBlank()) {
                    builder.append("：「").append(snippet).append("」")
                }
            }
            builder.append('\n')
            if (entry.comment.isNotBlank()) {
                val comment = entry.comment.trim().replace("\n", "\n    ")
                builder.append("  - 笔记：").append(comment).append('\n')
            }
        }
    }
    return builder.toString()
}

private fun styleLabel(colorToken: String): String {
    val style = when (AnnotationTokens.parseStyle(colorToken)) {
        HighlightStyle.BACKGROUND -> "荧光块"
        HighlightStyle.SOLID -> "下划线"
        HighlightStyle.WAVY -> "波浪线"
    }
    val color = colorLabels[AnnotationTokens.parseColorKey(colorToken)] ?: "黄色"
    return "$style · $color"
}

private fun anchorSnippet(anchor: ReadingAnchor): String = when (anchor) {
    is ReadingAnchor.BlockOffset -> anchor.snippet
    is ReadingAnchor.ReflowCfi -> anchor.textQuote.exact
    is ReadingAnchor.PdfPage -> "第 ${anchor.pageIndex + 1} 页"
}
