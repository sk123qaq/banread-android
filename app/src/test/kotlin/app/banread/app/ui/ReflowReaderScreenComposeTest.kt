package app.banread.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.banread.app.FakeLibraryVault
import app.banread.app.FakeReaderEngine
import app.banread.app.FakeReflowSurfaceController
import app.banread.app.MainDispatcherRule
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.sampleWorkSummary
import app.banread.app.ui.reader.ReflowReaderScreen
import app.banread.app.ui.reader.ReflowReaderViewModel
import app.banread.model.AnnotationTokens
import app.banread.model.BlockId
import app.banread.model.BookSearchHit
import app.banread.model.ChapterOrdinal
import app.banread.model.HighlightStyle
import app.banread.model.ReadingAnchor
import app.banread.model.TextQuote
import app.banread.reader.FoliateWebAdapter
import app.banread.reader.ReaderTapZone
import app.banread.reader.SelectionRect
import app.banread.reader.TextSelectionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ReflowReaderScreenComposeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `reflow reader exercises hud, sheets, selection note, search, and annotation management`() {
        val work = sampleWorkSummary("w_reflow", "万历十五年", author = "黄仁宇", profileId = "history")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(work)
        }
        val engine = FakeReaderEngine().apply {
            searchHits = listOf(
                BookSearchHit(
                    ordinal = ChapterOrdinal(3),
                    chapterTitle = "第 3 章",
                    blockId = BlockId("B04"),
                    cfi = "epubcfi(/6/6!/4/8)",
                    snippet = "张居正改革税制，推行一条鞭法。",
                    matchStart = 0,
                    matchEnd = 3,
                ),
            )
        }
        val surface = FakeReflowSurfaceController()
        val prefs = InMemoryAppPreferencesStore()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val adapter = FoliateWebAdapter(activity, tempFolder.newFolder("foliate_ui"))
        val viewModel = ReflowReaderViewModel(
            workId = work.workId,
            libraryVault = vault,
            readerEngine = engine,
            surfaceController = surface,
            fontManager = null,
            appPreferences = prefs,
        )

        var archiveOpened = 0
        composeRule.setContent {
            BanReadTestHost {
                ReflowReaderScreen(
                    viewModel = viewModel,
                    foliateWebAdapter = adapter,
                    onBackToDetail = {},
                    onOpenArchive = { archiveOpened += 1 },
                    onOpenCompanion = { _, _, _, _, _ -> },
                    companionOverlay = {},
                )
            }
        }

        composeRule.waitForText("第 2 章")

        surface.emitTapZone(ReaderTapZone.CENTER)
        composeRule.waitForContentDescription("返回")
        composeRule.onNodeWithContentDescription("书内搜索").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("添加书签").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("读书档案").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("读书档案").performClick()
        assertEquals(1, archiveOpened)
        composeRule.onNodeWithText("目录与批注").assertIsDisplayed()
        composeRule.onNodeWithText("Aa 排版").assertIsDisplayed()
        composeRule.onNodeWithText("主题").assertIsDisplayed()
        composeRule.onNodeWithText("伴读").assertIsDisplayed()
        composeRule.onNodeWithText("更多").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("添加书签").performClick()
        composeRule.waitForContentDescription("取消书签")
        assertTrue(engine.mergedRemoteNotes.any { it.colorToken == AnnotationTokens.BOOKMARK && it.deletedAtEpochMs == null })

        composeRule.onNodeWithText("Aa 排版").performClick()
        composeRule.waitForText("字号")
        composeRule.onNodeWithText("主题").performClick()
        composeRule.waitForText("跟随系统深色")
        composeRule.onNodeWithText("更多").performClick()
        composeRule.waitForText("音量键翻页")

        composeRule.onNodeWithContentDescription("书内搜索").performClick()
        composeRule.waitForTag("reader_search_input")
        composeRule.onNodeWithTag("reader_search_input").performTextInput("张居正")
        composeRule.onNodeWithTag("reader_search_input").performImeAction()
        composeRule.waitForText("命中 1 处")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("张居正改革税制，推行一条鞭法。").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTextGone("命中 1 处")
        assertTrue(engine.goToCalls.any { it.first.ordinal == ChapterOrdinal(3) })

        val selectionAnchor = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(2),
            href = "OEBPS/ch_02.xhtml",
            progression = 0.2f,
            totalProgression = 0.2f,
            cfi = "epubcfi(/6/4!/4/2)",
            textQuote = TextQuote("前文", "海瑞罢官", "后文"),
            blockId = BlockId("B02"),
        )
        surface.emitSelection(
            TextSelectionEvent(
                anchor = selectionAnchor,
                selectedText = "海瑞罢官",
                boundingRect = SelectionRect(10f, 100f, 200f, 140f),
            ),
        )
        composeRule.waitForText("荧光块")
        listOf("下划线", "波浪线", "笔记", "细读", "解释", "翻译", "图解", "追问", "复制").forEach { label ->
            composeRule.onNodeWithText(label).assertIsDisplayed()
        }

        composeRule.onNodeWithText("下划线").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.stabilizeTextDialogAndAwaitTitle("添加阅读笔记") {
            composeRule.onNodeWithText("笔记").performSemanticsAction(SemanticsActions.OnClick)
        }
        composeRule.onNodeWithText("笔记内容").performSemanticsAction(SemanticsActions.SetText) {
            it(androidx.compose.ui.text.AnnotatedString("初读札记"))
        }
        composeRule.onNodeWithText("保存").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTextGone("添加阅读笔记")

        val savedNote = engine.mergedRemoteNotes.firstOrNull {
            it.colorToken != AnnotationTokens.BOOKMARK && it.deletedAtEpochMs == null
        }
        requireNotNull(savedNote)
        assertEquals(HighlightStyle.SOLID, AnnotationTokens.parseStyle(savedNote.colorToken))
        assertEquals("初读札记", savedNote.comment)

        surface.emitTapZone(ReaderTapZone.CENTER)
        composeRule.waitForText("目录与批注")
        composeRule.onNodeWithText("目录与批注").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("批注 1")
        composeRule.onNodeWithText("批注 1").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("海瑞罢官")
        composeRule.onNodeWithText("导出 Markdown").assertDoesNotExist()
        composeRule.onNodeWithText("笔记：初读札记").assertIsDisplayed()

        composeRule.onNodeWithText("编辑").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("编辑笔记")
        composeRule.stabilizeTextDialogAndAwaitTitle("编辑批注笔记") {
            composeRule.onNodeWithText("编辑笔记").performSemanticsAction(SemanticsActions.OnClick)
        }
        composeRule.onNodeWithText("笔记内容").performSemanticsAction(SemanticsActions.SetText) {
            it(androidx.compose.ui.text.AnnotatedString("修订后札记"))
        }
        composeRule.onNodeWithText("保存").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTextGone("编辑批注笔记")
        assertEquals("修订后札记", engine.mergedRemoteNotes.first { it.noteId == savedNote.noteId }.comment)

        composeRule.onNodeWithContentDescription("关闭批注工具栏").performSemanticsAction(SemanticsActions.OnClick)
        surface.emitTapZone(ReaderTapZone.CENTER)
        surface.emitTapZone(ReaderTapZone.CENTER)
        composeRule.waitForText("目录与批注")
        composeRule.onNodeWithText("目录与批注").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("批注 1")
        composeRule.onNodeWithText("批注 1").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("笔记：修订后札记")
        composeRule.onNodeWithText("导出 Markdown").assertDoesNotExist()

        composeRule.onNodeWithText("删除").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("批注 0")
        assertTrue(savedNote.noteId in engine.deletedNoteIds)

        composeRule.onNodeWithText("书签 1").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForText("第 2 章")
        composeRule.onAllNodesWithText("第 2 章").onLast().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTextGone("目录与批注")
    }
}
