package app.banread.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.AiRuntimeTestFactory
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.companion.CompanionEngineFactory
import app.banread.library.LibraryVaultFactory
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.AuditedArtifact
import app.banread.model.BcBookManifest
import app.banread.model.BlockId
import app.banread.model.BookRendererPort
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.CompanionEngine
import app.banread.model.CompanionShareEstimate
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.LibraryVault
import app.banread.model.LogicalChapterEntry
import app.banread.model.NoteLogEntry
import app.banread.model.ReadProfileId
import app.banread.model.ReaderEngine
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.SharedCompanionArtifact
import app.banread.model.SharedCompanionPayload
import app.banread.model.SharedQaTurn
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.ReaderEngineFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThreeChannelShareTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var registry: ProfileRegistry
    private lateinit var relayServer: TestLoopbackHttpServer
    private lateinit var relayBaseUrl: String
    private val relayStorage = ConcurrentHashMap<String, ByteArray>()
    private val relayRequests = CopyOnWriteArrayList<String>()
    private val closeables = mutableListOf<Closeable>()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        registry = ProfileRegistry.loadFromClasspath()
        relayServer = TestLoopbackHttpServer { req ->
            relayRequests += "${req.method} ${req.path}"
            when (req.method) {
                "PUT" -> {
                    relayStorage[req.path] = req.bodyBytes
                    TestHttpResponse(200)
                }
                "GET" -> {
                    val bytes = relayStorage[req.path]
                    if (bytes == null) TestHttpResponse(404) else TestHttpResponse(200, bytes)
                }
                else -> TestHttpResponse(405)
            }
        }
        relayBaseUrl = relayServer.baseUrl
    }

    @After
    fun tearDown() {
        relayServer.close()
        closeables.forEach { runCatching { it.close() } }
        closeables.clear()
    }

    @Test
    fun `Channel 1 R2 AES-GCM keeps key in #k fragment, detects tampering, skips book on same SHA, and imports new SHA`() = runTest {
        val sender = createPeer("sender", DeviceId("sender-phone"))
        val sameShaReceiver = createPeer("rx_same", DeviceId("rx-same"))
        val newShaReceiver = createPeer("rx_new", DeviceId("rx-new"))

        val bookSha = "d".repeat(64)
        val bcBook = writeBcBook(tempFolder.newFile("B0042.bcbook"), "B0042", "雾夜档案", bookSha, extraChapterText = "streaming-payload-".repeat(15_000))
        sender.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()
        sameShaReceiver.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()

        sender.reader.open(WorkId("B0042"), ReadingSurfaceMode.REFLOWABLE)
        val anchor = sender.vault.resolveAnchor(WorkId("B0042"), ChapterOrdinal(3), BlockId("B01"))
        sender.reader.goTo(anchor)
        sender.reader.saveAnnotation(WorkId("B0042"), anchor, "YELLOW", "好友分享的高亮批注")
        sender.companion.importShareCompanionData(
            WorkId("B0042"),
            SharedCompanionPayload(
                artifacts = listOf(
                    SharedCompanionArtifact(
                        scopeKey = "chapter:03",
                        toolId = "chapter_map",
                        promptVersion = 1,
                        artifact = AuditedArtifact.MarkdownReadCard(
                            caption = "第三章导图",
                            markdown = "核心事件梳理 [B01]",
                        ),
                    ),
                ),
                qaTurns = listOf(
                    SharedQaTurn("t1", "chapter:03", 0, "user", "谁封缄了信封？"),
                    SharedQaTurn("t1", "chapter:03", 1, "assistant", "海关官员 [B01]"),
                ),
            ),
        )

        sender.share.configureR2Relay(relayBaseUrl, uploadToken = "relay-tok")
        val sendRes = sender.share.sendViaR2Relay(
            workId = WorkId("B0042"),
            selection = ShareScopeSelection(
                includeMaps = true,
                includeNotes = true,
                includeQa = true,
                includeProgress = true,
                includeBookFile = true,
            ),
            shareIdOverride = "br_r2test01",
        ).getOrThrow()

        val shareUrl = sendRes.shareUrl!!
        assertTrue(shareUrl.startsWith("$relayBaseUrl/s/br_r2test01#k="))

        val storedBookCipher = relayStorage["/s/br_r2test01/book"]!!
        assertEquals("BRSHGCM2", storedBookCipher.copyOfRange(0, 8).toString(Charsets.US_ASCII))
        assertTrue("R2 book relay must contain a streaming v2 chunk", storedBookCipher.size > 20 + 4 + 16)
        val storedManifestCipher = relayStorage["/s/br_r2test01/manifest"]!!
        assertFalse(storedManifestCipher.toString(Charsets.UTF_8).contains("雾夜档案"))
        assertTrue(relayRequests.none { "#k=" in it })

        val tampered = storedManifestCipher.copyOf().also { it[it.size - 1] = (it.last().toInt() xor 0xFF).toByte() }
        relayStorage["/s/br_r2test01/manifest"] = tampered
        val tamperPreview = sameShaReceiver.share.previewIncomingShare(shareUrl)
        assertTrue(tamperPreview.isFailure)
        assertTrue((tamperPreview.exceptionOrNull() as AppFailureException).failure is AppFailure.NetworkOrSyncConflict)
        relayStorage["/s/br_r2test01/manifest"] = storedManifestCipher

        sameShaReceiver.reader.open(WorkId("B0042"), ReadingSurfaceMode.REFLOWABLE)
        val sameAnchor = sameShaReceiver.vault.resolveAnchor(WorkId("B0042"), ChapterOrdinal(2), BlockId("B01"))
        sameShaReceiver.reader.saveAnnotation(WorkId("B0042"), sameAnchor, "BLUE", "接收方原有个人笔记")

        relayRequests.clear()
        val samePreview = sameShaReceiver.share.previewIncomingShare(shareUrl).getOrThrow()
        assertTrue(samePreview.willSkipBookDownload)
        assertEquals(WorkId("B0042"), samePreview.matchedLocalWorkId)

        val sameImport = sameShaReceiver.share.confirmReceiveShare(samePreview).getOrThrow()
        assertTrue(sameImport.skippedBookBinary)
        assertEquals(1, sameImport.importedArtifacts)
        assertEquals(2, sameImport.importedQaTurns)
        assertEquals(1, sameShaReceiver.vault.listWorks().size)
        assertEquals(2, sameShaReceiver.reader.listNoteLogEntries(WorkId("B0042"), includeDeleted = false).size)
        assertTrue("Same-SHA receiver must NOT fetch /book", relayRequests.none { it == "GET /s/br_r2test01/book" })

        relayRequests.clear()
        val newPreview = newShaReceiver.share.previewIncomingShare(shareUrl).getOrThrow()
        assertFalse(newPreview.willSkipBookDownload)
        val newImport = newShaReceiver.share.confirmReceiveShare(newPreview).getOrThrow()
        assertFalse(newImport.skippedBookBinary)
        assertEquals("雾夜档案", newShaReceiver.vault.getWorkSummary(newImport.targetWorkId)?.title)
        assertTrue(relayRequests.contains("GET /s/br_r2test01/book"))
        assertEquals(1, newShaReceiver.reader.listNoteLogEntries(newImport.targetWorkId, includeDeleted = false).size)
    }

    @Test
    fun `Channel 2 LAN direct server enforces 6-digit pairing code, supports Range, and executes SHA-256 handshake`() = runTest {
        val sender = createPeer("lan_tx", DeviceId("lan-tx"))
        val receiver = createPeer("lan_rx", DeviceId("lan-rx"))

        val bcBook = writeBcBook(tempFolder.newFile("B0055.bcbook"), "B0055", "局域网测试书", "e".repeat(64))
        sender.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()
        sender.reader.open(WorkId("B0055"), ReadingSurfaceMode.REFLOWABLE)
        sender.reader.saveAnnotation(
            WorkId("B0055"),
            sender.vault.resolveAnchor(WorkId("B0055"), ChapterOrdinal(2), BlockId("B01")),
            "GREEN",
            "LAN 共享批注",
        )

        val session = sender.share.startLanShareServer(
            workId = WorkId("B0055"),
            selection = ShareScopeSelection(includeBookFile = true),
            bindHost = "127.0.0.1",
            preferredPort = 0,
        ).getOrThrow()

        val hostBase = session.baseUrl.substringBefore("/share/v1")
        val client = OkHttpClient()
        client.newCall(Request.Builder().url("$hostBase/share/v1/manifest").header("X-BanRead-Code", "000000").build())
            .execute().use { assertEquals(401, it.code) }

        val rawCode = session.pairingCode.replace("-", "")
        client.newCall(
            Request.Builder()
                .url("$hostBase/share/v1/book")
                .header("X-BanRead-Code", rawCode)
                .header("Range", "bytes=0-31")
                .build(),
        ).execute().use { resp ->
            assertEquals(206, resp.code)
            assertEquals(32, resp.body!!.bytes().size)
        }

        val preview = receiver.share.previewIncomingShare(session.baseUrl).getOrThrow()
        assertEquals(ShareChannel.LAN_DIRECT, preview.channel)
        assertFalse(preview.willSkipBookDownload)

        val received = receiver.share.confirmReceiveShare(preview).getOrThrow()
        assertFalse(received.skippedBookBinary)
        assertEquals("局域网测试书", receiver.vault.getWorkSummary(received.targetWorkId)?.title)
        assertEquals(listOf("LAN 共享批注"), receiver.reader.listNoteLogEntries(received.targetWorkId).map { it.comment })

        sender.share.stopLanShareServer()
    }

    @Test
    fun `Channel 3 bcnote and bcshare ZIP round-trip handles lossless same-SHA merge and new-SHA full import`() = runTest {
        val sender = createPeer("zip_tx", DeviceId("zip-tx"))
        val sameReceiver = createPeer("zip_same", DeviceId("zip-same"))
        val newReceiver = createPeer("zip_new", DeviceId("zip-new"))

        val bcBook = writeBcBook(tempFolder.newFile("B0088.bcbook"), "B0088", "时间简史", "f".repeat(64))
        sender.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()
        sameReceiver.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()

        sender.reader.open(WorkId("B0088"), ReadingSurfaceMode.REFLOWABLE)
        val anchor = sender.vault.resolveAnchor(WorkId("B0088"), ChapterOrdinal(3), BlockId("B01"))
        sender.reader.saveAnnotation(WorkId("B0088"), anchor, "PURPLE", "微信 .bcnote 批注")

        val bcnoteRes = sender.share.exportOfflinePackage(
            workId = WorkId("B0088"),
            selection = ShareScopeSelection(includeMaps = true, includeNotes = true, includeQa = true),
            exportAsBcShare = false,
        ).getOrThrow()
        val bcnoteFile = File(bcnoteRes.packageFilePath!!)
        assertTrue(bcnoteFile.name.endsWith(".bcnote"))
        assertTrue(bcnoteFile.length() < 64 * 1024)

        val notePreview = sameReceiver.share.previewIncomingShare(bcnoteFile.absolutePath).getOrThrow()
        assertEquals(ShareChannel.OFFLINE_PACKAGE, notePreview.channel)
        assertTrue(notePreview.willSkipBookDownload)
        val noteImport = sameReceiver.share.confirmReceiveShare(notePreview).getOrThrow()
        assertTrue(noteImport.skippedBookBinary)
        assertEquals(1, noteImport.importedNotes)

        val bcshareRes = sender.share.exportOfflinePackage(
            workId = WorkId("B0088"),
            selection = ShareScopeSelection(includeMaps = true, includeNotes = true, includeQa = true),
            exportAsBcShare = true,
        ).getOrThrow()
        val bcshareFile = File(bcshareRes.packageFilePath!!)
        assertTrue(bcshareFile.name.endsWith(".bcshare"))

        val sharePreview = newReceiver.share.previewIncomingShare(bcshareFile.absolutePath).getOrThrow()
        assertFalse(sharePreview.willSkipBookDownload)
        val shareImport = newReceiver.share.confirmReceiveShare(sharePreview).getOrThrow()
        assertFalse(shareImport.skippedBookBinary)
        assertEquals("时间简史", newReceiver.vault.getWorkSummary(shareImport.targetWorkId)?.title)
        assertEquals(listOf("微信 .bcnote 批注"), newReceiver.reader.listNoteLogEntries(shareImport.targetWorkId).map { it.comment })
    }

    @Test
    fun `same-SHA share receive applies non-regressing progress merge with force = false`() = runTest {
        val sender = createPeer("prog_tx", DeviceId("prog-tx"))
        val newerReceiver = createPeer("prog_rx_newer", DeviceId("prog-rx-newer"))
        val olderReceiver = createPeer("prog_rx_older", DeviceId("prog-rx-older"))
        val unreadReceiver = createPeer("prog_rx_unread", DeviceId("prog-rx-unread"))

        val workId = WorkId("B0091")
        val bcBook = writeBcBook(tempFolder.newFile("B0091.bcbook"), workId.raw, "进度非回退验证", "e".repeat(64))
        sender.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()
        newerReceiver.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()
        olderReceiver.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()
        unreadReceiver.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()

        val ch1Anchor = sender.vault.resolveAnchor(workId, ChapterOrdinal(1), BlockId("B01"))
        val ch2Anchor = sender.vault.resolveAnchor(workId, ChapterOrdinal(2), BlockId("B01"))
        val ch3Anchor = sender.vault.resolveAnchor(workId, ChapterOrdinal(3), BlockId("B01"))

        assertTrue(
            sender.reader.mergeRemoteProgress(
                workId = workId,
                remoteProgress = DeviceProgressShard(
                    workId = workId,
                    deviceId = DeviceId("prog-tx"),
                    cursor = ch2Anchor,
                    updatedAtEpochMs = 5_000L,
                ),
                force = false,
            ),
        )
        assertTrue(
            newerReceiver.reader.mergeRemoteProgress(
                workId = workId,
                remoteProgress = DeviceProgressShard(
                    workId = workId,
                    deviceId = DeviceId("prog-rx-newer"),
                    cursor = ch3Anchor,
                    updatedAtEpochMs = 9_000L,
                ),
                force = false,
            ),
        )
        assertTrue(
            olderReceiver.reader.mergeRemoteProgress(
                workId = workId,
                remoteProgress = DeviceProgressShard(
                    workId = workId,
                    deviceId = DeviceId("prog-rx-older"),
                    cursor = ch1Anchor,
                    updatedAtEpochMs = 1_000L,
                ),
                force = false,
            ),
        )
        assertNull(unreadReceiver.reader.snapshotProgress(workId))

        val bcnoteRes = sender.share.exportOfflinePackage(
            workId = workId,
            selection = ShareScopeSelection(
                includeMaps = false,
                includeNotes = false,
                includeQa = false,
                includeProgress = true,
            ),
            exportAsBcShare = false,
        ).getOrThrow()
        val bcnotePath = bcnoteRes.packageFilePath!!

        val previewA = newerReceiver.share.previewIncomingShare(bcnotePath).getOrThrow()
        assertTrue(previewA.willSkipBookDownload)
        val resA = newerReceiver.share.confirmReceiveShare(previewA, importProgress = true).getOrThrow()
        assertFalse(resA.importedProgress)
        val persistedA = newerReceiver.reader.snapshotProgress(workId)!!
        assertEquals(ch3Anchor, persistedA.cursor)
        assertEquals(9_000L, persistedA.updatedAtEpochMs)

        val previewB = olderReceiver.share.previewIncomingShare(bcnotePath).getOrThrow()
        assertTrue(previewB.willSkipBookDownload)
        val resB = olderReceiver.share.confirmReceiveShare(previewB, importProgress = true).getOrThrow()
        assertTrue(resB.importedProgress)
        val persistedB = olderReceiver.reader.snapshotProgress(workId)!!
        assertEquals(ch2Anchor, persistedB.cursor)
        assertEquals(5_000L, persistedB.updatedAtEpochMs)

        val previewC = unreadReceiver.share.previewIncomingShare(bcnotePath).getOrThrow()
        assertTrue(previewC.willSkipBookDownload)
        val resC = unreadReceiver.share.confirmReceiveShare(previewC, importProgress = true).getOrThrow()
        assertTrue(resC.importedProgress)
        val persistedC = unreadReceiver.reader.snapshotProgress(workId)!!
        assertEquals(ch2Anchor, persistedC.cursor)
        assertEquals(5_000L, persistedC.updatedAtEpochMs)
    }

    @Test
    fun `manifest estimate uses SQL metadata without serializing companion payload`() = runTest {
        val sender = createPeer("estimate-sender", DeviceId("estimate-device"))
        val bcBook = writeBcBook(tempFolder.newFile("B0098.bcbook"), "B0098", "轻量清单", "a".repeat(64))
        val imported = sender.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()
        val delegate = sender.companion
        val estimateOnlyCompanion = object : CompanionEngine by delegate {
            override suspend fun estimateShareCompanionData(
                workId: WorkId,
                includeMaps: Boolean,
                includeQa: Boolean,
            ): CompanionShareEstimate = CompanionShareEstimate(mapCount = 2, qaThreadCount = 1, jsonBytes = 999L)

            override suspend fun exportShareCompanionData(
                workId: WorkId,
                includeMaps: Boolean,
                includeQa: Boolean,
            ): SharedCompanionPayload = error("Manifest estimation must not export a full payload")
        }
        val share = SyncCoordinatorFactory.createShareCoordinator(
            context,
            tempFolder.newFolder("estimate-share-root"),
            sender.vault,
            sender.reader,
            estimateOnlyCompanion,
            InMemorySecretVaultAdapter(),
            DeviceId("estimate-device"),
        ).also { closeables += it }

        val manifest = share.estimateShareManifest(imported.workId, ShareScopeSelection())

        assertEquals(999L, manifest.companionSizeBytes)
        assertEquals(2, manifest.mapCount)
        assertEquals(1, manifest.qaCount)
        assertEquals(bcBook.length(), manifest.bookSizeBytes)
    }

    @Test
    fun `manifest estimate includes notes bytes while real export populates exact payload size`() = runTest {
        val sender = createPeer("estimate-notes-sender", DeviceId("estimate-notes-device"))
        val bcBook = writeBcBook(tempFolder.newFile("B0099.bcbook"), "B0099", "批注大小估算", "b".repeat(64))
        val imported = sender.vault.ingestStudyPack(bcBook.absolutePath).getOrThrow()
        val anchor = sender.vault.resolveAnchor(imported.workId, ChapterOrdinal(1), BlockId("B01"))
        sender.reader.saveAnnotation(imported.workId, anchor, "YELLOW", "第一条长批注用于验证估算体积")

        val delegate = sender.companion
        var estimateCalls = 0
        val trackedCompanion = object : CompanionEngine by delegate {
            override suspend fun estimateShareCompanionData(
                workId: WorkId,
                includeMaps: Boolean,
                includeQa: Boolean,
            ): CompanionShareEstimate {
                estimateCalls++
                return CompanionShareEstimate(mapCount = 0, qaThreadCount = 0, jsonBytes = 0L)
            }
        }
        val share = SyncCoordinatorFactory.createShareCoordinator(
            context,
            tempFolder.newFolder("estimate-notes-root"),
            sender.vault,
            sender.reader,
            trackedCompanion,
            InMemorySecretVaultAdapter(),
            DeviceId("estimate-notes-device"),
        ).also { closeables += it }

        val notesOnlyEstimate = share.estimateShareManifest(
            imported.workId,
            ShareScopeSelection(includeMaps = false, includeQa = false, includeNotes = true, includeProgress = false),
        )
        assertEquals(1, estimateCalls)
        assertEquals(1, notesOnlyEstimate.noteCount)
        assertTrue("notes-only estimate must report non-zero companionSizeBytes", notesOnlyEstimate.companionSizeBytes > 0L)

        val exported = share.exportOfflinePackage(
            workId = imported.workId,
            selection = ShareScopeSelection(includeMaps = false, includeQa = false, includeNotes = true, includeProgress = false),
            exportAsBcShare = false,
        ).getOrThrow()
        assertEquals("real export must NOT call estimateShareCompanionData", 1, estimateCalls)
        java.util.zip.ZipFile(exported.packageFilePath!!).use { zf ->
            val companionEntryBytes = zf.getInputStream(zf.getEntry("companion.json")).use { it.readBytes() }
            assertEquals(companionEntryBytes.size.toLong(), exported.manifest.companionSizeBytes)
        }
    }

    private fun createPeer(dirName: String, deviceId: DeviceId): PeerHarness {
        val root = tempFolder.newFolder(dirName)
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true).also { closeables += it as Closeable }
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), deviceId, allowInMemory = true,
        ).also { closeables += it as Closeable }
        val ai = AiRuntimeTestFactory.createInMemory(configDir = File(root, "ai"))
        val companion = CompanionEngineFactory.create(
            vault, ai, registry, null, context, root, allowInMemoryDb = true,
        ).also { closeables += it as Closeable }
        val share = SyncCoordinatorFactory.createShareCoordinator(
            context, root, vault, reader, companion, InMemorySecretVaultAdapter(), deviceId,
        ).also { closeables += it }
        return PeerHarness(vault, reader, companion, share)
    }

    private fun writeBcBook(dest: File, uid: String, title: String, bookSourceSha: String, extraChapterText: String = ""): File {
        val chapters = (1..4).map { ord ->
            val n = ord.toString().padStart(2, '0')
            "${n}_ch.md" to "# 第 $ord 章\n\n第 $ord 章测试文本内容。\n${if (ord == 4) extraChapterText else ""}"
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
            title = title,
            author = "作者",
            subjects = listOf("科学"),
            readType = ReadProfileId("science"),
            bookSourceSha256 = BookSourceHash(bookSourceSha),
            clothColor = "#1D334A",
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

    private data class PeerHarness(
        val vault: LibraryVault,
        val reader: ReaderEngine,
        val companion: CompanionEngine,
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
