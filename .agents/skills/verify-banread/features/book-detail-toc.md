# Book detail + table of contents

Tapping any book cover on the shelf (including PDFs) opens `书页详情与目录`:
cover, title, author, format badge (`EPUB`, `PDF`, `TXT`, `MD`, `MOBI`, etc.),
reading profile pill (`阅读视角 · <name> ▾`), progress bar, primary CTA, and a
three-tab area (`目录`, `批注与书签 (N)`, `伴读归档 (N)`).

## Sub-features

- Hero card: `《<title>》`, author, format pill (`EPUB`, `PDF`, or `PDF · 扫描版`),
  profile pill (`阅读视角 · 社会科学 ▾`) which opens the perspective picker,
  progress summary (`已读 N% · 正文 M 章` for reflow or `已读 N% · 共 M 页`
  for PDF), remaining reading time or current PDF page (`第 P / M 页`), and
  primary CTA (`开始阅读 →` at 0%, `继续阅读 · 第 N 章 (P%) →` for reflow, or
  `继续阅读 · 第 P 页 (N%) →` for PDF).
- Top bar: `返回` (content-desc), `书页详情与目录`, `分享此书` (content-desc),
  and `更多操作` (content-desc) menu (`编辑书名 / 作者 / 封面`,
  `清理本书伴读缓存`, `移出书架`).
- Three tabs:
  - `目录`: body chapters (`01`..`NN`, title, `约 M 分钟`), folded
    `全书注释与考据（N）`, and collapsible `前置/版权等水章 · N 节`; for PDFs,
    lists the document entry (`01 <title>`).
  - `批注与书签 (N)`: filter pills (`全部`, `高亮`, `笔记`, `书签`),
    `导出 Markdown`, and annotation cards (`直跳原文`, `换色`, `编辑笔记`, `删除`).
  - `伴读归档 (N)`: saved companion artifacts and desktop notes (`直达查看`,
    `置顶防清理` / `已置顶防清理`, `删除`).

## How to get to it (user POV)

From the shelf, tap any book's cover (both EPUB/TXT/MD/MOBI and PDF land here
first). From the reader, back returns here; back again returns to the shelf.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap "验证之书 封面" --desc      # content-desc of the cover, not the title
$V wait "书页详情与目录"
$V assert "《验证之书》" "BanRead QA" "正文 3 章" "第一章 春汛" "第二章 守闸人" "第三章 灯盏"
$V shot 02-book-detail
$V ui tap "开始阅读 →"               # or "继续阅读" once progress > 0
sleep 3
$V rdb "select json_extract(cursorJson,'$.href') from reading_progress"
```

## Gotchas

- `验证之书` alone matches the card's title TextView as well as the cover; address
  the cover by `<title> 封面` (or `<title> 宽幅封面` for landscape covers).
- The CTA is `开始阅读 →` before any progress is saved, and `继续阅读 · ... →`
  afterwards; match `开始阅读` or `继续阅读` accordingly.
- PDFs no longer skip `BookDetailScreen`: tapping a PDF cover opens
  `书页详情与目录` with `PDF` and `共 M 页`, and `开始阅读 →` / `继续阅读`
  routes to `PdfReaderScreen`.
- The profile pill reads `阅读视角 · <name> ▾`; assert on `正文 N 章` (or
  `共 M 页` for PDF) and chapter titles rather than the full badge string if the
  book's profile varies.
