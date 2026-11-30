package app.banread.app

import app.banread.app.ui.settings.formatShareSizeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareSizeFormatTest {

    @Test
    fun `formats real bytes with one decimal and trims trailing zero`() {
        assertEquals("512 B", formatShareSizeText(512L))
        assertEquals("1 KB", formatShareSizeText(1024L))
        assertEquals("3 KB", formatShareSizeText(3072L))
        assertEquals("1.5 KB", formatShareSizeText(1536L))
        assertEquals("3 MB", formatShareSizeText(3L * 1024L * 1024L))
        assertEquals("1.5 MB", formatShareSizeText(1024L * 1024L + 512L * 1024L))
    }

    @Test
    fun `unknown sizes are omitted instead of showing a made up number`() {
        assertNull(formatShareSizeText(null))
        assertNull(formatShareSizeText(0L))
    }
}
