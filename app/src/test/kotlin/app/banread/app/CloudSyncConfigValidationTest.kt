package app.banread.app

import app.banread.ai.AiRuntimeFactory
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.settings.CloudConfigFieldKeys
import app.banread.app.ui.settings.CloudSyncCategory
import app.banread.app.ui.settings.SettingsViewModel
import app.banread.model.DeviceId
import app.banread.sync.CloudSyncBackend
import app.banread.sync.InMemoryDesktopGatewayAdapter
import app.banread.sync.SyncCoordinatorFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSyncConfigValidationTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newVm(): SettingsViewModel {
        val filesRoot = tempFolder.newFolder()
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("B2001", "云端校验"))
        }
        val syncCoord = SyncCoordinatorFactory.createForTest(
            filesRoot = filesRoot,
            libraryVault = vault,
            readerEngine = FakeReaderEngine(),
            companionEngine = FakeCompanionEngine(loadTestProfileRegistry()),
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("vm-cloud-validation"),
            desktopBridge = InMemoryDesktopGatewayAdapter(expectedToken = "tok-cloud"),
            ioDispatcher = mainRule.dispatcher,
        )
        return SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            ioDispatcher = mainRule.dispatcher,
            syncCoordinator = syncCoord,
            libraryVault = vault,
        )
    }

    @Test
    fun `empty bucket with placeholder endpoint reports the bucket field instead of invalid URL`() = runTest {
        val vm = newVm()
        vm.openCloudSyncPage()
        vm.selectCloudCategory(CloudSyncCategory.OBJECT_STORAGE)
        vm.applyCloudStoragePreset("r2")

        vm.saveCloudShardConfig()

        val panel = vm.uiState.value.desktopSync
        assertEquals("请填写 Bucket", panel.cloudConfigFieldErrors[CloudConfigFieldKeys.S3_BUCKET])
        assertNull(panel.cloudConfigFieldErrors[CloudConfigFieldKeys.S3_ENDPOINT])
        assertNull(vm.uiState.value.snackbarMessage)
        assertEquals(CloudSyncBackend.NONE, vm.uiState.value.syncStatus?.cloudBackend)
    }

    @Test
    fun `placeholder endpoint is reported on the endpoint field only after required fields are filled`() = runTest {
        val vm = newVm()
        vm.selectCloudCategory(CloudSyncCategory.OBJECT_STORAGE)
        vm.applyCloudStoragePreset("r2")
        vm.updateCloudConfigFields {
            it.copy(
                s3BucketInput = "banread",
                s3AccessKeyInput = "AKIAEXAMPLE",
                s3SecretKeyInput = "{{SECRET_9t4pcz7n}}",
            )
        }

        vm.saveCloudShardConfig()

        val panel = vm.uiState.value.desktopSync
        val endpointError = panel.cloudConfigFieldErrors[CloudConfigFieldKeys.S3_ENDPOINT]
        assertEquals(
            "地址需以 http:// 或 https:// 开头并包含主机名：https://<account-id>.r2.cloudflarestorage.com",
            endpointError,
        )
        assertFalse(endpointError!!.contains("无效"))
        assertFalse(endpointError.contains("NetworkOrSyncConflict"))
        assertFalse(endpointError.contains("message="))
        assertNull(panel.cloudConfigFieldErrors[CloudConfigFieldKeys.S3_BUCKET])
        assertNull(vm.uiState.value.snackbarMessage)
    }

    @Test
    fun `switching to object storage does not reuse the WebDAV secret`() = runTest {
        val vm = newVm()
        vm.selectCloudCategory(CloudSyncCategory.WEBDAV)
        vm.updateCloudConfigFields {
            it.copy(
                webDavUrlInput = "https://dav.example.com/banread",
                webDavUserInput = "alice",
                webDavSecretInput = "{{SECRET_cfy4jw2z}}",
            )
        }
        vm.saveCloudShardConfig()
        assertEquals(CloudSyncBackend.WEBDAV, vm.uiState.value.syncStatus?.cloudBackend)
        assertTrue(vm.uiState.value.syncStatus?.hasCloudSecret == true)

        vm.selectCloudCategory(CloudSyncCategory.OBJECT_STORAGE)
        vm.applyCloudStoragePreset("r2")
        vm.updateCloudConfigFields {
            it.copy(
                s3EndpointInput = "https://abc123.r2.cloudflarestorage.com",
                s3BucketInput = "banread",
                s3AccessKeyInput = "AKIAEXAMPLE",
            )
        }

        vm.saveCloudShardConfig()

        val panel = vm.uiState.value.desktopSync
        assertEquals("请填写 Secret Key", panel.cloudConfigFieldErrors[CloudConfigFieldKeys.S3_SECRET])
        assertEquals(CloudSyncBackend.WEBDAV, vm.uiState.value.syncStatus?.cloudBackend)
    }

    @Test
    fun `switching to WebDAV does not reuse the object storage secret`() = runTest {
        val vm = newVm()
        vm.selectCloudCategory(CloudSyncCategory.OBJECT_STORAGE)
        vm.applyCloudStoragePreset("r2")
        vm.updateCloudConfigFields {
            it.copy(
                s3EndpointInput = "https://abc123.r2.cloudflarestorage.com",
                s3BucketInput = "banread",
                s3AccessKeyInput = "AKIAEXAMPLE",
                s3SecretKeyInput = "{{SECRET_9t4pcz7n}}",
            )
        }
        vm.saveCloudShardConfig()
        assertEquals(CloudSyncBackend.S3_R2, vm.uiState.value.syncStatus?.cloudBackend)

        vm.selectCloudCategory(CloudSyncCategory.WEBDAV)
        vm.updateCloudConfigFields {
            it.copy(webDavUrlInput = "https://dav.example.com/banread", webDavUserInput = "alice")
        }

        vm.saveCloudShardConfig()

        val panel = vm.uiState.value.desktopSync
        assertEquals("请填写密码或令牌", panel.cloudConfigFieldErrors[CloudConfigFieldKeys.WEBDAV_SECRET])
        assertEquals(CloudSyncBackend.S3_R2, vm.uiState.value.syncStatus?.cloudBackend)
    }

    @Test
    fun `valid R2 config saves normally and clears field errors`() = runTest {
        val vm = newVm()
        vm.selectCloudCategory(CloudSyncCategory.OBJECT_STORAGE)
        vm.applyCloudStoragePreset("r2")
        vm.updateCloudConfigFields {
            it.copy(
                s3EndpointInput = "https://abc123.r2.cloudflarestorage.com",
                s3BucketInput = "banread",
                s3AccessKeyInput = "AKIAEXAMPLE",
                s3SecretKeyInput = "{{SECRET_9t4pcz7n}}",
            )
        }

        vm.saveCloudShardConfig()

        val panel = vm.uiState.value.desktopSync
        assertTrue(panel.cloudConfigFieldErrors.isEmpty())
        assertEquals(CloudSyncBackend.S3_R2, vm.uiState.value.syncStatus?.cloudBackend)
        assertEquals("banread", vm.uiState.value.syncStatus?.s3R2Config?.bucket)
        assertEquals("云端分片配置已加密保存", vm.uiState.value.snackbarMessage)
        assertEquals("", panel.s3SecretKeyInput)
    }
}
