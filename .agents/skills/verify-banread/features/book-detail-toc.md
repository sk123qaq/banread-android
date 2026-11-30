# Book detail + table of contents

Tapping a cover opens `书页详情与目录`: cover, title, author, format, reading
profile, chapter count, a `继续阅读 →` button, and the chapter list (one row per
spine chapter, under notes and front-matter blocks when the book has them).

## Sub-features

- Header block: `《<title>》`, author, format in caps (`EPUB`), profile badge
  (`社会科学（6+1 视角 ▾）`) — tapping the badge opens the same re-classify sheet
  as the top-right pill — and `正文 N 章`.
- Primary action `继续阅读 →` jumps into the reader (resumes the saved cursor;
  `forceReopen` is false on this path).
- Chapter list: ordinal `01`..`NN`, chapter title, rough reading time (`约 1
  分钟`), and a `在读` marker. The marker prefers the saved cursor and falls
  back to `chapters.firstOrNull { it.kind == "body" }`, so a fresh import already
  shows `在读` on 第一章 (product behaviour, see Gotchas).
- Front/back matter is folded: a collapsed `前置/版权等水章 · N 节` capsule and a
  `全书注释与考据（N）` block appear between the body chapters.
- Back affordance: content-desc `返回` in the top bar, plus system back.
- Top-right profile pill `社会科学 ▾` and the hero badge both open the
  re-classify sheet; neither is unique.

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
sleep 3
$V rdb "select json_extract(cursorJson,'$.href') from reading_progress"
```

## Gotchas

- `验证之书` alone matches the card's title TextView as well as the cover; the
  cover is the clickable region, so address it by `验证之书 封面` (content-desc).
- The badge text carries the profile engine suffix (`（6+1 视角 ▾）`); assert on
  `正文 3 章` and chapter titles rather than the whole badge string.
- `在读` is *not* proof that the book was opened: the fallback puts it on the
  first body chapter right after import. Prove a read with
  `reading_progress.updatedAtMs`, not with the badge.
- The chapter rows and the `继续阅读 →` button both enter the reader — tapping a
  row opens it at that chapter. The map keeps `继续阅读 →` as primary because it
  also proves cursor resume. A PDF-only work skips this screen entirely and goes
  straight to `PdfReader`.
