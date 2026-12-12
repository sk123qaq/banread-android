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
        val text = "**Bold** `code` *italic* [B01] [原文] [补充] [举例]"
        val annotated = inlineMarkdownAnnotatedString(text, { Color.Red }, Color.LightGray)
        assertEquals("Bold code italic [B01] [原文] [补充] [举例]", annotated.text)
        val styles = annotated.spanStyles.map { it.item }
        assertTrue(styles.any { it.fontWeight == FontWeight.SemiBold })
        assertTrue(styles.any { it.fontFamily == FontFamily.Monospace && it.background == Color.LightGray })
        assertTrue(styles.any { it.fontStyle == FontStyle.Italic })
        assertTrue(styles.count { it.color == Color.Red } == 3)
        assertTrue(text.contains("[B01]"))
    }

    @Test
    fun `reusable decoder handles packed padded resized and unreadable frames`() {
        val decoder = ReusableQrFrameDecoder()
        val matrix = MultiFormatWriter().encode("https://example.com/share", BarcodeFormat.QR_CODE, 160, 160)
        assertNull(decoder.decode(ByteBuffer.wrap(ByteArray(32 * 32)), 32, 32, 32))
        assertEquals("https://example.com/share", decoder.decode(ByteBuffer.wrap(frame(matrix)), matrix.width, matrix.height, matrix.width))
        assertEquals("https://example.com/share", decoder.decode(ByteBuffer.wrap(frame(matrix, padding = 17)), matrix.width, matrix.height, matrix.width + 17))
        val larger = MultiFormatWriter().encode("https://example.com/larger", BarcodeFormat.QR_CODE, 240, 240)
        assertEquals("https://example.com/larger", decoder.decode(ByteBuffer.wrap(frame(larger, padding = 9)), larger.width, larger.height, larger.width + 9))
        assertNull(decoder.decode(ByteBuffer.wrap(ByteArray(32 * 32)), 32, 32, 32))
        assertEquals("https://example.com/share", decoder.decode(ByteBuffer.wrap(frame(matrix)), matrix.width, matrix.height, matrix.width))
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
