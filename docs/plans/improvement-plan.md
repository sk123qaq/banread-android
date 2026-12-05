# BanRead Android 全量改进方案与跨会话执行看板

> 本文档为 **多会话接力执行方案**：每次新开会话只需认领 1～2 个 Slice（控制在单次 5 小时额度内），按验收标准跑通测试后，将对应状态标为 `[x] DONE (<commit>, <YYYY-MM-DD>)` 并更新总进度看板即可。

---

## 1. 跨会话使用说明与协作规范

### 1.1 状态标记约定
- `[ ] TODO` — 未开始
- `[~] IN_PROGRESS` — 进行中（需注明分支名或会话备注）
- `[x] DONE (<commit_hash>, <YYYY-MM-DD>)` — 已完成（**必须**填写提交号、日期与通过的验证命令，未跑通验证不得标 DONE）
- `[-] DEFERRED` — 明确延后至下一里程碑（见 Backlog）

### 1.2 🎨 强制静态页面评审门禁（UI Prototype Gate）
- 凡在总看板中标记为 `🎨 需先过原型` 的 Wave（`W2-0` 与 `W3-0`）：
  1. **必须先产出静态 HTML 交互原型**（保存于 `artifacts/prototypes/wave2/`、`artifacts/prototypes/wave3/` 或通过独立 HTML 预览），完整覆盖 **暖纸（`SEPIA_WARM`）/ 夜墨（`SLATE_NIGHT`）/ 墨水屏（`EINK_HIGH_CONTRAST`）** 三套主题，并体现关键页面的 **横屏适配** 与 **空态 / 错误态**。
  2. **未获得用户对静态页面的明确认可前，严禁改动任何生产 Jetpack Compose 页面布局或新增/删减 UI 按钮。**
- **Wave 1（`W1-1` ~ `W1-5`）与 Wave 3 后端性能优化（`W3-2` ~ `W3-4`）不涉及页面排版变更**，新会话可直接认领编码实施。

### 1.3 已拍板的 6 项产品决策（后续会话直接遵照，不再反复询问）
1. **全书伴读（`ToolScope.FullBook`）与 L2 章节摘要表**：
   - 本轮彻底清理 UI 移除后的残留死代码与孤儿表逻辑，并同步更新 `GLOSSARY.md`、`README.md` 与相关 ADR；**不在阅读器伴读抽屉恢复第 3 个「全书」Tab**（未来若需要全书概览，放入书籍详情页「伴读归档」）。
2. **内置中文字体**：
   - 不往 APK 打包大体积开源中文字体（维持约 4MB 轻量 APK）；内置字体选项诚实改为真实生效的系统字族（`系统默认 / 系统宋体 / 系统黑体`），移除未内置却长期列出的假「霞鹜文楷」选项；同时做强「字体管理」子页（支持导入 `.ttf/.otf/.ttc`、去重、字样预览、设默认与删除）。
3. **PDF 流式重排（`prepareTextPdfReflow`）与 ADR-0005 二级 OCR**：
   - 仅当书籍真实拥有已编译的 `REFLOWABLE` 资产（例如从桌面拉取的 `.bcbook` 预洗版）时才展示「切换流式重排」，纯本地 PDF **隐藏该失效按钮**；本轮集中把原版 PDF 阅读体验做到好用；桌面联动 MinerU OCR 与高质量 PDF 重排放下一里程碑（Backlog）。
4. **传书中心第二通道**：
   - 默认收敛为开箱即用的两条通道：**「局域网直传（二维码 / 链接）」** 与 **「离线资料包（系统分享发送）」**，彻底修正当前将 `R2_RELAY` 错标为「WebDAV 同步」并直接跑全量同步的错配；保留已实现的 AES-256-GCM R2 中继底层代码，**仅当用户配置了自定义中继地址时**才在传书中心点亮「24h 加密链接」通道。
5. **国际化与大屏适配**：
   - 国际化（抽离约 565 处中文到 `strings.xml`）**暂缓**，待后续需要英文版时连同 `PromptCatalog` 与 `profiles.generated.json` 一起落地。
   - 大屏 / 10 寸墨水屏适配分两步：本轮实施**轻量防变形适配**（横屏面板不截断、PDF 居中适配容器、设置与详情内容区加 `widthIn(max = 640.dp)` 居中限制）；`NavigationRail` 与伴读右侧常驻双栏放入 Backlog 专项实施。
6. **伴读「方法与样本局限（`method_audit`）」「多史家视角对照（`compare_context`）」去桌面绑定，改为纯本机 LLM 知识对照框架**：
   - **核心定位**：保留这两个伴读工具入口，彻底解除对桌面端网关（`DesktopBridgePort` / `queryCrossBookHits`）以及 App 内其他藏书的依赖；**不删除设置页的桌面配对与拉书功能**。
   - **双来源混合生成原则**：由本机 BYOK LLM 基于**当前章节正文与段落锚点 `[Bxx]`**，结合 **LLM 自身既有的学术知识库**（允许引用书外经典著作、对立学派、后续实证检验与同代世界史坐标）独立生成；严格区分来源标签（`[原文]` 仅标注本章实际论述，`[补充]` 标注 LLM 调动的外部学术知识），**严禁杜撰外部书籍具体页码或伪造逐字原话**。
   - **两工具统一三分区框架（复用 `extension_dossier` + 结构化 `extraFields`）**：
     - **`compare_context`（历史书 · 多史家视角对照）**：`historiography`（史观与归因对撞：`stance` + `work_ref` + `title` + `body` + `blocks` + `source`）、`blindspots`（作者视角与史料盲区：`bias_type` + `title` + `body` + `blocks` + `source`）、`world_anchors`（同代世界史横向锚点：`era_region` + `title` + `body` + `blocks` + `source`）。
     - **`method_audit`（社会科学 · 方法与样本局限）**：`evidence_method`（研究方法与证据来源：`method_type` + `title` + `body` + `blocks` + `source`）、`identification_bias`（因果识别与样本局限：`bias_tag` + `title` + `body` + `blocks` + `source`）、`evolution_boundary`（后续学界演进与经典对照：`work_ref` + `title` + `body` + `blocks` + `source`）。
   - **同步清理伴读桌面锁链路**：移除 `profiles.generated.json` 中两个工具的 `cross_search: true`、移除伴读引擎 `RoomCompanionEngine` 对 `isCrossSearchTool` / `queryCrossBookHits` / `DesktopConnectionRequired` 的拦截、移除伴读 UI 的桌面锁定角标与「需连接桌面伴读网关」错误卡。

### 1.4 不可违背的架构红线与仓库守卫
- **7 模块深封装**：`:app`、`:module-library`、`:module-reader`、`:module-companion`、`:module-ai`、`:module-sync`、`:module-viz` 内部 DAO、DTO、JS 桥接、JNI 封装与审计器一律保持 `internal`；跨模块仅通过 `:core-model` 领域模型与公开接口通信。
- **墨水屏与渲染规则（ADR-0001）**：统一 `foliate-js`（`es2020`），`EINK_HIGH_CONTRAST` 必须 0ms 动画、无阴影/无渐隐闪烁，禁止引入仿真翻页卷曲动效。
- **APK 离线纯净度（ADR-0005）**：严禁在 APK 内引入离线 OCR 引擎。
- **云端分片红线（ADR-0003）**：严禁向 WebDAV / S3-R2 同步通道写入 `.bcbook`、PDF 原文或 `companion_cache/`（单对象严格受限于 2 MiB）。
- **图谱复用（ADR-0004）**：原封复用 `diagram_renderer.js`，不手写第二套图表库。
- **注释卫生守卫**：所有修改必须通过 `app/src/test/kotlin/app/banread/app/CommentHygieneGuardTest.kt`（禁止分隔线横幅注释、禁止注释掉的代码块）。
- **关于当前工作区未提交改动的处理说明**：
  - 当前工作区有 2 个未提交文件：`app/src/main/kotlin/app/banread/app/ui/reader/ReflowReaderScreen.kt` 与 `app/src/test/kotlin/app/banread/app/ReflowTapZoneAndPoolTest.kt`（为规避段落钉住 chip 点击同时翻页，给每次点击翻页增加了 `120ms` `postDelayed`）。
  - 执行 Wave 1 时不要顺手提交或误覆盖这两份改动（除非专门接手整理）；在 `W2-2` 中应以 JS 侧统一拦截浮层点击（`pointerup/click` 命中判定）取代 `120ms` 延迟，消除翻页粘滞感。

### 1.5 统一验证环境与常用命令
```sh
export JAVA_HOME=/home/shike/.local/share/jdks/temurin-21
export ANDROID_HOME=/home/shike/Android/Sdk

# 1. 全量 JVM + Android 单元测试（含 :core-model 契约与 JSON 一致性测试）
./gradlew :core-model:test testDebugUnitTest --stacktrace

# 2. Lint 与 Release R8 编译验证
./gradlew :app:lintDebug :app:assembleRelease --stacktrace

# 3. Reader 会话状态机 TLA+ 形式化校验（改动 DefaultReaderEngine 生命周期必跑）
./formal/reader-session/run-tlc.sh

# 4. 模拟器真机级端到端验证（改动 UI / 关键交互后按需运行）
# 详见 .agents/skills/verify-banread/SKILL.md
```

---

## 2. 总进度看板

| Slice ID | 所属 Wave | 摘要 | UI 原型门禁 | 建议单次耗时 | 前置依赖 | 状态 |
|---|---|---|---|---|---|---|
| `W1-1` | Wave 1 | P0 数据防丢与配置一致性修复（删原文件 / 双配置覆盖 / 备份崩溃 / 删书残留） | 无 | 2～3h | 无 | `[x] DONE (7667dab, 2026-12-03)` |
| `W1-2` | Wave 1 | Room 数据库迁移安全加固（`exportSchema` / 去破坏性迁移 / 主键修复 / 级联删除） | 无 | 2～3h | 无 | `[x] DONE (f646769, 2026-12-03)` |
| `W1-3` | Wave 1 | 旋转重建防丢失与并发/生命周期 Bug 修复（路由保存 / VizHost 重绑 / VLM 路由 / 锁与泄漏） | 无 | 3～4h | `W1-1` 推荐先行 | `[x] DONE (c8abb4d, 2026-12-03)` |
| `W1-4` | Wave 1 | 安全漏洞加固（BYOK 强制 HTTPS / LAN 传书防爆破与线程池 / 防 Zip 炸弹与 OOM / WebView 拦截） | 无 | 3～4h | 无 | `[x] DONE (ba68730, 2026-12-03)` |
| `W1-5` | Wave 1 | CI 门禁与构建基建修复（补 `:core-model:test` / Release R8 / TLA+ / 签名防回退） | 无 | 1～2h | 无 | `[x] DONE (051e31f, 2026-12-03)` |
| `W2-0` | Wave 2 | 🎨 **核心阅读器 & 伴读 & 书架静态 HTML 原型设计与评审**（覆盖第 3 节 单元 1～5） | 🎨 **原型本身** | 2～3h | Wave 1 建议完成 | `[x] DONE (静态原型已确认, 2026-12-03)` |
| `W2-1` | Wave 2 | 全局主题对比度（`onAccent`）、全面屏 Insets、48dp 热区、字体缩放与轻大屏适配 | 依赖 `W2-0` | 2～3h | `W2-0` 确认 | `[x] DONE (8f3e61f, 2026-12-04)` |
| `W2-2` | Wave 2 | 流式阅读器体验闭环（书签 / 批注管理与样式 / 书内搜索 / HUD 进度条 / 内置目录抽屉 / 常亮 / 消延迟） | 依赖 `W2-0` | 4～5h | `W2-0`, `W2-1`, `W1-2` | `[x] DONE (3fa4469 + Round-2 95a909b + Round-3 d9eefdb, 合入 main b7239a3, 2026-12-04)` |
| `W2-3` | Wave 2 | PDF 阅读器体验追平（裁白边 / 夜间反色 / 批注层 / 横屏与边界 / 沉浸 HUD 与跳页 / 图问续问 / 导入修名） | 依赖 `W2-0` | 3～4h | `W2-0`, `W2-1`, `W1-3` | `[x] DONE (f0db736, 2026-12-03)` |
| `W2-4` | Wave 2 | AI 伴读闭环（修双倍卡片 / 纯本机 LLM 知识对照框架 / 回读追问与切章隔离 / 绿点与 Pin / Token 与导出 / 清理全书死代码） | 依赖 `W2-0` | 4～5h | `W2-0`, `W2-1`, `W1-3` | `[x] DONE (6b26d95, 2026-12-04; round-2 ff8e624, 2026-12-04)` |
| `W2-5` | Wave 2 | 书架、详情页与多格式导入升级（排序进度与批量 / 详情三 Tab / `foliate-js` 解析 MOBI / TXT+MD / `ACTION_VIEW`） | 依赖 `W2-0` | 3～4h | `W2-0`, `W2-1`, `W1-1` | `[x] DONE (d75867f + round-2 5fb2a01 + 4ebda0f + round-3 1dfbc77 + round-3b bcdd743, 2026-12-05)` |
| `W3-0` | Wave 3 | 🎨 **设置中心 / 同步 / 传书中心静态 HTML 原型设计与评审**（覆盖第 3 节 单元 6～8） | 🎨 **原型本身** | 2h | `W2-0` | `[ ] TODO` |
| `W3-1` | Wave 3 | 设置、字体/存储管理子页、桌面连接、云同步与传书中心 UI 落地 | 依赖 `W3-0` | 3～4h | `W3-0`, `W2-1` | `[ ] TODO` |
| `W3-2` | Wave 3 | 统一单 `ReaderEngine` 架构与自动同步闭环（打通 PDF 同步 / 写后自动触发 / Worker 防死循环 / TLA+ 更新） | 无 | 3～4h | `W1-2`, `W1-3`, `W2-3` | `[ ] TODO` |
| `W3-3` | Wave 3 | LLM 流式可靠性、主线程解耦与防 OOM 性能优化（SSE 防丢与超时 / 取消 / 分片查询 / 共享 OkHttp / 节流） | 无 | 4～5h | `W1-4` | `[ ] TODO` |
| `W3-4` | Wave 3 | 模块减重与代码卫生（拆分 `SettingsViewModel` 与 `LocalBookInspector` / 去重复工具 / 清理死代码与 Fake） | 无 | 2～3h | `W3-1` 推荐之后 | `[ ] TODO` |
| `W4-1` | Wave 4 | 发布资产与可观测性（自适应图标 `mipmap-*` / 脱敏日志门面与诊断导出 / 终检 R8 混淆与 ProGuard） | 无 | 2～3h | Wave 1~3 | `[ ] TODO` |
| `W4-2` | Wave 4 | 自动化 Compose UI 测试、清理脆弱测试与更新 `verify-banread` 特性地图 | 无 | 3～4h | Wave 2~3 | `[ ] TODO` |
| `BL-*` | Backlog | 延后里程碑：桌面联动 MinerU OCR 与高质量 PDF 重排、平板双栏分栏、多语言国际化 | 视需求 | — | 本轮收官后 | `[-] DEFERRED` |

---

## 3. 涉及页面排版与按钮变化的静态原型设计说明书（Wave 2 / Wave 3 必读）

### 3.0 全局视觉、对比度与交互基线（贯穿所有静态原型与 Compose 实现）
1. **暗色对比度令牌化**：
   - 在 `app/src/main/kotlin/app/banread/app/ui/theme/BanReadTheme.kt:33-62` 的 `BanReadPalette` 与 `module-viz/src/main/kotlin/app/banread/viz/VizThemeTokens.kt` 新增 `onAccent` / `onPine` / `onDanger`（亮色与墨水屏为 `#FFFFFF`，`SLATE_NIGHT` / `AMOLED_BLACK` 为 `#10141C`），全量替换 18+ 处按钮、FAB、药丸标签上硬编码的 `Color.White`。
   - 修复 `module-viz/src/main/assets/viz/mobile_viz_host.css:822`（`.spatial-zoom-hint` 暗底暗字对比度约 1.2:1）及 `:641`、`:771-773`、`:908-911`、`:1080`、`:1111`、`:1150-1156`、`:1230`、`diagram_renderer.js:163, 5102` 的暗色/墨水屏硬编码色值。
   - 同步对齐 Compose 与阅读器 WebView 的色板差异：`AMOLED_BLACK` 强调色统一为 `#DF745D`（`ReaderModels.kt:60` 当前为 `#F87171`），`SEPIA_WARM` 正文色统一对齐。
2. **冷启动与页面转场**：
   - 新增 `app/src/main/res/values-night/themes.xml`（深色背景 `#131720`）并接入 AndroidX `SplashScreen`；`MainActivity.kt:306-311` 依赖预热期展示居中 `BanReadSeal` 品牌印章，不再白屏等待；非墨水屏主题使用 `AnimatedContent(palette.tweenSpec())`，墨水屏保持 `0ms`。
3. **全面屏 Insets 与轻量大屏防变形**：
   - 所有含输入框的页面与弹窗（`ManualReceiveOverlay`、`CloudSyncPage`、`DesktopConnectionPages`、`ByokEditor`）补 `.imePadding()`；全屏页面与阅读器补 `.displayCutoutPadding()` 适配横屏挖孔。
   - 设置类、详情类主内容容器限制 `widthIn(max = 640.dp)` 并居中，防止 10 寸平板/墨水屏拉成超长横条。
4. **触控热区、字体放大与无障碍**：
   - 所有可点击图标维持视觉 18～20dp、触控区 ≥ 44～48dp（去掉 `IconButton` 外层 `.size(22.dp..34.dp)` 截断）；高亮色点扩为视觉 `32.dp` + `44.dp` 触控盒；`TypoSliderRow` 加减按钮扩大热区；`SingleLinePill` / `CompactActionButton` / 搜索框改用 `defaultMinSize` 替代固定 `34–38.dp` 高度，防止系统大字号截断文字。
   - 用统一矢量图标替换冲突的 Unicode 字符（如 `⊞ ▣ ↗ ↓ ✦ ⌘ ☁ ›`），补齐 `Role`、`selected` 与 `contentDescription`，去重底栏重复朗读。
5. **统一错误提示**：将 `app/src/main/kotlin/app/banread/app/ui/settings/UserFacingErrors.kt` 提升为全局错误文案映射器，消除 `BookshelfViewModel`、`CompanionSheet`、`PdfReaderScreen` 裸露英文异常或 `AppFailure.toString()`。

---

### 3.1 书架页（`BookshelfScreen.kt`）— 原型单元 1 (`W2-0`)
- **删减 / 收敛**：
  - 移除顶栏右上角与底栏重复的「设置」齿轮按钮（`BookshelfScreen.kt:144-154`）。
  - 移除每张书卡右下角直接裸露的 `24.dp` 垃圾桶按钮（`BookshelfScreen.kt:461-471`）。
  - 修正布面默认封面（`CLOTH_FALLBACK`，`:564-570` 与 `:597-613`）左上与右下重复显示两次格式角标，仅保留右下角标。
- **新增按钮与排版调整**：
  - **顶栏右侧**：保留「`+ 导入`」（升级支持 `OpenMultipleDocuments` 多文件一次导入），新增「**管理**」按钮；进入多选模式后顶栏切换为「已选 N 本 ｜ 全选 ｜ **改视角** ｜ **分享** ｜ **删除** ｜ 取消」。
  - **筛选与计数栏**：保留搜索框 + 阅读视角筛选条；在「个人藏书（已筛/总数）」右侧新增**状态筛选胶囊**（`全部 / 在读 / 未读 / 已读`）与**排序下拉按钮**（`最近阅读 / 最近导入 / 书名 / 进度`）。
  - **书卡内部**：封面底部叠加细进度条；卡片信息区显示状态与百分比（如 `在读 38%`）；卡片支持**长按弹出操作菜单**（`查看详情`、`切换阅读视角`、`编辑书名/作者/封面`、`分享此书`、`移出书架`）。
  - **空筛选态**：搜索/筛选无结果时新增「**清空筛选**」主按钮。
- **需评审静态页面**：标准书架网格（3 主题）、批量多选态、长按菜单与编辑元数据/封面弹窗、空筛选态。

---

### 3.2 书籍详情与目录页（`BookDetailScreen.kt`）— 原型单元 2 (`W2-0`)
- **删减 / 收敛**：
  - 移除顶栏右上角（`:97-103`）重复的视角切换胶囊，仅保留封面信息卡内一处，并将文案从「`6+1 视角`」改为「`阅读视角 · 社会科学 ▾`」。
  - 将「前置/版权等水章」「水章」（`:373, 400`）替换为「扉页与附录」「附录」。
  - 修复 `Scaffold` 与 `LazyColumn` 重复施加 `.navigationBarsPadding()`（`:134-135`）。
  - 纯 PDF 书籍不再在 `MainActivity.kt:324-327` 跳过详情页，统一可进详情页切换视角、管理笔记与分享。
- **新增按钮与排版调整**：
  - **顶栏右侧**：新增「**分享**」与「**更多 `⋮`**」（编辑书名/作者/封面、清理本书伴读缓存、移出书架）。
  - **Hero 封面信息卡**：主 CTA 根据状态动态显示「`开始阅读 →`」或「`继续阅读 · 第 N 章 (XX%) →`」，卡内展示整书阅读进度条与预计剩余/总时长。
  - **主体改为 3 个分段 Tab**：`目录` ｜ `批注与书签 (N)` ｜ `伴读归档 (N)`：
    - `目录` Tab：自动定位滚到当前在读章节，正文/注释/附录三类均正确标示「在读」态。
    - `批注与书签` Tab：支持按类型/颜色筛选（书签 / 5 色高亮 / 含笔记），点击直跳对应原文，单条支持编辑笔记/改色/删除，顶部提供「**导出 Markdown**」按钮。
    - `伴读归档` Tab：汇总全书已生成或桌面预洗的章节图谱、档案卡以及桌面导入的 `note:*` 置顶笔记，支持点击直达、置顶防 LRU 清理、删除单条产物。
  - **加载失败态**：补充「**重试加载**」按钮。
- **需评审静态页面**：详情 + 目录 Tab、批注与书签 Tab、伴读归档 Tab。

---

### 3.3 流式阅读器与面板（`ReflowReaderScreen.kt`, `ReaderSheets.kt`, `ReaderSheet.kt`）— 原型单元 3 (`W2-0`)
- **删减 / 收敛**：
  - 回收 WebView 底部永久浪费的 `64.dp` 边距（`ReflowReaderScreen.kt:185`），仅保留 `24–28.dp` 紧凑页脚区域，增大单页有效行文面积。
  - 简化 `ThemeSheet`（`ReaderSheets.kt:185-224`）：删除 `7.5.sp` 十六进制色值表与重复「样章预览」卡片，新增「**跟随系统深色**」开关。
  - 移除未实际打包的「霞鹜文楷」假内置选项，改为真实系统字族（`系统默认 / 系统宋体 / 系统黑体`）+ 已导入字体管理入口。
- **新增按钮与排版调整**：
  - **沉浸阅读态（HUD 隐藏时）**：
    - 极简页眉：左侧章节名，右侧如有书签显示书签印记图标。
    - 极简页脚：左侧 `42% · 本章剩余约 6 分钟`，右侧放置更紧凑轻量的「`✦ 伴读`」胶囊（保留后台运行中 / 新完成状态色调）。
  - **HUD 顶栏（点中央唤出）**：`← 返回` ｜ 书名/章名 ｜ 新增「**书内搜索 🔍**」、「**书签 🔖**（点击添加/取消当前页书签）」、「**分享 ↗**」。
  - **HUD 底栏（两层结构）**：
    - 上层：**上一章 `‹` ｜ 全书/章节进度滑块（拖动浮窗预览目标章名与百分比） ｜ 下一章 `›`**。
    - 下层 5 个按钮：`目录与批注` ｜ `Aa 排版` ｜ `主题` ｜ `✦ 伴读` ｜ `更多`。
  - **新增内置「目录 / 批注 / 书签」抽屉**（落地 `ReaderSheet.TOC`）：点击 `目录与批注` 不再退出阅读器拆 WebView，直接滑出三 Tab 抽屉快速切章、跳书签、跳批注/删改批注。
  - **新增「书内搜索」面板**：顶栏输入关键词实时列出命中章节与高亮上下文片段，点击跳段并高亮闪烁。
  - **划词浮条（`SelectionFloatingActionBar`）与已有高亮点击浮条**：
    - 5 个色点扩大至 `32.dp` 视觉 / `44.dp` 触控区，上方增加高亮样式切换胶囊：**`荧光块` / `下划线` / `波浪线`**（接通 `reader_bridge.js` 的 `SOLID:` / `WAVY:`）。
    - 工具芯片补齐「**✦ 翻译**」，将「✦ 关联」统一命名为「**✦ 图解**」，复制成功弹 Snackbar；点击正文中**已有高亮**弹出轻量编辑浮条（改色 / 改样式 / 编辑笔记 / 删除）。
  - **排版 / 更多 / 脚注面板重构**：
    - `TypographySheet` 改为可滚动（解决横屏滑块截断），新增「**对齐方式：两端对齐 / 左对齐**」分段开关，优化行高滑块刻度。
    - `MoreSheet` 新增「**阅读时屏幕常亮**」开关、面板顶部拖条支持**下拉关闭**、导入字体芯片旁可跳转字体管理。
    - `FootnotePopoverCard` 正文增加 `heightIn(max = 220.dp)` + 垂直滚动，防长注顶飞按钮。
    - 阅读器打开过程显示轻量骨架/加载态；打开失败显示友好提示与「重试 / 返回」按钮。
- **需评审静态页面**：沉浸阅读态、HUD 展开态（含进度滑块）、内置目录/批注/书签三 Tab 抽屉、书内搜索态、划词+编辑高亮浮条、重构后的排版/主题/更多面板（含横屏）。

---

### 3.4 PDF 阅读器（`PdfReaderScreen.kt`）— 原型单元 4 (`W2-0`)
- **删减 / 收敛**：
  - 移除常驻三层工具栏（释放约 150dp 纵向视口），对齐 Reflow 为**点击中央切换沉浸 HUD**。
  - 「切换流式重排」胶囊改为**仅当该书真实存在 `REFLOWABLE` 资产时显示**，纯本地 PDF 不再展示必败假按钮。
- **新增按钮与排版调整**：
  - **沉浸态**：顶部极简标题与页码角标（`12 / 348`），底部左下/右下轻量浮动「`✦ 框选图问`」与「`✦ 伴读`」（当存在可伴读文本层/已同步解析时显示）。
  - **HUD 顶栏**：`← 返回` ｜ 书名 ｜ **可点击的页码胶囊 `12 / 348 ▾`**（点击弹输入页码直达弹窗）｜ **书签 🔖**。
  - **HUD 底栏（两层）**：
    - 上层：`上一页` ｜ **页码拖动滑块** ｜ `下一页`。
    - 下层：**`自动裁白边`**（真实生效）｜ **`主题 / 夜间反色`**（真实生效）｜ **`✦ 框选图问`** ｜ **`重置缩放`**（仅 `zoomScale > 1.05f` 时亮起）｜ 切换流式（条件显示）。
  - **框选图问结果 Sheet**：在现有答案卡片下方补齐「**复制**」、「**存为本书笔记**」操作条与「**继续追问输入框**」（复用视觉模型多轮问答）。
  - **错误态**：渲染失败时展示错误卡片与「重试」按钮，不再永久转圈。
- **需评审静态页面**：PDF 沉浸态（含夜间反色效果）、PDF HUD 展开态（含页码滑块与跳页弹窗）、框选与多轮图问结果 Sheet。

---

### 3.5 AI 伴读抽屉（`CompanionSheet.kt`）— 原型单元 5 (`W2-0`)
- **删减 / 收敛**：
  - 高度吸附档位标签与实际高度对齐（`20% / 60% / 92%` 或改语义化标签 `收起 / 半屏 / 全屏`）；拖拽过程禁用 `animateDpAsState` 延迟；支持从 `PEEK` 继续下滑直接关闭抽屉。
  - 修复 `ExtensionDossier` 同时遍历 `sections` 与 `items` 导致的每条卡片重复渲染两遍。
  - 移除 `CompanionToolMatrix` 的桌面锁定角标与「桌面未连接错误卡」（按拍板 #6 改为纯本机 BYOK LLM 知识对照，不再要求连接桌面或查询 App 内其他藏书）。
- **新增按钮与排版调整**：
  - **工具条（`CompanionToolMatrix`）**：
    - 已有 Room 缓存或桌面预洗结果的维度在进书打开即亮绿点；所有维度均直接由本机 BYOK LLM 触发，不再因未连接桌面加锁。
  - **产物展示头部工具条**：
    - 当命中过期缓存（`isStale == true`）时顶部显示提示条：`章节正文已更新 · [重新生成]`。
    - 产物标题右侧增加轻量操作组：**`置顶防清理 📌`** ｜ **`导出`（图谱存 PNG / 档案导 Markdown）** ｜ **`存为笔记`** ｜ **`重新生成 ↻`**。
    - 章节 JSON 生成等待期显示**已用秒数计时 + 预估 Token**（来自 `estimateTokenCost`）及「暂停 / 后台运行」按钮。
  - **Extension 档案卡 & 纯本机 LLM 知识对照框架**：
    - 支持 `extension_checklist` 勾选交互并持久化；结构化渲染 `extraFields`（角色标签 / 立场 / 符号 / 误区修正等）。
    - `method_audit`（方法与样本局限）与 `compare_context`（多史家视角对照）直接按本机 BYOK 三分区框架生成并结构化渲染 `work_ref` / `stance` / `method_type` / `bias_tag` / `bias_type` / `era_region` 等 `extraFields`，并用 `[原文]` 与 `[补充]` 徽标区分本章文本论述与 LLM 外部学术知识对照（不涉及 App 内其他书与桌面端）。
  - **多轮追问区**：
    - 输入框上方或顶部新增「**历史对话 (N) ▾**」切换与「**+ 新开对话**」按钮，并在输入框附带上下文标签（如 `附带：当前章节导图` / `附带：选段 [B04]`）；placeholder 随作用域动态切换。
    - 流式输出期间右侧发送按钮切为「**停止 ⏹**」；每条助手回答底部增加「复制 / 存为笔记」微操作。
  - **反馈通知**：接入顶部轻量提示条或 `SnackbarHost`，真实呈现 `toastMessage`（跳段成功/失败、图谱渲染提示）。
- **需评审静态页面**：伴读半屏态（工具绿点 + 产物头部操作栏 + 修复后的档案卡）、方法与样本局限 · 纯本机 LLM 知识对照三分区档案卡、JSON 等待态、多轮追问含历史切换与停止按钮。

---

### 3.6 设置中心 & 新拆子页（`SettingsScreen.kt`, `ByokEditorDialog.kt`）— 原型单元 6 (`W3-0`)
- **删减 / 收敛**：
  - 移除狭小的 `ByokEditorDialog` 弹窗，**升级为全屏设置子页 `MODEL_EDITOR`**（字段充足、键盘不挤压）。
  - 模型卡片右滑删除改为**左滑删除（`EndToStart`）** 并补充显式「删除」入口，避开系统边缘返回手势。
- **新增子页与设置项**：
  - **设置主屏**：新增「**本机设备名称**」编辑入口（替换多端进度提示里的原始 ID `android-a1b2c3`）、常用阅读默认偏好（阅读常亮 / 默认对齐方式），以及「字体管理 ›」「存储与缓存管理 ›」子页入口。
  - **新增「字体管理」子页 (`FONTS`)**：展示系统字族（默认 / 系统宋体 / 系统黑体）与已导入自定义字体，支持字样预览、设为默认、导入（按字体指纹/族名去重）、删除已导入字体。
  - **新增「存储与缓存管理」子页 (`STORAGE`)**：分项统计显示 `原书档案`、`编译缓存`、`伴读 L3 缓存（含 200MB 上限进度条与置顶豁免说明）`、`临时下载与分享导出残留`，每项提供安全清理按钮。
- **需评审静态页面**：设置主屏、BYOK 模型编辑全屏子页、字体管理子页、存储与缓存管理子页。

---

### 3.7 桌面连接 & 云端同步页（`DesktopConnectionPages.kt`, `CloudSyncPage.kt`）— 原型单元 7 (`W3-0`)
- **桌面连接页调整**：
  - 未配对首屏补充清晰的「**独立阅读 vs 桌面协同说明**」与 **桌面启动命令一键复制框**（`python -m bookcorpus.mobile_gateway --mobile-bind`）。
  - 配对扫码界面移除或隐藏无作用的「相册 / 离线包」假按钮；相机权限永久被拒时展示「**前往系统设置开启相机权限**」按钮。
  - 「拉取新书」页当队列为 0 时禁用「一键入架 (0)」按钮。
  - 「桌面书目」页对 `已入库` 行新增「**更新伴读缓存**」按钮。
  - 「解除桌面配对」点击先弹**二次确认对话框**。
- **云端同步页调整**：
  - 底部按钮栏拆出独立的「**测试连接**」按钮（真实测试 WebDAV/S3 连通性与鉴权，解决 0 本书时假成功）。
  - `待重试 N` 胶囊改为可点击，弹出「**待同步队列详情**」Sheet：展示具体失败书籍、错误原因（明确区分 401/403 账号密码失效与网络超时）、支持单条重试或清空。
  - 「主流网盘预设」加注提示标签「需自建 Alist WebDAV 桥接」与折叠配置指引。
  - 「关闭云端同步」点击先弹**二次确认对话框**。
- **需评审静态页面**：桌面连接首页（未配对指引 + 已配对态）、云端同步页（含测试连接与待重试详情弹窗）。

---

### 3.8 传书与分享中心（`TransferHubScreen.kt`）— 原型单元 8 (`W3-0`)
- **删减 / 收敛**：
  - 默认展示 **2 个直观通道**：**「局域网直传（扫码 / 链接）」** 与 **「离线资料包（`.bcnote` / `.bcshare`）」**；清理原错标为「WebDAV 同步」的 `R2_RELAY` 伪入口（仅当用户在高级设置填入自定义 R2 中继地址时，才动态点亮第三通道「24h 加密链接」）。
  - 删除离线包书籍列表底端多余的尾部分割线（`TransferHubScreen.kt:1126-1153`）。
- **新增按钮与排版调整**：
  - 统一 `ContentScopeChips`（含正文 / 笔记 / 图谱 / 阅读进度）置于所有发送 Tab 的卡片上方，并确保后端真实按勾选打包。
  - 接收确认弹窗增加「**同步导入阅读进度**」开关（不再静默丢弃 `bundle.progress`）。
  - `ManualReceiveOverlay`（链接/口令接收浮层）补 `.imePadding()` 与 `BackHandler`（按返回先收浮层而非退出整个传书中心）。
- **需评审静态页面**：传书发送 Tab（通道整理 + 统一内容范围栏）、接收确认卡片（含进度导入开关）。

---

## 4. 分阶段可执行任务清单（W1 ~ W4 + Backlog）

---

### Wave 1：P0 止血、数据库迁移安全、核心 Bug 与安全/CI 加固（无排版变化，可直接开干）

#### [x] `W1-1` P0 数据防丢与配置一致性修复
- **状态**：`[x] DONE (7667dab, 2026-12-03)` ｜ **UI 原型门禁**：无 ｜ **建议耗时**：2～3h
- **要改的文件与内容**：
  - [x] 修复 `file://` 离线分享包预览误删用户原文件：`module-sync/src/main/kotlin/app/banread/sync/ShareCoordinator.kt` 让 `copyShareSourceToTemp` 返回 `Pair<File, Boolean /* isTemp */>`（仅 `content://` 复制出的临时文件为 `true`），同时兼容 Java `file:/...` 与 `file:///...` URI，`readOfflinePackageManifestOnly` 与 `readOfflinePackagePayload` 的 `finally` 块仅在 `isTemp == true` 时执行删除。
  - [x] 消除 `SyncConfigStore` 双实例分脑覆盖：`module-sync/src/main/kotlin/app/banread/sync/internal/SyncConfigStore.kt`、`SyncCoordinatorFactory.kt`、`DefaultSyncCoordinator.kt` 与 `BanReadAppContainer.kt` 改为按规范路径共享单例并升级 `ReentrantReadWriteLock` + 原子写盘，确保分享不会覆盖桌面配对与云同步配置。
  - [x] 修复 Android Auto Backup 导致 Tink Keystore 崩溃：`app/src/main/AndroidManifest.xml` 配置 `android:dataExtractionRules`（`@xml/data_extraction_rules`）与 `android:fullBackupContent`（`@xml/backup_rules`）排除 `banread_byok_prefs.xml` 和 `files/banread_byok_vault`；并在 `module-ai/src/main/kotlin/app/banread/ai/SecretVaultAdapters.kt` 对 `GeneralSecurityException` / `IOException` / `AEADBadTagException` 做自愈捕获与 keyset 清理，返回 `null` 供重新录入。
  - [x] 修复删书残留孤儿数据与磁盘泄漏：
    - `module-library/src/main/kotlin/app/banread/library/internal/RoomLibraryVault.kt` 对 `importLocalBook` 与 `ingestStudyPack` 导入失败（且非覆盖既有同 ID）回滚删除已写入的 `books/` / sandbox 文件；
    - `module-sync/src/main/kotlin/app/banread/sync/DefaultSyncCoordinator.kt` 拉取 `.bcbook` 执行 `ingestStudyPack` 后于 `finally` 清理临时文件 `sync/downloads/${workId.raw}.bcbook`；
    - `:core-model` 扩展 `ReaderEngine.deleteWorkState`、`CompanionEngine.deleteWorkData`、`SyncCoordinator.purgeWorkSyncState` 契约，并在 `BookshelfViewModel.kt` + `BanReadAppContainer.kt` + `MainActivity.kt` 删书成功时联动清理三库记录（含取消未落盘防抖写）及下载残余文件；
    - `module-sync/src/main/kotlin/app/banread/sync/ShareCoordinator.kt` 为 `share_exports/` 添加应用启动后台与导出前过期临时包清理（`pruneExpiredShareExports`）。
- **验收与测试**：
  - [x] 新增回归测试：`W11DataSafetyTest.kt`（`file://`/`file:/` 保原文件、共享 `SyncConfigStore`、拉书清理与同步残余清除、过期导出包清理）、`TinkKeystoreVaultSelfHealTest.kt`（损坏 keyset 与 `AEADBadTagException` 自愈）、`LibraryVaultCoverAndBookshelfTest.kt`（导入失败回滚无残留）、`DefaultReaderEngineDeleteWorkTest.kt`（删书清理与取消防抖回写）、`CompanionEngineDeleteWorkTest.kt`（伴读三表清理）、`BookshelfViewModelTest.kt`（级联清理调用条件）、`NetworkSecurityConfigTest.kt`（Manifest 与备份排除 XML 校验）。
  - [x] 通过验证命令（2026-12-03）：`./gradlew :core-model:test testDebugUnitTest :app:assembleDebug --stacktrace`（全部 236 tests 通过，0 failed / 0 skipped）、`formal/reader-session/run-tlc.sh`（`ReaderSessionCore.cfg` 与 `ReaderSession.cfg` 均 `No error has been found.`）；`:app:lintDebug` 验证 `backup_rules.xml` / `data_extraction_rules.xml` 零错误/零告警（其余 3 个错误为既有基线问题，见 `W1-5`）。

---

#### [x] `W1-2` Room 数据库迁移安全与 Schema 守卫
- **状态**：`[x] DONE (f646769, 2026-12-03)` ｜ **UI 原型门禁**：无 ｜ **建议耗时**：2～3h
- **要改的文件与内容**：
  - [x] 开启 Schema 导出并固化历史版本：`module-library/src/main/kotlin/app/banread/library/internal/LibraryDatabase.kt`、`module-reader/src/main/kotlin/app/banread/reader/internal/ReaderDatabase.kt`、`module-companion/src/main/kotlin/app/banread/companion/internal/CompanionDatabase.kt` 均设 `exportSchema = true`，在对应模块 `build.gradle.kts` 配置 KSP `room.schemaLocation`，并提交导出 schema：`module-library/schemas/app.banread.library.internal.LibraryDatabase/4.json`、`module-reader/schemas/app.banread.reader.internal.ReaderDatabase/3.json`、`module-companion/schemas/app.banread.companion.internal.CompanionDatabase/4.json`。
  - [x] 移除生产环境破坏性迁移：三个数据库统一经 `createPersistentBuilder(context, dbName)` 构建，非 `allowInMemory` 路径不再调用 `.fallbackToDestructiveMigration()`（仅内存/测试模式保留破坏性行为）。
  - [x] 修复 `AnnotationEntity` 跨书主键覆盖风险：升级为复合主键 `primaryKeys = ["workId", "noteId"]`，新增 `MIGRATION_2_3` 无损重建 `annotations` 并重索引；`DefaultReaderEngine.migrateWorkState` 改为按「时间戳 → 墓碑 → deviceId」逐条确定性合并后删除源书行，移除会触发 `SQLiteConstraintException` 的 `reassignAnnotationsWorkId`。
  - [x] 补齐级联删除与索引：
    - `LibraryDatabase` 为 `chapters` / `chapter_blocks` / `footnotes` 补充 `@ForeignKey(..., onDelete = ForeignKey.CASCADE)`，`MIGRATION_3_4` 重建三表并通过 `WHERE workId IN (SELECT workId FROM works)` 清理孤儿行；
    - `CompanionDatabase` 保留 `deleteAllForWork(workId)` 三表清理，新增 `index_companion_results_workId_isPinned_scopeKey` 与 `index_qa_threads_workId_role_scopeKey`（`MIGRATION_3_4`）；`listPinnedBlocks` 改用 `PinnedBlockResultRow` 轻量 SQL 投影，按 `scopePrefix` 索引查询且不读取 `artifactJson`。
- **验收与测试**：
  - [x] 新增 `LibraryDatabaseMigrationSafetyTest` / `ReaderDatabaseMigrationSafetyTest` / `CompanionDatabaseMigrationSafetyTest`：覆盖 v3→v4 与 v2→v3 迁移、孤儿行裁剪、外键级联、复合主键跨书隔离、`migrateWorkState` 冲突确定性合并、前缀查询 `EXPLAIN QUERY PLAN`、无破坏性迁移守卫与 schema 导出守卫。
  - [x] 通过验证命令（2026-12-03）：`./gradlew :core-model:test testDebugUnitTest :app:assembleDebug --stacktrace`（249 tests，0 failed / 0 skipped，`BUILD SUCCESSFUL`）、`./formal/reader-session/run-tlc.sh`（`Model checking completed. No error has been found.`）。

---

#### [x] `W1-3` Activity 旋转重建、跨端路由与并发稳定性修复
- **状态**：`[x] DONE` (c8abb4d, 2026-12-03) ｜ **UI 原型门禁**：无 ｜ **建议耗时**：3～4h
- **要改的文件与内容**：
  - [x] 修复旋转/后台重建丢路由与黑屏：
    - `app/src/main/kotlin/app/banread/app/MainActivity.kt:211-232` 将 `backStack`（实现 `Parcelable` 路由表）与 `companionActivated` 改用 `rememberSaveable`；在 `BookDetailScreen`/`ReflowReaderScreen` 点击跳转增加防双击去重（`MainActivity.kt:272`、`BookDetailViewModel.kt:128-131`）。
    - `app/src/main/kotlin/app/banread/app/ui/settings/SettingsScreen.kt:108-111` 的 `subPage`、`transferTab` 等改用 `rememberSaveable`。
    - `module-viz/src/main/kotlin/app/banread/viz/WebViewVizHost.kt:41, 109-121` 在 `release()` 时重置 `viewportMode`，且将 `CompanionViewModel.kt:116-134` 的 `vizHostController.attachWebView` 回调绑定从 `ViewModel.init` 移至 Compose `DisposableEffect`（Activity 重建后自动重绑，不丢跳段/全屏回调）。
    - `app/src/main/kotlin/app/banread/app/ui/reader/ReflowReaderViewModel.kt:163, 189` 与 `PdfReaderViewModel.kt:85`：检测 WebView 实例重建时强制 re-hydrate 当前位置，且 `readerEngine.open(...)` 包裹异常捕获，向 UI 暴露可读错误态而非闪退。
  - [x] 修复 PDF VLM 模型路由忽略 `defaultVisionId`：`module-companion/src/main/kotlin/app/banread/companion/internal/RoomCompanionEngine.kt:334-361` 的 `askScannedRegion` 优先选择 `isDefaultVision`（或透传 `providerId = null` 交由 `DefaultAiRuntime.kt:429-432` 自动路由视觉模型）。
  - [x] 修复任务竞争、PDF 句柄泄漏与锁缺失：
    - `app/src/main/kotlin/app/banread/app/ui/companion/CompanionTaskRegistry.kt:98-147` 与 `CompanionViewModel.kt:352-397`：`finishOrMarkFailed` 校验当前活跃 `Job` 身份，防止暂停后立即重启时旧协程误杀新任务。
    - `RoomCompanionEngine.kt:107, 218`：缓存 JSON 反序列化失败时删坏缓存并降级重生成；`forceRefresh` 时保留原有 `isPinned` 标记。
    - `module-reader/src/main/kotlin/app/banread/reader/PdfiumPageAdapter.kt:53-57, 76-91, 187-196`：`PdfRenderer(pfd)` 失败时关闭 `pfd`；`close()` 与 `navigate()` 全程受 `mutex` 保护。
    - `app/src/main/kotlin/app/banread/app/ui/pdf/PdfReaderViewModel.kt:131-158`：翻页/重绘前取消上一页未完成渲染 `Job`，并为 `PdfReaderUiState` 补 `equals`/`hashCode`（或移出裸 `ByteArray`）。
    - `module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt:306-328, 449-458, 597-626`：`saveAnnotation` 加 `mutex` 锁并在 `activeState.workId == workId` 时才调用 `rendererPort.renderDecorations`；`migrateWorkState` 事务化并同步更新 `_activeState`；`close()` 落盘切换至 `ioDispatcher`；同步跑通 TLA+ 校验。
    - 顺手清理单点 Bug：`QrScannerView.kt:88-166` 将分析线程状态改为线程安全原子变量；`SettingsScreen.kt:171-185` 单文件 `ACTION_SEND` 补充 `clipData` 授权；`MainActivity.kt:180-185` + `VolumeKeyPager.kt` 拦截 `onKeyUp` 并防长按连翻；`SettingsViewModel.kt:694` 导入字体后调用 `invalidateFontCache()`；`FoliateWebAdapter.kt:190-209, 265-276` 修复 `releaseToPool` 异步顺序并重置 `baseContext = appContext` 防 Activity 内存泄漏；`ShareCoordinator.kt:162-202` 加锁管理 LAN 服务生命周期并在 TTL 到期时清理 `activeLanSession`。
- **验收与测试**：
  - [x] 运行 `./formal/reader-session/run-tlc.sh` 全部配置通过（无违规状态）：`ReaderSession.cfg` 75 states generated / 11 distinct，`No error has been found`；`ReaderSessionCore.cfg` 5 / 2，`No error`；`ReaderSessionUnlocked.cfg` 按设计在 `SwitchGuardHoldsUntilLoad` 报违规（exit 12，负向对照）。
  - [x] 新增单元/Robolectric 测试验证：VLM 双模型路由、TaskRegistry 暂停重开竞争与快速完成不残留 running、旧 Job 无法改写重启后的槽位、`PdfiumPageAdapter` 并发开关与句柄关闭、Activity 重建后 `WebViewVizHost` 回调有效性、路由栈/双击去重与返回后重进、`DefaultReaderEngine` 批注锁与迁移、LAN 会话 TTL 清理、读者页首帧不重复 open 与重建 rehydrate、池化 WebView 延迟 retire 拦截与 Activity 上下文释放。
  - [x] 跑通 `./gradlew :core-model:test testDebugUnitTest`：exit 0，289 tests / 0 failed / 0 skipped（含 `CommentHygieneGuardTest`）；`./gradlew :app:assembleDebug` exit 0。

---

#### [x] `W1-4` 全链路安全加固（BYOK 传输 / LAN 传书 / 解压与防 OOM / WebView 隔离）
- **状态**：`[x] DONE (ba68730, 2026-12-03)` ｜ **UI 原型门禁**：无 ｜ **建议耗时**：3～4h
- **要改的文件与内容**：
  - [x] **BYOK 强制 HTTPS**：新建 `core-model/src/main/kotlin/app/banread/model/EndpointUrlPolicy.kt` 作为单一事实源（`:module-sync` 的 `SyncEndpointUrlPolicy` 委托它，保留 OkHttp `HttpUrl` 重载）；`HttpStreamingSupport.defaultClient()` 关闭 SSL 重定向并挂 `CleartextGuardProxySelector` 与 network interceptor，三条请求入口做传输校验（`ProtocolException` 不做退避重试）；`DefaultAiRuntime.saveProviderConfig/listAvailableModels/testProviderConnection/streamCompletion` 统一 `normalizeHttpBaseUrl`，内存删除快照加 10 秒 TTL（守护线程定时清除 + 逻辑时钟可注入）。`SettingsViewModel.validateByokEndpoint` 接入同一策略。
  - [x] **LAN 传书服务抗爆破与抗 DoS**：`EphemeralLanHttpServer` 改为独立 accept 线程 + 有界工作线程池 + `Semaphore` 并发上限（超限 503）；PIN 校验用 `MessageDigest.isEqual`，连续错 8 次锁定并销毁会话（401→429 + `isActive=false`）；请求头超 16KB 回 431；非法 `%` query 回 400；`PairingUriParser.parseQueryParams` 包装 `URLDecoder` 异常为用户可读失败。
  - [x] **Zip 炸弹与 HTTP/内存 OOM 防护**：`safeUnpackZip` 增加条目数 / 单条目 / 总解压字节上限并按实际读取计数；`parseEpub` 复用 `readBoundedBytes` 限制元数据、章节、单图 / 总图 / 图片数（图片读取按剩余总预算收紧）；MOBI/EXTH 偏移与长度全部改 `Long` 运算、拒绝负 `mobiHeaderLen` 并限次；`ShardRedLineGuard` 新增 `readBoundedBytes` / `copyStreamBounded`，接入 WebDAV / S3-R2 / `ShareCoordinator`（manifest 与 companion 2 MiB、R2 book 64 MiB、离线包 256 MiB）；R2 调用改走 `followRedirects(false)` 专用客户端并显式拒绝 3xx。
  - [x] **WebView 纵深防御**：`FoliateWebAdapter` 设 `MIXED_CONTENT_NEVER_ALLOW`、禁 file/universal 访问，`shouldOverrideUrlLoading` 只放行 asset host，`shouldInterceptRequest` 对外部资源回 403、blob/data 放行；`reader_host.html` CSP 移除 `script-src 'unsafe-inline'` 并加 `object-src`/`base-uri`（保留 `style-src 'unsafe-inline'` 供 foliate 动态注入样式）；`reader_bridge.js` 用 `escapeCssValue`（`CSS.escape` + fallback）拼接选择器；`mobile_viz_host.html` 补离线 CSP。
- **验收与测试**：
  - [x] 新增 `EndpointUrlPolicyTest`、`W14AiSecurityTest`、`W14SyncAndLanSecurityTest`、`W14ArchiveAndMobiSecurityTest`、`W14WebViewSecurityTest`、`W14VizCspSecurityTest`，并在 `SettingsViewModelTest` 追加 BYOK 端点用例：公网 HTTP 被拒、本机/内网明文放行、302 降级被拦、10 秒快照过期、LAN 错 PIN 锁定与 431/400/503、Zip/EPUB/MOBI 边界、2 MiB 流提前截断、R2 302 SSRF、WebView 外链与 CSP。
  - [x] `JAVA_HOME=/home/shike/.local/share/jdks/temurin-21 ANDROID_HOME=/home/shike/Android/Sdk ./gradlew :core-model:test testDebugUnitTest --stacktrace` exit 0，336 tests / 0 failed / 0 skipped（含 `CommentHygieneGuardTest`）；`./gradlew :app:assembleDebug --stacktrace` exit 0。

---

#### [x] `W1-5` CI 门禁与构建基建纠偏
- **状态**：`[x] DONE (051e31f, 2026-12-03)` ｜ **UI 原型门禁**：无 ｜ **建议耗时**：1～2h
- **要改的文件与内容**：
  - [x] 修复 CI 漏跑问题：`.github/workflows/ci.yml:54` 改为执行 `./gradlew :core-model:test testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --stacktrace`（并一并清理既有 `:app:lintDebug` 基线 3 处错误：`AndroidManifest.xml:49 AppLinkUrlError`、`BookshelfScreen.kt:496` 与 `MainActivity.kt:223` 的 `ProduceStateDoesNotAssignValue`）；补充 `actions/setup-node` 与独立 TLA+ 校验 job（`formal/reader-session/run-tlc.sh` 下载增加 SHA-256 校验）。
  - [x] 修复 Release 静默签名回退与版本隔离：`app/build.gradle.kts:5, 45-58` 移除未使用的 `kotlin.serialization` 插件，Release 未提供签名凭据时默认 fail-closed（仅在显式传 `-Pbanread.allowUnsignedRelease=true` 供 CI R8 验证时允许无正式签名构建）；`debug` buildType 增加 `applicationIdSuffix = ".debug"` 与 `versionNameSuffix = "-debug"` 支持真机双装。
  - [x] 开启构建加速与清理重复依赖：`gradle.properties` 开启 `org.gradle.caching=true`、`org.gradle.parallel=true`、`org.gradle.configuration-cache=true`；清理 `module-reader`/`module-sync`/`module-viz` 中冗余的 `kotlinx-serialization-json` 声明。
- **验收与测试**：
  - [x] 本地运行 `JAVA_HOME=/home/shike/.local/share/jdks/temurin-21 ANDROID_HOME=/home/shike/Android/Sdk ./gradlew :core-model:test testDebugUnitTest :app:lintDebug :app:assembleRelease -Pbanread.allowUnsignedRelease=true` 全通过，确认 R8 `proguard-rules.pro` 无误杀。
  - [x] 实跑结果（2026-12-03）：fail-closed `:app:assembleRelease` 无签名时 exit 1（`verifyReleaseSigningConfig`）；`testDebugUnitTest`+`lintDebug`+`assembleDebug` exit 0（app 110 / core-model 23 / reader 47 / library 42 / sync 23 / viz 19 / companion 17 / ai 19 tests，0 failed / 0 skipped，`lint-results-debug.txt` 0 errors）；完整 CI 门禁带 `-Pbanread.allowUnsignedRelease=true` 连跑两次 exit 0（`Configuration cache entry stored` → `reused`）；debug `applicationId=app.banread.app.debug` / `versionName=0.1.0-debug`，release `app.banread.app` / `0.1.0` / `app-release-unsigned.apk` 且无 `META-INF/*.RSA|DSA|EC`；TLA+ `ReaderSessionCore.cfg`/`ReaderSession.cfg` exit 0、`ReaderSessionUnlocked.cfg` exit 12 `is violated`；篡改缓存 jar 被 SHA-256 拒绝（exit 1），删除后真实下载 v1.8.0 校验通过。

---

### Wave 2：🎨 先过静态原型 → 核心阅读器、PDF、伴读与书架闭环

#### [x] `W2-0` 🎨 Wave 2 静态 HTML 交互原型设计与评审（门禁节点）
- **状态**：`[x] DONE (静态原型已确认, 2026-12-03)` ｜ **UI 原型门禁**：🎨 **原型本身** ｜ **建议耗时**：2～3h ｜ **依赖**：Wave 1 建议完成
- **交付物要求**：
  - [x] 在 `artifacts/prototypes/wave2/` 生成自包含静态 HTML 原型（覆第 3 节 **单元 1～5**：书架、详情页、流式阅读器与面板、PDF 阅读器、伴读抽屉），提供主题切换器（**暖纸 / 夜墨 / 墨水屏**）以及**横屏 / 空态 / 错误态**切换预览。
  - [x] 逐项对照第 3.0～3.5 节确认所有新增按钮、文案、信息层级与色彩对比度，**经用户确认通过后再进入 `W2-1`～`W2-5`**。

---

#### [x] `W2-1` 全局视觉对比度、全面屏 Insets、触控热区与错误/加载基建
- **状态**：`[x] DONE (8f3e61f, 2026-12-04)` ｜ **UI 原型门禁**：依赖 `W2-0` ｜ **建议耗时**：2～3h
- **要改的文件与内容**：
  - [x] `BanReadTheme.kt` 新增 `onAccent`/`onPine`/`onDanger`/`onIndigo` 与 `contrastOnColor()`，`colorScheme` 统一接入；全量替换按钮/FAB/药丸/徽章的 `Color.White`（二维码静区与相机蒙层按设计保留）；`VizThemeTokens.kt` 与 `mobile_viz_host.css` 五套主题新增同样 4 个令牌及 `--teal`/`--earth`/`--camp-zone-bg`/`--zoom-hint-bg`/`--zoom-hint-fg`，修复 `.spatial-zoom-hint` 暗底暗字（1.2:1）与 `.role-*`、`.zoom-btn`、`.regime-threshold-pin` 硬编码；`diagram_renderer.js` 仅替换硬编码色为 `var(--earth)`/`var(--teal)`；对齐 `ReaderModels.kt` 的 `AMOLED_BLACK.accentHex=#DF745D`、`SEPIA_WARM.foregroundHex=#181817`。
  - [x] `imePadding()` 补齐 `TransferHubScreen`/`CloudSyncPage`/`DesktopConnectionPages`/`ByokEditorDialog`/阅读器与 PDF 输入弹窗；`ByokEditorDialog` 改用 `OnGlobalLayoutListener` 读取 `getWindowVisibleDisplayFrame` 计算 IME 高度（Compose 对话框内 `WindowInsets.ime` 返回 0 的已知问题），键盘弹出时 `取消/保存` 完整可见；顶/底栏与全屏视图统一 `.windowInsetsPadding(WindowInsets.displayCutout.only(Horizontal))`；新增 `Modifier.banReadCenteredContent(maxWidth = 640.dp)`；移除 `BookDetailScreen` 重复 `navigationBarsPadding()`。
  - [x] 所有 `IconButton`/色点/步进按钮恢复 44～48dp 热区（高亮色点 44dp 外层 + 32dp 视觉圆 + 中文 `contentDescription`）；`BanReadTopBar`/`BanReadBottomNav`/`CompactActionButton`/`SingleLinePill`/`SearchBarField`/`TypoSliderRow`/追问输入框改用 `defaultMinSize` 防大字号截断；`ReaderCssGenerator` 新增 `systemFontScale`（钳制 0.8～2.0，最终字号 12～56px）、`DefaultReaderEngine.applySystemFontScale()` 重推样式、`FoliateWebAdapter` 固定 `textZoom = 100`、`ReflowReaderScreen` 随 `LocalConfiguration.fontScale` 实时同步。
  - [x] 新增 `values-night/themes.xml`、`Theme.BanRead.Starting` + `ic_splash_seal.xml` 与 AndroidX SplashScreen（`installSplashScreen()` 先于 `super.onCreate`）；三处纯色等待页替换为 `BanReadWarmupPlaceholder()`（印章 + 伴读 + 正在准备书库）；主路由套 `AnimatedContent`（墨水屏零动画，其余 `palette.tweenSpec()` 淡入淡出，`contentKey` 按 `workId` 稳定）。
  - [x] `ui/common/UserFacingErrors.kt` 覆盖全部 `AppFailure` 与 `No LLM provider configured`/`UnknownHostException`/`SocketTimeoutException`/`ConnectException`/`SSLException`/`FileNotFoundException`/`SecurityException`，`ui/settings/UserFacingErrors.kt` 保留为薄转发层；书库/详情/阅读器/PDF/伴读/设置全部消除裸露 `err.message` 与 `failure.toString()`；新增 `BanReadIcons` 16 个描边矢量图标替换冲突 Unicode 并补齐 `Role.Tab`/`Role.Button`/`selected` 语义与图标 `contentDescription = null`。
- **验收与测试**：
  - [x] 新增 `W21ThemeAndA11yGuardTest`（5 套主题 `onAccent/onPine/onDanger/onIndigo` WCAG AA ≥ 4.5:1、`values`/`values-night` 与 Manifest 断言、16 个矢量图标非空）、`W21VizCssContrastTest`（CSS/JS 令牌与 `.spatial-zoom-hint` 静态守卫）、`ReaderCssGenerator` fontScale 用例（1.0→18.0px、1.3→23.4px、0.85→15.3px、0.5→14.4px、3.0→36.0px、NaN→18.0px）与 `UserFacingErrorsTest` 新增未配置模型映射用例，全仓 354 tests / 0 failed / 0 skipped。
  - [x] Round-2 补齐：`DefaultReaderEngineFontScaleTest`（`applySystemFontScale(1.3f)` 重推 `font-size: 23.4px !important`，`1.302f` 不重复重推；`3f`→36.0px、`0.1f`→14.4px 钳制）、`W21ThemeAndA11yGuardTest` 新增 `resolveAppFile()` 与 Compose/WebView/Viz 三方色板一致性（`#DF745D`、`#181817`）、`UserFacingErrorsTest` 新增 6 类网络/文件异常中文化且不泄露类名用例。
  - [x] 实跑结果（2026-12-03）：`JAVA_HOME=…temurin-21 ANDROID_HOME=…/Android/Sdk ./gradlew :core-model:test testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease -Pbanread.allowUnsignedRelease=true` exit 0（app 115 / core-model 31 / ai 27 / companion 17 / library 48 / reader 54 / sync 35 / viz 23，`lint-results-debug.txt` 0 errors / 58 warnings）；无签名 `:app:assembleRelease` 在 `:app:verifyReleaseSigningConfig` fail-closed exit 1；TLA+ `ReaderSessionCore.cfg`/`ReaderSession.cfg` exit 0、`ReaderSessionUnlocked.cfg` exit 12 `is violated`；模拟器三主题实测（run `artifacts/verify-banread/20261203T144423Z`）书架/详情/阅读器/伴读/设置 + BYOK 键盘态截图核验：暗色药丸与「在读」徽章无白字隐形、BYOK `取消/保存` 位于键盘上方。说明：本机模拟器 WebView 正文（含 `origin/main` 基线对照）不渲染文字，属既有环境问题，非本 PR 回归。
  - [x] Round-2 实跑结果（2026-12-04）：新增 `BanReadCenteredLazyColumn` 与纵向滚动页居中后，书籍详情、设置主页/模型子页、云同步、桌面连接四页与传书中心全部内容及底部操作栏限制 640dp 居中，`CloudSyncPage` 重复 `.imePadding()` 已移除；`ByokEditorDialog` 改用 `ViewCompat.getRootWindowInsets` 判断 IME 可见性并用 `getWindowVisibleDisplayFrame` 换算窗口遮挡高度，去掉 `+28.dp`，未弹键盘时不再误判；`ReflowReaderScreen` 伴读 FAB 与划词芯片补回 `Sparkles` 矢量图标、`PdfReaderScreen` 发送图问补图标、`BanReadIcons.GraphNodes` 改为三节点圆弧图、桌面连接 `✓ 全选` 改为 `SingleLinePill` + `Icons.Filled.Check`。复跑全量门禁 exit 0（app 117 / core-model 31 / ai 27 / companion 17 / library 48 / reader 56 / sync 35 / viz 23，合计 354 tests 0 failed / 0 skipped，`lint-results-debug.txt` 0 errors / 58 warnings）；`./gradlew :app:assembleRelease` 仍在 `:app:verifyReleaseSigningConfig` fail-closed exit 1；TLA+ 三配置结果不变（Core/Session exit 0、Unlocked exit 12 `is violated`，states 与 TTrace 已清理）；模拟器实测 run `artifacts/verify-banread/20261204T012405Z`：`r2-byok-idle-night.png`（夜墨未弹键盘弹窗自然包裹居中）、`r2-byok-ime-night.png`（键盘弹出后 `取消/保存` 完整位于键盘上方）、`r2-reader-night.png`（伴读 FAB 显示矢量火花图标）、`r2-companion-night.png`（因果反馈回路图三节点图标清晰）。
  - [x] 合并 `origin/main`（`d79ca41`，含 PR #33 `W2-3`）后复测（2026-12-04）：冲突仅落在 `PdfReaderScreen.kt` 与 `PdfReaderViewModel.kt`，以 `origin/main` 的 W2-3 实现为基准并叠加本项改造（`框选图问`/`自动裁白边`/`夜间反色` 补 `selected` 与矢量图标、`发送图问` 火花图标、`ScannedCropPromptDialog` 补 `.imePadding()`、PDF 重排提示改走 `userFacingErrorText`）；全量门禁 exit 0，350＋W2-3 新增测试全部通过、`lint-results-debug.txt` 0 errors，Release 仍 fail-closed，TLA+ 三配置结果不变。

---

#### [x] `W2-2` 流式阅读器体验完整闭环
- **状态**：`[x] DONE (3fa4469 + Round-2 95a909b + Round-3 d9eefdb, 合入 main b7239a3, 2026-12-04)` ｜ **UI 原型门禁**：依赖 `W2-0` ｜ **建议耗时**：4～5h ｜ **依赖**：`W2-0`, `W2-1`, `W1-2`
- **Round-2 门禁**：`node --check reader_bridge.js` 通过；`./gradlew :core-model:test testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease -Pbanread.allowUnsignedRelease=true` BUILD SUCCESSFUL（379 tests / 0 failed / 0 skipped，lint 0 errors / 54 warnings）；`run-tlc.sh ReaderSessionCore.cfg` 与 `ReaderSession.cfg` 均 `No error has been found.`
- **Round-3 门禁**：修复真机白屏（subframe `blob:` 章节 iframe 放行）、书签 `null == null` 误碰撞、搜索面板 IME 坍塌、底部面板裁切/滑块配色/Snackbar 遮挡、24dp 关闭钮与开关无障碍（`d9eefdb`）；合入 `origin/main` 的 W2-3（`b7239a3`，解决 `SurfaceControllers`/`TestFakes`/计划文档 3 处冲突后）。`./gradlew :core-model:test testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease -Pbanread.allowUnsignedRelease=true` BUILD SUCCESSFUL（418 tests / 0 failed / 0 skipped，含 `W14WebViewSecurityTest` 6 项、`W22ReaderEngineAndBridgeTest` 7 项、`W22ReflowReaderLoopTest` 17 项，lint 0 errors / 54 warnings，debug 与 R8 unsigned release APK 均产出）；TLA+ 两 cfg 均 `No error has been found.`（5 / 75 states）；PR #32 CI run 47245219711 两项检查全 pass。
- **要改的文件与内容**：
  - [x] **书签与批注全生命周期**：
    - `ReaderDatabase.kt` 扩充书签支持（或扩展 `AnnotationEntity` 类型），`DefaultReaderEngine.kt:361-431` 向 UI 暴露 `listNoteLogEntries` / `deleteAnnotation` / 更新笔记接口。
    - `ReflowReaderScreen.kt` 接通高亮样式切换（背景 / `SOLID:` 下划线 / `WAVY:` 波浪线）、`✦ 翻译` 与复制 Toast、点击已有高亮弹出编辑/改色/删笔记浮条，以及 Markdown 批注导出。
  - [x] **书内全文搜索**：在 `LibraryVault` / `ReaderEngine` / `FoliateWebAdapter` 暴露基于 `foliate-js` `view.search()`（辅以 L1 语义块检索兜底）的书内关键词搜索，点击结果高亮跳段。
  - [x] **HUD、内置目录抽屉与交互修复**：
    - 落地 `ReaderSheet.TOC` 三合一抽屉（目录 / 批注 / 书签），点「目录」不再退出阅读器销毁 WebView。
    - 实现沉浸极简页眉/页脚（章节、书签印记、百分比、剩余阅读时间、`✦ 伴读` 轻量胶囊）并回收底部 `64.dp` 冗余边距；HUD 底栏补齐上一章/进度滑块/下一章。
    - 移除 `ReflowReaderScreen.kt:813, 854-856` 的 `120ms` 翻页延迟，改由 JS 侧统一仲裁浮层点击与普通热区翻页；`VERTICAL_SCROLL` 模式下关闭边缘点击翻页。
    - 新增 `FLAG_KEEP_SCREEN_ON` 屏幕常亮开关、暴露 `TextAlignment`（左对齐 / 两端对齐）、`TypographySheet` 支持横屏滚动、`ThemeSheet` 简化并加「跟随系统深色」、`MoreSheet` 托条支持下拉关闭、内置字体列表按拍板 #2 改为诚实系统字族、`FootnotePopoverCard` 支持滚动、增加加载骨架与错误重试态。
- **验收与测试**：
  - [x] 更新 `ReflowTapZoneAndPoolTest.kt` 验证零延迟热区翻页与滚屏模式不误翻；新增书签/批注改删/书内搜索测试；跑通 `./gradlew :core-model:test testDebugUnitTest`。

---

#### [x] `W2-3` PDF 阅读器体验追平与导入/识别修复
- **状态**：`[x] DONE (96de11e, 2026-12-03)` ｜ **UI 原型门禁**：依赖 `W2-0` ｜ **建议耗时**：3～4h ｜ **依赖**：`W2-0`, `W2-1`, `W1-3`
- **要改的文件与内容**：
  - [x] **真实渲染 adapter 已算出的视图能力**：`PdfReaderScreen.kt:234-340` 真实应用 `RenderedPdfPage.contentBox`（自动裁白边）、`invertColors`（暗色/夜墨/纯黑反色 `ColorMatrix` 滤镜）以及 `overlays` 批注/高亮绘制，并优化高倍率缩放时重绘清晰度。
  - [x] **沉浸 HUD 与手势修复**：替换三层常驻栏为点击切换沉浸 HUD，新增页码拖动滑块、点击页码直达跳转弹窗、书签、主题/夜间切换、左右滑动/点击翻页；修复横屏宽高比适配与 `panX`/`panY` 边界夹紧。
  - [x] **按拍板 #3 处理重排按钮与增强图问**：仅当 `WorkSummary.supportedModes` 真实包含 `REFLOWABLE` 时显示「切换流式重排」，纯本地 PDF 隐藏；框选图问 Sheet 补齐多轮追问、复制与存为本书笔记；渲染失败显示错误态与重试按钮。
  - [x] **PDF 导入与详情打通**：`MainActivity.kt:324-327` 不再跳过详情页；`BookshelfViewModel.kt:88-109` 透传 SAF `DISPLAY_NAME` 解决 PDF 标题变成 `msf%3A...` 的问题；改进 `LocalBookInspector.kt:1220-1236` `probeIsScannedPdf()`（借助 `PdfRenderer`/流解析替代仅扫前 2MB ASCII）。
- **验收与测试**：
  - [x] 新增 `PdfReaderViewModel` / `PdfiumPageAdapter` / 导入标题与扫描版识别测试；真机/模拟器核验夜间反色与自动裁白边截图；跑通 `./gradlew :core-model:test testDebugUnitTest`。
    - 实测（2026-12-03, f0db736）：`./gradlew :core-model:test testDebugUnitTest` 378 tests / 0 failed / 0 skipped（含 CommentHygieneGuardTest、PdfReaderW23Test、PdfImportAndScanDetectionTest、PdfiumPageAdapterTest）；`:app:lintDebug` 0 errors；`:app:assembleDebug` 与 `:app:assembleRelease -Pbanread.allowUnsignedRelease=true` 均通过；模拟器 `banread-verify` 实测导入 `w23-verify-sample.pdf` 标题为 `w23-verify-sample`、纯 PDF 进入详情页、裁白边/夜间反色/跳页/书签截图留证，`annotations` 写入 `BOOKMARK`、`reading_progress` 推进到 `PDF_FIXED` 第 2 页。

---

#### [x] `W2-4` AI 伴读体验完整闭环与死代码清理
- **状态**：`[x] DONE (6b26d95, 2026-12-04; round-2 ff8e624, 2026-12-04)` ｜ **UI 原型门禁**：依赖 `W2-0` ｜ **建议耗时**：4～5h ｜ **依赖**：`W2-0`, `W2-1`, `W1-3`
- **要改的文件与内容**：
  - [x] **修复渲染与状态显示**：
    - `CompanionSheet.kt:1068-1150` 修复 `ExtensionDossier` 双倍重复渲染，接通 `extension_checklist` 勾选持久化与 `extraFields`（含 `work_ref` / `stance` / `method_type` / `bias_tag` / `bias_type` / `era_region`）及 `[原文]` / `[补充]` 来源徽标展示。
    - 打开阅读器即加载当前章 `pinnedBlocks`（解除对 `companionActivated` 懒加载的依赖），并在打开伴读时预读 Room `companion_results` 点亮已就绪绿点。
    - 展示 `CachedHit.isStale` 刷新提示条、消费并显示 `toastMessage`。
  - [x] **按拍板 #6 重构 `method_audit` 与 `compare_context` 为纯本机 LLM 知识对照框架**：
    - `core-model/src/main/resources/profiles.generated.json` 与 `app/src/main/assets/profiles.generated.json`：将 `compare_context`、`method_audit` 的 `cross_search` 改为 `false` 并更新 `hint`。
    - `module-companion/.../PromptCatalog.kt` & `BlueprintAuditor.kt`：升级两个工具的三分区提示词与 `extraFields` 审计（`work_ref` / `stance` / `method_type` / `bias_tag` / `bias_type` / `era_region`），强制区分 `[原文]` 与 `[补充]`，允许 LLM 调动自身学术知识对照其他著作但严禁杜撰外部页码或伪造逐字原话。
    - `RoomCompanionEngine.kt`、`CompanionViewModel.kt`、`CompanionSheet.kt`：移除 `isCrossSearchTool` / `queryCrossBookHits` / `DesktopConnectionRequired` 拦截、锁定角标与离线错误卡（保留设置页桌面配对与拉书功能）。
  - [x] **追问、缓存管理、Token 与导出**：
    - `CompanionViewModel.kt` 回读 `qa_threads` 持久历史、按章节隔离当前对话、支持新开/切换对话、追问自动附带当前浏览图谱/档案摘要上下文、支持取消流式回答、动态切换输入框 placeholder、支持回答复制与存为笔记。
    - 接通 `estimateTokenCost` 预估 + 等待耗时计时器，在 `ProviderAdapters.kt` 尽量解析 SSE 真实 `usage` 并持久化；开放产物「置顶防清理」按钮；查通桌面导入的 `note:*` 置顶笔记；增加图谱导出 PNG 与文本导出 Markdown。
  - [x] **抽屉手势与 WebView 修复**：去掉 `CompanionSheet.kt:135-139` 拖拽期 `animateDpAsState` 滞后、支持从 `PEEK` 下滑关闭、对齐档位比例与文案；修复 `mobile_viz_host.js:473` 容器高度只涨不缩 bug 并设内嵌最大高度上限。
  - [x] **按拍板 #1 清理全书伴读残留**：清理无 UI 入口的 `ToolScope.FullBook` 与 L2 `chapter_digests` 死逻辑（确认保留导出兼容或平滑忽略旧表），并同步更新 `GLOSSARY.md`、`README.md` 与 ADR 文档（包括已移除的防剧透文档漂移）。
- **验收与测试**：
  - [x] 更新 `ProfileRegistryTest`、`CompanionEngineContractTest`、`CompanionAndPdfViewModelTest`、`CompanionConcurrencyTest`，以纯本机 LLM 知识对照三分区框架契约替代旧 `DesktopConnectionRequired` 拦截测试，并验证 Dossier 无重复渲染、checklist 持久化、重启回读 Q&A、切章隔离、缓存预读绿点、Pin/Stale/Token；跑通 `./gradlew :core-model:test testDebugUnitTest`。
  - 实测（2026-12-04, 6b26d95）：`node --check module-viz/src/main/assets/viz/mobile_viz_host.js` 通过；`./gradlew :core-model:test testDebugUnitTest` 443 tests / 0 failed / 0 skipped（新增 `W24CompanionLoopTest` 7 条、`AiRuntimeContractTest` 4 条真实 usage 用例、迁移 v3→v5 与 sections+items 单次渲染守卫）；`:app:lintDebug` 0 errors / 58 warnings，`:app:assembleDebug`、`:app:assembleRelease -Pbanread.allowUnsignedRelease=true` 均通过，裸 `:app:assembleRelease` 在 `:app:verifyReleaseSigningConfig` 按预期失败；模拟器 `banread-verify` 实测退出 `chapter_digests`（schema v5）、进书未开抽屉即见段落钉住 chip、Room 预读两枚绿点、`method_audit` 三分区各渲染一次且 `研究方法/识别局限/对照著作` `extraFields` 与 `[原文]`/`[补充]` 齐全、无桌面网关错误卡、置顶 Toast 与 SQLite `isPinned=1`、`存为笔记` 写入 `annotations`(`YELLOW`)、清单勾选持久化 `"checked":true`、`chapter_map` 过期提示条与 WebView 高度 460dp 上限、`历史对话 (2)` 仅含第 1 章线程并可切换/新开、SLATE_NIGHT 对比度正常且从 `PEEK` 下滑直接关闭抽屉（7 张截图留证 `artifacts/verify-banread/20261204T035635Z/`）。
  - 实测（2026-12-04, round-2 ff8e624）：按独立审计修复图谱 PNG 导出（真实滚动容器 `shellEl`、CSS→物理像素换算、正向平铺、2s 超时与 Bitmap 回收、分享 chooser 异常兜底）、绿点缓存秒开与作用域隔离、切章/换线程取消在途追问、`estimateTokenCost` 竞态保护、桌面旁批完整 Markdown 与 `[B03]` 跳段、`PEEK` 后台与 32dp 上下文胶囊、`GLOSSARY.md` 标题；`node --check` 通过，`./gradlew :core-model:test testDebugUnitTest` 450 tests / 0 failed / 0 skipped（新增 `WebViewVizHostTest` 3 条导出几何用例与 `W24CompanionLoopTest` 4 条），`:app:lintDebug` 0 errors / 58 warnings，`:app:assembleDebug` 与 `-Pbanread.allowUnsignedRelease=true` 的 `:app:assembleRelease` 通过、裸 release 仍在 `:app:verifyReleaseSigningConfig` 按预期失败；模拟器 `banread-verify` 实测打开抽屉即自动加载已缓存 `chapter_map`（含过期快照提示条与 260 tokens，零 LLM 请求）、桌面同步旁批展示完整正文与可点击 `↗ B03` 胶囊并跳转到正文 B03 段（截图 `artifacts/verify-banread/20261204T102004Z/r2-01-green-dot-instant.png`、`r2-02-desktop-note-full.png`）。

---

#### [x] `W2-5` 书架、书籍详情与多格式导入升级
- **状态**：`[x] DONE (d75867f + round-2 5fb2a01 + 4ebda0f + round-3 1dfbc77 + round-3b bcdd743, 2026-12-05)` ｜ **UI 原型门禁**：依赖 `W2-0` ｜ **建议耗时**：3～4h ｜ **依赖**：`W2-0`, `W2-1`, `W1-1`
- **要改的文件与内容**：
  - [x] **书架升级**：支持 `OpenMultipleDocuments` 批量导入；`WorkSummary` 联查阅读进度实现排序（最近阅读/导入/书名/进度）、状态筛选、书卡进度条、长按菜单、批量操作模式、重复导入精确提示、编辑书名/作者/封面。
  - [x] **详情页升级**：落地 `目录 / 批注与书签 / 伴读归档` 三 Tab 排版（展示桌面 `note:*` 笔记、导出 Markdown 笔记、编辑元数据、单书缓存清理）。
  - [x] **补齐 MOBI/AZW3 与 TXT/Markdown 及系统打开入口**：
    - `LocalBookInspector.kt` & `RoomLibraryVault.kt` 对 MOBI/AZW3（尤其是 HuffCDIC 压缩）接入或桥接 `foliate-bundle.js` 已内置的 `MOBI` 解析能力提取完整分章、图片与封面，淘汰「1 段仅标题空壳」与粗暴剥标签单章降级；
    - 新增 `.txt` / `.md` 本地导入解析（智能按章切分并编译标准 XHTML）；
    - `AndroidManifest.xml` 注册标准电子书 MIME/扩展名的 `ACTION_VIEW` 导入入口，修复 `MainActivity.kt` 中 `ACTION_SEND` 区分「电子书导入」与「`.bcnote`/`.bcshare` 伴读分享接收」。
- **验收与测试**：
  - [x] 新增测试覆盖：MOBI/TXT/MD 导入与分章、重复导入提示、元数据更新、书架排序筛选、`ACTION_VIEW`/`ACTION_SEND` 路由分流；跑通 `./gradlew :core-model:test testDebugUnitTest`。
- **实测摘要**：round-1 `d75867f`（435 tests，52 项布局/导入验收）；round-2 审计修复 `5fb2a01` + `4ebda0f`（497 tests）；round-3 L1 修复 `1dfbc77` 与 round-3b 微调 `bcdd743`：`BookshelfViewModel`/`SettingsViewModel` 注入 `ioDispatcher`（消除单测 `Dispatchers.IO` 竞态）且 `overrideWorkProfile` 加 `finally` 清理弹窗；`EditBookMetadataDialog` 增加 `resolveClothPreviewInks`（含 `#A87A3E` 在内主辅文字合成对比度均 `>= 4.5:1`），`W21ThemeAndA11yGuardTest` 改用 `compositeOver` 校全 5 套 `paperDeep` + 8 种默认书脊色；强化 `W25MobiAndTextImportTest`（NCX `headingLevel=1` 子节点、`bad.txt`/`.md` 落盘后 `deleteWorkFilesOnDisk` 回滚、EPUB v4→v5 `works.parserVersion == 5`）；调整 `MainActivity` `LaunchedEffect` 顺序、细节页 `refresh()` snackbar 与 `totalPdfPages == 0` 文案、`quoteTagAttributes` 仅在 `/>` 时止步及清理未用 import；`./gradlew --no-daemon :core-model:test testDebugUnitTest --rerun --stacktrace` → **517 tests / 0 failed / 0 skipped**（app 193、ai 31、companion 28、library 93、reader 73、sync 35、viz 26、core-model 38）且 `W25BookshelfDetailAndIntentTest --rerun` 连续 3 次 100% 通过；`:app:lintDebug` 0 errors / 58 warnings；Debug、unsigned Release（`-Pbanread.allowUnsignedRelease=true`）与 R8 通过，裸 `:app:assembleRelease` 在 `:app:verifyReleaseSigningConfig` 按预期 fail-closed（exit 1）；`run-tlc.sh` 通过（75/11 states，0 errors）；模拟器（`banread-verify`）run `artifacts/verify-banread/20261204T162200Z/`（KF8 详情、三主题弹窗、伴读档案跳 `B02` 与 `↩ 返回伴读图谱`）与 `artifacts/verify-banread/20261205T025004Z/`（`r3b-metadata-cloth-default.png` 书脊对比度、`r3b-settings-no-hijack.png` 真实设置主页无劫持）。

---

### Wave 3：🎨 先过静态原型 → 设置/同步/传书体验升级 + 架构与性能根治

#### [ ] `W3-0` 🎨 Wave 3 静态 HTML 交互原型设计与评审（门禁节点）
- **状态**：`[ ] TODO` ｜ **UI 原型门禁**：🎨 **原型本身** ｜ **建议耗时**：2h ｜ **依赖**：`W2-0`
- **交付物要求**：
  - [ ] 在 `artifacts/prototypes/wave3/` 生成静态 HTML 交互原型（覆盖第 3 节 **单元 6～8**：设置主屏/BYOK 全屏子页/字体管理/存储清理、桌面连接与云端同步、传书中心），支持 **暖纸 / 夜墨 / 墨水屏** 切换及重要状态切换。
  - [ ] **经用户确认通过后再进入 `W3-1`**（`W3-2`、`W3-3`、`W3-4` 纯后端/性能切片可不阻塞并行或先行推进）。

---

#### [ ] `W3-1` 设置中心、字体/存储管理、桌面/云端同步与传书中心 UI 落地
- **状态**：`[ ] TODO` ｜ **UI 原型门禁**：依赖 `W3-0` ｜ **建议耗时**：3～4h ｜ **依赖**：`W3-0`, `W2-1`
- **要改的文件与内容**：
  - [ ] **设置与子页**：将 `ByokEditorDialog.kt` 迁移为全屏子页 `MODEL_EDITOR`；模型列表右滑改为 `EndToStart`；新增 `FONTS` 子页（结合 `FontManager` 实现字样预览、按族名/指纹去重、删除）；新增 `STORAGE` 子页（统计并安全清理各类缓存）；设置主屏支持编辑本机设备名称。
  - [ ] **桌面连接与云端同步**：增加 `--mobile-bind` 指引与独立/协同模式说明；扫码清理假按钮并补相机永久拒绝跳转系统设置；队列为空禁用一键入架；目录已入库支持更新伴读缓存；解除配对与关闭云同步加二次确认对话框；云同步新增独立「测试连接」、可点击 `待重试` 详情弹窗（区分 401/403 与网络错误）、Alist 桥接说明。
  - [ ] **传书中心（按拍板 #4）**：整理为「局域网直传 + 离线资料包」主通道（自定义 R2 中继 URL 配置后才点亮第 3 通道）；统一 `ContentScopeChips` 位置并真实控制打包范围；接收端开关支持恢复 `bundle.progress`；`ManualReceiveOverlay` 补 `imePadding()` 与 `BackHandler`；去除尾部分割线。
- **验收与测试**：
  - [ ] 扩展 `SettingsViewModelTest` 与 `SettingsSyncAndShareViewModelTest` 验证字体去重删改、存储清理、云同步测试连接、接收端导入阅读进度、`R2` 按配置显隐；跑通 `./gradlew :core-model:test testDebugUnitTest`。

---

#### [ ] `W3-2` 统一单 `ReaderEngine` 与写后自动同步闭环
- **状态**：`[ ] TODO` ｜ **UI 原型门禁**：无 ｜ **建议耗时**：3～4h ｜ **依赖**：`W1-2`, `W1-3`, `W2-3`
- **要改的文件与内容**：
  - [ ] **消除双引擎分脑**：在 `BanReadAppContainer.kt` 与 `DefaultReaderEngine.kt` 将 `reflowReaderEngine` 与 `pdfReaderEngine` 收敛为单一 `ReaderEngine` 实例（内部按书籍当前活跃模式路由 `FoliateWebAdapter` 或 `PdfiumPageAdapter`），让 `DefaultSyncCoordinator` 与 `BookDetailViewModel` 对 PDF 的进度落盘、笔记合并与重绘 100% 透明一致。
  - [ ] **同步更新 TLA+ 模型**：如引擎状态机签名/并发结构变化，更新 `formal/reader-session/ReaderSession.tla` 并跑通 `run-tlc.sh`。
  - [ ] **自动同步与重试收敛**：在进度防抖落盘完成、高亮/笔记/书签增删、以及退出阅读器时调用 `syncCoordinator.scheduleWorkSync(workId)`；修复 `SyncPendingWorker.kt:45, 65-70` 改为 `ExistingWorkPolicy.APPEND_OR_REPLACE`、限制最大重试次数，并对 HTTP 401/403 标为认证错误不再死循环重试。
- **验收与测试**：
  - [ ] 跑通 `./formal/reader-session/run-tlc.sh`；新增测试覆盖 PDF 同步合并、写批注后入队同步、401 鉴权失败不无限重试。

---

#### [ ] `W3-3` LLM 流式可靠性、主线程解耦与防 OOM 性能优化
- **状态**：`[ ] TODO` ｜ **UI 原型门禁**：无 ｜ **建议耗时**：4～5h ｜ **依赖**：`W1-4`
- **要改的文件与内容**：
  - [ ] **LLM 流式高可靠**：`HttpStreamingSupport.kt:84-89, 139-371` 改用无背压丢失的通道（`Channel.UNLIMITED`）确保 `Completed` 不被静默丢弃、设置合理空闲读超时（如 90s）防止 `Semaphore(2)` 永占死锁、Ollama `streamNdjsonWithRetry` 绑定 `invokeOnCancellation { call.cancel() }`；`ProviderAdapters.kt:241` 透传用户配置的 `ProviderCapabilities.supportsJsonSchema`。
  - [ ] **清除主线程阻塞**：`MainActivity.kt:160-171` 移除 `onStop` 主线程 `runBlocking(500ms)` 改为 `ProcessLifecycleOwner` 异步刷盘；`RoomCompanionEngine` 流执行补 `.flowOn(Dispatchers.IO)`；`SyncConfigStore` 读写与 `QrCodeGenerator.encodeBitmap` 移出主线程。
  - [ ] **消除全书加载与 OOM 风险**：
    - `ContextBuilder.kt:54, 287-312` 选段伴读改按章/按块精确查询取代 `loadBookInputs` 加载整本书；
    - `RoomCompanionEngine.listPinnedBlocks` 改 SQL 投影过滤；
    - `SettingsViewModel.refreshAllBookManifests` 改为按需估算体积（不再打开传书中心就序列化全库产物）；
    - `LocalBookInspector.decompressPalmDoc` 换用 `ByteArrayOutputStream` 消除 20x 装箱内存膨胀；`ShareCoordinator` 大文件 R2 E2EE 加解密改为流式分块（如 `StreamingAead` 或分片 AES-GCM）；
    - `CommonComponents.kt:462-552` `ClickableBlockMarkdownText` 提取顶层常量 `Regex` 并升级行内样式解析，`CompanionViewModel` 对流式 token 刷新做 60ms 节流并使用 `StringBuilder` 替代 `O(N^2)` 字符串拼接。
  - [ ] **池化与渲染优化**：合并 `module-ai` / `module-sync` 共 7 个独立 `OkHttpClient` 为共享基础客户端；`QrScannerView` 复用帧 buffer 与 `MultiFormatReader`；`PdfiumPageAdapter.detectContentBoundingBox` 行采样避免整帧 12MB `IntArray`；`PdfReaderScreen` 用 `remember(bmp)` 缓存 `ImageBitmap`；`reader_bridge.js` 优化翻页时仅增量更新 pin DOM 并给 `attachDocListeners` 加防重标。
- **验收与测试**：
  - [ ] 性能与并发回归测试：验证 SSE 高背压不丢尾包、取消 Ollama 请求立即中断 socket、60ms 节流汇总、PalmDOC 流式解压。
  - [ ] 跑通 `./gradlew :core-model:test testDebugUnitTest`。

---

#### [ ] `W3-4` 架构拆分与代码卫生清理
- **状态**：`[ ] TODO` ｜ **UI 原型门禁**：无 ｜ **建议耗时**：2～3h ｜ **依赖**：`W3-1` 推荐之后
- **要改的文件与内容**：
  - [ ] 拆分 `SettingsViewModel.kt`（1,846 行）为独立职责的 `ByokSettingsViewModel`、`SyncSettingsViewModel`、`ShareHubViewModel`、`AppearanceSettingsViewModel`；按格式拆分 `LocalBookInspector.kt`（EPUB / MOBI / PDF / StudyPack）并拆分超大 Screen/Auditor 文件的纯视图子组件。
  - [ ] 收敛重复代码：统一文件体积格式化、`UserFacingErrors` 错误映射、云端配置保存与 XML 解析工具（统一 `XmlPullParser`）。
  - [ ] 清理死代码与生产包测试 Fake：删除未引用的 `OfflineDesktopSyncCoordinator.kt`、`SyncModuleMarker.kt`、`VizModuleMarker.kt`；将 `ScriptedLlmFakeAdapter.kt`、`InMemorySecretVaultAdapter`、`InMemoryDesktopGatewayAdapter.kt`、`InMemoryStateSyncAdapter.kt` 迁移到 testFixtures / `src/test`（仅保留测试集可见）。
- **验收与测试**：
  - [ ] 跑通 `./gradlew :core-model:test testDebugUnitTest :app:lintDebug :app:assembleRelease -Pbanread.allowUnsignedRelease=true`。

---

### Wave 4：发布资产、可观测性与自动化测试补齐

#### [ ] `W4-1` 自适应应用图标、结构化脱敏日志与 R8 终检
- **状态**：`[ ] TODO` ｜ **UI 原型门禁**：无 ｜ **建议耗时**：2～3h ｜ **依赖**：Wave 1～3
- **要改的文件与内容**：
  - [ ] 设计并配置正式自适应应用图标（`mipmap-anydpi-v26` + 各密度切片并在 `AndroidManifest.xml` 绑定 `android:icon`/`roundIcon`）。
  - [ ] 引入轻量脱敏日志门面（Debug 输出、Release 脱敏并支持在设置页导出本地诊断日志文件），排查并替换关键路径（Container 启动、WorkManager 调度、CameraX、DB 迁移、网络同步）中 148 处静默 `runCatching` 里的吞异常点。
  - [ ] 精简并验证 `app/proguard-rules.pro` 过宽的 `-keep` 规则，对最终 Release APK 做冷启与核心流程冒烟验证。
- **验收与测试**：
  - [ ] 真机/模拟器安装 `assembleRelease` 包验证启动、导入、伴读、同步无 `ClassNotFoundException` 或序列化崩溃。

---

#### [ ] `W4-2` 关键路径 Compose UI 测试、测试稳定性清理与验证技能更新
- **状态**：`[ ] TODO` ｜ **UI 原型门禁**：无 ｜ **建议耗时**：3～4h ｜ **依赖**：Wave 2～3
- **要改的文件与内容**：
  - [ ] 使用 Robolectric + Compose UI Test (`createComposeRule`) 补齐核心界面自动化测试：书架导入筛选删除、Reflow HUD/划词/搜索/批注管理、PDF 裁边与夜间反色、伴读抽屉追问与工具切换、BYOK 表单与云同步配置。
  - [ ] 清理脆弱/环境耦合测试：移除 `module-library/src/test/kotlin/app/banread/library/LibraryVaultContractTest.kt:147-150` 本机绝对路径并改为打包测试 fixture；替换 `module-ai/src/test/kotlin/app/banread/ai/AiRuntimeContractTest.kt:369` 的 `Thread.sleep(120)` 为 `CompletableDeferred` 确定性同步；加固 `module-reader` 调用 `node` 的路径解析避免工作目录变动静默跳过。
  - [ ] 更新 `.agents/skills/verify-banread/features/`，补齐 `pdf-reader.md` 与 `annotations-search.md` 验收规程并执行一次全流程真机/模拟器验收。
- **验收与测试**：
  - [ ] `./gradlew :core-model:test testDebugUnitTest :app:lintDebug` 全量 0 跳过通过，且模拟器 E2E 验收通过。

---

### Backlog（延后至后续里程碑，本轮不执行）
- `[-] DEFERRED` **`BL-1` 桌面联动 MinerU 扫描版 OCR 与高质量文字 PDF 重排（ADR-0005 Tier 2）**：扩展 `DesktopBridgePort` 异步提交 OCR 任务接口、拉回结构化 L1 语义块写入 `LibraryVault` 激活扫描版与复杂双栏 PDF 的高质量流式重排与全套伴读。
- `[-] DEFERRED` **`BL-2` 平板 / 大屏墨水屏双栏与可停靠伴读工作区**：基于 `WindowSizeClass` 在横屏与平板上提供 `NavigationRail` 侧导航，以及阅读器右侧常驻可调宽伴读分栏。
- `[-] DEFERRED` **`BL-3` 多语言国际化（i18n）**：统一抽离 UI 字符串至 `res/values/strings.xml` / `values-en/strings.xml`，并同步支持多语言 `PromptCatalog` 与 `profiles.generated.json` 输出语言切换。
