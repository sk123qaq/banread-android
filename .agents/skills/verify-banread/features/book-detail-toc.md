# Book detail + table of contents

Tapping a cover opens `书页详情与目录`: cover, title, author, format, reading
profile, chapter count, a `继续阅读 →` button, and one row per spine chapter.

## Sub-features

- Header block: `《<title>》`, author, `EPUB`, profile badge (`社会科学（6+1
  视角 ▾）` — tappable to change the reading profile), `正文 N 章`.
- Primary action `继续阅读 →` jumps into the reader (resumes the saved cursor;
  `forceReopen` is false on this path).
- Chapter list: ordinal `01`..`NN`, chapter title, rough reading time (`约 1
  分钟`), and a `在读` marker on the chapter holding the cursor.
- Back affordance: content-desc `返回` in the top bar, plus system back.
- Top-right profile pill `社会科学 ▾` mirrors the badge and is the only place
  to re-classify a book.

## How to get to it (user POV)

From the shelf, tap a book's cover. From the reader, system back returns here;
system back again returns to the shelf.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap "验证之书 封面" --desc      # content-desc of the cover, not the title
$V wait "书页详情与目录"
$V assert "《验证之书》" "BanRead QA" "正文 3 章" "第一章 春汛" "第二章 守闸人" "第三章 灯盏"
$V shot 02-book-detail
$V ui tap "继续阅读 →"
$V wait "BanRead Reader Host"
```

## Gotchas

- `验证之书` alone matches the card's title TextView as well as the cover; the
  cover is the clickable region, so address it by `验证之书 封面` (content-desc).
- The badge text carries the profile engine suffix (`（6+1 视角 ▾）`); assert on
  `正文 3 章` and chapter titles rather than the whole badge string.
- `在读` only appears after the book has been opened once — a fresh import has
  no marker until a read happens.
- Chapter rows are tappable; tapping one opens the reader at that chapter and is
  the second entry point to the reader (the map keeps `继续阅读 →` as primary
  because it also proves cursor resume).
