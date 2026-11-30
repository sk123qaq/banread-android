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
  `EINK_HIGH_CONTRAST`. `墨水屏` additionally switches the reader to a
  non-paginated layout (code-derived; the paginated/non-paginated split was not
  driven in this pass).
- `字体` row: value is `默认` with no imported fonts, else the font's display
  name (`Adwaita Mono` after importing one). Tapping opens the system document
  picker (`font/*`); the import copies to `files/banread/fonts/<uuid>.<ext>` and
  a snackbar reads `已导入字体：<name>`. It does not select the reading font —
  that is `typography font` in the reader's `Aa 排版`/`更多` sheets.
- `音量键翻页` switch, default on; stores `volume_key_turn`. While the reader is
  on screen, volume-down turns forward and volume-up back.
- Three nav rows: `AI 模型` (value `未配置` or the provider's display name),
  `桌面连接` (`未连接` / `已配对` / `已连接`), `云端同步` (`未配置` / `WebDAV` /
  `S3 / R2`). Each has its own feature file.

## How to get to it (user POV)

Bottom nav, right item `设置`. The top bar also reads `设置`; there is no back
arrow and no action on this page. Every subpage has a `返回` arrow.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置            # nav item; the top bar carries the same text
$V wait "音量键翻页"
$V assert "素白" "暖纸" "夜墨" "纯黑" "墨水屏" "字体" "AI 模型" "桌面连接" "云端同步"
$V shot 05-settings-default
$V ui tap 夜墨
sleep 1
$V prefs | grep theme            # <string name="theme">SLATE_NIGHT</string>
$V shot 06-settings-night
```

The switch has no text of its own (checkable Compose `View`, empty text/desc).
Dump its bounds and tap them; the label row is not clickable:

```bash
adb shell uiautomator dump /sdcard/d.xml && adb pull /sdcard/d.xml /tmp/d.xml
# node with checkable="true" -> [869,983][1006,1109] at 1080x2400
$V tap-at 937 1046
sleep 1
$V prefs | grep volume_key_turn  # <boolean name="volume_key_turn" value="false" />
```

Prove the switch does something, not just that a boolean moved:

```bash
$V ui tap-last 书架
$V ui tap "验证之书 封面" --desc
$V wait 书页详情与目录
$V ui tap "继续阅读 →"
sleep 3
$V rdb "select json_extract(cursorJson,'$.ordinal') from reading_progress"   # 2
$V key volumedown; sleep 3
$V rdb "select json_extract(cursorJson,'$.ordinal') from reading_progress"   # 3
$V key volumeup;   sleep 3                                                   # back to 2
```

Font import end to end (any `.ttf` on the device):

```bash
adb push some.ttf /sdcard/Download/verify-font.ttf
$V ui tap 字体                     # SAF opens in Downloads
$V ui tap "verify-font.ttf"
sleep 3
$V shot K1-font-imported           # row now reads the family name
adb shell "run-as app.banread.app ls -l files/banread/fonts"
```

## Gotchas

- The switch is addressable only by coordinate. Re-dump its bounds instead of
  reusing hard-coded ones; they move whenever the share bar or font row changes
  height.
- `back-to 书架` is unusable from the settings tab: `书架` is the bottom-nav
  label on every screen, so the first back press already "matches". Use
  `ui tap-last 书架` to switch tabs and `$V key back` for subpages.
- Prefs are written with `apply()`; read them after `sleep 1`.
- The theme is not just a Compose surface: the reader regenerates its CSS from
  the same enum, so `J1-volume-turn-ch3.png` (taken in `夜墨`) is dark. Prove
  the reader half with a screenshot, not only with prefs.
- Importing a font does not change the reading font; the row value is evidence
  of the import, not of typography.
- `字体` import is deduplicated nowhere: importing twice keeps two files and the
  row still shows one name.
