package app.banread.app

import app.banread.app.ui.pdf.PdfReaderUiState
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
}
