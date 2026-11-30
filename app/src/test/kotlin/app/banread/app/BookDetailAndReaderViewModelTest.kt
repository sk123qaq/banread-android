package app.banread.app

import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.detail.BookDetailViewModel
import app.banread.app.ui.reader.ReaderSheet
import app.banread.app.ui.reader.ReflowReaderViewModel
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterOutlineItem
import app.banread.model.ChapterRole
import app.banread.model.FootnoteDetail
import app.banread.model.FootnoteLink
import app.banread.model.ReadProfileId
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.TextQuote
import app.banread.model.WorkId
import app.banread.reader.FootnoteClickEvent
import app.banread.reader.SelectionRect
import app.banread.reader.TextSelectionEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailAndReaderViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @Test
    fun `BookDetailViewModel handles perspective override, collapsed frontBack, and direct TOC jump without anti-spoiler dialog`() = runTest {
        val workId = WorkId("w_detail")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_detail", "测试小说"))
        }
        val reader = FakeReaderEngine()
        reader.initialOrdinalByWork[workId.raw] = ChapterOrdinal(3)
        val registry = loadTestProfileRegistry()

        val vm = BookDetailViewModel(workId, vault, reader, registry)

        assertFalse(vm.uiState.value.frontBackExpanded)
        vm.toggleFrontBackExpanded()
        assertTrue(vm.uiState.value.frontBackExpanded)

        assertEquals("03", ChapterOrdinal(3).twoDigit())
        assertEquals("10", ChapterOrdinal(10).twoDigit())

        vm.selectPerspective(ReadProfileId("literature"), "drama")
        assertEquals(ReadProfileId("literature"), vm.uiState.value.activeProfile?.readType)
        assertEquals("drama", vm.uiState.value.outline?.literatureSubKind)

        val ch10 = ChapterOutlineItem(ChapterOrdinal(10), "第 10 章", ChapterRole.BODY, 15)
        vm.onChapterClicked(ch10)
        assertEquals(ChapterOrdinal(10), reader.activeState.value.currentCursor?.ordinal)
        assertEquals(ChapterOrdinal(10), reader.goToCalls.last().first.ordinal)
        assertEquals(ReadingSurfaceMode.REFLOWABLE, vm.uiState.value.pendingNavigationMode)
        assertEquals(ChapterOrdinal(10), vm.uiState.value.currentOrdinal)
    }

    @Test
    fun `ReflowReaderViewModel supports zero-reload theme-typo updates, selection highlight, and footnote roundtrip`() = runTest {
        val workId = WorkId("w_reader")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_reader", "钟楼秘事"))
            footnotes["#fn-45"] = FootnoteDetail(
                link = FootnoteLink(
                    id = "fn-45",
                    workId = workId,
                    sourceChapterOrdinal = ChapterOrdinal(2),
                    sourceBlockId = BlockId("B02"),
                    marker = "45",
                    targetChapterOrdinal = ChapterOrdinal(11),
                    targetBlockId = BlockId("B03"),
                    previewText = "修缮志引文",
                ),
                targetChapterTitle = "全书注释",
                fullNoteText = "民国十三年《沪西修缮志》载，钟楼发条曾更换瑞士机芯。",
            )
        }
        val reader = FakeReaderEngine()
        val surface = FakeReflowSurfaceController()
        val prefs = InMemoryAppPreferencesStore()

        val vm = ReflowReaderViewModel(workId, vault, reader, surface, null, prefs)

        vm.applyTheme(ReaderTheme.EINK_HIGH_CONTRAST)
        assertEquals(ReaderTheme.EINK_HIGH_CONTRAST, reader.appliedThemes.last())
        vm.updateTypography(vm.uiState.value.typography.copy(fontSizeSp = 22f, squeezeChinesePunctuation = true))
        assertEquals(22f, reader.appliedTypographies.last().fontSizeSp, 0.01f)

        val selAnchor = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(2),
            href = "OEBPS/ch_02.xhtml",
            progression = 0.4f,
            totalProgression = 0.2f,
            cfi = "epubcfi(/6/4!/4/4)",
            textQuote = TextQuote("", "铜钥匙背面的缺口", ""),
            blockId = BlockId("B02"),
        )
        surface.emitSelection(TextSelectionEvent(selAnchor, "铜钥匙背面的缺口", SelectionRect(0f, 0f, 100f, 20f)))
        assertNotNull(vm.uiState.value.activeSelection)
        vm.highlightSelection("YELLOW")
        assertNull(vm.uiState.value.activeSelection)
        assertEquals("YELLOW", reader.savedAnnotations.last().third.first)

        surface.emitFootnote(FootnoteClickEvent(ChapterOrdinal(2), "#fn-45"))
        assertNotNull(vm.uiState.value.activeFootnote)
        vm.jumpToFullFootnoteNote()
        assertNull(vm.uiState.value.activeFootnote)
        assertNotNull(vm.uiState.value.preFootnoteReturnAnchor)
        assertEquals(ChapterOrdinal(11), reader.goToCalls.last().first.ordinal)

        vm.returnToPreFootnoteLocation()
        assertNull(vm.uiState.value.preFootnoteReturnAnchor)
        assertEquals(ChapterOrdinal(2), reader.goToCalls.last().first.ordinal)
    }

    @Test
    fun `reader sheets are mutually exclusive and typography clamps to reader ranges`() = runTest {
        val workId = WorkId("w_sheets")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_sheets", "面板测试"))
        }
        val reader = FakeReaderEngine()
        val surface = FakeReflowSurfaceController()
        val prefs = InMemoryAppPreferencesStore()
        val vm = ReflowReaderViewModel(workId, vault, reader, surface, null, prefs)

        assertEquals(ReaderSheet.NONE, vm.uiState.value.activeSheet)
        vm.openSheet(ReaderSheet.TYPOGRAPHY)
        assertEquals(ReaderSheet.TYPOGRAPHY, vm.uiState.value.activeSheet)
        vm.openSheet(ReaderSheet.THEME)
        assertEquals(ReaderSheet.THEME, vm.uiState.value.activeSheet)
        vm.toggleMoreSheet()
        assertEquals(ReaderSheet.MORE, vm.uiState.value.activeSheet)
        vm.toggleMoreSheet()
        assertEquals(ReaderSheet.NONE, vm.uiState.value.activeSheet)
        vm.openSheet(ReaderSheet.TOC)
        vm.dismissSheet()
        assertEquals(ReaderSheet.NONE, vm.uiState.value.activeSheet)

        vm.updateTypography(
            vm.uiState.value.typography.copy(
                fontSizeSp = 99f,
                lineHeightMultiplier = 0.2f,
                paragraphSpacingDp = -4f,
                horizontalMarginDp = 200f,
            ),
        )
        val applied = reader.appliedTypographies.last()
        assertEquals(36f, applied.fontSizeSp, 0.01f)
        assertEquals(1.2f, applied.lineHeightMultiplier, 0.01f)
        assertEquals(0f, applied.paragraphSpacingDp, 0.01f)
        assertEquals(40f, applied.horizontalMarginDp, 0.01f)
        assertEquals(36f, prefs.state.value.typography.fontSizeSp, 0.01f)
    }

    @Test
    fun `ReflowReaderViewModel skips redundant open when already open on REFLOWABLE and preserves currentCursor`() = runTest {
        val workId = WorkId("w_preopen")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_preopen", "预打开小说"))
        }
        val reader = FakeReaderEngine()
        reader.initialOrdinalByWork[workId.raw] = ChapterOrdinal(3)
        reader.open(workId, ReadingSurfaceMode.REFLOWABLE)
        val jumpedAnchor = vault.resolveAnchor(workId, ChapterOrdinal(10), BlockId("B01"))
        reader.goTo(jumpedAnchor)
        assertEquals(1, reader.openCalls)

        val surface = FakeReflowSurfaceController()
        val prefs = InMemoryAppPreferencesStore()
        val vm = ReflowReaderViewModel(workId, vault, reader, surface, null, prefs)

        assertEquals(1, reader.openCalls)
        assertEquals(ChapterOrdinal(10), vm.uiState.value.sessionState.currentCursor?.ordinal)

        vm.reopenSurface()
        assertEquals(2, reader.openCalls)

        prefs.setTheme(ReaderTheme.SLATE_NIGHT)
        vm.syncPreferencesAndOutline()
        assertEquals(2, reader.openCalls)
        assertEquals(ReaderTheme.SLATE_NIGHT, reader.appliedThemes.last())
    }

    @Test
    fun `BookDetailViewModel chapter click opens and navigates directly to target chapter ordinal`() = runTest {
        val workId = WorkId("w_toc_direct")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "目录跳转测试"))
        }
        val reader = FakeReaderEngine()
        reader.initialOrdinalByWork[workId.raw] = ChapterOrdinal(10)
        val registry = loadTestProfileRegistry()

        val vm = BookDetailViewModel(workId, vault, reader, registry)
        val ch3 = ChapterOutlineItem(ChapterOrdinal(3), "第 3 章", ChapterRole.BODY, 12)
        vm.onChapterClicked(ch3)

        assertEquals(ReadingSurfaceMode.REFLOWABLE, vm.uiState.value.pendingNavigationMode)
        assertEquals(ChapterOrdinal(3), vm.uiState.value.currentOrdinal)
        assertEquals(1, reader.openCalls)
        assertEquals(1, reader.goToCalls.size)
        val targetAnchor = reader.goToCalls.single().first as ReadingAnchor.ReflowCfi
        assertEquals(ChapterOrdinal(3), targetAnchor.ordinal)
        assertEquals("OEBPS/ch_03.xhtml", targetAnchor.href)
    }

    @Test
    fun `ReflowReaderViewModel activeHighlightBlockId stays null on open and page turns and clears on close or navigation`() = runTest {
        val workId = WorkId("w_active_block")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "局部伴读高亮测试"))
        }
        val reader = FakeReaderEngine()
        val surface = FakeReflowSurfaceController()
        val prefs = InMemoryAppPreferencesStore()

        val vm = ReflowReaderViewModel(workId, vault, reader, surface, null, prefs)
        assertNull(vm.uiState.value.activeHighlightBlockId)

        vm.onNextPage()
        assertNull(vm.uiState.value.activeHighlightBlockId)
        vm.onPrevPage()
        assertNull(vm.uiState.value.activeHighlightBlockId)

        val selAnchor = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(2),
            href = "OEBPS/ch_02.xhtml",
            progression = 0.35f,
            totalProgression = 0.2f,
            cfi = "epubcfi(/6/4!/4/6)",
            textQuote = TextQuote("", "选中段落", ""),
            blockId = BlockId("B05"),
        )
        vm.setActiveHighlightForAnchor(selAnchor)
        assertEquals(BlockId("B05"), vm.uiState.value.activeHighlightBlockId)

        vm.onNextPage()
        assertNull(vm.uiState.value.activeHighlightBlockId)

        vm.setActiveHighlightBlock(BlockId("B06"))
        assertEquals(BlockId("B06"), vm.uiState.value.activeHighlightBlockId)
        vm.onPrevPage()
        assertNull(vm.uiState.value.activeHighlightBlockId)

        vm.setActiveHighlightBlock(BlockId("B07"))
        assertEquals(BlockId("B07"), vm.uiState.value.activeHighlightBlockId)
        reader.goTo(vault.resolveAnchor(workId, ChapterOrdinal(3), BlockId("B01")))
        assertNull(vm.uiState.value.activeHighlightBlockId)

        vm.setActiveHighlightBlock(BlockId("B08"))
        assertEquals(BlockId("B08"), vm.uiState.value.activeHighlightBlockId)
        vm.setActiveHighlightBlock(null)
        assertNull(vm.uiState.value.activeHighlightBlockId)
    }

    @Test
    fun `ReflowReaderViewModel throttles slider previewTypography, flushes on commitTypography, and skips redundant syncPreferencesAndOutline`() = runTest {
        val workId = WorkId("w_slider_throttle")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "滑块节流测试"))
        }
        val reader = FakeReaderEngine()
        val surface = FakeReflowSurfaceController()
        val prefs = InMemoryAppPreferencesStore()

        val testDispatcher = StandardTestDispatcher(testScheduler)
        kotlinx.coroutines.Dispatchers.setMain(testDispatcher)

        val vm = ReflowReaderViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = reader,
            surfaceController = surface,
            fontManager = null,
            appPreferences = prefs,
            typoThrottleMs = 60L,
        )
        advanceUntilIdle()

        // First syncPreferencesAndOutline with unchanged prefs must not emit duplicate applyAppearance.
        val appearanceCallsAfterOpen = reader.applyAppearanceCalls
        assertEquals(1, appearanceCallsAfterOpen)
        vm.syncPreferencesAndOutline()
        advanceUntilIdle()
        assertEquals(1, reader.applyAppearanceCalls)

        // Rapid slider drags update UI immediately while coalescing CSS pushes to 60ms window.
        reader.appliedTypographies.clear()
        val base = vm.uiState.value.typography
        vm.previewTypography(base.copy(fontSizeSp = 19f))
        assertEquals(19f, vm.uiState.value.typography.fontSizeSp, 0.01f)
        advanceTimeBy(20L)

        vm.previewTypography(base.copy(fontSizeSp = 21f))
        assertEquals(21f, vm.uiState.value.typography.fontSizeSp, 0.01f)
        advanceTimeBy(20L)

        vm.previewTypography(base.copy(fontSizeSp = 24f))
        assertEquals(24f, vm.uiState.value.typography.fontSizeSp, 0.01f)
        assertEquals("Should not push mid-window before 60ms", 0, reader.appliedTypographies.size)

        advanceTimeBy(30L)
        advanceUntilIdle()
        assertEquals(1, reader.appliedTypographies.size)
        assertEquals(24f, reader.appliedTypographies.single().fontSizeSp, 0.01f)

        // commitTypography immediately pushes the final value on finger lift.
        vm.previewTypography(base.copy(fontSizeSp = 26f))
        vm.commitTypography()
        advanceUntilIdle()
        assertEquals(2, reader.appliedTypographies.size)
        assertEquals(26f, reader.appliedTypographies.last().fontSizeSp, 0.01f)
        assertEquals(26f, prefs.state.value.typography.fontSizeSp, 0.01f)
    }

    @Test
    fun `BookDetailViewModel restores persisted chapter ordinal on cold start before engine open`() = runTest {
        val workId = WorkId("w_cold_progress")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "持久化进度测试"))
        }
        val reader = FakeReaderEngine().apply {
            persistedProgressByWork[workId.raw] = app.banread.model.DeviceProgressShard(
                workId = workId,
                deviceId = app.banread.model.DeviceId("test-device"),
                cursor = ReadingAnchor.ReflowCfi(
                    ordinal = ChapterOrdinal(7),
                    href = "OEBPS/ch_07.xhtml",
                    progression = 0.42f,
                    totalProgression = 0.55f,
                    cfi = "epubcfi(/6/14!/4/8)",
                    textQuote = TextQuote("", "第七章正文", ""),
                    blockId = BlockId("B04"),
                ),
                updatedAtEpochMs = 2_000L,
            )
        }
        val registry = loadTestProfileRegistry()

        val vm = BookDetailViewModel(workId, vault, reader, registry)
        assertEquals(ChapterOrdinal(7), vm.uiState.value.currentOrdinal)
    }

    @Test
    fun `ReflowReaderViewModel setPaginationMode persists preference and syncs engine appearance`() = runTest {
        val workId = WorkId("w_pagination_sync")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "翻页模式持久化测试"))
        }
        val reader = FakeReaderEngine()
        val surface = FakeReflowSurfaceController()
        val prefs = InMemoryAppPreferencesStore()

        val vm = ReflowReaderViewModel(workId, vault, reader, surface, null, prefs)
        vm.setPaginationMode(app.banread.reader.PaginationMode.VERTICAL_SCROLL)

        assertEquals(app.banread.reader.PaginationMode.VERTICAL_SCROLL, prefs.state.value.paginationMode)
        assertEquals(app.banread.reader.PaginationMode.VERTICAL_SCROLL, reader.appliedPaginationModes.last())
    }

    @Test
    fun `BookDetailViewModel does not mark the first chapter as reading without saved progress`() = runTest {
        val workId = WorkId("w_fresh_import")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "新导入的书"))
        }
        val reader = FakeReaderEngine()

        val vm = BookDetailViewModel(workId, vault, reader, loadTestProfileRegistry())

        val outline = vm.uiState.value.outline
        assertNotNull(outline)
        assertTrue(outline!!.bodyChapters.isNotEmpty())
        assertNull(vm.uiState.value.currentOrdinal)
    }

    @Test
    fun `BookDetailViewModel marks the saved cursor chapter as reading when progress exists`() = runTest {
        val workId = WorkId("w_saved_progress")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "读过的书"))
        }
        val reader = FakeReaderEngine().apply {
            persistedProgressByWork[workId.raw] = app.banread.model.DeviceProgressShard(
                workId = workId,
                deviceId = app.banread.model.DeviceId("test-device"),
                cursor = ReadingAnchor.ReflowCfi(
                    ordinal = ChapterOrdinal(4),
                    href = "OEBPS/ch_04.xhtml",
                    progression = 0.1f,
                    totalProgression = 0.3f,
                    cfi = "epubcfi(/6/8!/4/2)",
                    textQuote = TextQuote("", "第四章正文", ""),
                    blockId = BlockId("B04"),
                ),
                updatedAtEpochMs = 3_000L,
            )
        }

        val vm = BookDetailViewModel(workId, vault, reader, loadTestProfileRegistry())

        assertEquals(ChapterOrdinal(4), vm.uiState.value.currentOrdinal)
    }
}
