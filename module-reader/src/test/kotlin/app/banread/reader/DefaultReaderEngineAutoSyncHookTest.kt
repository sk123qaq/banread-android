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
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.internal.DefaultReaderEngine
import app.banread.reader.internal.ReaderDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
class DefaultReaderEngineAutoSyncHookTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private lateinit var vault: LibraryVault
    private lateinit var db: ReaderDatabase
    private lateinit var reflowRenderer: StubRenderer
    private lateinit var pdfRenderer: StubRenderer
    private val json = Json { encodeDefaults = true; prettyPrint = false }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("autosync_hook_files")
        vault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        db = ReaderDatabase.getOrBuild(context, allowInMemory = true)
        reflowRenderer = StubRenderer()
        pdfRenderer = StubRenderer()
    }

    @After
    fun tearDown() {
        db.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `post-write hook fires on progress flush, close flush, and annotation crud without deadlocking mutex`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val persistedEvents = mutableListOf<Pair<WorkId, ChapterOrdinal?>>()
        lateinit var engine: DefaultReaderEngine
        engine = DefaultReaderEngine(
            filesRoot = filesRoot,
            libraryVault = vault,
            reflowRendererPort = reflowRenderer,
            pdfRendererPort = pdfRenderer,
            db = db,
            deviceId = DeviceId("hook-dev"),
            ioDispatcher = Dispatchers.Unconfined,
            collectorDispatcher = dispatcher,
            ownsDatabase = false,
            progressDebounceMs = 200L,
            onLocalWorkStatePersisted = { workId ->
                val snap = runBlocking { engine.snapshotProgress(workId) }
                persistedEvents += workId to snap?.cursor?.ordinal
            },
        )

        val w1 = ingestBcBook(tempFolder.newFile("AS01.bcbook"), chapterCount = 6)
        val w2 = ingestBcBook(tempFolder.newFile("AS02.bcbook"), chapterCount = 6)
        providePdfAsset(w1)

        engine.open(w1, ReadingSurfaceMode.REFLOWABLE)
        assertTrue("Initial open must not trigger post-write hook", persistedEvents.isEmpty())

        // 1. Debounced progress flush triggers hook after timer elapses.
        val ch3 = vault.resolveAnchor(w1, ChapterOrdinal(3), BlockId("B01"))
        reflowRenderer.emitLocation(ch3)
        advanceTimeBy(50L)
        assertTrue("Must remain silent before debounce window completes", persistedEvents.isEmpty())
        advanceTimeBy(200L)
        advanceUntilIdle()
        assertEquals(listOf(w1 to ChapterOrdinal(3)), persistedEvents)

        // 2. Explicit flushPendingProgress triggers hook for pending write.
        persistedEvents.clear()
        val ch4 = vault.resolveAnchor(w1, ChapterOrdinal(4), BlockId("B01"))
        reflowRenderer.emitLocation(ch4)
        advanceTimeBy(20L)
        engine.flushPendingProgress()
        assertEquals(listOf(w1 to ChapterOrdinal(4)), persistedEvents)

        // 3. saveAnnotation, updateAnnotation, and deleteAnnotation trigger hook outside mutex.
        persistedEvents.clear()
        engine.saveAnnotation(w1, ch4, "YELLOW", "本地笔记")
        assertEquals(1, persistedEvents.size)
        assertEquals(w1, persistedEvents.single().first)

        val noteId = engine.listNoteLogEntries(w1).single().noteId
        persistedEvents.clear()
        assertTrue(engine.updateAnnotation(w1, noteId, "GREEN", "修改笔记"))
        assertFalse(engine.updateAnnotation(w1, "missing-id", "GREEN", "无效"))
        assertEquals(1, persistedEvents.size)
        assertEquals(w1, persistedEvents.single().first)

        persistedEvents.clear()
        engine.deleteAnnotation(w1, noteId)
        engine.deleteAnnotation(w1, noteId)
        assertEquals(1, persistedEvents.size)
        assertEquals(w1, persistedEvents.single().first)

        // 4. Switching to w2 while w1 has pending progress flushes w1 and notifies outside mutex.
        persistedEvents.clear()
        val ch5 = vault.resolveAnchor(w1, ChapterOrdinal(5), BlockId("B01"))
        reflowRenderer.emitLocation(ch5)
        advanceTimeBy(20L)
        engine.open(w2, ReadingSurfaceMode.REFLOWABLE)
        assertEquals(listOf(w1 to ChapterOrdinal(5)), persistedEvents)

        // 5. close() flushes pending progress on w2 and invokes hook.
        persistedEvents.clear()
        val w2Ch2 = vault.resolveAnchor(w2, ChapterOrdinal(2), BlockId("B01"))
        reflowRenderer.emitLocation(w2Ch2)
        advanceTimeBy(20L)
        engine.close()
        assertEquals(1, persistedEvents.size)
        assertEquals(w2, persistedEvents.single().first)
    }

    @Test
    fun `anti-echo guards suppress hook on remote merges, migration, deletion, open, and switchPdfSurface`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val persistedWorks = mutableListOf<WorkId>()
        val engine = DefaultReaderEngine(
            filesRoot = filesRoot,
            libraryVault = vault,
            reflowRendererPort = reflowRenderer,
            pdfRendererPort = pdfRenderer,
            db = db,
            deviceId = DeviceId("anti-echo-dev"),
            ioDispatcher = Dispatchers.Unconfined,
            collectorDispatcher = dispatcher,
            ownsDatabase = false,
            progressDebounceMs = 150L,
            onLocalWorkStatePersisted = { persistedWorks += it },
        )
        try {
            val w1 = ingestBcBook(tempFolder.newFile("AE01.bcbook"), chapterCount = 5)
            val w2 = ingestBcBook(tempFolder.newFile("AE02.bcbook"), chapterCount = 5)
            providePdfAsset(w1)

            engine.open(w1, ReadingSurfaceMode.PDF_FIXED)
            engine.switchPdfSurface(w1, ReadingSurfaceMode.REFLOWABLE).getOrThrow()

            val remoteAnchor = vault.resolveAnchor(w1, ChapterOrdinal(4), BlockId("B01"))
            assertTrue(
                engine.mergeRemoteProgress(
                    w1,
                    DeviceProgressShard(
                        workId = w1,
                        deviceId = DeviceId("desktop-1"),
                        cursor = remoteAnchor,
                        updatedAtEpochMs = System.currentTimeMillis() + 5_000L,
                    ),
                ),
            )
            engine.mergeRemoteAnnotations(
                w1,
                listOf(
                    NoteLogEntry(
                        noteId = "remote_n1",
                        workId = w1,
                        deviceId = DeviceId("desktop-1"),
                        anchor = remoteAnchor,
                        colorToken = "BLUE",
                        comment = "远端批注",
                        updatedAtEpochMs = System.currentTimeMillis() + 5_000L,
                    ),
                ),
            )
            engine.migrateWorkState(w1, w2)
            engine.deleteWorkState(w2)

            advanceUntilIdle()
            assertTrue("Anti-echo paths must never invoke onLocalWorkStatePersisted, got $persistedWorks", persistedWorks.isEmpty())
        } finally {
            engine.close()
        }
    }

    @Test
    fun `callback exception does not corrupt local annotation persistence`() = runTest {
        val engine = ReaderEngineFactory.create(
            context = context,
            filesRoot = filesRoot,
            libraryVault = vault,
            reflowRendererPort = reflowRenderer,
            pdfRendererPort = pdfRenderer,
            deviceId = DeviceId("isolated-dev"),
            allowInMemory = true,
            onLocalWorkStatePersisted = { throw IllegalStateException("scheduler unavailable") },
        )
        try {
            val w1 = ingestBcBook(tempFolder.newFile("AE03.bcbook"), chapterCount = 4)
            engine.open(w1, ReadingSurfaceMode.REFLOWABLE)
            val anchor = vault.resolveAnchor(w1, ChapterOrdinal(2), BlockId("B01"))
            engine.saveAnnotation(w1, anchor, "YELLOW", "异常隔离笔记")

            val notes = engine.listNoteLogEntries(w1)
            assertEquals(1, notes.size)
            assertEquals("异常隔离笔记", notes.single().comment)
        } finally {
            (engine as? Closeable)?.close()
        }
    }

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
            val body = "# $title\n\n第 $ord 章正文。\n"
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
            title = "自动同步钩子测试 $uid",
            author = "作者",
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

    private class StubRenderer : BookRendererPort {
        private val _locationEvents = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 16)
        override val locationEvents: Flow<ReadingAnchor> = _locationEvents.asSharedFlow()

        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) = Unit
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit

        fun emitLocation(anchor: ReadingAnchor) {
            check(_locationEvents.tryEmit(anchor))
        }
    }
}
