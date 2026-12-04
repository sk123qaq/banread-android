package app.banread.app.ui.bookshelf

import app.banread.model.ChapterOrdinal
import app.banread.model.DeviceProgressShard
import app.banread.model.ReadingAnchor
import app.banread.model.WorkId
import app.banread.model.WorkSummary
import java.text.Collator
import java.util.Locale
import kotlin.math.roundToInt

enum class ReadingStatus {
    UNREAD,
    READING,
    FINISHED,
}

enum class BookshelfStatusFilter {
    ALL,
    READING,
    UNREAD,
    FINISHED,
}

enum class BookshelfSortOption {
    LAST_READ,
    RECENTLY_IMPORTED,
    TITLE,
    PROGRESS,
}

data class WorkProgressSnapshot(
    val workId: WorkId,
    val status: ReadingStatus = ReadingStatus.UNREAD,
    val percent: Int = 0,
    val ordinal: ChapterOrdinal? = null,
    val pageIndex: Int? = null,
    val updatedAtEpochMs: Long = 0L,
)

fun computeWorkReadingProgress(
    shard: DeviceProgressShard?,
    totalChapters: Int,
    totalPdfPages: Int,
): WorkProgressSnapshot {
    if (shard == null) {
        return WorkProgressSnapshot(workId = WorkId("unknown"))
    }
    val anchor = shard.cursor
    val percent = when (anchor) {
        is ReadingAnchor.ReflowCfi -> {
            val fraction = anchor.totalProgression.toDouble()
            if (fraction.isFinite() && fraction > 0.0) {
                (fraction * 100.0).roundToInt()
            } else {
                ordinalPercent(anchor.ordinal, totalChapters) ?: 0
            }
        }
        is ReadingAnchor.BlockOffset -> ordinalPercent(anchor.ordinal, totalChapters) ?: 0
        is ReadingAnchor.PdfPage -> {
            if (totalPdfPages > 0) {
                (((anchor.pageIndex + 1).toDouble() / totalPdfPages.toDouble()) * 100.0).roundToInt()
                    .coerceAtLeast(if (anchor.pageIndex + 1 < totalPdfPages) 1 else 100)
            } else {
                1
            }
        }
    }.coerceIn(0, 100)
    val finalPercent = percent.coerceIn(if (shard != null) 1 else 0, 100)
    val status = when {
        finalPercent >= 100 -> ReadingStatus.FINISHED
        finalPercent > 0 -> ReadingStatus.READING
        else -> ReadingStatus.UNREAD
    }
    return WorkProgressSnapshot(
        workId = shard.workId,
        status = status,
        percent = finalPercent,
        ordinal = anchor.ordinal,
        pageIndex = (anchor as? ReadingAnchor.PdfPage)?.pageIndex,
        updatedAtEpochMs = shard.updatedAtEpochMs,
    )
}

fun sortAndFilterWorks(
    works: List<WorkSummary>,
    filter: BookshelfStatusFilter,
    sort: BookshelfSortOption,
    progressByWork: Map<WorkId, WorkProgressSnapshot>,
    profileFilter: (WorkSummary) -> Boolean = { true },
    query: String = "",
): List<WorkSummary> {
    val trimmedQuery = query.trim()
    val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply { strength = Collator.PRIMARY }
    val filtered = works.filter { work ->
        profileFilter(work) &&
            (trimmedQuery.isEmpty() ||
                work.title.contains(trimmedQuery, ignoreCase = true) ||
                work.author.contains(trimmedQuery, ignoreCase = true)) &&
            matchesStatusFilter(work.workId, filter, progressByWork)
    }
    return when (sort) {
        BookshelfSortOption.LAST_READ -> filtered.sortedWith(
            compareByDescending<WorkSummary> {
                progressByWork[it.workId]?.updatedAtEpochMs ?: 0L
            }.thenByDescending { it.addedAtMs },
        )
        BookshelfSortOption.RECENTLY_IMPORTED -> filtered.sortedByDescending { it.addedAtMs }
        BookshelfSortOption.TITLE -> filtered.sortedWith { left, right ->
            collator.compare(left.title, right.title)
        }
        BookshelfSortOption.PROGRESS -> filtered.sortedWith(
            compareByDescending<WorkSummary> { progressByWork[it.workId]?.percent ?: 0 }
                .thenByDescending { it.addedAtMs },
        )
    }
}

private fun matchesStatusFilter(
    workId: WorkId,
    filter: BookshelfStatusFilter,
    progressByWork: Map<WorkId, WorkProgressSnapshot>,
): Boolean {
    if (filter == BookshelfStatusFilter.ALL) return true
    val progress = progressByWork[workId]
    val status = progress?.status ?: ReadingStatus.UNREAD
    return when (filter) {
        BookshelfStatusFilter.ALL -> true
        BookshelfStatusFilter.READING -> status == ReadingStatus.READING
        BookshelfStatusFilter.UNREAD -> status == ReadingStatus.UNREAD
        BookshelfStatusFilter.FINISHED -> status == ReadingStatus.FINISHED
    }
}

private fun ordinalPercent(ordinal: ChapterOrdinal, totalChapters: Int): Int? {
    if (totalChapters <= 0) return null
    val completedChapters = (ordinal.value - 1).coerceAtLeast(0)
    return ((completedChapters.toDouble() / totalChapters.toDouble()) * 100.0)
        .roundToInt()
        .coerceIn(1, 99)
}
