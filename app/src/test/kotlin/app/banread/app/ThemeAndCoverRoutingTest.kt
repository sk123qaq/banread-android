package app.banread.app

import androidx.compose.ui.graphics.Color
import app.banread.app.ui.theme.BanReadMotion
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.app.ui.theme.isLightSystemBars
import app.banread.model.CoverDisplayMode
import app.banread.model.ReaderTheme
import app.banread.model.classifyCoverDisplayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ThemeAndCoverRoutingTest {

    @Test
    fun `all 8 ReaderTheme palettes match design invariants and EINK enforces 0ms and zero elevation`() {
        assertEquals(8, ReaderTheme.entries.size)

        val eink = BanReadPalettes.forTheme(ReaderTheme.EINK_HIGH_CONTRAST)
        assertTrue(eink.isEink)
        assertFalse(eink.floatingStyle)
        assertEquals(0, eink.animationDurationMs)
        assertEquals(0f, eink.cardElevation.value, 0.001f)
        assertEquals(1f, eink.borderWidth.value, 0.001f)

        val paper = BanReadPalettes.forTheme(ReaderTheme.PAPER_LIGHT)
        assertEquals(Color(0xFFF7F4ED), paper.paper)
        assertEquals(Color(0xFFFDFBF7), paper.surface)
        assertEquals(Color(0xFF1E1E1E), paper.ink)
        assertEquals(Color(0xFFA8442F), paper.cinnabar)
        assertEquals(Color(0xFF2F6A52), paper.pine)
        assertFalse(paper.isDark)
        assertFalse(paper.isEink)

        val sepia = BanReadPalettes.forTheme(ReaderTheme.SEPIA_WARM)
        assertEquals(Color(0xFFF4ECD8), sepia.paperReading)
        assertEquals(Color(0xFFFCF9F2), sepia.surface)

        val slate = BanReadPalettes.forTheme(ReaderTheme.SLATE_NIGHT)
        assertEquals(Color(0xFF131720), slate.paper)
        assertEquals(Color(0xFF232A37), slate.surface)
        assertEquals(Color(0xFFD8DEE9), slate.ink)
        assertEquals(Color(0xFFDF745D), slate.cinnabar)
        assertTrue(slate.isDark)
        assertFalse(slate.isEink)

        val amoled = BanReadPalettes.forTheme(ReaderTheme.AMOLED_BLACK)
        assertEquals(Color(0xFF000000), amoled.paper)
        assertEquals(Color(0xFF0D0F12), amoled.surface)
        assertEquals(Color(0xFFE5E7EB), amoled.ink)
        assertTrue(amoled.isDark)

        val inkWash = BanReadPalettes.forTheme(ReaderTheme.INK_WASH)
        assertEquals(Color(0xFFF6F1E7), inkWash.paper)
        assertEquals(Color(0xFF191919), inkWash.ink)
        assertEquals(Color(0xFFB3402A), inkWash.cinnabar)
        assertTrue(inkWash.floatingStyle)
        assertEquals(3f, inkWash.cardElevation.value, 0.001f)
        assertFalse(inkWash.isDark)
        assertFalse(inkWash.isEink)
        assertEquals(18f, inkWash.cornerCard.value, 0.001f)
        assertEquals(999f, inkWash.cornerButton.value, 0.001f)
        assertEquals(999f, inkWash.cornerChip.value, 0.001f)
        assertEquals(40f, inkWash.buttonHeight.value, 0.001f)
        assertEquals(160, inkWash.animationDurationMs)
        assertEquals(BanReadMotion.FADE, inkWash.motion)

        val mineral = BanReadPalettes.forTheme(ReaderTheme.MINERAL_LANDSCAPE)
        assertEquals(Color(0xFFF1EAD8), mineral.paper)
        assertEquals(Color(0xFF173A36), mineral.ink)
        assertEquals(Color(0xFF256B74), mineral.indigo)
        assertEquals(Color(0xFF2F7050), mineral.pine)
        assertFalse(mineral.isDark)
        assertEquals(20f, mineral.cornerCard.value, 0.001f)
        assertEquals(999f, mineral.cornerButton.value, 0.001f)
        assertEquals(44f, mineral.buttonHeight.value, 0.001f)
        assertEquals(280, mineral.animationDurationMs)
        assertEquals(BanReadMotion.SLIDE_FADE, mineral.motion)

        val indigoNight = BanReadPalettes.forTheme(ReaderTheme.INDIGO_NIGHT)
        assertEquals(Color(0xFF141A26), indigoNight.paper)
        assertEquals(Color(0xFF202938), indigoNight.surface)
        assertEquals(Color(0xFFDEE4EE), indigoNight.ink)
        assertEquals(Color(0xFFE8775C), indigoNight.cinnabar)
        assertTrue(indigoNight.isDark)
        assertFalse(indigoNight.isEink)
        assertEquals(12f, indigoNight.cornerButton.value, 0.001f)
        assertEquals(220, indigoNight.animationDurationMs)
        assertEquals(BanReadMotion.FADE_SCALE, indigoNight.motion)
        assertEquals(3f, indigoNight.cardElevation.value, 0.001f)

        assertEquals(BanReadMotion.FADE, paper.motion)
        assertEquals(8f, paper.cornerButton.value, 0.001f)
        assertEquals(999f, paper.cornerChip.value, 0.001f)
    }

    @Test
    fun `cover display mode routing maps portrait, wide, and missing covers accurately`() {
        assertEquals(
            CoverDisplayMode.PORTRAIT_CROP,
            classifyCoverDisplayMode("cover.jpg", 600, 900),
        )
        assertEquals(
            CoverDisplayMode.WIDE_PAPER_MAT,
            classifyCoverDisplayMode("wide.png", 1200, 700),
        )
        assertEquals(
            CoverDisplayMode.CLOTH_FALLBACK,
            classifyCoverDisplayMode(null, null, null),
        )
    }

    @Test
    fun `app sources never combine halt 1 and palt 1 in any CSS string`() {
        val appSrcDir = File("src/main/kotlin")
        if (!appSrcDir.isDirectory) return
        val violations = appSrcDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { file ->
                val text = file.readText()
                text.contains("\"halt\" 1") && text.contains("\"palt\" 1")
            }
            .map { it.path }
            .toList()
        assertTrue("Forbidden combined halt+palt CSS found in: $violations", violations.isEmpty())
    }

    @Test
    fun `system bar light-dark mapping covers all 8 ReaderThemes`() {
        assertTrue(isLightSystemBars(ReaderTheme.SEPIA_WARM))
        assertTrue(isLightSystemBars(ReaderTheme.PAPER_LIGHT))
        assertTrue(isLightSystemBars(ReaderTheme.INK_WASH))
        assertTrue(isLightSystemBars(ReaderTheme.MINERAL_LANDSCAPE))
        assertTrue(isLightSystemBars(ReaderTheme.EINK_HIGH_CONTRAST))
        assertFalse(isLightSystemBars(ReaderTheme.SLATE_NIGHT))
        assertFalse(isLightSystemBars(ReaderTheme.INDIGO_NIGHT))
        assertFalse(isLightSystemBars(ReaderTheme.AMOLED_BLACK))
    }

    @Test
    fun `manifest binds NoActionBar Theme_BanRead without native ActionBar`() {
        val manifestFile = resolveAppFile("src/main/AndroidManifest.xml")
        val themesFile = resolveAppFile("src/main/res/values/themes.xml")
        assertTrue("Missing ${manifestFile.path}", manifestFile.isFile)
        assertTrue("Missing ${themesFile.path}", themesFile.isFile)

        val dbf = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val manifestDoc = dbf.newDocumentBuilder().parse(manifestFile)
        val appEl = manifestDoc.getElementsByTagName("application").item(0) as Element
        assertEquals(
            "@style/Theme.BanRead",
            appEl.getAttributeNS("http://schemas.android.com/apk/res/android", "theme"),
        )

        val themesDoc = dbf.newDocumentBuilder().parse(themesFile)
        val styles = themesDoc.getElementsByTagName("style")
        var banReadStyle: Element? = null
        for (i in 0 until styles.length) {
            val el = styles.item(i) as Element
            if (el.getAttribute("name") == "Theme.BanRead") {
                banReadStyle = el
                break
            }
        }
        assertTrue("Theme.BanRead must be declared in themes.xml", banReadStyle != null)
        assertEquals("android:Theme.Material.Light.NoActionBar", banReadStyle!!.getAttribute("parent"))

        val items = banReadStyle.getElementsByTagName("item")
        val itemMap = mutableMapOf<String, String>()
        for (i in 0 until items.length) {
            val item = items.item(i) as Element
            itemMap[item.getAttribute("name")] = item.textContent.trim()
        }
        assertEquals("false", itemMap["android:windowActionBar"])
        assertEquals("true", itemMap["android:windowNoTitle"])
        assertEquals("#F4F1E8", itemMap["android:windowBackground"])
    }

    private fun resolveAppFile(relativeToApp: String): File {
        val direct = File(relativeToApp)
        if (direct.isFile) return direct
        return File("app", relativeToApp)
    }
}
