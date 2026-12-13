# BYOK model management

`AI 模型（BYOK）` is rendered inline on the `设置` screen and owns the user's
LLM providers: add one from a preset or compatible gateway, paste the key, pick
thinking level, mark default companion/vision, test it, edit it, or delete it.
Keys are sealed by `banread_byok_vault` (Tink + Keystore); provider metadata is
stored in `files/banread_ai_runtime/providers_meta.json`.

## Sub-features

- Inline section on `设置`: header `AI 模型（BYOK）` with `添加模型` pill; empty
  state `尚未配置自定义模型` with `+ 添加模型` button.
- Full-screen editor (`ByokEditorPage`, header `添加 AI 模型` or `编辑 AI 模型`):
  - Display name (`模型显示名称`), expandable `聚合与服务商预设` + `接口协议`
    (`OpenAI 兼容`, `Gemini`, `Anthropic`, `Ollama`), `Base URL（网关或官方地址）`,
    `API Key（Keystore 加密）` (`显示` / `隐藏`, or notice
    `当前选择了免密钥协议（如本地 Ollama），无需填写 API Key`), `模型 ID（支持输入过滤）`
    + `在线查询可用模型`, `思考等级` (`关 / 低 / 中 / 高 / 极高`),
    `支持视觉识图（VLM）`, `设为默认文本模型`, `设为默认视觉模型`, and footer
    `取消` / `保存配置`.
- Preset picker: `OpenCode Zen`, `OpenRouter`, `硅基流动 SiliconFlow`,
  `自定义兼容网关`, `DeepSeek`, `OpenAI`, `Google Gemini`, `Anthropic`,
  `Ollama 本地`. `Ollama 本地` needs no API key and shows
  `当前选择了免密钥协议（如本地 Ollama），无需填写 API Key` — the only preset
  provable end-to-end offline.
- Saved card (`SwipeToDeleteProviderCard`): name, meta (`思考:中` / `思考:高`,
  `支持识图`), buttons `编辑`, `测速`, trash icon (`删除 <name>`), pills
  `● 默认伴读` / `○ 默认伴读` (and `● 默认识图` when `supportsVision`), and
  footnote `密钥已由 Keystore 加密保管 · 向左滑卡片或点垃圾桶可移除`.
- `测速` makes a real network request; failures render plain localized text
  (`连接失败：…`).
- Delete: swipe the card **left** (`EndToStart`, e.g. `input swipe 900 420 120 420 400`)
  or tap the trash icon (`删除 <name>`) → `已移除「<name>」` snackbar with `撤销`.

## How to get to it (user POV)

Bottom nav `设置` → scroll to `AI 模型（BYOK）` → tap `添加模型` or `+ 添加模型`.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
# Scroll down until "+ 添加模型" / "添加模型" is visible, then:
$V ui tap "+ 添加模型"
$V wait "添加 AI 模型"
$V ui tap "Ollama 本地"
$V assert "当前选择了免密钥协议（如本地 Ollama），无需填写 API Key"
$V ui tap "保存配置"
$V wait "● 默认伴读"
$V shot 08-byok-saved
$V files ../banread_ai_runtime       # providers_meta.json
$V ui tap "删除"                     # or swipe EndToStart (900 -> 120)
$V wait "撤销"
```

## Gotchas

- The editor is a full-screen page (`添加 AI 模型` / `编辑 AI 模型`) with footer
  buttons `取消` and `保存配置` (not `保存`).
- Swipe-to-dismiss only accepts **`EndToStart` (left swipe)**; right swipe does
  nothing. Alternatively tap the trash icon (`删除 <name>`).
- With the soft keyboard up, `$V key back` dismisses the IME before tapping
  `保存配置`; `$V key back` with no focused field closes the editor.
- Real remote provider calls (OpenAI / DeepSeek / OpenRouter) are
  `verified-unreachable` offline without funded keys.
