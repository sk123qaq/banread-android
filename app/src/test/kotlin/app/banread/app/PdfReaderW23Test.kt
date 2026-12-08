package app.banread.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ColorMatrix
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.detail.BookDetailViewModel
import app.banread.app.ui.pdf.PdfSwipeAction
import app.banread.app.ui.pdf.PdfTapAction
import app.banread.app.ui.pdf.classifyPdfSwipeAction
import app.banread.app.ui.pdf.classifyPdfTapAction
import app.banread.app.ui.pdf.clampPdfPan
import app.banread.app.ui.pdf.computeFittedPageSize
import app.banread.app.ui.pdf.computeRenderTargetWidthPx
import app.banread.app.ui.pdf.effectiveContentBox
import app.banread.app.ui.pdf.mapFullPageRectToVisible
import app.banread.app.ui.pdf.mapVisibleRectToFullPage
import app.banread.app.ui.pdf.pdfNightInvertColorMatrix
import app.banread.app.ui.pdf.PdfReaderViewModel
import app.banread.model.ChapterOrdinal
import app.banread.model.NormalizedRect
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.ReadingSurfaceMode
import app.banread.model.WorkId
import app.banread.reader.PdfAnnotationOverlay
import app.banread.reader.RenderedPdfPage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PdfReaderW23Test {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @Test
    fun `effective content box falls back to the full page when crop is off or degenerate`() {
        val box = NormalizedRect(0.1f, 0.2f, 0.9f, 0.85f)

        assertEquals(NormalizedRect(0f, 0f, 1f, 1f), effectiveContentBox(box, autoCropEnabled = false))
        assertEquals(
            NormalizedRect(0f, 0f, 1f, 1f),
            effectiveContentBox(NormalizedRect(0.6f, 0.1f, 0.5f, 0.9f), autoCropEnabled = true),
        )
        assertEquals(box, effectiveContentBox(box, autoCropEnabled = true))
        assertEquals(
            NormalizedRect(0f, 0f, 1f, 0.5f),
            effectiveContentBox(NormalizedRect(-0.3f, -0.2f, 1.4f, 0.5f), autoCropEnabled = true),
        )
    }

    @Test
    fun `annotation boxes map between the full page and the cropped canvas`() {
        val box = NormalizedRect(0.2f, 0.1f, 0.8f, 0.9f)
        val highlight = NormalizedRect(0.4f, 0.4f, 0.6f, 0.5f)

        val visible = mapFullPageRectToVisible(highlight, box)
        assertNotNull(visible)
        val mapped = visible!!
        assertEquals(1f / 3f, mapped.left, 0.0001f)
        assertEquals(3f / 8f, mapped.top, 0.0001f)
        assertEquals(2f / 3f, mapped.right, 0.0001f)
        assertEquals(0.5f, mapped.bottom, 0.0001f)

        val roundTrip = mapVisibleRectToFullPage(mapped, box)
        assertEquals(highlight.left, roundTrip.left, 0.0001f)
        assertEquals(highlight.top, roundTrip.top, 0.0001f)
        assertEquals(highlight.right, roundTrip.right, 0.0001f)
        assertEquals(highlight.bottom, roundTrip.bottom, 0.0001f)
        assertNull(mapFullPageRectToVisible(NormalizedRect(0.85f, 0.4f, 0.95f, 0.6f), box))
    }

    @Test
    fun `fit size honours both landscape and portrait containers without clipping`() {
        val portrait = computeFittedPageSize(containerWidth = 1080f, containerHeight = 1920f, pageAspect = 0.7f)
        assertEquals(1080f, portrait.first, 0.01f)
        assertTrue(portrait.second <= 1920f)

        val landscape = computeFittedPageSize(containerWidth = 1920f, containerHeight = 1080f, pageAspect = 0.7f)
        assertTrue(landscape.first <= 1920f)
        assertTrue(landscape.second <= 1080f)
        assertEquals(0.7f, landscape.first / landscape.second, 0.0001f)
    }

    @Test
    fun `pan clamp keeps zoomed pages inside the viewport and resets at base scale`() {
        assertEquals(0f to 0f, clampPdfPan(120f, -80f, 1f, 1080f, 1920f, 1080f, 1920f))

        val (x, y) = clampPdfPan(9_000f, -9_000f, 2f, 1080f, 1920f, 1080f, 1920f)
        assertEquals(540f, x, 0.01f)
        assertEquals(-960f, y, 0.01f)

        val (smallX, smallY) = clampPdfPan(400f, 300f, 1.2f, 500f, 400f, 1080f, 1920f)
        assertEquals(0f, smallX, 0.01f)
        assertEquals(0f, smallY, 0.01f)
    }

    @Test
    fun `render target width grows with zoom and respects the bitmap cap`() {
        val full = NormalizedRect(0f, 0f, 1f, 1f)
        assertEquals(1080, computeRenderTargetWidthPx(1080, 1f, full))
        assertEquals(2160, computeRenderTargetWidthPx(1080, 2f, full))
        assertEquals(2880, computeRenderTargetWidthPx(1080, 5f, full))
        assertEquals(320, computeRenderTargetWidthPx(300, 0.4f, full))

        val cropped = NormalizedRect(0.25f, 0.1f, 0.75f, 0.9f)
        assertEquals(2160, computeRenderTargetWidthPx(1080, 1f, cropped))
    }

    @Test
    fun `night invert matrix maps paper dark and ink light while amoled keeps pure black`() {
        val slate = pdfNightInvertColorMatrix(isAmoled = false)
        val amoled = pdfNightInvertColorMatrix(isAmoled = true)

        val slatePaper = applyMatrix(slate, 255f, 255f, 255f)
        val slateInk = applyMatrix(slate, 0f, 0f, 0f)
        assertEquals(20f, slatePaper.first, 1f)
        assertEquals(234f, slateInk.first, 1f)
        assertEquals(slatePaper.first, slatePaper.second, 0.5f)
        assertEquals(slateInk.second, slateInk.third, 0.5f)

        val amoledPaper = applyMatrix(amoled, 255f, 255f, 255f)
        val amoledInk = applyMatrix(amoled, 0f, 0f, 0f)
        assertEquals(0f, amoledPaper.first, 1f)
        assertEquals(234f, amoledInk.first, 1f)
        assertEquals(1f, amoled.values[18], 0.0001f)
    }

    @Test
    fun `tap and swipe classification follows the immersive reader rules`() {
        assertEquals(PdfTapAction.HIDE_HUD, classifyPdfTapAction(10f, 1000f, hudVisible = true, zoomScale = 1f))
        assertEquals(PdfTapAction.TOGGLE_HUD, classifyPdfTapAction(10f, 1000f, hudVisible = false, zoomScale = 2f))
        assertEquals(PdfTapAction.PREV_PAGE, classifyPdfTapAction(100f, 1000f, hudVisible = false, zoomScale = 1f))
        assertEquals(PdfTapAction.NEXT_PAGE, classifyPdfTapAction(900f, 1000f, hudVisible = false, zoomScale = 1f))
        assertEquals(PdfTapAction.TOGGLE_HUD, classifyPdfTapAction(500f, 1000f, hudVisible = false, zoomScale = 1f))

        assertEquals(PdfSwipeAction.NEXT_PAGE, classifyPdfSwipeAction(-240f, 20f, 120f, 1f))
        assertEquals(PdfSwipeAction.PREV_PAGE, classifyPdfSwipeAction(240f, 20f, 120f, 1f))
        assertEquals(PdfSwipeAction.NONE, classifyPdfSwipeAction(-240f, 20f, 120f, 1.4f))
        assertEquals(PdfSwipeAction.NONE, classifyPdfSwipeAction(-80f, 4f, 120f, 1f))
        assertEquals(PdfSwipeAction.NONE, classifyPdfSwipeAction(-150f, 200f, 120f, 1f))
    }

    @Test
    fun `scanned pdf without reflowable assets never opens the text pipeline`() = runTest {
        val scene = pdfScene("w23_scanned", isScannedPdf = true)
        assertFalse(scene.viewModel.uiState.value.canReflow)
        assertEquals(0, scene.vault.prepareTextPdfReflowCalls)

        scene.viewModel.switchToTextReflowMode()

        assertFalse(scene.viewModel.uiState.value.shouldSwitchToReflowScreen)
        assertEquals(0, scene.vault.prepareTextPdfReflowCalls)
        assertTrue(scene.viewModel.uiState.value.statusBanner.orEmpty().contains("框选图问"))
    }

    @Test
    fun `page jump clamps to the page count, resets zoom, and clears the pending crop`() = runTest {
        val scene = pdfScene("w23_jump", isScannedPdf = false, supportedModes = setOf(ReadingSurfaceMode.PDF_FIXED))
        scene.viewModel.setZoomAndPan(2.4f, 40f, -20f)

        scene.viewModel.jumpToPage(99)

        assertEquals(4, scene.controller.lastGoToPage)
        assertEquals(4, scene.viewModel.uiState.value.viewportState.pageIndex)
        assertEquals(1f, scene.viewModel.uiState.value.viewportState.zoomScale, 0.0001f)
        assertNull(scene.viewModel.uiState.value.pendingCropRect)
    }

    @Test
    fun `bookmarks write and delete the BOOKMARK annotation`() = runTest {
        val scene = pdfScene("w23_bookmark", isScannedPdf = false)
        assertFalse(scene.viewModel.uiState.value.isCurrentPageBookmarked)

        scene.viewModel.toggleCurrentPageBookmark()
        assertTrue(scene.viewModel.uiState.value.isCurrentPageBookmarked)
        assertEquals(1, scene.engine.savedAnnotations.size)
        assertEquals("BOOKMARK", scene.engine.savedAnnotations.single().third.first)
        assertEquals(1, scene.viewModel.uiState.value.bookmarkedPages.size)
        assertTrue(scene.viewModel.uiState.value.statusBanner.orEmpty().contains("已添加第 1 页书签"))

        scene.viewModel.toggleCurrentPageBookmark()
        assertFalse(scene.viewModel.uiState.value.isCurrentPageBookmarked)
        assertEquals(1, scene.engine.deletedNoteIds.size)
        assertTrue(scene.viewModel.uiState.value.statusBanner.orEmpty().contains("已取消第 1 页书签"))
    }

    @Test
    fun `render failures surface a readable message and retry recovers`() = runTest {
        val scene = pdfScene("w23_error", isScannedPdf = false)
        scene.controller.renderHandler = { throw IllegalStateException("native renderer exploded") }
        scene.viewModel.retryLoadOrRender()

        assertFalse(scene.viewModel.uiState.value.isLoading)
        assertNotNull(scene.viewModel.uiState.value.renderErrorMessage)
        assertFalse(scene.viewModel.uiState.value.renderErrorMessage!!.contains("IllegalStateException"))

        scene.controller.renderHandler = { width ->
            RenderedPdfPage(
                pageIndex = 1,
                bitmap = Bitmap.createBitmap(width, 800, Bitmap.Config.ARGB_8888),
                contentBox = NormalizedRect(0f, 0f, 1f, 1f),
                overlays = emptyList(),
            )
        }
        scene.viewModel.retryLoadOrRender()

        assertNull(scene.viewModel.uiState.value.renderErrorMessage)
        assertFalse(scene.viewModel.uiState.value.isLoading)
        assertEquals(1, scene.viewModel.uiState.value.renderedPage?.pageIndex)
    }

    @Test
    fun `broken file without page count reports the corrupt pdf message`() = runTest {
        val scene = pdfScene("w23_broken", isScannedPdf = false)
        scene.controller.setPageCount(0)
        scene.controller.renderHandler = { null }

        scene.viewModel.retryLoadOrRender()

        assertEquals(
            "无法解析或渲染该 PDF 页面，请检查文件是否损坏",
            scene.viewModel.uiState.value.renderErrorMessage,
        )
    }

    @Test
    fun `vlm follow up keeps the multi turn context and saves the answer as a book note`() = runTest {
        val scene = pdfScene("w23_vlm", isScannedPdf = true)
        val region = NormalizedRect(0.2f, 0.3f, 0.6f, 0.55f)
        scene.viewModel.setPendingCropRect(region)
        scene.viewModel.onCropRegionPngReady(byteArrayOf(1, 2, 3))
        scene.viewModel.submitScannedRegionQuestion("这块图示说明了什么？")

        assertEquals(1, scene.viewModel.uiState.value.vlmTurns.size)
        assertFalse(scene.viewModel.uiState.value.isVlmStreaming)
        assertEquals(region, scene.viewModel.uiState.value.lastSubmittedCropRect)

        scene.viewModel.updateVlmFollowUpInput("作者为什么选这个颜色？")
        scene.viewModel.submitVlmFollowUp()

        assertEquals(2, scene.viewModel.uiState.value.vlmTurns.size)
        assertEquals(2, scene.companion.scannedRegionQuestions.size)
        val followUpPrompt = scene.companion.scannedRegionQuestions.last()
        assertTrue(followUpPrompt.contains("当前追问"))
        assertTrue(followUpPrompt.contains("这块图示说明了什么？"))
        assertTrue(followUpPrompt.contains("作者为什么选这个颜色？"))

        scene.viewModel.saveVlmAnswerAsBookNote()

        val saved = scene.engine.savedAnnotations.last()
        assertEquals("YELLOW", saved.third.first)
        val anchor = saved.second as ReadingAnchor.PdfPage
        assertEquals(0, anchor.pageIndex)
        assertEquals(listOf(region), anchor.normalizedBoxes)
        assertTrue(scene.viewModel.uiState.value.statusBanner.orEmpty().contains("已存入本书第 1 页笔记"))
    }

    @Test
    fun `detail view model opens unified reader engine with pdf mode for fixed layout books`() = runTest {
        val workId = WorkId("w23_detail")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w23_detail", "PDF 书", format = "PDF"))
        }
        val engine = FakeReaderEngine()

        val viewModel = BookDetailViewModel(
            workId = workId,
            libraryVault = vault,
            readerEngine = engine,
            profileRegistry = loadTestProfileRegistry(),
        )

        assertTrue(viewModel.uiState.value.summary?.supportedModes?.contains(ReadingSurfaceMode.PDF_FIXED) == true)
        viewModel.onContinueReadingClicked()
        assertEquals(1, engine.openCalls)
        assertEquals(listOf(ReadingSurfaceMode.PDF_FIXED), engine.openModes)
    }

    private fun applyMatrix(matrix: ColorMatrix, r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        val values = matrix.values
        fun channel(row: Int): Float =
            values[row * 5] * r + values[row * 5 + 1] * g + values[row * 5 + 2] * b + values[row * 5 + 4]
        return Triple(channel(0), channel(1), channel(2))
    }

    private class PdfScene(
        val vault: FakeLibraryVault,
        val engine: FakeReaderEngine,
        val controller: FakePdfSurfaceController,
        val companion: FakeCompanionEngine,
        val viewModel: PdfReaderViewModel,
    )

    private fun pdfScene(
        id: String,
        isScannedPdf: Boolean,
        supportedModes: Set<ReadingSurfaceMode> = setOf(ReadingSurfaceMode.PDF_FIXED),
    ): PdfScene {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(
                sampleWorkSummary(id, "PDF 样本", format = "PDF", isScannedPdf = isScannedPdf).copy(
                    supportedModes = supportedModes,
                ),
            )
        }
        val engine = FakeReaderEngine()
        val controller = FakePdfSurfaceController()
        val registry = loadTestProfileRegistry()
        val companion = FakeCompanionEngine(registry)
        val viewModel = PdfReaderViewModel(
            workId = WorkId(id),
            libraryVault = vault,
            readerEngine = engine,
            pdfSurfaceController = controller,
            companionEngine = companion,
            appPreferences = InMemoryAppPreferencesStore(),
        )
        return PdfScene(vault, engine, controller, companion, viewModel)
    }

    @Test
    fun `theme change flows through preferences into the engine`() = runTest {
        val scene = pdfScene("w23_theme", isScannedPdf = false)
        scene.viewModel.applyTheme(ReaderTheme.SLATE_NIGHT)

        assertEquals(ReaderTheme.SLATE_NIGHT, scene.viewModel.uiState.value.currentTheme)
        assertEquals(ReaderTheme.SLATE_NIGHT, scene.engine.appliedThemes.last())
    }

    @Test
    fun `invert toggle and hud controls stay in sync with the surface controller`() = runTest {
        val scene = pdfScene("w23_hud", isScannedPdf = false)
        assertFalse(scene.viewModel.uiState.value.hudVisible)

        scene.viewModel.toggleHud()
        assertTrue(scene.viewModel.uiState.value.hudVisible)
        scene.viewModel.openPageJumpDialog()
        assertTrue(scene.viewModel.uiState.value.showPageJumpDialog)
        scene.viewModel.dismissPageJumpDialog()
        assertFalse(scene.viewModel.uiState.value.showPageJumpDialog)

        scene.viewModel.toggleCropMode()
        assertTrue(scene.viewModel.uiState.value.cropModeEnabled)
        assertFalse(scene.viewModel.uiState.value.hudVisible)

        scene.viewModel.toggleInvertColors()
        assertEquals(true, scene.controller.lastInvertColors)
        assertTrue(scene.viewModel.uiState.value.viewportState.invertColors)
    }

    @Test
    fun `saving a vlm answer refreshes the page overlays immediately`() = runTest {
        val scene = pdfScene("w23_overlay", isScannedPdf = true)
        scene.engine.onSaveAnnotation = { _, anchor, token, comment ->
            val pageIndex = (anchor as ReadingAnchor.PdfPage).pageIndex
            val boxes = anchor.normalizedBoxes.ifEmpty {
                listOf(NormalizedRect(0.1f, 0.1f, 0.4f, 0.2f))
            }
            scene.controller.overlaysByPage[pageIndex] = listOf(
                PdfAnnotationOverlay("note_saved", token, comment, boxes),
            )
        }
        scene.controller.renderHandler = { width ->
            RenderedPdfPage(
                pageIndex = 0,
                bitmap = Bitmap.createBitmap(width.coerceIn(8, 120), 120, Bitmap.Config.ARGB_8888),
                contentBox = NormalizedRect(0f, 0f, 1f, 1f),
                overlays = scene.controller.annotationsForPage(0),
            )
        }
        scene.viewModel.retryLoadOrRender()
        assertNotNull(scene.viewModel.uiState.value.renderedPage)
        scene.viewModel.onCropRegionPngReady(byteArrayOf(9))
        scene.viewModel.submitScannedRegionQuestion("这页讲了什么？")
        assertEquals(1, scene.viewModel.uiState.value.vlmTurns.size)

        scene.viewModel.saveVlmAnswerAsBookNote()

        val overlays = scene.viewModel.uiState.value.renderedPage?.overlays
        assertEquals(1, overlays?.size)
        assertTrue(overlays!!.single().comment.contains("这页讲了什么？"))
    }

    @Test
    fun `external overlayRevision bump refreshes visible pdf page overlays and bookmarks without re-render`() = runTest {
        val scene = pdfScene("w23_rev", isScannedPdf = false)
        scene.controller.renderHandler = { width ->
            RenderedPdfPage(
                pageIndex = 0,
                bitmap = Bitmap.createBitmap(width.coerceIn(8, 120), 120, Bitmap.Config.ARGB_8888),
                contentBox = NormalizedRect(0f, 0f, 1f, 1f),
                overlays = scene.controller.annotationsForPage(0),
            )
        }
        scene.viewModel.retryLoadOrRender()
        val rendersBefore = scene.controller.renderCalls
        assertEquals(0, scene.viewModel.uiState.value.renderedPage?.overlays?.size)
        assertFalse(scene.viewModel.uiState.value.isCurrentPageBookmarked)

        val remoteBox = NormalizedRect(0.2f, 0.3f, 0.6f, 0.4f)
        scene.controller.overlaysByPage[0] = listOf(
            PdfAnnotationOverlay("remote_n1", "YELLOW", "远端合入批注", listOf(remoteBox)),
        )
        scene.engine.mergedRemoteNotes += app.banread.model.NoteLogEntry(
            noteId = "remote_bm_0",
            workId = WorkId("w23_rev"),
            deviceId = app.banread.model.DeviceId("desktop"),
            anchor = ReadingAnchor.PdfPage(ChapterOrdinal(1), pageIndex = 0, normalizedBoxes = emptyList()),
            colorToken = "BOOKMARK",
            comment = "第 1 页书签",
            updatedAtEpochMs = 10_000L,
        )
        scene.controller.bumpOverlayRevision()

        val refreshedOverlays = scene.viewModel.uiState.value.renderedPage?.overlays
        assertEquals(rendersBefore, scene.controller.renderCalls)
        assertEquals(1, refreshedOverlays?.size)
        assertEquals("远端合入批注", refreshedOverlays!!.single().comment)
        assertTrue(scene.viewModel.uiState.value.isCurrentPageBookmarked)
    }
}
