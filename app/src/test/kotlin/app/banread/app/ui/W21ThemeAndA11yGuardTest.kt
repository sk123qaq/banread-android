package app.banread.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BookClothPaletteColors
import app.banread.app.ui.components.resolveClothPreviewInks
import app.banread.app.ui.theme.BanReadPalette
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.app.ui.theme.parseHexColorOrFallback
import app.banread.model.ReaderTheme
import app.banread.model.registry.ProfileRegistry
import app.banread.reader.ThemePalette
import app.banread.viz.VizThemeTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class W21ThemeAndA11yGuardTest {

    private fun ratio(a: Color, b: Color): Float {
        // Callers pass (background, foreground); composite semi-transparent foregrounds first so alpha is honored.
        val resolvedA = if (a.alpha < 1f) a.compositeOver(b) else a
        val resolvedB = if (b.alpha < 1f) b.compositeOver(a) else b
        val la = resolvedA.luminance()
        val lb = resolvedB.luminance()
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private fun hex(color: Color): String =
        "#" + Integer.toHexString(color.toArgb()).uppercase().takeLast(6)

    private fun resolveAppFile(relativeToApp: String): File {
        val direct = File(relativeToApp)
        if (direct.isFile) return direct
        return File("app", relativeToApp)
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
        for (palette in ReaderTheme.entries.map { BanReadPalettes.forTheme(it) }) {
            assertContrast(palette, palette.cinnabar, palette.onAccent)
            assertContrast(palette, palette.pine, palette.onPine)
            assertContrast(palette, palette.danger, palette.onDanger)
            assertContrast(palette, palette.indigo, palette.onIndigo)
        }
    }

    @Test
    fun `ink3 selected and disabled tokens meet contrast invariants across all 8 themes`() {
        for (palette in ReaderTheme.entries.map { BanReadPalettes.forTheme(it) }) {
            assertContrast(palette, palette.paper, palette.ink3)
            assertContrast(palette, palette.surface, palette.ink3)
            assertContrast(palette, palette.surfaceSubtle, palette.ink3)

            assertEquals(
                "${palette.readerTheme}: selectedContainer must be opaque",
                1f,
                palette.selectedContainer.alpha,
                0.001f,
            )
            assertContrast(palette, palette.selectedContainer, palette.selectedContent)

            val disabledRatio = ratio(palette.surface, palette.disabledContent)
            assertTrue(
                "${palette.readerTheme}: disabledContent contrast $disabledRatio below 3.0",
                disabledRatio >= 3.0f,
            )
            assertTrue(
                "${palette.readerTheme}: disabledContent must stay visually distinct from ink3",
                palette.disabledContent != palette.ink3,
            )
        }
    }

    @Test
    fun `metadata dialog cloth and paperDeep previews meet wcag aa contrast`() {
        val allClothHexes = (BookClothPaletteColors + ProfileRegistry.DEFAULT_CLOTH_PALETTE).distinct()
        for (palette in ReaderTheme.entries.map { BanReadPalettes.forTheme(it) }) {
            val (fgPrimary, fgSecondary) = resolveClothPreviewInks(palette.paperDeep)
            assertContrast(palette, palette.paperDeep, fgPrimary)
            assertContrast(palette, palette.paperDeep, fgSecondary)
            for (hex in allClothHexes) {
                val bg = parseHexColorOrFallback(hex)
                val (clothPrimary, clothSecondary) = resolveClothPreviewInks(bg)
                assertContrast(palette, bg, clothPrimary)
                assertContrast(palette, bg, clothSecondary)
            }
        }
    }

    @Test
    fun `night theme and manifest keep splash wiring`() {
        val night = resolveAppFile("src/main/res/values-night/themes.xml").readText()
        assertTrue(night.contains("Theme.BanRead.Starting"))
        assertTrue(night.contains("#131720"))

        val day = resolveAppFile("src/main/res/values/themes.xml").readText()
        assertTrue(day.contains("Theme.BanRead.Starting"))
        assertTrue(day.contains("#F4F1E8"))
        assertTrue(day.contains("android:Theme.Material.Light.NoActionBar"))
        assertTrue(day.contains("android:windowActionBar"))
        assertTrue(day.contains("android:windowNoTitle"))

        val manifest = resolveAppFile("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:theme=\"@style/Theme.BanRead\""))
        assertTrue(manifest.contains("android:theme=\"@style/Theme.BanRead.Starting\""))
    }

    @Test
    fun `compose webview and viz palettes agree on the shared accents`() {
        val amoledReader = ThemePalette.colorsFor(ReaderTheme.AMOLED_BLACK)
        val amoledViz = VizThemeTokens.resolve(ReaderTheme.AMOLED_BLACK)
        assertEquals("#DF745D", amoledReader.accentHex)
        assertEquals(amoledReader.accentHex, amoledViz.cssVariables["--cinnabar"])
        assertEquals(amoledReader.accentHex, hex(BanReadPalettes.AMOLED_BLACK.cinnabar))

        val sepiaReader = ThemePalette.colorsFor(ReaderTheme.SEPIA_WARM)
        val sepiaViz = VizThemeTokens.resolve(ReaderTheme.SEPIA_WARM)
        assertEquals("#181817", sepiaReader.foregroundHex)
        assertEquals(sepiaReader.foregroundHex, sepiaViz.cssVariables["--ink"])
        assertEquals(sepiaReader.foregroundHex, hex(BanReadPalettes.SEPIA_WARM.ink))
    }

    @Test
    fun `all icon vectors expose a non empty viewport`() {
        val icons: List<Pair<String, ImageVector>> = listOf(
            "Sparkles" to BanReadIcons.Sparkles,
            "DesktopTerminal" to BanReadIcons.DesktopTerminal,
            "CloudSync" to BanReadIcons.CloudSync,
            "ChevronRight" to BanReadIcons.ChevronRight,
            "ChevronDown" to BanReadIcons.ChevronDown,
            "Sort" to BanReadIcons.Sort,
            "Pin" to BanReadIcons.Pin,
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
            "Smartphone" to BanReadIcons.Smartphone,
            "Sun" to BanReadIcons.Sun,
            "AlignJustify" to BanReadIcons.AlignJustify,
            "VolumeKeys" to BanReadIcons.VolumeKeys,
            "Font" to BanReadIcons.Font,
            "Storage" to BanReadIcons.Storage,
            "Copy" to BanReadIcons.Copy,
            "Edit" to BanReadIcons.Edit,
            "Trash" to BanReadIcons.Trash,
            "PackageBox" to BanReadIcons.PackageBox,
            "Upload" to BanReadIcons.Upload,
            "Lock" to BanReadIcons.Lock,
            "Camera" to BanReadIcons.Camera,
            "Torch" to BanReadIcons.Torch,
            "Refresh" to BanReadIcons.Refresh,
        )
        for ((name, icon) in icons) {
            assertEquals(24f, icon.defaultWidth.value, 0.01f)
            assertTrue("$name has no commands", icon.root.size > 0)
        }
    }
}
