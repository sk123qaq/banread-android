# Settings: reader theme + global prefs

`设置中心` holds BYOK model management, reader appearance, and desktop-gateway
/ cloud-shard sync. The verifiable half without credentials is the reader
section: theme pills and the volume-key page-turn switch, both persisted to
`shared_prefs/banread_app_prefs.xml` and applied immediately.

## Sub-features

- Theme pills: `素白`, `暖纸` (default), `夜墨`, `纯黑`, `墨水屏`. Tapping one
  repaints the whole app and stores `theme` (e.g. `夜墨` → `SLATE_NIGHT`).
- `音量键翻页（阅读界面启用）` switch, default on; stores `volume_key_turn`.
- Font import: `+ 导入 .ttf/.otf` in the theme card header.
- BYOK card: `尚未配置 BYOK 大模型` + `+ 添加第一个模型` until a provider is
  added; keys are held by `Tink + Keystore`.
- Desktop gateway card: `未配对`, paste field (`bc-pair://v1?base=...&token=...`),
  `配对桌面网关`, `配置云端分片`, `立即同步进度/批注`, `云端分片：未配置`.
- Bottom nav: `书架` ↔ `设置` tabs; top-right `添加模型`.

## How to get to it (user POV)

Bottom nav, right item `设置`. From anywhere in the app; the top bar reads
`设置中心`.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V back-to 书架            # leave the reader/detail first; back presses get swallowed mid-animation
$V ui tap 设置
$V wait "设置中心"
$V assert "阅读器与全局主题" "音量键翻页（阅读界面启用）" "BYOK 模型与加密密钥库"
$V shot 05-settings-default
$V ui tap 夜墨
sleep 2
$V prefs | grep theme          # <string name="theme">SLATE_NIGHT</string>
$V shot 06-settings-night
```

The volume switch has no text of its own: it is a checkable `android.view.View`
to the right of the label (`[879,1255][1016,1381]` at 1080×2400). Drive it by
coordinate after asserting the label is on screen:

```bash
$V tap-at 947 1318
$V prefs | grep volume_key_turn
```

## Gotchas

- The switch is a Compose `View` with `checkable=true` and empty text/desc;
  `ui.py` cannot address it by name. Assert on the label, then tap the switch
  bounds (re-dump them if the screen size changes).
- The theme is applied live to the Compose surface but the reader WebView keeps
  its own CSS; verifying the theme in the reader means opening the reader too.
- Prefs are written with `apply()`, so read them a moment after the tap
  (`sleep 1`), not instantly.
- Everything BYOK/gateway-related fails closed without credentials and shows an
  honest empty state; do not treat "未配对"/"尚未配置" as a failure.
