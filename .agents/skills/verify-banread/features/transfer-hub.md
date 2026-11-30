# Transfer hub (send / share / offline bundles)

`传书与分享` is the hub behind the four settings tiles: `扫码`, `二维码`,
`链接`, `离线包`. It answers "how do I get this book to another device" with a
LAN QR, a share link, or a `.bcnote` offline bundle, plus the scan side.

## Sub-features

- Four tabs, in order `扫码 | 二维码 | 链接 | 离线`. Each settings tile opens
  the hub on its tab; leaving returns to settings.
- `二维码`: mode pills `局域网直连 | WebDAV 同步`, subtitle
  `同 Wi-Fi 直传…`, book slot `未选择书籍` + `选书 ›`, launch
  `开启局域网二维码`.
- `离线`: `打包清单` with toggles `导图 / 批注 / 问答 / 阅读进度`, `选书 ›`,
  then `导出并分享` → system share chooser → a `.bcnote` under
  `files/banread/share_exports/` (`验证之书_9f4be347.bcnote`).
- Book picker (`选择分享书籍`): `全选所有` (flips to `取消全选`),
  `全部仅资料`, `全部整书+资料`, per-row `仅资料 | 整书+资料`, footer
  `已选 N 本 · …`, `N 本仅资料 · N 本整书`; `确定` is disabled at 0 and the
  empty shelf says `书架暂无可分享书籍`.
- `扫码`: shows the gate `需要相机权限以扫描伴读二维码` + `授权相机`; the
  system camera dialog appears only after tapping `授权相机`, never on tab
  entry. After `DON'T ALLOW` the gate stays and `授权相机` opens the dialog
  again; bottom actions `手电筒 / 相册 / 离线包 / 粘贴链接`.
- `粘贴链接`: overlay `粘贴链接或选择离线包` with `分享链接`, `6 位配对码（局域网可选）`,
  `选离线包`, `解析连接`.
- Retry/outbox lists (`执行中`, `重试队列`) only exist while an operation is
  pending — nothing queues on an offline emulator, so they are unverified.

## How to get to it (user POV)

Settings tab, then one of the four tiles at the top (`扫码` `二维码` `链接`
`离线包`), or a share intent from inside a book. Page title `传书与分享`.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
$V ui tap 二维码
$V assert "传书与分享" "局域网直连" "未选择书籍"
$V shot D1-hub-qr-lan
$V ui tap 离线包
$V assert "打包清单" "导图" "批注" "问答" "阅读进度"
$V shot D2-hub-offline
```

Offline bundle end to end (this is the only branch that produces a file):

```bash
$V ui tap "选书 ›"
$V wait "选择分享书籍"
$V ui tap 验证之书            # tap the row body twice if the first lands while it settles
$V assert "已选 1 本"
$V shot I0-picker-checked
$V ui tap 确定
$V ui tap "导出并分享"
sleep 4                       # system chooser
$V key back
$V files share_exports        # 验证之书_<hash>.bcnote
```

## Gotchas

- The picker's first tap is often swallowed while the sheet animates; re-tap the
  row body (the checkbox itself is not addressable by name).
- `确认/确定` is disabled until a row is selected — `assert "已选 1 本"` before
  tapping it, otherwise the tap does nothing and the run blames the picker.
- Size text is the real byte count of the files in the current format,
  formatted `B/KB/MB/GB` with one decimal (`3 KB`, `1.5 MB`); it is omitted when
  the size is unknown instead of showing a placeholder number. Still assert the
  `.bcnote` file size for the exported artifact.
- `导出并分享` opens DocumentsUI's own share sheet; `key back` dismisses it, and
  the file is only written after the chooser appears.
- Camera: no system dialog on entering the scan tab; permission is requested
  only by the gate's `授权相机` tap. Drive both branches — `DON'T ALLOW` →
  gate stays, and `授权相机` again → system dialog.
- LAN QR, link export and scan-to-receive all need a peer
  (`verified-unreachable`): `prerequisite` a second device or desktop gateway on
  the same LAN, or a share link handed to another app. Routes tried: QR tab with
  a book selected, link tab, `粘贴链接` with an empty field.
