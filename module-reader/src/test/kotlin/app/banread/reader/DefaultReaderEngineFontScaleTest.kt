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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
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
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DefaultReaderEngineFontScaleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var vault: LibraryVault
    private lateinit var db: ReaderDatabase
    private lateinit var renderer: RecordingRendererPort
    private lateinit var engine: DefaultReaderEngine
    private val json = Json { encodeDefaults = true }

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val filesRoot = tempFolder.newFolder("reader_font_scale_files")
        vault = LibraryVaultFactory.create(
            context = context,
            filesRoot = filesRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        db = ReaderDatabase.getOrBuild(context, allowInMemory = true)
        renderer = RecordingRendererPort()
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
    fun `applySystemFontScale repushes scaled styles and ignores sub-threshold changes`() = runTest {
        val workId = WorkId("B9001")
        vault.ingestStudyPack(writeBcBook(tempFolder.newFile("B9001.bcbook"), workId.raw).absolutePath).getOrThrow()

        engine.open(workId, ReadingSurfaceMode.REFLOWABLE)
        assertTrue("Initial styles must be pushed on open", renderer.styles.isNotEmpty())
        val pushedAfterOpen = renderer.styles.size

        engine.applySystemFontScale(1.3f)

        assertEquals("A real font-scale change must repush styles", pushedAfterOpen + 1, renderer.styles.size)
        assertTrue(
            "Expected 18sp scaled by 1.3 -> 23.4px in ${renderer.styles.last()}",
            renderer.styles.last().contains("font-size: 23.4px !important;"),
        )

        engine.applySystemFontScale(1.302f)

        assertEquals(
            "A delta within 0.005 must not trigger a redundant repush",
            pushedAfterOpen + 1,
            renderer.styles.size,
        )
    }

    @Test
    fun `applySystemFontScale clamps extreme values before repushing`() = runTest {
        val workId = WorkId("B9002")
        vault.ingestStudyPack(writeBcBook(tempFolder.newFile("B9002.bcbook"), workId.raw).absolutePath).getOrThrow()
        engine.open(workId, ReadingSurfaceMode.REFLOWABLE)

        engine.applySystemFontScale(3f)

        assertTrue(
            "Upper clamp is 2.0 so 18sp becomes 36px",
            renderer.styles.last().contains("font-size: 36.0px !important;"),
        )

        engine.applySystemFontScale(0.1f)

        assertTrue(
            "Lower clamp is 0.8 so 18sp becomes 14.4px",
            renderer.styles.last().contains("font-size: 14.4px !important;"),
        )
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

    private class RecordingRendererPort : BookRendererPort {
        private val events = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 16)
        val styles = mutableListOf<String>()
        override val locationEvents: Flow<ReadingAnchor> = events.asSharedFlow()

        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) {
            styles += cssPayload
        }
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
    }
}
