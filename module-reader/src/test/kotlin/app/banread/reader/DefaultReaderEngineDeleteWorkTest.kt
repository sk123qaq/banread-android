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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DefaultReaderEngineDeleteWorkTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private lateinit var vault: LibraryVault
    private lateinit var db: ReaderDatabase
    private lateinit var renderer: StubRendererPort
    private lateinit var engine: DefaultReaderEngine
    private val json = Json { encodeDefaults = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("reader_del_files")
        vault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        db = ReaderDatabase.getOrBuild(context, allowInMemory = true)
        renderer = StubRendererPort()
        engine = DefaultReaderEngine(
            filesRoot = filesRoot,
            libraryVault = vault,
            rendererPort = renderer,
            db = db,
            deviceId = DeviceId("test-dev"),
            ioDispatcher = Dispatchers.Unconfined,
            collectorDispatcher = Dispatchers.Unconfined,
            ownsDatabase = true,
            progressDebounceMs = 80L,
        )
    }

    @After
    fun tearDown() {
        engine.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `deleteWorkState removes progress, annotations, active state, and cancels pending debounced writes`() = runTest {
        val w1 = WorkId("B7001")
        val w2 = WorkId("B7002")
        vault.ingestStudyPack(writeBcBook(tempFolder.newFile("B7001.bcbook"), w1.raw).absolutePath).getOrThrow()
        vault.ingestStudyPack(writeBcBook(tempFolder.newFile("B7002.bcbook"), w2.raw).absolutePath).getOrThrow()

        engine.open(w2, ReadingSurfaceMode.REFLOWABLE)
        val anchor2 = vault.resolveAnchor(w2, ChapterOrdinal(1), BlockId("B01"))
        engine.goTo(anchor2)
        engine.saveAnnotation(w2, anchor2, "GREEN", "保留第二本书批注")
        engine.flushPendingProgress()

        engine.open(w1, ReadingSurfaceMode.REFLOWABLE)
        val anchor1 = vault.resolveAnchor(w1, ChapterOrdinal(1), BlockId("B01"))
        engine.saveAnnotation(w1, anchor1, "YELLOW", "第一本书待删批注")
        renderer.emitLocation(anchor1)

        engine.deleteWorkState(w1)

        assertNull("Active reader session for deleted book must reset", engine.activeState.value.workId)
        assertNull("Deleted book progress must be removed", engine.snapshotProgress(w1))
        assertTrue("Deleted book annotations must be removed", engine.listNoteLogEntries(w1, includeDeleted = true).isEmpty())

        delay(150L)
        assertNull("Cancelled debounce write must not resurrect deleted progress", engine.snapshotProgress(w1))

        assertNotNull("Other book progress must stay intact", engine.snapshotProgress(w2))
        assertEquals(listOf("保留第二本书批注"), engine.listNoteLogEntries(w2, includeDeleted = false).map { it.comment })
    }

    private fun writeBcBook(dest: File, uid: String): File {
        val md = "# 第一章\n\n测试正文段落。\n"
        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId(uid),
            title = "书 $uid",
            author = "作者",
            subjects = listOf("历史"),
            readType = ReadProfileId("history"),
            bookSourceSha256 = BookSourceHash(sha256Hex(uid.toByteArray())),
            clothColor = "#1D334A",
            logicalChapters = listOf(
                LogicalChapterEntry(
                    ordinal = ChapterOrdinal(1),
                    n = "01",
                    title = "第一章",
                    chapterRole = ChapterRole.BODY,
                    sourceFiles = listOf("01.md"),
                    chapterContentSha256 = ChapterContentHash(sha256Hex(md.toByteArray())),
                    chars = md.length,
                ),
            ),
        )
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("md/01.md"))
            zos.write(md.toByteArray())
            zos.closeEntry()
        }
        return dest
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class StubRendererPort : BookRendererPort {
        private val events = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 16)
        override val locationEvents: Flow<ReadingAnchor> = events.asSharedFlow()

        suspend fun emitLocation(anchor: ReadingAnchor) {
            events.emit(anchor)
        }

        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) = Unit
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
    }
}
