# Reflow reader (EPUB / TXT / MD / MOBI)

The WebView-based reader (`FoliateWebAdapter` + Compose overlay) that renders
compiled XHTML chapters. This is where a reflowable book is read, paged,
annotated, searched, and where the reading cursor is written back to SQLite.

## Sub-features

- Minimal immersive overlay (HUD hidden): top bar shows the current chapter
  title + bookmark indicator icon (`已加书签`) when bookmarked; bottom bar shows
  `N% · 本章剩余约 M 分钟` on the left and the `伴读` pill (or `伴读生成中 (N)` /
  `已生成 · 查看`) on the right.
- Page turning: tap zones in the WebView (left/right margins turn prev/next;
  center toggles HUD). Volume-key page turn (`音量键翻页`, default on) maps
  `volumedown` → next page and `volumeup` → previous page.
- Top HUD (when HUD is visible): `返回目录` (back to `BookDetail`), chapter
  title, `书内搜索` (opens `ReaderSearchOverlay`), `添加书签` / `取消书签`
  (toggles `BOOKMARK` annotation), and `分享批注` (exports Markdown).
- Bottom HUD (when HUD is visible): `‹ 上一章` / progress slider / `下一章 ›`,
  and five sheet buttons: `目录与批注`, `Aa 排版`, `主题`, `伴读`, `更多`.
- `目录与批注` drawer (`ReaderTocDrawer`): three tabs — `目录`, `批注 N`,
  `书签 N` (with `导出 Markdown` on the `批注` tab) and `关闭目录`. Tapping a
  chapter or annotation jumps in the WebView and closes the drawer.
- `书内搜索` overlay (`ReaderSearchOverlay`): `书内搜索` input (`输入关键词，全书中检索`),
  hit count (`命中 N 处`), tap a hit to jump with highlight pulse, `关闭搜索`.
- `Aa 排版`: sliders + step buttons for `字号`, `行高`, `段距`, `页边距`, plus
  `对齐` (`两端对齐`, `左对齐`).
- `主题`: 5 themes (`素白`, `暖纸`, `夜墨`, `纯黑`, `墨水屏`) + `跟随系统深色`.
- `更多`: font selector (`+ 导入字体`), `中文标点挤压`, `音量键翻页`,
  `阅读时屏幕常亮` (`FLAG_KEEP_SCREEN_ON`), and `翻页动画` (locked to no
  animation under `墨水屏`).
- Text selection & annotations: long-pressing WebView text opens
  `SelectionFloatingActionBar` (`荧光块`, `下划线`, `波浪线`, color swatches,
  `笔记`, `细读`, `解释`, `翻译`, `图解`, `追问`, `复制`).
- Formatted `pin-note` (`眉批`, PR #37): notes with comments render inline below
  the target `[data-block-id]` paragraph as a `<details class="pin-note">` with
  summary `眉批 · <标题>` (from leading `# <标题>` markdown, else `眉批`) and
  structured markdown body (`h4`/`h5`, `ul`/`ol`, `blockquote`, `pre`/`code`,
  `hr`, inline `**`/`code`), isolated by `note.ordinal === docOrdinal` so notes
  from one chapter never bleed into another.
- Cursor persistence: turns update `reading_progress` after a 350 ms debounce
  and flush on pause/stop/open.
- Error surface: if `open()` fails, shows `这本书暂时打不开` with `重试` and
  `返回目录`.

## How to get to it (user POV)

Shelf → tap cover → `开始阅读 →` (or `继续阅读 · ... →`, or tap any chapter row).

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap "开始阅读 →"
sleep 3
$V shot 03-reader-ch1
$V rdb "select json_extract(cursorJson,'$.ordinal'), json_extract(cursorJson,'$.href') from reading_progress"
$V page next; sleep 3
$V rdb "select json_extract(cursorJson,'$.ordinal') from reading_progress"   # 2
$V shot 04-reader-turned

# HUD, bookmark, TOC drawer, search
$V tap-at 540 1200
$V wait "目录与批注"
$V shot 04b-reader-hud
$V tap "添加书签" --desc
$V rdb "select colorToken from annotations"                                  # BOOKMARK
$V tap "目录与批注"
$V wait "书签 1"
$V tap "关闭目录" --desc

# Long-press selection + pin-note
adb -s emulator-5554 shell input swipe 300 860 300 860 1200
$V wait "笔记"
$V tap "笔记"
$V wait "添加阅读笔记"
$V tap "笔记内容"
adb -s emulator-5554 shell input text "\#%sPinNoteTitle"
$V key enter
adb -s emulator-5554 shell input text "-%sBulletOne"
$V key back; sleep 1
$V tap "保存"
sleep 2
$V shot 04g-pin-note-rendered
```

## Gotchas

- `uiautomator` does not reliably expose WebView text immediately after page
  load; prove navigation and content with `$V rdb` + screenshots rather than
  waiting on body paragraphs.
- `adb shell input text` fails with `NullPointerException` on non-ASCII (CJK)
  characters and treats `#` as a shell comment unless escaped (`\#`). Use ASCII
  tokens when driving `书内搜索` or `添加阅读笔记` via `adb shell input text`.
- `导出 Markdown` inside `ReaderTocDrawer` is visible only when the `批注 N` tab
  is selected.
- Center tap (`540 1200`) toggles the HUD; outer margins (`$V page next` /
  `prev`) turn pages. Give the 350 ms debounce `sleep 2–3` before querying
  `reading_progress`.
