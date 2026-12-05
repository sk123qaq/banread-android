# Desktop gateway pairing

`桌面连接` pairs the phone with a BanRead desktop gateway by QR (`bc-pair://`)
or by pasting the link. Once paired it becomes a small home: pull books and
shards, browse the desktop catalog, run a connection check, unpair.

## Sub-features

- Unpaired page: `扫描桌面二维码`, `粘贴 bc-pair:// 配对链接` field + `连接`.
- Input validation: empty submit → snackbar `请先粘贴 bc-pair://v1?... 配对链接`;
  link without a token → `配对失败：配对二维码缺少有效 token 参数`.
- Deep link intake (`app.banread.app.debug`):
  `adb -s emulator-5554 shell "am start -a android.intent.action.VIEW -d 'bc-pair://v1?base=http://127.0.0.1:9&token=t' app.banread.app.debug"`
  delivers the pairing payload to `SettingsScreen` / `SettingsViewModel` and
  persists the paired gateway.
- Paired home: `已配对桌面` + base URL, `待检测` pill, tiles `待拉取 N`,
  `桌面书库 N`, `预置伴读`, rows `拉取新书 | 查看队列`, `桌面书目 | 浏览`,
  `连接诊断与配对 | 检测`, and `解除桌面配对`.
- `连接诊断与配对`: `当前桌面网关` card (`http://…`, `● 待检`), `检查连接` →
  `离线：无法连接桌面网关：Failed to connect to /…:…`, `解除配对`, plus top
  `扫码配对 | 链接 / 诊断` tabs and `验证并连接`.
- Persistence: `files/banread/sync/sync_config.json` gains `desktopBaseUrl` and
  `desktopPairedAtMs` (the bearer token is stored in `banread_byok_vault`,
  never in `sync_config.json`); unpairing clears both and returns the settings
  row to `未连接`.

## How to get to it (user POV)

Bottom nav `设置` → row `桌面连接`. After pairing, the row reads `已配对` or
`已连接`.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
$V ui tap 桌面连接
$V wait "扫描桌面二维码"
$V ui tap "连接"
$V wait "请先粘贴"
$V shot 10-desktop-empty-err

# Quote the URI inside adb shell so '&' is not interpreted by /system/bin/sh
adb -s emulator-5554 shell "am start -a android.intent.action.VIEW -d 'bc-pair://v1?base=http://127.0.0.1:9&token=t' app.banread.app.debug"
sleep 2
$V ui tap "桌面连接"                   # if not already on the paired page
$V wait "已配对桌面"
$V assert "已配对桌面" "待检测" "待拉取" "桌面书库"
$V shot 10b-desktop-paired
$V ui tap "连接诊断与配对"
$V wait "检查连接"
$V ui tap 检查连接
$V wait "无法连接桌面网关"
$V shot 10c-desktop-health
$V files sync
$V key back
$V wait "解除桌面配对"
$V ui tap "解除桌面配对"
$V wait "扫描桌面二维码"
```

## Gotchas

- Always double-quote the `am start ... -d '...'` command inside `adb shell "..."`
  because `bc-pair://v1?base=...&token=...` contains `&` — without inner quotes,
  Android's `/system/bin/sh` backgrounds the `am start` without `token` and
  errors on `app.banread.app.debug`.
- The debug package name is `app.banread.app.debug` (per `applicationIdSuffix = ".debug"`).
- Error text is a plain sentence produced by `userFacingErrorText` — no exception
  class name and no `message=` wrapper.
- A real desktop peer is `verified-unreachable`: `prerequisite` a running BanRead
  desktop gateway reachable from the emulator (the loopback form proves pairing,
  persistence, and offline error reporting).
