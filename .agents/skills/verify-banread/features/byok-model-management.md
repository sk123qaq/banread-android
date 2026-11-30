# BYOK model management

The `AI 模型` page owns the user's own LLM providers: add one from a preset or a
compatible gateway, paste the key, pick the reasoning effort, mark one default,
test it, edit it, or swipe it away. Keys are sealed by `banread_byok_vault`
(Tink + Keystore); provider metadata is plain JSON.

## Sub-features

- Empty state `尚未添加模型` with `+ 添加模型`; the settings row shows `未配置`
  until the first model, then the provider's display name.
- Add dialog (`添加模型`): provider badge (`DS`), display name, provider picker
  (`DeepSeek · OpenAI 兼容 ▾`), key field (`sk-...`, `显示`/`隐藏`), model id
  with `拉取模型` and suggested chips, base URL, `思考` effort pills
  (`关 低 中 高 极高`), `👁 识图能力`, `取消` / `保存`.
- Preset picker (tap the badge): `OpenCode Zen`, `OpenRouter`,
  `硅基流动 SiliconFlow`, `自定义兼容网关`, `DeepSeek`, `OpenAI`,
  `Google Gemini`, `Anthropic`, `Ollama 本地`. Ollama needs no key and says so
  (`✓ 本地模型免密钥`) — it is the only preset provable end to end offline.
- Saved card: name, `思考:高`, pills `编辑` / `测速`, footnote
  `密钥已加密存储 · 右滑卡片可移除`, and `● 默认伴读` on the default.
- `测速` is a real request; without a key it prints
  `连接失败：鉴权失败（HTTP 401）：请检查 API Key 是否正确，或该 Key 是否已失效。`
  (plain text, no `NetworkOrSyncConflict(message=…)` wrapper).
- Delete: swipe the card right (`adb shell input swipe 200 420 980 420 400`) →
  `已移除「<name>」` snackbar with `撤销`; edit mode is the other way
  (`移除` icon, key placeholder `留空保留原密钥`).

## How to get to it (user POV)

Bottom nav `设置` → row `✦ AI 模型 | 未配置 | ›`. The page header is `AI 模型`
and there is no top-right action any more; new models come from the empty-state
button, existing ones from their card.

## Driving it with `ui.py`

```bash
V=.agents/skills/verify-banread/bin/banread-verify
$V ui tap-last 设置
$V ui tap "AI 模型"
$V wait "尚未添加模型"
$V shot A1-models-empty
$V ui tap "+ 添加模型"
$V ui tap "DS"                      # badge opens the preset picker
$V shot A3-preset-picker
$V ui tap "Ollama 本地"
$V assert "本地模型免密钥"
$V ui tap "Ollama 本地 qwen3:14b"    # focus the name field, which raises the IME
$V key back                          # dismisses the IME only
sleep 1
$V ui tap 保存                       # name matching is right once the IME is gone
$V wait "Ollama 本地 qwen3:14b"
$V shot A5-model-saved
$V files ../banread_ai_runtime       # providers_meta.json: id, name, baseUrl, modelId
```

Key handling without a real provider (the flow that proved the vault):

```bash
$V ui tap "+ 添加模型"
$V assert "sk-..."
$V ui tap 显示        # key field flips to visible
$V ui tap "DeepSeek Reasoner"   # focus a field first: unfocused, `key back` closes the dialog
$V key back
sleep 1
$V ui tap 保存
$V ui tap 测速        # offline: 连接失败：鉴权失败（HTTP 401）…, honest and actionable
adb shell "run-as app.banread.app ls -l files/banread_byok_vault"
```

## Gotchas

- With the soft keyboard up, `ui.py` still reports the footer `保存` bounds from
  the pre-IME layout (727,1974 is under the keyboard); a tap there types into
  the focused field instead (a stray `j` lands in the name). The reliable order
  is: focus a field, `$V key back` (IME only), then `$V ui tap 保存`.
- `$V key back` with **no** focused field closes the whole dialog — it opens
  unfocused, so a back press straight after opening loses the form.
- The first tap after a picker/list opens is swallowed while Compose settles;
  tap twice or `$V ui wait` for a row first.
- `撤销` lives for a few seconds and a `uiautomator dump` round trip usually
  outlives it — capture the card gone with `$V ui gone` first, the snackbar with
  `$V shot`.
- The key field and the model-id field expose their values as text nodes, so
  `assert "deepseek-reasoner"` works; the chat placeholder in the companion
  sheet does not, so do not copy this pattern there.
- `测速`, gateway health and sync errors render plain sentences (`连接失败：…`,
  `配对失败：…`, `离线：…`) with no `NetworkOrSyncConflict(message=…)` wrapper;
  assert on the natural phrase, and treat any class-name leak as a regression.
- A real provider call (OpenAI/DeepSeek/OpenRouter) is `verified-unreachable`
  here: it needs a funded key. Everything else on this page is offline-drivable.
