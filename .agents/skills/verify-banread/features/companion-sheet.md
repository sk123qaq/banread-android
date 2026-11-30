# Companion sheet (伴读)

The `✦ 伴读` pill in the reader opens a bottom sheet that asks the configured
BYOK model for a study blueprint of the current chapter or selection. Without a
model it fails closed with a readable message — exactly what a verification run
without provider keys can and should prove.

## Sub-features

- Scope is a pair of pills, not tabs: `切到章节` and `切到选文` (the whole-book
  scope is not reachable from this build). The chip next to them names the
  context, e.g. `第 2 章`.
- Blueprint type pills: `章节导图`, `因果反馈回路图`, `跨学派概念矩阵`,
  `实证数据与指标图`, `方法与样本局限`, `行动者激励与博弈`. The last two need
  a desktop-gateway corpus and fail with `需连接桌面网关` instead of locking.
- Header pill `社会科学 ▾` (reading profile), three percent pills
  (`20% 55% 92%`), primary `✦ 开始生成`, and a round `↑` send button whose
  placeholder `继续追问本章…` is *not* exposed as text.
- Collapse control: content-desc `收起伴读抽屉`.
- Nothing runs until `✦ 开始生成` is tapped; before that the sheet is just the
  chrome. Without a provider the run ends at `生成未完成` /
  `No LLM provider configured` and a `重试` button.

## How to get to it (user POV)

Open any book in the reader, then tap the `✦ 伴读` pill at the bottom right. The
sheet slides up over the page; `收起伴读抽屉` dismisses it.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap "继续阅读 →"
sleep 3
$V ui tap "✦ 伴读"
$V wait "✦ 开始生成" --timeout 20
$V assert "切到章节" "章节导图" "跨学派概念矩阵" "行动者激励与博弈" "第 2 章"
$V shot H2-companion-open
$V ui tap "✦ 开始生成"
$V wait "No LLM provider configured" --timeout 30
$V assert "生成未完成" "重试"
$V shot H3-companion-failed
```

Picking a non-default blueprint is a pill tap plus re-generate:

```bash
$V ui tap "因果反馈回路图"
$V ui tap "✦ 开始生成"
$V wait "No LLM provider configured"
```

## Gotchas

- With no provider configured the sheet is still a complete, useful target: the
  chrome renders, the failure message is the expected end state. Do **not**
  assert on generated content there.
- `伴读` also matches the pill, the sheet header and the send placeholder; the
  pill is the one with the `✦` glyph — match `✦ 伴读` exactly, and after opening
  the sheet match `收起伴读抽屉` (desc) instead.
- Nothing is generated on open; an assertion made right after the tap only sees
  the chrome. Tap `✦ 开始生成` first.
- The scope chip reads `第 N 章`, not `本章`, and the pills read
  `切到章节`/`切到选文` — the old `选段/本章/全书` tab names do not exist.
- `方法与样本局限` is not locked behind a `🔒`; it needs a desktop-gateway corpus
  and answers `需连接桌面网关`.
- With a BYOK model present the same sheet becomes non-deterministic output;
  assert on section titles, never on prose.
