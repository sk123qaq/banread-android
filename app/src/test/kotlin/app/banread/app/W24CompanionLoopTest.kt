package app.banread.app

import app.banread.app.ui.companion.CompanionArtifactFormatter
import app.banread.app.ui.companion.CompanionDetent
import app.banread.app.ui.companion.CompanionScopeChoice
import app.banread.app.ui.companion.CompanionViewModel
import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.CachedToolSummary
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionBlockPin
import app.banread.model.CompanionEvent
import app.banread.model.CompanionPinTool
import app.banread.model.CompanionQaThreadSummary
import app.banread.model.CompanionQaTurn
import app.banread.model.DesktopCompanionNote
import app.banread.model.ExtItem
import app.banread.model.ExtSection
import app.banread.model.Provenance
import app.banread.model.ToolId
import app.banread.model.WorkId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class W24CompanionLoopTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val workId = WorkId("w_loop")

    @Test
    fun `formatter labels extras and renders each dossier item exactly once`() {
        val sectionItem = ExtItem(
            title = "海关档案的主张",
            text = "",
            body = "作者依据海关档案提出主张。",
            detail = "",
            blocks = listOf(BlockId("B02")),
            source = Provenance.SOURCE_TEXT,
            extraFields = mapOf("stance" to "贸易保护", "work_ref" to "《大分流》"),
        )
        val supplementItem = ExtItem(
            title = "世界史坐标对照",
            text = "",
            body = "与 18 世纪欧洲的同期结构对照。",
            detail = "",
            blocks = emptyList(),
            source = Provenance.SUPPLEMENT,
            extraFields = mapOf("era_region" to "18 世纪·西欧"),
        )
        val flatItem = ExtItem(
            title = "补充对照",
            text = "",
            body = "与同代世界史坐标对照。",
            detail = "",
            blocks = emptyList(),
            source = Provenance.SUPPLEMENT,
            extraFields = mapOf("era_region" to "18 世纪·西欧"),
        )
        val dossier = AuditedArtifact.ExtensionDossier(
            blueprint = "extension_dossier",
            caption = "史观对照",
            sections = listOf(
                ExtSection(
                    id = "historiography",
                    title = "史观与归因对撞",
                    items = listOf(sectionItem, supplementItem),
                ),
            ),
            items = listOf(flatItem),
        )

        val markdown = CompanionArtifactFormatter.formatArtifactAsMarkdown(dossier)
        assertEquals(1, Regex("海关档案的主张").findAll(markdown).count())
        // sections 优先渲染，legacy 平铺 items 不再重复输出
        assertEquals(0, Regex("补充对照").findAll(markdown).count())
        assertEquals(1, Regex("世界史坐标对照").findAll(markdown).count())
        assertTrue(markdown.contains("[原文]"))
        assertTrue(markdown.contains("[补充]"))
        assertTrue(markdown.contains("[B02]"))

        assertEquals("对照著作", CompanionArtifactFormatter.extraFieldDisplayLabel("work_ref"))
        assertEquals("时空坐标", CompanionArtifactFormatter.extraFieldDisplayLabel("era_region"))
        assertEquals("研究方法", CompanionArtifactFormatter.extraFieldDisplayLabel("method_type"))
        assertEquals(null, CompanionArtifactFormatter.extraFieldDisplayLabel("section"))
        assertEquals("1.2K", CompanionArtifactFormatter.formatTokenCount(1_234))
        assertEquals("2.0M", CompanionArtifactFormatter.formatTokenCount(2_000_000))
        assertEquals("约 300 tokens", CompanionArtifactFormatter.formatTokenEstimateLabel(app.banread.model.TokenEstimate(100, 200, true)))
        assertEquals(
            "就「方法与样本局限」继续追问…",
            CompanionArtifactFormatter.dynamicQaPlaceholder(CompanionScopeChoice.CHAPTER, "方法与样本局限"),
        )
        assertEquals(
            "就所选段落追问…",
            CompanionArtifactFormatter.dynamicQaPlaceholder(CompanionScopeChoice.SELECTION, "方法与样本局限"),
        )
    }

    @Test
    fun `detent math snaps to the nearest stop and lets a peek sheet swipe closed`() {
        assertEquals(0.20f, CompanionArtifactFormatter.detentFraction(CompanionDetent.PEEK, false), 0.001f)
        assertEquals(0.60f, CompanionArtifactFormatter.detentFraction(CompanionDetent.HALF, false), 0.001f)
        assertEquals(0.92f, CompanionArtifactFormatter.detentFraction(CompanionDetent.FULL, false), 0.001f)
        assertEquals(0.32f, CompanionArtifactFormatter.detentFraction(CompanionDetent.PEEK, true), 0.001f)

        assertEquals(
            CompanionDetent.CLOSED,
            CompanionArtifactFormatter.snapCompanionDetent(0.18f, CompanionDetent.PEEK, 80f, 64f, false),
        )
        assertEquals(
            CompanionDetent.PEEK,
            CompanionArtifactFormatter.snapCompanionDetent(0.30f, CompanionDetent.HALF, 100f, 64f, false),
        )
        assertEquals(
            CompanionDetent.HALF,
            CompanionArtifactFormatter.snapCompanionDetent(0.58f, CompanionDetent.HALF, -20f, 64f, false),
        )
        assertEquals(
            CompanionDetent.FULL,
            CompanionArtifactFormatter.snapCompanionDetent(0.90f, CompanionDetent.HALF, -120f, 64f, false),
        )
        assertEquals(
            CompanionDetent.PEEK,
            CompanionArtifactFormatter.snapCompanionDetent(0.40f, CompanionDetent.HALF, 0f, 64f, false),
        )
    }

    @Test
    fun `syncReaderChapter preloads pins cached tools desktop notes and chapter scoped threads`() = runTest {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_loop", "明清贸易史", profileId = "history"))
        }
        val registry = loadTestProfileRegistry()
        val companion = FakeCompanionEngine(registry)
        val reader = FakeReaderEngine()
        val vizHost = FakeVizHostController()
        val vm = CompanionViewModel(companion, vault, reader, registry, vizHost)

        val noteCard = AuditedArtifact.MarkdownReadCard(
            caption = "桌面旁批",
            markdown = "来自桌面的对照札记 [B03]",
        )
        companion.pinnedBlocksByChapter[1] = listOf(
            CompanionBlockPin(
                blockId = BlockId("B01"),
                tools = listOf(CompanionPinTool(ToolId("method_audit"), "论证起点")),
            ),
        )
        companion.cachedToolsByChapter[1] = listOf(
            CachedToolSummary(ToolId("method_audit"), "chapter:01", isPinned = true, isStale = false, tokenCost = 42L, updatedAtMs = 1L),
        )
        companion.desktopNotesByChapter[1] = listOf(
            DesktopCompanionNote(
                noteId = "desk01",
                ordinal = ChapterOrdinal(1),
                scopeKey = "note:01:desk01",
                toolId = ToolId("note"),
                artifact = noteCard,
                isPinned = true,
                createdAtMs = 1L,
            ),
        )
        companion.qaThreadsByChapter[1] = listOf(
            CompanionQaThreadSummary("thread-one", "chapter:01", "第一问", 2, 10L),
        )
        companion.qaTurnsByThread["thread-one"] = mutableListOf(
            CompanionQaTurn(1L, "thread-one", "chapter:01", 0, "user", "第一问", 5L),
            CompanionQaTurn(2L, "thread-one", "chapter:01", 1, "assistant", "第一答", 6L),
        )
        companion.qaThreadsByChapter[2] = listOf(
            CompanionQaThreadSummary("thread-two", "chapter:02", "第二章的问题", 2, 20L),
        )
        companion.qaTurnsByThread["thread-two"] = mutableListOf(
            CompanionQaTurn(3L, "thread-two", "chapter:02", 0, "user", "第二章的问题", 7L),
            CompanionQaTurn(4L, "thread-two", "chapter:02", 1, "assistant", "第二章的回答", 8L),
        )

        vm.syncReaderChapter(workId, ChapterOrdinal(1))

        val first = vm.uiState.value
        assertEquals(workId, first.workId)
        assertEquals(1, first.pinnedBlocks.size)
        assertEquals(BlockId("B01"), first.pinnedBlocks.single().blockId)
        assertTrue(ToolId("method_audit") in first.cachedToolIds)
        assertEquals(1, first.desktopNotes.size)
        assertEquals("desk01", first.desktopNotes.single().noteId)
        assertEquals(1, first.qaThreads.size)
        assertEquals("thread-one", first.activeQaThreadId)
        assertEquals("第一问", first.qaMessages.single().question)
        assertEquals("第一答", first.qaMessages.single().answerMarkdown)
        assertFalse(first.qaMessages.single().isStreaming)

        vm.syncReaderChapter(workId, ChapterOrdinal(2))

        val second = vm.uiState.value
        assertEquals(ChapterOrdinal(2), second.currentChapterOrdinal)
        assertEquals("thread-two", second.activeQaThreadId)
        assertEquals("第二章的问题", second.qaMessages.single().question)
        assertTrue(second.desktopNotes.isEmpty())
        assertTrue(second.cachedToolIds.isEmpty())
    }

    @Test
    fun `checklist toggle and pin write through to the engine and survive republish`() = runTest {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_loop", "明清贸易史", profileId = "history"))
        }
        val registry = loadTestProfileRegistry()
        val companion = FakeCompanionEngine(registry)
        val reader = FakeReaderEngine()
        val vizHost = FakeVizHostController()
        val vm = CompanionViewModel(companion, vault, reader, registry, vizHost)

        val checklistItem = ExtItem(
            title = "核对样本年份",
            text = "",
            body = "确认样本覆盖 1750–1850。",
            detail = "",
            blocks = listOf(BlockId("B04")),
            source = Provenance.SOURCE_TEXT,
            checked = false,
        )
        val dossier = AuditedArtifact.ExtensionDossier(
            blueprint = "extension_checklist",
            caption = "论证检查清单",
            items = listOf(checklistItem),
        )
        companion.runToolHandler = { request ->
            when {
                request.tool.raw == "method_audit" -> listOf(CompanionEvent.Done(dossier, isPinned = false, tokenCost = 128L))
                else -> listOf(CompanionEvent.CachedHit(dossier, isStale = true, isPinned = true, tokenCost = 256L))
            }
        }

        vm.openSheet(workId = workId, currentOrdinal = ChapterOrdinal(1), detent = CompanionDetent.HALF)
        vm.selectTool(ToolId("method_audit"))
        vm.startActiveTool()

        val ready = vm.uiState.value
        assertNotNull(ready.activeArtifact)
        assertEquals(128L, ready.activeArtifactTokenCost)
        assertFalse(ready.isActiveArtifactStale)

        vm.toggleChecklistItem(sectionIndex = 0, itemIndex = 0, itemTitle = "核对样本年份")

        val persisted = companion.artifactUpdates.last().second as AuditedArtifact.ExtensionDossier
        assertEquals(true, persisted.items.single().checked)
        assertEquals(true, (vm.uiState.value.activeArtifact as AuditedArtifact.ExtensionDossier).items.single().checked)

        vm.toggleActiveArtifactPin()
        assertEquals(true, companion.pinnedUpdates.last().second)
        assertTrue(vm.uiState.value.isActiveArtifactPinned)

        vm.selectTool(ToolId("compare_context"))
        vm.startActiveTool()
        val stale = vm.uiState.value
        assertTrue(stale.isActiveArtifactStale)
        assertTrue(stale.isActiveArtifactPinned)
        assertEquals(256L, stale.activeArtifactTokenCost)
    }

    @Test
    fun `follow up attaches artifact context and stop cancels the streaming answer`() = runTest {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_loop", "明清贸易史", profileId = "history"))
        }
        val registry = loadTestProfileRegistry()
        val companion = FakeCompanionEngine(registry)
        val reader = FakeReaderEngine()
        val vizHost = FakeVizHostController()
        val vm = CompanionViewModel(companion, vault, reader, registry, vizHost)

        val card = AuditedArtifact.MarkdownReadCard(
            caption = "多史家视角对照",
            readingNote = "先看证据再谈因果",
            markdown = "作者使用海关档案 [B02]",
        )
        companion.runToolHandler = { listOf(CompanionEvent.Done(card, tokenCost = 64L)) }
        companion.askHandler = { _: String ->
            flow {
                emit(CompanionEvent.StreamingDelta("先回答一半…", isThinking = false))
                kotlinx.coroutines.awaitCancellation()
            }
        }

        vm.openSheet(workId = workId, currentOrdinal = ChapterOrdinal(1), detent = CompanionDetent.HALF)
        vm.selectTool(ToolId("compare_context"))
        vm.startActiveTool()
        assertEquals("多史家视角对照", vm.uiState.value.attachedContextLabel)

        vm.askFollowUp("这段档案可靠吗")

        assertEquals(1, companion.askContexts.size)
        val attached = companion.askContexts.single()
        assertNotNull(attached)
        assertTrue(attached!!.contains("海关档案"))
        assertTrue(vm.uiState.value.qaMessages.single().isStreaming)

        vm.stopFollowUp()

        val stopped = vm.uiState.value.qaMessages.single()
        assertFalse(stopped.isStreaming)
        assertFalse(stopped.answerMarkdown.isBlank())
        assertEquals("已停止生成", vm.uiState.value.toastMessage)

        vm.clearAttachedContext()
        assertTrue(vm.uiState.value.attachedContextDismissed)
    }

    @Test
    fun `thread selection and deletion start a fresh thread when the active one disappears`() = runTest {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_loop", "明清贸易史", profileId = "history"))
        }
        val registry = loadTestProfileRegistry()
        val companion = FakeCompanionEngine(registry)
        val reader = FakeReaderEngine()
        val vizHost = FakeVizHostController()
        val vm = CompanionViewModel(companion, vault, reader, registry, vizHost)

        companion.qaThreadsByChapter[1] = listOf(
            CompanionQaThreadSummary("thread-b", "chapter:01", "第二问", 2, 30L),
            CompanionQaThreadSummary("thread-a", "chapter:01", "第一问", 2, 20L),
        )
        companion.qaTurnsByThread["thread-a"] = mutableListOf(
            CompanionQaTurn(1L, "thread-a", "chapter:01", 0, "user", "第一问", 1L),
            CompanionQaTurn(2L, "thread-a", "chapter:01", 1, "assistant", "第一答", 2L),
        )
        companion.qaTurnsByThread["thread-b"] = mutableListOf(
            CompanionQaTurn(3L, "thread-b", "chapter:01", 0, "user", "第二问", 3L),
            CompanionQaTurn(4L, "thread-b", "chapter:01", 1, "assistant", "第二答", 4L),
        )

        vm.syncReaderChapter(workId, ChapterOrdinal(1))
        assertEquals("thread-b", vm.uiState.value.activeQaThreadId)

        vm.selectQaThread("thread-a")
        assertEquals("thread-a", vm.uiState.value.activeQaThreadId)
        assertEquals("第一问", vm.uiState.value.qaMessages.single().question)

        vm.deleteQaThread("thread-a")
        assertTrue("thread-a" in companion.deletedThreads)
        assertEquals("已删除历史对话", vm.uiState.value.toastMessage)
        val afterDelete = vm.uiState.value
        assertEquals("thread-b", afterDelete.qaThreads.single().threadId)
        assertTrue(afterDelete.qaMessages.isEmpty())
        assertNotNull(afterDelete.activeQaThreadId)
        assertTrue(afterDelete.activeQaThreadId != "thread-a")
    }

    @Test
    fun `save as note writes a yellow annotation against the anchored paragraph`() = runTest {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_loop", "明清贸易史", profileId = "history"))
        }
        val registry = loadTestProfileRegistry()
        val companion = FakeCompanionEngine(registry)
        val reader = FakeReaderEngine()
        val vizHost = FakeVizHostController()
        val vm = CompanionViewModel(companion, vault, reader, registry, vizHost)

        val card = AuditedArtifact.MarkdownReadCard(
            caption = "方法与样本局限",
            markdown = "作者使用海关档案 [B02]",
        )
        companion.runToolHandler = { listOf(CompanionEvent.Done(card)) }

        vm.openSheet(workId = workId, currentOrdinal = ChapterOrdinal(1), detent = CompanionDetent.HALF)
        vm.selectTool(ToolId("method_audit"))
        vm.startActiveTool()
        vm.saveActiveArtifactAsNote()

        assertEquals(1, reader.savedAnnotations.size)
        val saved = reader.savedAnnotations.single()
        assertEquals(workId, saved.first)
        assertTrue(saved.second is app.banread.model.ReadingAnchor)
        assertEquals("YELLOW", saved.third.first)
        assertTrue(saved.third.second.contains("方法与样本局限"))
        assertEquals("已存为本书笔记", vm.uiState.value.toastMessage)
    }
}
