# Desktop gateway pairing

`桌面连接` pairs the phone with a BanRead desktop gateway by QR (`bc-pair://`)
or by pasting the link. Once paired it becomes a small home: pull books and
shards, browse the desktop catalog, run a connection check, unpair.

## Sub-features

- Unpaired page: `扫描桌面二维码`, `粘贴 bc-pair:// 配对链接` field + `连接`,
  and the honest empty state (nothing else renders until a gateway answers).
- Input validation on the way in: empty submit → `请先粘贴`; a link without a
  token → `配对失败：配对二维码缺少有效 token 参数` (plain sentence).
- Deep link intake: `adb shell am start -a android.intent.action.VIEW -d
  'bc-pair://v1?base=http://…&token=…' app.banread.app` pairs directly and opens
  the paired home (it does not bounce through settings).
- Paired home: `已配对桌面` + base URL, `待检测` pill, tiles `待拉取 N`,
  `桌面书库 N`, `预置伴读`, rows `↓ 拉取新书 | 查看队列 ›`,
  `▤ 桌面书目 | 浏览 ›`, `◎ 连接诊断与配对 | 检测 ›`, and `解除桌面配对`.
- `拉取新书`: queue page, `待接收队列为空` + `刷新队列` when nothing is pending.
- `桌面书目`: snapshot list (`全部`, per-row `拉取`); offline it opens and then
  reports `拉取桌面书目失败`.
- `连接诊断与配对`: `当前桌面网关` card (url, `● 待检`), `检查连接` →
  `离线：无法连接桌面网关：Failed to connect to /…:…`,
  `解除配对`, plus the top `扫码配对 | 链接 / 诊断` bar and a
  `bc-pair://v1?base=http://…` field with `验证并连接`.
- Persistence: `files/banread/sync/sync_config.json` gains `desktopBaseUrl` and
  `desktopPairedAtMs`; unpairing clears both and the settings row returns to
  `未连接`.

## How to get to it (user POV)

Bottom nav `设置` → row `⌘ 桌面连接 | 未连接 | ›`. After pairing, the row reads
`已配对` / `已连接`, and `oraca://` deep links land on the paired page.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
$V ui tap 桌面连接
$V assert "扫描桌面二维码" "粘贴 bc-pair:// 配对链接"
$V shot C1-desktop-unpaired
$V tap-at 935 573                    # 连接, empty field
$V wait 请先粘贴
$V tap-at 312 571                    # the paste field
$V type "bc-pair://v1?base=http://127.0.0.1:9"
$V key back; sleep 1
$V tap-at 935 573
$V wait "缺少有效 token"
$V shot C3-parser-error
```

Pairing without a gateway (the storage and health paths do not need one):

```bash
adb shell am start -a android.intent.action.VIEW \
  -d 'bc-pair://v1?base=http://127.0.0.1:9&token=t' app.banread.app
sleep 2
$V assert "已配对桌面" "待检测" "待拉取 0" "桌面书库 0"
$V shot C4-paired-loopback
$V ui tap "连接诊断与配对"
$V ui tap 检查连接
$V wait "无法连接桌面网关"            # closed port: honest offline line
$V shot C6-health-offline
$V files sync                         # desktopBaseUrl + desktopPairedAtMs
```

## Gotchas

- The paired home is a different screen, not the settings page: `back` from it
  returns to settings, and deep links launch it directly even when the app is
  already running.
- `连接` and `检查连接` sit under the IME while a field is focused; dismiss the
  keyboard first. The field is `[69,498][838,645]` and `连接` is
  `[859,510][1011,636]` at 1080×2400 — re-dump if the layout changes.
- Parse and health errors render as persistent inline text, not snackbars, so a
  dump a few seconds later still shows them.
- Error text is a plain sentence produced by the shared `userFacingErrorText`
  helper — no exception class name and no `message=` wrapper; match on the
  sentence itself.
- `bc-pair://` parsing is strict (`base` + `token`); a token-less link is the
  cheapest negative case to assert.
- A real desktop peer is `verified-unreachable`: `prerequisite` a running
  BanRead desktop gateway reachable from the emulator (the loopback form is the
  closest honest stand-in). Pull-queue, catalog and shard operations therefore
  stop at their empty/offline states.
