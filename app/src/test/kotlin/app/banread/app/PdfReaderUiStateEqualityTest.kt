package app.banread.app

import app.banread.app.ui.pdf.PdfReaderUiState
import app.banread.app.ui.pdf.PdfVlmMessage
import app.banread.model.WorkId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PdfReaderUiStateEqualityTest {

    private val workId = WorkId("B0001")

    @Test
    fun `states with equal crop bytes are equal and share a hash code`() {
        val base = PdfReaderUiState(workId = workId, title = "扫描版", isScannedPdf = true)
        val left = base.copy(activeCropPngBytes = byteArrayOf(1, 2, 3, 4))
        val right = base.copy(activeCropPngBytes = byteArrayOf(1, 2, 3, 4))

        assertEquals(left, right)
        assertEquals(left.hashCode(), right.hashCode())
        assertEquals(left, left.copy())
    }

    @Test
    fun `different crop bytes make the states different`() {
        val base = PdfReaderUiState(workId = workId, title = "扫描版", isScannedPdf = true)

        assertNotEquals(
            base.copy(activeCropPngBytes = byteArrayOf(1, 2, 3)),
            base.copy(activeCropPngBytes = byteArrayOf(3, 2, 1)),
        )
        assertNotEquals(
            base.copy(activeCropPngBytes = byteArrayOf(1, 2, 3)),
            base.copy(activeCropPngBytes = null),
        )
    }

    @Test
    fun `w2-3 interaction fields participate in equality and hashing`() {
        val base = PdfReaderUiState(workId = workId, title = "扫描版", isScannedPdf = true)

        val hudState = base.copy(hudVisible = true)
        assertNotEquals(base, hudState)
        assertNotEquals(base.hashCode(), hudState.hashCode())

        val bookmarked = base.copy(bookmarkedPages = setOf(1, 2), isCurrentPageBookmarked = true)
        assertNotEquals(base, bookmarked)
        assertNotEquals(base.hashCode(), bookmarked.hashCode())

        val turns = listOf(PdfVlmMessage(id = "vlm_1", question = "这页讲了什么？", answer = "解析结论"))
        val withTurns = base.copy(vlmTurns = turns, vlmAnswerMarkdown = "解析结论")
        assertNotEquals(base, withTurns)
        assertNotEquals(withTurns, withTurns.copy(vlmTurns = turns + PdfVlmMessage(id = "vlm_2", question = "继续")))
        assertEquals(withTurns, withTurns.copy())
        assertEquals(withTurns.hashCode(), withTurns.copy().hashCode())

        val failed = base.copy(renderErrorMessage = "无法读取 PDF 文件，请检查文件是否损坏")
        assertNotEquals(base, failed)
        assertNotEquals(base.hashCode(), failed.hashCode())
        assertNotEquals(failed, failed.copy(renderErrorMessage = null))
    }
}
