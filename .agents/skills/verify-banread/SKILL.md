---
name: verify-banread
description: Drive the real BanRead Android app (app.banread.app) on a headless emulator to prove a user-facing feature works — launch, import a book, read, change settings, manage BYOK models, configure cloud sync, pair a desktop gateway, bundle books offline, capture screenshots and on-device database/prefs evidence. Use when asked to verify, screenshot, reproduce, or manually drive BanRead's bookshelf, reader, detail page, settings stack, or companion sheet.
---

# Verify BanRead on an emulator

BanRead is a Compose Android app: bookshelf → book detail → WebView reader, plus
a `设置` tab that stacks eight subpages (theme/reader prefs, BYOK models, cloud
sync, desktop gateway, the transfer hub) and a companion sheet. Its main intake
is a system file picker, so verification needs a real file on the device and
real taps.

Everything below runs from the repo root. `$V` is the helper:

```bash
V=.agents/skills/verify-banread/bin/banread-verify
```

Feature journeys live in `features/` — read the one you are proving
(`features/README.md` is the index) before driving.

## Launch

One-time prerequisites, when `banread-verify doctor` reports no device and
`~/.android/avd/banread-verify.avd` does not exist:

```bash
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --install \
  "emulator" "system-images;android-35;default;x86_64"
```

`$V up` does the rest and is safe to re-run: it creates the AVD `banread-verify`
(`pixel_6`, 3 GB RAM, 4 GB data) if absent, boots it headless, disables
animations, builds the debug APK when it is missing (`--build` forces a
rebuild), installs it, and launches the app. It prints the run's evidence dir.

```bash
$V up            # boot + install + launch; prints artifacts/verify-banread/<run>/
$V up --build    # same, after a clean build
```

Ready means the bookshelf is on screen — `up` waits for `书架` in the
accessibility tree, not merely for the process to exist. The emulator needs ~10–40 s to boot on this host; `up` allows
up to 300 s and tails `emulator.log` if it overruns.

Launch gotchas that will waste an hour if you hit them blind:

- `-gpu swiftshader_indirect` (the usual AOSP advice) **segfaults** here, as does
  `-verbose -show-kernel`. The working combination, hard-coded in `up`, is
  `-gpu off -feature -Vulkan -no-window -no-audio -no-boot-anim -no-snapshot`.
- The emulator must be started detached. A foreground shell that dies with the
  tool call takes the emulator with it; `up` uses `nohup` and records the pid.
- There is no `local.properties` requirement beyond `sdk.dir`: `up` resolves the
  SDK from `ANDROID_HOME`/`ANDROID_SDK_ROOT`/`local.properties`, in that order.
- Java 21 must be on `JAVA_HOME` for the Gradle build
  (`$HOME/.local/share/jdks/temurin-21` here); `up` sets it when unset.

Teardown: `$V down`. It refuses to kill a serial whose AVD is not
`banread-verify`, so it can never shoot down someone else's emulator.

## Doctor

Read-only, and the first thing to run whenever a drive misbehaves:

```bash
$V doctor
```

It reports, one line each: adb present, serial state, the AVD name (must be
`banread-verify`), boot completed, installed version against
`app/build.gradle.kts` `versionName`, WebView provider present (the reflow
reader is a WebView and cannot render without it), and the focused window. Any
mismatch exits non-zero with the fix in the line.

## Drive

Compose reports every clickable node as `clickable=false`, so no driver can use
`ACTION_CLICK`. `bin/ui.py` dumps the accessibility tree with
`uiautomator dump`, matches a node by text or content-desc — **exact match
first, then the shortest partial** — and taps the centre of its bounds.

```bash
$V ui dump                     # every visible label with class + bounds
$V ui show 伴读                # just the matches
$V tap "继续阅读 →"             # tap the best match (text or desc)
$V tap "Show roots" --desc     # match content-desc only
$V tap-stable Downloads        # wait for the bounds to settle, then tap
$V tap-last Downloads          # tap the lowest exact match (drawer rows vs breadcrumbs)
$V wait "书页详情与目录" --timeout 30
$V assert "正文 3 章" "第一章 春汛"   # all must be present, else exit 1
$V gone "No LLM provider configured"
$V back-to 书架                # press back until a screen appears (never count presses)
$V key back                    # back | home | enter | volumeup | volumedown
$V type "some text"            # adb input text (spaces escaped)
$V page next                   # reader page turn: taps at 85 % width, mid-height
$V page prev
$V tap-at 937 1046             # raw tap for nodes with no text; re-dump the checkable node's bounds first
```

Why exact-first matters: the shelf's empty-state paragraph
`支持本地导入 EPUB…` contains `导入`, and a partial match taps the paragraph
instead of the button — the picker never opens and the run looks broken.

Three habits the settings stack forces on every driver:

- `书架` and `设置` are bottom-nav labels that also appear in top bars, so
  `back-to 书架` "matches" instantly and does nothing. Switch tabs with
  `ui tap-last 设置` / `ui tap-last 书架`, and use `$V key back` for subpages.
- When a text field is focused, `ui.py` still reports the footer button's
  pre-IME bounds; tapping them types into the field instead (a stray `j` in the
  model name). `$V key back`, dump again, then `tap-at` the footer.
- A tap that lands while a sheet or list is still animating is swallowed. Re-tap
  after `$V ui wait` on a row, or tap twice.

Full user paths for the nine mapped features are in `features/`. The canonical
happy path — import a fixture book, read it, prove the side effects:

```bash
$V reset                                   # pm clear: empty shelf, no books, default prefs
$V import-local                            # builds /tmp/verify-sample.epub, pushes it, drives the picker
$V wait 验证之书
$V ui tap "验证之书 封面" --desc
$V wait "书页详情与目录"
$V ui tap "继续阅读 →"
sleep 3                                      # the a11y tree only gets the chapter overlay
$V rdb "select json_extract(cursorJson,'$.ordinal') from reading_progress"
$V page next; sleep 3; $V page next; sleep 3
$V ui tap "✦ 伴读"
$V ui tap "✦ 开始生成"
$V wait "No LLM provider configured"
```

`import-local` is plain taps, not a test hook: `导入`, then either the file is
already listed (DocumentsUI remembers its last folder and often opens straight in
`Downloads`) or `Show roots` → `Downloads` → the file. It retries the whole
picker dance up to three times and confirms the picker actually closed, because
DocumentsUI silently drops a tap that lands while its grid is laying out — the
single most common reason a hand-written version of this looks broken. The
fixture name is deliberately ASCII so DocumentsUI and `adb push` behave.

## Evidence

Every run writes to `artifacts/verify-banread/<run>/` (`VERIFY_RUN=<id>`
overrides, `.current` names the active run, `$V run-dir` prints it). Screenshots
come from `$V shot <label>`; logs, install output and `emulator.log` land in the
same dir. Cleanup never touches this directory.

A proof is complete when it captures the action **and** the resulting state, plus
the side effect, not just the last screen:

```bash
$V shot 01-shelf-imported            # visible: card, 个人藏书（1）, profile badge
$V db "select title, author, readProfileId from works"
$V files compiled                    # OEBPS/ch_01..ch_03.xhtml, content.opf, nav.xhtml
$V rdb "select workId, surfaceMode, updatedAtMs from reading_progress"
$V prefs                             # theme=SLATE_NIGHT, volume_key_turn=...
```

- `$V db` / `$V rdb` query `banread_library_v1.db` (`works`, `chapters`,
  `chapter_blocks`, `footnotes`) and `banread_reader_v1.db` (`reading_progress`:
  `workId`, `surfaceMode`, `cursorJson`, `updatedAtMs`) through
  `run-as app.banread.app sqlite3` — the app is debuggable.
- `$V files [path]` lists the private tree. Inside `files/banread/`:
  `{books,compiled,fonts,share_exports,sync,tmp,works}`; the AI runtime and the
  key vault are siblings of it, so `$V files ../banread_ai_runtime`
  (`providers_meta.json`) and `$V files ../banread_byok_vault`.
- `$V prefs` prints `shared_prefs/banread_app_prefs.xml`
  (`theme`, `volume_key_turn`, `device_id`).
- The reader is a WebView whose **body text never reaches the a11y tree**: a
  dump shows the chapter overlay (`第二章 守闸人`, `✦ 伴读`) only. Prove content
  with `$V rdb` plus a screenshot; `wait` on a sentence or on
  `BanRead Reader Host` hangs forever.
- Import dedupes by source sha256, so a shelf count only grows with different
  bytes; `reset` between runs that count books.

## Cleanup

```bash
$V down          # adb emu kill on our serial; falls back to the recorded pid
$V reset         # optional: next run starts from an empty bookshelf
```

`down` verifies `ro.boot.qemu.avd_name == banread-verify` before killing, waits
up to 60 s for the serial to disappear, and never kills by process name. After
teardown, the evidence dir must still exist:

```bash
ls "$($V run-dir)"
```

## Helpers

Shipped in `.agents/skills/verify-banread/bin/`, all executable:

- `banread-verify` — the driver described above. `--help` prints the command
  list. Commands: `doctor`, `up [--build]`, `down`, `open`, `reset`, `shot`,
  `import-local [file]`, `ui`/`tap`/`tap-stable`/`tap-last`/`wait`/`assert`/
  `gone`/`show`, `key`, `back-to`, `type`, `page`, `tap-at`, `db`, `rdb`,
  `prefs`, `files`, `logcat`, `run-dir`.
- `ui.py` — the accessibility-tree driver (`dump`, `show`, `tap`, `tap-stable`,
  `tap-last`, `wait`, `assert`, `gone`). Respects `ADB` and `SERIAL`; keeps its
  dump in `/data/local/tmp` so it never shows up in the user's `Recent` files.
- `make-fixture-epub.py` — writes a deterministic 3-chapter EPUB
  (《验证之书》, chapters 第一章 春汛 / 第二章 守闸人 / 第三章 灯盏) that this
  repo's parser ingests; used by `import-local` when `/tmp/verify-sample.epub`
  is absent. Usage: `python3 make-fixture-epub.py /tmp/verify-sample.epub`.

Notes for whoever extends this: the fixture EPUB is verification scaffolding —
it never ships, and it must keep `META-INF/container.xml` + an EPUB3 OPF with a
non-empty spine, or `LocalBookInspector.parseEpub` rejects it before the UI ever
sees the book. A PDF journey needs its own fixture; `PdfReader` is the same entry
point (`content://` PDF) and the same picker dance.
