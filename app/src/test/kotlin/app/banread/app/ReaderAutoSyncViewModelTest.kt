package app.banread.app

import androidx.lifecycle.viewModelScope
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.pdf.PdfReaderViewModel
import app.banread.app.ui.reader.ReflowReaderViewModel
import app.banread.model.BlockId
import app.banread.model.BundleTransferState
import app.banread.model.ChapterOrdinal
import app.banread.model.CrossBookHit
import app.banread.model.DesktopBookSummary
import app.banread.model.DesktopEndpointInfo
import app.banread.model.DeviceId
import app.banread.model.HighlightStyle
import app.banread.model.OutboxTicket
import app.banread.model.ReadingAnchor
import app.banread.model.SyncCoordinator
import app.banread.model.SyncMergeOutcome
import app.banread.model.TextQuote
import app.banread.model.WorkId
import app.banread.reader.SelectionRect
import app.banread.reader.TextSelectionEvent
import app.banread.sync.DefaultSyncCoordinator
import app.banread.sync.InMemoryDesktopGatewayAdapter
import app.banread.sync.SyncCoordinatorTestFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderAutoSyncViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `ReflowReaderViewModel fires scheduleWorkSync once per CRUD via FakeReaderEngine callback and does not double-fire on exit`() = runTest {
        val workId = WorkId("vm_sync_reflow")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "流式自动同步"))
        }
        val syncCoord = RecordingSyncCoordinator()
        val engine = FakeReaderEngine(onLocalWorkStatePersisted = syncCoord::scheduleWorkSync)
        val surface = FakeReflowSurfaceController()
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

        // When onExitSync is provided and progress is clean, onExitReader invokes onExitSync once and does not double-invoke syncCoordinator.
        val flushBeforeExit = engine.flushCalls
        vm.onExitReader()
        assertEquals(flushBeforeExit + 1, engine.flushCalls)
        assertEquals(6, syncCoord.scheduledWorkIds.size)
        assertEquals(listOf(workId), exitCallbacks)

        // Cancelled viewModelScope still invokes onExitSync once without double-invoking syncCoordinator.
        vm.viewModelScope.cancel()
        vm.onExitReader()
        assertEquals(6, syncCoord.scheduledWorkIds.size)
        assertEquals(listOf(workId, workId), exitCallbacks)

        // Without onExitSync and with clean progress, fallback invokes syncCoordinator once.
        val vmWithoutExitHook = ReflowReaderViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = engine,
            surfaceController = surface,
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = syncCoord,
        )
        vmWithoutExitHook.onExitReader()
        assertEquals(7, syncCoord.scheduledWorkIds.size)
    }

    @Test
    fun `PdfReaderViewModel fires scheduleWorkSync once per CRUD via FakeReaderEngine callback and does not double-fire on exit`() = runTest {
        val workId = WorkId("vm_sync_pdf")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "PDF 自动同步", format = "PDF", isScannedPdf = true))
        }
        val syncCoord = RecordingSyncCoordinator()
        val engine = FakeReaderEngine(onLocalWorkStatePersisted = syncCoord::scheduleWorkSync)
        val pdfCtrl = FakePdfSurfaceController()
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
        assertEquals(3, syncCoord.scheduledWorkIds.size)
        assertEquals(listOf(workId), exitCallbacks)

        vm.viewModelScope.cancel()
        vm.onExitReader()
        assertEquals(3, syncCoord.scheduledWorkIds.size)
        assertEquals(listOf(workId, workId), exitCallbacks)

        // Without onExitSync and with clean progress, fallback invokes syncCoordinator once.
        val vmWithoutExitHook = PdfReaderViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = engine,
            pdfSurfaceController = pdfCtrl,
            companionEngine = FakeCompanionEngine(loadTestProfileRegistry()),
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = syncCoord,
        )
        vmWithoutExitHook.onExitReader()
        assertEquals(4, syncCoord.scheduledWorkIds.size)
    }

    @Test
    fun `exit flush with persisted-sequence guard schedules work sync once even when progress is dirty`() = runTest {
        val workId = WorkId("vm_exit_dedupe")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "退出去重同步"))
        }
        val syncCoord = RecordingSyncCoordinator()
        val persistedSeq = ConcurrentHashMap<String, AtomicLong>()
        val engine = FakeReaderEngine(
            onLocalWorkStatePersisted = { w ->
                persistedSeq.computeIfAbsent(w.raw) { AtomicLong(0L) }.incrementAndGet()
                syncCoord.scheduleWorkSync(w)
            },
        )
        var exitFlushSeq = 0L
        val vm = ReflowReaderViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = engine,
            surfaceController = FakeReflowSurfaceController(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = syncCoord,
            onExitSync = { w ->
                val seqNow = persistedSeq[w.raw]?.get() ?: 0L
                if (seqNow == exitFlushSeq) {
                    syncCoord.scheduleWorkSync(w)
                }
            },
        )

        // Dirty progress: flushPendingProgress() persists and fires callback once; exit hook sees seq advance and does not double-fire.
        engine.goTo(
            ReadingAnchor.ReflowCfi(
                ordinal = ChapterOrdinal(2),
                href = "OEBPS/ch_02.xhtml",
                progression = 0.5f,
                totalProgression = 0.3f,
                cfi = "epubcfi(/6/4!/4/6)",
                textQuote = TextQuote("", "翻页", ""),
                blockId = BlockId("B02"),
            ),
        )
        exitFlushSeq = persistedSeq[workId.raw]?.get() ?: 0L
        vm.onExitReader()
        assertEquals(listOf(workId), syncCoord.scheduledWorkIds)

        // Clean progress: flushPendingProgress() does not fire callback, so exit hook fires syncCoordinator once.
        exitFlushSeq = persistedSeq[workId.raw]?.get() ?: 0L
        vm.onExitReader()
        assertEquals(listOf(workId, workId), syncCoord.scheduledWorkIds)
    }

    @Test
    fun `P2-1 dirty-progress onExitReader does not call onExitSync when flush already triggered DefaultSyncCoordinator`() = runTest {
        val root = tempFolder.newFolder("p21_dirty_exit")
        val workId = WorkId("vm_p21_exit")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "P2-1 退出去重"))
        }
        lateinit var realCoord: DefaultSyncCoordinator
        val engine = FakeReaderEngine(
            onLocalWorkStatePersisted = { w -> realCoord.scheduleWorkSync(w) },
        )
        realCoord = SyncCoordinatorTestFactory.createForTest(
            filesRoot = root,
            libraryVault = vault,
            readerEngine = engine,
            companionEngine = null,
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("p21-exit-dev"),
            desktopBridge = InMemoryDesktopGatewayAdapter(),
        )
        realCoord.pairDesktopViaQr("bc-pair://v1?base=http://127.0.0.1:8780&token=tok-p21").getOrThrow()

        val exitCallbacks = mutableListOf<WorkId>()
        val reflowVm = ReflowReaderViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = engine,
            surfaceController = FakeReflowSurfaceController(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = realCoord,
            onExitSync = { exitCallbacks += it },
        )

        // Dirty progress: flushPendingProgress() advances realCoord.scheduledWorkSyncCount -> onExitSync must NOT fire!
        engine.goTo(
            ReadingAnchor.ReflowCfi(
                ordinal = ChapterOrdinal(2),
                href = "OEBPS/ch_02.xhtml",
                progression = 0.4f,
                totalProgression = 0.2f,
                cfi = "epubcfi(/6/4!/4/4)",
                textQuote = TextQuote("", "脏进度", ""),
                blockId = BlockId("B02"),
            ),
        )
        reflowVm.onExitReader()
        assertEquals(1L, realCoord.scheduledWorkSyncCount(workId))
        assertTrue("onExitSync must not fire when flush already scheduled sync", exitCallbacks.isEmpty())

        // Clean progress: flushPendingProgress() does not schedule sync -> onExitSync fires once!
        reflowVm.onExitReader()
        assertEquals(1L, realCoord.scheduledWorkSyncCount(workId))
        assertEquals(listOf(workId), exitCallbacks)

        // Same contract on PdfReaderViewModel!
        val pdfWorkId = WorkId("vm_p21_pdf")
        vault.worksFlow.value = listOf(sampleWorkSummary(pdfWorkId.raw, "P2-1 PDF 退出", format = "PDF"))
        val pdfExitCallbacks = mutableListOf<WorkId>()
        val pdfVm = PdfReaderViewModel(
            workId = pdfWorkId,
            libraryVault = vault,
            readerEngine = engine,
            pdfSurfaceController = FakePdfSurfaceController(),
            companionEngine = FakeCompanionEngine(loadTestProfileRegistry()),
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = realCoord,
            onExitSync = { pdfExitCallbacks += it },
        )
        engine.open(pdfWorkId, app.banread.model.ReadingSurfaceMode.PDF_FIXED)
        engine.goTo(ReadingAnchor.PdfPage(ChapterOrdinal(2), pageIndex = 1, normalizedBoxes = emptyList()))
        pdfVm.onExitReader()
        assertEquals(1L, realCoord.scheduledWorkSyncCount(pdfWorkId))
        assertTrue(pdfExitCallbacks.isEmpty())

        pdfVm.onExitReader()
        assertEquals(listOf(pdfWorkId), pdfExitCallbacks)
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
