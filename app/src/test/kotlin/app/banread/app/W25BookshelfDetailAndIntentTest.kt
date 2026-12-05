package app.banread.app

import app.banread.ai.AiRuntimeFactory
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.bookshelf.BookshelfSortOption
import app.banread.app.ui.bookshelf.BookshelfViewModel
import app.banread.app.ui.bookshelf.BookshelfStatusFilter
import app.banread.app.ui.bookshelf.ReadingStatus
import app.banread.app.ui.bookshelf.computeWorkReadingProgress
import app.banread.app.ui.bookshelf.sortAndFilterWorks
import app.banread.app.ui.detail.AnnotationFilter
import app.banread.app.ui.detail.BookDetailTab
import app.banread.app.ui.detail.BookDetailViewModel
import app.banread.app.ui.pdf.PdfReaderViewModel
import app.banread.app.ui.reader.formatAnnotationsAsMarkdown
import app.banread.app.ui.settings.SharePresentationMode
import app.banread.app.ui.settings.SettingsViewModel
import app.banread.model.AnnotationTokens
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterOutlineItem
import app.banread.model.ChapterRole
import app.banread.model.CompanionArchiveItem
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.HighlightStyle
import app.banread.model.ImportedWork
import app.banread.model.NormalizedRect
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.TextQuote
import app.banread.model.ToolId
import app.banread.model.WorkId
import app.banread.model.WorkOutline
import app.banread.model.WorkSummary
import app.banread.sync.ShareChannel
import app.banread.sync.SyncCoordinatorFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class W25BookshelfDetailAndIntentTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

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

    @Test
    fun `multi import reports new duplicate and failed counts`() = runTest {
        val vault = FakeLibraryVault()
        val registry = loadTestProfileRegistry()
        val vm = BookshelfViewModel(vault, registry, ioDispatcher = mainRule.dispatcher)
        vault.importLocalHandler = { uri ->
            when (uri) {
                "file:///new.txt" -> Result.success(
                    ImportedWork(
                        workId = WorkId("local_new"),
                        title = "新书",
                        author = "作者",
                        readProfileId = ReadProfileId("literature"),
                        literatureSubKind = null,
                        clothColor = "#2C4056",
                        supportedModes = setOf(ReadingSurfaceMode.REFLOWABLE),
                        alreadyExisted = false,
                    ),
                )
                "file:///dup.txt" -> Result.success(
                    ImportedWork(
                        workId = WorkId("local_dup"),
                        title = "旧书",
                        author = "作者",
                        readProfileId = ReadProfileId("literature"),
                        literatureSubKind = null,
                        clothColor = "#2C4056",
                        supportedModes = setOf(ReadingSurfaceMode.REFLOWABLE),
                        alreadyExisted = true,
                    ),
                )
                else -> Result.failure(
                    AppFailureException(AppFailure.UnsupportedDrmOrFormat("MOBI/AZW3 is DRM-encrypted")),
                )
            }
        }

        vm.importLocalUris(
            listOf(
                "file:///new.txt" to "新书.txt",
                "file:///dup.txt" to "旧书.txt",
                "file:///bad.mobi" to "坏书.mobi",
            ),
        )

        val message = vm.uiState.value.statusMessage.orEmpty()
        assertTrue(message, message.contains("新增 1"))
        assertTrue(message, message.contains("跳过重复 1"))
        assertTrue(message, message.contains("失败 1"))
        assertFalse(vm.uiState.value.isImporting)
    }

    @Test
    fun `zip study pack failure falls back to direct book import`() = runTest {
        val vault = FakeLibraryVault()
        val registry = loadTestProfileRegistry()
        val vm = BookshelfViewModel(vault, registry, ioDispatcher = mainRule.dispatcher)
        var ingestCalls = 0
        var importCalls = 0
        vault.ingestPackHandler = {
            ingestCalls++
            Result.failure(AppFailureException(AppFailure.UnsupportedDrmOrFormat("manifest.json is missing")))
        }
        vault.importLocalHandler = {
            importCalls++
            Result.success(
                ImportedWork(
                    workId = WorkId("local_zip"),
                    title = "压缩包",
                    author = "作者",
                    readProfileId = ReadProfileId("literature"),
                    literatureSubKind = null,
                    clothColor = "#2C4056",
                    supportedModes = setOf(ReadingSurfaceMode.REFLOWABLE),
                ),
            )
        }

        vm.importLocalUri("file:///book.zip", "book.zip")

        assertEquals(1, ingestCalls)
        assertEquals(1, importCalls)
        assertTrue(vm.uiState.value.statusMessage.orEmpty().contains("压缩包"))
    }

    @Test
    fun `batch perspective applies to selection and leaves batch mode`() = runTest {
        val vault = FakeLibraryVault()
        val registry = loadTestProfileRegistry()
        val vm = BookshelfViewModel(vault, registry, ioDispatcher = mainRule.dispatcher)
        vault.worksFlow.value = listOf(
            sampleWorkSummary("w1", "第一本"),
            sampleWorkSummary("w2", "第二本"),
        )

        vm.enterBatchMode()
        vm.toggleSelectWork(WorkId("w1"))
        vm.applyBatchPerspective(ReadProfileId("history"))

        assertEquals(WorkId("w1") to ReadProfileId("history"), vault.overriddenProfiles.single().let { it.first to it.second })
        assertFalse(vm.uiState.value.batchMode)
        assertTrue(vm.uiState.value.selectedWorkIds.isEmpty())
    }

    @Test
    fun `metadata dialog saves title author and cloth color`() = runTest {
        val vault = FakeLibraryVault()
        val registry = loadTestProfileRegistry()
        val vm = BookshelfViewModel(vault, registry, ioDispatcher = mainRule.dispatcher)
        val work = sampleWorkSummary("w1", "旧名")
        vault.worksFlow.value = listOf(work)

        vm.openEditDialog(work)
        assertEquals("w1", vm.uiState.value.editingWork?.workId?.raw)

        vm.saveMetadata("新名", "新作者", "#2F6A52", null, false)

        assertEquals(Triple(WorkId("w1"), "新名", "新作者"), vault.metadataUpdates.single())
        assertNull(vm.uiState.value.editingWork)
        assertEquals("新名", vault.worksFlow.value.single().title)
    }

    @Test
    fun `detail tabs load annotations archive and keep commented bookmarks under with note`() = runTest {
        val vault = FakeLibraryVault()
        val reader = FakeReaderEngine()
        val companion = FakeCompanionEngine(loadTestProfileRegistry())
        val work = sampleWorkSummary("b1", "测试书")
        vault.worksFlow.value = listOf(work)
        vault.outlines["b1"] = WorkOutline(
            workId = WorkId("b1"),
            title = "测试书",
            bodyChapters = listOf(
                ChapterOutlineItem(ChapterOrdinal(1), "第一章", ChapterRole.BODY, estimatedMinutes = 5),
            ),
            notesChapters = emptyList(),
            frontBackChapters = emptyList(),
        )
        reader.mergedRemoteNotes += NoteLogEntry(
            noteId = "n1",
            workId = WorkId("b1"),
            deviceId = DeviceId("d1"),
            anchor = ReadingAnchor.ReflowCfi(
                ordinal = ChapterOrdinal(1),
                href = "OEBPS/ch_01.xhtml",
                progression = 0.2f,
                totalProgression = 0.1f,
                cfi = "epubcfi(/6/2[c01]!/4/2)",
                textQuote = TextQuote("", "原文片段", ""),
                blockId = BlockId("B01"),
            ),
            colorToken = AnnotationTokens.BOOKMARK,
            comment = "书签笔记",
            updatedAtEpochMs = 10L,
        )
        companion.archiveItems = listOf(
            CompanionArchiveItem(
                workId = WorkId("b1"),
                scopeKey = "note:01:demo",
                toolId = ToolId("explain"),
                promptVersion = 1,
                ordinal = ChapterOrdinal(1),
                caption = "桌面笔记",
                summary = "桌面旁批",
                isDesktopNote = true,
                isDiagram = false,
                isPinned = true,
                tokenCost = 0,
                byteSize = 128,
                createdAtMs = 1,
                updatedAtMs = 2,
                artifact = AuditedArtifact.MarkdownReadCard(caption = "桌面笔记", markdown = "# 桌面旁批"),
            ),
        )

        val vm = BookDetailViewModel(
            workId = WorkId("b1"),
            libraryVault = vault,
            readerEngine = reader,
            profileRegistry = loadTestProfileRegistry(),
            companionEngine = companion,
        )

        assertEquals(BookDetailTab.TOC, vm.uiState.value.selectedTab)
        assertEquals(1, vm.uiState.value.notes.size)
        assertEquals(1, vm.uiState.value.archiveItems.size)

        vm.selectTab(BookDetailTab.ANNOTATIONS)
        vm.setAnnotationFilter(AnnotationFilter.WITH_NOTE)
        assertEquals(1, vm.uiState.value.filteredNotes.size)

        vm.setAnnotationFilter(AnnotationFilter.BOOKMARK)
        assertEquals(1, vm.uiState.value.filteredNotes.size)
    }

    @Test
    fun `jumping to an annotation flushes progress and routes pdf anchors to the pdf engine`() = runTest {
        val vault = FakeLibraryVault()
        val reader = FakeReaderEngine()
        val pdf = FakeReaderEngine()
        val work = sampleWorkSummary("p1", "扫描书", format = "PDF", isScannedPdf = true)
        vault.worksFlow.value = listOf(work)
        vault.outlines["p1"] = WorkOutline(
            workId = WorkId("p1"),
            title = "扫描书",
            bodyChapters = emptyList(),
            notesChapters = emptyList(),
            frontBackChapters = emptyList(),
        )
        val entry = NoteLogEntry(
            noteId = "p-note",
            workId = WorkId("p1"),
            deviceId = DeviceId("d1"),
            anchor = ReadingAnchor.PdfPage(
                ordinal = ChapterOrdinal(1),
                pageIndex = 4,
                normalizedBoxes = emptyList(),
            ),
            colorToken = AnnotationTokens.encode(HighlightStyle.BACKGROUND, "yellow"),
            comment = "第 5 页",
            updatedAtEpochMs = 5L,
        )
        reader.mergedRemoteNotes += entry
        pdf.mergedRemoteNotes += entry

        val vm = BookDetailViewModel(
            workId = WorkId("p1"),
            libraryVault = vault,
            readerEngine = reader,
            profileRegistry = loadTestProfileRegistry(),
            pdfReaderEngine = pdf,
            pdfPageCountResolver = { 10 },
        )

        vm.jumpToAnnotation(entry)

        assertEquals(0, reader.goToCalls.size)
        assertEquals(2_000L, pdf.goToCalls.single().second)
        assertTrue(pdf.flushCalls >= 1)
        assertEquals(ReadingSurfaceMode.PDF_FIXED, vm.uiState.value.pendingNavigationMode)
    }

    @Test
    fun `archive desktop note jump exposes jump metadata without requesting an llm`() = runTest {
        val vault = FakeLibraryVault()
        val reader = FakeReaderEngine()
        val companion = FakeCompanionEngine(loadTestProfileRegistry())
        vault.worksFlow.value = listOf(sampleWorkSummary("b2", "归档书"))
        vault.outlines["b2"] = WorkOutline(
            workId = WorkId("b2"),
            title = "归档书",
            bodyChapters = listOf(
                ChapterOutlineItem(ChapterOrdinal(2), "第二章", ChapterRole.BODY, estimatedMinutes = 4),
            ),
            notesChapters = emptyList(),
            frontBackChapters = emptyList(),
        )
        val item = CompanionArchiveItem(
            workId = WorkId("b2"),
            scopeKey = "note:02:demo",
            toolId = ToolId("explain"),
            promptVersion = 1,
            ordinal = ChapterOrdinal(2),
            caption = "桌面置顶笔记",
            summary = "已置顶摘要",
            isDesktopNote = true,
            isDiagram = false,
            isPinned = true,
            tokenCost = 0,
            byteSize = 256,
            createdAtMs = 1,
            updatedAtMs = 2,
            artifact = AuditedArtifact.MarkdownReadCard(caption = "桌面置顶笔记", markdown = "# 摘要"),
        )
        companion.archiveItems = listOf(item)
        val vm = BookDetailViewModel(
            workId = WorkId("b2"),
            libraryVault = vault,
            readerEngine = reader,
            profileRegistry = loadTestProfileRegistry(),
            companionEngine = companion,
        )

        vm.jumpToArchiveItem(item)

        val jump = vm.uiState.value.pendingCompanionOpen
        assertNotNull(jump)
        assertEquals(true, jump?.isDesktopNote)
        assertEquals("note:02:demo", jump?.scopeKey)
        assertEquals(ToolId("explain"), jump?.toolId)
        assertTrue(reader.flushCalls >= 1)
        assertTrue(companion.runToolRequests.isEmpty())
        assertNull(vm.uiState.value.pendingNavigationMode)
    }

    @Test
    fun `deleting a work marks state deleted and a reload clears it`() = runTest {
        val vault = FakeLibraryVault()
        val reader = FakeReaderEngine()
        val work = sampleWorkSummary("d1", "待删书")
        vault.worksFlow.value = listOf(work)
        vault.outlines["d1"] = WorkOutline(
            workId = WorkId("d1"),
            title = "待删书",
            bodyChapters = emptyList(),
            notesChapters = emptyList(),
            frontBackChapters = emptyList(),
        )
        var purged = 0
        val vm = BookDetailViewModel(
            workId = WorkId("d1"),
            libraryVault = vault,
            readerEngine = reader,
            profileRegistry = loadTestProfileRegistry(),
            onPurgeWorkState = { purged++ },
        )

        vm.deleteBook()

        assertTrue(vm.uiState.value.bookDeleted)
        assertEquals(1, purged)
        assertEquals(listOf(WorkId("d1")), vault.deletedWorkIds)

        vm.consumeBookDeleted()
        vault.worksFlow.value = listOf(work)
        vm.refresh()
        assertFalse(vm.uiState.value.bookDeleted)
    }

    @Test
    fun `intent router preserves dataUri with clipData, keeps zip and extensionless docs in mixed batch, and accepts dotted book names`() {
        val viewWithClip = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = IncomingIntentRouter.ACTION_VIEW,
                dataUri = "content://docs/main.epub",
                displayName = "main.epub",
                mimeType = "application/epub+zip",
                streamItems = listOf("content://docs/extra.pdf" to "extra.pdf"),
            ),
        ) as IncomingAppIntent.ImportBooks
        assertEquals(listOf("content://docs/main.epub", "content://docs/extra.pdf"), viewWithClip.items.map { it.first })

        val mixedBatch = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = IncomingIntentRouter.ACTION_SEND_MULTIPLE,
                mimeType = "*/*",
                streamItems = listOf(
                    "content://docs/1" to "novel.epub",
                    "content://docs/2" to "bundle.zip",
                    "content://docs/3" to "opaque_doc_no_ext",
                    "content://docs/4" to "cover.png",
                ),
            ),
        ) as IncomingAppIntent.ImportBooks
        assertEquals(
            listOf("novel.epub", "bundle.zip", "opaque_doc_no_ext"),
            mixedBatch.items.map { it.second },
        )

        val dottedPdf = IncomingIntentRouter.route(
            IncomingIntentSnapshot(
                action = IncomingIntentRouter.ACTION_VIEW,
                dataUri = "content://docs/99",
                displayName = "Report v1.2",
                mimeType = "application/pdf",
            ),
        )
        assertTrue(dottedPdf is IncomingAppIntent.ImportBooks)
    }

    @Test
    fun `markdown exporter separates distinct pdf pages and normalizes crlf multiline notes`() {
        val entries = listOf(
            NoteLogEntry(
                noteId = "p1",
                workId = WorkId("pdf1"),
                deviceId = DeviceId("d1"),
                anchor = ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 2, normalizedBoxes = emptyList()),
                colorToken = AnnotationTokens.encode(HighlightStyle.BACKGROUND, "yellow"),
                comment = "第三页笔记",
                updatedAtEpochMs = 1L,
            ),
            NoteLogEntry(
                noteId = "p2",
                workId = WorkId("pdf1"),
                deviceId = DeviceId("d1"),
                anchor = ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 6, normalizedBoxes = emptyList()),
                colorToken = AnnotationTokens.encode(HighlightStyle.SOLID, "blue"),
                comment = "第一行\r\n第二行",
                updatedAtEpochMs = 2L,
            ),
        )

        val md = formatAnnotationsAsMarkdown("PDF 书", entries, emptyMap())
        assertTrue(md, md.contains("## 第 3 页"))
        assertTrue(md, md.contains("## 第 7 页"))
        assertTrue(md, md.contains("  - 笔记：第一行\n    第二行"))
    }

    @Test
    fun `settings vm preselectedWorkIds selects books and openShareReceiveDialog closes shareSend`() = runTest {
        val filesRoot = tempFolder.newFolder("settings_share")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(
                sampleWorkSummary("w1", "第一本"),
                sampleWorkSummary("w2", "第二本"),
            )
        }
        val shareCoord = SyncCoordinatorFactory.createShareCoordinator(
            context = null,
            filesRoot = filesRoot,
            libraryVault = vault,
            readerEngine = FakeReaderEngine(),
            companionEngine = FakeCompanionEngine(loadTestProfileRegistry()),
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("dev"),
            ioDispatcher = mainRule.dispatcher,
        )
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = null,
            shareCoordinator = shareCoord,
            libraryVault = vault,
            ioDispatcher = mainRule.dispatcher,
        )

        vm.openShareSendDialog(
            channel = ShareChannel.OFFLINE_PACKAGE,
            mode = SharePresentationMode.LINK,
            preselectedWorkIds = listOf(WorkId("w2")),
        )
        assertTrue(vm.uiState.value.shareSend.isOpen)
        assertEquals(WorkId("w2"), vm.uiState.value.shareSend.selectedWorkId)
        assertTrue(vm.uiState.value.shareSend.bookSelections[WorkId("w2")]?.selected == true)

        vm.openShareReceiveDialog()
        assertFalse(vm.uiState.value.shareSend.isOpen)
        assertTrue(vm.uiState.value.shareReceive.isOpen)
    }

    @Test
    fun `pdf reader vm syncActivePageFromEngine refreshes bookmarks and resets zoom and crop`() = runTest {
        val workId = WorkId("pdf_sync")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "PDF", format = "PDF"))
        }
        val reader = FakeReaderEngine()
        val pdfCtrl = FakePdfSurfaceController().apply {
            setPageCount(8)
            setZoomAndPan(2.5f, 100f, -50f)
        }
        val companion = FakeCompanionEngine(loadTestProfileRegistry())
        val vm = PdfReaderViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = reader,
            pdfSurfaceController = pdfCtrl,
            companionEngine = companion,
            appPreferences = InMemoryAppPreferencesStore(),
        )
        vm.setPendingCropRect(NormalizedRect(0.1f, 0.1f, 0.8f, 0.8f))
        reader.mergedRemoteNotes += NoteLogEntry(
            noteId = "bm_4",
            workId = workId,
            deviceId = DeviceId("d1"),
            anchor = ReadingAnchor.PdfPage(ChapterOrdinal(5), pageIndex = 4, normalizedBoxes = emptyList()),
            colorToken = AnnotationTokens.BOOKMARK,
            comment = "书签",
            updatedAtEpochMs = 100L,
        )
        reader.goTo(ReadingAnchor.PdfPage(ChapterOrdinal(5), pageIndex = 4, normalizedBoxes = emptyList()))

        vm.syncActivePageFromEngine()

        assertEquals(4, pdfCtrl.lastGoToPage)
        assertEquals(1f, pdfCtrl.viewportState.value.zoomScale)
        assertEquals(0f, pdfCtrl.viewportState.value.panX)
        assertEquals(0f, pdfCtrl.viewportState.value.panY)
        assertNull(vm.uiState.value.pendingCropRect)
        assertEquals(setOf(4), vm.uiState.value.bookmarkedPages)
        assertTrue(vm.uiState.value.isCurrentPageBookmarked)
    }

    @Test
    fun `detail vm routes pdf annotation crud to pdf engine and protects ui state on engine error`() = runTest {
        val workId = WorkId("pdf_crud")
        val reflow = FakeReaderEngine()
        val pdf = FakeReaderEngine()
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "PDF 批注书", format = "PDF"))
            outlines[workId.raw] = WorkOutline(workId, "PDF 批注书", emptyList(), emptyList(), emptyList())
        }
        val entry = NoteLogEntry(
            noteId = "pdf_n1",
            workId = workId,
            deviceId = DeviceId("d1"),
            anchor = ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 2, normalizedBoxes = emptyList()),
            colorToken = AnnotationTokens.encode(HighlightStyle.BACKGROUND, "yellow"),
            comment = "初始",
            updatedAtEpochMs = 1L,
        )
        pdf.mergedRemoteNotes += entry

        val vm = BookDetailViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = reflow,
            profileRegistry = loadTestProfileRegistry(),
            pdfReaderEngine = pdf,
            pdfPageCountResolver = { 20 },
        )
        vm.selectTab(BookDetailTab.ANNOTATIONS)
        assertEquals(1, vm.uiState.value.notes.size)

        vm.cycleHighlightColor(entry)
        assertEquals(1, pdf.updatedAnnotations.size)
        assertEquals(0, reflow.updatedAnnotations.size)

        vm.openNoteEditor(vm.uiState.value.notes.single())
        vm.saveNote("新批注")
        assertEquals("新批注", vm.uiState.value.notes.single().comment)

        vm.deleteAnnotation(vm.uiState.value.notes.single())
        assertEquals(listOf("pdf_n1"), pdf.deletedNoteIds)
        assertTrue(vm.uiState.value.notes.isEmpty())

        // Engine throwing on delete must NOT drop note or emit success message
        val failingPdf = object : app.banread.model.ReaderEngine by pdf {
            override suspend fun deleteAnnotation(workId: WorkId, noteId: String) {
                throw IllegalStateException("disk full")
            }
        }
        pdf.mergedRemoteNotes += entry.copy(noteId = "pdf_n2", deletedAtEpochMs = null)
        val vmErr = BookDetailViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = reflow,
            profileRegistry = loadTestProfileRegistry(),
            pdfReaderEngine = failingPdf,
        )
        val target = vmErr.uiState.value.notes.single { it.noteId == "pdf_n2" }
        vmErr.deleteAnnotation(target)
        assertEquals(1, vmErr.uiState.value.notes.size)
        assertFalse(vmErr.uiState.value.snackbarMessage.orEmpty().contains("已删除批注"))
        assertTrue(vmErr.uiState.value.snackbarMessage.orEmpty().isNotBlank())
    }

    @Test
    fun `detail vm open errors use snackbar when outline is loaded and archive actions update state`() = runTest {
        val workId = WorkId("detail_ops")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "详情操作书"))
            outlines[workId.raw] = WorkOutline(
                workId = workId,
                title = "详情操作书",
                bodyChapters = listOf(ChapterOutlineItem(ChapterOrdinal(1), "第一章", ChapterRole.BODY, 5)),
                notesChapters = emptyList(),
                frontBackChapters = emptyList(),
            )
        }
        val reader = FakeReaderEngine().apply {
            openError = IllegalStateException("open failed")
        }
        val companion = FakeCompanionEngine(loadTestProfileRegistry()).apply {
            archiveItems = listOf(
                CompanionArchiveItem(
                    workId = workId,
                    scopeKey = "chapter:01",
                    toolId = ToolId("argument_map"),
                    promptVersion = 1,
                    ordinal = ChapterOrdinal(1),
                    caption = "分析",
                    summary = "摘要",
                    isDesktopNote = false,
                    isDiagram = false,
                    isPinned = false,
                    tokenCost = 10,
                    byteSize = 64,
                    createdAtMs = 1L,
                    updatedAtMs = 2L,
                    artifact = AuditedArtifact.MarkdownReadCard(caption = "分析", markdown = "内容"),
                ),
            )
            clearedUnpinnedCache = 1
        }
        val vm = BookDetailViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = reader,
            profileRegistry = loadTestProfileRegistry(),
            companionEngine = companion,
        )

        vm.onContinueReadingClicked()
        assertNull(vm.uiState.value.errorMessage)
        assertNotNull(vm.uiState.value.snackbarMessage)

        vm.consumeSnackbar()
        vm.jumpToOrdinal(ChapterOrdinal(1))
        assertNull(vm.uiState.value.errorMessage)
        assertNotNull(vm.uiState.value.snackbarMessage)

        val item = vm.uiState.value.archiveItems.single()
        vm.toggleArchivePin(item)
        assertTrue(vm.uiState.value.archiveItems.single().isPinned)
        assertFalse(vm.uiState.value.isCompanionBusy)

        vm.deleteArchiveItem(vm.uiState.value.archiveItems.single())
        assertTrue(vm.uiState.value.archiveItems.isEmpty())

        vm.clearUnpinnedCompanionCache()
        assertTrue(vm.uiState.value.snackbarMessage.orEmpty().contains("已清理 1 条"))
    }

    @Test
    fun `bookshelf vm sorts by observeAllProgress, isolates purge failures in batch delete, clears literatureSubKind, and detects rights drm`() = runTest {
        val vault = FakeLibraryVault()
        val reader = FakeReaderEngine()
        val w1 = sampleWorkSummary("b_one", "第一本", profileId = "literature")
        val w2 = sampleWorkSummary("b_two", "第二本", profileId = "literature")
        vault.worksFlow.value = listOf(w1, w2)
        reader.allProgress.value = listOf(
            DeviceProgressShard(w1.workId, DeviceId("d"), anchor(ChapterOrdinal(1), 0.2f), updatedAtEpochMs = 100L),
            DeviceProgressShard(w2.workId, DeviceId("d"), anchor(ChapterOrdinal(10), 1.0f), updatedAtEpochMs = 500L),
        )

        var purgeCalls = 0
        val vm = BookshelfViewModel(
            libraryVault = vault,
            profileRegistry = loadTestProfileRegistry(),
            onPurgeWorkState = { id ->
                purgeCalls++
                if (id == w1.workId) error("purge failed for b_one")
            },
            readerEngine = reader,
            ioDispatcher = mainRule.dispatcher,
        )

        assertEquals(listOf(w2.workId, w1.workId), vm.uiState.value.filteredWorks.map { it.workId })
        vm.updateStatusFilter(BookshelfStatusFilter.FINISHED)
        assertEquals(listOf(w2.workId), vm.uiState.value.filteredWorks.map { it.workId })
        vm.updateStatusFilter(BookshelfStatusFilter.ALL)

        vm.overrideWorkProfile(w1.workId, ReadProfileId("history"), subKind = "fiction")
        assertNull(vault.overriddenProfiles.single().third)

        vm.enterBatchMode()
        vm.toggleSelectWork(w1.workId)
        vm.toggleSelectWork(w2.workId)
        vm.requestBatchDelete()
        vm.confirmBatchDelete()

        assertEquals(2, purgeCalls)
        assertEquals(listOf(w1.workId, w2.workId), vault.deletedWorkIds)
        assertFalse(vm.uiState.value.pendingBatchDelete)
        assertFalse(vm.uiState.value.batchMode)

        vault.importLocalHandler = {
            Result.failure(AppFailureException(AppFailure.UnsupportedDrmOrFormat("Package contains restricted rights.xml")))
        }
        vm.importLocalUri("file:///drm.epub", "drm.epub")
        assertEquals("检测到 DRM 或不受支持的格式", vm.uiState.value.importErrorTitle)
        assertTrue(vm.uiState.value.importErrorDetail.orEmpty().contains("DRM"))
        vm.dismissImportError()

        vault.importLocalHandler = {
            Result.failure(AppFailureException(AppFailure.UnsupportedDrmOrFormat("File is encrypted")))
        }
        vm.importLocalUri("file:///enc.epub", "enc.epub")
        assertEquals("检测到 DRM 或不受支持的格式", vm.uiState.value.importErrorTitle)
        assertTrue(vm.uiState.value.importErrorDetail.orEmpty().contains("DRM"))
    }

    @Test
    fun `pdf page 199 of 200 stays 99 percent reading not 100 percent finished`() {
        val snap = computeWorkReadingProgress(
            shard = shard(ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 198, normalizedBoxes = emptyList())),
            totalChapters = 0,
            totalPdfPages = 200,
        )
        assertEquals(99, snap.percent)
        assertEquals(ReadingStatus.READING, snap.status)
    }

}
