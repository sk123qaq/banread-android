package app.banread.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import app.banread.app.ui.components.inlineMarkdownAnnotatedString
import app.banread.app.ui.settings.ReusableQrFrameDecoder
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class W33InlineAndQrTest {
    @Test
    fun `inline markdown preserves chips and tags while styling bold code and italic`() {
        val text = "**Bold** `code` *italic* *斜体* *x* 2 * 3 * 4 [B01] [原文] [补充] [举例]"
        val annotated = inlineMarkdownAnnotatedString(text, { Color.Red }, Color.LightGray)
        assertEquals("Bold code italic 斜体 x 2 * 3 * 4 [B01] [原文] [补充] [举例]", annotated.text)
        val styles = annotated.spanStyles
        assertTrue(styles.any { it.item.fontWeight == FontWeight.SemiBold })
        assertTrue(styles.any { it.item.fontFamily == FontFamily.Monospace && it.item.background == Color.LightGray })
        val italicSpans = styles.filter { it.item.fontStyle == FontStyle.Italic }
            .map { annotated.text.substring(it.start, it.end) }
        assertEquals(listOf("italic", "斜体", "x"), italicSpans)
        assertTrue(styles.count { it.item.color == Color.Red } == 3)
        assertTrue(text.contains("[B01]"))

        val mathOnly = inlineMarkdownAnnotatedString("2 * 3 * 4 = 24", { Color.Red }, Color.LightGray)
        assertEquals("2 * 3 * 4 = 24", mathOnly.text)
        assertTrue(mathOnly.spanStyles.none { it.item.fontStyle == FontStyle.Italic })
    }

    @Test
    fun `reusable decoder handles packed padded resized unpadded last row and unreadable frames`() {
        val decoder = ReusableQrFrameDecoder()
        val matrix = MultiFormatWriter().encode("https://example.com/share", BarcodeFormat.QR_CODE, 160, 160)
        assertNull(decoder.decode(ByteBuffer.wrap(ByteArray(32 * 32)), 32, 32, 32))
        assertEquals("https://example.com/share", decoder.decode(ByteBuffer.wrap(frame(matrix)), matrix.width, matrix.height, matrix.width))
        assertEquals("https://example.com/share", decoder.decode(ByteBuffer.wrap(frame(matrix, padding = 17)), matrix.width, matrix.height, matrix.width + 17))

        val stride = matrix.width + 17
        val unpaddedLastRow = frame(matrix, padding = 17).copyOf((matrix.height - 1) * stride + matrix.width)
        assertEquals(
            "https://example.com/share",
            decoder.decode(ByteBuffer.wrap(unpaddedLastRow), matrix.width, matrix.height, stride, pixelStride = 1),
        )

        val pixelStride2RowStride = matrix.width * 2 + 8
        val unpaddedPixelStride2 = framePixelStride2(matrix, pixelStride2RowStride)
            .copyOf((matrix.height - 1) * pixelStride2RowStride + (matrix.width - 1) * 2 + 1)
        assertEquals(
            "https://example.com/share",
            decoder.decode(ByteBuffer.wrap(unpaddedPixelStride2), matrix.width, matrix.height, pixelStride2RowStride, pixelStride = 2),
        )
        assertNull(
            decoder.decode(ByteBuffer.wrap(unpaddedPixelStride2.copyOf(unpaddedPixelStride2.size - 1)), matrix.width, matrix.height, pixelStride2RowStride, pixelStride = 2),
        )

        val larger = MultiFormatWriter().encode("https://example.com/larger", BarcodeFormat.QR_CODE, 240, 240)
        assertEquals("https://example.com/larger", decoder.decode(ByteBuffer.wrap(frame(larger, padding = 9)), larger.width, larger.height, larger.width + 9))
        assertNull(decoder.decode(ByteBuffer.wrap(ByteArray(32 * 32)), 32, 32, 32))
        assertEquals("https://example.com/share", decoder.decode(ByteBuffer.wrap(frame(matrix)), matrix.width, matrix.height, matrix.width))
    }

    private fun framePixelStride2(matrix: BitMatrix, rowStride: Int): ByteArray {
        return ByteArray(rowStride * matrix.height).also { frame ->
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    frame[y * rowStride + x * 2] = if (matrix[x, y]) 0 else 0xFF.toByte()
                }
            }
        }
    }

    private fun frame(matrix: BitMatrix, padding: Int = 0): ByteArray {
        val stride = matrix.width + padding
        return ByteArray(stride * matrix.height).also { frame ->
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    frame[y * stride + x] = if (matrix[x, y]) 0 else 0xFF.toByte()
                }
            }
        }
    }
}
