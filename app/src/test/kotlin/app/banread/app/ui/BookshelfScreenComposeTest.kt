package app.banread.app.ui

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import app.banread.app.FakeLibraryVault
import app.banread.app.FakeReaderEngine
import app.banread.app.MainDispatcherRule
import app.banread.app.loadTestProfileRegistry
import app.banread.app.sampleWorkSummary
import app.banread.app.ui.bookshelf.BookshelfScreen
import app.banread.app.ui.bookshelf.BookshelfViewModel
import app.banread.model.ChapterOrdinal
import app.banread.model.DeviceId
import app.banread.model.DeviceProgressShard
import app.banread.model.ImportedWork
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.TextQuote
import app.banread.model.WorkId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class BookshelfScreenComposeTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `import via activity result launcher shows book card and duplicate feedback`() {
        val vault = FakeLibraryVault()
        val registry = loadTestProfileRegistry()
        var callCount = 0
        vault.importLocalHandler = { uri ->
            callCount++
            val summary = sampleWorkSummary("w_imp", "明代经济史", author = "黄仁宇", profileId = "history")
            if (callCount == 1) {
                vault.worksFlow.value = listOf(summary)
            }
            Result.success(
                ImportedWork(
                    workId = summary.workId,
                    title = summary.title,
                    author = summary.author,
                    readProfileId = summary.readProfileId,
                    literatureSubKind = summary.literatureSubKind,
                    clothColor = summary.clothColor,
                    supportedModes = summary.supportedModes,
                    bookSourceSha256 = "a".repeat(64),
                    alreadyExisted = callCount > 1,
                ),
            )
        }

        val viewModel = BookshelfViewModel(
            libraryVault = vault,
            profileRegistry = registry,
            ioDispatcher = mainRule.dispatcher,
        )

        var launcherInvocations = 0
        val resultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                launcherInvocations++
                dispatchResult(requestCode, listOf(Uri.parse("content://docs/ming.epub")))
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = resultRegistry
        }

        composeRule.setContent {
            BanReadTestHost {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    BookshelfScreen(
                        viewModel = viewModel,
                        onOpenBook = {},
                        onOpenSettings = {},
                    )
                }
            }
        }

        composeRule.waitForText("个人藏书（0/0）")
        composeRule.onNodeWithText("导入").performClick()

        composeRule.waitForText("个人藏书（1/1）")
        assertEquals(1, launcherInvocations)
        composeRule.onNodeWithContentDescription("明代经济史 更多操作").assertIsDisplayed()

        composeRule.onNodeWithText("导入").performClick()
        composeRule.waitForText("《明代经济史》已在书架中（跳过重复导入）")
        assertEquals(2, launcherInvocations)
    }

    @Test
    fun `search, profile filter, status filter, sort, single delete and batch delete update shelf`() {
        val w1 = sampleWorkSummary("w1", "大明王朝", author = "作者甲", profileId = "history")
        val w2 = sampleWorkSummary("w2", "红楼梦", author = "曹雪芹", profileId = "literature")
        val w3 = sampleWorkSummary("w3", "三体", author = "刘慈欣", profileId = "science")

        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(w1, w2, w3)
        }
        val reader = FakeReaderEngine()
        reader.allProgress.value = listOf(
            DeviceProgressShard(
                workId = w1.workId,
                deviceId = DeviceId("d1"),
                cursor = ReadingAnchor.ReflowCfi(
                    ordinal = ChapterOrdinal(2),
                    href = "OEBPS/ch_02.xhtml",
                    progression = 0.5f,
                    totalProgression = 0.5f,
                    cfi = "",
                    textQuote = TextQuote("", "", ""),
                ),
                updatedAtEpochMs = 3_000L,
            ),
            DeviceProgressShard(
                workId = w2.workId,
                deviceId = DeviceId("d1"),
                cursor = ReadingAnchor.ReflowCfi(
                    ordinal = ChapterOrdinal(11),
                    href = "OEBPS/ch_11.xhtml",
                    progression = 1f,
                    totalProgression = 1f,
                    cfi = "",
                    textQuote = TextQuote("", "", ""),
                ),
                updatedAtEpochMs = 1_000L,
            ),
        )
        val purgedIds = mutableListOf<WorkId>()
        val registry = loadTestProfileRegistry()
        val viewModel = BookshelfViewModel(
            libraryVault = vault,
            profileRegistry = registry,
            onPurgeWorkState = { purgedIds += it },
            readerEngine = reader,
            ioDispatcher = mainRule.dispatcher,
        )

        composeRule.setContent {
            BanReadTestHost {
                BookshelfScreen(
                    viewModel = viewModel,
                    onOpenBook = {},
                    onOpenSettings = {},
                )
            }
        }

        composeRule.waitForText("个人藏书（3/3）")

        composeRule.onNodeWithTag("bookshelf_search_input").performTextInput("不存在的书名")
        composeRule.waitForText("清空筛选")
        composeRule.onNodeWithText("清空筛选").performClick()
        composeRule.waitForText("个人藏书（3/3）")

        composeRule.onNodeWithTag("bookshelf_search_input").performTextReplacement("红楼")
        composeRule.waitForText("个人藏书（1/3）")
        composeRule.onNodeWithContentDescription("红楼梦 更多操作").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("清空搜索").performClick()
        composeRule.waitForText("个人藏书（3/3）")

        val historyName = registry.profileById(w1.readProfileId).name
        composeRule.onNode(
            hasText(historyName) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab),
        ).performClick()
        composeRule.waitForText("个人藏书（1/3）")
        composeRule.onNodeWithContentDescription("大明王朝 更多操作").assertIsDisplayed()
        composeRule.onNodeWithText("全部视角").performClick()
        composeRule.waitForText("个人藏书（3/3）")

        composeRule.onNodeWithText("在读").performClick()
        composeRule.waitForText("个人藏书（1/3）")
        composeRule.onNodeWithContentDescription("大明王朝 更多操作").assertIsDisplayed()

        composeRule.onNodeWithText("未读").performClick()
        composeRule.waitForText("个人藏书（1/3）")
        composeRule.onNodeWithContentDescription("三体 更多操作").assertIsDisplayed()

        composeRule.onNodeWithText("已读").performClick()
        composeRule.waitForText("个人藏书（1/3）")
        composeRule.onNodeWithContentDescription("红楼梦 更多操作").assertIsDisplayed()

        composeRule.onNodeWithText("全部").performClick()
        composeRule.waitForText("个人藏书（3/3）")

        composeRule.onNodeWithText("最近阅读").performClick()
        composeRule.waitForText("书名")
        composeRule.onNodeWithText("书名").performClick()
        composeRule.waitForIdle()
        val sortedTitles = viewModel.uiState.value.filteredWorks.map { it.title }
        assertEquals(listOf("大明王朝", "红楼梦", "三体"), sortedTitles)

        composeRule.onNodeWithContentDescription("大明王朝 更多操作").performClick()
        composeRule.waitForText("移出书架")
        composeRule.onNodeWithText("移出书架").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("移出")
        composeRule.onNodeWithText("移出").performClick()

        composeRule.waitForText("个人藏书（2/2）")
        assertTrue(w1.workId in vault.deletedWorkIds)
        assertTrue(w1.workId in purgedIds)

        composeRule.onNodeWithText("管理").performClick()
        composeRule.waitForText("全选")
        composeRule.onNodeWithText("全选").performClick()
        composeRule.waitForText("已选 2 本")
        composeRule.onNodeWithText("删除").performClick()
        composeRule.waitForText("批量移出书架")
        composeRule.onNodeWithText("移出").performClick()

        composeRule.waitForText("个人藏书（0/0）")
        assertEquals(setOf(w1.workId, w2.workId, w3.workId), vault.deletedWorkIds.toSet())
        assertEquals(setOf(w1.workId, w2.workId, w3.workId), purgedIds.toSet())
    }
}
