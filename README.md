# 伴读 BanRead（Android）

<p>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white" />
  <img alt="Kotlin & Jetpack Compose" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white" />
  <img alt="Version 0.1.0" src="https://img.shields.io/badge/Version-0.1.0-A8442F" />
</p>

**伴读 BanRead** 是一款面向深度阅读的**本地优先（Local-First）** Android AI 伴读阅读器，兼顾多格式本地书库管理、流式与 PDF 双引擎阅读、自备密钥（BYOK）分学科 AI 伴读，以及多端加密分片同步、桌面网关协同与局域网/离线传书。

---

## 界面预览

<table>
  <tr>
    <td align="center">
      <img src="docs/screenshots/01-bookshelf.png" width="240" alt="书架总览（暖纸主题）" /><br />
      <sub>书架总览（暖纸主题）</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/02-book-detail.png" width="240" alt="书页详情与目录" /><br />
      <sub>书页详情与目录</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/03-reader-reflow.png" width="240" alt="流式排版阅读" /><br />
      <sub>流式排版阅读</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/screenshots/04-companion-sheet.png" width="240" alt="分学科 AI 伴读抽屉" /><br />
      <sub>分学科 AI 伴读抽屉</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/05-reader-night.png" width="240" alt="夜墨主题与阅读控制栏" /><br />
      <sub>夜墨主题与阅读控制栏</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/06-settings.png" width="240" alt="设置中心（快捷传书、主题切换与同步设置）" /><br />
      <sub>设置中心（快捷传书、主题切换与同步设置）</sub>
    </td>
  </tr>
</table>

---

## 核心功能

### 1. 本地书库与多格式导入
- **多格式支持**：支持本地导入 **EPUB / MOBI / AZW3 / PDF / TXT / Markdown**，以及桌面端导出的预洗伴读包（`.bcbook`）与离线分享包（`.bcnote` / `.bcshare`）。
- **指纹去重与封面回退**：导入时基于原文件 SHA-256 指纹自动去重；支持提取书籍封面或渲染 PDF 首页缩略图，无封面书籍自动渲染典雅布面书脊，并支持自定义编辑书名、作者、封面图片与布面配色。
- **精细化书架管理**：支持按书名/作者实时检索，按 **6+1 类阅读视角**与阅读状态（全部 / 在读 / 未读 / 已读）筛选，提供多种排序方式及批量改视角、分享、移出书架等管理操作。

### 2. 双引擎阅读与八套护眼主题
- **流式阅读引擎（Foliate.js + WebView）**：
  - 精细排版调节：支持字号、行高、段距、页边距、对齐方式（两端对齐 / 左对齐）、中文标点挤压、自定义字体导入、音量键翻页、阅读时屏幕常亮与翻页动画控制。
  - 深度批注与检索：支持全书关键词搜索（带跳转定位高亮）、章节书签、划词高亮（荧光块 / 下划线 / 波浪线），以及支持 Markdown 渲染的行内**眉批**，并可一键导出为 Markdown 笔记。
- **PDF 固定版式阅读引擎（原生 `PdfRenderer`）**：
  - 支持双击与双指缩放（`1x–5x`）、自动裁白边、夜间反色、页码跳转与本页书签。
  - 支持**框选图问（VLM 视觉问答）**：框选页面任意区域向视觉模型提问并保存为笔记；含文本层的 PDF 支持切换至流式重排阅读。
- **8 套内置纸色主题**：提供 **素白**、**暖纸**、**水墨留白**（宣纸 + 墨色骨架、朱砂印章色）、**青绿千里**（绢本底 + 石青石绿矿物色）、**夜墨**、**群青夜读**（黛蓝入夜、月白字）、**纯黑（AMOLED）** 与 **墨水屏（高对比无动画）**，支持跟随系统深色模式自动切换。设计稿见 `artifacts/prototypes/shuhua/`。

### 3. 分学科 AI 伴读（BYOK · 原文证据锚定）
- **6+1 类阅读视角与工具矩阵**：覆盖 **实用型书、想象文学、历史书、科学与数学、哲学书、社会科学、图册与视觉**，可根据书籍学科元数据自动匹配，也支持随时手动切换视角。
- **结构化图谱与专题档案**：除通用的「章节导图」外，不同视角提供专属分析工具——例如历史书的「多线平行时间轴 / 权力与阵营结构 / 地理与空间态势 / 历史因果演进图 / 人物与名物档案 / 多史家视角对照」、想象文学的「叙事张力曲线 / 人物与阵营图谱 / 空间与舞台动线」、哲学书的「论证逻辑树 / 词义辨析双栏表 / 批判谱系图」、社会科学的「因果反馈回路图 / 跨学派概念矩阵 / 方法与样本局限」等。
- **双作用域与原文证据锚**：支持**整章**与**划词选段**两种分析范围及按章隔离的多轮追问；所有伴读产物均经过结构校验与原文语义块（`Bxx`）证据锚定，严格区分原书内容与模型补充，并支持**置顶防清理**、导出与一键**存为行内眉批**。
- **纯本地 BYOK 密钥管理**：内置 **OpenAI、Anthropic、Google Gemini、DeepSeek、OpenRouter、硅基流动 SiliconFlow、OpenCode Zen、Ollama 本地** 及自定义兼容网关预设；支持思考等级（关 / 低 / 中 / 高 / 极高）与默认文本 / 视觉模型分设。API Key 通过 **Google Tink + Android Keystore** 在本地加密保管，请求直连模型服务商，无需经过第三方中转。

### 4. 多端同步、桌面协同与传书分享
- **云端加密分片同步**：支持 **WebDAV**（坚果云、Nextcloud、NAS / Alist、自定义 WebDAV）与 **S3 兼容对象存储**（Cloudflare R2、阿里云 OSS、自定义 S3）。按设备独立分片写入并通过时间戳与墓碑合并，不互相覆盖本地阅读游标，离线失败操作支持队列重试。
- **桌面伴读网关协同**：支持通过 `bc-pair://` 二维码或配对链接绑定 BanRead 桌面端，浏览桌面书库、拉取预洗伴读包与待拉取分发单，并提供连接健康诊断。
- **传书与分享中心**：支持**局域网直传**（一键生成二维码、6 位配对码与直连链接）、**离线资料包导出**（`.bcnote` / `.bcshare`，可自由勾选正文、笔记批注、伴读图谱与阅读进度），以及可选的自定义 R2 24 小时加密中转链接。

---

## 模块架构

项目采用 **7 模块 Deep-Module** Gradle 工程结构，通过 `:core-model` 定义纯领域模型与端口契约，各业务模块内部实现严格使用 `internal` 封装：

```text
:app (Jetpack Compose UI + ViewModels + 页面导航)
 ├──> :module-library   (LibraryVault：多格式解析、XHTML 编译、L1 语义块与书库存储)
 ├──> :module-reader    (ReaderEngine：流式 / PDF 双引擎阅读器、阅读游标与批注管理)
 ├──> :module-companion (CompanionEngine：伴读调度、结构审校、证据锚验证与归档)
 ├──> :module-viz       (VizHost：结构化伴读图谱交互渲染)
 ├──> :module-sync      (SyncCoordinator：WebDAV / S3 分片同步、桌面网关与传书通道)
 └──> :module-ai        (AiRuntime：BYOK 多协议适配与 Tink + Keystore 密钥库)

跨模块依赖（仅通过 :core-model 与公开门面接口通信）：
  :module-reader    ──> :module-library
  :module-companion ──> :module-library, :module-ai
  :module-sync      ──> :module-library, :module-reader

所有模块 ──> :core-model（纯 JVM Kotlin 领域模型、端口 Seam 契约与 ProfileRegistry）
```

- 领域术语定义请参考 [GLOSSARY.md](GLOSSARY.md)。

---

## 开发与构建

### 环境要求
- **JDK 21**
- **Android SDK 35**（`compileSdk = 35`、`targetSdk = 35`、`minSdk = 26` / Android 8.0+）
- 在项目根目录配置 `local.properties`（或设置 `ANDROID_HOME` / `ANDROID_SDK_ROOT`）：

```properties
sdk.dir=/path/to/Android/Sdk
```

### 常用命令

```sh
# 运行纯 JVM 领域层测试（无需 Android SDK）
./gradlew :core-model:test --info

# 编译并运行 Android 模块单元测试
./gradlew :core-model:test :module-library:testDebugUnitTest :app:compileDebugKotlin --info

# 构建 Debug APK（仅用于模拟器验证 / 调试）
./gradlew :app:assembleDebug

# 构建签名 Release APK（统一用于真机安装与原地升级，包名 app.banread.app）
./gradlew :app:assembleRelease
```

### 真机安装与跨机原地升级约定

- **统一安装 `app-release.apk`（包名 `app.banread.app`）**，不要在真机上混装 `app-debug.apk`（`app.banread.app.debug`）。
- **`versionCode` 自动递增**：默认取 `git rev-list --count HEAD`（也支持通过环境变量 `BANREAD_VERSION_CODE` 或 `-Pbanread.versionCode=<N>` 覆盖），保证每次合并新代码后构建的 APK 均可覆盖更新。
- **固定签名配置**（仓库外管理，切勿提交到 Git）：默认读取 `~/.config/banread/signing.properties`（可通过 `BANREAD_SIGNING_PROPS` / `-Pbanread.signingProps` 覆盖），也支持 `BANREAD_KEYSTORE_*` 环境变量或 `banread.keystore.*` Gradle 属性。其中 `storeFile` 写为相对文件名时会自动按 `signing.properties` 所在目录解析，**多台电脑打包时直接将整个 `~/.config/banread/` 目录安全复制过去即可保持同一签名**。
