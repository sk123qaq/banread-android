# BanRead feature map

One file per user-facing surface, written from the user's point of view so a
verification run can pick a feature, drive it, and say what proves it worked.

The app has three screens plus two sheets. Everything starts at the bookshelf;
there is no other intake path in the shipped build.

| Feature | File | Entry point | Needs a book? |
| --- | --- | --- | --- |
| Local import + bookshelf | [bookshelf-import.md](bookshelf-import.md) | `导入` pill, top right | no (creates one) |
| Book detail + table of contents | [book-detail-toc.md](book-detail-toc.md) | tap a cover on the shelf | yes |
| Reflow reader (EPUB) | [reader-reflow.md](reader-reflow.md) | `继续阅读 →` on detail | yes |
| Settings: theme + reader prefs | [settings-theme-prefs.md](settings-theme-prefs.md) | `设置` tab, bottom right | no |
| Companion sheet | [companion-sheet.md](companion-sheet.md) | `✦ 伴读` in the reader | yes |

Not yet mapped (drive these only after adding a file here): PDF reader
(`PdfReader` route — needs a PDF fixture), desktop-gateway pairing
(`bc-pair://` paste flow), cloud shard sync, BYOK model management, annotations
and full-text search inside a book.

Shared preconditions: a booted AVD (`banread-verify up`), the APK installed,
and a clean data dir (`banread-verify reset`) when a journey counts books.
