package app.banread.reader.internal

import app.banread.model.ReaderTheme
import app.banread.model.TypographyProfile
import app.banread.reader.RegisteredFont
import app.banread.reader.TextAlignment
import app.banread.reader.ThemePalette
import kotlin.math.roundToInt

internal object ReaderCssGenerator {

    fun generate(
        typography: TypographyProfile,
        theme: ReaderTheme,
        alignment: TextAlignment = TextAlignment.JUSTIFY,
        registeredFonts: List<RegisteredFont> = emptyList(),
        systemFontScale: Float = 1f,
    ): String {
        val clampedFontSizeSp = typography.fontSizeSp.coerceIn(12f, 36f)
        val clampedFontScale = if (systemFontScale.isFinite()) systemFontScale.coerceIn(0.8f, 2.0f) else 1f
        val effectiveFontSizePx = (((clampedFontSizeSp * clampedFontScale) * 10f).roundToInt() / 10f)
            .coerceIn(12f, 56f)
        val clampedLineHeight = typography.lineHeightMultiplier.coerceIn(1.2f, 2.4f)
        val clampedParaSpacingDp = typography.paragraphSpacingDp.coerceIn(0f, 28f)

        val palette = ThemePalette.colorsFor(theme)
        val textAlignCss = when (alignment) {
            TextAlignment.LEFT -> "left"
            TextAlignment.JUSTIFY -> "justify"
        }

        val ink2 = rgba(palette.foregroundHex, 0.76)
        val ink3 = rgba(palette.foregroundHex, 0.56)
        val line = if (palette.isEink) "#000000" else rgba(palette.foregroundHex, 0.16)
        val lineStrong = if (palette.isEink) "#000000" else rgba(palette.foregroundHex, 0.26)
        val accent = palette.accentHex
        val accentSoft = rgba(accent, if (palette.isDark) 0.13 else 0.09)
        val externalNoteColor = when {
            palette.isEink -> palette.foregroundHex
            palette.isDark -> "#FBBF24"
            else -> "#B45309"
        }
        val codeBg = if (palette.isDark) {
            rgba("#FFFFFF", 0.06)
        } else {
            rgba("#000000", 0.045)
        }
        val highlightBg = if (palette.isDark) {
            rgba("#FDE047", 0.26)
        } else {
            rgba("#FDE047", 0.38)
        }

        val sb = StringBuilder()
        sb.appendLine("""@namespace epub "http://www.idpf.org/2007/ops";""")

        for (font in registeredFonts) {
            val safeFamily = escapeCssString(font.cssFontFamily)
            val safeUrl = escapeCssString(font.assetUrl)
            sb.appendLine(
                """
                @font-face {
                    font-family: "$safeFamily";
                    src: url("$safeUrl");
                    font-display: swap;
                }
                """.trimIndent(),
            )
        }

        val fontFamilyCss = when (typography.fontFamily.trim()) {
            "", "system-ui" -> """system-ui, -apple-system, "Noto Sans CJK SC", sans-serif"""
            "Noto Serif CJK SC" ->
                """"Noto Serif CJK SC", "Source Han Serif SC", "Songti SC", serif"""
            "Noto Sans CJK SC" ->
                """"Noto Sans CJK SC", "Source Han Sans SC", "PingFang SC", sans-serif"""
            else -> """"${escapeCssString(typography.fontFamily)}", "Noto Serif CJK SC", serif"""
        }
        val sansFamily = """"Noto Sans CJK SC", "PingFang SC", sans-serif"""
        val monoFamily = """ui-monospace, "JetBrains Mono", "Noto Sans Mono CJK SC", monospace"""

        sb.appendLine(
            """
            html, body {
                background-color: ${palette.backgroundHex} !important;
                color: ${palette.foregroundHex} !important;
                font-family: $fontFamilyCss !important;
                font-size: ${effectiveFontSizePx}px !important;
                line-height: $clampedLineHeight !important;
                color-scheme: ${if (palette.isDark) "dark" else "light"};
                ${if (palette.isEink) "font-weight: 500 !important;" else ""}
            }
            body {
                margin: 0 auto;
                max-width: 680px;
                padding-top: 20px;
                padding-bottom: 36px;
            }
            a:link, a:visited {
                color: ${palette.linkHex} !important;
            }
            ::selection {
                background: ${palette.selectionHex};
            }
            p, li, blockquote, dd {
                line-height: $clampedLineHeight !important;
                text-align: $textAlignCss;
                text-justify: inter-ideograph;
                margin: 0 0 ${clampedParaSpacingDp}px;
                widows: 2;
                orphans: 2;
            }
            p, blockquote p, li p, dd p {
                text-indent: 0 !important;
            }
            p:not(.no-indent) {
                text-indent: 0 !important;
            }
            h1, h2, h3, h4, h5, h6, .reader-block-heading {
                color: ${palette.foregroundHex} !important;
                font-weight: 700 !important;
                line-height: 1.32 !important;
                text-align: left;
                text-indent: 0 !important;
                margin: 1.35em 0 0.6em;
                break-after: avoid;
            }
            h1 {
                font-size: 1.72em !important;
            }
            h2 {
                font-size: 1.35em !important;
                margin-top: 1.5em;
            }
            h3 {
                font-size: 1.22em !important;
                margin-top: 1.35em;
            }
            h4, h5, h6 {
                font-size: 1.12em !important;
                margin-top: 1.2em;
            }
            .book-chapter-head {
                margin: 0 0 1.5em;
                padding: 0 0 1.05em;
                border-bottom: 1px solid $line;
            }
            .chapter-kicker {
                display: flex;
                align-items: center;
                gap: 8px;
                margin: 0 0 0.6em;
                color: $accent;
                font-family: $sansFamily;
                font-size: 11px;
                font-weight: 600;
                letter-spacing: 0.12em;
            }
            .chapter-kicker::before {
                content: "";
                flex: 0 0 auto;
                width: 6px;
                height: 6px;
                border-radius: 1px;
                background: $accent;
            }
            .book-chapter-title {
                margin: 0 0 0.45em;
                color: ${palette.foregroundHex};
                font-size: 1.72em;
                font-weight: 800;
                line-height: 1.28;
                letter-spacing: -0.01em;
            }
            .chapter-meta {
                margin: 0;
                color: $ink3;
                font-family: $sansFamily;
                font-size: 11.5px;
                line-height: 1.5;
            }
            blockquote {
                margin: 1.15em 0 1.35em;
                padding: 0.1em 0 0.1em 14px;
                border-left: 1.5px solid $lineStrong;
                color: $ink2;
            }
            blockquote p {
                margin-bottom: 0.55em;
            }
            blockquote p:last-child {
                margin-bottom: 0;
            }
            ul, ol {
                margin: 0 0 ${clampedParaSpacingDp}px;
                padding-left: 22px;
            }
            li {
                margin-bottom: 0.18em;
            }
            li:last-child {
                margin-bottom: 0;
            }
            li::marker {
                color: $accent;
            }
            .table-wrap {
                margin: 1.25em 0;
                overflow-x: auto;
                -webkit-overflow-scrolling: touch;
            }
            table {
                width: max-content;
                min-width: 100%;
                margin: 0;
                border-collapse: collapse;
                font-family: $sansFamily;
                font-size: 0.75em;
                line-height: 1.55;
            }
            th, td {
                padding: 7px 10px;
                border: 0;
                border-bottom: 1px solid $line;
                text-align: left;
                vertical-align: top;
            }
            thead th {
                color: $ink2;
                font-weight: 600;
            }
            pre {
                margin: 1.25em 0;
                padding: 12px 14px;
                overflow-x: auto;
                background: $codeBg;
                border: 1px solid $line;
                border-radius: 8px;
                font-family: $monoFamily;
                font-size: 0.82em;
                line-height: 1.55;
                white-space: pre;
            }
            pre code {
                padding: 0;
                background: none;
                font-family: inherit;
                font-size: inherit;
            }
            :not(pre) > code {
                padding: 0.08em 0.3em;
                background: $codeBg;
                border-radius: 3px;
                font-family: $monoFamily;
                font-size: 0.88em;
            }
            figure {
                margin: 1.4em 0;
                break-inside: avoid;
            }
            img {
                max-width: 100% !important;
                height: auto !important;
                border-radius: 8px;
                outline: 1px solid $line;
                outline-offset: -1px;
            }
            figure img {
                display: block;
                width: 100%;
                max-height: 62vh;
                object-fit: contain;
            }
            figcaption {
                margin-top: 7px;
                color: $ink3;
                font-family: $sansFamily;
                font-size: 12px;
                line-height: 1.5;
                text-align: center;
            }
            a[epub|type~="noteref"] {
                color: $accent !important;
                font-family: $sansFamily;
                padding: 0 0.14em;
                margin: 0 0.04em;
                font-size: 0.72em;
                font-weight: 600;
                line-height: 0;
                text-decoration: none !important;
                vertical-align: super;
            }
            a[epub|type~="noteref"].is-external,
            .fn-ref.is-external {
                color: $externalNoteColor !important;
            }
            .fn-marker {
                margin-right: 0.45em;
                color: $accent;
                font-family: $monoFamily;
                font-weight: 600;
            }
            .reader-block.has-companion-pin {
                border-left: 2.5px solid $accent !important;
                padding-left: 10px !important;
                background: linear-gradient(90deg, $accentSoft 0%, transparent 18%);
                border-radius: 4px;
            }
            .companion-pin-bar {
                display: flex;
                flex-wrap: wrap;
                gap: 6px;
                margin: -4px 0 ${clampedParaSpacingDp}px 12px;
                font-family: $sansFamily;
                user-select: none;
                -webkit-user-select: none;
            }
            .companion-pin-chip {
                display: inline-flex;
                align-items: center;
                gap: 4px;
                padding: 2px 9px;
                border-radius: 999px;
                border: 1px solid $accent;
                background: ${palette.backgroundHex};
                color: $accent;
                font-size: 11px;
                font-weight: 600;
                line-height: 1.4;
            }
            aside.reader-block-footnote {
                display: block !important;
                margin: 0 0 0.72em;
                padding: 0.55em 0 0.55em 12px;
                border-left: 1.5px solid $lineStrong;
                color: $ink2;
                font-family: $sansFamily;
                font-size: 0.84em;
                line-height: 1.65;
            }
            :not(.reader-block-footnote) + aside.reader-block-footnote {
                margin-top: 1.5em;
                padding-top: 0.9em;
                border-top: 1px solid $lineStrong;
            }
            aside.reader-block-footnote + aside.reader-block-footnote {
                border-top: 1px solid $line;
                padding-top: 0.65em;
            }
            body[data-chapter-role="notes"] aside[epub|type~="footnote"],
            body[data-chapter-role="notes"] aside[epub|type~="endnote"],
            body[data-chapter-role="notes"] aside[epub|type~="note"],
            body[data-chapter-role="notes"] aside[epub|type~="rearnote"] {
                display: block !important;
                margin: 0 0 1em;
                padding: 0.65em 0 0.65em 12px;
                border-left: 1.5px solid $lineStrong;
                color: $ink2;
                font-size: 0.86em;
                line-height: 1.65;
            }
            mark, .hl-hit {
                padding: 0 0.08em;
                border-radius: 2px;
                background: $highlightBg;
                color: inherit;
            }
            .reader-block.is-active,
            [data-block-id].is-active {
                border-radius: 0 4px 4px 0;
                background: $accentSoft;
                box-shadow: inset 2px 0 0 $accent;
            }
            .book-chapter-head.is-active {
                border-radius: 0;
                background: transparent;
                box-shadow: none;
            }
            figure.reader-block.is-active {
                border-radius: 0;
                background: transparent;
                box-shadow: none;
            }
            details.pin-note {
                box-sizing: border-box;
                max-width: 100%;
                margin: -0.35em 0 1em;
                padding: 8px 10px 8px 12px;
                border-left: 2px solid $accent;
                border-radius: 0 6px 6px 0;
                background: $accentSoft;
                color: $ink2;
                font-family: $sansFamily;
                font-size: 0.82em;
                line-height: 1.55;
                text-align: left;
                text-justify: auto;
                overflow-wrap: anywhere;
                word-break: break-word;
            }
            details.pin-note summary {
                cursor: pointer;
                color: $accent;
                font-weight: 600;
                text-align: left;
                overflow-wrap: anywhere;
                word-break: break-word;
            }
            details.pin-note .pin-note-body {
                margin-top: 0.4em;
                max-width: 100%;
                box-sizing: border-box;
            }
            details.pin-note .pin-note-heading {
                margin: 0.55em 0 0.25em;
                color: ${palette.foregroundHex} !important;
                font-size: 1.05em !important;
                font-weight: 700 !important;
                line-height: 1.38 !important;
                text-align: left !important;
                text-indent: 0 !important;
                overflow-wrap: anywhere;
                word-break: break-word;
            }
            details.pin-note .pin-note-body > .pin-note-heading:first-child,
            details.pin-note .pin-note-body > .pin-note-subheading:first-child,
            details.pin-note .pin-note-body > p:first-child {
                margin-top: 0;
            }
            details.pin-note .pin-note-subheading {
                margin: 0.5em 0 0.2em;
                color: ${palette.foregroundHex} !important;
                font-size: 0.96em !important;
                font-weight: 700 !important;
                line-height: 1.4 !important;
                text-align: left !important;
                text-indent: 0 !important;
                overflow-wrap: anywhere;
                word-break: break-word;
            }
            details.pin-note p, details.pin-note li, details.pin-note blockquote {
                margin: 0.35em 0 0;
                text-indent: 0 !important;
                text-align: left !important;
                text-justify: auto !important;
                line-height: 1.55 !important;
                white-space: pre-wrap;
                overflow-wrap: anywhere;
                word-break: break-word;
            }
            details.pin-note blockquote.pin-note-quote {
                margin: 0.45em 0 0.2em;
                padding: 0.1em 0 0.1em 10px;
                border-left: 2px solid $lineStrong;
                color: $ink2;
            }
            details.pin-note ul.pin-note-list, details.pin-note ol.pin-note-list {
                margin: 0.35em 0 0.2em;
                padding-left: 18px;
                max-width: 100%;
                box-sizing: border-box;
            }
            details.pin-note li {
                margin-top: 0.2em;
            }
            details.pin-note hr.pin-note-rule {
                margin: 0.55em 0;
                border: 0;
                border-top: 1px solid $line;
            }
            details.pin-note pre.pin-note-code {
                margin: 0.45em 0 0.2em;
                padding: 7px 9px;
                max-width: 100%;
                box-sizing: border-box;
                overflow-x: auto;
                white-space: pre-wrap;
                overflow-wrap: anywhere;
                word-break: break-word;
                background: $codeBg;
                border: 1px solid $line;
                border-radius: 6px;
                font-family: $monoFamily;
                font-size: 0.88em;
                line-height: 1.48;
            }
            details.pin-note pre.pin-note-code code {
                padding: 0;
                background: none;
                font-size: inherit;
            }
            details.pin-note code {
                padding: 0.06em 0.26em;
                background: $codeBg;
                border-radius: 3px;
                font-family: $monoFamily;
                font-size: 0.9em;
                overflow-wrap: anywhere;
                word-break: break-word;
            }
            details.pin-note strong {
                color: ${palette.foregroundHex};
                font-weight: 700;
            }
            hr.section-break {
                width: 44px;
                height: 4px;
                margin: 1.8em auto;
                border: 0;
                background:
                    radial-gradient(circle at 2px 50%, $accent 2px, transparent 2.5px) 0 0/4px 4px no-repeat,
                    radial-gradient(circle at 2px 50%, $accent 2px, transparent 2.5px) 20px 0/4px 4px no-repeat,
                    radial-gradient(circle at 2px 50%, $accent 2px, transparent 2.5px) 40px 0/4px 4px no-repeat;
            }
            """.trimIndent(),
        )

        if (typography.squeezeChinesePunctuation) {
            // Avoid combining "palt" and "halt": on Android/Samsung CJK system fonts, HarfBuzz
            // applies both GPOS advance reductions cumulatively and collapses punctuation width to 0.
            sb.appendLine(
                """
                body, p, li, blockquote, dd, h1, h2, h3, h4, h5, h6 {
                    text-spacing-trim: trim-start;
                    font-feature-settings: "chws" 1;
                }
                """.trimIndent(),
            )
        } else {
            sb.appendLine(
                """
                body, p, li, blockquote, dd, h1, h2, h3, h4, h5, h6 {
                    text-spacing-trim: normal;
                    font-feature-settings: normal;
                }
                """.trimIndent(),
            )
        }

        if (palette.isEink) {
            sb.appendLine(
                """
                *, *::before, *::after {
                    transition: none !important;
                    animation: none !important;
                    scroll-behavior: auto !important;
                }
                img {
                    filter: contrast(1.12);
                }
                """.trimIndent(),
            )
        }

        sb.appendLine(
            """
            body:not([data-chapter-role="notes"]) aside[epub|type~="endnote"]:not(.reader-block-footnote),
            body:not([data-chapter-role="notes"]) aside[epub|type~="footnote"]:not(.reader-block-footnote),
            body:not([data-chapter-role="notes"]) aside[epub|type~="note"]:not(.reader-block-footnote),
            body:not([data-chapter-role="notes"]) aside[epub|type~="rearnote"]:not(.reader-block-footnote) {
                display: none !important;
            }
            """.trimIndent(),
        )

        return sb.toString()
    }

    private fun rgba(hex: String, alpha: Double): String {
        val raw = hex.removePrefix("#")
        if (raw.length != 6) return hex
        val red = raw.substring(0, 2).toIntOrNull(16) ?: return hex
        val green = raw.substring(2, 4).toIntOrNull(16) ?: return hex
        val blue = raw.substring(4, 6).toIntOrNull(16) ?: return hex
        return "rgba($red, $green, $blue, $alpha)"
    }

    private fun escapeCssString(raw: String): String =
        raw.replace("\\", "\\\\").replace("\"", "\\\"")
}
