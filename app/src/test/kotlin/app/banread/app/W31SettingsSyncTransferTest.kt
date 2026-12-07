package app.banread.app

import app.banread.ai.AiRuntimeFactory
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.settings.CloudSyncCategory
import app.banread.app.ui.settings.CloudTestBannerState
import app.banread.app.ui.settings.SettingsViewModel
import app.banread.app.ui.settings.StorageCleanKind
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionCacheStats
import app.banread.model.DesktopBookSummary
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.ImportedWork
import app.banread.model.ReadProfileId
import app.banread.model.ReadingAnchor
import app.banread.model.SharedCompanionArtifact
import app.banread.model.SharedQaTurn
import app.banread.model.StateSyncPort
import app.banread.model.TextAlignment
import app.banread.model.TextQuote
import app.banread.model.ThinkingLevel
import app.banread.model.WorkId
import app.banread.sync.InMemoryDesktopGatewayAdapter
import app.banread.sync.InMemoryStateSyncAdapter
import app.banread.sync.ShareChannel
import app.banread.sync.ShareManifest
import app.banread.sync.SyncCoordinatorFactory
import app.banread.sync.SyncErrorCategory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class W31SettingsSyncTransferTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `device name, keepScreenOn, defaultAlignment, and font selection persist and propagate`() = runTest {
        val prefs = InMemoryAppPreferencesStore()
        val filesRoot = tempFolder.newFolder("w31_prefs_root")
        val syncCoord = SyncCoordinatorFactory.createForTest(
            filesRoot = filesRoot,
            libraryVault = FakeLibraryVault(),
            readerEngine = FakeReaderEngine(),
            companionEngine = null,
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("android-raw-id"),
            desktopBridge = InMemoryDesktopGatewayAdapter(),
            ioDispatcher = mainRule.dispatcher,
        )
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = prefs,
            syncCoordinator = syncCoord,
            filesRoot = filesRoot,
            ioDispatcher = mainRule.dispatcher,
        )
        advanceUntilIdle()

        vm.updateDeviceName("Boox Leaf3")
        vm.toggleKeepScreenOn(true)
        vm.setDefaultAlignment(TextAlignment.LEFT)
        vm.selectDefaultFont("", "系统默认")
        advanceUntilIdle()

        assertEquals("Boox Leaf3", prefs.state.value.deviceName)
        assertEquals("Boox Leaf3", syncCoord.getSyncStatus().deviceName)
        assertTrue(vm.uiState.value.keepScreenOn)
        assertEquals(TextAlignment.LEFT, vm.uiState.value.defaultAlignment)
        assertEquals("", vm.uiState.value.defaultFontFamily)
    }

    @Test
    fun `byok editor full-page switches persist default companion and vision roles`() = runTest {
        val runtime = AiRuntimeFactory.createInMemory()
        val vm = SettingsViewModel(
            aiRuntime = runtime,
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            ioDispatcher = mainRule.dispatcher,
        )

        vm.openAddByokDialog()
        vm.applyPreset("gemini")
        vm.updateEditorApiKey("AIzaTest123456")
        vm.updateEditorDisplayName("Gemini Pro 视觉")
        vm.updateEditorThinkingLevel(ThinkingLevel.MEDIUM)
        vm.updateEditorDefaultCompanion(true)
        vm.updateEditorDefaultVision(true)
        vm.saveByokEditor()
        advanceUntilIdle()

        val saved = vm.uiState.value.providers.single()
        assertTrue(saved.isDefaultCompanion)
        assertTrue(saved.isDefaultVision)
        assertTrue(saved.capabilities.supportsVision)
        assertFalse(vm.uiState.value.editor.isOpen)

        vm.openEditByokDialog(saved)
        assertTrue(vm.uiState.value.editor.isDefaultCompanion)
        assertTrue(vm.uiState.value.editor.isDefaultVision)
        vm.updateEditorSupportsVision(false)
        assertFalse(vm.uiState.value.editor.isDefaultVision)
    }

    @Test
    fun `storage stats measure categories accurately and cleans compiled, L3 unpinned, and temp safely`() = runTest {
        val filesRoot = tempFolder.newFolder("w31_storage")
        File(filesRoot, "books/B0001.epub").apply { parentFile?.mkdirs(); writeBytes(ByteArray(2048)) }
        File(filesRoot, "compiled/B0001/OEBPS/ch_01.xhtml").apply { parentFile?.mkdirs(); writeBytes(ByteArray(4096)) }
        File(filesRoot, "tmp/scratch.dat").apply { parentFile?.mkdirs(); writeBytes(ByteArray(512)) }
        File(filesRoot, "sync/downloads/B0001.bcbook.part").apply { parentFile?.mkdirs(); writeBytes(ByteArray(512)) }
        File(filesRoot, "share_exports/old.bcnote").apply { parentFile?.mkdirs(); writeBytes(ByteArray(256)) }

        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("B0001", "存储测试"))
        }
        val companion = FakeCompanionEngine(loadTestProfileRegistry()).apply {
            l3Stats = CompanionCacheStats(pinnedCount = 2, pinnedBytes = 1024L, unpinnedBytes = 3072L)
            clearedUnpinnedCache = 3
        }
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            libraryVault = vault,
            companionEngine = companion,
            filesRoot = filesRoot,
            ioDispatcher = mainRule.dispatcher,
        )
        advanceUntilIdle()

        val initial = vm.uiState.value.storageStats
        assertEquals(1, initial.booksCount)
        assertEquals(2048L, initial.originalBooksBytes)
        assertEquals(4096L, initial.compiledCacheBytes)
        assertEquals(2, initial.l3PinnedCount)
        assertEquals(1024L, initial.l3PinnedBytes)
        assertEquals(3072L, initial.l3UnpinnedBytes)
        assertEquals(1280L, initial.tempResidualBytes)

        vm.cleanStorage(StorageCleanKind.COMPILED)
        vm.cleanStorage(StorageCleanKind.L3_UNPINNED)
        vm.cleanStorage(StorageCleanKind.TEMP_RESIDUALS)
        advanceUntilIdle()

        val after = vm.uiState.value.storageStats
        assertEquals(2048L, after.originalBooksBytes)
        assertTrue(File(filesRoot, "books/B0001.epub").isFile)
        assertEquals(0L, after.compiledCacheBytes)
        assertEquals(1024L, after.l3PinnedBytes)
        assertEquals(0L, after.l3UnpinnedBytes)
        assertEquals(1, companion.clearAllUnpinnedCalls)
        assertEquals(0L, after.tempResidualBytes)
    }

    @Test
    fun `cloud probeConnection reports success and classifies auth errors and pending queue retries`() = runTest {
        val filesRoot = tempFolder.newFolder("w31_cloud_probe")
        var failAuth = false
        val probeAdapter = object : StateSyncPort {
            val delegate = InMemoryStateSyncAdapter()
            override suspend fun probeConnection(): Result<Unit> =
                if (failAuth) {
                    Result.failure(AppFailureException(AppFailure.NetworkOrSyncConflict("WebDAV HTTP 401: Unauthorized")))
                } else {
                    Result.success(Unit)
                }
            override suspend fun putShard(relativePath: String, contentBytes: ByteArray) {
                if (failAuth) throw AppFailureException(AppFailure.NetworkOrSyncConflict("WebDAV HTTP 401"))
                delegate.putShard(relativePath, contentBytes)
            }
            override suspend fun listShards(prefix: String): List<String> =
                if (failAuth) throw AppFailureException(AppFailure.NetworkOrSyncConflict("WebDAV HTTP 401")) else delegate.listShards(prefix)
            override suspend fun getShard(relativePath: String): ByteArray? =
                if (failAuth) throw AppFailureException(AppFailure.NetworkOrSyncConflict("WebDAV HTTP 401")) else delegate.getShard(relativePath)
        }
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("B0001", "分片对账书"))
        }
        val syncCoord = SyncCoordinatorFactory.createForTest(
            filesRoot = filesRoot,
            libraryVault = vault,
            readerEngine = FakeReaderEngine(),
            companionEngine = null,
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("probe-phone"),
            desktopBridge = InMemoryDesktopGatewayAdapter(),
            stateSyncPort = probeAdapter,
            ioDispatcher = mainRule.dispatcher,
        )
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = syncCoord,
            libraryVault = vault,
            filesRoot = filesRoot,
            ioDispatcher = mainRule.dispatcher,
        )
        advanceUntilIdle()

        vm.selectCloudCategory(CloudSyncCategory.WEBDAV)
        vm.updateCloudConfigFields {
            it.copy(
                webDavUrlInput = "https://dav.example.com/banread/",
                webDavUserInput = "alice",
                webDavSecretInput = "pass-123",
            )
        }
        vm.testCloudConnection()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopSync.cloudTestState is CloudTestBannerState.Success)

        failAuth = true
        vm.testCloudConnection()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopSync.cloudTestState is CloudTestBannerState.AuthFailed)

        syncCoord.reconcileWork(WorkId("B0001"))
        vm.refreshPendingSyncDetails()
        advanceUntilIdle()
        val details = vm.uiState.value.desktopSync.pendingSyncDetails
        assertEquals(1, details.size)
        assertEquals(SyncErrorCategory.AUTH_ERROR, details.single().errorCategory)

        failAuth = false
        vm.retryPendingSyncOp(details.single().id)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopSync.pendingSyncDetails.isEmpty())
        assertEquals(0, vm.uiState.value.syncStatus?.pendingOpCount)
    }

    @Test
    fun `transfer hub hides R2 until configured, filters body via ContentScopeChips, and optionally imports progress`() = runTest {
        val filesRoot = tempFolder.newFolder("w31_share")
        val bookFile = tempFolder.newFile("B0001.bcbook").also { f ->
            ZipOutputStream(FileOutputStream(f)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write("""{"title":"分享测试书","book_source_sha256":"${"b".repeat(64)}"}""".toByteArray())
                zos.closeEntry()
            }
        }
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(
                sampleWorkSummary("B0001", "分享测试书", format = "BCBOOK")
                    .copy(bookSourceSha256 = "b".repeat(64)),
            )
        }
        val fakeVaultWithFile = object : app.banread.model.LibraryVault by vault {
            override suspend fun resolveOriginalBookFile(workId: WorkId): File? =
                if (workId.raw == "B0001") bookFile else null
        }
        val reader = FakeReaderEngine()
        val companion = FakeCompanionEngine(loadTestProfileRegistry())
        val secretVault = InMemorySecretVaultAdapter()
        val syncCoord = SyncCoordinatorFactory.createForTest(
            filesRoot = filesRoot,
            libraryVault = fakeVaultWithFile,
            readerEngine = reader,
            companionEngine = companion,
            secretVault = secretVault,
            deviceId = DeviceId("share-phone"),
            desktopBridge = InMemoryDesktopGatewayAdapter(),
            ioDispatcher = mainRule.dispatcher,
        )
        val shareCoord = SyncCoordinatorFactory.createShareCoordinator(
            context = null,
            filesRoot = filesRoot,
            libraryVault = fakeVaultWithFile,
            readerEngine = reader,
            companionEngine = companion,
            secretVault = secretVault,
            deviceId = DeviceId("share-phone"),
            syncCoordinator = syncCoord,
            ioDispatcher = mainRule.dispatcher,
        )
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = syncCoord,
            shareCoordinator = shareCoord,
            libraryVault = fakeVaultWithFile,
            readerEngine = reader,
            filesRoot = filesRoot,
            ioDispatcher = mainRule.dispatcher,
        )
        advanceUntilIdle()

        vm.openShareSendDialog()
        advanceUntilIdle()
        assertEquals(ShareChannel.LAN_DIRECT, vm.uiState.value.shareSend.channel)
        assertNull(vm.uiState.value.syncStatus?.r2RelayConfig)

        vm.updateShareSendOptions {
            it.copy(r2RelayUrlInput = "https://relay.example.com", r2RelayTokenInput = "tok-r2")
        }
        vm.configureCustomR2Relay()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.syncStatus?.r2RelayConfig)

        vm.clearCustomR2Relay()
        advanceUntilIdle()
        assertNull(vm.uiState.value.syncStatus?.r2RelayConfig)

        vm.toggleSendIncludeBody()
        assertTrue(vm.uiState.value.shareSend.includeBody)
        vm.exportOfflinePackageNow()
        advanceUntilIdle()
        val bcSharePath = vm.uiState.value.shareSend.exportedPackagePath!!
        assertTrue(bcSharePath.endsWith(".bcshare"))

        vm.openShareReceiveDialog(bcSharePath)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.shareReceive.preview)
        assertTrue(vm.uiState.value.shareReceive.importProgress)
        vm.confirmIncomingShareImport()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.shareReceive.isOpen)
    }

    @Test
    fun `desktop updateDesktopCompanionCache preserves local progress and notes and handles empty outbox`() = runTest {
        val workId = WorkId("B_DESK")
        val filesRoot = tempFolder.newFolder("w31_desktop_seam")
        val bcbookFile = tempFolder.newFile("B_DESK.bcbook").also { f ->
            ZipOutputStream(FileOutputStream(f)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write("""{"title":"桌面更新测试","book_source_sha256":"${"c".repeat(64)}"}""".toByteArray())
                zos.closeEntry()
            }
        }
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "桌面更新测试", format = "BCBOOK"))
            ingestPackHandler = { _ ->
                Result.success(
                    ImportedWork(
                        workId = workId,
                        title = "桌面更新测试",
                        author = "作者",
                        readProfileId = ReadProfileId("history"),
                        literatureSubKind = null,
                        clothColor = "#1E3A36",
                        supportedModes = emptySet(),
                    ),
                )
            }
        }
        val reader = FakeReaderEngine()
        val anchor = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(5),
            href = "OEBPS/ch_05.xhtml",
            progression = 0.5f,
            totalProgression = 0.4f,
            cfi = "epubcfi(/6/10!/4/2)",
            textQuote = TextQuote("测试划线", "", ""),
            blockId = BlockId("B05"),
        )
        reader.saveAnnotation(workId, anchor, "YELLOW", "本地笔记")
        reader.persistedProgressByWork[workId.raw] = DeviceProgressShard(
            workId = workId,
            deviceId = DeviceId("local-phone"),
            deviceName = "Boox Leaf3",
            cursor = anchor,
            updatedAtEpochMs = 5_000L,
        )

        val gw = InMemoryDesktopGatewayAdapter(expectedToken = "tok-desk").apply {
            catalog += DesktopBookSummary(
                uid = workId,
                title = "桌面更新测试",
                author = "作者",
                readType = ReadProfileId("history"),
                clothColor = "#1E3A36",
                logicalChapterCount = 5,
                hasCompanionCache = true,
                canonicalVersion = 2,
            )
            bundlesByWorkId[workId.raw] = bcbookFile.readBytes()
        }
        val syncCoord = SyncCoordinatorFactory.createForTest(
            filesRoot = filesRoot,
            libraryVault = vault,
            readerEngine = reader,
            companionEngine = FakeCompanionEngine(loadTestProfileRegistry()),
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("local-phone"),
            desktopBridge = gw,
            ioDispatcher = mainRule.dispatcher,
        )
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = syncCoord,
            libraryVault = vault,
            readerEngine = reader,
            filesRoot = filesRoot,
            ioDispatcher = mainRule.dispatcher,
        )
        vm.updatePairUriInput("bc-pair://v1?base=http://127.0.0.1:8780&token=tok-desk")
        vm.pairDesktop()
        advanceUntilIdle()

        vm.refreshDesktopOutboxPreview()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopSync.outboxTickets.isEmpty())

        vm.updateDesktopCompanionCache(workId)
        advanceUntilIdle()
        assertFalse(workId in vm.uiState.value.desktopSync.updatingCacheWorkIds)
        assertEquals(1, reader.listNoteLogEntries(workId, includeDeleted = false).size)
        assertEquals(anchor, reader.snapshotProgress(workId)?.cursor)
    }

    @Test
    fun `cloud sync resets test banner on edit, classifies TIMEOUT queue errors, clears queue, and formats banner with friendly deviceName`() = runTest {
        val workId = WorkId("B_CLOUD")
        val filesRoot = tempFolder.newFolder("w31_cloud_seam")
        val delegate = InMemoryStateSyncAdapter()
        var mode = "ok"
        val port = object : StateSyncPort {
            override suspend fun probeConnection(): Result<Unit> = when (mode) {
                "timeout" -> Result.failure(AppFailureException(AppFailure.NetworkOrSyncConflict("SocketTimeoutException: timeout")))
                "auth" -> Result.failure(AppFailureException(AppFailure.NetworkOrSyncConflict("HTTP 403 Forbidden")))
                else -> Result.success(Unit)
            }
            override suspend fun putShard(relativePath: String, contentBytes: ByteArray) {
                if (mode == "timeout") throw AppFailureException(AppFailure.NetworkOrSyncConflict("SocketTimeoutException: read timed out"))
                delegate.putShard(relativePath, contentBytes)
            }
            override suspend fun listShards(prefix: String): List<String> {
                if (mode == "timeout") throw AppFailureException(AppFailure.NetworkOrSyncConflict("SocketTimeoutException: read timed out"))
                return delegate.listShards(prefix)
            }
            override suspend fun getShard(relativePath: String): ByteArray? {
                if (mode == "timeout") throw AppFailureException(AppFailure.NetworkOrSyncConflict("SocketTimeoutException: read timed out"))
                return delegate.getShard(relativePath)
            }
        }
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "云端友好名测试"))
        }
        val reader = FakeReaderEngine()
        val localAnchor = ReadingAnchor.BlockOffset(ChapterOrdinal(2), BlockId("B01"), 0, 12, "本地片段")
        val remoteAnchor = ReadingAnchor.BlockOffset(ChapterOrdinal(8), BlockId("B03"), 0, 12, "云端片段")
        reader.persistedProgressByWork[workId.raw] = DeviceProgressShard(
            workId = workId,
            deviceId = DeviceId("android-raw-id"),
            deviceName = "主力手机",
            cursor = localAnchor,
            updatedAtEpochMs = 1_000L,
        )
        delegate.putShard(
            "progress/${workId.raw}/android-other-raw.json",
            Json.encodeToString(
                DeviceProgressShard.serializer(),
                DeviceProgressShard(
                    workId = workId,
                    deviceId = DeviceId("android-other-raw"),
                    deviceName = "Boox Leaf3",
                    cursor = remoteAnchor,
                    updatedAtEpochMs = 9_000L,
                ),
            ).toByteArray(),
        )

        val syncCoord = SyncCoordinatorFactory.createForTest(
            filesRoot = filesRoot,
            libraryVault = vault,
            readerEngine = reader,
            companionEngine = null,
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("android-raw-id"),
            desktopBridge = InMemoryDesktopGatewayAdapter(),
            stateSyncPort = port,
            ioDispatcher = mainRule.dispatcher,
        )
        syncCoord.updateDeviceName("主力手机")
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            syncCoordinator = syncCoord,
            libraryVault = vault,
            readerEngine = reader,
            filesRoot = filesRoot,
            ioDispatcher = mainRule.dispatcher,
        )
        advanceUntilIdle()

        val outcome = syncCoord.reconcileWork(workId).getOrThrow()
        assertNotNull(outcome.remoteCursorBanner)
        assertTrue(outcome.remoteCursorBanner!!.message.contains("Boox Leaf3"))
        assertFalse(outcome.remoteCursorBanner!!.message.contains("android-other-raw"))

        vm.selectCloudCategory(CloudSyncCategory.WEBDAV)
        vm.updateCloudConfigFields {
            it.copy(
                webDavUrlInput = "https://dav.example.com/banread/",
                webDavUserInput = "alice",
                webDavSecretInput = "pass-123",
            )
        }
        vm.testCloudConnection()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopSync.cloudTestState is CloudTestBannerState.Success)

        vm.updateCloudConfigFields { it.copy(webDavUserInput = "bob") }
        assertTrue(vm.uiState.value.desktopSync.cloudTestState is CloudTestBannerState.Idle)

        vm.testCloudConnection()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopSync.cloudTestState is CloudTestBannerState.Success)
        vm.applyCloudStoragePreset("nextcloud")
        assertTrue(vm.uiState.value.desktopSync.cloudTestState is CloudTestBannerState.Idle)
        vm.selectCloudCategory(CloudSyncCategory.OBJECT_STORAGE)
        assertTrue(vm.uiState.value.desktopSync.cloudTestState is CloudTestBannerState.Idle)

        mode = "timeout"
        vm.syncAllBooksNow()
        advanceUntilIdle()
        val details = vm.uiState.value.desktopSync.pendingSyncDetails
        assertEquals(1, details.size)
        assertEquals(SyncErrorCategory.TIMEOUT, details.single().errorCategory)

        vm.clearPendingSyncQueue()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopSync.pendingSyncDetails.isEmpty())

        vm.disableCloudSyncNow()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopSync.cloudTestState is CloudTestBannerState.Idle)
    }

    @Test
    fun `contentScopeChips filter real offline zip payloads, stop stale LAN session on change, and importProgress controls progress merge`() = runTest {
        val workId = WorkId("B_SCOPE")
        val filesRoot = tempFolder.newFolder("w31_scope_zip")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(
                sampleWorkSummary(workId.raw, "载荷过滤验证")
                    .copy(bookSourceSha256 = "c".repeat(64)),
            )
        }
        val reader = FakeReaderEngine()
        val anchor = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(4),
            href = "OEBPS/ch_04.xhtml",
            progression = 0.25f,
            totalProgression = 0.35f,
            cfi = "epubcfi(/6/8!/4/2)",
            textQuote = TextQuote("选中句", "", ""),
            blockId = BlockId("B04"),
        )
        reader.saveAnnotation(workId, anchor, "BLUE", "批注内容")
        reader.persistedProgressByWork[workId.raw] = DeviceProgressShard(
            workId = workId,
            deviceId = DeviceId("sender-phone"),
            deviceName = "发送机",
            cursor = anchor,
            updatedAtEpochMs = 8_000L,
        )

        val companion = FakeCompanionEngine(loadTestProfileRegistry()).apply {
            shareArtifacts = listOf(
                SharedCompanionArtifact(
                    scopeKey = "chapter:04",
                    toolId = "relation_graph",
                    promptVersion = 1,
                    artifact = AuditedArtifact.MarkdownReadCard(
                        caption = "导图卡",
                        markdown = "正文摘要",
                    ),
                ),
            )
            shareQaTurns = listOf(
                SharedQaTurn(
                    threadId = "t1",
                    scopeKey = "chapter:04",
                    turnIndex = 0,
                    role = "user",
                    content = "这段怎么理解",
                ),
            )
        }
        val shareCoord = SyncCoordinatorFactory.createShareCoordinator(
            context = null,
            filesRoot = filesRoot,
            libraryVault = vault,
            readerEngine = reader,
            companionEngine = companion,
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("sender-phone"),
            ioDispatcher = mainRule.dispatcher,
        )
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            shareCoordinator = shareCoord,
            libraryVault = vault,
            readerEngine = reader,
            filesRoot = filesRoot,
            ioDispatcher = mainRule.dispatcher,
        )
        advanceUntilIdle()

        vm.openShareSendDialog()
        advanceUntilIdle()
        vm.startLanDirectShareNow()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.shareSend.activeLanSession)

        vm.updateShareSendOptions {
            it.copy(
                includeMaps = false,
                includeNotes = false,
                includeQa = false,
                includeProgress = false,
            )
        }
        assertNull(vm.uiState.value.shareSend.activeLanSession)

        vm.exportOfflinePackageNow()
        advanceUntilIdle()
        val emptyZip = File(vm.uiState.value.shareSend.exportedPackagePath!!)
        val codec = Json { ignoreUnknownKeys = true }
        ZipFile(emptyZip).use { zf ->
            val manifest = codec.decodeFromString(
                ShareManifest.serializer(),
                zf.getInputStream(zf.getEntry("share_manifest.json")).readBytes().toString(Charsets.UTF_8),
            )
            val companionObj = codec.parseToJsonElement(
                zf.getInputStream(zf.getEntry("companion.json")).readBytes().toString(Charsets.UTF_8),
            ).jsonObject
            assertFalse(manifest.includeMaps)
            assertFalse(manifest.includeNotes)
            assertFalse(manifest.includeQa)
            assertFalse(manifest.includeProgress)
            assertEquals(0, manifest.mapCount)
            assertEquals(0, manifest.noteCount)
            assertEquals(0, manifest.qaCount)
            assertTrue(companionObj["artifacts"]?.jsonArray?.isEmpty() != false)
            assertTrue(companionObj["notes"]?.jsonArray?.isEmpty() != false)
            assertTrue(companionObj["qaTurns"]?.jsonArray?.isEmpty() != false)
            val progressElem = companionObj["progress"]
            assertTrue(progressElem == null || progressElem is JsonNull)
        }

        vm.updateShareSendOptions {
            it.copy(
                includeMaps = true,
                includeNotes = true,
                includeQa = true,
                includeProgress = true,
            )
        }
        vm.exportOfflinePackageNow()
        advanceUntilIdle()
        val fullZip = File(vm.uiState.value.shareSend.exportedPackagePath!!)

        vm.openShareReceiveDialog(fullZip.absolutePath)
        advanceUntilIdle()
        vm.updateReceiveImportProgress(false)
        vm.confirmIncomingShareImport()
        advanceUntilIdle()
        assertEquals(0, reader.mergedRemoteProgressCalls)
        assertFalse(vm.uiState.value.lastShareLog.contains("含阅读进度"))

        val newerAnchor = ReadingAnchor.BlockOffset(ChapterOrdinal(5), BlockId("B05"), 0, 10, "较新进度")
        reader.persistedProgressByWork[workId.raw] = DeviceProgressShard(
            workId = workId,
            deviceId = DeviceId("local-phone"),
            deviceName = "本机",
            cursor = newerAnchor,
            updatedAtEpochMs = 9_000L,
        )
        vm.openShareReceiveDialog(fullZip.absolutePath)
        advanceUntilIdle()
        vm.updateReceiveImportProgress(true)
        vm.confirmIncomingShareImport()
        advanceUntilIdle()
        assertEquals(1, reader.mergedRemoteProgressCalls)
        assertEquals(9_000L, reader.persistedProgressByWork[workId.raw]?.updatedAtEpochMs)
        assertEquals(ChapterOrdinal(5), reader.persistedProgressByWork[workId.raw]?.cursor?.ordinal)
        assertFalse(vm.uiState.value.lastShareLog.contains("含阅读进度"))

        val olderAnchor = ReadingAnchor.BlockOffset(ChapterOrdinal(2), BlockId("B02"), 0, 10, "较旧进度")
        reader.persistedProgressByWork[workId.raw] = DeviceProgressShard(
            workId = workId,
            deviceId = DeviceId("local-phone"),
            deviceName = "本机",
            cursor = olderAnchor,
            updatedAtEpochMs = 5_000L,
        )
        vm.openShareReceiveDialog(fullZip.absolutePath)
        advanceUntilIdle()
        vm.updateReceiveImportProgress(true)
        vm.confirmIncomingShareImport()
        advanceUntilIdle()
        assertEquals(2, reader.mergedRemoteProgressCalls)
        assertEquals(8_000L, reader.persistedProgressByWork[workId.raw]?.updatedAtEpochMs)
        assertEquals(anchor, reader.persistedProgressByWork[workId.raw]?.cursor)
        assertTrue(vm.uiState.value.lastShareLog.contains("含阅读进度"))
    }
}
