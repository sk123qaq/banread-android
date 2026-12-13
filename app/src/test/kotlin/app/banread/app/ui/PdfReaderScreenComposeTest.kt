package app.banread.app.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import app.banread.app.FakeCompanionEngine
import app.banread.app.FakeLibraryVault
import app.banread.app.FakePdfSurfaceController
import app.banread.app.FakeReaderEngine
import app.banread.app.MainDispatcherRule
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.loadTestProfileRegistry
import app.banread.app.sampleWorkSummary
import app.banread.app.ui.pdf.PdfReaderScreen
import app.banread.app.ui.pdf.PdfReaderViewModel
import app.banread.model.NormalizedRect
import app.banread.reader.RenderedPdfPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class PdfReaderScreenComposeTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `pdf reader toggles auto crop, night invert, and advances pages`() {
        val work = sampleWorkSummary("pdf_1", "算法图解", format = "PDF")
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(work)
        }
        val engine = FakeReaderEngine()
        val controller = FakePdfSurfaceController().apply {
            setPageCount(2)
            setAutoCrop(false)
            renderHandler = { _ ->
                val vp = viewportState.value
                RenderedPdfPage(
                    pageIndex = vp.pageIndex,
                    bitmap = Bitmap.createBitmap(100, 140, Bitmap.Config.ARGB_8888),
                    contentBox = NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f),
                    overlays = emptyList(),
                )
            }
        }
        val companion = FakeCompanionEngine(loadTestProfileRegistry())
        val prefs = InMemoryAppPreferencesStore()
        val viewModel = PdfReaderViewModel(
            workId = work.workId,
            libraryVault = vault,
            readerEngine = engine,
            pdfSurfaceController = controller,
            companionEngine = companion,
            appPreferences = prefs,
        )

        composeRule.setContent {
            BanReadTestHost {
                PdfReaderScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onSwitchedToReflow = {},
                    onOpenSettingsForVision = {},
                )
            }
        }

        composeRule.waitForTag("pdf_page_stage")
        val treeDump = composeRule.onRoot().printToString()
        assertTrue("Expected 1 / 2 displayed. Tree:\n$treeDump", runCatching {
            composeRule.onNodeWithText("1 / 2").assertIsDisplayed()
        }.isSuccess)
        composeRule.onNodeWithText("1 / 2 · 已裁白边").assertDoesNotExist()

        composeRule.onNodeWithTag("pdf_page_stage").performTouchInput { click(center) }
        composeRule.waitForText("自动裁白边")
        composeRule.onNodeWithText("自动裁白边").assertIsNotSelected()
        composeRule.onNodeWithText("夜间反色").assertIsNotSelected()

        composeRule.onNodeWithText("自动裁白边").performClick()
        composeRule.waitForIdle()
        assertTrue(controller.viewportState.value.autoCropEnabled)
        composeRule.onNodeWithText("自动裁白边").assertIsSelected()

        composeRule.onNodeWithTag("pdf_page_stage").performTouchInput {
            click(Offset(width * 0.5f, height * 0.5f))
        }
        composeRule.waitForText("1 / 2 · 已裁白边")

        composeRule.onNodeWithTag("pdf_page_stage").performTouchInput { click(center) }
        composeRule.waitForText("夜间反色")
        composeRule.onNodeWithText("夜间反色").performClick()
        composeRule.waitForIdle()
        assertTrue(controller.viewportState.value.invertColors)
        composeRule.onNodeWithText("夜间反色").assertIsSelected()

        composeRule.onNodeWithText("夜间反色").performClick()
        composeRule.waitForIdle()
        assertFalse(controller.viewportState.value.invertColors)
        composeRule.onNodeWithText("夜间反色").assertIsNotSelected()

        composeRule.onNodeWithContentDescription("下一页").performClick()
        composeRule.waitForText("2 / 2 ▾")
        assertEquals(1, controller.viewportState.value.pageIndex)

        composeRule.onNodeWithTag("pdf_page_stage").performTouchInput { click(center) }
        composeRule.waitForText("2 / 2 · 已裁白边")
    }
}
