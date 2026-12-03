package app.banread.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.theme.BanReadPalette
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.model.ReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class W21ThemeAndA11yGuardTest {

    private fun ratio(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private fun assertContrast(palette: BanReadPalette, background: Color, foreground: Color) {
        val value = ratio(background, foreground)
        assertTrue(
            "${palette.readerTheme}: contrast $value below AA 4.5",
            value >= 4.5f,
        )
    }

    @Test
    fun `contrast foreground tokens meet wcag aa on their own accents`() {
        for (palette in listOf(
            BanReadPalettes.PAPER_LIGHT,
            BanReadPalettes.SEPIA_WARM,
            BanReadPalettes.EINK_HIGH_CONTRAST,
            BanReadPalettes.SLATE_NIGHT,
            BanReadPalettes.AMOLED_BLACK,
        )) {
            assertContrast(palette, palette.cinnabar, palette.onAccent)
            assertContrast(palette, palette.pine, palette.onPine)
            assertContrast(palette, palette.danger, palette.onDanger)
            assertContrast(palette, palette.indigo, palette.onIndigo)
        }
    }

    @Test
    fun `night theme and manifest keep splash wiring`() {
        val night = File("src/main/res/values-night/themes.xml").readText()
        assertTrue(night.contains("Theme.BanRead.Starting"))
        assertTrue(night.contains("#131720"))

        val day = File("src/main/res/values/themes.xml").readText()
        assertTrue(day.contains("Theme.BanRead.Starting"))
        assertTrue(day.contains("#F4F1E8"))
        assertTrue(day.contains("android:Theme.Material.Light.NoActionBar"))
        assertTrue(day.contains("android:windowActionBar"))
        assertTrue(day.contains("android:windowNoTitle"))

        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:theme=\"@style/Theme.BanRead\""))
        assertTrue(manifest.contains("android:theme=\"@style/Theme.BanRead.Starting\""))
    }

    @Test
    fun `all icon vectors expose a non empty viewport`() {
        val icons: List<Pair<String, ImageVector>> = listOf(
            "Sparkles" to BanReadIcons.Sparkles,
            "DesktopTerminal" to BanReadIcons.DesktopTerminal,
            "CloudSync" to BanReadIcons.CloudSync,
            "ChevronRight" to BanReadIcons.ChevronRight,
            "ChevronDown" to BanReadIcons.ChevronDown,
            "ChevronUp" to BanReadIcons.ChevronUp,
            "QrScan" to BanReadIcons.QrScan,
            "QrCode" to BanReadIcons.QrCode,
            "LinkArrow" to BanReadIcons.LinkArrow,
            "Download" to BanReadIcons.Download,
            "MatrixGrid" to BanReadIcons.MatrixGrid,
            "Bookshelf" to BanReadIcons.Bookshelf,
            "ListBullet" to BanReadIcons.ListBullet,
            "GraphNodes" to BanReadIcons.GraphNodes,
            "TrendChart" to BanReadIcons.TrendChart,
            "ShieldAudit" to BanReadIcons.ShieldAudit,
        )
        for ((name, icon) in icons) {
            assertEquals(24f, icon.defaultWidth.value, 0.01f)
            assertTrue("$name has no commands", icon.root.size > 0)
        }
    }
}
