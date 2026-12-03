package app.banread.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.library.LibraryVaultFactory
import app.banread.model.BcBookManifest
import app.banread.model.BlockId
import app.banread.model.WorkOutline
import app.banread.model.BookRendererPort
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.DeviceId
import app.banread.model.LibraryVault
import app.banread.model.LogicalChapterEntry
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReaderEngine
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class DefaultReaderEngineConcurrencyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private lateinit var backingVault: LibraryVault
    private lateinit var vault: DeterministicOutlineVault
    private lateinit var fontManager: FontManager
    private lateinit var renderer: ControllableRendererPort
    private lateinit var engine: ReaderEngine
    private val json = Json { encodeDefaults = true; prettyPrint = false }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("banread_files")
        backingVault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        vault = DeterministicOutlineVault(backingVault)
        fontManager = ReaderEngineFactory.createFontManager(
            context = context,
            filesRoot = filesRoot,
            allowInMemory = true,
        )
        renderer = ControllableRendererPort()
        engine = ReaderEngineFactory.create(
            context = context,
            filesRoot = filesRoot,
            libraryVault = vault,
            rendererPort = renderer,
            deviceId = DeviceId("concurrency-test-01"),
            allowInMemory = true,
            fontManager = fontManager,
        )
    }

    @After
    fun tearDown() {
        (engine as? Closeable)?.close()
        fontManager.close()
        (backingVault as? Closeable)?.close()
    }

    @Test
    fun `concurrent open calls serialize load and collector so activeState matches renderer and collector`() = runTest {
        val w1 = ingestAndCache(buildBcBook(tempFolder.newFile("W101.bcbook"), chapterCount = 6))
        val w2 = ingestAndCache(buildBcBook(tempFolder.newFile("W102.bcbook"), chapterCount = 6))

        val firstLoadStarted = CompletableDeferred<Unit>()
        val releaseFirstLoad = CompletableDeferred<Unit>()
        renderer.armLoadGate(matchSubstring = w1.raw, onEntered = firstLoadStarted, gate = releaseFirstLoad)

        val openW1 = async(start = CoroutineStart.UNDISPATCHED) {
            engine.open(w1, ReadingSurfaceMode.REFLOWABLE)
        }
        firstLoadStarted.await()

        val openW2 = async(start = CoroutineStart.UNDISPATCHED) {
            engine.open(w2, ReadingSurfaceMode.REFLOWABLE)
        }
        // Let openW2 progress as far as it can (on buggy code it completes load(w2) while openW1 is paused).
        advanceUntilIdle()

        // Release W1's load after W2 has attempted to enter open().
        releaseFirstLoad.complete(Unit)
        listOf(openW1, openW2).joinAll()

        val settledWorkId = engine.activeState.value.workId
        assertEquals(
            "ActiveSessionMatchesRenderer violated: active=$settledWorkId, loaded=${renderer.loadedRoots}",
            settledWorkId,
            renderer.lastLoadedWorkId(),
        )

        // ActiveSessionMatchesCollector: emitted location updates the settled active book only.
        val otherWorkId = if (settledWorkId == w1) w2 else w1
        val emittedAnchor = vault.resolveAnchor(settledWorkId!!, ChapterOrdinal(5), BlockId("B01"))
        renderer.emitLocation(emittedAnchor)

        assertEquals(ChapterOrdinal(5), engine.activeState.value.currentCursor?.ordinal)
        assertEquals(ChapterOrdinal(5), engine.snapshotProgress(settledWorkId)?.cursor?.ordinal)
        assertEquals(ChapterOrdinal(2), engine.snapshotProgress(otherWorkId)?.cursor?.ordinal)
    }

    @Test
    fun `concurrent switchPdfSurface and open preserves SwitchGuardHoldsUntilLoad`() = runTest {
        val w1 = ingestAndCache(buildBcBook(tempFolder.newFile("W201.bcbook"), chapterCount = 6))
        val w2 = ingestAndCache(buildBcBook(tempFolder.newFile("W202.bcbook"), chapterCount = 6))
        // Provide a PDF asset so switchPdfSurface(w1, PDF_FIXED) is supported.
        File(filesRoot, "books/${w1.raw}.pdf").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46))
        }

        engine.open(w1, ReadingSurfaceMode.REFLOWABLE)

        val switchLoadStarted = CompletableDeferred<Unit>()
        val releaseSwitchLoad = CompletableDeferred<Unit>()
        renderer.armLoadGate(matchSubstring = "${w1.raw}.pdf", onEntered = switchLoadStarted, gate = releaseSwitchLoad)

        val switchJob = async(start = CoroutineStart.UNDISPATCHED) {
            engine.switchPdfSurface(w1, ReadingSurfaceMode.PDF_FIXED)
        }
        switchLoadStarted.await()

        val openW2 = async(start = CoroutineStart.UNDISPATCHED) {
            engine.open(w2, ReadingSurfaceMode.REFLOWABLE)
        }
        advanceUntilIdle()

        releaseSwitchLoad.complete(Unit)
        switchJob.await().getOrThrow()
        openW2.await()

        assertEquals(
            "SwitchGuardHoldsUntilLoad violated: active=${engine.activeState.value.workId}, loaded=${renderer.loadedRoots}",
            w2,
            engine.activeState.value.workId,
        )
        assertEquals(w2, renderer.lastLoadedWorkId())

        // Also verify reverse direction: if open(w2) takes over while switchPdfSurface(w1) waits,
        // switchPdfSurface(w1) must not load w1's asset over w2.
        val openW2GateStart = CompletableDeferred<Unit>()
        val releaseOpenW2 = CompletableDeferred<Unit>()
        renderer.armLoadGate(matchSubstring = w2.raw, onEntered = openW2GateStart, gate = releaseOpenW2)

        engine.open(w1, ReadingSurfaceMode.PDF_FIXED)
        val openW2Second = async(start = CoroutineStart.UNDISPATCHED) {
            engine.open(w2, ReadingSurfaceMode.REFLOWABLE)
        }
        openW2GateStart.await()

        val switchBackW1 = async(start = CoroutineStart.UNDISPATCHED) {
            engine.switchPdfSurface(w1, ReadingSurfaceMode.REFLOWABLE)
        }
        advanceUntilIdle()
        releaseOpenW2.complete(Unit)
        openW2Second.await()
        switchBackW1.await().getOrThrow()

        assertEquals(w2, engine.activeState.value.workId)
        assertEquals(w2, renderer.lastLoadedWorkId())
    }

    @Test
    fun `goTo after concurrent open targets the displayed work and serializes with in-flight open`() = runTest {
        val w1 = ingestAndCache(buildBcBook(tempFolder.newFile("W301.bcbook"), chapterCount = 8))
        val w2 = ingestAndCache(buildBcBook(tempFolder.newFile("W302.bcbook"), chapterCount = 8))

        val firstLoadStarted = CompletableDeferred<Unit>()
        val releaseFirstLoad = CompletableDeferred<Unit>()
        renderer.armLoadGate(matchSubstring = w1.raw, onEntered = firstLoadStarted, gate = releaseFirstLoad)

        val openW1 = async(start = CoroutineStart.UNDISPATCHED) {
            engine.open(w1, ReadingSurfaceMode.REFLOWABLE)
        }
        firstLoadStarted.await()

        val openW2 = async(start = CoroutineStart.UNDISPATCHED) {
            engine.open(w2, ReadingSurfaceMode.REFLOWABLE)
        }
        advanceUntilIdle()

        releaseFirstLoad.complete(Unit)
        listOf(openW1, openW2).joinAll()

        val displayedWork = renderer.lastLoadedWorkId()!!
        val nonDisplayedWork = if (displayedWork == w1) w2 else w1
        val targetAnchor = vault.resolveAnchor(displayedWork, ChapterOrdinal(6), BlockId("B01"))
        engine.goTo(targetAnchor)

        assertEquals(
            "GoToWriteTargetsDisplayedWork violated: active=${engine.activeState.value.workId}, displayed=$displayedWork",
            displayedWork,
            engine.activeState.value.workId,
        )
        assertEquals(ChapterOrdinal(6), engine.snapshotProgress(displayedWork)?.cursor?.ordinal)
        assertEquals(ChapterOrdinal(2), engine.snapshotProgress(nonDisplayedWork)?.cursor?.ordinal)

        // Also verify goTo invoked while an open() is mid-load runs strictly after load finishes.
        val loadW1AgainStarted = CompletableDeferred<Unit>()
        val releaseW1Again = CompletableDeferred<Unit>()
        renderer.armLoadGate(matchSubstring = w1.raw, onEntered = loadW1AgainStarted, gate = releaseW1Again)
        renderer.events.clear()

        val reopenW1 = async(start = CoroutineStart.UNDISPATCHED) {
            engine.open(w1, ReadingSurfaceMode.REFLOWABLE)
        }
        loadW1AgainStarted.await()

        val w1JumpAnchor = vault.resolveAnchor(w1, ChapterOrdinal(7), BlockId("B01"))
        val goToJob = launch(start = CoroutineStart.UNDISPATCHED) {
            engine.goTo(w1JumpAnchor)
        }

        // navigate must not have executed while load(w1) is still in flight
        assertFalse(renderer.events.any { it.startsWith("navigate:") })
        releaseW1Again.complete(Unit)
        reopenW1.await()
        goToJob.join()

        val loadIdx = renderer.events.indexOfLast { it.startsWith("load:") && it.contains(w1.raw) }
        val navIdx = renderer.events.indexOfLast { it.startsWith("navigate:") }
        assertTrue("Expected navigate after load, events=${renderer.events}", loadIdx >= 0 && navIdx > loadIdx)
        assertEquals(w1, engine.activeState.value.workId)
        assertEquals(ChapterOrdinal(7), engine.snapshotProgress(w1)?.cursor?.ordinal)
    }

    @Test
    fun `cancellation and failure during load release mutex without tearing active state or collector`() = runTest {
        val w1 = ingestAndCache(buildBcBook(tempFolder.newFile("W401.bcbook"), chapterCount = 6))
        val w2 = ingestAndCache(buildBcBook(tempFolder.newFile("W402.bcbook"), chapterCount = 6))

        engine.open(w1, ReadingSurfaceMode.REFLOWABLE)

        // 1. CancellationException inside rendererPort.load must propagate and leave w1 intact.
        val cancelGateStart = CompletableDeferred<Unit>()
        val cancelGateHold = CompletableDeferred<Unit>()
        renderer.armLoadGate(matchSubstring = w2.raw, onEntered = cancelGateStart, gate = cancelGateHold)

        val cancelledOpen = launch(start = CoroutineStart.UNDISPATCHED) {
            engine.open(w2, ReadingSurfaceMode.REFLOWABLE)
        }
        cancelGateStart.await()
        cancelledOpen.cancel(CancellationException("user navigated away"))
        cancelledOpen.join()
        assertTrue(cancelledOpen.isCancelled)

        assertEquals(w1, engine.activeState.value.workId)
        assertEquals(w1, renderer.lastLoadedWorkId())

        // W1 collector still works and mutex is unlocked.
        val ch4Anchor = vault.resolveAnchor(w1, ChapterOrdinal(4), BlockId("B01"))
        renderer.emitLocation(ch4Anchor)
        assertEquals(ChapterOrdinal(4), engine.activeState.value.currentCursor?.ordinal)

        // 2. Non-cancellation exception inside rendererPort.load must propagate and release mutex.
        renderer.nextLoadFailure = IllegalStateException("renderer boom")
        val failed = runCatching { engine.open(w2, ReadingSurfaceMode.REFLOWABLE) }
        assertTrue(failed.isFailure)
        assertEquals(w1, engine.activeState.value.workId)

        // Subsequent open(w2) succeeds cleanly without deadlock.
        val handle = engine.open(w2, ReadingSurfaceMode.REFLOWABLE)
        assertEquals(w2, handle.workId)
        assertEquals(w2, engine.activeState.value.workId)
    }

    @Test
    fun `saveAnnotation skips decorations for a non-active work and renders for the active one`() = runTest {
        val w1 = ingestAndCache(buildBcBook(tempFolder.newFile("W301.bcbook"), chapterCount = 4))
        val w2 = ingestAndCache(buildBcBook(tempFolder.newFile("W302.bcbook"), chapterCount = 4))
        engine.open(w1, ReadingSurfaceMode.REFLOWABLE)
        renderer.events.clear()

        val inactiveAnchor = vault.resolveAnchor(w2, ChapterOrdinal(1), BlockId("B01"))
        engine.saveAnnotation(w2, inactiveAnchor, "amber", "非活跃作品批注")

        assertEquals(w1, engine.activeState.value.workId)
        assertTrue(
            "non-active work must not reach rendererPort.renderDecorations",
            renderer.events.none { it.startsWith("decorations") },
        )
        assertEquals(1, engine.listNoteLogEntries(w2).size)

        val activeAnchor = vault.resolveAnchor(w1, ChapterOrdinal(2), BlockId("B01"))
        engine.saveAnnotation(w1, activeAnchor, "amber", "活跃作品批注")

        assertEquals(1, renderer.events.count { it.startsWith("decorations") })
        assertEquals(1, engine.listNoteLogEntries(w1).size)
    }

    @Test
    fun `concurrent saveAnnotation calls all persist without deadlock`() = runTest {
        val workId = ingestAndCache(buildBcBook(tempFolder.newFile("W303.bcbook"), chapterCount = 4))
        engine.open(workId, ReadingSurfaceMode.REFLOWABLE)

        val jobs = (0 until 16).map { index ->
            async {
                val anchor = vault.resolveAnchor(workId, ChapterOrdinal((index % 4) + 1), BlockId("B01"))
                engine.saveAnnotation(workId, anchor, "amber", "并发批注-$index")
            }
        }
        jobs.joinAll()

        assertEquals(16, engine.listNoteLogEntries(workId).size)
    }

    @Test
    fun `migrateWorkState moves progress and syncs the active session state`() = runTest {
        val fromWork = ingestAndCache(buildBcBook(tempFolder.newFile("W304.bcbook"), chapterCount = 6))
        val toWork = ingestAndCache(buildBcBook(tempFolder.newFile("W305.bcbook"), chapterCount = 6))
        engine.open(fromWork, ReadingSurfaceMode.REFLOWABLE)
        val cursor = vault.resolveAnchor(fromWork, ChapterOrdinal(4), BlockId("B01"))
        engine.goTo(cursor)

        engine.migrateWorkState(fromWork, toWork)

        assertEquals(toWork, engine.activeState.value.workId)
        assertEquals(ChapterOrdinal(4), engine.activeState.value.currentCursor?.ordinal)
        assertTrue(engine.snapshotProgress(fromWork)?.cursor == null)
        assertEquals(ChapterOrdinal(4), engine.snapshotProgress(toWork)?.cursor?.ordinal)
    }

    private suspend fun ingestAndCache(file: File): WorkId {
        val workId = vault.ingestStudyPack(file.absolutePath).getOrThrow().workId
        vault.warmOutline(workId)
        return workId
    }

    private class DeterministicOutlineVault(
        private val delegate: LibraryVault,
    ) : LibraryVault by delegate {
        private val outlines = mutableMapOf<WorkId, WorkOutline>()
        private val anchors = mutableMapOf<Pair<WorkId, ChapterOrdinal>, ReadingAnchor>()

        suspend fun warmOutline(workId: WorkId) {
            val outline = delegate.getWorkOutline(workId)
            outlines[workId] = outline
            for (chapter in outline.bodyChapters + outline.frontBackChapters + outline.notesChapters) {
                runCatching { delegate.resolveAnchor(workId, chapter.ordinal, BlockId("B01")) }
                    .getOrNull()
                    ?.let { anchors[workId to chapter.ordinal] = it }
            }
        }

        override suspend fun getWorkOutline(workId: WorkId): WorkOutline =
            outlines[workId] ?: delegate.getWorkOutline(workId)

        override suspend fun resolveAnchor(
            workId: WorkId,
            ordinal: ChapterOrdinal,
            blockId: BlockId,
        ): ReadingAnchor =
            if (blockId == BlockId("B01")) {
                anchors[workId to ordinal] ?: delegate.resolveAnchor(workId, ordinal, blockId)
            } else {
                delegate.resolveAnchor(workId, ordinal, blockId)
            }
    }

    private class ControllableRendererPort : BookRendererPort {
        private val _locationEvents = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 32)
        override val locationEvents: Flow<ReadingAnchor> = _locationEvents.asSharedFlow()

        val loadedRoots = mutableListOf<String>()
        val events = mutableListOf<String>()
        var nextLoadFailure: Throwable? = null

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
            nextLoadFailure?.let {
                nextLoadFailure = null
                throw it
            }
            loadedRoots += compiledAssetRoot
            events += "load:$compiledAssetRoot"
        }

        override suspend fun navigate(anchor: ReadingAnchor) {
            events += "navigate:${anchor.ordinal.value}"
        }

        override suspend fun updateStyles(cssPayload: String) {
            events += "styles"
        }

        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) {
            events += "decorations:${annotations.size}"
        }

        fun emitLocation(anchor: ReadingAnchor) {
            check(_locationEvents.tryEmit(anchor))
        }

        fun lastLoadedWorkId(): WorkId? {
            val root = loadedRoots.lastOrNull() ?: return null
            return if (root.endsWith(".pdf")) {
                WorkId(File(root).nameWithoutExtension)
            } else {
                WorkId(root.trimEnd('/').substringAfterLast('/'))
            }
        }
    }

    private fun buildBcBook(dest: File, chapterCount: Int): File {
        val uid = dest.nameWithoutExtension
        val entries = mutableListOf<LogicalChapterEntry>()
        val mdFiles = linkedMapOf<String, String>()

        for (ord in 1..chapterCount) {
            val n = ord.toString().padStart(2, '0')
            val fileName = "${n}_ch.md"
            val role = if (ord == 1) ChapterRole.FRONT_BACK else ChapterRole.BODY
            val title = if (ord == 1) "导言" else "第 $ord 章"
            val body = "# $title\n\n第 $ord 章第一段测试正文内容。\n"
            mdFiles[fileName] = body
            entries += LogicalChapterEntry(
                ordinal = ChapterOrdinal(ord),
                n = n,
                title = title,
                chapterRole = role,
                merged = false,
                sourceFiles = listOf(fileName),
                chapterContentSha256 = ChapterContentHash(sha256Hex(body.toByteArray())),
                chars = body.count { !it.isWhitespace() },
            )
        }

        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId(uid),
            title = "并发测试书 $uid",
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
        return dest
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
