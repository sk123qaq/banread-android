package app.banread.app

import app.banread.ai.AiRuntimeFactory
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.settings.SettingsViewModel
import app.banread.model.WorkId
import app.banread.sync.ShareChannel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class W31QuickShareConvergenceTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val settingsScreen = "app/src/main/kotlin/app/banread/app/ui/settings/SettingsScreen.kt"
    private val transferHubScreen = "app/src/main/kotlin/app/banread/app/ui/settings/TransferHubScreen.kt"
    private val settingsViewModel = "app/src/main/kotlin/app/banread/app/ui/settings/SettingsViewModel.kt"
    private val mainActivity = "app/src/main/kotlin/app/banread/app/MainActivity.kt"

    @Test
    fun `settings home quick share bar exposes exactly two equal width tiles with 48dp targets`() {
        val bar = section(text(settingsScreen), "item(key = \"quick_share_bar\")", "item(key = \"device_identity_card\")")

        assertEquals("quick share bar must render 2 tiles", 2, Regex("QuickActionTile\\(").findAll(bar).count())
        assertEquals("both tiles must share the row equally", 2, Regex("Modifier\\.weight\\(1f\\)").findAll(bar).count())
        assertTrue(bar.contains("label = \"扫码接收\""))
        assertTrue(bar.contains("label = \"发送书籍 / 笔记\""))
        listOf("扫码", "二维码", "链接", "离线包").forEach { legacy ->
            assertFalse("legacy 4-tile label '$legacy' must be gone", bar.contains("label = \"$legacy\""))
        }

        val tile = section(text(settingsScreen), "private fun QuickActionTile(", "private fun SettingsRowIconBox")
        assertTrue("quick action tiles must keep a 48dp minimum touch target", tile.contains("heightIn(min = 48.dp)"))
    }

    @Test
    fun `settings home routes receive and send entries straight to their transfer hub tabs`() {
        val screen = text(settingsScreen)
        val receive = section(screen, "fun openReceiveHub()", "fun closeTransferHub()")
        assertTrue(receive.contains("transferTab = TransferHubTab.RECEIVE"))
        assertTrue(receive.contains("viewModel.openShareReceiveDialog()"))
        assertTrue(receive.contains("subPage = SettingsSubPage.TRANSFER_HUB"))

        val send = section(screen, "fun openSendHub()", "fun openReceiveHub()")
        assertTrue(send.contains("transferTab = TransferHubTab.SEND"))
        assertTrue(send.contains("viewModel.openShareSendDialog()"))
        assertTrue(send.contains("subPage = SettingsSubPage.TRANSFER_HUB"))

        listOf("onOpenQrShare", "onOpenLinkShare", "onOpenOfflineShare").forEach { legacy ->
            assertFalse("legacy callback '$legacy' must be removed", screen.contains(legacy))
        }
    }

    @Test
    fun `transfer hub lan button uses one unified label for qr and link`() {
        val hub = text(transferHubScreen)
        assertTrue(hub.contains("开启局域网直传（二维码与链接）"))
        assertFalse(hub.contains("开启局域网二维码直传"))
        assertFalse(hub.contains("生成局域网直传链接与二维码"))
    }

    @Test
    fun `entry dependent share presentation mode is fully removed`() {
        listOf(settingsScreen, transferHubScreen, settingsViewModel, mainActivity).forEach { path ->
            assertFalse("$path still references SharePresentationMode", text(path).contains("SharePresentationMode"))
            assertFalse("$path still references presentationMode", text(path).contains("presentationMode"))
        }
    }

    @Test
    fun `send entry opens lan direct by default and keeps preselected book scope`() = runTest {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(
                sampleWorkSummary("w1", "第一本"),
                sampleWorkSummary("w2", "第二本"),
                sampleWorkSummary("w3", "第三本"),
            )
        }
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            shareCoordinator = null,
            libraryVault = vault,
            ioDispatcher = mainRule.dispatcher,
        )

        vm.openShareSendDialog()
        advanceUntilIdle()
        assertEquals(ShareChannel.LAN_DIRECT, vm.uiState.value.shareSend.channel)

        vm.openShareSendDialog(
            channel = ShareChannel.OFFLINE_PACKAGE,
            preselectedWorkIds = listOf(WorkId("w2")),
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.shareSend.isOpen)
        assertEquals(ShareChannel.OFFLINE_PACKAGE, vm.uiState.value.shareSend.channel)
        assertEquals(WorkId("w2"), vm.uiState.value.shareSend.selectedWorkId)
        assertEquals(1, vm.uiState.value.shareSend.bookSelections.count { it.value.selected })
        assertTrue(vm.uiState.value.shareSend.bookSelections[WorkId("w2")]?.selected == true)
    }

    @Test
    fun `receive entry closes the send sheet and opens receive`() = runTest {
        val vm = SettingsViewModel(
            aiRuntime = AiRuntimeFactory.createInMemory(),
            fontManager = null,
            appPreferences = InMemoryAppPreferencesStore(),
            ioDispatcher = mainRule.dispatcher,
        )

        vm.openShareSendDialog()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.shareSend.isOpen)

        vm.openShareReceiveDialog()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.shareSend.isOpen)
        assertTrue(vm.uiState.value.shareReceive.isOpen)
    }

    private fun section(source: String, start: String, end: String): String {
        val startIndex = source.indexOf(start)
        assertTrue("missing section start '$start'", startIndex >= 0)
        val endIndex = source.indexOf(end, startIndex + start.length)
        assertTrue("missing section end '$end'", endIndex > startIndex)
        return source.substring(startIndex, endIndex)
    }

    private fun text(path: String): String = File(repositoryRoot(), path).readText()

    private fun repositoryRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app").isDirectory) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Repository root not found from ${File("").absolutePath}")
    }
}
