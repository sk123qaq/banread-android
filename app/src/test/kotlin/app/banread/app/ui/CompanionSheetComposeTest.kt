package app.banread.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import app.banread.model.AuditedArtifact
import app.banread.model.ChapterOrdinal
import app.banread.model.CompanionDebunked
import app.banread.model.CompanionDuring
import app.banread.model.CompanionDuringNote
import app.banread.model.CompanionDuringQuote
import app.banread.model.CompanionDuringTerm
import app.banread.model.CompanionEvent
import app.banread.model.CompanionEvidence
import app.banread.model.CompanionHook
import app.banread.model.CompanionPerson
import app.banread.model.CompanionPost
import app.banread.model.CompanionPre
import app.banread.model.CompanionPreGlossaryItem
import app.banread.model.CompanionQuestion
import app.banread.model.CompanionStop
import app.banread.model.CompanionTension
import app.banread.model.CompanionUncertainty
import app.banread.model.ReadProfileId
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
    fun `three stage sheet omits collapse button, tool matrix, and cross-book recall, supports BYOK gen and drill-down`() {
        val registry = loadTestProfileRegistry()
        val work = sampleWorkSummary("w_comp", "万历十五年", profileId = "history")
        val vault = FakeLibraryVault().apply { worksFlow.value = listOf(work) }
        val reader = FakeReaderEngine()
        val companionEngine = FakeCompanionEngine(registry).apply {
            runToolHandler = { req ->
                if (req.tool.raw == "companion_guide") {
                    listOf(CompanionEvent.Done(sampleGuide("history"), tokenCost = 320L))
                } else {
                    listOf(
                        CompanionEvent.Done(
                            AuditedArtifact.MarkdownReadCard(
                                caption = "时间轴",
                                markdown = "按时间顺次梳理核心节点。",
                            ),
                            tokenCost = 100L,
                        ),
                    )
                }
            }
        }
        val vizController = FakeVizHostController()
        val viewModel = CompanionViewModel(companionEngine, vault, reader, registry, vizController)

        composeRule.setContent {
            BanReadTestHost {
                CompanionSheetOverlay(viewModel = viewModel, vizHostController = vizController)
            }
        }

        viewModel.openSheet(workId = work.workId, currentOrdinal = ChapterOrdinal(2), detent = CompanionDetent.HALF)
        composeRule.waitForText("读前")
        composeRule.onNodeWithText("读中").assertIsDisplayed()
        composeRule.onNodeWithText("读后").assertIsDisplayed()
        composeRule.onNodeWithText("术语").assertIsDisplayed()

        composeRule.onNodeWithText("半屏").assertIsDisplayed()
        composeRule.onNodeWithText("全屏").assertIsDisplayed()
        composeRule.onNodeWithText("收起").assertDoesNotExist()

        composeRule.onNodeWithText("历史因果演进图").assertDoesNotExist()
        composeRule.onNodeWithText("他书对照").assertDoesNotExist()
        composeRule.onNodeWithText("本地书库召回").assertDoesNotExist()

        composeRule.waitForText("生成三态伴读")
        composeRule.onNodeWithText("生成三态伴读").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("为什么一个体制会陷入停滞？")
        assertEquals(ToolId("companion_guide"), companionEngine.runToolRequests.first().tool)

        composeRule.onNodeWithText("B01", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("B03", substring = true).assertDoesNotExist()

        composeRule.onNodeWithText("读中").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("开篇立局")
        composeRule.onNodeWithText("极简", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("完整").assertIsDisplayed()

        composeRule.onNodeWithText("读后").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("时间轴")
        composeRule.onNodeWithText("他书对照").assertDoesNotExist()
        composeRule.onNodeWithText("历史因果演进图").assertDoesNotExist()

        composeRule.onNodeWithText("时间轴").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("← 返回读后")
        composeRule.onNodeWithText("← 返回读后").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("三天后还能记住的锚点")

        composeRule.onNodeWithText("术语").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("作者核心概念")
        composeRule.onNodeWithText("← 返回伴读").performSemanticsAction(SemanticsActions.OnClick)

        composeRule.onNodeWithText("全屏").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(CompanionDetent.FULL, viewModel.uiState.value.detent)

        composeRule.onNodeWithTag("companion_qa_input").performTextInput("为何改革难以持续？")
        composeRule.onNodeWithTag("companion_qa_send").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("回答：为何改革难以持续？", substring = true)
        composeRule.onAllNodesWithText("复制").onFirst().performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("存为笔记").onLast().performScrollTo().assertIsDisplayed()
        assertTrue(viewModel.uiState.value.qaMessages.single().question.contains("改革"))
    }

    @Test
    fun `post stage gates sections and post tools strictly by book type`() {
        val registry = loadTestProfileRegistry()
        val work = sampleWorkSummary("w_type", "测试书", profileId = "practical")
        val vault = FakeLibraryVault().apply { worksFlow.value = listOf(work) }
        val reader = FakeReaderEngine()
        val companionEngine = FakeCompanionEngine(registry).apply {
            runToolHandler = { req ->
                listOf(CompanionEvent.Done(sampleGuide(req.workId.raw), tokenCost = 200L))
            }
        }
        val viewModel = CompanionViewModel(companionEngine, vault, reader, registry, FakeVizHostController())

        composeRule.setContent {
            BanReadTestHost {
                CompanionSheetOverlay(viewModel = viewModel, vizHostController = FakeVizHostController())
            }
        }

        viewModel.openSheet(workId = work.workId, currentOrdinal = ChapterOrdinal(1), detent = CompanionDetent.FULL)
        viewModel.switchPerspective(ReadProfileId("practical"), null)
        composeRule.waitForText("生成三态伴读")
        composeRule.onNodeWithText("生成三态伴读").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("为什么一个体制会陷入停滞？")
        composeRule.onNodeWithText("读后").performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitForText("自检清单")
        composeRule.onNodeWithText("决策树").assertIsDisplayed()
        composeRule.onNodeWithText("核心论点").assertDoesNotExist()
        composeRule.onNodeWithText("证据与方法").assertDoesNotExist()
        composeRule.onNodeWithText("核心张力").assertDoesNotExist()

        viewModel.switchPerspective(ReadProfileId("social"), null)
        composeRule.waitForText("因果回路")
        composeRule.onNodeWithText("实证数据").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("核心论点").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("证据与方法").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("核心张力").performScrollTo().assertIsDisplayed()

        viewModel.switchPerspective(ReadProfileId("visual"), null)
        composeRule.waitForText("图注依据")
        composeRule.onNodeWithText("本章按需工具").assertDoesNotExist()
    }

    private fun sampleGuide(readType: String): AuditedArtifact.CompanionGuide = AuditedArtifact.CompanionGuide(
        caption = "测试章 · 三态伴读",
        readType = readType,
        genreLabel = "制度分析",
        readMinutes = "15 分钟",
        people = listOf(CompanionPerson("张居正", "内阁首辅", "推动考成法", "B02")),
        pre = CompanionPre(
            opening = "为什么一个体制会陷入停滞？",
            stops = listOf(CompanionStop("问题缘起", "0–50%", 50, "梳理制度困境", "B01")),
            questions = listOf(CompanionQuestion("为何改革难以持续？", "关注执行成本", "B03")),
            glossary = listOf(CompanionPreGlossaryItem("考成法", "督察官僚绩效的制度")),
            scopeNote = "读前先搭框架。",
        ),
        during = CompanionDuring(
            notes = listOf(
                CompanionDuringNote(
                    blockIds = listOf("B01", "B02"),
                    title = "开篇立局",
                    pctLabel = "1–40%",
                    action = "立论",
                    actionKind = "primary",
                    move = "交代核心矛盾。",
                    terms = listOf(
                        CompanionDuringTerm("阳奉阴违", "concept", "quote", false, "核心概念", "表面服从实则拖延。"),
                    ),
                    quotes = listOf(CompanionDuringQuote("B02", "制度一旦僵化便难以自我纠偏", "主线判断")),
                ),
            ),
        ),
        post = CompanionPost(
            coreThesis = "形式化的均衡往往牺牲真实效率。",
            hooks = listOf(CompanionHook("核心观点", "primary", "制度靠人执行", "制度一旦僵化便难以自我纠偏", "B02", "§ 1 · 40%")),
            tensions = listOf(
                CompanionTension("效率 vs 稳定", "张力", "primary", "效率导向", "压缩冗余", "稳态惯性", "维持秩序", "二者难以兼得", "B03"),
            ),
            debunked = listOf(CompanionDebunked("只要下命令就会执行", "缺乏督察则流于形式", "", "B02")),
            evidence = CompanionEvidence("历史档案与人物个案", listOf("局限于晚明中枢视角")),
            uncertainties = listOf(CompanionUncertainty("地方财政细节", "史料留白", "", "B04")),
            scopeNote = "聚焦核心机制。",
        ),
    )
}
