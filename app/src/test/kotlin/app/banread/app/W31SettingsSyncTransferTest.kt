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
import app.banread.model.CompanionCacheStats
import app.banread.model.DesktopBookSummary
import app.banread.model.DeviceId
import app.banread.model.ReadProfileId
import app.banread.model.StateSyncPort
import app.banread.model.TextAlignment
import app.banread.model.ThinkingLevel
import app.banread.model.WorkId
import app.banread.sync.InMemoryDesktopGatewayAdapter
import app.banread.sync.InMemoryStateSyncAdapter
import app.banread.sync.ShareChannel
import app.banread.sync.SyncCoordinatorFactory
import app.banread.sync.SyncErrorCategory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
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
}
