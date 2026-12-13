package app.banread.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ByteSizeFormatterTest {

    @Test
    fun `formatCompact formats zero, negative, bytes, KB, MB, and GB deterministically`() {
        assertEquals("0 B", ByteSizeFormatter.formatCompact(-42L))
        assertEquals("0 B", ByteSizeFormatter.formatCompact(0L))
        assertEquals("512 B", ByteSizeFormatter.formatCompact(512L))
        assertEquals("1 KB", ByteSizeFormatter.formatCompact(1024L))
        assertEquals("1 KB", ByteSizeFormatter.formatCompact(1536L))
        assertEquals("3 KB", ByteSizeFormatter.formatCompact(3072L))
        assertEquals("1.5 MB", ByteSizeFormatter.formatCompact(1024L * 1024L + 512L * 1024L))
        assertEquals("3.0 MB", ByteSizeFormatter.formatCompact(3L * 1024L * 1024L))
        assertEquals("1.50 GB", ByteSizeFormatter.formatCompact(1024L * 1024L * 1024L + 512L * 1024L * 1024L))
    }

    @Test
    fun `formatNullableOneDecimal omits null or non-positive sizes and trims trailing zero`() {
        assertNull(ByteSizeFormatter.formatNullableOneDecimal(null))
        assertNull(ByteSizeFormatter.formatNullableOneDecimal(0L))
        assertNull(ByteSizeFormatter.formatNullableOneDecimal(-10L))
        assertEquals("512 B", ByteSizeFormatter.formatNullableOneDecimal(512L))
        assertEquals("1 KB", ByteSizeFormatter.formatNullableOneDecimal(1024L))
        assertEquals("1.5 KB", ByteSizeFormatter.formatNullableOneDecimal(1536L))
        assertEquals("3 MB", ByteSizeFormatter.formatNullableOneDecimal(3L * 1024L * 1024L))
        assertEquals("1.5 MB", ByteSizeFormatter.formatNullableOneDecimal(1024L * 1024L + 512L * 1024L))
        assertEquals("2 GB", ByteSizeFormatter.formatNullableOneDecimal(2L * 1024L * 1024L * 1024L))
    }
}
