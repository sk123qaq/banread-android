# Transfer hub (send / share / offline bundles)

`传书与分享` is the hub behind the four settings tiles: `扫码`, `二维码`,
`链接`, `离线包`. It answers "how do I get this book to another device" with a
LAN QR, a share link, or a `.bcnote` offline bundle, plus the scan side.

## Sub-features

- Four tabs, in order `扫码 | 二维码 | 链接 | 离线`. Each settings tile opens
  the hub on its tab; leaving returns to settings.
- Selected-book summary card at top (`《<title>》`, `N 仅资料 · M 整书 · <size>`,
  action `选书`) — opens `选择分享书籍`.
- `二维码` / `链接`: mode bar `局域网直连 | WebDAV 同步`, launch
  `开启局域网二维码` / `开启局域网分享链接`.
- `离线`: `打包清单` with toggles `导图 / 批注 / 问答 / 阅读进度`, and
  `导出并分享（N 本 · <size>）` → system share chooser → `.bcnote` file(s)
  under `files/banread/share_exports/` (e.g. `验证之书_e48547f3.bcnote`).
- Book picker (`选择分享书籍`): `全选所有` (flips to `取消全选`),
  `全部仅资料`, `全部整书+资料`, per-row `仅资料 | 整书+资料`, footer
  `已选 N 本 · …`, `N 本仅资料 · M 本整书`; `确定` is disabled at 0 and the
  empty shelf says `书架暂无可分享书籍`.
- `扫码`: shows the gate `需要相机权限以扫描伴读二维码` + `授权相机`; the
  system camera dialog appears only after tapping `授权相机`, never on tab
  entry. Bottom actions `手电筒 / 相册 / 离线包 / 粘贴链接`.

## How to get to it (user POV)

Settings tab, then one of the four tiles at the top (`扫码` `二维码` `链接`
`离线包`), or `分享此书` from a book card / detail page. Page title `传书与分享`.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
$V ui tap 离线包
$V wait "打包清单"
$V assert "传书与分享" "导图" "批注" "问答" "阅读进度" "选书"
$V shot 11-transfer-offline

# Book picker + offline export
$V ui tap "选书"
$V wait "选择分享书籍"
$V ui tap 验证之书            # toggles selection (note: one book may already be pre-selected)
$V ui tap 确定
$V wait "导出并分享"
$V ui tap "导出并分享"
sleep 4                       # system chooser
$V key back
$V files share_exports        # <title>_<hash>.bcnote
```

## Gotchas

- The book selector action label is `"选书"` (not `"选书 ›"`), and the export
  button label includes the count and byte size (`导出并分享（1 本 · 74 B）`);
  match `"导出并分享"` by substring.
- When books exist on the shelf, opening the Transfer Hub pre-selects the first
  book (`已选 1 本`); tapping a second book in `选择分享书籍` makes it `已选 2 本`.
- `导出并分享` opens Android's share chooser; `$V key back` dismisses it, and
  the `.bcnote` file(s) persist in `files/banread/share_exports/`.
- LAN QR, link export and scan-to-receive all need a peer (`verified-unreachable`):
  `prerequisite` a second device or desktop gateway on the same LAN.
