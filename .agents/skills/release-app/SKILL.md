---
name: release-app
description: 本机编译签名 Release APK 并上传到 sk123qaq/banread-android 的 GitHub Releases。每次升版、编译新版 App 或用户要求发版/上传 APK 到 GitHub 时使用。
---

# 发布 BanRead Android Release 到 GitHub Releases

本技能采用「**本机固定签名构建 + `gh release create` 上传**」流程，签名 keystore 绝不离开本机、绝不提交到 Git 或 CI Secrets。

## 前置条件

1. 工作区已提交干净（确保 `git rev-list --count HEAD` 生成的 `versionCode` 与目标 tag 严格一致）。
2. `app/build.gradle.kts` 的 `versionName` 与本次待发布版本一致（如 `0.2.0`）。
3. 固定签名配置就绪：`~/.config/banread/signing.properties`（或 `BANREAD_SIGNING_PROPS`），或已设置 `BANREAD_KEYSTORE_*` 环境变量。
4. `gh auth status` 已登录并有 `sk123qaq/banread-android` 写权限。
5. JDK 21 与 Android SDK 35 可用（本机默认 `$HOME/.local/share/jdks/temurin-21` 与 `local.properties`）。

## 发版步骤

优先直接调用随附脚本：

```bash
# 预演（不构建、不打 tag、不上传）
.agents/skills/release-app/scripts/release.sh --dry-run

# 正式发版（先跑测试、再 build Release APK、校验签名、生成 sha256、打 tag 并上传）
.agents/skills/release-app/scripts/release.sh

# 已有 tag / release 时覆盖上传附件
.agents/skills/release-app/scripts/release.sh --update

# 已经用最新提交刚编译过 Release APK 时跳过重复构建
.agents/skills/release-app/scripts/release.sh --skip-build

# 指定发行说明文件 / 标记为预发布
.agents/skills/release-app/scripts/release.sh --notes /path/to/notes.md --prerelease
```

## 上传产物清单

- `banread-v<version>-release.apk`（固定签名 Release APK，包名 `app.banread.app`）
- `banread-v<version>-release.apk.sha256`（SHA-256 校验文件，仅含文件名）

严禁上传 `app-debug.apk`、未签名 APK 或任何密钥文件。

## 发版后核验

```bash
gh release view "v<version>" -R sk123qaq/banread-android --json tagName,name,assets,url
```

若本机连有真机，可在发版完成后原地升级：

```bash
"$ANDROID_HOME/platform-tools/adb" -s <serial> install -r app/build/outputs/apk/release/app-release.apk
```
