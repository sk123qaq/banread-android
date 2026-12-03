package app.banread.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AnnotationTokensTest {

    @Test
    fun `bookmark token is recognized case insensitively and trimmed`() {
        assertTrue(AnnotationTokens.isBookmark("BOOKMARK"))
        assertTrue(AnnotationTokens.isBookmark("  bookmark  "))
        assertTrue(AnnotationTokens.isBookmark("BookMark"))
        assertFalse(AnnotationTokens.isBookmark("YELLOW"))
        assertFalse(AnnotationTokens.isBookmark("SOLID:BOOKMARK"))
        assertFalse(AnnotationTokens.isBookmark(""))
    }

    @Test
    fun `encode produces background solid and wavy tokens`() {
        assertEquals("YELLOW", AnnotationTokens.encode(HighlightStyle.BACKGROUND, "yellow"))
        assertEquals("GREEN", AnnotationTokens.encode(HighlightStyle.BACKGROUND, " green "))
        assertEquals("SOLID:BLUE", AnnotationTokens.encode(HighlightStyle.SOLID, "blue"))
        assertEquals("WAVY:PINK", AnnotationTokens.encode(HighlightStyle.WAVY, "pink"))
    }

    @Test
    fun `encode falls back to yellow for blank color keys`() {
        assertEquals("YELLOW", AnnotationTokens.encode(HighlightStyle.BACKGROUND, "   "))
        assertEquals("SOLID:YELLOW", AnnotationTokens.encode(HighlightStyle.SOLID, ""))
    }

    @Test
    fun `parseStyle recognizes all supported prefixes and legacy spellings`() {
        assertEquals(HighlightStyle.BACKGROUND, AnnotationTokens.parseStyle("YELLOW"))
        assertEquals(HighlightStyle.BACKGROUND, AnnotationTokens.parseStyle(""))
        assertEquals(HighlightStyle.SOLID, AnnotationTokens.parseStyle("SOLID:BLUE"))
        assertEquals(HighlightStyle.SOLID, AnnotationTokens.parseStyle("solid_underline:blue"))
        assertEquals(HighlightStyle.WAVY, AnnotationTokens.parseStyle("WAVY:PINK"))
        assertEquals(HighlightStyle.WAVY, AnnotationTokens.parseStyle("wavy_underline:pink"))
        assertEquals(HighlightStyle.BACKGROUND, AnnotationTokens.parseStyle("BOOKMARK"))
    }

    @Test
    fun `parseColorKey strips style prefix and upper cases with yellow fallback`() {
        assertEquals("YELLOW", AnnotationTokens.parseColorKey("yellow"))
        assertEquals("BLUE", AnnotationTokens.parseColorKey("SOLID:blue"))
        assertEquals("PINK", AnnotationTokens.parseColorKey("WAVY_UNDERLINE:pink"))
        assertEquals("YELLOW", AnnotationTokens.parseColorKey(""))
        assertEquals("YELLOW", AnnotationTokens.parseColorKey("SOLID:"))
    }

    @Test
    fun `encode and parse round trip for every style`() {
        HighlightStyle.entries.forEach { style ->
            val token = AnnotationTokens.encode(style, "purple")
            assertEquals(style, AnnotationTokens.parseStyle(token))
            assertEquals("PURPLE", AnnotationTokens.parseColorKey(token))
        }
    }

    @Test
    fun `typography profile keeps justify default and accepts left alignment`() {
        val base = TypographyProfile(
            fontFamily = "",
            fontSizeSp = 18f,
            lineHeightMultiplier = 1.6f,
            paragraphSpacingDp = 8f,
            horizontalMarginDp = 20f,
        )
        assertEquals(TextAlignment.JUSTIFY, base.textAlignment)
        assertEquals(TextAlignment.LEFT, base.copy(textAlignment = TextAlignment.LEFT).textAlignment)
    }
}
