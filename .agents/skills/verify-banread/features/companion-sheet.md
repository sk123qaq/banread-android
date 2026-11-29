# Companion sheet (伴读)

The `✦ 伴读` pill in the reader opens a bottom sheet that asks the configured
BYOK model for a study blueprint of the current selection, chapter, or whole
book. Without a model it fails closed with a readable message — which is
exactly what a verification run without provider keys can and should prove.

## Sub-features

- Scope tabs: `选段`, `本章`, `全书`.
- Blueprint type pills: `章节导图`, `因果反馈回路图`, `跨学派概念矩阵`,
  `实证数据与指标图`, `🔒 方法与样本局限` (locked: needs more sources).
- Reading-profile pill in the sheet header (`社会科学 ▾`) and free-text input
  with `发送`.
- Collapse control: content-desc `收起伴读抽屉`.
- Error path without BYOK: `伴读生成未完成` / `No LLM provider configured` and a
  `重试` button. With a model configured the same area renders the generated
  blueprint instead.

## How to get to it (user POV)

Open any book in the reader, then tap the `✦ 伴读` pill at the bottom right.
The sheet slides up over the page.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap "继续阅读 →"
$V ui wait "BanRead Reader Host" --timeout 30
$V ui tap "✦ 伴读"
$V wait "本章" --timeout 20
$V assert "章节导图" "跨学派概念矩阵" "🔒 方法与样本局限"
$V shot 07-companion-sheet
$V assert "No LLM provider configured"      # no BYOK model on a clean device
```

## Gotchas

- With no provider configured the sheet is still a complete, useful target: the
  blueprint chrome renders and the failure message is the expected end state.
  Do **not** assert on generated content there.
- `伴读` also matches the pill's label and the sheet header; the pill is the one
  with the `✦` glyph — match `✦ 伴读` exactly.
- With a BYOK model present the same sheet becomes non-deterministic output;
  assert on the blueprint section titles, never on prose.
- `🔒 方法与样本局限` is intentionally locked for a one-book corpus; its lock is
  not a bug.
