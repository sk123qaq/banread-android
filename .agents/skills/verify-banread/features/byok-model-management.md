# BYOK model management

The `AI 模型` page owns the user's own LLM providers: add one from a preset or a
compatible gateway, paste the key, pick the reasoning effort, mark one default,
test it, edit it, or swipe it away. Keys are sealed by `banread_byok_vault`
(Tink + Keystore); provider metadata is stored in
`files/banread_ai_runtime/providers_meta.json`.

## Sub-features

- Empty state `尚未添加模型` with `+ 添加模型`; the page top bar also carries an
  `添加` pill (`SmallIconPillButton`). The settings row shows `未配置` until the
  first model, then the default provider's display name.
- Add dialog (`添加模型`): provider badge (`DS`), display name, preset toggle
  (`<preset> · <kind> （展开）` / `（收起）`), key field (`sk-...`,
  `显示` / `隐藏`), model id with `拉取模型` and suggested chips, `URL`, `思考`
  effort pills (`关 低 中 高 极高`), `👁 识图能力`, `取消` / `保存`.
- Preset picker (tap the badge, e.g. `DS`): `OpenCode Zen`, `OpenRouter`,
  `硅基流动 SiliconFlow`, `自定义兼容网关`, `DeepSeek`, `OpenAI`,
  `Google Gemini`, `Anthropic`, `Ollama 本地`. Ollama needs no key and shows
  `本地模型免密钥` — it is the only preset provable end to end offline.
- Saved card: name, meta (`思考:中` / `思考:高`, `支持识图`), pills `编辑` /
  `测速`, `● 默认伴读` / `○ 默认伴读` (and `● 默认识图` when `supportsVision`),
  and footnote `密钥已加密存储 · 右滑卡片可移除`.
- `测速` makes a real network request; failures render plain localized text
  (`连接失败：…`, no exception class-name wrapper).
- Delete: swipe the card right (`adb -s emulator-5554 shell input swipe 200 420 980 420 400`)
  → `已移除「<name>」` snackbar with `撤销`; edit mode also has a `移除` icon
  (key placeholder `留空保留原密钥`).

## How to get to it (user POV)

Bottom nav `设置` → row `AI 模型`. Page header `AI 模型` with `+ 添加` top right.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
$V ui tap "AI 模型"
$V wait "尚未添加模型"
$V ui tap "+ 添加模型"
$V wait "添加模型"
$V ui tap "DS"                      # badge opens the preset picker
$V wait "Ollama 本地"
$V ui tap "Ollama 本地"
$V assert "本地模型免密钥"
$V ui tap "Ollama 本地 qwen3:14b"    # focus the name field, which raises the IME
$V key back                          # dismisses the IME only
sleep 1
$V ui tap 保存
$V wait "Ollama 本地 qwen3:14b"
$V shot 08-byok-saved
$V files ../banread_ai_runtime       # providers_meta.json
adb -s emulator-5554 shell input swipe 200 420 980 420 400
sleep 2
$V gone "Ollama 本地 qwen3:14b"
```

## Gotchas

- With the soft keyboard up, `ui.py` can still report pre-IME footer bounds.
  Reliable order: focus a field, `$V key back` (dismiss IME), then `$V ui tap 保存`.
- `$V key back` with **no** focused field closes the whole dialog.
- `Ollama 本地` defaults to `思考:中` and shows `本地模型免密钥` (no leading `✓`).
- Note the app's private files path is `files/banread_ai_runtime` and
  `files/banread_byok_vault` (under `app.banread.app.debug`, accessible via
  `$V files ../banread_ai_runtime` and `$V files ../banread_byok_vault`).
- Real remote provider calls (OpenAI/DeepSeek/OpenRouter) are
  `verified-unreachable` offline without funded keys.
