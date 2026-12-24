package app.banread.app

import app.banread.app.ui.detail.ArchiveFilter
import app.banread.app.ui.detail.ArchiveSortOrder
import app.banread.app.ui.detail.BookArchiveEntry
import app.banread.app.ui.detail.BookDetailViewModel
import app.banread.model.AnnotationTokens
import app.banread.model.AuditedArtifact
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterOutlineItem
import app.banread.model.ChapterRole
import app.banread.model.CompanionArchiveItem
import app.banread.model.CompanionQaThreadSummary
import app.banread.model.CompanionQaTurn
import app.banread.model.DeviceId
import app.banread.model.HighlightStyle
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.TextQuote
import app.banread.model.ToolId
import app.banread.model.WorkId
import app.banread.model.WorkOutline
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookArchiveVersionBTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @Test
    fun `unified archive merges, filters, searches, groups by chapter and time, and handles collapse`() = runTest {
        val workId = WorkId("arch_b1")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "读书档案测试"))
            outlines[workId.raw] = WorkOutline(
                workId = workId,
                title = "读书档案测试",
                bodyChapters = listOf(
                    ChapterOutlineItem(ChapterOrdinal(1), "引言", ChapterRole.BODY, 5),
                    ChapterOutlineItem(ChapterOrdinal(3), "制度与博弈", ChapterRole.BODY, 10),
                ),
                notesChapters = emptyList(),
                frontBackChapters = emptyList(),
            )
        }
        val reader = FakeReaderEngine()
        reader.mergedRemoteNotes += listOf(
            NoteLogEntry(
                noteId = "hl_1",
                workId = workId,
                deviceId = DeviceId("d1"),
                anchor = ReadingAnchor.ReflowCfi(
                    ordinal = ChapterOrdinal(3),
                    href = "OEBPS/ch_03.xhtml",
                    progression = 0.2f,
                    totalProgression = 0.4f,
                    cfi = "c1",
                    textQuote = TextQuote("", "均衡并不是静止", ""),
                ),
                colorToken = AnnotationTokens.encode(HighlightStyle.BACKGROUND, "GREEN"),
                comment = "核心判断",
                updatedAtEpochMs = 2_000L,
            ),
            NoteLogEntry(
                noteId = "bm_1",
                workId = workId,
                deviceId = DeviceId("d1"),
                anchor = ReadingAnchor.ReflowCfi(
                    ordinal = ChapterOrdinal(1),
                    href = "OEBPS/ch_01.xhtml",
                    progression = 0.1f,
                    totalProgression = 0.1f,
                    cfi = "c0",
                    textQuote = TextQuote("", "开篇书签", ""),
                ),
                colorToken = AnnotationTokens.BOOKMARK,
                comment = "回头重读",
                updatedAtEpochMs = 1_000L,
            ),
        )
        val companion = FakeCompanionEngine(loadTestProfileRegistry()).apply {
            archiveItems = listOf(
                CompanionArchiveItem(
                    workId = workId,
                    scopeKey = "chapter:03",
                    toolId = ToolId("argument_map"),
                    promptVersion = 1,
                    ordinal = ChapterOrdinal(3),
                    caption = "博弈结构图谱",
                    summary = "纳什均衡分析",
                    isDesktopNote = false,
                    isDiagram = false,
                    isPinned = true,
                    tokenCost = 80,
                    byteSize = 256,
                    createdAtMs = 1_500L,
                    updatedAtMs = 3_000L,
                    artifact = AuditedArtifact.MarkdownReadCard(
                        caption = "博弈结构图谱",
                        markdown = "# 图谱\n\n#### 细节\n纳什均衡是关键。",
                    ),
                ),
                CompanionArchiveItem(
                    workId = workId,
                    scopeKey = "note:01:desk",
                    toolId = ToolId("note"),
                    promptVersion = 1,
                    ordinal = ChapterOrdinal(1),
                    caption = "桌面旁批",
                    summary = "引言背景",
                    isDesktopNote = true,
                    isDiagram = false,
                    isPinned = false,
                    tokenCost = 0,
                    byteSize = 64,
                    createdAtMs = 500L,
                    updatedAtMs = 500L,
                    artifact = AuditedArtifact.MarkdownReadCard(caption = "桌面旁批", markdown = "背景补充"),
                ),
            )
            qaThreadsByChapter[3] = listOf(
                CompanionQaThreadSummary(
                    threadId = "qa_ch3",
                    scopeKey = "selection:03:B02",
                    previewTitle = "均衡为什么会破裂？",
                    turnCount = 2,
                    lastUpdatedAtMs = 4_000L,
                    ordinal = ChapterOrdinal(3),
                ),
            )
            qaTurnsByThread["qa_ch3"] = mutableListOf(
                CompanionQaTurn(1, "qa_ch3", "selection:03:B02", 0, "user", "均衡为什么会破裂？", 3_900L),
                CompanionQaTurn(2, "qa_ch3", "selection:03:B02", 1, "assistant", "因为外部约束发生了变化。", 4_000L),
            )
        }

        val vm = BookDetailViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = reader,
            profileRegistry = loadTestProfileRegistry(),
            companionEngine = companion,
        )

        assertEquals(5, vm.uiState.value.allArchiveEntries.size)
        assertEquals(2, vm.uiState.value.groupedArchiveEntries.size)
        assertEquals("01 · 引言", vm.uiState.value.groupedArchiveEntries[0].title)
        assertEquals("03 · 制度与博弈", vm.uiState.value.groupedArchiveEntries[1].title)
        assertEquals("1 标 · 1 伴读 · 1 问", vm.uiState.value.groupedArchiveEntries[1].badgeSummary)
        assertEquals(1, vm.uiState.value.unpinnedCompanionCount)

        // Filter checks
        vm.setArchiveFilter(ArchiveFilter.HIGHLIGHT)
        assertEquals(1, vm.uiState.value.filteredArchiveEntries.size)
        vm.toggleHighlightColorFilter("YELLOW")
        assertTrue(vm.uiState.value.filteredArchiveEntries.isEmpty())
        vm.toggleHighlightColorFilter("GREEN")
        assertEquals(1, vm.uiState.value.filteredArchiveEntries.size)

        vm.setArchiveFilter(ArchiveFilter.BOOKMARK)
        assertNull(vm.uiState.value.highlightColorFilter)
        assertEquals(1, vm.uiState.value.filteredArchiveEntries.size)

        vm.setArchiveFilter(ArchiveFilter.COMPANION)
        assertEquals(1, vm.uiState.value.filteredArchiveEntries.size)

        vm.setArchiveFilter(ArchiveFilter.DESKTOP_NOTE)
        assertEquals(1, vm.uiState.value.filteredArchiveEntries.size)

        vm.setArchiveFilter(ArchiveFilter.PINNED)
        assertEquals(1, vm.uiState.value.filteredArchiveEntries.size)

        vm.setArchiveFilter(ArchiveFilter.QA)
        assertEquals(1, vm.uiState.value.filteredArchiveEntries.size)

        // Search + sort by time
        vm.resetArchiveFilters()
        vm.updateSearchQuery("均衡")
        assertEquals(3, vm.uiState.value.filteredArchiveEntries.size)
        vm.setSortOrder(ArchiveSortOrder.BY_TIME)
        val timeItems = vm.uiState.value.groupedArchiveEntries.single().items
        assertTrue(timeItems.first() is BookArchiveEntry.QaThread)

        // Export filtered archive lazily loads QA turns & caps heading levels at H6
        vm.exportArchive(filteredOnly = true)
        val markdown = vm.uiState.value.exportedMarkdown.orEmpty()
        assertTrue(markdown.contains("因为外部约束发生了变化。"))
        assertTrue(markdown.contains("均衡并不是静止"))
        assertTrue(markdown.contains("纳什均衡是关键。"))
        assertFalse(markdown.contains("#######"))
        vm.consumeExportedMarkdown()

        // Collapse / expand all groups
        vm.setSortOrder(ArchiveSortOrder.BY_CHAPTER)
        vm.resetArchiveFilters()
        assertFalse(vm.uiState.value.allGroupsCollapsed)
        vm.toggleCollapseAllGroups()
        assertTrue(vm.uiState.value.allGroupsCollapsed)
        vm.toggleCollapseAllGroups()
        assertFalse(vm.uiState.value.allGroupsCollapsed)
    }

    @Test
    fun `qa thread expand, jump, delete and failure rollback behave correctly`() = runTest {
        val workId = WorkId("qa_ops")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "追问操作书"))
            outlines[workId.raw] = WorkOutline(
                workId = workId,
                title = "追问操作书",
                bodyChapters = listOf(ChapterOutlineItem(ChapterOrdinal(2), "第二章", ChapterRole.BODY, 6)),
                notesChapters = emptyList(),
                frontBackChapters = emptyList(),
            )
        }
        val reader = FakeReaderEngine()
        val thread = CompanionQaThreadSummary(
            threadId = "t2",
            scopeKey = "chapter:02",
            previewTitle = "这里为何转折？",
            turnCount = 2,
            lastUpdatedAtMs = 9_000L,
            ordinal = ChapterOrdinal(2),
        )
        val companion = FakeCompanionEngine(loadTestProfileRegistry()).apply {
            qaThreadsByChapter[2] = listOf(thread)
            qaTurnsByThread["t2"] = mutableListOf(
                CompanionQaTurn(1, "t2", "chapter:02", 0, "user", "这里为何转折？", 8_900L),
                CompanionQaTurn(2, "t2", "chapter:02", 1, "assistant", "作者引入了新证据。", 9_000L),
            )
        }

        val vm = BookDetailViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = reader,
            profileRegistry = loadTestProfileRegistry(),
            companionEngine = companion,
        )

        vm.toggleExpandQaThread("t2")
        assertEquals("t2", vm.uiState.value.expandedQaThreadId)
        assertEquals(2, vm.uiState.value.qaTurnsByThread["t2"]?.size)
        vm.toggleExpandQaThread("t2")
        assertNull(vm.uiState.value.expandedQaThreadId)

        vm.jumpToQaThread(thread)
        val jump = vm.uiState.value.pendingCompanionOpen
        assertNotNull(jump)
        assertEquals(ChapterOrdinal(2), jump?.ordinal)
        assertEquals(ToolId("ask"), jump?.toolId)
        assertEquals("t2", jump?.threadId)
        assertEquals(listOf(ReadingSurfaceMode.REFLOWABLE), reader.openModes)
        assertTrue(reader.flushCalls >= 1)

        vm.deleteQaThread("t2")
        assertTrue(vm.uiState.value.qaThreads.isEmpty())
        assertEquals(listOf("t2"), companion.deletedThreads)

        // Delete failure leaves list untouched
        val failingCompanion = object : app.banread.model.CompanionEngine by companion {
            override suspend fun listAllQaThreads(workId: WorkId) = listOf(thread)
            override suspend fun deleteQaThread(workId: WorkId, threadId: String) {
                throw IllegalStateException("db error")
            }
        }
        val vmErr = BookDetailViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = reader,
            profileRegistry = loadTestProfileRegistry(),
            companionEngine = failingCompanion,
        )
        vmErr.deleteQaThread("t2")
        assertEquals(1, vmErr.uiState.value.qaThreads.size)
        assertTrue(vmErr.uiState.value.snackbarMessage.orEmpty().isNotBlank())
        assertFalse(vmErr.uiState.value.snackbarMessage.orEmpty().contains("已删除"))
    }

    @Test
    fun `CompanionViewModel openSheet restores requested historical thread instead of latest`() = runTest {
        val workId = WorkId("qa_open")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "追问直达测试"))
        }
        val registry = loadTestProfileRegistry()
        val companion = FakeCompanionEngine(registry).apply {
            qaThreadsByChapter[2] = listOf(
                CompanionQaThreadSummary("thread-new", "chapter:02", "最新提问", 2, 200L, ChapterOrdinal(2)),
                CompanionQaThreadSummary("thread-old", "chapter:02", "历史提问", 2, 100L, ChapterOrdinal(2)),
            )
            qaTurnsByThread["thread-new"] = mutableListOf(
                CompanionQaTurn(1L, "thread-new", "chapter:02", 0, "user", "最新提问", 190L),
                CompanionQaTurn(2L, "thread-new", "chapter:02", 1, "assistant", "最新回答", 200L),
            )
            qaTurnsByThread["thread-old"] = mutableListOf(
                CompanionQaTurn(3L, "thread-old", "chapter:02", 0, "user", "历史提问", 90L),
                CompanionQaTurn(4L, "thread-old", "chapter:02", 1, "assistant", "历史回答", 100L),
            )
        }
        val vm = app.banread.app.ui.companion.CompanionViewModel(
            companion,
            vault,
            FakeReaderEngine(),
            registry,
            FakeVizHostController(),
        )

        vm.openSheet(
            workId = workId,
            currentOrdinal = ChapterOrdinal(2),
            initialToolId = ToolId("ask"),
            initialThreadId = "thread-old",
        )

        assertEquals("thread-old", vm.uiState.value.activeQaThreadId)
        assertEquals("历史提问", vm.uiState.value.qaMessages.single().question)
        assertEquals("历史回答", vm.uiState.value.qaMessages.single().answerMarkdown)
    }
}
