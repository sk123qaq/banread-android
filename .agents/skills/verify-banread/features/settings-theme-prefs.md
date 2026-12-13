# Settings: theme, reading prefs, fonts, storage & BYOK hub

`设置` is the second tab: one scrolling page with the 2-tile quick-share bar
(`扫码接收`, `发送书籍 / 笔记`), device identity card (`修改本机设备名称`),
reading preferences card (theme pills, `阅读时屏幕常亮`, `正文对齐`,
`音量键翻页`, `字体管理`, `存储与缓存管理`), sync nav card (`桌面连接`,
`云端同步`), and the inline `AI 模型（BYOK）` section.

## Sub-features

- Quick-share bar (2 equal-width tiles): `扫码接收` and `发送书籍 / 笔记`,
  opening `传书与分享` on `接收` or `发送` — see `transfer-hub.md`.
- Theme pills (5, in order): `素白`, `暖纸` (default), `夜墨`, `纯黑`,
  `墨水屏`. Tapping one repaints the app immediately and stores `theme` by enum
  name (`PAPER_LIGHT`, `SEPIA_WARM`, `SLATE_NIGHT`, `AMOLED_BLACK`,
  `EINK_HIGH_CONTRAST`). `墨水屏` additionally disables animations/shadows and
  locks the reader pagination mode to non-animated.
- `阅读时屏幕常亮`: toggles `keep_screen_on` (`FLAG_KEEP_SCREEN_ON` in reader).
- `正文对齐`: toggles default `两端对齐` (`JUSTIFY`) vs `左对齐` (`LEFT`).
- `音量键翻页`: switch, default on; stores `volume_key_turn`. While either the
  reflow or PDF reader is on screen, `volumedown` turns forward and `volumeup`
  turns back.
- `字体管理` (`FontsManagementPage`): select built-in options (`系统默认`,
  `系统宋体`, `系统黑体`), `+ 导入字体` (`导入` top bar action) copying into
  `files/banread/fonts/<uuid>.<ext>` and `banread_reader_v1.db` (`fonts` table),
  or delete custom fonts.
- `存储与缓存管理` (`StorageManagementPage`): displays total bytes,
  `原始书籍文件` (`只读受保护`), `排版编译缓存（compiled）` (`安全清理`),
  `L3 AI 伴读缓存` (`清理未固定缓存`), `临时下载与导出包残留` (`一键清理`), and
  `诊断日志` (`导出诊断日志` / `清空日志`).
- Sync nav rows: `桌面连接` (`未连接` / `已配对` / `已连接`) and `云端同步`
  (`未配置` / `WebDAV` / `S3 / R2`).
- Inline `AI 模型（BYOK）` section: `添加模型` / `+ 添加模型`, provider cards,
  and `ByokEditorPage` — see `byok-model-management.md`.

## How to get to it (user POV)

Bottom nav, right item `设置`. The top bar also reads `设置`; there is no back
arrow on the root settings tab. Every subpage (`字体管理`, `存储与缓存管理`,
`桌面连接`, `云端同步`, `传书与分享`) has a `返回` arrow.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置            # nav item; the top bar carries the same text
$V wait "扫码接收"
$V assert "发送书籍 / 笔记" "素白" "暖纸" "夜墨" "纯黑" "墨水屏" "阅读时屏幕常亮" "正文对齐" "音量键翻页" "字体管理" "存储与缓存管理" "桌面连接" "云端同步" "AI 模型（BYOK）"
$V shot 07-settings-default
$V ui tap 夜墨
sleep 1
$V prefs | grep theme            # <string name="theme">SLATE_NIGHT</string>
$V shot 07b-settings-night

# Storage & diagnostic logs subpage
$V ui tap "存储与缓存管理"
$V wait "诊断日志"
$V assert "导出诊断日志" "清空日志"
$V shot 07c-storage-diagnostics
$V key back
```

## Gotchas

- `Switch` controls (`阅读时屏幕常亮`, `音量键翻页`) have no text of their own;
  dump `uiautomator` bounds (`checkable="true"`) if toggling by coordinate.
- `back-to 书架` matches immediately on Settings because `书架` is in the
  bottom nav on every main screen. Use `ui tap-last 书架` to switch tabs and
  `$V key back` for subpages.
- Prefs are written with `apply()`; wait `sleep 1` before `$V prefs`.
- Debug package ID is `app.banread.app.debug` (prefer `$V prefs`, `$V db`,
  `$V rdb`, `$V files`).
