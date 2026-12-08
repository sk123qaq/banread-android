package app.banread.app

import androidx.lifecycle.viewModelScope
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.pdf.PdfReaderViewModel
import app.banread.app.ui.reader.ReflowReaderViewModel
import app.banread.model.BlockId
import app.banread.model.BundleTransferState
import app.banread.model.ChapterOrdinal
import app.banread.model.CrossBookHit
import app.banread.model.DesktopBookSummary
import app.banread.model.DesktopEndpointInfo
import app.banread.model.HighlightStyle
import app.banread.model.OutboxTicket
import app.banread.model.ReadingAnchor
import app.banread.model.SyncCoordinator
import app.banread.model.SyncMergeOutcome
import app.banread.model.TextQuote
import app.banread.model.WorkId
import app.banread.reader.SelectionRect
import app.banread.reader.TextSelectionEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderAutoSyncViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @Test
    fun `ReflowReaderViewModel schedules work sync on annotation crud, bookmark toggle, and reader exit`() = runTest {
        val workId = WorkId("vm_sync_reflow")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "流式自动同步"))
        }
        val engine = FakeReaderEngine()
        val surface = FakeReflowSurfaceController()
        val syncCoord = RecordingSyncCoordinator()
        val exitCallbacks = mutableListOf<WorkId>()

        val vm = ReflowReaderViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = engine,
            surfaceController = surface,
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = syncCoord,
            onExitSync = { exitCallbacks += it },
        )

        val anchor = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(2),
            href = "OEBPS/ch_02.xhtml",
            progression = 0.25f,
            totalProgression = 0.1f,
            cfi = "epubcfi(/6/4!/4/2)",
            textQuote = TextQuote("", "测试段落", ""),
            blockId = BlockId("B01"),
        )
        surface.emitSelection(TextSelectionEvent(anchor, "测试段落", SelectionRect(0f, 0f, 50f, 20f)))
        vm.highlightSelection("YELLOW")
        assertEquals(1, syncCoord.scheduledWorkIds.size)

        surface.emitSelection(TextSelectionEvent(anchor, "笔记段落", SelectionRect(0f, 0f, 50f, 20f)))
        vm.saveSelectionNote("新增笔记")
        assertEquals(2, syncCoord.scheduledWorkIds.size)

        val note = vm.uiState.value.annotations.first()
        vm.openEditAnnotation(note)
        vm.updateEditingAnnotationStyle(HighlightStyle.SOLID)
        assertEquals(3, syncCoord.scheduledWorkIds.size)

        vm.saveEditingAnnotationComment("修改后笔记")
        assertEquals(4, syncCoord.scheduledWorkIds.size)

        vm.deleteAnnotationById(note.noteId)
        assertEquals(5, syncCoord.scheduledWorkIds.size)

        vm.toggleBookmark()
        assertEquals(6, syncCoord.scheduledWorkIds.size)

        val flushBeforeExit = engine.flushCalls
        vm.onExitReader()
        assertEquals(flushBeforeExit + 1, engine.flushCalls)
        assertEquals(7, syncCoord.scheduledWorkIds.size)
        assertEquals(listOf(workId), exitCallbacks)

        // Even after viewModelScope is cancelled, onExitReader still triggers scheduleWorkSync.
        vm.viewModelScope.cancel()
        vm.onExitReader()
        assertEquals(8, syncCoord.scheduledWorkIds.size)
        assertEquals(listOf(workId, workId), exitCallbacks)
    }

    @Test
    fun `PdfReaderViewModel schedules work sync on bookmark toggle, VLM note save, and reader exit`() = runTest {
        val workId = WorkId("vm_sync_pdf")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "PDF 自动同步", format = "PDF", isScannedPdf = true))
        }
        val engine = FakeReaderEngine()
        val pdfCtrl = FakePdfSurfaceController()
        val syncCoord = RecordingSyncCoordinator()
        val exitCallbacks = mutableListOf<WorkId>()

        val vm = PdfReaderViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = engine,
            pdfSurfaceController = pdfCtrl,
            companionEngine = FakeCompanionEngine(loadTestProfileRegistry()),
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = syncCoord,
            onExitSync = { exitCallbacks += it },
        )

        vm.toggleCurrentPageBookmark()
        assertEquals(1, syncCoord.scheduledWorkIds.size)

        vm.toggleCurrentPageBookmark()
        assertEquals(2, syncCoord.scheduledWorkIds.size)

        vm.onCropRegionPngReady(byteArrayOf(7, 8, 9))
        vm.submitScannedRegionQuestion("解释此图")
        vm.saveVlmAnswerAsBookNote()
        assertEquals(3, syncCoord.scheduledWorkIds.size)

        val flushBeforeExit = engine.flushCalls
        vm.onExitReader()
        assertEquals(flushBeforeExit + 1, engine.flushCalls)
        assertEquals(4, syncCoord.scheduledWorkIds.size)
        assertEquals(listOf(workId), exitCallbacks)

        vm.viewModelScope.cancel()
        vm.onExitReader()
        assertEquals(5, syncCoord.scheduledWorkIds.size)
        assertEquals(listOf(workId, workId), exitCallbacks)
    }

    private class RecordingSyncCoordinator : SyncCoordinator {
        val scheduledWorkIds = mutableListOf<WorkId>()

        override suspend fun pairDesktopViaQr(qrPayload: String): Result<DesktopEndpointInfo> =
            Result.failure(UnsupportedOperationException())

        override suspend fun fetchDesktopCatalog(query: String?, onlyWithCache: Boolean): Result<List<DesktopBookSummary>> =
            Result.success(emptyList())

        override suspend fun fetchDesktopOutbox(): Result<List<OutboxTicket>> =
            Result.success(emptyList())

        override fun pullStudyPacks(workIds: List<WorkId>): Flow<BundleTransferState> = emptyFlow()

        override suspend fun reconcileWork(workId: WorkId): Result<SyncMergeOutcome> =
            Result.success(SyncMergeOutcome(workId, 0, null))

        override suspend fun queryCrossBookHits(
            workId: WorkId,
            queryText: String,
            sourcePassage: String?,
        ): Result<List<CrossBookHit>> = Result.success(emptyList())

        override fun scheduleWorkSync(workId: WorkId) {
            scheduledWorkIds += workId
        }
    }
}
