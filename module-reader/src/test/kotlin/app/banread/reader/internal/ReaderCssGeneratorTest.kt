package app.banread.reader.internal

import app.banread.model.ReaderTheme
import app.banread.model.TypographyProfile
import app.banread.reader.TextAlignment
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderCssGeneratorTest {

    private val typography = TypographyProfile(
        fontFamily = "Noto Serif CJK SC",
        fontSizeSp = 18f,
        lineHeightMultiplier = 1.88f,
        paragraphSpacingDp = 22f,
        horizontalMarginDp = 20f,
        squeezeChinesePunctuation = true,
    )

    @Test
    fun `reading measure keeps zero indent and the nine body treatments`() {
        val css = ReaderCssGenerator.generate(typography, ReaderTheme.SEPIA_WARM, TextAlignment.JUSTIFY)

        assertTrue(css.contains("max-width: 680px"))
        assertTrue(css.contains("text-indent: 0 !important"))
        assertTrue(css.contains("text-justify: inter-ideograph"))
        assertTrue(css.contains(".reader-block-heading"))
        assertTrue(css.contains("font-weight: 700 !important"))
        assertTrue(css.contains("h2 {"))
        assertTrue(css.contains("font-size: 1.35em !important"))
        assertTrue(css.contains("font-size: 1.22em !important"))
        assertTrue(css.contains("font-size: 1.12em !important"))
        assertTrue(css.contains("border-left: 1.5px solid"))
        assertTrue(css.contains(".table-wrap"))
        assertTrue(css.contains("figcaption"))
        assertTrue(css.contains("a[epub|type~=\"noteref\"]"))
        assertTrue(css.contains("mark, .hl-hit"))
        assertTrue(css.contains("details.pin-note"))
        assertTrue(css.contains("hr.section-break"))
        assertTrue(css.contains("width: 44px"))
        assertTrue(css.contains("break-inside: avoid"))
        assertTrue(css.contains("figure.reader-block.is-active"))
    }

    @Test
    fun `system font scale multiplies base size and clamps to safe bounds`() {
        fun css(scale: Float) = ReaderCssGenerator.generate(
            typography,
            ReaderTheme.PAPER_LIGHT,
            systemFontScale = scale,
        )

        assertTrue(css(1f).contains("font-size: 18.0px !important"))
        assertTrue(css(1.3f).contains("font-size: 23.4px !important"))
        assertTrue(css(0.85f).contains("font-size: 15.3px !important"))
        assertTrue(css(0.5f).contains("font-size: 14.4px !important"))
        assertTrue(css(3f).contains("font-size: 36.0px !important"))
        assertTrue(css(Float.NaN).contains("font-size: 18.0px !important"))
    }

    @Test
    fun `theme accent and eink motion rules follow the selected palette`() {
        val sepia = ReaderCssGenerator.generate(typography, ReaderTheme.SEPIA_WARM)
        assertTrue(sepia.contains("#A8442F"))
        assertFalse(sepia.contains("transition: none !important;"))

        val night = ReaderCssGenerator.generate(typography, ReaderTheme.SLATE_NIGHT)
        assertTrue(night.contains("#DF745D"))

        val eink = ReaderCssGenerator.generate(
            typography.copy(fontFamily = "Noto Serif CJK SC"),
            ReaderTheme.EINK_HIGH_CONTRAST,
        )
        assertTrue(eink.contains("#000000"))
        assertTrue(eink.contains("transition: none !important;"))
        assertTrue(eink.contains("animation: none !important;"))
        assertTrue(eink.contains("text-spacing-trim: trim-start;"))
        assertFalse(eink.contains(""""palt""""))
    }

    @Test
    fun `paragraph spacing and line height are emitted from the reader profile`() {
        val css = ReaderCssGenerator.generate(
            typography.copy(paragraphSpacingDp = 0f, lineHeightMultiplier = 2.4f),
            ReaderTheme.PAPER_LIGHT,
        )

        assertTrue(css.contains("line-height: 2.4 !important"))
        assertTrue(css.contains("margin: 0 0 0.0px"))
    }

    @Test
    fun `body chapter reader-block-footnote remains visible while native popup aside stays hidden and external noteref uses amber`() {
        val lightCss = ReaderCssGenerator.generate(typography, ReaderTheme.PAPER_LIGHT)
        assertTrue(lightCss.contains("""body:not([data-chapter-role="notes"]) aside[epub|type~="footnote"]:not(.reader-block-footnote)"""))
        assertTrue(lightCss.contains("aside.reader-block-footnote"))
        assertTrue(lightCss.contains("display: block !important;"))
        assertTrue(lightCss.contains("a[epub|type~=\"noteref\"].is-external"))
        assertTrue(lightCss.contains("#B45309"))

        val darkCss = ReaderCssGenerator.generate(typography, ReaderTheme.SLATE_NIGHT)
        assertTrue(darkCss.contains("#FBBF24"))
    }

    @Test
    fun `honest system font families map to stable stacks`() {
        val defaultCss = ReaderCssGenerator.generate(typography.copy(fontFamily = ""), ReaderTheme.PAPER_LIGHT)
        assertTrue(defaultCss.contains("font-family: system-ui, -apple-system, \"Noto Sans CJK SC\", sans-serif"))

        val systemUiCss = ReaderCssGenerator.generate(typography.copy(fontFamily = "system-ui"), ReaderTheme.PAPER_LIGHT)
        assertTrue(systemUiCss.contains("font-family: system-ui, -apple-system, \"Noto Sans CJK SC\", sans-serif"))
        assertFalse(systemUiCss.contains("\"LXGW WenKai\""))

        val serifCss = ReaderCssGenerator.generate(typography.copy(fontFamily = "Noto Serif CJK SC"), ReaderTheme.PAPER_LIGHT)
        assertTrue(serifCss.contains("\"Noto Serif CJK SC\", \"Source Han Serif SC\", \"Songti SC\", serif"))

        val sansCss = ReaderCssGenerator.generate(typography.copy(fontFamily = "Noto Sans CJK SC"), ReaderTheme.PAPER_LIGHT)
        assertTrue(sansCss.contains("\"Noto Sans CJK SC\", \"Source Han Sans SC\", \"PingFang SC\", sans-serif"))
    }

    @Test
    fun `text alignment left emits left and justify emits justify`() {
        val leftCss = ReaderCssGenerator.generate(typography, ReaderTheme.PAPER_LIGHT, TextAlignment.LEFT)
        assertTrue(leftCss.contains("text-align: left"))

        val justifyCss = ReaderCssGenerator.generate(typography, ReaderTheme.PAPER_LIGHT, TextAlignment.JUSTIFY)
        assertTrue(justifyCss.contains("text-align: justify"))
    }

    @Test
    fun `custom imported family still falls back to noto serif`() {
        val css = ReaderCssGenerator.generate(typography.copy(fontFamily = "BanReadSong"), ReaderTheme.PAPER_LIGHT)
        assertTrue(css.contains("\"BanReadSong\", \"Noto Serif CJK SC\", serif"))
    }

    @Test
    fun `pin-note rules enforce left alignment, word wrapping, and pre-wrap even under justify`() {
        val css = ReaderCssGenerator.generate(typography, ReaderTheme.PAPER_LIGHT, TextAlignment.JUSTIFY)

        assertTrue(css.contains("box-sizing: border-box;"))
        assertTrue(css.contains("max-width: 100%;"))
        assertTrue(css.contains("details.pin-note p, details.pin-note li, details.pin-note blockquote"))
        assertTrue(css.contains("text-align: left !important;"))
        assertTrue(css.contains("text-justify: auto !important;"))
        assertTrue(css.contains("line-height: 1.55 !important;"))
        assertTrue(css.contains("white-space: pre-wrap;"))
        assertTrue(css.contains("overflow-wrap: anywhere;"))
        assertTrue(css.contains("word-break: break-word;"))
        assertTrue(css.contains("details.pin-note .pin-note-body"))
        assertTrue(css.contains("details.pin-note .pin-note-heading"))
        assertTrue(css.contains("details.pin-note .pin-note-subheading"))
        assertTrue(css.contains("details.pin-note blockquote.pin-note-quote"))
        assertTrue(css.contains("details.pin-note ul.pin-note-list"))
        assertTrue(css.contains("details.pin-note ol.pin-note-list"))
        assertTrue(css.contains("details.pin-note hr.pin-note-rule"))
        assertTrue(css.contains("details.pin-note pre.pin-note-code"))
        assertTrue(css.contains("details.pin-note code"))
    }
}
