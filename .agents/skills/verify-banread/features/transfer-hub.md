# Transfer hub (send / receive / offline bundles)

`传书与分享` is the converged two-tab hub behind the two Settings quick-share
tiles (`扫码接收` and `发送书籍 / 笔记`), plus `分享此书` from a book card or
detail page.

## Sub-features

- Two tabs, in order `发送 | 接收`. `扫码接收` opens `接收`; `发送书籍 / 笔记`
  and `分享此书` open `发送`.
- `发送` tab:
  - Selected-book summary card + `选书` (opens `选择分享书籍`) and content scope
    chips (`含正文`, `笔记与批注`, `伴读图谱与档案`, `阅读进度`).
  - `局域网直传（扫码 / 链接）`: unified action `开启局域网直传（二维码与链接）`
    that renders both the QR code + 6-digit pairing code and copyable/shareable
    URL (`复制链接`, `发给好友`, `停止直传服务`).
  - `离线资料包（.bcnote / .bcshare）`: `导出并分享（N 本 · <size>）` → system
    share chooser → `.bcnote` / `.bcshare` file(s) under
    `files/banread/share_exports/` (e.g. `验证之书_e48547f3.bcnote`).
  - Conditional `24h 加密链接（自定义 R2 中转）` (`生成 24h 加密分享链接`) when
    an R2 relay URL is configured (`高级：配置中转` / `R2 中转`).
- Book picker (`选择分享书籍`): `全选所有` (flips to `取消全选`),
  `全部仅资料`, `全部整书+资料`, per-row `仅资料 | 整书+资料`, footer
  `已选 N 本 · …`, `N 本仅资料 · M 本整书`; `确定` is disabled at 0 and the
  empty shelf says `书架暂无可分享书籍`.
- `接收` tab: shows the camera permission gate (`授权相机`) and manual receive
  actions (`从相册识别`, `选离线包`, `粘贴分享链接`).

## How to get to it (user POV)

Settings tab → `扫码接收` or `发送书籍 / 笔记`, or `分享此书` from a book card /
detail page. Page title `传书与分享`.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
$V ui tap "发送书籍 / 笔记"
$V wait "传书与分享"
$V assert "发送" "接收" "开启局域网直传（二维码与链接）" "离线资料包" "选书"
$V shot 11-transfer-send

# Book picker + offline export
$V ui tap "选书"
$V wait "选择分享书籍"
$V ui tap 验证之书
$V ui tap 确定
$V wait "导出并分享"
$V ui tap "导出并分享"
sleep 4                       # system chooser
$V key back
$V files share_exports        # <title>_<hash>.bcnote
```

## Gotchas

- The converged Settings quick-share bar has **2** tiles (`扫码接收` and
  `发送书籍 / 笔记`) — never look for legacy 4-tile labels (`二维码`, `链接`,
  `离线包`).
- The book selector action label is `"选书"`, and the export button label
  includes the count and byte size (`导出并分享（1 本 · ...）`); match
  `"导出并分享"` by substring.
- `导出并分享` opens Android's share chooser; `$V key back` dismisses it, and
  the `.bcnote` / `.bcshare` file(s) persist in `files/banread/share_exports/`.
- LAN QR/link transfer and R2 relay upload need a peer (`verified-unreachable`
  without a second device or R2 relay server).
