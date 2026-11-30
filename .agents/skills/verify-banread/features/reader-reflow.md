# Reflow reader (EPUB)

The WebView-based reader (`FoliateWebAdapter` + Compose overlay) that renders
the compiled XHTML. This is where a book is actually read, paged, and where the
reading cursor is written back to the database.

## Sub-features

- Chapter render: top overlay shows the current chapter title; the page renders
  the compiled `OEBPS/ch_NN.xhtml` (header line `第 N 章`, chapter title, a
  `验证之书 · 伴读排版` byline, then the body paragraphs).
- Page turning: tap zones are element-based only in spirit — the reader computes
  them from the tap point. In the top 66 % of the page the split is
  42 %/58 %, in the bottom third it widens to prev <32 % and next >58 %, so the
  safe turn points are the extreme left/right margins.
- Volume-key page turn (default on; toggled in Settings).
- Volume-key page turn (default on; toggled in Settings) — volumedown forward,
  volumeup back, verified as cursor ordinal 2→3→2.
- HUD toolbar (tap the centre, not the bottom third): `目录`, `Aa 排版`, `主题`,
  `✦ 伴读`, `更多`. `目录` pops back to the book detail page (the TOC lives
  there); it does not open a sheet.
- Cursor persistence: a turn updates `reading_progress` after a 350 ms debounce,
  and the pending write is flushed on pause/stop/the next open — the row is not
  written on every single turn.
- The `✦ 伴读` pill floats bottom-right while the HUD is hidden; it disappears
  behind the toolbar and its label becomes `伴读生成中 (N)` or
  `✦ 已生成 · 查看` once a blueprint exists.
- Failure mode: the reader has no in-reader error surface. If `open()` fails
  the engine crashes — there is no "this book cannot be opened" screen to
  assert on.

## How to get to it (user POV)

Shelf → tap cover → `继续阅读 →`. Or shelf → cover → tap a chapter row.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap "继续阅读 →"
sleep 3                       # wait for the WebView to commit; a11y only gets the overlay
$V shot 03-reader-ch2
$V rdb "select json_extract(cursorJson,'$.ordinal'), json_extract(cursorJson,'$.href') from reading_progress"
$V page next; sleep 3
$V rdb "select json_extract(cursorJson,'$.ordinal') from reading_progress"   # 3, after the debounce
$V shot 04-reader-ch3
```

## Gotchas

- The reader is a WebView and its **body text never reaches `uiautomator`**: a
  dump shows only the chapter title (`第二章 守闸人`) and the `✦ 伴读` pill.
  Do not `wait` on a paragraph string or on `BanRead Reader Host` — both hang.
  Prove content with `$V rdb` (cursor ordinal/href) and a screenshot.
- Screenshots are the primary evidence for *typesetting* (theme, margins,
  punctuation squeeze); the a11y tree can only prove the chapter overlay.
- Page-turn taps are coordinate-based: no node exists for "next page". Keep them
  in the outer margins, above the bottom third, or use `$V page next`.
- Tapping the centre column opens the HUD instead of turning a page; a journey
  that asserts on `目录` must tap the middle, and a journey that turns pages
  must stay near the edges.
- Short chapters mean one or two turns jump a whole chapter; assert on the cursor
  href, not on a page number.
- After the turn, give the 350 ms debounce time (`sleep 2–3`) before reading the
  DB, and remember nothing is written if you leave via a crash.
