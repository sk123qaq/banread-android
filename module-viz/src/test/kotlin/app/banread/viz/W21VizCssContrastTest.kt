package app.banread.viz

import app.banread.model.ReaderTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class W21VizCssContrastTest {

    private val required = listOf(
        "--on-accent", "--on-pine", "--on-danger", "--on-indigo",
        "--teal", "--earth", "--camp-zone-bg", "--zoom-hint-bg", "--zoom-hint-fg",
    )

    @Test
    fun `every viz theme resolves the new contrast and hint tokens`() {
        for (theme in ReaderTheme.entries) {
            val vars = VizThemeTokens.resolve(theme).cssVariables
            for (token in required) {
                assertTrue("$theme missing $token", vars.containsKey(token))
            }
        }
    }

    @Test
    fun `css uses tokens for hints roles and touch sizing`() {
        val css = File("src/main/assets/viz/mobile_viz_host.css").readText()
        for (token in required) {
            assertTrue("css missing $token", css.contains("$token:"))
        }
        assertTrue(css.contains(".spatial-zoom-hint"))
        assertTrue(css.contains("var(--zoom-hint-bg)"))
        assertTrue(css.contains("var(--zoom-hint-fg)"))
        assertTrue(css.contains("var(--on-pine)"))
        assertTrue(css.contains("var(--on-accent)"))
        assertTrue(css.contains("var(--camp-zone-bg)"))
        assertTrue(css.contains("var(--earth)"))
        assertTrue(css.contains("var(--teal)"))
        assertTrue(css.contains("min-height: 36px"))
        assertFalse(css.contains("#F7F5EE"))
        assertFalse(css.contains("rgba(24, 24, 23, 0.84)"))
    }

    @Test
    fun `renderer keeps palette values in css variables`() {
        val js = File("src/main/assets/viz/diagram_renderer.js").readText()
        assertTrue(js.contains("'var(--earth)'"))
        assertTrue(js.contains("'var(--teal)'"))
        assertFalse(js.contains("'#7c4d2b'"))
        assertFalse(js.contains("'#2b6a7c'"))
    }
}
