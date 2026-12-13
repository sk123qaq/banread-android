package app.banread.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import app.banread.ai.AiRuntimeTestFactory
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.companion.CompanionEngineFactory
import app.banread.library.LibraryVaultFactory
import app.banread.model.BcBookManifest
import app.banread.model.BlockId
import app.banread.model.BookRendererPort
import app.banread.model.BookSourceHash
import app.banread.model.BundleTransferState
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
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.ReaderEngineFactory
import app.banread.sync.internal.PendingSyncQueue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class W11DataSafetyTest {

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
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().build(),
        )
    }

    @After
    fun tearDown() {
        closeables.forEach { runCatching { it.close() } }
        closeables.clear()
    }

    @Test
    fun `file scheme preview and receive preserve user original bcnote and bcshare files`() = runTest {
        val sender = createRootHarness("sender")
        val receiver = createRootHarness("receiver")

        val bcBook = writeBcBook(tempFolder.newFile("B9001.bcbook"), "B9001", "安全分享测试", "e".repeat(64))
        sender.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()

        sender.reader.open(WorkId("B9001"), ReadingSurfaceMode.REFLOWABLE)
        val anchor = sender.vault.resolveAnchor(WorkId("B9001"), ChapterOrdinal(1), BlockId("B01"))
        sender.reader.saveAnnotation(WorkId("B9001"), anchor, "BLUE", "file uri 不应被误删")

        val externalDir = tempFolder.newFolder("user_downloads")
        val rawNoteFile = File(externalDir, "my exported 笔记.bcnote")
        val rawShareFile = File(externalDir, "full_share.bcshare")

        sender.share.exportOfflinePackage(
            workId = WorkId("B9001"),
            selection = ShareScopeSelection(includeNotes = true),
            exportAsBcShare = false,
            outputFile = rawNoteFile,
        ).getOrThrow()
        sender.share.exportOfflinePackage(
            workId = WorkId("B9001"),
            selection = ShareScopeSelection(includeNotes = true, includeBookFile = true),
            exportAsBcShare = true,
            outputFile = rawShareFile,
        ).getOrThrow()

        val origNoteBytes = rawNoteFile.readBytes()
        val origShareBytes = rawShareFile.readBytes()

        val sharePreview = receiver.share.previewIncomingShare(rawShareFile.toURI().toString()).getOrThrow()
        assertTrue("file:// .bcshare original must survive previewIncomingShare", rawShareFile.isFile)
        assertArrayEquals(origShareBytes, rawShareFile.readBytes())

        val shareImport = receiver.share.confirmReceiveShare(sharePreview).getOrThrow()
        assertTrue("file:// .bcshare original must survive confirmReceiveShare", rawShareFile.isFile)
        assertArrayEquals(origShareBytes, rawShareFile.readBytes())
        assertEquals(1, shareImport.importedNotes)

        val unencodedSpaceFileUri = "file://${rawNoteFile.absolutePath}"
        val notePreview = receiver.share.previewIncomingShare(unencodedSpaceFileUri).getOrThrow()
        assertTrue("file:// .bcnote original with spaces must survive previewIncomingShare", rawNoteFile.isFile)
        assertArrayEquals(origNoteBytes, rawNoteFile.readBytes())

        receiver.share.confirmReceiveShare(notePreview).getOrThrow()
        assertTrue("file:// .bcnote original must survive confirmReceiveShare", rawNoteFile.isFile)
        assertArrayEquals(origNoteBytes, rawNoteFile.readBytes())
    }

    @Test
    fun `shared SyncConfigStore preserves desktop pairing and cloud config when ShareCoordinator updates`() = runTest {
        val sharedRoot = tempFolder.newFolder("shared_app_root")
        val vault = LibraryVaultFactory.create(context, sharedRoot, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val reader = ReaderEngineFactory.create(
            context, sharedRoot, vault, NoOpRenderer(), DeviceId("shared-dev"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        val ai = AiRuntimeTestFactory.createInMemory(configDir = File(sharedRoot, "ai"))
        val companion = CompanionEngineFactory.create(
            vault, ai, registry, null, context, sharedRoot, allowInMemoryDb = true,
        ).also { closeables += it as Closeable }
        val secretVault = InMemorySecretVaultAdapter()

        val bcBook = writeBcBook(tempFolder.newFile("B9002.bcbook"), "B9002", "双实例同步测试", "f".repeat(64))
        vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()

        val syncCoord = SyncCoordinatorFactory.create(
            context = context,
            filesRoot = sharedRoot,
            libraryVault = vault,
            readerEngine = reader,
            companionEngineProvider = { companion },
            secretVault = secretVault,
            deviceId = DeviceId("shared-dev"),
        )
        val shareCoord = SyncCoordinatorFactory.createShareCoordinator(
            context = context,
            filesRoot = sharedRoot,
            libraryVault = vault,
            readerEngine = reader,
            companionEngine = companion,
            secretVault = secretVault,
            deviceId = DeviceId("shared-dev"),
        ).also { closeables += it }

        syncCoord.pairDesktopViaQr("bc-pair://v1?base=http://192.168.1.25:8780&token=desktop-tok").getOrThrow()
        syncCoord.configureWebDav(
            config = WebDavConfig(baseUrl = "https://dav.example.com/banread", username = "reader"),
            rawSecret = "dav-secret",
        )

        shareCoord.configureR2Relay("https://relay.example.com", "r2-tok")
        shareCoord.exportOfflinePackage(
            workId = WorkId("B9002"),
            selection = ShareScopeSelection(includeNotes = true),
            exportAsBcShare = false,
        ).getOrThrow()

        val status = syncCoord.getSyncStatus()
        assertTrue(status.desktop.isPaired)
        assertEquals("http://192.168.1.25:8780", status.desktop.baseUrl)
        assertEquals(CloudSyncBackend.WEBDAV, status.cloudBackend)
        assertEquals("https://dav.example.com/banread", status.webDavConfig?.baseUrl)
        assertNotNull(status.r2RelayConfig)
        assertEquals("https://relay.example.com", status.r2RelayConfig?.relayBaseUrl)
    }

    @Test
    fun `pullStudyPacks cleans downloaded bcbook and purgeWorkSyncState removes queue and download remnants`() = runTest {
        val root = tempFolder.newFolder("sync_cleanup")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId("sync-dev"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        val secretVault = InMemorySecretVaultAdapter()
        val desktopGw = InMemoryDesktopGatewayAdapter(expectedToken = "tok-clean", isOnline = true)

        val w1 = WorkId("B9010")
        val w2 = WorkId("B9011")
        val bc1 = writeBcBook(tempFolder.newFile("B9010.bcbook"), w1.raw, "清理书籍一", "1".repeat(64))
        desktopGw.bundlesByWorkId[w1.raw] = bc1.readBytes()

        val syncCoord = SyncCoordinatorTestFactory.createForTest(
            filesRoot = root,
            libraryVault = vault,
            readerEngine = reader,
            companionEngine = null,
            secretVault = secretVault,
            deviceId = DeviceId("sync-dev"),
            desktopBridge = desktopGw,
        )
        syncCoord.pairDesktopViaQr("bc-pair://v1?base=http://127.0.0.1:8780&token=tok-clean").getOrThrow()

        val states = syncCoord.pullStudyPacks(listOf(w1)).toList()
        assertTrue(states.last() is BundleTransferState.Ingested)

        val downloadsDir = File(root, "sync/downloads")
        assertFalse(
            "Temporary downloaded .bcbook should be deleted after ingestStudyPack",
            File(downloadsDir, "${w1.raw}.bcbook").exists(),
        )

        val queueFile = File(root, "sync_sync-dev/pending_ops.json")
        val queue = PendingSyncQueue(queueFile)
        queue.enqueueReconcile(w1)
        queue.enqueuePullStudyPack(w1, includeCache = true)
        queue.enqueueReconcile(w2)

        downloadsDir.mkdirs()
        val w1Part = File(downloadsDir, "${w1.raw}.bcbook.part").apply { writeText("partial") }
        val w1Etag = File(downloadsDir, "${w1.raw}.bcbook.part.etag").apply { writeText("etag") }
        val w2Part = File(downloadsDir, "${w2.raw}.bcbook.part").apply { writeText("keep") }

        syncCoord.purgeWorkSyncState(w1)

        assertFalse(w1Part.exists())
        assertFalse(w1Etag.exists())
        assertTrue(w2Part.exists())
        assertEquals(listOf(w2.raw), queue.list().map { it.workId })
    }

    @Test
    fun `pruneExpiredShareExports removes expired packages, stale temps, and overflow files`() {
        val root = tempFolder.newFolder("share_prune")
        val exportsDir = File(root, "share_exports").apply { mkdirs() }
        val nowMs = 1_700_000_000_000L

        val expiredNote = File(exportsDir, "old.bcnote").apply {
            writeText("old")
            setLastModified(nowMs - ShareCoordinator.SHARE_EXPORT_MAX_AGE_MS - 1_000L)
        }
        val staleTmp = File(exportsDir, "crash.bcshare.tmp.abcd1234").apply {
            writeText("tmp")
            setLastModified(nowMs - 10L * 60L * 1000L)
        }
        val activeTmp = File(exportsDir, "writing.bcnote.tmp.11223344").apply {
            writeText("writing")
            setLastModified(nowMs - 10_000L)
        }
        val olderValid = File(exportsDir, "valid_older.bcnote").apply {
            writeText("v1")
            setLastModified(nowMs - 60_000L)
        }
        val newerValid = File(exportsDir, "valid_newer.bcshare").apply {
            writeText("v2")
            setLastModified(nowMs - 5_000L)
        }

        val deleted = ShareCoordinator.pruneExpiredShareExports(
            filesRoot = root,
            maxAgeMs = ShareCoordinator.SHARE_EXPORT_MAX_AGE_MS,
            maxRetainedFiles = 1,
            nowMs = nowMs,
        )

        assertEquals(3, deleted)
        assertFalse(expiredNote.exists())
        assertFalse(staleTmp.exists())
        assertFalse(olderValid.exists())
        assertTrue(activeTmp.exists())
        assertTrue(newerValid.exists())
    }

    private fun createRootHarness(name: String): Harness {
        val root = tempFolder.newFolder(name)
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId(name), allowInMemory = true,
        ).also { closeables += it as Closeable }
        val ai = AiRuntimeTestFactory.createInMemory(configDir = File(root, "ai"))
        val companion = CompanionEngineFactory.create(
            vault, ai, registry, null, context, root, allowInMemoryDb = true,
        ).also { closeables += it as Closeable }
        val share = SyncCoordinatorFactory.createShareCoordinator(
            context, root, vault, reader, companion, InMemorySecretVaultAdapter(), DeviceId(name),
        ).also { closeables += it }
        return Harness(root, vault, reader, companion, share)
    }

    private fun writeBcBook(dest: File, uid: String, title: String, bookSourceSha: String): File {
        val mdText = "# 第一章\n\n测试正文段落。\n"
        val entry = LogicalChapterEntry(
            ordinal = ChapterOrdinal(1),
            n = "01",
            title = "第一章",
            chapterRole = ChapterRole.BODY,
            merged = false,
            sourceFiles = listOf("01.md"),
            chapterContentSha256 = ChapterContentHash(sha256Hex(mdText.toByteArray())),
            chars = mdText.length,
        )
        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId(uid),
            title = title,
            author = "作者",
            subjects = listOf("历史"),
            readType = ReadProfileId("history"),
            bookSourceSha256 = BookSourceHash(bookSourceSha),
            clothColor = "#1D334A",
            logicalChapters = listOf(entry),
        )
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("md/01.md"))
            zos.write(mdText.toByteArray())
            zos.closeEntry()
        }
        return dest
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private data class Harness(
        val root: File,
        val vault: app.banread.model.LibraryVault,
        val reader: app.banread.model.ReaderEngine,
        val companion: app.banread.model.CompanionEngine,
        val share: ShareCoordinator,
    )

    private class NoOpRenderer : BookRendererPort {
        override val locationEvents: Flow<ReadingAnchor> = MutableSharedFlow()
        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) = Unit
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
    }
}
