# Local import + bookshelf

The main intake for a book. `导入` opens the system file picker (SAF,
`ActivityResultContracts.OpenDocument`, mime `*/*`); the chosen file is copied
into app storage, parsed, and compiled into the reader's XHTML. A paired
desktop gateway and a shared `.bcnote` are the other two intakes — see
`desktop-gateway.md` and `transfer-hub.md` — but the shelf is where all three
land.

## Sub-features

- Import an EPUB through the system picker; the shelf gains a card and
  `个人藏书（N）` increments.
- Classification from the OPF `dc:subject` (`social` for this fixture, i.e.
  `社会科学`); a book without a subject falls back to `default_read_type`, so
  the badge is not evidence that the text was analysed.
- Cover extraction: EPUB `cover-image` becomes the card cover and gets the
  `验证之书 封面` content description.
- Shelf filtering by seven pills (`全部`, `实用型书`, `想象文学`, `历史书`,
  `科学与数学`, `哲学书`, `社会科学`, `图册与视觉`) plus a search field whose
  placeholder `搜索书名、作者…` is not exposed to the a11y tree.
- Deletion: every card carries a visible trash affordance with content-desc
  `删除 <title>`; it asks `移出书架？` (`确认删除` / `取消`) and then removes
  the card. The right-swipe gesture belongs to the BYOK list, not the shelf.
- Re-importing the same file is deduplicated by source sha256, so a shelf count
  of N+1 needs a book with different bytes; the header count is
  `个人藏书（N）` where N is the *filtered* list size, so an active non-`全部`
  pill lowers it.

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
- `$V reset` (`pm clear`) is the fast way back to an empty shelf; deleting the
  last card through the dialog also empties it, but a half-finished delete
  leaves `个人藏书（1）` behind.
- Compiled output is the proof that parsing happened, not the card alone:
  `$V files compiled` should list `OEBPS/ch_01..ch_03.xhtml`, `content.opf`,
  `nav.xhtml`, `images/cover.png`.
