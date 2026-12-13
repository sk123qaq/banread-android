package app.banread.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.library.LibraryVaultFactory
import app.banread.model.BcBookManifest
import app.banread.model.BookRendererPort
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.LogicalChapterEntry
import app.banread.model.NormalizedRect
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.PdfiumPageAdapter
import app.banread.reader.ReaderEngineFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class PdfSyncUnifiedEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var registry: ProfileRegistry
    private val closeables = mutableListOf<Closeable>()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        registry = ProfileRegistry.loadFromClasspath()
    }

    @After
    fun tearDown() {
        closeables.forEach { runCatching { it.close() } }
        closeables.clear()
    }

    @Test
    fun `DefaultSyncCoordinator syncs active PDF cursor, merges remote PDF annotations, and triggers overlayRevision`() = runTest {
        val workId = WorkId("P0042")
        val root = tempFolder.newFolder("pdf_sync_phone")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val bcBook = writeMinimalBcBook(tempFolder.newFile("P0042.bcbook"), workId.raw)
        vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()
        File(root, "books/${workId.raw}.pdf").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46))
        }

        val reflowRenderer = NoOpReflowRenderer()
        val pdfAdapter = PdfiumPageAdapter().also { closeables += it }
        val unifiedEngine = ReaderEngineFactory.create(
            context = context,
            filesRoot = root,
            libraryVault = vault,
            reflowRendererPort = reflowRenderer,
            pdfRendererPort = pdfAdapter,
            deviceId = DeviceId("mobile-pdf"),
            allowInMemory = true,
        ).also { closeables += it as Closeable }

        val cloudSync = InMemoryStateSyncAdapter()
        val desktopGw = InMemoryDesktopGatewayAdapter(expectedToken = "tok-pdf", isOnline = true)
        val coord = SyncCoordinatorTestFactory.createForTest(
            filesRoot = root,
            libraryVault = vault,
            readerEngine = unifiedEngine,
            companionEngine = null,
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("mobile-pdf"),
            desktopBridge = desktopGw,
            stateSyncPort = cloudSync,
        ).also { it.pairDesktopViaQr("bc-pair://v1?base=http://127.0.0.1:8780&token=tok-pdf") }

        unifiedEngine.open(workId, ReadingSurfaceMode.PDF_FIXED)
        val localPdfAnchor = ReadingAnchor.PdfPage(ChapterOrdinal(5), pageIndex = 4, normalizedBoxes = emptyList())
        unifiedEngine.goTo(localPdfAnchor)

        val remoteBox = NormalizedRect(0.15f, 0.25f, 0.75f, 0.45f)
        val remoteNote = NoteLogEntry(
            noteId = "remote_pdf_note_1",
            workId = workId,
            deviceId = DeviceId("tablet-pdf"),
            anchor = ReadingAnchor.PdfPage(ChapterOrdinal(5), pageIndex = 4, normalizedBoxes = listOf(remoteBox)),
            colorToken = "YELLOW",
            comment = "平板端 PDF 高亮",
            updatedAtEpochMs = System.currentTimeMillis() + 5_000L,
        )
        cloudSync.putShard(
            "notes/${workId.raw}/tablet-pdf.jsonl",
            (json.encodeToString(NoteLogEntry.serializer(), remoteNote) + "\n").toByteArray(),
        )
        val remoteCursor = ReadingAnchor.PdfPage(ChapterOrdinal(9), pageIndex = 8, normalizedBoxes = emptyList())
        val remoteProgress = DeviceProgressShard(
            workId = workId,
            deviceId = DeviceId("tablet-pdf"),
            cursor = remoteCursor,
            updatedAtEpochMs = System.currentTimeMillis() + 10_000L,
            deviceName = "iPad Pro",
        )
        cloudSync.putShard(
            "progress/${workId.raw}/tablet-pdf.json",
            json.encodeToString(DeviceProgressShard.serializer(), remoteProgress).toByteArray(),
        )

        val revisionBefore = pdfAdapter.overlayRevision.value
        val outcome = coord.reconcileWork(workId).getOrThrow()

        assertTrue(
            "Expected overlayRevision to increment after PDF remote annotation merge",
            pdfAdapter.overlayRevision.value > revisionBefore,
        )
        val overlays = pdfAdapter.annotationsForPage(4)
        assertEquals(1, overlays.size)
        assertEquals("平板端 PDF 高亮", overlays.single().comment)
        assertEquals(listOf(remoteBox), overlays.single().normalizedBoxes)

        val uploadedProgressBytes = cloudSync.getShard("progress/${workId.raw}/mobile-pdf.json")
        assertNotNull(uploadedProgressBytes)
        val uploadedShard = json.decodeFromString(
            DeviceProgressShard.serializer(),
            uploadedProgressBytes!!.toString(Charsets.UTF_8),
        )
        assertEquals(localPdfAnchor, uploadedShard.cursor)

        assertNotNull(outcome.remoteCursorBanner)
        assertTrue(outcome.remoteCursorBanner!!.message.contains("第 9 页"))
        assertEquals(localPdfAnchor, unifiedEngine.activeState.value.currentCursor)
    }

    private fun writeMinimalBcBook(dest: File, uid: String): File {
        val chapters = (1..10).map { ord ->
            val n = ord.toString().padStart(2, '0')
            "${n}_ch.md" to "# 第 $ord 章\n\n正文 $ord\n"
        }
        val entries = chapters.mapIndexed { idx, (name, text) ->
            val ord = idx + 1
            LogicalChapterEntry(
                ordinal = ChapterOrdinal(ord),
                n = ord.toString().padStart(2, '0'),
                title = "第 $ord 章",
                chapterRole = ChapterRole.BODY,
                merged = false,
                sourceFiles = listOf(name),
                chapterContentSha256 = ChapterContentHash(sha256Hex(text.toByteArray())),
                chars = text.length,
            )
        }
        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId(uid),
            title = "PDF 同步测试书",
            author = "作者",
            subjects = listOf("学术"),
            readType = ReadProfileId("history"),
            bookSourceSha256 = BookSourceHash("b".repeat(64)),
            clothColor = "#2C4056",
            logicalChapters = entries,
        )
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray())
            zos.closeEntry()
            for ((name, text) in chapters) {
                zos.putNextEntry(ZipEntry("md/$name"))
                zos.write(text.toByteArray())
                zos.closeEntry()
            }
        }
        return dest
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class NoOpReflowRenderer : BookRendererPort {
        override val locationEvents: Flow<ReadingAnchor> = MutableSharedFlow()
        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) = Unit
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
    }
}
