# Cloud sync (WebDAV / object store)

The `云端同步` page picks one backend for encrypted shard sync: a WebDAV folder
(坚果云, Nextcloud, NAS/Alist, custom) or an S3-compatible bucket (Cloudflare R2,
阿里云 OSS, custom S3). Config is written to `files/banread/sync/sync_config.json`
and the page flips between `未启用` and `已启用`.

## Sub-features

- Category bar `WebDAV | 主流网盘 | 对象存储`; the empty state is `未启用` +
  `选择下方平台完成配置`.
- WebDAV presets prefill the address: `坚果云` →
  `https://dav.jianguoyun.com/dav/BanRead`, `Nextcloud`, `NAS / Alist`,
  `自定义 WebDAV`. Fields `WebDAV 地址`, `账号`, `应用专用密码`,
  `Bearer 令牌鉴权`, footer `保存并立即同步`.
- Object store presets `Cloudflare R2`, `阿里云 OSS`, `自定义 S3`: `Endpoint`
  (R2 placeholder `https://<account-id>.r2.cloudflarestorage.com`), `Bucket`,
  `Region` (`auto`), `Access Key`, `Secret Key` with `显示`, same footer.
- Save validates required fields in form order and reports each problem inline
  under its own field (no snackbar): untouched R2 preset with empty `Bucket`
  shows `请填写 Bucket` under `Bucket` and nothing else; after filling
  Bucket/Access Key/Secret Key the placeholder endpoint shows
  `地址需以 http:// 或 https:// 开头并包含主机名：https://<account-id>.r2.cloudflarestorage.com`
  under `Endpoint` (one layer of wording, no duplicated `无效`). User-facing text never contains `NetworkOrSyncConflict` or
  `message=`; a valid config saves with no field errors.
- Save on WebDAV → `已启用 WebDAV 分片同步`; the page grows a `关闭云端同步`
  action and the settings row switches to `WebDAV`. Close →
  `已关闭云端分片同步` and `cloudBackend` returns to `NONE`.
- `sync_config.json` is the durable proof: `cloudBackend`, `webDavConfig`
  (`baseUrl`, `username`, `bearerToken?`, `useBearerAuth`), `s3R2Config`,
  `lastSyncSummary`. There is **no** `pending_ops.json` and no `outbox.json`
  until an operation is queued, so the hub's 重试队列 stays unverifiable offline
  (and the settings quick-share row `立即同步` is gone in this design).

## How to get to it (user POV)

Bottom nav `设置` → row `☁ 云端同步 | 未配置 | ›`. Page header `云端同步`.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
$V ui tap 云端同步
$V wait "选择下方平台完成配置"
$V shot B1-cloud-unconfigured
$V ui tap "对象存储"
$V ui tap "Cloudflare R2"
$V assert "Endpoint" "Bucket" "Access Key" "Secret Key"
$V shot B2-cloud-s3-empty
$V key back                                   # IME down before touching the footer
sleep 1
$V ui tap "保存并立即同步"                     # [37,2016][1043,2142] at 1080x2400
$V wait "保存失败"                             # validation really runs before any network
$V ui tap "WebDAV"
$V ui tap "坚果云"
$V assert "https://dav.jianguoyun.com/dav/BanRead"
$V shot B4-cloud-jianguoyun-prefilled
$V key back; sleep 1
$V tap-at 540 2180
$V wait "已启用 WebDAV 分片同步"
$V files sync                                  # sync_config.json: cloudBackend WEBDAV
$V shot B5-cloud-configured
```

## Gotchas

- The footer button sits under the IME once any field is focused; `$V key back`
  dismisses the keyboard (and, with nothing focused, the page itself).
- `$V type` into a field that already holds text inserts at the caret instead of
  replacing it: clear the field with repeated `KEYCODE_DEL` or accept the
  preset prefill.
- `账号` is stored as `username`, the app password as the secret — a saved
  config with `"username": ""` is the expected shape when only the password was
  typed, not a bug.
- A stored secret belongs to one backend: after saving WebDAV, switching to
  `对象存储` and leaving `Secret Key` empty reports `请填写 Secret Key` (the
  `（留空保留）` label disappears too); the reverse switch asks for the WebDAV
  password again. Only a same-backend save may omit the secret.
- Validation output is inline and persistent (not a snackbar), attached to the
  specific field (`请填写 Bucket`, `请填写 Access Key`, `地址需以 http:// 或 https:// 开头…`); it is
  plain user text with no `NetworkOrSyncConflict(message=…)` wrapper.
- Actually uploading a shard needs credentials for 坚果云/Nextcloud/R2 →
  `verified-unreachable` (`prerequisite`: a WebDAV account or R2 bucket + keys;
  routes tried: server-side save, `$V files sync`, cloud shard worker logcat).
  The first sync writes `sync/sync_ops.json` only after a real upload.
