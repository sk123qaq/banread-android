# BanRead feature map

One file per user-facing surface, written from the user's point of view so a
verification run can pick a feature, drive it, and say what proves it worked.

The app is a three-tab shell — `书架`, `设置`, and the reader the shelf opens —
plus a settings stack of eight subpages and two sheets (book detail, companion).
Books arrive by file import, by the desktop gateway, or from a shared `.bcnote`;
the shelf is the only place they land.

| Feature | File | Entry point | Needs a book? |
| --- | --- | --- | --- |
| Local import + bookshelf | [bookshelf-import.md](bookshelf-import.md) | `导入` pill, top right | no (creates one) |
| Book detail + table of contents | [book-detail-toc.md](book-detail-toc.md) | tap a cover on the shelf | yes |
| Reflow reader (EPUB) | [reader-reflow.md](reader-reflow.md) | `继续阅读 →` on detail | yes |
| Settings: theme, fonts, page-turn | [settings-theme-prefs.md](settings-theme-prefs.md) | `设置` tab | no |
| BYOK model management | [byok-model-management.md](byok-model-management.md) | `设置` → `AI 模型` | no |
| Cloud sync (WebDAV / S3) | [cloud-sync.md](cloud-sync.md) | `设置` → `云端同步` | no |
| Desktop gateway pairing | [desktop-gateway.md](desktop-gateway.md) | `设置` → `桌面连接`, or a `bc-pair://` link | no |
| Transfer hub (send / offline bundle) | [transfer-hub.md](transfer-hub.md) | `设置` → `扫码` / `二维码` / `链接` / `离线包` | for export |
| Companion sheet | [companion-sheet.md](companion-sheet.md) | `✦ 伴读` in the reader | yes |

Not yet mapped (drive these only after adding a file here): PDF reader
(`PdfReader` route — needs a PDF fixture), annotations and full-text search
inside a book, receiving a `.bcnote` / share-link bundle from another app, and
RAG/semantic search over the library.

Shared preconditions: a booted AVD (`banread-verify up`), the APK installed,
and a clean data dir (`banread-verify reset`) when a journey counts books or
prefs.
