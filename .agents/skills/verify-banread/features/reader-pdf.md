# PDF reader (fixed-layout + VLM crop)

Native `PdfRenderer`-backed fixed-layout reader (`PdfiumPageAdapter` +
`PdfReaderScreen`) for PDF documents. Supports tap/swipe/volume-key paging,
auto-margin white-space crop, night color inversion, pinch/double-tap zoom,
bookmarks, VLM region crop (`框选图问`), and switching to reflowable mode when
a text layer exists.

## Sub-features

- SAF import: `importLocalBook` resolves `DISPLAY_NAME` so imported PDFs keep
  their real filename/title instead of raw SAF numeric document IDs, and enters
  through `书页详情与目录` (never bypassing `BookDetailScreen`).
- Mini chrome (HUD hidden): top bar shows `<title>` pill and
  `<page> / <count> · 已裁白边` pill (omits `· 已裁白边` when auto-crop is off;
  shows bookmark icon `当前页已加书签` when bookmarked); bottom bar shows
  `框选图问` (`退出框选` when active) and either `重置缩放 (N.Nx)` when zoomed
  or `切换流式` when `canReflow` is true.
- Paging & zoom: edge taps (`$V page next` / `prev`), horizontal swipe, volume
  keys (`volumedown` / `volumeup`), double-tap zoom (`2.2x` ↔ `1x`), and
  pinch-to-zoom (`1x..5x`).
- PDF HUD (tap center):
  - Top bar: `返回`, title, `<page> / <count> ▾` (opens `跳转到指定页` dialog),
    and `添加本页书签` / `取消本页书签` (`BOOKMARK` annotation on `PdfPage`).
  - Bottom bar: page slider + `上一页` / `下一页`, plus action pills
    `自动裁白边`, `夜间反色`, `主题`, `框选图问`, and optional `重置缩放` /
    `切换流式重排`.
- VLM region crop (`框选图问`): drag a rectangle over the rendered page to open
  `ScannedCropPromptDialog`; submitting opens `PdfVlmResultSheet` (supports
  multi-turn follow-up and `存为笔记`, and requires a vision-capable BYOK
  model `supportsVision = true`).
- Cursor persistence: stores `surfaceMode = PDF_FIXED` and
  `ReadingAnchor.PdfPage` (`pageIndex`) in `reading_progress`.

## How to get to it (user POV)

Shelf → tap PDF cover → `书页详情与目录` (`PDF`, `共 N 页`) → `开始阅读 →`
(or `继续阅读 · 第 P 页 (N%) →`).

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
python3 .agents/skills/verify-banread/bin/make-fixture-pdf.py /tmp/verify-sample.pdf
$V import-local /tmp/verify-sample.pdf
$V wait "verify-sample" --timeout 20
$V tap "verify-sample 封面" --desc
$V wait "书页详情与目录"
$V assert "PDF" "共 2 页" "开始阅读 →"
$V tap "开始阅读 →"
$V wait "框选图问"
$V assert "1 / 2" "框选图问"
$V shot 06c-pdf-reader
$V page next
sleep 2
$V assert "2 / 2"
$V rdb "select workId, surfaceMode, json_extract(cursorJson,'$.pageIndex') from reading_progress"
$V tap-at 540 1200
$V wait "自动裁白边"
$V assert "夜间反色" "主题" "框选图问"
$V shot 06d-pdf-hud
```

## Gotchas

- `PdfReader` is entered through `BookDetailScreen` (`开始阅读 →` / `继续阅读`),
  not directly from the shelf card.
- Pure-image/scanned PDFs without an extractable text layer omit `切换流式` /
  `切换流式重排` (`canReflow = false`).
- `框选图问` end-to-end answer generation is `verified-unreachable` offline
  without a funded vision-capable BYOK provider; entering crop mode and the
  HUD toggles are offline-drivable.
