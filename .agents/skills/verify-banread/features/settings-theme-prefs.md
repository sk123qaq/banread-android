# Settings: theme, fonts, page-turn prefs (+ the hub rows)

`设置` is the second tab: one scrolling page with a quick-share bar, a reading
card (theme pills, `字体`, `音量键翻页`), and a card of three nav rows (`AI 模型`,
`桌面连接`, `云端同步`) that open their own pages. Everything that can be proven
offline is proven by `shared_prefs/banread_app_prefs.xml` plus the reader.

## Sub-features

- Quick-share tiles `扫码` / `二维码` / `链接` / `离线包`, each opening the
  transfer hub (`传书与分享`) on its tab — see `transfer-hub.md`.
- Theme pills, five, in this order: `素白`, `暖纸` (default), `夜墨`, `纯黑`,
  `墨水屏`. Tapping one repaints the app immediately and stores `theme` by enum
  name: `PAPER_LIGHT`, `SEPIA_WARM`, `SLATE_NIGHT`, `AMOLED_BLACK`,
  `EINK_HIGH_CONTRAST`. `墨水屏` additionally disables animations/shadows and
  locks the reader pagination mode to non-animated.
- `字体` row: value is `默认` with no imported fonts, else the font's display
  name (or `<name> 等 N 款` when multiple are imported). Tapping opens the
  system document picker; the import copies to `files/banread/fonts/<uuid>.<ext>`
  and records a `FontEntity` row in `banread_reader_v1.db` (`fonts` table). It
  does not automatically switch the reading font — select it in the reader's
  `更多` sheet.
- `音量键翻页` switch, default on; stores `volume_key_turn`. While either the
  reflow or PDF reader is on screen, `volumedown` turns forward and `volumeup`
  back.
- Three nav rows: `AI 模型` (`未配置` or default provider name),
  `桌面连接` (`未连接` / `已配对` / `已连接`), `云端同步` (`未配置` / `WebDAV` /
  `S3 / R2`). Each has its own feature file.

## How to get to it (user POV)

Bottom nav, right item `设置`. The top bar also reads `设置`; there is no back
arrow on the root settings tab. Every subpage has a `返回` arrow.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置            # nav item; the top bar carries the same text
$V wait "音量键翻页"
$V assert "素白" "暖纸" "夜墨" "纯黑" "墨水屏" "字体" "AI 模型" "桌面连接" "云端同步"
$V shot 07-settings-default
$V ui tap 夜墨
sleep 1
$V prefs | grep theme            # <string name="theme">SLATE_NIGHT</string>
$V shot 07b-settings-night
```

The `音量键翻页` switch has no text of its own (checkable Compose `View`).
Dump its bounds from `/sdcard` or `uiautomator` and tap them:

```bash
adb -s emulator-5554 shell uiautomator dump /data/local/tmp/d.xml
adb -s emulator-5554 exec-out cat /data/local/tmp/d.xml
# find node with checkable="true" and tap its center with $V tap-at X Y
sleep 1
$V prefs | grep volume_key_turn
```

Prove the switch does something in the reader (`2 -> 3 -> 2`):

```bash
$V ui tap-last 书架
$V ui tap "验证之书 封面" --desc
$V wait 书页详情与目录
$V ui tap "继续阅读"
sleep 3
$V rdb "select json_extract(cursorJson,'$.ordinal') from reading_progress"   # 2
$V key volumedown; sleep 3
$V rdb "select json_extract(cursorJson,'$.ordinal') from reading_progress"   # 3
$V key volumeup;   sleep 3                                                   # back to 2
```

## Gotchas

- The switch is addressable only by coordinate. Re-dump its bounds instead of
  reusing hard-coded ones; they move whenever the card changes height.
- `back-to 书架` is unusable from the settings tab: `书架` is the bottom-nav
  label on every screen. Use `ui tap-last 书架` to switch tabs and `$V key back`
  for subpages.
- Prefs are written with `apply()`; read them after `sleep 1`.
- The debug package ID is `app.banread.app.debug` (always prefer `$V prefs`,
  `$V db`, `$V rdb`, `$V files` over raw `run-as app.banread.app`).
