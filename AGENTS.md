# 伴读 BanRead（Android）

本文件记录本仓库的维护约定、发布流程与设备安全边界，仅供本机开发者与协作 Agent 遵循；不要把这些内部约定搬进公开的 `README.md`。

## 真机安装与跨机原地升级约定

- **统一安装 `app-release.apk`（包名 `app.banread.app`）**，不要在真机上混装 `app-debug.apk`（`app.banread.app.debug`）。
- **`versionCode` 自动递增**：默认取 `git rev-list --count HEAD`（也支持通过环境变量 `BANREAD_VERSION_CODE` 或 `-Pbanread.versionCode=<N>` 覆盖），保证每次合并新代码后构建的 APK 均可覆盖更新。
- **固定签名配置**（仓库外管理，切勿提交到 Git）：默认读取 `~/.config/banread/signing.properties`（可通过 `BANREAD_SIGNING_PROPS` / `-Pbanread.signingProps` 覆盖），也支持 `BANREAD_KEYSTORE_*` 环境变量或 `banread.keystore.*` Gradle 属性。其中 `storeFile` 写为相对文件名时会自动按 `signing.properties` 所在目录解析，**多台电脑打包时直接将整个 `~/.config/banread/` 目录安全复制过去即可保持同一签名**。

## 发版纪律

每次更新版本（`app/build.gradle.kts` 中的 `versionName`）并编译新版签名 Release APK 后，按 `.agents/skills/release-app/SKILL.md`（脚本 `.agents/skills/release-app/scripts/release.sh`）打 tag 并上传签名 APK 与 `.sha256` 校验文件到 GitHub Releases。

- **重要**：由于 `versionCode` 默认取 `git rev-list --count HEAD`，必须**先提交代码**，再编译正式 Release APK，最后打 tag 并上传，确保 APK 内嵌的 `versionCode` 与 `v<ver>` tag 提交严格一致。
- 禁止在正式发版中使用 `-Pbanread.allowUnsignedRelease=true`。

## 设备安全纪律

- 自动化验收技能 `.agents/skills/verify-banread` 仅限在 `emulator-*`（AVD `banread-verify`）上运行；严禁覆盖 `SERIAL` 指向真机。
- 对通过 USB 连接的真机只允许执行 `adb -s <serial> install -r` 原地覆盖升级，严禁执行 `pm clear`、卸载或自动化点击/清库操作。
