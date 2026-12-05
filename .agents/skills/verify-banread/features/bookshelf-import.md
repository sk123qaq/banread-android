# Local import + bookshelf

The main intake for a book. `导入` opens the system file picker (SAF,
`ActivityResultContracts.OpenMultipleDocuments`, supporting EPUB, MOBI, AZW3,
PDF, TXT, Markdown, `.bcbook` study packs, and `.zip`); chosen files are copied
into app storage, parsed, and (for reflow formats) compiled into XHTML. A paired
desktop gateway and a shared `.bcnote` are the other two intakes — see
`desktop-gateway.md` and `transfer-hub.md` — but the shelf is where all three
land.

## Sub-features

- Multi-format import through the system picker: EPUB, MOBI, AZW3, PDF, TXT,
  Markdown, `.bcbook`; the shelf gains a card and `个人藏书（filtered/total）`
  (e.g. `个人藏书（1/1）`) increments.
- Classification from OPF `dc:subject` (`social` for the EPUB fixture, i.e.
  `社会科学`); books without a subject (including TXT/MD/PDF) fall back to
  `default_read_type` (`社会科学`), so the badge is not evidence that the text
  was analysed.
- Cover extraction: EPUB `cover-image` or PDF page 0 rendered via `PdfRenderer`
  becomes the card cover and gets `<title> 封面` (or `<title> 宽幅封面` for
  wide covers) content description; books without a cover render a cloth spine
  fallback.
- Shelf search, filter, and sort:
  - Search bar (`搜索书名、作者…`, placeholder visible in UI, `搜索` icon).
  - Profile filter pills (`全部视角`, `实用型书`, `想象文学`, `历史书`,
    `科学与数学`, `哲学书`, `社会科学`, `图册与视觉`).
  - Status filter pills (`全部`, `在读`, `未读`, `已读`).
  - Sort dropdown (`排序` / `最近阅读`, `最近导入`, `书名`, `进度`).
- Card overflow menu & metadata editing: tapping the 3-dot icon (`<title> 更多操作`)
  or long-pressing a card opens a bottom sheet with `查看详情与目录`,
  `切换阅读视角（…）`, `编辑书名 / 作者 / 封面`, `分享此书`, and `移出书架`.
  `编辑书名 / 作者 / 封面` opens `编辑书籍信息` (title, author, cover image
  picker, cloth spine toggle and color swatches).
- Batch mode (`管理` top-right pill): toggles multi-select with `已选 N 本`,
  `全选`, `改视角`, `分享`, `删除`, `取消`.
- Deletion: via card overflow → `移出书架` (`移出` / `取消` in the `移出书架`
  dialog) or batch `删除` (`批量移出书架` dialog).
- Re-importing the same file is deduplicated by `bookSourceSha256`, showing
  `《<title>》已在书架中（跳过重复导入）`.

## How to get to it (user POV)

Start on `书架` (the app opens there). Top-right `导入` pill opens the picker
(or `+ 导入本地图书` when empty). In the picker: `Show roots` → `Downloads` →
tap the file. The app returns to the shelf with the new card.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V up            # or: already running, then $V doctor
$V reset         # empty shelf: 个人藏书（0/0） / 书架尚空
$V open
$V import-local  # builds+pushes /tmp/verify-sample.epub, then drives the picker
$V wait 验证之书
$V assert "个人藏书（1/1）" "BanRead QA" "社会科学"
$V shot 01-shelf-imported
$V db "select title, author, readProfileId, format from works"

# Overflow sheet & metadata edit dialog
$V tap "验证之书 更多操作" --desc
$V wait "编辑书名 / 作者 / 封面"
$V tap "编辑书名 / 作者 / 封面"
$V wait "编辑书籍信息"
$V shot 01c-edit-metadata
$V tap "取消"
```

`import-local` accepts any path (e.g. `$V import-local /tmp/verify-sample.pdf`
or `.txt`/`.md`/`.mobi`) and drives plain taps (`导入` → `Show roots` →
`Downloads` → file).

## Gotchas

- `导入` — a naive substring match on `导入` hits the empty-state paragraph
  (`支持本地导入 EPUB…`) or `+ 导入本地图书`; `ui.py` prefers an exact match,
  then the shortest partial.
- After tapping the file, import is asynchronous: `wait 验证之书` (or filename
  stem for PDF/TXT/MD) instead of a fixed sleep.
- `个人藏书（filtered/total）` shows both filtered and total counts, e.g.
  `个人藏书（1/1）`, not `个人藏书（1）`.
- Compiled output proves EPUB/TXT/MD/MOBI parsing happened:
  `$V files compiled` lists `<workId>/OEBPS/ch_01..ch_03.xhtml`, `content.opf`,
  `nav.xhtml`, `images/cover.png`. PDFs store the original file and extracted
  cover rather than compiled XHTML chapters until reflow conversion is run.
