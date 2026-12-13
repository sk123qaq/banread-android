---
name: verify-banread
description: Drive the real BanRead Android app (app.banread.app) on a headless emulator to prove a user-facing feature works — launch, import a book, read, change settings, manage BYOK models, configure cloud sync, pair a desktop gateway, bundle books offline, capture screenshots and on-device database/prefs evidence. Use when asked to verify, screenshot, reproduce, or manually drive BanRead's bookshelf, reader, detail page, settings stack, or companion sheet.
---

# Verify BanRead on an emulator

BanRead is a Compose Android app: bookshelf (`书架`) → book detail (`书页详情与目录`) →
WebView reflow reader / native `PdfRenderer` PDF reader, plus a `设置` tab that
stacks subpages (theme/reader prefs, BYOK models, cloud sync, desktop gateway,
the transfer hub) and the `伴读` companion sheet. Its main intake is a system
file picker, so verification needs a real file on the device and real taps.

Everything below runs from the repo root. `$V` is the helper:

```bash
V=.agents/skills/verify-banread/bin/banread-verify
```

Feature journeys live in `features/` — read the one you are proving
(`features/README.md` is the index) before driving.

## Multi-device & physical phone safety

**CRITICAL**: A physical phone may be connected over USB alongside the emulator.
`banread-verify` and `ui.py` enforce `SERIAL=emulator-*` (default
`emulator-5554`), unset `ANDROID_SERIAL`, always pass `-s "$SERIAL"` (including
to `adb wait-for-device`), and verify `ro.boot.qemu.avd_name == banread-verify`
before installing, clearing data, tapping, or killing. Never override `SERIAL`
with a physical device serial and never run bare `adb` without `-s emulator-*`.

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
rebuild), installs it (`app.banread.app.debug`), and launches the app. It prints
the run's evidence dir.

```bash
$V up            # boot + install + launch; prints artifacts/verify-banread/<run>/
$V up --build    # same, after a clean build
```

Ready means the bookshelf is on screen — `up` waits for `书架` in the
accessibility tree, not merely for the process to exist. The emulator needs ~10–40 s
to boot on this host; `up` allows up to 300 s and tails `emulator.log` if it
overruns.

Launch gotchas:

- `-gpu swiftshader_indirect` **segfaults** here, as does `-verbose -show-kernel`.
  The working combination, hard-coded in `up`, is
  `-gpu off -feature -Vulkan -no-window -no-audio -no-boot-anim -no-snapshot`.
- **Process-group reaper warning**: In tool runners that kill a command's
  process group on command exit (ignoring `nohup`), start the emulator binary as
  a managed daemon first (`$SDK/emulator/emulator -avd banread-verify -no-window -no-audio -no-boot-anim -no-snapshot -gpu off -feature -Vulkan -no-metrics -port 5554`), wait for `sys.boot_completed=1`, and then run `$V up` (which detects the running `emulator-5554` and installs/launches).
- There is no `local.properties` requirement beyond `sdk.dir`: `up` resolves the
  SDK from `ANDROID_HOME`/`ANDROID_SDK_ROOT`/`local.properties`, in that order.
- Java 21 must be on `JAVA_HOME` for the Gradle build
  (`$HOME/.local/share/jdks/temurin-21` here); `up` sets it when unset.

Teardown: `$V down`. It refuses to kill a serial whose AVD is not
`banread-verify`, so it can never shoot down a physical phone or another emulator.
After teardown, confirm `adb devices -l` and `adb forward --list` are clean.

## Doctor

Read-only, and the first thing to run whenever a drive misbehaves:

```bash
$V doctor
```

It reports, one line each: adb present, serial state, the AVD name (must be
`banread-verify`), boot completed, installed version (`app.banread.app.debug`)
against `app/build.gradle.kts` `versionName`, WebView provider present, and the
focused window. Any mismatch exits non-zero with the fix in the line.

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
$V gone "尚未配置 AI 模型"
$V back-to 书架                # press back until a screen appears (never count presses)
$V key back                    # back | home | enter | volumeup | volumedown
$V type "some text"            # adb input text (ASCII only; spaces escaped)
$V page next                   # reader page turn: taps at 85 % width, mid-height
$V page prev
$V tap-at 937 1046             # raw tap for nodes with no text; re-dump the checkable node's bounds first
```

Why exact-first matters: the shelf's empty-state paragraph
`支持本地导入 EPUB…` contains `导入`, and a partial match taps the paragraph
instead of the button.

Driving habits:

- `书架` and `设置` are bottom-nav labels on every main screen, so
  `back-to 书架` matches immediately on Settings. Switch tabs with
  `ui tap-last 设置` / `ui tap-last 书架`, and use `$V key back` for subpages.
- When a text field is focused, dismiss the IME with `$V key back` before
  tapping a footer button (`保存`, `保存并立即同步`).
- `$V type` uses `adb shell input text`, which only accepts **ASCII** (non-ASCII
  CJK text throws `NullPointerException` in `InputShellCommand`), and `#` must be
  escaped (`\#`) inside `adb shell`.
- A tap that lands while a sheet or list is animating may be swallowed; use
  `tap-stable` or wait on the row first.

Full user paths for all eleven mapped features are in `features/`. The canonical
happy path — import a fixture book, read it, prove the side effects:

```bash
$V reset                                   # pm clear: empty shelf, no books, default prefs
$V open
$V import-local                            # builds /tmp/verify-sample.epub, pushes it, drives the picker
$V wait 验证之书
$V ui tap "验证之书 封面" --desc
$V wait "书页详情与目录"
$V ui tap "开始阅读 →"
sleep 3
$V rdb "select json_extract(cursorJson,'$.ordinal') from reading_progress"
$V page next; sleep 3
$V ui tap "伴读"
$V ui wait "开始生成"
$V ui tap "开始生成"
$V wait "尚未配置 AI 模型"
```

## Evidence

Every run writes to `artifacts/verify-banread/<run>/` (`VERIFY_RUN=<id>`
overrides, `.current` names the active run, `$V run-dir` prints it). Screenshots
come from `$V shot <label>`; logs, install output and `emulator.log` land in the
same dir. Cleanup never touches this directory.

A proof is complete when it captures the action **and** the resulting state, plus
the side effect, not just the last screen:

```bash
$V shot 01-shelf-imported            # visible: card, 个人藏书（1/1）, profile badge
$V db "select title, author, readProfileId, format from works"
$V files compiled                    # OEBPS/ch_01..ch_03.xhtml, content.opf, nav.xhtml
$V rdb "select workId, surfaceMode, updatedAtMs from reading_progress"
$V prefs                             # theme=SLATE_NIGHT, volume_key_turn=...
```

- `$V db` / `$V rdb` query `banread_library_v1.db` (`works`, `chapters`,
  `chapter_blocks`, `footnotes`) and `banread_reader_v1.db` (`reading_progress`,
  `annotations`, `fonts`) through `run-as app.banread.app.debug sqlite3`.
- `$V files [path]` lists `files/banread/<path>` (`books`, `compiled`, `fonts`,
  `share_exports`, `sync`, `tmp`, `works`). AI runtime & vault sit one level up:
  `$V files ../banread_ai_runtime` (`providers_meta.json`) and
  `$V files ../banread_byok_vault`.
- `$V prefs` prints `shared_prefs/banread_app_prefs.xml`.
- Import dedupes by `bookSourceSha256`, so a shelf count only grows with
  different bytes; `reset` between runs that count books.

## Cleanup

```bash
$V down          # adb emu kill on our serial; falls back to the recorded pid
$V reset         # optional: next run starts from an empty bookshelf
```

`down` verifies `ro.boot.qemu.avd_name == banread-verify` before killing, waits
up to 60 s for the serial to disappear, and never kills by process name. After
teardown, the evidence dir must still exist (`ls "$($V run-dir)"`), and
`adb forward --list` must be empty.

## Helpers

Shipped in `.agents/skills/verify-banread/bin/`, all executable:

- `banread-verify` — the driver described above (`--help` prints the command
  list). Commands: `doctor`, `up [--build]`, `down`, `open`, `reset`, `shot`,
  `import-local [file]`, `ui`/`tap`/`tap-stable`/`tap-last`/`wait`/`assert`/
  `gone`/`show`, `key`, `back-to`, `type`, `page`, `tap-at`, `db`, `rdb`,
  `prefs`, `files`, `logcat`, `run-dir`.
- `ui.py` — the accessibility-tree driver (`dump`, `show`, `tap`, `tap-stable`,
  `tap-last`, `wait`, `assert`, `gone`). Respects `ADB` and `SERIAL` (must match
  `emulator-<port>`); keeps its dump in `/data/local/tmp` so it never shows up
  in DocumentsUI `Recent`.
- `make-fixture-epub.py` — writes a deterministic 3-chapter EPUB (`《验证之书》`,
  chapters 第一章 春汛 / 第二章 守闸人 / 第三章 灯盏) used by `import-local` when
  `/tmp/verify-sample.epub` is absent.
- `make-fixture-pdf.py` — writes a deterministic 2-page PDF (`/tmp/verify-sample.pdf`)
  for driving `BookDetail` → `PdfReader` and PDF cover extraction.
