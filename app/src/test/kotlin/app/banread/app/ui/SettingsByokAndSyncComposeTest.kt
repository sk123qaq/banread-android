package app.banread.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.banread.ai.AiRuntimeTestFactory
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.app.FakeCompanionEngine
import app.banread.app.FakeLibraryVault
import app.banread.app.FakeReaderEngine
import app.banread.app.MainDispatcherRule
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.loadTestProfileRegistry
import app.banread.app.ui.settings.AppearanceSettingsViewModel
import app.banread.app.ui.settings.ByokSettingsViewModel
import app.banread.app.ui.settings.SettingsScreen
import app.banread.app.ui.settings.ShareHubViewModel
import app.banread.app.ui.settings.SyncSettingsViewModel
import app.banread.model.DeviceId
import app.banread.sync.CloudSyncBackend
import app.banread.sync.InMemoryStateSyncAdapter
import app.banread.sync.SyncCoordinatorTestFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsByokAndSyncComposeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `byok editor and cloud sync forms validate, save, and delete cleanly`() {
        val aiRuntime = AiRuntimeTestFactory.createInMemory(configDir = tempFolder.newFolder("ui_ai_cfg"))
        val vault = FakeLibraryVault()
        val reader = FakeReaderEngine()
        val companion = FakeCompanionEngine(loadTestProfileRegistry())
        val syncCoordinator = SyncCoordinatorTestFactory.createForTest(
            filesRoot = tempFolder.newFolder("ui_sync_files"),
            libraryVault = vault,
            readerEngine = reader,
            companionEngine = companion,
            secretVault = InMemorySecretVaultAdapter(),
            deviceId = DeviceId("ui-test-phone"),
            stateSyncPort = InMemoryStateSyncAdapter(),
            ioDispatcher = mainRule.dispatcher,
        )

        val byokVm = ByokSettingsViewModel(aiRuntime = aiRuntime, ioDispatcher = mainRule.dispatcher)
        val syncVm = SyncSettingsViewModel(
            syncCoordinator = syncCoordinator,
            libraryVault = vault,
            ioDispatcher = mainRule.dispatcher,
        )
        val shareVm = ShareHubViewModel(libraryVault = vault, ioDispatcher = mainRule.dispatcher)
        val appearanceVm = AppearanceSettingsViewModel(
            appPreferences = InMemoryAppPreferencesStore(),
            ioDispatcher = mainRule.dispatcher,
        )

        composeRule.setContent {
            BanReadTestHost {
                SettingsScreen(
                    byokViewModel = byokVm,
                    syncViewModel = syncVm,
                    shareViewModel = shareVm,
                    appearanceViewModel = appearanceVm,
                    onOpenBookshelf = {},
                )
            }
        }

        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("+ 添加模型"))
        composeRule.onNodeWithText("+ 添加模型").performClick()
        composeRule.waitForText("添加 AI 模型")

        composeRule.onNodeWithText("Ollama 本地").performClick()
        composeRule.waitForText("当前选择了免密钥协议（如本地 Ollama），无需填写 API Key")

        composeRule.onNodeWithText("DeepSeek").performClick()
        composeRule.waitForText("API Key（Keystore 加密）")

        composeRule.onNodeWithText("模型显示名称").performTextReplacement("我的 DeepSeek")
        composeRule.onNodeWithText("Base URL（网关或官方地址）").performTextReplacement("https://api.deepseek.com/v1")
        composeRule.onNodeWithText("API Key（Keystore 加密）").performTextInput("sk-deepseek-test")
        composeRule.onNodeWithText("模型 ID（支持输入过滤）").performTextReplacement("deepseek-chat")
        composeRule.onNodeWithText("保存配置").performClick()

        composeRule.waitForText("我的 DeepSeek")
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("● 默认伴读"))
        composeRule.onNodeWithText("● 默认伴读").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("删除 我的 DeepSeek").performClick()
        composeRule.waitForText("撤销")
        composeRule.onNodeWithText("● 默认伴读").assertDoesNotExist()
        composeRule.mainClock.advanceTimeBy(12_000L)
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("云端同步"))
        composeRule.onNodeWithText("云端同步").performClick()
        composeRule.waitForText("选择下方平台完成配置")

        composeRule.onNodeWithText("对象存储").performClick()
        composeRule.onNodeWithText("Cloudflare R2").performClick()
        composeRule.onNodeWithText("保存并立即同步").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("请填写 Bucket")
        composeRule.onNodeWithText("请填写 Access Key").assertIsDisplayed()
        composeRule.onNodeWithText("请填写 Secret Key").assertIsDisplayed()

        composeRule.onNodeWithText("WebDAV").performClick()
        composeRule.onNodeWithText("坚果云").performClick()
        composeRule.onNodeWithText("账号").performTextInput("alice@example.com")
        composeRule.onNodeWithText("应用专用密码").performTextInput("app-pass-123")
        composeRule.onNodeWithText("测试连接").performClick()
        composeRule.waitForText("连通性测试通过")

        composeRule.onNodeWithText("保存并立即同步").performClick()
        composeRule.waitForText("关闭云端同步")
        val status = runBlocking { syncCoordinator.getSyncStatus() }
        assertEquals(CloudSyncBackend.WEBDAV, status.cloudBackend)
    }
}
