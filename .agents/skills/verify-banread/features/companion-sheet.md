# Companion sheet (伴读)

The `伴读` pill in the reflow reader opens a three-detent bottom sheet (`收起 20%`,
`半屏 60%`, `全屏 92%` in portrait; `32%` / `74%` / `95%` in landscape) that
asks the configured BYOK model for a chapter- or selection-scoped study
artifact or Q&A turn. Without a configured model it fails closed with a
localized message and a shortcut to settings.

## Sub-features

- Scope: chapter (`第 N 章`) or selection (`选文精读 · [Bxx]（M 字）`, with
  `定位原文` and `切到章节` pills; `切到选文` appears when a selection is
  active and the user switched to chapter). There is no whole-book scope
  (`ToolScope.FullBook` and `chapter_digests` were removed in W2-4).
- Tool matrix (e.g. for `社会科学`): `章节导图`, `因果反馈回路图`,
  `跨学派概念矩阵`, `实证数据与指标图`, `方法与样本局限`,
  `行动者激励与博弈`. All extension tools (`method_audit`, `actor_incentives`,
  `compare_context`, etc.) have `cross_search: false` and run locally without
  requiring a desktop gateway.
- Green dots (`readyToolIds + cachedToolIds`) mark cached/ready tools for the
  current chapter and scope; amber dots mark running tools (`CompanionTaskRegistry`).
- Header controls: `<profile>` + `视角` (opens perspective picker), `第 N 章`,
  detent pills (`收起 20%`, `半屏 60%`, `全屏 92%`), and `收起伴读抽屉`
  (content-desc).
- Empty artifact stage: `<tool label>` + `开始生成` pill (`切到选文` when
  applicable). Without a BYOK model, tapping `开始生成` produces `生成未完成`,
  `尚未配置 AI 模型，请先前往「设置 → AI 模型」添加`, `重试`, and
  `前往配置模型`.
- Artifact actions (when generated): `置顶防清理` / `已置顶`, `导出`,
  `存为笔记`, `重新生成`, plus `全屏` for `StructuredDiagram` / `FallbackList`,
  interactive checklist persistence (`extension_checklist`), and pin chips on
  the reader page (`companionPinsJson`).
- Chapter-scoped Q&A: input bar (`就「<tool>」继续追问…` or `就所选段落追问…`,
  not exposed to a11y) + `↑` send button (`停止` while streaming); saved threads
  per chapter (`历史对话 (N) ▾`, `+ 新开对话`, `按章隔离`).

## How to get to it (user POV)

Open any reflowable book in the reader, then tap the `伴读` pill at the bottom
right (or `伴读` in the bottom HUD, or an AI action in the text selection bar).
`收起伴读抽屉` dismisses it.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap "开始阅读 →"                # or "继续阅读"
sleep 3
$V ui tap "伴读"
$V wait "开始生成" --timeout 15
$V assert "章节导图" "因果反馈回路图" "跨学派概念矩阵" "方法与样本局限" "行动者激励与博弈" "第 1 章"
$V shot 05-companion-open
$V ui tap "开始生成"
$V wait "尚未配置 AI 模型" --timeout 20
$V assert "生成未完成" "重试" "前往配置模型"
$V shot 05b-companion-failed
$V ui tap "收起伴读抽屉" --desc
```

## Gotchas

- The reader pill and button labels are `"伴读"` and `"开始生成"` (the sparkle
  is an `Icon` with `contentDescription = null`, so there is no `✦` character in
  the accessibility text).
- With no BYOK provider configured, the localized error is
  `尚未配置 AI 模型，请先前往「设置 → AI 模型」添加` (not English
  `No LLM provider configured`).
- `方法与样本局限` and `行动者激励与博弈` run locally against chapter text
  (`cross_search: false`); they do not fail with `需连接桌面网关`.
- The Q&A input placeholder is dynamic and not exposed to `uiautomator`; address
  send via `↑` after tapping the input pill.
- With a funded BYOK model, generated prose is non-deterministic; assert on
  header/action chrome (`已置顶`, `导出`, `存为笔记`) rather than model prose.
