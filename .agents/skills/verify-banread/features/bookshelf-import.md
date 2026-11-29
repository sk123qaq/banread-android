# Local import + bookshelf

The only way a book enters the app. `导入` opens the system file picker
(SAF, `ActivityResultContracts.OpenDocument`, mime `*/*`); the chosen file is
copied into app storage, parsed, and compiled into the reader's XHTML.

## Sub-features

- Import an EPUB through the system picker; the shelf gains a card and
  `个人藏书（N）` increments.
- Automatic classification: the parsed text decides the reading profile
  (this fixture lands in `社会科学`), with the profile badge on the card.
- Cover extraction: EPUB `cover-image` becomes the card cover and gets the
  `验证之书 封面` content description.
- Shelf filtering by profile pill (`全部`, `实用型书`, `想象文学`, `历史书`,
  `科学与数学`, `哲学书`, `社会科学`) and a search icon.
- Deletion: each card has a `删除 <title>` affordance (long-press/right-swipe
  area); the detail screen documents "右滑卡片可移除（5 秒内支持撤销）" for the
  BYOK list, not the shelf — treat shelf delete as its own journey.
- Re-importing the same file is deduplicated by source sha256, so a shelf count
  of N+1 needs a book with different bytes.

## How to get to it (user POV)

Start on 书架 (the app opens there). Top-right `导入` pill, next to the app
name, opens the picker. In the picker: `Show roots` → `Downloads` → tap the
file. The app returns to the shelf with the new card.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V up            # or: already running, then $V doctor
$V reset         # empty shelf: 个人藏书（0） / 空状态文案
$V import-local  # builds+pushed /tmp/verify-sample.epub, then drives the picker
$V wait 验证之书
$V assert "个人藏书（1）" "BanRead QA" "社会科学"
$V shot 01-shelf-imported
$V db "select title, author, readProfileId from works"
```

`import-local` is plain taps (导入 → Show roots → Downloads → file), not a
test-only hook. Step by step if it needs debugging:

```bash
$V ui tap 导入
$V ui wait "Show roots" --desc
$V ui show verify-sample.epub     # often already listed: the picker remembers Downloads
$V ui tap "Show roots" --desc     # only if it is not
$V ui tap-last Downloads          # the drawer row, not the breadcrumb with the same text
$V ui tap-stable verify-sample.epub
```

## Gotchas

- `导入` — a naive substring match on `导入` hits the empty-state
  paragraph (`支持本地导入 EPUB…`) and taps nothing useful. `ui.py` prefers an
  exact match, then the shortest partial; keep that rule if you write your own
  driver.
- After tapping the file, the import is asynchronous: `wait 验证之书` (up to
  ~10 s on a cold WebView-less first parse) instead of a fixed sleep.
- `pm clear` is the only way back to an empty shelf; deleting cards one by one
  leaves `个人藏书（1）`-style state behind if the last delete is missed.
- Compiled output is the proof that parsing happened, not the card alone:
  `$V files compiled` should list `OEBPS/ch_01..ch_03.xhtml`, `content.opf`,
  `nav.xhtml`, `images/cover.png`.
