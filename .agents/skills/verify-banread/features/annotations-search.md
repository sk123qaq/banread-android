# Annotations, bookmarks & in-book search

Reflowable reading annotations (highlights, underlines, squiggly underlines,
colored swatches, notes, formatted `pin-note` cards), bookmarks, and in-book
full-text search (`书内搜索`), plus `目录与批注` / `BookDetail` management and
Markdown export.

## Sub-features

- Selection action bar (`SelectionFloatingActionBar`, triggered on WebView text
  selection):
  - Highlight styles: `荧光块` (`BACKGROUND`), `下划线` (`SOLID`), `波浪线`
    (`WAVY`).
  - Five color swatches (`YELLOW`, `GREEN`, `BLUE`, `PINK`, `PURPLE`).
  - Actions: `笔记` (opens `SelectionNoteDialog` `添加阅读笔记` / `笔记内容` /
    `保存`), `细读`, `解释`, `翻译`, `图解`, `追问`, `复制`.
- Inline annotation editor (`AnnotationEditBar`, triggered when tapping an
  existing highlight in the reader or `编辑` inside `目录与批注`): style pills,
  color swatches, `编辑笔记` (`编辑批注笔记`), `删除高亮`, and `关闭批注工具栏`.
- `目录与批注` drawer (`ReaderTocDrawer`):
  - Three tabs: `目录`, `批注 N`, `书签 N`.
  - `批注 N` tab exposes `导出 Markdown` (`shareAnnotationsMarkdown`) and per-row
    `编辑` / `删除` plus tap-to-jump.
  - `书签 N` tab lists `BOOKMARK` rows with tap-to-jump and `删除`.
- In-book search (`ReaderSearchOverlay`): top HUD `书内搜索` → input (`书内搜索`
  / `输入关键词，全书中检索`), IME Search or 250 ms debounce → `命中 N 处` → tap
  hit to jump with highlight pulse (`goTo(..., highlightPulseMs = 1_600L)`) and
  auto-dismiss.
- `BookDetailScreen` `批注与书签 (N)` tab: filter pills (`全部`, `高亮`, `笔记`,
  `书签`), `导出 Markdown`, and per-card `直跳原文`, `换色`, `编辑笔记`, `删除`.
- SQLite persistence (`banread_reader_v1.db` → `annotations` table):
  - `colorToken`: `BOOKMARK` for bookmarks, or `<STYLE>:<COLOR>` / `<COLOR>` for
    highlights.
  - Soft deletes populate `deletedAtMs` (tombstone sync).

## How to get to it (user POV)

Open any reflowable book → tap center for HUD → `书内搜索` (top bar) /
`添加书签` (top bar) / `目录与批注` (bottom bar), or long-press text in the
WebView to open `SelectionFloatingActionBar`. From `书页详情与目录`, switch to
`批注与书签 (N)`.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V tap-at 540 1200
$V wait "目录与批注"
$V tap "添加书签" --desc
$V rdb "select workId, colorToken, deletedAtMs from annotations"

# In-book search
$V tap "书内搜索" --desc
$V wait "输入关键词，全书中检索"
$V tap "书内搜索"
adb -s emulator-5554 shell input text "banread"
$V key enter
$V wait "命中"
$V shot 04e-search-hits
$V tap "关闭搜索" --desc

# Drawer tabs + Markdown export
$V tap "目录与批注"
$V wait "批注"
$V tap "批注 0"
$V assert "导出 Markdown"
$V tap "书签 1"
$V shot 04f-toc-bookmarks
$V tap "关闭目录" --desc
```

## Gotchas

- `adb shell input text` throws `NullPointerException` on CJK characters; test
  in-book search and note input on the emulator with ASCII tokens that appear in
  the fixture (or keep CJK interaction tests in Robolectric Compose UI tests).
- Long-press WebView selection under headless software rendering (`-gpu off`)
  may not trigger Chromium's drag-handle selection reliably; verify `annotations`
  and `SelectionFloatingActionBar` end-to-end in `ReflowReaderScreenComposeTest`
  and verify bookmarks + search + drawer + `导出 Markdown` on the emulator.
- Deleting an annotation sets `deletedAtMs` rather than erasing the SQLite
  row so multi-device sync tombstones propagate.
