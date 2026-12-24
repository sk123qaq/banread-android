package app.banread.app.ui.detail

import app.banread.model.AnnotationTokens
import app.banread.model.AuditedArtifact
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionArchiveItem
import app.banread.model.CompanionQaThreadSummary
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingAnchor
import app.banread.model.WorkOutline

enum class ArchiveFilter(val label: String) {
    ALL("全部"),
    HIGHLIGHT("高亮"),
    WITH_NOTE("含笔记"),
    BOOKMARK("书签"),
    COMPANION("AI 伴读"),
    DESKTOP_NOTE("桌面旁批"),
    QA("追问"),
    PINNED("已置顶"),
}

enum class ArchiveSortOrder(val label: String) {
    BY_CHAPTER("按章节"),
    BY_TIME("按时间"),
}

val archiveHighlightColorKeys = listOf("YELLOW", "GREEN", "BLUE", "PINK", "PURPLE")

sealed interface BookArchiveEntry {
    val key: String
    val ordinal: ChapterOrdinal?
    val pdfPageIndex: Int?
    val updatedAtMs: Long
    val isPinned: Boolean

    data class Annotation(
        val entry: NoteLogEntry,
        override val ordinal: ChapterOrdinal?,
        override val pdfPageIndex: Int?,
        override val updatedAtMs: Long,
    ) : BookArchiveEntry {
        override val key: String get() = "note_${entry.noteId}"
        override val isPinned: Boolean get() = false
        val isBookmark: Boolean get() = AnnotationTokens.isBookmark(entry.colorToken)
    }

    data class CompanionItem(
        val item: CompanionArchiveItem,
        override val ordinal: ChapterOrdinal?,
        override val updatedAtMs: Long,
    ) : BookArchiveEntry {
        override val key: String get() = "archive_${item.scopeKey}_${item.toolId.raw}_${item.promptVersion}"
        override val pdfPageIndex: Int? get() = null
        override val isPinned: Boolean get() = item.isPinned
    }

    data class QaThread(
        val thread: CompanionQaThreadSummary,
        override val ordinal: ChapterOrdinal?,
        override val updatedAtMs: Long,
    ) : BookArchiveEntry {
        override val key: String get() = "qa_${thread.threadId}"
        override val pdfPageIndex: Int? get() = null
        override val isPinned: Boolean get() = false
    }
}

data class BookArchiveGroup(
    val groupKey: String,
    val title: String,
    val ordinal: ChapterOrdinal?,
    val pdfPageIndex: Int?,
    val items: List<BookArchiveEntry>,
    val highlightCount: Int,
    val bookmarkCount: Int,
    val companionCount: Int,
    val qaCount: Int,
) {
    val badgeSummary: String
        get() = buildList {
            if (highlightCount > 0) add("$highlightCount 标")
            if (bookmarkCount > 0) add("$bookmarkCount 签")
            if (companionCount > 0) add("$companionCount 伴读")
            if (qaCount > 0) add("$qaCount 问")
        }.joinToString(" · ")
}

internal fun mergeBookArchiveEntries(
    notes: List<NoteLogEntry>,
    archiveItems: List<CompanionArchiveItem>,
    qaThreads: List<CompanionQaThreadSummary>,
): List<BookArchiveEntry> {
    val noteEntries = notes.map { note ->
        val pdfPage = (note.anchor as? ReadingAnchor.PdfPage)?.pageIndex
        BookArchiveEntry.Annotation(
            entry = note,
            ordinal = if (pdfPage != null) null else note.anchor.ordinal,
            pdfPageIndex = pdfPage,
            updatedAtMs = note.updatedAtEpochMs,
        )
    }
    val companionEntries = archiveItems.map { item ->
        BookArchiveEntry.CompanionItem(
            item = item,
            ordinal = item.ordinal,
            updatedAtMs = item.updatedAtMs,
        )
    }
    val qaEntries = qaThreads.map { thread ->
        BookArchiveEntry.QaThread(
            thread = thread,
            ordinal = thread.ordinal,
            updatedAtMs = thread.lastUpdatedAtMs,
        )
    }
    return noteEntries + companionEntries + qaEntries
}

internal fun filterBookArchiveEntries(
    entries: List<BookArchiveEntry>,
    outline: WorkOutline?,
    filter: ArchiveFilter,
    colorFilter: String?,
    query: String,
): List<BookArchiveEntry> {
    val normalizedQuery = query.trim().lowercase()
    return entries.filter { item ->
        val matchesType = when (filter) {
            ArchiveFilter.ALL -> true
            ArchiveFilter.HIGHLIGHT -> item is BookArchiveEntry.Annotation && !item.isBookmark
            ArchiveFilter.WITH_NOTE -> item is BookArchiveEntry.Annotation && item.entry.comment.isNotBlank()
            ArchiveFilter.BOOKMARK -> item is BookArchiveEntry.Annotation && item.isBookmark
            ArchiveFilter.COMPANION -> item is BookArchiveEntry.CompanionItem && !item.item.isDesktopNote
            ArchiveFilter.DESKTOP_NOTE -> item is BookArchiveEntry.CompanionItem && item.item.isDesktopNote
            ArchiveFilter.QA -> item is BookArchiveEntry.QaThread
            ArchiveFilter.PINNED -> item.isPinned
        }
        if (!matchesType) return@filter false

        val matchesColor = if (colorFilter == null) {
            true
        } else {
            item is BookArchiveEntry.Annotation &&
                !item.isBookmark &&
                AnnotationTokens.parseColorKey(item.entry.colorToken) == colorFilter
        }
        if (!matchesColor) return@filter false

        if (normalizedQuery.isEmpty()) return@filter true
        val chapterText = resolveArchiveGroupTitle(outline, item.ordinal, item.pdfPageIndex).lowercase()
        when (item) {
            is BookArchiveEntry.Annotation -> {
                val snippet = archiveAnchorSnippet(item.entry).lowercase()
                val comment = item.entry.comment.lowercase()
                snippet.contains(normalizedQuery) ||
                    comment.contains(normalizedQuery) ||
                    chapterText.contains(normalizedQuery)
            }
            is BookArchiveEntry.CompanionItem -> {
                val caption = item.item.caption.lowercase()
                val summary = item.item.summary.lowercase()
                val tool = item.item.toolId.raw.lowercase()
                val body = when (val artifact = item.item.artifact) {
                    is AuditedArtifact.MarkdownReadCard -> artifact.markdown.lowercase()
                    else -> ""
                }
                caption.contains(normalizedQuery) ||
                    summary.contains(normalizedQuery) ||
                    tool.contains(normalizedQuery) ||
                    body.contains(normalizedQuery) ||
                    chapterText.contains(normalizedQuery)
            }
            is BookArchiveEntry.QaThread -> {
                item.thread.previewTitle.lowercase().contains(normalizedQuery) ||
                    chapterText.contains(normalizedQuery)
            }
        }
    }
}

internal fun groupBookArchiveEntries(
    entries: List<BookArchiveEntry>,
    outline: WorkOutline?,
    sortOrder: ArchiveSortOrder,
    isPdfOnly: Boolean,
): List<BookArchiveGroup> {
    if (entries.isEmpty()) return emptyList()
    if (sortOrder == ArchiveSortOrder.BY_TIME) {
        val sorted = entries.sortedWith(
            compareByDescending<BookArchiveEntry> { it.updatedAtMs }
                .thenByDescending { it.isPinned },
        )
        return listOf(toArchiveGroup("time_all", "按时间倒序", null, null, sorted))
    }

    val buckets = entries.groupBy { entry ->
        when {
            entry.pdfPageIndex != null -> GroupBucketKey.PdfPage(entry.pdfPageIndex!!)
            entry.ordinal != null -> GroupBucketKey.Chapter(entry.ordinal!!)
            isPdfOnly -> GroupBucketKey.Global
            else -> GroupBucketKey.Global
        }
    }

    return buckets.entries
        .sortedWith(
            compareBy<Map.Entry<GroupBucketKey, List<BookArchiveEntry>>> { (key, _) ->
                when (key) {
                    is GroupBucketKey.Chapter -> 0
                    is GroupBucketKey.PdfPage -> 1
                    GroupBucketKey.Global -> 2
                }
            }.thenBy { (key, _) ->
                when (key) {
                    is GroupBucketKey.Chapter -> key.ordinal.value
                    is GroupBucketKey.PdfPage -> key.pageIndex
                    GroupBucketKey.Global -> Int.MAX_VALUE
                }
            },
        )
        .map { (bucketKey, items) ->
            val sortedItems = items.sortedWith(
                compareBy<BookArchiveEntry> { entryTypeOrder(it) }
                    .thenByDescending { it.isPinned }
                    .thenByDescending { it.updatedAtMs },
            )
            when (bucketKey) {
                is GroupBucketKey.Chapter -> toArchiveGroup(
                    groupKey = "ch_${bucketKey.ordinal.value}",
                    title = resolveArchiveGroupTitle(outline, bucketKey.ordinal, null),
                    ordinal = bucketKey.ordinal,
                    pdfPageIndex = null,
                    items = sortedItems,
                )
                is GroupBucketKey.PdfPage -> toArchiveGroup(
                    groupKey = "pdf_${bucketKey.pageIndex}",
                    title = "第 ${bucketKey.pageIndex + 1} 页",
                    ordinal = null,
                    pdfPageIndex = bucketKey.pageIndex,
                    items = sortedItems,
                )
                GroupBucketKey.Global -> toArchiveGroup(
                    groupKey = "global",
                    title = "全书与未定位",
                    ordinal = null,
                    pdfPageIndex = null,
                    items = sortedItems,
                )
            }
        }
}

private sealed interface GroupBucketKey {
    data class Chapter(val ordinal: ChapterOrdinal) : GroupBucketKey
    data class PdfPage(val pageIndex: Int) : GroupBucketKey
    data object Global : GroupBucketKey
}

private fun toArchiveGroup(
    groupKey: String,
    title: String,
    ordinal: ChapterOrdinal?,
    pdfPageIndex: Int?,
    items: List<BookArchiveEntry>,
): BookArchiveGroup = BookArchiveGroup(
    groupKey = groupKey,
    title = title,
    ordinal = ordinal,
    pdfPageIndex = pdfPageIndex,
    items = items,
    highlightCount = items.count { it is BookArchiveEntry.Annotation && !it.isBookmark },
    bookmarkCount = items.count { it is BookArchiveEntry.Annotation && it.isBookmark },
    companionCount = items.count { it is BookArchiveEntry.CompanionItem },
    qaCount = items.count { it is BookArchiveEntry.QaThread },
)

private fun entryTypeOrder(entry: BookArchiveEntry): Int = when (entry) {
    is BookArchiveEntry.Annotation -> if (entry.isBookmark) 1 else 0
    is BookArchiveEntry.CompanionItem -> if (entry.item.isDesktopNote) 3 else 2
    is BookArchiveEntry.QaThread -> 4
}

internal fun resolveArchiveGroupTitle(
    outline: WorkOutline?,
    ordinal: ChapterOrdinal?,
    pdfPageIndex: Int?,
): String {
    if (pdfPageIndex != null) {
        return "第 ${pdfPageIndex + 1} 页"
    }
    if (ordinal == null) return "全书与未定位"
    val body = outline?.bodyChapters?.firstOrNull { it.ordinal == ordinal }
    if (body != null) {
        return if (body.title.isBlank()) "第 ${ordinal.twoDigit()} 章" else "${ordinal.twoDigit()} · ${body.title}"
    }
    val note = outline?.notesChapters?.firstOrNull { it.ordinal == ordinal }
    if (note != null) {
        return if (note.title.isBlank()) "注释 ${ordinal.twoDigit()}" else "注释 ${ordinal.twoDigit()} · ${note.title}"
    }
    val frontBack = outline?.frontBackChapters?.firstOrNull { it.ordinal == ordinal }
    if (frontBack != null) {
        return if (frontBack.title.isBlank()) "附录 ${ordinal.twoDigit()}" else "附录 ${ordinal.twoDigit()} · ${frontBack.title}"
    }
    return "第 ${ordinal.twoDigit()} 章"
}

internal fun archiveAnchorSnippet(entry: NoteLogEntry): String = when (val anchor = entry.anchor) {
    is ReadingAnchor.BlockOffset -> anchor.snippet.collapseArchiveWhitespace()
    is ReadingAnchor.ReflowCfi -> anchor.textQuote.exact.collapseArchiveWhitespace()
    is ReadingAnchor.PdfPage -> "第 ${anchor.pageIndex + 1} 页"
}

private fun String.collapseArchiveWhitespace(): String =
    replace(Regex("\\s+"), " ").trim()

internal fun archiveColorLabel(key: String): String = when (key) {
    "GREEN" -> "竹青"
    "BLUE" -> "群青"
    "PINK" -> "胭脂"
    "PURPLE" -> "丁香"
    else -> "鹅黄"
}
