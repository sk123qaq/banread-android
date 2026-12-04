package app.banread.app

import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.reader.computeNormalizedCropRect
import app.banread.app.reader.mapNormalizedRectToPixelBounds
import app.banread.app.ui.companion.CompanionDetent
import app.banread.app.ui.companion.CompanionScopeChoice
import app.banread.app.ui.companion.CompanionViewModel
import app.banread.app.ui.pdf.PdfReaderViewModel
import app.banread.model.AppFailure
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionEvent
import app.banread.model.NormalizedRect
import app.banread.model.ToolId
import app.banread.model.ToolScope
import app.banread.model.VizHostEvent
import app.banread.model.WorkId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionAndPdfViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @Test
    fun `CompanionViewModel runs local knowledge tool, switches scope, and jumps back to the chapter`() = runTest {
        val workId = WorkId("w_comp")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_comp", "史记选读", profileId = "history"))
        }
        val reader = FakeReaderEngine()
        val registry = loadTestProfileRegistry()
        val vizHost = FakeVizHostController()
        val companion = FakeCompanionEngine(registry)

        val vm = CompanionViewModel(companion, vault, reader, registry, vizHost)
        vm.bindVizHost()
        var jumpedSignalCount = 0
        vm.openSheet(
            workId = workId,
            currentOrdinal = ChapterOrdinal(3),
            detent = CompanionDetent.HALF,
            onJumpedToReader = { jumpedSignalCount++ },
        )

        assertEquals(
            listOf(CompanionScopeChoice.SELECTION, CompanionScopeChoice.CHAPTER),
            CompanionScopeChoice.entries,
        )

        val toolIds = vm.uiState.value.tools.map { it.toolId.raw }
        // 章节与全书 scope：chapter_map + 蓝图 + 扩展；通用工具（explain/translate 等）只在 SELECTION scope
        assertTrue("chapter_map" in toolIds)
        assertTrue("parallel_timeline" in toolIds)
        assertTrue("historical_causality" in toolIds)
        assertTrue("compare_context" in toolIds)
        assertFalse("explain" in toolIds)
        assertFalse("ask" in toolIds)

        vm.selectScope(CompanionScopeChoice.CHAPTER)
        assertEquals(CompanionScopeChoice.CHAPTER, vm.uiState.value.scopeChoice)
        assertEquals(ToolScope.Chapter(ChapterOrdinal(3)), companion.runToolRequests.last().scope)

        val tokensBefore = companion.llmTokenCalls
        vm.selectTool(ToolId("compare_context"))
        vm.startActiveTool()
        assertTrue(companion.llmTokenCalls > tokensBefore)
        assertNull(vm.uiState.value.toolFailure)
        assertEquals(ToolId("compare_context"), companion.runToolRequests.last().tool)
        assertEquals(ToolScope.Chapter(ChapterOrdinal(3)), companion.runToolRequests.last().scope)

        vizHost.hostCallback?.invoke(VizHostEvent.OpenFullscreen)
        assertTrue(vm.uiState.value.isFullscreenVizOpen)
        assertEquals(listOf(true), vizHost.fullscreenHistory)

        vizHost.hostCallback?.invoke(VizHostEvent.OpenFullscreen)
        assertFalse(vm.uiState.value.isFullscreenVizOpen)
        assertEquals(listOf(true, false), vizHost.fullscreenHistory)

        vizHost.hostCallback?.invoke(VizHostEvent.OpenFullscreen)
        assertTrue(vm.uiState.value.isFullscreenVizOpen)

        vizHost.hostCallback?.invoke(VizHostEvent.JumpToBlock(BlockId("B04")))
        assertEquals(CompanionDetent.PEEK, vm.uiState.value.detent)
        assertFalse(vm.uiState.value.isFullscreenVizOpen)
        assertEquals(2_000L, reader.goToCalls.last().second)
        assertEquals(1, jumpedSignalCount)
    }

    @Test
    fun `PdfReaderViewModel computes normalized crop bounds, blocks reflow on scanned PDF, and streams VLM answer`() = runTest {
        val workId = WorkId("w_pdf_scan")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(
                sampleWorkSummary("w_pdf_scan", "几何原本影印", format = "PDF", isScannedPdf = true),
            )
        }
        val reader = FakeReaderEngine()
        val pdfSurface = FakePdfSurfaceController()
        val registry = loadTestProfileRegistry()
        val companion = FakeCompanionEngine(registry)
        val prefs = InMemoryAppPreferencesStore()

        val vm = PdfReaderViewModel(workId, vault, reader, pdfSurface, companion, prefs)

        vm.switchToTextReflowMode()
        assertFalse(vm.uiState.value.shouldSwitchToReflowScreen)
        assertNotNull(vm.uiState.value.statusBanner)

        val norm = computeNormalizedCropRect(
            startX = 100f,
            startY = 200f,
            endX = 300f,
            endY = 500f,
            canvasWidth = 400f,
            canvasHeight = 800f,
        )
        assertNotNull(norm)
        assertEquals(NormalizedRect(0.25f, 0.25f, 0.75f, 0.625f), norm)

        assertNull(computeNormalizedCropRect(10f, 10f, 12f, 12f, 400f, 800f))

        val pxBounds = mapNormalizedRectToPixelBounds(norm!!, bitmapWidth = 1000, bitmapHeight = 1600)
        assertNotNull(pxBounds)
        assertEquals(250, pxBounds!!.x)
        assertEquals(400, pxBounds.y)
        assertEquals(500, pxBounds.width)
        assertEquals(600, pxBounds.height)

        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        vm.onCropRegionPngReady(fakePng)
        assertTrue(vm.uiState.value.showVlmPromptDialog)

        vm.submitScannedRegionQuestion("解释勾股弦面积割补")
        assertTrue(vm.uiState.value.showVlmResultSheet)
        assertFalse(vm.uiState.value.isVlmStreaming)
        assertEquals("Thinking...", vm.uiState.value.vlmThinkingText)
        assertTrue(vm.uiState.value.vlmAnswerMarkdown.contains("解析结论"))

        companion.scannedRegionHandler = { _, _, _, _ ->
            flow {
                emit(
                    CompanionEvent.Failure(
                        AppFailure.ProviderAuthOrQuota("none", null, "No active LLM provider configured for vision query"),
                    ),
                )
            }
        }
        vm.submitScannedRegionQuestion("再问一次", pngBytesOverride = fakePng)
        assertTrue(vm.uiState.value.vlmFailure is AppFailure.ProviderAuthOrQuota)
    }
}
