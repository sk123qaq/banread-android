package app.banread.app

import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.data.resolveEffectiveReaderTheme
import app.banread.app.ui.reader.ReflowReaderViewModel
import app.banread.app.ui.reader.ReaderLoadState
import app.banread.app.ui.reader.ReaderSheet
import app.banread.model.AnnotationTokens
import app.banread.model.BlockId
import app.banread.model.BookSearchHit
import app.banread.model.ChapterOrdinal
import app.banread.model.HighlightStyle
import app.banread.model.NoteLogEntry
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.TextAlignment
import app.banread.model.TextQuote
import app.banread.model.WorkId
import app.banread.reader.AnnotationClickEvent
import app.banread.reader.SelectionRect
import app.banread.reader.TextSelectionEvent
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

@OptIn(ExperimentalCoroutinesApi::class)
class W22ReflowReaderLoopTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val workId = WorkId("w_w22")

    private fun subject(
        notes: List<NoteLogEntry> = emptyList(),
        surface: FakeReflowSurfaceController = FakeReflowSurfaceController(),
    ): Triple<ReflowReaderViewModel, FakeReaderEngine, InMemoryAppPreferencesStore> {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "流式闭环"))
        }
        val engine = FakeReaderEngine()
        engine.mergedRemoteNotes += notes
        val prefs = InMemoryAppPreferencesStore()
        val vm = ReflowReaderViewModel(workId, vault, engine, surface, null, prefs)
        return Triple(vm, engine, prefs)
    }

    @Test
    fun `bookmark toggles on the current page and never shows up as a highlight`() = runTest {
        val (vm, engine, _) = subject()
        advanceUntilIdle()

        vm.toggleBookmark()
        advanceUntilIdle()

        assertEquals(AnnotationTokens.BOOKMARK, engine.savedAnnotations.last().third.first)
        assertTrue(vm.uiState.value.annotations.isEmpty())
        assertEquals(1, vm.uiState.value.bookmarks.size)
        assertTrue(vm.uiState.value.isCurrentLocationBookmarked)
        assertEquals("已添加书签", vm.uiState.value.statusBanner)

        vm.toggleBookmark()
        advanceUntilIdle()

        assertEquals(1, engine.deletedAnnotationIds.size)
        assertTrue(vm.uiState.value.bookmarks.isEmpty())
        assertFalse(vm.uiState.value.isCurrentLocationBookmarked)
        assertEquals("已取消书签", vm.uiState.value.statusBanner)
    }

    @Test
    fun `a bookmark without block id does not collide with other pages`() = runTest {
        val bookmark = NoteLogEntry(
            noteId = "note-bookmark-no-block",
            workId = workId,
            deviceId = app.banread.model.DeviceId("fake-android"),
            anchor = ReadingAnchor.ReflowCfi(
                ordinal = ChapterOrdinal(2),
                href = "OEBPS/ch_02.xhtml",
                progression = 0f,
                totalProgression = 0f,
                cfi = "",
                textQuote = TextQuote("", "", ""),
                blockId = null,
            ),
            colorToken = AnnotationTokens.BOOKMARK,
            comment = "第 2 章",
            updatedAtEpochMs = 1_500L,
        )
        val (vm, engine, _) = subject(notes = listOf(bookmark))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isCurrentLocationBookmarked)

        engine.goTo(
            ReadingAnchor.ReflowCfi(
                ordinal = ChapterOrdinal(2),
                href = "OEBPS/ch_02.xhtml",
                progression = 0.5f,
                totalProgression = 0.5f,
                cfi = "",
                textQuote = TextQuote("", "", ""),
                blockId = null,
            ),
            0L,
        )
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isCurrentLocationBookmarked)

        vm.toggleBookmark()
        advanceUntilIdle()

        assertTrue(engine.deletedAnnotationIds.isEmpty())
        assertEquals(2, vm.uiState.value.bookmarks.size)
        assertTrue(vm.uiState.value.isCurrentLocationBookmarked)
    }

    @Test
    fun `highlight styles encode into the stored color token and editing rewrites it`() = runTest {
        val note = noteFor(AnnotationTokens.encode(HighlightStyle.BACKGROUND, "YELLOW"))
        val surface = FakeReflowSurfaceController()
        val (vm, engine, _) = subject(listOf(note), surface)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.annotations.size)

        surface.emitSelection(selection())
        advanceUntilIdle()
        vm.selectHighlightStyle(HighlightStyle.WAVY)
        vm.highlightSelectionWithStyle("BLUE")
        advanceUntilIdle()
        assertEquals("WAVY:BLUE", engine.savedAnnotations.last().third.first)

        vm.openEditAnnotation(note)
        assertNotNull(vm.uiState.value.editingAnnotation)

        vm.updateEditingAnnotationStyle(HighlightStyle.SOLID)
        vm.updateEditingAnnotationColor("PINK")
        advanceUntilIdle()
        assertEquals("SOLID:PINK", engine.updatedAnnotations.last().second)
        assertEquals("SOLID:PINK", vm.uiState.value.editingAnnotation?.colorToken)

        vm.openEditNoteForAnnotation()
        assertTrue(vm.uiState.value.showNoteEditorForAnnotation)
        vm.saveEditingAnnotationComment("这里埋了伏笔")
        advanceUntilIdle()
        assertEquals("这里埋了伏笔", engine.updatedAnnotations.last().third)
        assertEquals("已保存笔记", vm.uiState.value.statusBanner)

        vm.deleteAnnotationById(note.noteId)
        advanceUntilIdle()
        assertTrue(engine.deletedAnnotationIds.contains(note.noteId))
        assertTrue(vm.uiState.value.annotations.none { it.noteId == note.noteId })
        assertEquals("已删除批注", vm.uiState.value.statusBanner)
    }

    @Test
    fun `tapping an existing highlight opens its editor through the bridge event`() = runTest {
        val note = noteFor(AnnotationTokens.encode(HighlightStyle.SOLID, "GREEN"))
        val (vm, _, _) = subject(listOf(note))
        advanceUntilIdle()

        vm.onAnnotationClicked(AnnotationClickEvent(note.noteId))

        assertEquals(note.noteId, vm.uiState.value.editingAnnotation?.noteId)
        assertFalse(vm.uiState.value.hudVisible)
    }

    @Test
    fun `markdown export groups annotations by chapter with style and notes`() = runTest {
        val (vm, _, _) = subject(
            listOf(noteFor(AnnotationTokens.encode(HighlightStyle.WAVY, "PINK"), comment = "风暴将至")),
        )
        advanceUntilIdle()

        val markdown = vm.exportAnnotationsMarkdown()

        assertTrue(markdown.contains("批注"))
        assertTrue(markdown.contains("第 2 章"))
        assertTrue(markdown.contains("波浪线"))
        assertTrue(markdown.contains("风暴将至"))
    }

    @Test
    fun `in book search debounces then jumps to the hit with a pulse and closes the panel`() = runTest {
        val (vm, engine, _) = subject()
        advanceUntilIdle()
        val hit = BookSearchHit(
            ordinal = ChapterOrdinal(3),
            chapterTitle = "第 3 章",
            blockId = BlockId("B09"),
            cfi = "",
            snippet = "灯盏在风里晃了一下",
            matchStart = 0,
            matchEnd = 2,
        )
        engine.searchHits = listOf(hit)

        vm.openSearch()
        assertEquals(app.banread.app.ui.reader.ReaderSheet.SEARCH, vm.uiState.value.activeSheet)

        vm.updateSearchQuery("灯盏")
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.searchResults.size)
        assertFalse(vm.uiState.value.isSearching)

        vm.jumpToSearchHit(hit)
        advanceUntilIdle()
        val (anchor, pulse) = engine.goToCalls.last()
        assertEquals(ChapterOrdinal(3), anchor.ordinal)
        assertEquals(1_600L, pulse)
        assertEquals(app.banread.app.ui.reader.ReaderSheet.NONE, vm.uiState.value.activeSheet)
        assertTrue(vm.uiState.value.searchResults.isEmpty())
    }

    @Test
    fun `chapter navigation and the progress slider map onto outline ordinals`() = runTest {
        val (vm, engine, _) = subject()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.hasNextChapter)

        vm.goToNextChapter()
        advanceUntilIdle()
        assertEquals(ChapterOrdinal(3), engine.goToCalls.last().first.ordinal)

        vm.goToPreviousChapter()
        advanceUntilIdle()
        assertEquals(ChapterOrdinal(2), engine.goToCalls.last().first.ordinal)

        vm.jumpToBookProgress(1f)
        advanceUntilIdle()
        assertEquals(ChapterOrdinal(11), engine.goToCalls.last().first.ordinal)
        assertTrue(vm.uiState.value.progressPercent > 0)
    }

    @Test
    fun `changing chapters from the built in toc keeps the reader on screen`() = runTest {
        val (vm, _, _) = subject()
        advanceUntilIdle()
        vm.openSheet(app.banread.app.ui.reader.ReaderSheet.TOC)
        assertEquals(app.banread.app.ui.reader.ReaderSheet.TOC, vm.uiState.value.activeSheet)

        vm.setTocTab(app.banread.app.ui.reader.ReaderTocTab.BOOKMARKS)
        assertEquals(app.banread.app.ui.reader.ReaderTocTab.BOOKMARKS, vm.uiState.value.tocTab)

        vm.jumpToChapter(ChapterOrdinal(10))
        vm.dismissSheet()
        advanceUntilIdle()

        assertEquals(app.banread.app.ui.reader.ReaderSheet.NONE, vm.uiState.value.activeSheet)
        assertEquals(ChapterOrdinal(10), vm.uiState.value.sessionState.currentCursor?.ordinal)
    }

    @Test
    fun `a failing open surfaces an error state and retry reopens the session`() = runTest {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary(workId.raw, "打不开"))
        }
        val engine = FakeReaderEngine()
        engine.openError = IllegalStateException("书页损坏")
        val vm = ReflowReaderViewModel(
            workId,
            vault,
            engine,
            FakeReflowSurfaceController(),
            null,
            InMemoryAppPreferencesStore(),
        )
        advanceUntilIdle()

        assertEquals(ReaderLoadState.ERROR, vm.uiState.value.loadState)
        assertTrue(vm.uiState.value.loadErrorMessage.contains("书页损坏"))

        engine.openError = null
        vm.retryOpen()
        advanceUntilIdle()

        assertEquals(ReaderLoadState.READY, vm.uiState.value.loadState)
        assertTrue(vm.uiState.value.loadErrorMessage.isEmpty())
        assertEquals(2, engine.openCalls)
    }

    @Test
    fun `keep screen on and system dark follow preferences and switch the reader theme`() = runTest {
        val (vm, _, prefs) = subject()
        advanceUntilIdle()

        vm.setKeepScreenOn(true)
        assertTrue(vm.uiState.value.keepScreenOn)
        assertTrue(prefs.state.value.keepScreenOn)

        vm.setFollowSystemDark(true)
        vm.onSystemDarkModeChanged(true)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.followSystemDark)
        assertEquals(ReaderTheme.SLATE_NIGHT, vm.uiState.value.theme)

        vm.onSystemDarkModeChanged(false)
        advanceUntilIdle()
        assertEquals(ReaderTheme.SEPIA_WARM, vm.uiState.value.theme)
    }

    @Test
    fun `text alignment persists into the typography profile`() = runTest {
        val (vm, engine, prefs) = subject()
        advanceUntilIdle()

        vm.setTextAlignment(TextAlignment.LEFT)
        advanceUntilIdle()

        assertEquals(TextAlignment.LEFT, prefs.state.value.typography.textAlignment)
        assertEquals(TextAlignment.LEFT, engine.appliedTypographies.last().textAlignment)
    }

    @Test
    fun `resolve effective theme keeps explicit night themes when the system is light`() {
        assertEquals(ReaderTheme.SEPIA_WARM, resolveEffectiveReaderTheme(ReaderTheme.SEPIA_WARM, false, true))
        assertEquals(ReaderTheme.SLATE_NIGHT, resolveEffectiveReaderTheme(ReaderTheme.PAPER_LIGHT, true, true))
        assertEquals(ReaderTheme.SEPIA_WARM, resolveEffectiveReaderTheme(ReaderTheme.AMOLED_BLACK, true, false))
        assertEquals(ReaderTheme.PAPER_LIGHT, resolveEffectiveReaderTheme(ReaderTheme.PAPER_LIGHT, true, false))
        assertEquals(ReaderTheme.SLATE_NIGHT, resolveEffectiveReaderTheme(ReaderTheme.SLATE_NIGHT, true, true))
    }

    @Test
    fun `a search hit without cfi or block id jumps safely and hides the hud`() = runTest {
        val (vm, engine, _) = subject()
        advanceUntilIdle()
        vm.openSearch()
        vm.updateSearchQuery("灯盏")
        advanceUntilIdle()
        val hit = BookSearchHit(
            ordinal = ChapterOrdinal(4),
            chapterTitle = "第 4 章",
            blockId = null,
            cfi = "",
            snippet = "灯盏",
        )

        vm.jumpToSearchHit(hit)
        advanceUntilIdle()

        assertEquals(ChapterOrdinal(4), engine.goToCalls.last().first.ordinal)
        assertFalse(vm.uiState.value.hudVisible)
        assertEquals(ReaderSheet.NONE, vm.uiState.value.activeSheet)
    }

    @Test
    fun `drawer and annotation jumps hide the hud while chapter buttons keep it`() = runTest {
        val note = noteFor(AnnotationTokens.encode(HighlightStyle.BACKGROUND, "YELLOW"))
        val (vm, _, _) = subject(listOf(note))
        advanceUntilIdle()

        vm.openSheet(ReaderSheet.TOC)
        assertTrue(vm.uiState.value.hudVisible)
        vm.jumpToChapter(ChapterOrdinal(5))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.hudVisible)

        vm.openSheet(ReaderSheet.TOC)
        vm.jumpToAnnotation(note)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.hudVisible)
        assertNull(vm.uiState.value.editingAnnotation)

        vm.openSheet(ReaderSheet.TOC)
        vm.goToNextChapter()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.hudVisible)
    }

    @Test
    fun `a fresh highlight is listed immediately and can open its editor`() = runTest {
        val surface = FakeReflowSurfaceController()
        val (vm, _, _) = subject(surface = surface)
        advanceUntilIdle()

        surface.emitSelection(selection())
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.activeSelection)

        vm.highlightSelection("YELLOW")
        advanceUntilIdle()

        val created = vm.uiState.value.annotations.single()
        assertEquals("YELLOW", created.colorToken)

        surface.emitAnnotationClick(AnnotationClickEvent(created.noteId))
        advanceUntilIdle()
        assertEquals(created.noteId, vm.uiState.value.editingAnnotation?.noteId)
    }

    @Test
    fun `tapping the page center closes the highlight editor without opening the hud`() = runTest {
        val note = noteFor(AnnotationTokens.encode(HighlightStyle.WAVY, "BLUE"))
        val (vm, _, _) = subject(listOf(note))
        advanceUntilIdle()
        vm.openEditAnnotation(note)
        assertEquals(note.noteId, vm.uiState.value.editingAnnotation?.noteId)

        vm.onTapCenterZone()

        assertNull(vm.uiState.value.editingAnnotation)
        assertFalse(vm.uiState.value.showNoteEditorForAnnotation)
        assertFalse(vm.uiState.value.hudVisible)
    }

    @Test
    fun `choosing a light theme turns off follow system dark in a dark system`() = runTest {
        val (vm, _, prefs) = subject()
        advanceUntilIdle()
        vm.setFollowSystemDark(true)
        vm.onSystemDarkModeChanged(true)
        advanceUntilIdle()
        assertEquals(ReaderTheme.SLATE_NIGHT, vm.uiState.value.theme)

        vm.applyTheme(ReaderTheme.PAPER_LIGHT)
        advanceUntilIdle()

        assertFalse(prefs.state.value.followSystemDark)
        assertEquals(ReaderTheme.PAPER_LIGHT, vm.uiState.value.theme)
        assertEquals(ReaderTheme.PAPER_LIGHT, prefs.state.value.theme)
    }

    private fun selection(): TextSelectionEvent = TextSelectionEvent(
        anchor = ReadingAnchor.ReflowCfi(
            ordinal = ChapterOrdinal(2),
            href = "OEBPS/ch_02.xhtml",
            progression = 0.2f,
            totalProgression = 0.2f,
            cfi = "",
            textQuote = TextQuote("前文", "灯盏在风里晃了一下", "后文"),
            blockId = BlockId("B02"),
        ),
        boundingRect = SelectionRect(left = 10f, top = 20f, right = 90f, bottom = 40f),
        selectedText = "灯盏在风里晃了一下",
    )

    private fun noteFor(
        colorToken: String,
        comment: String = "",
    ): NoteLogEntry =
        NoteLogEntry(
            noteId = "note-seed-$colorToken-$comment",
            workId = workId,
            deviceId = app.banread.model.DeviceId("fake-android"),
            anchor = ReadingAnchor.ReflowCfi(
                ordinal = ChapterOrdinal(2),
                href = "OEBPS/ch_02.xhtml",
                progression = 0.1f,
                totalProgression = 0.1f,
                cfi = "",
                textQuote = TextQuote("", "灯盏在风里晃了一下", ""),
                blockId = BlockId("B02"),
            ),
            colorToken = colorToken,
            comment = comment,
            updatedAtEpochMs = 2_000L,
        )
}
