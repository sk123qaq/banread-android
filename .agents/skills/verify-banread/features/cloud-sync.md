# Cloud sync (WebDAV / object store)

The `云端同步` page picks one backend for encrypted shard sync: a WebDAV folder
(`坚果云`, `Nextcloud`, `NAS / Alist`, `自定义 WebDAV`), mainstream drives, or
an S3-compatible bucket (`Cloudflare R2`, `阿里云 OSS`, `自定义 S3`). Config is
written to `files/banread/sync/sync_config.json` (secrets live in
`banread_byok_vault`), and the status card flips between `未启用` and the active
backend.

## Sub-features

- Status card: `未启用` + `选择下方平台完成配置` (or active backend label +
  summary), plus an `立即同步` refresh icon button at top right.
- Category bar `WebDAV | 主流网盘 | 对象存储`.
- WebDAV presets prefill the address: `坚果云` →
  `https://dav.jianguoyun.com/dav/BanRead/`, `Nextcloud`, `NAS / Alist`,
  `自定义 WebDAV`. Fields: `WebDAV 地址`, `账号`, `应用专用密码` (or
  `密码 / 令牌（留空保留）`), `Bearer 令牌鉴权`, footer `测试连接` and
  `保存并立即同步`.
- Status card also surfaces `待重试 N` pill when offline ops are queued, opening
  `PendingSyncQueueBottomSheet` (per-op `重试` and `清空队列`).
- Object store presets `Cloudflare R2`, `阿里云 OSS`, `自定义 S3`: `Endpoint`
  (R2 placeholder `https://<account-id>.r2.cloudflarestorage.com`), `Bucket`,
  `Region` (`auto`), `Access Key`, `Secret Key` with `显示`, same footer.
- Validation on save: required fields are checked in form order and reported
  inline under each field (`请填写 Bucket`, `请填写 Access Key`,
  `请填写 Secret Key`, `请填写 WebDAV 地址`, `请填写密码或令牌`) with **no**
  `保存失败` snackbar; endpoint URL errors are also routed inline to the
  `Endpoint` / `WebDAV 地址` field.
- Saving a valid config persists `sync_config.json`, adds a `关闭云端同步`
  button, and updates the Settings row to `WebDAV` or `S3 / R2`. Disabling shows
  snackbar `已关闭云端同步` (and `lastSyncSummary: "已关闭云端分片同步"`).

## How to get to it (user POV)

Bottom nav `设置` → row `云端同步`. Page header `云端同步`.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
$V ui tap 云端同步
$V wait "选择下方平台完成配置"
$V ui tap "对象存储"
$V ui tap "Cloudflare R2"
$V assert "Endpoint" "Bucket" "Access Key" "Secret Key"
$V ui tap "保存并立即同步"
$V wait "请填写 Bucket"
$V assert "请填写 Access Key" "请填写 Secret Key"
$V shot 09-cloud-r2-validation
$V ui tap "WebDAV"
$V ui tap "坚果云"
$V assert "https://dav.jianguoyun.com/dav/BanRead/" "测试连接"
```

## Gotchas

- Inline field validation (`请填写 Bucket`, `请填写 Access Key`, `请填写 Secret Key`)
  appears directly under the fields without any `保存失败` snackbar; do not
  `wait` on `保存失败` for missing-field validation.
- If any text field is focused, the footer `保存并立即同步` sits under the IME;
  `$V key back` dismisses the keyboard first.
- Actually uploading a shard needs real credentials for 坚果云/Nextcloud/R2 →
  `verified-unreachable` (`prerequisite`: a WebDAV account or R2 bucket + keys;
  routes tried: form validation, `$V files sync`).
