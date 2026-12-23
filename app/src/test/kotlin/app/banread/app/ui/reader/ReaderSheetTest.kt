package app.banread.app.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderSheetTest {

    @Test
    fun `sheet panel height fractions match reader layouts`() {
        assertEquals(0.46f, ReaderSheet.TYPOGRAPHY.panelHeightFraction())
        assertEquals(0.50f, ReaderSheet.THEME.panelHeightFraction())
        assertEquals(0.56f, ReaderSheet.MORE.panelHeightFraction())
        assertNull(ReaderSheet.NONE.panelHeightFraction())
        assertNull(ReaderSheet.TOC.panelHeightFraction())
        assertNull(ReaderSheet.SEARCH.panelHeightFraction())
    }
}
