package app.banread.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.library.LibraryVaultFactory
import app.banread.model.BcBookManifest
import app.banread.model.BlockId
import app.banread.model.BookRendererPort
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.LibraryVault
import app.banread.model.LogicalChapterEntry
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReaderEngine
import app.banread.model.ReaderSessionState
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.TextQuote
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.internal.DefaultReaderEngine
import app.banread.reader.internal.ReaderDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DefaultReaderEngineDualAdapterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private lateinit var vault: LibraryVault
    private lateinit var db: ReaderDatabase
    private lateinit var reflowRenderer: RecordingRenderer
    private lateinit var pdfRenderer: RecordingRenderer
    private val json = Json { encodeDefaults = true; prettyPrint = false }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("dual_adapter_files")
        vault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        db = ReaderDatabase.getOrBuild(context, allowInMemory = true)
        reflowRenderer = RecordingRenderer("reflow")
        pdfRenderer = RecordingRenderer("pdf")
    }

    @After
    fun tearDown() {
        db.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `unified engine routes open, goTo, and annotations to active mode adapter only`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = buildEngine(dispatcher)
        try {
            val wReflow = ingestBcBook(tempFolder.newFile("DR01.bcbook"), chapterCount = 4)
            val wDual = ingestBcBook(tempFolder.newFile("DR02.bcbook"), chapterCount = 4)
            providePdfAsset(wDual)

            engine.open(wReflow, ReadingSurfaceMode.REFLOWABLE)
            assertEquals(1, reflowRenderer.loadedRoots.size)
            assertEquals(0, pdfRenderer.loadedRoots.size)

            val reflowAnchor = vault.resolveAnchor(wReflow, ChapterOrdinal(2), BlockId("B01"))
            engine.goTo(reflowAnchor)
            engine.saveAnnotation(wReflow, reflowAnchor, "YELLOW", "流式笔记")
            val reflowNoteId = engine.listNoteLogEntries(wReflow).single().noteId
            engine.updateAnnotation(wReflow, reflowNoteId, "GREEN", "更新流式笔记")
            engine.deleteAnnotation(wReflow, reflowNoteId)

            assertEquals(1, reflowRenderer.navigatedAnchors.size)
            assertEquals(3, reflowRenderer.decorationUpdates.size)
            assertEquals(0, pdfRenderer.navigatedAnchors.size)
            assertEquals(0, pdfRenderer.decorationUpdates.size)

            engine.open(wDual, ReadingSurfaceMode.PDF_FIXED)
            assertEquals(1, pdfRenderer.loadedRoots.size)
            assertTrue(pdfRenderer.loadedRoots.single().endsWith("${wDual.raw}.pdf"))
            assertEquals(1, reflowRenderer.loadedRoots.size)

            val pdfAnchor = ReadingAnchor.PdfPage(ChapterOrdinal(3), pageIndex = 2, normalizedBoxes = emptyList())
            engine.goTo(pdfAnchor)
            engine.saveAnnotation(wDual, pdfAnchor, "BLUE", "PDF 笔记")
            val pdfNoteId = engine.listNoteLogEntries(wDual).single().noteId
            engine.updateAnnotation(wDual, pdfNoteId, "PINK", "更新 PDF 笔记")
            engine.deleteAnnotation(wDual, pdfNoteId)

            assertEquals(1, pdfRenderer.navigatedAnchors.size)
            assertEquals(3, pdfRenderer.decorationUpdates.size)
            assertEquals(1, reflowRenderer.navigatedAnchors.size)
            assertEquals(3, reflowRenderer.decorationUpdates.size)
        } finally {
            engine.close()
        }
    }

    @Test
    fun `switchPdfSurface rebinds location collector and drops stale events from inactive adapter`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = buildEngine(dispatcher)
        try {
            val workId = ingestBcBook(tempFolder.newFile("DR03.bcbook"), chapterCount = 6)
            providePdfAsset(workId)

            engine.open(workId, ReadingSurfaceMode.PDF_FIXED)
            assertEquals(ReadingSurfaceMode.PDF_FIXED, engine.activeState.value.mode)

            val page2 = ReadingAnchor.PdfPage(ChapterOrdinal(2), pageIndex = 1, normalizedBoxes = emptyList())
            pdfRenderer.emitLocation(page2)
            advanceUntilIdle()
            assertEquals(page2, engine.activeState.value.currentCursor)

            // Stale reflow event while PDF_FIXED is active must be ignored.
            val staleReflow = vault.resolveAnchor(workId, ChapterOrdinal(5), BlockId("B01"))
            reflowRenderer.emitLocation(staleReflow)
            advanceUntilIdle()
            assertEquals(page2, engine.activeState.value.currentCursor)

            // Switch to REFLOWABLE: loads reflowRenderer and rebinds collector.
            engine.switchPdfSurface(workId, ReadingSurfaceMode.REFLOWABLE).getOrThrow()
            assertEquals(ReadingSurfaceMode.REFLOWABLE, engine.activeState.value.mode)
            assertEquals(1, reflowRenderer.loadedRoots.size)
            assertTrue(reflowRenderer.loadedRoots.single().contains("/books/${workId.raw}/"))

            // Stale PDF event after switching to REFLOWABLE must be dropped.
            val stalePdf = ReadingAnchor.PdfPage(ChapterOrdinal(6), pageIndex = 5, normalizedBoxes = emptyList())
            pdfRenderer.emitLocation(stalePdf)
            advanceUntilIdle()
            assertEquals(ReadingSurfaceMode.REFLOWABLE, engine.activeState.value.mode)
            assertEquals(ChapterOrdinal(2), engine.activeState.value.currentCursor?.ordinal)

            // New reflow event updates cursor and persists pending progress.
            val activeReflow = vault.resolveAnchor(workId, ChapterOrdinal(4), BlockId("B01"))
            reflowRenderer.emitLocation(activeReflow)
            advanceUntilIdle()
            assertEquals(activeReflow, engine.activeState.value.currentCursor)
            assertEquals(ChapterOrdinal(4), engine.snapshotProgress(workId)?.cursor?.ordinal)
        } finally {
            engine.close()
        }
    }

    @Test
    fun `switchPdfSurface to REFLOWABLE works safely when FoliateWebAdapter is detached`() = runTest {
        val foliate = FoliateWebAdapter(context, filesRoot)
        val pdfium = PdfiumPageAdapter()
        val engine = ReaderEngineFactory.create(
            context = context,
            filesRoot = filesRoot,
            libraryVault = vault,
            reflowRendererPort = foliate,
            pdfRendererPort = pdfium,
            deviceId = DeviceId("dual-detached"),
            allowInMemory = true,
        )
        try {
            val workId = ingestBcBook(tempFolder.newFile("DR04.bcbook"), chapterCount = 4)
            providePdfAsset(workId)

            engine.open(workId, ReadingSurfaceMode.PDF_FIXED)
            val switched = engine.switchPdfSurface(workId, ReadingSurfaceMode.REFLOWABLE)
            assertTrue("Expected detached FoliateWebAdapter switch to succeed, got $switched", switched.isSuccess)
            assertEquals(ReadingSurfaceMode.REFLOWABLE, engine.activeState.value.mode)
        } finally {
            (engine as? Closeable)?.close()
            pdfium.close()
        }
    }

    @Test
    fun `concurrent open and switchPdfSurface across modes preserve invariants without deadlock`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = buildEngine(dispatcher)
        try {
            val w1 = ingestBcBook(tempFolder.newFile("DR05.bcbook"), chapterCount = 5)
            val w2 = ingestBcBook(tempFolder.newFile("DR06.bcbook"), chapterCount = 5)
            providePdfAsset(w1)
            providePdfAsset(w2)

            engine.open(w1, ReadingSurfaceMode.PDF_FIXED)

            val switchStarted = CompletableDeferred<Unit>()
            val releaseSwitch = CompletableDeferred<Unit>()
            reflowRenderer.armLoadGate(w1.raw, switchStarted, releaseSwitch)

            val switchJob = async(start = CoroutineStart.UNDISPATCHED) {
                engine.switchPdfSurface(w1, ReadingSurfaceMode.REFLOWABLE)
            }
            switchStarted.await()

            val openW2Job = async(start = CoroutineStart.UNDISPATCHED) {
                engine.open(w2, ReadingSurfaceMode.PDF_FIXED)
            }
            advanceUntilIdle()

            releaseSwitch.complete(Unit)
            listOf(switchJob, openW2Job).joinAll()

            assertEquals(w2, engine.activeState.value.workId)
            assertEquals(ReadingSurfaceMode.PDF_FIXED, engine.activeState.value.mode)

            // Emit stale event on reflowRenderer for w1/REFLOWABLE -> must be dropped.
            reflowRenderer.emitLocation(vault.resolveAnchor(w1, ChapterOrdinal(4), BlockId("B01")))
            advanceUntilIdle()
            assertEquals(w2, engine.activeState.value.workId)

            // Emit event on pdfRenderer for w2/PDF_FIXED -> must update w2 cursor.
            val w2Page = ReadingAnchor.PdfPage(ChapterOrdinal(3), pageIndex = 2, normalizedBoxes = emptyList())
            pdfRenderer.emitLocation(w2Page)
            advanceUntilIdle()
            assertEquals(w2Page, engine.activeState.value.currentCursor)
        } finally {
            engine.close()
        }
    }

    @Test
    fun `pdf remote merges, pending listAllProgress, reflow-only safety, and close cleanup work uniformly`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = buildEngine(dispatcher, progressDebounceMs = 500L)
        val wPdf = ingestBcBook(tempFolder.newFile("DR07.bcbook"), chapterCount = 4)
        providePdfAsset(wPdf)

        engine.open(wPdf, ReadingSurfaceMode.PDF_FIXED)
        // Reflow-only methods must not throw or push font scale to pdfRenderer while in PDF mode.
        engine.invalidateFontCache()
        val pdfStylesBefore = pdfRenderer.styleUpdates
        engine.applySystemFontScale(1.4f)
        assertEquals(pdfStylesBefore, pdfRenderer.styleUpdates)
        val hits = engine.searchInBook(wPdf, "测试")
        assertTrue("Expected FTS search hits for '测试' in ingested chapters", hits.isNotEmpty())
        assertTrue(hits.any { it.ordinal.value in 1..4 })
        val emptyHits = engine.searchInBook(wPdf, "不存在的关键词XYZ999")
        assertTrue("Expected empty search hits for non-existent token", emptyHits.isEmpty())

        // Remote annotations render on pdfRenderer (not reflowRenderer).
        val remotePdfNote = NoteLogEntry(
            noteId = "remote_pdf_n1",
            workId = wPdf,
            deviceId = DeviceId("desktop-1"),
            anchor = ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 0, normalizedBoxes = emptyList()),
            colorToken = "YELLOW",
            comment = "远端 PDF 批注",
            updatedAtEpochMs = 5_000L,
        )
        val activeCount = engine.mergeRemoteAnnotations(wPdf, listOf(remotePdfNote))
        assertEquals(1, activeCount)
        assertEquals(1, pdfRenderer.decorationUpdates.size)
        assertEquals(0, reflowRenderer.decorationUpdates.size)

        // Pending PDF cursor appears in listAllProgress() & observeAllProgress() before debounce flush.
        val pendingPdfPage = ReadingAnchor.PdfPage(ChapterOrdinal(3), pageIndex = 2, normalizedBoxes = emptyList())
        pdfRenderer.emitLocation(pendingPdfPage)
        advanceTimeBy(50L)
        assertEquals(pendingPdfPage, engine.listAllProgress().single { it.workId == wPdf }.cursor)
        assertEquals(pendingPdfPage, engine.observeAllProgress().first().single { it.workId == wPdf }.cursor)

        // mergeRemoteProgress with force=false ignores older remote timestamp and applies newer remote timestamp.
        val localTs = engine.snapshotProgress(wPdf)!!.updatedAtEpochMs
        val rejected = engine.mergeRemoteProgress(
            wPdf,
            DeviceProgressShard(
                workId = wPdf,
                deviceId = DeviceId("desktop-1"),
                cursor = ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 0, normalizedBoxes = emptyList()),
                updatedAtEpochMs = 1L,
            ),
            force = false,
        )
        assertFalse(rejected)
        val accepted = engine.mergeRemoteProgress(
            wPdf,
            DeviceProgressShard(
                workId = wPdf,
                deviceId = DeviceId("desktop-1"),
                cursor = ReadingAnchor.PdfPage(ChapterOrdinal(4), pageIndex = 3, normalizedBoxes = emptyList()),
                updatedAtEpochMs = localTs + 10_000L,
            ),
            force = false,
        )
        assertTrue(accepted)
        assertEquals(3, (engine.activeState.value.currentCursor as ReadingAnchor.PdfPage).pageIndex)
        assertEquals(3, (pdfRenderer.navigatedAnchors.last() as ReadingAnchor.PdfPage).pageIndex)

        // Emit another pending PDF location and verify close() flushes and resets activeState.
        val beforeClose = ReadingAnchor.PdfPage(ChapterOrdinal(2), pageIndex = 1, normalizedBoxes = emptyList())
        pdfRenderer.emitLocation(beforeClose)
        advanceTimeBy(20L)
        engine.close()

        assertEquals(ReaderSessionState(), engine.activeState.value)
        assertNotNull(db.readerDao().findProgress(wPdf.raw))
        assertTrue(db.readerDao().findProgress(wPdf.raw)!!.cursorJson.contains("\"pageIndex\":1"))
    }

    private fun buildEngine(
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        progressDebounceMs: Long = 80L,
    ): DefaultReaderEngine = DefaultReaderEngine(
        filesRoot = filesRoot,
        libraryVault = vault,
        reflowRendererPort = reflowRenderer,
        pdfRendererPort = pdfRenderer,
        db = db,
        deviceId = DeviceId("dual-test-device"),
        ioDispatcher = Dispatchers.Unconfined,
        collectorDispatcher = dispatcher,
        ownsDatabase = false,
        progressDebounceMs = progressDebounceMs,
    )

    private fun providePdfAsset(workId: WorkId) {
        File(filesRoot, "books/${workId.raw}.pdf").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46))
        }
    }

    private suspend fun ingestBcBook(dest: File, chapterCount: Int): WorkId {
        val uid = dest.nameWithoutExtension
        val entries = mutableListOf<LogicalChapterEntry>()
        val mdFiles = linkedMapOf<String, String>()
        for (ord in 1..chapterCount) {
            val n = ord.toString().padStart(2, '0')
            val fileName = "${n}_ch.md"
            val title = "第 $ord 章"
            val body = "# $title\n\n第 $ord 章测试正文内容。\n"
            mdFiles[fileName] = body
            entries += LogicalChapterEntry(
                ordinal = ChapterOrdinal(ord),
                n = n,
                title = title,
                chapterRole = if (ord == 1) ChapterRole.FRONT_BACK else ChapterRole.BODY,
                merged = false,
                sourceFiles = listOf(fileName),
                chapterContentSha256 = ChapterContentHash(sha256Hex(body.toByteArray())),
                chars = body.count { !it.isWhitespace() },
            )
        }
        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId(uid),
            title = "双模式测试 $uid",
            author = "测试作者",
            subjects = listOf("文学"),
            readType = ReadProfileId("literature"),
            subKind = "",
            bookSourceSha256 = BookSourceHash(sha256Hex(uid.toByteArray())),
            clothColor = "#3B5998",
            logicalChapters = entries,
        )
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray())
            zos.closeEntry()
            for ((name, content) in mdFiles) {
                zos.putNextEntry(ZipEntry("md/$name"))
                zos.write(content.toByteArray())
                zos.closeEntry()
            }
        }
        return vault.ingestStudyPack(dest.absolutePath).getOrThrow().workId
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class RecordingRenderer(val tag: String) : BookRendererPort {
        private val _locationEvents = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 32)
        override val locationEvents: Flow<ReadingAnchor> = _locationEvents.asSharedFlow()

        val loadedRoots = mutableListOf<String>()
        val navigatedAnchors = mutableListOf<ReadingAnchor>()
        val decorationUpdates = mutableListOf<List<NoteLogEntry>>()
        var styleUpdates = 0

        private var gatedSubstring: String? = null
        private var gateEntered: CompletableDeferred<Unit>? = null
        private var gateRelease: CompletableDeferred<Unit>? = null

        fun armLoadGate(
            matchSubstring: String,
            onEntered: CompletableDeferred<Unit>,
            gate: CompletableDeferred<Unit>,
        ) {
            gatedSubstring = matchSubstring
            gateEntered = onEntered
            gateRelease = gate
        }

        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) {
            val match = gatedSubstring
            if (match != null && compiledAssetRoot.contains(match)) {
                val entered = gateEntered
                val release = gateRelease
                gatedSubstring = null
                gateEntered = null
                gateRelease = null
                entered?.complete(Unit)
                release?.await()
            }
            loadedRoots += compiledAssetRoot
        }

        override suspend fun navigate(anchor: ReadingAnchor) {
            navigatedAnchors += anchor
        }

        override suspend fun updateStyles(cssPayload: String) {
            styleUpdates++
        }

        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) {
            decorationUpdates += annotations
        }

        fun emitLocation(anchor: ReadingAnchor) {
            check(_locationEvents.tryEmit(anchor))
        }
    }
}
