package app.banread.app

import app.banread.app.IncomingAppIntent
import app.banread.app.IncomingIntentRouter
import app.banread.app.IncomingIntentSnapshot
import app.banread.app.ui.bookshelf.BookshelfSortOption
import app.banread.app.ui.bookshelf.BookshelfStatusFilter
import app.banread.app.ui.bookshelf.ReadingStatus
import app.banread.app.ui.bookshelf.computeWorkReadingProgress
import app.banread.app.ui.bookshelf.sortAndFilterWorks
import app.banread.app.ui.reader.formatAnnotationsAsMarkdown
import app.banread.model.AnnotationTokens
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.HighlightStyle
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReadingAnchor
import app.banread.model.TextQuote
import app.banread.model.WorkId
import app.banread.model.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class W25BookshelfDetailAndIntentTest {

    @Test
    fun `bc-pair uri becomes a desktop pairing payload`() {
        val routed = IncomingIntentRouter.route(
            IncomingIntentSnapshot(action = "android.intent.action.VIEW", dataUri = "bc-pair://token-123"),
        )
        assertEquals(IncomingAppIntent.PairDesktop("bc-pair://token-123"), routed)
    }

    @Test
    fun `bcnote view intent stays a share receive payload`() {
        val routed = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = "android.intent.action.VIEW",
                dataUri = "content://downloads/all_downloads/7/book.bcnote",
                displayName = "book.bcnote",
                mimeType = "application/octet-stream",
            ),
        )
        assertEquals(IncomingAppIntent.ReceiveShare("content://downloads/all_downloads/7/book.bcnote"), routed)
    }

    @Test
    fun `ebook view intent imports the book instead of opening the transfer hub`() {
        val routed = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = "android.intent.action.VIEW",
                dataUri = "content://com.android.providers.downloads.documents/document/42",
                displayName = "w25-sample.epub",
                mimeType = "application/epub+zip",
            ),
        )
        assertEquals(
            IncomingAppIntent.ImportBooks(listOf("content://com.android.providers.downloads.documents/document/42" to "w25-sample.epub")),
            routed,
        )
    }

    @Test
    fun `plain text send with a txt file is an import, while a share link stays a receive`() {
        val fileRoute = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = "android.intent.action.SEND",
                mimeType = "text/plain",
                streamItems = listOf("content://x/1" to "novel.txt"),
            ),
        )
        assertEquals(IncomingAppIntent.ImportBooks(listOf("content://x/1" to "novel.txt")), fileRoute)

        val linkRoute = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = "android.intent.action.SEND",
                mimeType = "text/plain",
                extraText = "https://example.com/share/abc",
            ),
        )
        assertEquals(IncomingAppIntent.ReceiveShare("https://example.com/share/abc"), linkRoute)
    }

    @Test
    fun `send multiple books imports every file`() {
        val routed = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = "android.intent.action.SEND_MULTIPLE",
                mimeType = "application/octet-stream",
                streamItems = listOf(
                    "content://x/a" to "a.epub",
                    "content://x/b" to "b.md",
                ),
            ),
        )
        assertEquals(
            IncomingAppIntent.ImportBooks(listOf("content://x/a" to "a.epub", "content://x/b" to "b.md")),
            routed,
        )
    }

    @Test
    fun `bcshare file with an opaque content uri routes by display name`() {
        val routed = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = "android.intent.action.SEND",
                mimeType = "application/octet-stream",
                streamItems = listOf("content://com.android.providers.media/1" to "note.bcnote"),
            ),
        )
        assertTrue("expected ReceiveShare, got $routed", routed is IncomingAppIntent.ReceiveShare)
    }

    @Test
    fun `book mime with charset parameters still imports`() {
        val routed = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = "android.intent.action.SEND_MULTIPLE",
                mimeType = "application/zip; charset=binary",
                streamItems = listOf(
                    "content://provider/document/1" to "pkg.bcbook",
                    "content://provider/document/2" to "book.epub",
                ),
            ),
        )
        assertTrue("expected ImportBooks, got $routed", routed is IncomingAppIntent.ImportBooks)
        assertEquals(2, (routed as IncomingAppIntent.ImportBooks).items.size)
    }

    @Test
    fun `zip mime falls back to extension based imports and skips images`() {
        val routed = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = "android.intent.action.SEND_MULTIPLE",
                mimeType = "application/zip",
                streamItems = listOf(
                    "content://provider/document/9" to "cover.png",
                    "content://provider/document/10" to "novel.txt",
                ),
            ),
        )
        val items = (routed as IncomingAppIntent.ImportBooks).items
        assertEquals(1, items.size)
        assertEquals("novel.txt", items.single().second)
    }

    @Test
    fun `chapter progress never shows one hundred percent before the final chapter`() {
        val shard = DeviceProgressShard(
            workId = WorkId("B100"),
            deviceId = DeviceId("device"),
            cursor = ReadingAnchor.ReflowCfi(
                ordinal = ChapterOrdinal(1),
                href = "OEBPS/ch_01.xhtml",
                progression = 0f,
                totalProgression = 0f,
                cfi = "",
                textQuote = TextQuote("", "", ""),
            ),
            updatedAtEpochMs = 1L,
        )

        val snapshot = computeWorkReadingProgress(shard, totalChapters = 4, totalPdfPages = 0)

        assertEquals(ReadingStatus.READING, snapshot.status)
        assertTrue("percent ${snapshot.percent}", snapshot.percent in 1..99)
    }

    @Test
    fun `progress snapshot maps reflow and pdf anchors to status and percent`() {
        val reflow = computeWorkReadingProgress(
            shard = shard(
                ReadingAnchor.ReflowCfi(
                    ordinal = ChapterOrdinal(4),
                    href = "OEBPS/ch_04.xhtml",
                    progression = 0.5f,
                    totalProgression = 0.62f,
                    cfi = "epubcfi(/6/12)",
                    textQuote = TextQuote("", "正文", ""),
                ),
            ),
            totalChapters = 10,
            totalPdfPages = 0,
        )
        assertEquals(62, reflow.percent)
        assertEquals(ReadingStatus.READING, reflow.status)
        assertEquals(ChapterOrdinal(4), reflow.ordinal)

        val pdf = computeWorkReadingProgress(
            shard = shard(ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 24, normalizedBoxes = emptyList())),
            totalChapters = 0,
            totalPdfPages = 100,
        )
        assertEquals(25, pdf.percent)
        assertEquals(ReadingStatus.READING, pdf.status)
        assertEquals(24, pdf.pageIndex)

        val unknownPages = computeWorkReadingProgress(
            shard = shard(ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 3, normalizedBoxes = emptyList())),
            totalChapters = 0,
            totalPdfPages = 0,
        )
        assertEquals(1, unknownPages.percent)

        val unread = computeWorkReadingProgress(null, 10, 0)
        assertEquals(ReadingStatus.UNREAD, unread.status)
        assertEquals(0, unread.percent)
    }

    @Test
    fun `filter and sort apply status, query, and title ordering`() {
        val alpha = work("w_alpha", "阿尔法", addedAtMs = 300L)
        val beta = work("w_beta", "Beta", addedAtMs = 100L)
        val gamma = work("w_gamma", "Gamma", addedAtMs = 200L)
        val progress = mapOf(
            alpha.workId to computeWorkReadingProgress(shard(anchor(ChapterOrdinal(1), 0.3f)), 10, 0),
            gamma.workId to computeWorkReadingProgress(shard(anchor(ChapterOrdinal(10), 1.0f)), 10, 0),
        )

        val reading = sortAndFilterWorks(
            works = listOf(alpha, beta, gamma),
            filter = BookshelfStatusFilter.READING,
            sort = BookshelfSortOption.TITLE,
            progressByWork = progress,
        )
        assertEquals(listOf(alpha.workId), reading.map { it.workId })

        val unread = sortAndFilterWorks(
            works = listOf(alpha, beta, gamma),
            filter = BookshelfStatusFilter.UNREAD,
            sort = BookshelfSortOption.RECENTLY_IMPORTED,
            progressByWork = progress,
        )
        assertEquals(listOf(beta.workId), unread.map { it.workId })

        val queried = sortAndFilterWorks(
            works = listOf(alpha, beta, gamma),
            filter = BookshelfStatusFilter.ALL,
            sort = BookshelfSortOption.TITLE,
            progressByWork = progress,
            query = "ga",
        )
        assertEquals(listOf(gamma.workId), queried.map { it.workId })

        val byProgress = sortAndFilterWorks(
            works = listOf(alpha, beta, gamma),
            filter = BookshelfStatusFilter.ALL,
            sort = BookshelfSortOption.PROGRESS,
            progressByWork = progress,
        )
        assertEquals(100, byProgress.first().workId.let { id -> progress.getValue(id).percent })
    }

    @Test
    fun `bookmarks and pdf anchors export readable markdown`() {
        val entries = listOf(
            NoteLogEntry(
                noteId = "n1",
                workId = WorkId("w_alpha"),
                deviceId = DeviceId("d1"),
                anchor = anchor(ChapterOrdinal(2), 0.4f),
                colorToken = AnnotationTokens.BOOKMARK,
                comment = "",
                updatedAtEpochMs = 10L,
            ),
            NoteLogEntry(
                noteId = "n2",
                workId = WorkId("w_alpha"),
                deviceId = DeviceId("d1"),
                anchor = ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 6, normalizedBoxes = emptyList()),
                colorToken = AnnotationTokens.encode(HighlightStyle.BACKGROUND, "yellow"),
                comment = "重点",
                updatedAtEpochMs = 20L,
            ),
        )

        val markdown = formatAnnotationsAsMarkdown(
            bookTitle = "阿尔法",
            annotations = entries,
            chapterTitles = mapOf(ChapterOrdinal(2) to "第二章 风"),
        )

        assertTrue(markdown.contains("- **书签**：读到此处"))
        assertTrue(markdown.contains("第 7 页"))
        assertTrue(markdown.contains("重点"))
    }

    private fun shard(anchor: ReadingAnchor) = DeviceProgressShard(
        workId = WorkId("w_alpha"),
        deviceId = DeviceId("d1"),
        cursor = anchor,
        updatedAtEpochMs = 1_000L,
    )

    private fun anchor(ordinal: ChapterOrdinal, totalProgression: Float) = ReadingAnchor.ReflowCfi(
        ordinal = ordinal,
        href = "OEBPS/ch_${ordinal.value.toString().padStart(2, '0')}.xhtml",
        progression = totalProgression,
        totalProgression = totalProgression,
        cfi = "epubcfi(/6/${ordinal.value * 2})",
        textQuote = TextQuote("", "读到此处", ""),
    )

    private fun work(workId: String, title: String, addedAtMs: Long) = WorkSummary(
        workId = WorkId(workId),
        title = title,
        author = "作者",
        readProfileId = ReadProfileId("reflow_default"),
        literatureSubKind = null,
        clothColor = "#2C4056",
        format = "EPUB",
        supportedModes = setOf(app.banread.model.ReadingSurfaceMode.REFLOWABLE),
        addedAtMs = addedAtMs,
    )
}
