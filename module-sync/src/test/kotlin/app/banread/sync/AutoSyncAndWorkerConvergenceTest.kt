package app.banread.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.library.LibraryVaultFactory
import app.banread.model.BcBookManifest
import app.banread.model.BlockId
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
import app.banread.model.StateSyncPort
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.ReaderEngineFactory
import app.banread.sync.internal.PendingSyncQueue
import app.banread.sync.internal.SyncConfigStore
import app.banread.sync.internal.SyncPendingWorker
import app.banread.sync.internal.SyncWorkScheduler
import app.banread.sync.internal.WorkManagerSyncScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoSyncAndWorkerConvergenceTest {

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
        SyncCoordinatorFactory.registerBackgroundSyncProvider { null }
        closeables.forEach { runCatching { it.close() } }
        closeables.clear()
    }

    @Test
    fun `WorkManagerSyncScheduler uses APPEND_OR_REPLACE so follow-up enqueue is not dropped while pending`() {
        val scheduler = WorkManagerSyncScheduler(context)
        val wm = WorkManager.getInstance(context)

        scheduler.schedulePendingFlush()
        val firstInfos = wm.getWorkInfosForUniqueWork(WorkManagerSyncScheduler.UNIQUE_WORK_NAME).get()
        assertEquals(1, firstInfos.size)
        assertEquals(WorkInfo.State.ENQUEUED, firstInfos.single().state)
        val firstId = firstInfos.single().id

        scheduler.schedulePendingFlush()
        val secondInfos = wm.getWorkInfosForUniqueWork(WorkManagerSyncScheduler.UNIQUE_WORK_NAME).get()
        assertTrue(
            "APPEND_OR_REPLACE must append or replace instead of keeping only the original work id",
            secondInfos.size >= 2 || secondInfos.single().id != firstId,
        )
    }

    @Test
    fun `scheduleWorkSync is a clean no-op when cloud sync is disabled and coalesces duplicate workIds`() = runTest {
        val root = tempFolder.newFolder("disabled_cloud")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId("dev-disabled"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        val schedulerCalls = AtomicInteger(0)
        val countingScheduler = object : SyncWorkScheduler {
            override fun schedulePendingFlush() {
                schedulerCalls.incrementAndGet()
            }
        }
        val coord = buildWebDavCoord(root, vault, reader, countingScheduler)

        val workId = WorkId("B0001")
        coord.scheduleWorkSync(workId)
        assertEquals(0, coord.listPendingSyncDetails().size)
        assertEquals(0, schedulerCalls.get())

        coord.configureWebDav(WebDavConfig(baseUrl = "https://dav.example.com/banread/"), "secret")
        coord.scheduleWorkSync(workId)
        coord.scheduleWorkSync(workId)
        coord.scheduleWorkSync(workId)

        assertEquals(1, coord.listPendingSyncDetails().size)
        assertEquals(workId, coord.listPendingSyncDetails().single().workId)
        assertEquals(3, schedulerCalls.get())

        coord.disableCloudSync()
        coord.scheduleWorkSync(WorkId("B0002"))
        assertEquals(1, coord.listPendingSyncDetails().size)
        assertEquals(3, schedulerCalls.get())
    }

    @Test
    fun `scheduleWorkSync supports paired-desktop-only mode when cloudBackend is NONE and stops after unpair`() = runTest {
        val root = tempFolder.newFolder("desktop_only_sync")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId("dev-desktop-only"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        val schedulerCalls = AtomicInteger(0)
        val countingScheduler = object : SyncWorkScheduler {
            override fun schedulePendingFlush() {
                schedulerCalls.incrementAndGet()
            }
        }
        val coord = buildWebDavCoord(root, vault, reader, countingScheduler)

        val workId = WorkId("B0003")
        // Neither cloud nor desktop -> no-op.
        coord.scheduleWorkSync(workId)
        assertTrue(coord.listPendingSyncDetails().isEmpty())
        assertEquals(0, schedulerCalls.get())

        // Paired desktop only (cloudBackend == CloudSyncBackend.NONE) -> enqueues and schedules!
        coord.pairDesktopViaQr("bc-pair://v1?base=http://127.0.0.1:8780&token=tok-desktop-only").getOrThrow()
        assertEquals(CloudSyncBackend.NONE, coord.getSyncStatus().cloudBackend)
        coord.scheduleWorkSync(workId)
        assertEquals(1, coord.listPendingSyncDetails().size)
        assertEquals(workId, coord.listPendingSyncDetails().single().workId)
        assertEquals(1, schedulerCalls.get())

        // Unpair with no cloud backend -> returns to clean no-op.
        coord.unpairDesktop()
        coord.scheduleWorkSync(WorkId("B0004"))
        assertEquals(1, coord.listPendingSyncDetails().size)
        assertEquals(1, schedulerCalls.get())
    }

    @Test
    fun `reconcileWork classifies desktop 401 push error as AUTH_ERROR without rescheduling when cloud sync is also enabled`() = runTest {
        val root = tempFolder.newFolder("dual_cloud_desktop_401")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val workId = WorkId("B0005")
        vault.ingestStudyPack(writeBcBook(tempFolder.newFile("B0005.bcbook"), workId.raw).absolutePath).getOrThrow()
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId("dev-dual-401"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        reader.open(workId, ReadingSurfaceMode.REFLOWABLE)

        val desktopServer = TestLoopbackHttpServer { req ->
            if (req.path.contains("/api/mobile/v1/progress/")) {
                TestHttpResponse(401, """{"detail":"unauthorized"}""".toByteArray())
            } else {
                TestHttpResponse(200, "[]".toByteArray())
            }
        }.also { closeables += it }

        val cloudStorage = ConcurrentHashMap<String, ByteArray>()
        val cloudPort = object : StateSyncPort {
            override suspend fun probeConnection(): Result<Unit> = Result.success(Unit)
            override suspend fun putShard(relativePath: String, payload: ByteArray) {
                cloudStorage[relativePath] = payload
            }
            override suspend fun getShard(relativePath: String): ByteArray? = cloudStorage[relativePath]
            override suspend fun listShards(prefix: String): List<String> =
                cloudStorage.keys.filter { it.startsWith(prefix) }
        }
        val schedulerCalls = AtomicInteger(0)
        val countingScheduler = object : SyncWorkScheduler {
            override fun schedulePendingFlush() {
                schedulerCalls.incrementAndGet()
            }
        }
        val syncDir = File(root, "sync_test").apply { mkdirs() }
        val coord = DefaultSyncCoordinator(
            filesRoot = root,
            libraryVault = vault,
            readerEngine = reader,
            companionEngineProvider = { null },
            secretVault = InMemorySecretVaultAdapter(),
            desktopBridge = HttpDesktopGatewayAdapter(),
            configStore = SyncConfigStore(File(syncDir, "sync_config.json"), DeviceId("test-phone")),
            pendingQueue = PendingSyncQueue(File(syncDir, "pending_ops.json")),
            workScheduler = countingScheduler,
            customStateSyncPort = cloudPort,
        )
        coord.pairDesktopViaQr("bc-pair://v1?base=${desktopServer.baseUrl}&token=bad-tok").getOrThrow()

        // Cloud succeeds so reconcileWork returns success, while desktop 401 records AUTH_ERROR without re-scheduling.
        val res = coord.reconcileWork(workId)
        assertTrue(res.isSuccess)
        assertEquals(0, schedulerCalls.get())
        val pending = coord.listPendingSyncDetails()
        assertEquals(1, pending.size)
        assertEquals(workId, pending.single().workId)
        assertEquals(SyncErrorCategory.AUTH_ERROR, pending.single().errorCategory)
    }

    @Test
    fun `P1 dual-target worker and retryPendingOp retain desktop 401 AUTH_ERROR while completing cloud merge and recover after re-pair`() = runTest {
        val root = tempFolder.newFolder("dual_target_worker_lifecycle")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val workId = WorkId("B0006")
        vault.ingestStudyPack(writeBcBook(tempFolder.newFile("B0006.bcbook"), workId.raw).absolutePath).getOrThrow()
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId("dev-dual-worker"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        reader.open(workId, ReadingSurfaceMode.REFLOWABLE)
        reader.saveAnnotation(workId, vault.resolveAnchor(workId, ChapterOrdinal(1), BlockId("B01")), "YELLOW", "本地笔记")

        // Healthy WebDAV server seeded with a remote note from another device.
        val davHits = AtomicInteger(0)
        val cloudObjects = ConcurrentHashMap<String, ByteArray>()
        val remoteCloudNote = NoteLogEntry(
            noteId = "cloud_remote_note_1",
            workId = workId,
            deviceId = DeviceId("cloud-tablet"),
            anchor = vault.resolveAnchor(workId, ChapterOrdinal(1), BlockId("B01")),
            colorToken = "GREEN",
            comment = "云端远端批注",
            updatedAtEpochMs = 9_000L,
        )
        cloudObjects["notes/${workId.raw}/cloud-tablet.jsonl"] =
            (json.encodeToString(NoteLogEntry.serializer(), remoteCloudNote) + "\n").toByteArray(Charsets.UTF_8)

        val davServer = TestLoopbackHttpServer { req ->
            davHits.incrementAndGet()
            val rel = req.path.removePrefix("/dav").trim('/')
            when (req.method) {
                "MKCOL" -> TestHttpResponse(201)
                "PUT" -> {
                    cloudObjects[rel] = req.bodyBytes
                    TestHttpResponse(201)
                }
                "GET" -> cloudObjects[rel]?.let { TestHttpResponse(200, it) } ?: TestHttpResponse(404)
                "PROPFIND" -> {
                    val prefix = rel.trimEnd('/') + "/"
                    val matches = cloudObjects.keys.filter { it.startsWith(prefix) }.sorted()
                    if (matches.isEmpty()) {
                        TestHttpResponse(404)
                    } else {
                        val entriesXml = matches.joinToString("") { k -> "<d:response><d:href>/dav/$k</d:href></d:response>" }
                        val xml = """<?xml version="1.0" encoding="utf-8"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/dav/$prefix</d:href></d:response>$entriesXml</d:multistatus>"""
                        TestHttpResponse(207, xml.toByteArray(Charsets.UTF_8), mapOf("Content-Type" to "application/xml; charset=utf-8"))
                    }
                }
                else -> TestHttpResponse(405)
            }
        }.also { closeables += it }

        // Paired desktop server returning 401 on pushProgressShard initially, then 200 after re-pair.
        val desktopStatus = AtomicInteger(401)
        val desktopHits = AtomicInteger(0)
        val desktopServer = TestLoopbackHttpServer { req ->
            desktopHits.incrementAndGet()
            if (req.path.contains("/api/mobile/v1/progress/") && desktopStatus.get() != 200) {
                TestHttpResponse(desktopStatus.get(), """{"detail":"unauthorized"}""".toByteArray())
            } else if (req.path.contains("/api/mobile/v1/progress/")) {
                TestHttpResponse(200, if (req.method == "GET") "[]".toByteArray() else "{}".toByteArray())
            } else {
                TestHttpResponse(200, "{}".toByteArray())
            }
        }.also { closeables += it }

        val syncDir = File(root, "sync_test").apply { mkdirs() }
        val coord = DefaultSyncCoordinator(
            filesRoot = root,
            libraryVault = vault,
            readerEngine = reader,
            companionEngineProvider = { null },
            secretVault = InMemorySecretVaultAdapter(),
            desktopBridge = HttpDesktopGatewayAdapter(),
            configStore = SyncConfigStore(File(syncDir, "sync_config.json"), DeviceId("test-dual-worker")),
            pendingQueue = PendingSyncQueue(File(syncDir, "pending_ops.json")),
            workScheduler = WorkManagerSyncScheduler(context),
            customStateSyncPort = null,
        )
        coord.configureWebDav(WebDavConfig(baseUrl = "${davServer.baseUrl}/dav/", username = "alice"), "cloud-pass")
        coord.pairDesktopViaQr("bc-pair://v1?base=${desktopServer.baseUrl}&token=bad-desktop-tok").getOrThrow()
        SyncCoordinatorFactory.registerBackgroundSyncProvider { coord }

        coord.scheduleWorkSync(workId)

        // 1 & 2: Worker attempt 0 returns failure() and retains op with AUTH_ERROR (not deleted as drained!).
        val worker1 = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(0).build()
        assertEquals(ListenableWorker.Result.failure(), worker1.doWork())

        val pendingAfterW1 = coord.listPendingSyncDetails()
        assertEquals(1, pendingAfterW1.size)
        val opId = pendingAfterW1.single().id
        assertEquals(SyncErrorCategory.AUTH_ERROR, pendingAfterW1.single().errorCategory)

        // 3: Healthy cloud note merge still completed despite desktop 401.
        val localNotes = reader.listNoteLogEntries(workId, includeDeleted = false)
        assertTrue(localNotes.any { it.noteId == "cloud_remote_note_1" && it.comment == "云端远端批注" })

        // 4: Second worker run skips AUTH_ERROR op cleanly without hitting WebDAV or desktop again.
        val davHitsAfterW1 = davHits.get()
        val desktopHitsAfterW1 = desktopHits.get()
        val worker2 = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(0).build()
        assertEquals(ListenableWorker.Result.failure(), worker2.doWork())
        assertEquals(davHitsAfterW1, davHits.get())
        assertEquals(desktopHitsAfterW1, desktopHits.get())

        // 5: Manual retryPendingOp while desktop still returns 401 returns failure and keeps AUTH_ERROR op.
        val retryRes = coord.retryPendingOp(opId)
        assertTrue(retryRes.isFailure)
        assertEquals(1, coord.listPendingSyncDetails().size)
        assertEquals(SyncErrorCategory.AUTH_ERROR, coord.listPendingSyncDetails().single().errorCategory)

        // 6: Re-pair with valid desktop token clears AUTH_ERROR and next worker drains cleanly.
        desktopStatus.set(200)
        coord.pairDesktopViaQr("bc-pair://v1?base=${desktopServer.baseUrl}&token=good-desktop-tok").getOrThrow()
        assertEquals(SyncErrorCategory.NONE, coord.listPendingSyncDetails().single().errorCategory)

        val workerRecovered = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(0).build()
        assertEquals(ListenableWorker.Result.success(), workerRecovered.doWork())
        assertTrue(coord.listPendingSyncDetails().isEmpty())
    }

    @Test
    fun `P2-3 scheduleWorkSync ignores stale desktopBaseUrl without desktopPairedAtMs and missing desktop token`() = runTest {
        val root = tempFolder.newFolder("stale_desktop_guard")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId("dev-stale-guard"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        val schedulerCalls = AtomicInteger(0)
        val countingScheduler = object : SyncWorkScheduler {
            override fun schedulePendingFlush() {
                schedulerCalls.incrementAndGet()
            }
        }
        val secretVault = InMemorySecretVaultAdapter()
        val syncDir = File(root, "sync_test").apply { mkdirs() }
        val configStore = SyncConfigStore(File(syncDir, "sync_config.json"), DeviceId("dev-stale-guard"))
        val pendingQueue = PendingSyncQueue(File(syncDir, "pending_ops.json"))
        val coord = DefaultSyncCoordinator(
            filesRoot = root,
            libraryVault = vault,
            readerEngine = reader,
            companionEngineProvider = { null },
            secretVault = secretVault,
            desktopBridge = InMemoryDesktopGatewayAdapter(),
            configStore = configStore,
            pendingQueue = pendingQueue,
            workScheduler = countingScheduler,
            customStateSyncPort = null,
        )

        // Case 1: Stale desktopBaseUrl with desktopPairedAtMs == null -> no-op.
        configStore.update { it.copy(desktopBaseUrl = "http://127.0.0.1:8780", desktopPairedAtMs = null) }
        coord.scheduleWorkSync(WorkId("B0007"))
        assertTrue(coord.listPendingSyncDetails().isEmpty())
        assertEquals(0, schedulerCalls.get())

        // Case 2: Valid pair -> works; then delete secret token & refresh getSyncStatus -> returns to no-op.
        coord.pairDesktopViaQr("bc-pair://v1?base=http://127.0.0.1:8780&token=tok-guard").getOrThrow()
        coord.scheduleWorkSync(WorkId("B0007"))
        assertEquals(1, coord.listPendingSyncDetails().size)
        assertEquals(1, schedulerCalls.get())

        coord.clearPendingQueue()
        secretVault.deleteSecret(SyncConfigStore.ALIAS_DESKTOP_TOKEN)
        assertFalse(coord.getSyncStatus().desktop.isPaired)

        coord.scheduleWorkSync(WorkId("B0008"))
        assertTrue(coord.listPendingSyncDetails().isEmpty())
        assertEquals(1, schedulerCalls.get())
    }

    @Test
    fun `SyncPendingWorker stops immediately on HTTP 401 and 403, skips server on rerun, and recovers after credential update`() = runTest {
        val authStatusCode = AtomicInteger(401)
        val davHits = AtomicInteger(0)
        val stored = ConcurrentHashMap<String, ByteArray>()
        val server = TestLoopbackHttpServer { req ->
            davHits.incrementAndGet()
            val code = authStatusCode.get()
            if (code == 401 || code == 403) {
                return@TestLoopbackHttpServer TestHttpResponse(code)
            }
            val rel = req.path.removePrefix("/dav").trim('/')
            when (req.method) {
                "MKCOL" -> TestHttpResponse(201)
                "PUT" -> {
                    stored[rel] = req.bodyBytes
                    TestHttpResponse(201)
                }
                "PROPFIND" -> TestHttpResponse(404)
                else -> TestHttpResponse(200, stored[rel] ?: ByteArray(0))
            }
        }.also { closeables += it }

        val workId = WorkId("B0101")
        val root = tempFolder.newFolder("auth_401_phone")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        vault.ingestStudyPack(writeBcBook(tempFolder.newFile("B0101.bcbook"), workId.raw).absolutePath).getOrThrow()
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId("auth-phone"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        reader.open(workId, ReadingSurfaceMode.REFLOWABLE)
        reader.saveAnnotation(workId, vault.resolveAnchor(workId, ChapterOrdinal(1), BlockId("B01")), "YELLOW", "鉴权测试笔记")

        val coord = buildWebDavCoord(root, vault, reader)
        coord.configureWebDav(
            WebDavConfig(baseUrl = "${server.baseUrl}/dav/", username = "alice"),
            rawSecret = "bad-pass",
        )
        coord.scheduleWorkSync(workId)
        SyncCoordinatorFactory.registerBackgroundSyncProvider { coord }

        // HTTP 401 on attempt 0 -> Result.failure() immediately (no Result.retry() loop).
        val worker401 = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(0).build()
        assertEquals(ListenableWorker.Result.failure(), worker401.doWork())

        val details401 = coord.listPendingSyncDetails()
        assertEquals(1, details401.size)
        assertEquals(SyncErrorCategory.AUTH_ERROR, details401.single().errorCategory)
        assertEquals(1, details401.single().retryCount)

        // Subsequent background worker run skips AUTH_ERROR without hitting server.
        val hitsBeforeSkip = davHits.get()
        val workerSkipped = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(0).build()
        assertEquals(ListenableWorker.Result.failure(), workerSkipped.doWork())
        assertEquals(hitsBeforeSkip, davHits.get())
        assertEquals(1, coord.listPendingSyncDetails().single().retryCount)

        // Repeated local edits while AUTH_ERROR do not unblock or lose AUTH_ERROR state.
        coord.scheduleWorkSync(workId)
        assertEquals(SyncErrorCategory.AUTH_ERROR, coord.listPendingSyncDetails().single().errorCategory)

        // Also verify HTTP 403 via manual retry clears/records AUTH_ERROR cleanly.
        authStatusCode.set(403)
        assertTrue(coord.retryPendingOp(details401.single().id).isFailure)
        assertEquals(SyncErrorCategory.AUTH_ERROR, coord.listPendingSyncDetails().single().errorCategory)
        val worker403 = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(0).build()
        assertEquals(ListenableWorker.Result.failure(), worker403.doWork())

        // Updating credentials unblocks AUTH_ERROR so background worker drains cleanly.
        authStatusCode.set(200)
        coord.configureWebDav(
            WebDavConfig(baseUrl = "${server.baseUrl}/dav/", username = "alice"),
            rawSecret = "good-pass",
        )
        assertEquals(SyncErrorCategory.NONE, coord.listPendingSyncDetails().single().errorCategory)

        val workerRecovered = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(0).build()
        assertEquals(ListenableWorker.Result.success(), workerRecovered.doWork())
        assertTrue(coord.listPendingSyncDetails().isEmpty())
    }

    @Test
    fun `SyncPendingWorker retries transient failures up to MAX_RETRY_ATTEMPTS and handles mixed queues`() = runTest {
        val codeByWork = ConcurrentHashMap<String, Int>()
        val hitsByWork = ConcurrentHashMap<String, AtomicInteger>()
        val stored = ConcurrentHashMap<String, ByteArray>()
        val server = TestLoopbackHttpServer { req ->
            val rel = req.path.removePrefix("/dav").trim('/')
            val workKey = when {
                "B0201" in rel -> "B0201"
                "B0202" in rel -> "B0202"
                else -> "OTHER"
            }
            hitsByWork.computeIfAbsent(workKey) { AtomicInteger(0) }.incrementAndGet()
            val status = codeByWork[workKey] ?: 200
            if (status >= 400 && status != 404) {
                return@TestLoopbackHttpServer TestHttpResponse(status)
            }
            when (req.method) {
                "MKCOL" -> TestHttpResponse(201)
                "PUT" -> {
                    stored[rel] = req.bodyBytes
                    TestHttpResponse(201)
                }
                "PROPFIND" -> TestHttpResponse(404)
                else -> TestHttpResponse(200, stored[rel] ?: ByteArray(0))
            }
        }.also { closeables += it }

        val wAuth = WorkId("B0201")
        val wTransient = WorkId("B0202")
        val root = tempFolder.newFolder("mixed_queue_phone")
        val vault = LibraryVaultFactory.create(context, root, registry, allowInMemory = true)
            .also { closeables += it as Closeable }
        vault.ingestStudyPack(writeBcBook(tempFolder.newFile("B0201.bcbook"), wAuth.raw).absolutePath).getOrThrow()
        vault.ingestStudyPack(writeBcBook(tempFolder.newFile("B0202.bcbook"), wTransient.raw).absolutePath).getOrThrow()
        val reader = ReaderEngineFactory.create(
            context, root, vault, NoOpRenderer(), DeviceId("mixed-phone"), allowInMemory = true,
        ).also { closeables += it as Closeable }
        reader.open(wAuth, ReadingSurfaceMode.REFLOWABLE)
        reader.open(wTransient, ReadingSurfaceMode.REFLOWABLE)

        val coord = buildWebDavCoord(root, vault, reader)
        coord.configureWebDav(
            WebDavConfig(baseUrl = "${server.baseUrl}/dav/", username = "alice"),
            rawSecret = "pass",
        )
        SyncCoordinatorFactory.registerBackgroundSyncProvider { coord }

        // Transient 503 on wTransient only -> retries while runAttemptCount < MAX_RETRY_ATTEMPTS, fails at cap.
        codeByWork[wTransient.raw] = 503
        coord.scheduleWorkSync(wTransient)

        val retryAttempt0 = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(0).build()
        assertEquals(ListenableWorker.Result.retry(), retryAttempt0.doWork())

        val retryAttempt4 = TestListenableWorkerBuilder<SyncPendingWorker>(context)
            .setRunAttemptCount(SyncPendingWorker.MAX_RETRY_ATTEMPTS - 1)
            .build()
        assertEquals(ListenableWorker.Result.retry(), retryAttempt4.doWork())

        val cappedAttempt5 = TestListenableWorkerBuilder<SyncPendingWorker>(context)
            .setRunAttemptCount(SyncPendingWorker.MAX_RETRY_ATTEMPTS)
            .build()
        assertEquals(ListenableWorker.Result.failure(), cappedAttempt5.doWork())
        assertEquals(1, coord.listPendingSyncDetails().size)

        // Add auth-blocked wAuth (401) -> mixed queue retries transient wTransient, skips wAuth on rerun, then stops when wTransient drains.
        codeByWork[wAuth.raw] = 401
        coord.scheduleWorkSync(wAuth)

        val mixedAttempt0 = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(0).build()
        assertEquals(ListenableWorker.Result.retry(), mixedAttempt0.doWork())

        val authHitsBeforeSecondRun = hitsByWork[wAuth.raw]?.get() ?: 0
        val mixedAttempt1 = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(1).build()
        assertEquals(ListenableWorker.Result.retry(), mixedAttempt1.doWork())
        assertEquals(
            "Auth-blocked item must be skipped while transient item retries in mixed queue",
            authHitsBeforeSecondRun,
            hitsByWork[wAuth.raw]?.get() ?: 0,
        )

        // Transient recovers -> wTransient drains, leaving only wAuth -> Result.failure() immediately.
        codeByWork[wTransient.raw] = 200
        val mixedAfterTransientHeal = TestListenableWorkerBuilder<SyncPendingWorker>(context).setRunAttemptCount(1).build()
        assertEquals(ListenableWorker.Result.failure(), mixedAfterTransientHeal.doWork())

        val remaining = coord.listPendingSyncDetails()
        assertEquals(1, remaining.size)
        assertEquals(wAuth, remaining.single().workId)
        assertEquals(SyncErrorCategory.AUTH_ERROR, remaining.single().errorCategory)
    }

    private fun buildWebDavCoord(
        root: File,
        vault: app.banread.model.LibraryVault,
        reader: app.banread.model.ReaderEngine,
        scheduler: SyncWorkScheduler = WorkManagerSyncScheduler(context),
    ): DefaultSyncCoordinator {
        val syncDir = File(root, "sync_test").apply { mkdirs() }
        val configStore = SyncConfigStore(File(syncDir, "sync_config.json"), DeviceId("test-phone"))
        val pendingQueue = PendingSyncQueue(File(syncDir, "pending_ops.json"))
        return DefaultSyncCoordinator(
            filesRoot = root,
            libraryVault = vault,
            readerEngine = reader,
            companionEngineProvider = { null },
            secretVault = InMemorySecretVaultAdapter(),
            desktopBridge = InMemoryDesktopGatewayAdapter(),
            configStore = configStore,
            pendingQueue = pendingQueue,
            workScheduler = scheduler,
            customStateSyncPort = null,
        )
    }

    private fun writeBcBook(dest: File, uid: String): File {
        val text = "# 第 1 章\n\n测试正文。\n"
        val entry = LogicalChapterEntry(
            ordinal = ChapterOrdinal(1),
            n = "01",
            title = "第 1 章",
            chapterRole = ChapterRole.BODY,
            merged = false,
            sourceFiles = listOf("01_ch.md"),
            chapterContentSha256 = ChapterContentHash(sha256Hex(text.toByteArray())),
            chars = text.length,
        )
        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId(uid),
            title = "同步测试 $uid",
            author = "作者",
            subjects = listOf("文学"),
            readType = ReadProfileId("literature"),
            bookSourceSha256 = BookSourceHash(sha256Hex(uid.toByteArray())),
            clothColor = "#2C4056",
            logicalChapters = listOf(entry),
        )
        ZipOutputStream(FileOutputStream(dest)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("md/01_ch.md"))
            zos.write(text.toByteArray())
            zos.closeEntry()
        }
        return dest
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class NoOpRenderer : BookRendererPort {
        override val locationEvents: Flow<ReadingAnchor> = MutableSharedFlow()
        override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) = Unit
        override suspend fun navigate(anchor: ReadingAnchor) = Unit
        override suspend fun updateStyles(cssPayload: String) = Unit
        override suspend fun renderDecorations(annotations: List<NoteLogEntry>) = Unit
    }
}
