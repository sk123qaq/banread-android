# Reflow reader (EPUB)

The WebView-based reader (`FoliateWebAdapter` + Compose overlay) that renders
the compiled XHTML. This is where a book is actually read, paged, and where the
reading cursor is written back to the database.

## Sub-features

- Chapter render: top overlay shows the current chapter title; the page renders
  the compiled `OEBPS/ch_NN.xhtml` (header line `第 N 章`, chapter title, a
  `验证之书 · 伴读排版` byline, then the body paragraphs).
- Page turning: tap the right 30 % to advance, left 30 % to go back; tapped
  through this 3-chapter fixture, two taps walked 第一章 → 第三章.
- Volume-key page turn (default on; toggled in Settings).
- HUD toolbar (tap the centre): `目录`, `Aa 排版`, `主题`, `✦ 伴读`, `更多`.
- Cursor persistence: every turn writes `reading_progress.cursorJson`
  (`reflow_cfi` with ordinal, href, cfi, textQuote) and `updatedAtMs`.
- The `✦ 伴读` pill floats bottom-right over the page.

## How to get to it (user POV)

Shelf → tap cover → `继续阅读 →`. Or shelf → cover → tap a chapter row.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap "继续阅读 →"
$V wait "BanRead Reader Host" --timeout 30
$V ui wait "河面在三月的夜里解冻" --timeout 30   # WebView text lands in the a11y tree
$V shot 03-reader-ch1
# next page: right zone, x > 0.70 * 1080 — twice, then assert we moved chapters
$V page next; sleep 2
$V page next; sleep 2
$V assert "灯盏是旧式的"          # now on 第三章
$V shot 04-reader-ch3
$V rdb "select workId, surfaceMode, updatedAtMs from reading_progress"
```

## Gotchas

- The reader is a WebView: its text reaches `uiautomator` only after the page
  commits. A dump taken immediately after `继续阅读 →` shows only the overlay
  (`第一章 春汛`, `✦ 伴读`) and looks empty. Always `wait` on a paragraph string.
- Screenshots are still the primary evidence for *typesetting* (theme, margins,
  punctuation squeeze) — the a11y tree proves the text, not how it looks.
- Page-turn taps are zone-based, not element-based: no node exists for "next
  page". Keep coordinates outside 30 %/70 % and well below the status bar.
- Tapping the centre column opens the HUD instead of turning a page; a journey
  that asserts on `目录` must tap the middle, and a journey that turns pages
  must stay near the edges.
- Short chapters mean one or two turns jump a whole chapter; assert on the
  chapter's first body sentence, not on a page number.
