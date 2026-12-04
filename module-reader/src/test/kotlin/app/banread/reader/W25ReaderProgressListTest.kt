package app.banread.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.library.LibraryVaultFactory
import app.banread.model.BookRendererPort
import app.banread.model.ChapterOrdinal
import app.banread.model.DeviceId
import app.banread.model.LibraryVault
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingAnchor
import app.banread.model.TextQuote
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.internal.DefaultReaderEngine
import app.banread.reader.internal.ReaderDatabase
import app.banread.reader.internal.ReadingProgressEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W25ReaderProgressListTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var vault: LibraryVault
    private lateinit var db: ReaderDatabase
    private lateinit var engine: DefaultReaderEngine
    private val json = Json { encodeDefaults = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val filesRoot = tempFolder.newFolder("w25_reader_files")
        val registry = ProfileRegistry.loadFromClasspath()
        vault = LibraryVaultFactory.create(context, filesRoot, registry, allowInMemory = true)
        db = ReaderDatabase.getOrBuild(context, allowInMemory = true)
        engine = DefaultReaderEngine(
            filesRoot = filesRoot,
            libraryVault = vault,
            rendererPort = StubRenderer(),
            db = db,
            deviceId = DeviceId("w25-device"),
            ioDispatcher = Dispatchers.Unconfined,
            collectorDispatcher = Dispatchers.Unconfined,
            ownsDatabase = true,
        )
    }

    @After
    fun tearDown() {
        engine.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `listAllProgress returns every saved shard and skips corrupt rows`() = runTest {
        val dao = db.readerDao()
        val first = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(2),
            href = "OEBPS/ch_02.xhtml",
            progression = 0.25f,
            totalProgression = 0.4f,
            cfi = "epubcfi(/6/4)",
            textQuote = TextQuote("", "读到此处", ""),
        )
        val second = ReadingAnchor.PdfPage(
            ordinal = ChapterOrdinal(1),
            pageIndex = 7,
            normalizedBoxes = emptyList(),
        )
        dao.upsertProgress(
            ReadingProgressEntity(
                workId = "local_a",
                surfaceMode = "reflowable",
                cursorJson = json.encodeToString(ReadingAnchor.serializer(), first),
                updatedAtMs = 1_000L,
            ),
        )
        dao.upsertProgress(
            ReadingProgressEntity(
                workId = "local_b",
                surfaceMode = "pdf_fixed",
                cursorJson = json.encodeToString(ReadingAnchor.serializer(), second),
                updatedAtMs = 2_000L,
            ),
        )
        dao.upsertProgress(
            ReadingProgressEntity(
                workId = "local_corrupt",
                surfaceMode = "reflowable",
                cursorJson = "{not-json",
                updatedAtMs = 3_000L,
            ),
        )
        dao.upsertProgress(
            ReadingProgressEntity(
                workId = "local_a",
                surfaceMode = "reflowable",
                cursorJson = json.encodeToString(ReadingAnchor.serializer(), first),
                updatedAtMs = 4_000L,
            ),
        )

        val listed = engine.listAllProgress()

        assertEquals(2, listed.size)
        assertTrue(listed.any { it.workId.raw == "local_a" && it.cursor.ordinal == ChapterOrdinal(2) })
        assertTrue(listed.any { it.workId.raw == "local_b" && it.cursor is ReadingAnchor.PdfPage })
        assertTrue(listed.none { it.workId.raw == "local_corrupt" })
    }

    @Test
    fun `observeAllProgress emits saved progress without touching the reader session`() = runTest {
        val dao = db.readerDao()
        val anchor = ReadingAnchor.BlockOffset(
            ordinal = ChapterOrdinal(3),
            blockId = app.banread.model.BlockId("B02"),
            charStart = 0,
            charEnd = 4,
            snippet = "正文片段",
        )
        dao.upsertProgress(
            ReadingProgressEntity(
                workId = "local_flow",
                surfaceMode = "reflowable",
                cursorJson = json.encodeToString(ReadingAnchor.serializer(), anchor),
                updatedAtMs = 5_000L,
            ),
        )

        val shards = engine.observeAllProgress().first()

        assertEquals(1, shards.size)
        assertEquals("local_flow", shards.first().workId.raw)
        assertEquals(anchor, shards.first().cursor)
        assertEquals(5_000L, shards.first().updatedAtEpochMs)
        assertEquals(null, engine.activeState.value.workId)
    }

    @Test
    fun `pending progress newer than the stored row wins in listAllProgress`() = runTest {
        val dao = db.readerDao()
        val stored = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(1),
            href = "OEBPS/ch_01.xhtml",
            progression = 0.1f,
            totalProgression = 0.1f,
            cfi = "epubcfi(/6/2!/4/2)",
            textQuote = TextQuote("", "开篇", ""),
        )
        dao.upsertProgress(
            ReadingProgressEntity(
                workId = "local_pending",
                surfaceMode = "reflowable",
                cursorJson = json.encodeToString(ReadingAnchor.serializer(), stored),
                updatedAtMs = 1_000L,
            ),
        )

        val pendingAnchor = ReadingAnchor.BlockOffset(
            ordinal = ChapterOrdinal(4),
            blockId = app.banread.model.BlockId("B03"),
            charStart = 2,
            charEnd = 10,
            snippet = "新的进度",
        )
        val persist = DefaultReaderEngine::class.java.declaredMethods.single {
            it.name.startsWith("scheduleDebouncedProgressPersist")
        }
        persist.isAccessible = true
        persist.invoke(
            engine,
            "local_pending",
            app.banread.model.ReadingSurfaceMode.REFLOWABLE,
            pendingAnchor,
        )

        val shard = engine.listAllProgress().single { it.workId.raw == "local_pending" }

        assertEquals(pendingAnchor, shard.cursor)
        assertTrue(shard.updatedAtEpochMs >= 1_000L)
    }

    @Test
    fun `observeAllProgress merges multiple books with pendingProgressByWork and sorts newest first`() = runTest {
        val dao = db.readerDao()
        val a1 = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(1),
            href = "OEBPS/ch_01.xhtml",
            progression = 0.2f,
            totalProgression = 0.2f,
            cfi = "epubcfi(/6/2)",
            textQuote = TextQuote("", "书一", ""),
        )
        val a2 = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(2),
            href = "OEBPS/ch_02.xhtml",
            progression = 0.5f,
            totalProgression = 0.5f,
            cfi = "epubcfi(/6/4)",
            textQuote = TextQuote("", "书二旧", ""),
        )
        dao.upsertProgress(
            ReadingProgressEntity(
                workId = "work_1",
                surfaceMode = "reflowable",
                cursorJson = json.encodeToString(ReadingAnchor.serializer(), a1),
                updatedAtMs = 10_000L,
            ),
        )
        dao.upsertProgress(
            ReadingProgressEntity(
                workId = "work_2",
                surfaceMode = "reflowable",
                cursorJson = json.encodeToString(ReadingAnchor.serializer(), a2),
                updatedAtMs = 5_000L,
            ),
        )

        val pendingNewer = ReadingAnchor.BlockOffset(
            ordinal = ChapterOrdinal(3),
            blockId = app.banread.model.BlockId("B05"),
            charStart = 0,
            charEnd = 4,
            snippet = "书二最新",
        )
        val persist = DefaultReaderEngine::class.java.declaredMethods.single {
            it.name.startsWith("scheduleDebouncedProgressPersist")
        }
        persist.isAccessible = true
        persist.invoke(
            engine,
            "work_2",
            app.banread.model.ReadingSurfaceMode.REFLOWABLE,
            pendingNewer,
        )

        val observed = engine.observeAllProgress().first()
        assertEquals(listOf("work_2", "work_1"), observed.map { it.workId.raw })
        assertEquals(pendingNewer, observed.first().cursor)
        assertTrue(observed[0].updatedAtEpochMs >= observed[1].updatedAtEpochMs)
    }

    private class StubRenderer : BookRendererPort {
        private val events = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 8)
        override val locationEvents: Flow<ReadingAnchor> = events.asSharedFlow()
        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) = Unit
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
    }
}
