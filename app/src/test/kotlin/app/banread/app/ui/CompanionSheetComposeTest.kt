package app.banread.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import app.banread.app.FakeCompanionEngine
import app.banread.app.FakeLibraryVault
import app.banread.app.FakeReaderEngine
import app.banread.app.FakeVizHostController
import app.banread.app.MainDispatcherRule
import app.banread.app.loadTestProfileRegistry
import app.banread.app.sampleWorkSummary
import app.banread.app.ui.companion.CompanionDetent
import app.banread.app.ui.companion.CompanionSheetOverlay
import app.banread.app.ui.companion.CompanionViewModel
import app.banread.model.ChapterOrdinal
import app.banread.model.ToolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class CompanionSheetComposeTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `companion sheet switches tools, generates artifact, switches detents, and handles multi-turn qa`() {
        val registry = loadTestProfileRegistry()
        val work = sampleWorkSummary("w_comp", "万历十五年", profileId = "history")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(work)
        }
        val reader = FakeReaderEngine()
        val companionEngine = FakeCompanionEngine(registry)
        val vizController = FakeVizHostController()
        val viewModel = CompanionViewModel(
            companionEngine = companionEngine,
            libraryVault = vault,
            readerEngine = reader,
            profileRegistry = registry,
            vizHostController = vizController,
        )

        composeRule.setContent {
            BanReadTestHost {
                CompanionSheetOverlay(
                    viewModel = viewModel,
                    vizHostController = vizController,
                )
            }
        }

        viewModel.openSheet(
            workId = work.workId,
            currentOrdinal = ChapterOrdinal(2),
            detent = CompanionDetent.HALF,
        )

        composeRule.waitForText("章节导图")
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("多线平行时间轴").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("历史因果演进图").assertIsDisplayed()

        composeRule.onNodeWithText("章节导图").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("开始生成")
        composeRule.onNodeWithText("开始生成").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("置顶防清理")
        composeRule.onAllNodesWithText("存为笔记").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("重新生成").assertIsDisplayed()
        assertEquals(ToolId("chapter_map"), companionEngine.runToolRequests.single().tool)

        composeRule.onNodeWithText("全屏 92%").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(CompanionDetent.FULL, viewModel.uiState.value.detent)

        composeRule.onNodeWithTag("companion_qa_input").performTextInput("为何张居正改革难以持续？")
        composeRule.onNodeWithTag("companion_qa_send").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("回答：为何张居正改革难以持续？", substring = true)
        composeRule.onAllNodesWithText("复制").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("存为笔记").onLast().assertIsDisplayed()

        composeRule.onNodeWithTag("companion_qa_input").performTextInput("皇权与文官的关系是什么？")
        composeRule.onNodeWithTag("companion_qa_send").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("回答：皇权与文官的关系是什么？", substring = true)
        assertEquals(2, viewModel.uiState.value.qaMessages.size)
        assertTrue(viewModel.uiState.value.qaMessages[0].question.contains("张居正"))
        assertTrue(viewModel.uiState.value.qaMessages[1].question.contains("皇权"))

        composeRule.onNodeWithText("收起 20%").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("展开 ↑")
        assertEquals(CompanionDetent.PEEK, viewModel.uiState.value.detent)
    }
}
