package app.banread.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.library.LibraryVaultFactory
import app.banread.model.BcBookManifest
import app.banread.model.BookRendererPort
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.DeviceId
import app.banread.model.LogicalChapterEntry
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.WorkId
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.DiagnosticLogSink
import app.banread.model.observability.LogLevel
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.internal.DefaultReaderEngine
import app.banread.reader.internal.ReaderDatabase
import app.banread.reader.internal.ReadingProgressEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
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
class W41ReaderObservabilityAndCancellationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var filesRoot: File
    private lateinit var vault: app.banread.model.LibraryVault
    private lateinit var db: ReaderDatabase
    private val json = Json { encodeDefaults = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        filesRoot = tempFolder.newFolder("w41_reader_files")
        vault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        db = ReaderDatabase.getOrBuild(context, allowInMemory = true)
    }

    @After
    fun tearDown() {
        BanReadLog.reset()
        db.close()
        (vault as? Closeable)?.close()
    }

    @Test
    fun `DefaultReaderEngine logs corrupt progress row and rethrows CancellationException from callbacks`() = runTest {
        val events = mutableListOf<Pair<LogLevel, String>>()
        BanReadLog.install(
            object : DiagnosticLogSink {
                override fun write(
                    level: LogLevel,
                    tag: String,
                    sanitizedMessage: String,
                    sanitizedError: String?,
                ) {
                    events += level to "$tag:$sanitizedMessage"
                }
            },
        )

        db.readerDao().upsertProgress(
            ReadingProgressEntity(
                workId = "BADWORK",
                surfaceMode = ReadingSurfaceMode.REFLOWABLE.name,
                cursorJson = "{bad-anchor",
                updatedAtMs = 1_000L,
            ),
        )

        val workId = ingestSimpleBook(tempFolder.newFile("W41R.bcbook"))
        val noopRenderer = object : BookRendererPort {
            private val flow = MutableSharedFlow<ReadingAnchor>()
            override val locationEvents: Flow<ReadingAnchor> = flow.asSharedFlow()
            override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
            override suspend fun navigate(anchor: ReadingAnchor) = Unit
            override suspend fun updateStyles(cssPayload: String) = Unit
            override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
        }
        val engine = DefaultReaderEngine(
            filesRoot = filesRoot,
            libraryVault = vault,
            reflowRendererPort = noopRenderer,
            pdfRendererPort = noopRenderer,
            db = db,
            deviceId = DeviceId("dev-w41"),
            ioDispatcher = Dispatchers.Unconfined,
            collectorDispatcher = StandardTestDispatcher(testScheduler),
            ownsDatabase = false,
            onLocalWorkStatePersisted = { throw CancellationException("propagated") },
        )
        try {
            val rows = engine.listAllProgress()
            assertTrue(rows.isEmpty())
            assertTrue(events.any { it.first == LogLevel.WARN && it.second.contains("DefaultReaderEngine:decode progress anchor") })

            var caughtCancellation = false
            try {
                engine.saveAnnotation(
                    workId = workId,
                    anchor = ReadingAnchor.PdfPage(ChapterOrdinal(1), 0, emptyList()),
                    colorToken = "YELLOW",
                    comment = "note",
                )
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
            assertTrue("CancellationException must not be swallowed by notifyLocalWorkStatePersisted", caughtCancellation)
        } finally {
            engine.close()
        }
    }

    private suspend fun ingestSimpleBook(dest: File): WorkId {
        val uid = dest.nameWithoutExtension
        val body = "# 第一章\n\n测试正文内容。\n"
        val bodyBytes = body.toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(bodyBytes).joinToString("") { "%02x".format(it) }
        val uidSha = MessageDigest.getInstance("SHA-256").digest(uid.toByteArray()).joinToString("") { "%02x".format(it) }
        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId(uid),
            title = "W41 Test",
            author = "Author",
            subjects = listOf("社科"),
            readType = ReadProfileId("social"),
            subKind = "",
            bookSourceSha256 = BookSourceHash(uidSha),
            clothColor = "#A8442F",
            logicalChapters = listOf(
                LogicalChapterEntry(
                    ordinal = ChapterOrdinal(1),
                    n = "01",
                    title = "第一章",
                    chapterRole = ChapterRole.BODY,
                    merged = false,
                    sourceFiles = listOf("01_ch.md"),
                    chapterContentSha256 = ChapterContentHash(sha),
                    chars = body.count { !it.isWhitespace() },
                ),
            ),
        )
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("md/01_ch.md"))
            zos.write(bodyBytes)
            zos.closeEntry()
        }
        return vault.ingestStudyPack(dest.absolutePath).getOrThrow().workId
    }
}
