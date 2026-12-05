# BanRead feature map

One file per user-facing surface, written from the user's point of view so a
verification run can pick a feature, drive it, and say what proves it worked.

The app is a two-tab shell — `书架`, `设置` — plus book detail (`书页详情与目录`),
the reflow and PDF readers it opens, a settings stack of subpages, and the
companion sheet (`伴读`). Books arrive by local file import, by the desktop
gateway, or from a shared `.bcnote` / share link; the shelf is where all three
land.

| Feature | File | Entry point | Needs a book? |
| --- | --- | --- | --- |
| Local import + bookshelf | [bookshelf-import.md](bookshelf-import.md) | `导入` pill, top right | no (creates one) |
| Book detail + table of contents | [book-detail-toc.md](book-detail-toc.md) | tap a cover on the shelf | yes |
| Reflow reader (EPUB / TXT / MD / MOBI) | [reader-reflow.md](reader-reflow.md) | `开始阅读 →` / `继续阅读` on detail | yes |
| PDF reader (fixed-layout + VLM crop) | [reader-pdf.md](reader-pdf.md) | `开始阅读 →` / `继续阅读` on a PDF's detail | yes (PDF) |
| Settings: theme, fonts, page-turn | [settings-theme-prefs.md](settings-theme-prefs.md) | `设置` tab | no |
| BYOK model management | [byok-model-management.md](byok-model-management.md) | `设置` → `AI 模型` | no |
| Cloud sync (WebDAV / S3) | [cloud-sync.md](cloud-sync.md) | `设置` → `云端同步` | no |
| Desktop gateway pairing | [desktop-gateway.md](desktop-gateway.md) | `设置` → `桌面连接`, or a `bc-pair://` link | no |
| Transfer hub (send / offline bundle) | [transfer-hub.md](transfer-hub.md) | `设置` → `扫码` / `二维码` / `链接` / `离线包` | for export |
| Companion sheet | [companion-sheet.md](companion-sheet.md) | `伴读` pill in the reflow reader | yes |

Not yet mapped (drive these only after adding a file here): receiving a
`.bcnote` / share-link bundle from another app via system intent.

Shared preconditions: a booted AVD (`banread-verify up`), the APK installed,
and a clean data dir (`banread-verify reset`) when a journey counts books or
prefs.
