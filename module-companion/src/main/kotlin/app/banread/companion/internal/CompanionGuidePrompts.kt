package app.banread.companion.internal

import app.banread.model.BookBlock
import app.banread.model.ReadProfileId
import app.banread.model.registry.CompanionProfileSpec
import app.banread.model.registry.CompanionProfileSpecs
import kotlin.math.max

internal object CompanionGuidePrompts {
    const val MAX_INPUT_CHARS = 32_000

    fun build(
        readProfileId: ReadProfileId,
        literatureSubKind: String?,
        ctx: BuiltCompanionContext,
    ): BuiltPrompt {
        val spec = CompanionProfileSpecs.forReadType(readProfileId, literatureSubKind)
        val (digest, sampled) = buildChapterDigest(ctx.blocks, ctx.contextText)
        val blockCount = ctx.blocks.size.takeIf { it > 0 } ?: ctx.coveredBlocks
        return BuiltPrompt(
            systemPrompt = buildSystemPrompt(spec),
            userPrompt = buildUserPrompt(
                title = ctx.workTitle,
                chapterTitle = ctx.chapterTitle,
                blockCount = blockCount,
                digest = digest,
                sampled = sampled,
                spec = spec,
            ),
            expectJson = true,
            effectiveAction = CompanionGuideAuditor.TOOL_ID,
            effectiveBlueprint = CompanionGuideAuditor.TOOL_ID,
        )
    }

    fun buildRetryUserPrompt(
        originalUserPrompt: String,
        missing: List<String>,
        spec: CompanionProfileSpec,
    ): String {
        val tReq = if (spec.tensionsLabel.isNotEmpty()) "、post.tensions（${spec.tensionsHint}）" else ""
        return originalUserPrompt +
            "\n\n上一次返回的 JSON 缺少关键非空数组：${missing.joinToString(", ")}。" +
            "请完整填齐 pre.stops（3–5 站）、during.notes（4–7 站）、post.hooks（3 条）$tReq，" +
            "只输出一个完整合法的 JSON 对象，不要省略任何必填区。"
    }

    private fun buildChapterDigest(blocks: List<BookBlock>, fallbackContextText: String): Pair<String, Boolean> {
        if (blocks.isEmpty()) {
            return fallbackContextText to false
        }
        val entries = mutableListOf<Pair<String, String>>()
        var total = 0
        for (b in blocks) {
            val bid = b.blockId.value.trim()
            val txt = CompanionGuideAuditor.cleanText(b.text)
            if (bid.isEmpty() || txt.isEmpty()) continue
            val line = "[$bid] $txt"
            entries += bid to line
            total += line.length + 1
        }
        if (total <= MAX_INPUT_CHARS || entries.size <= 4) {
            return entries.joinToString("\n") { it.second } to false
        }
        val budget = max(800, MAX_INPUT_CHARS)
        val kept = mutableListOf<Pair<String, String>>()
        val targetCount = max(1, (entries.size * (budget.toDouble() / total.toDouble())).toInt())
        val step = max(1.0, entries.size.toDouble() / targetCount.toDouble())
        var idx = 0.0
        while (idx.toInt() < entries.size) {
            kept += entries[idx.toInt()]
            idx += step
        }
        if (kept.lastOrNull()?.first != entries.last().first) {
            kept += entries.last()
        }
        val out = mutableListOf<String>()
        var used = 0
        for ((_, line) in kept) {
            val clipped = if (line.length > 600) line.take(600) + "…" else line
            if (used + clipped.length + 1 > MAX_INPUT_CHARS) break
            out += clipped
            used += clipped.length + 1
        }
        return out.joinToString("\n") to true
    }

    private fun buildSystemPrompt(spec: CompanionProfileSpec): String {
        val combinedExtra = listOf(spec.extraRule, spec.subKindHint)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val extraLine = if (combinedExtra.isNotEmpty()) "\n8. 书型专项规则：$combinedExtra" else ""
        return buildString {
            append("你是一名克制、忠实于原著的中文书籍伴读编辑（当前阅读视角：${spec.name}）。")
            append("请严格依据提供的章节原文生成「读前 / 读中 / 读后」三态伴读 JSON 对象。硬性规则：\n")
            append("1. 只输出合法 JSON 对象，不要 markdown 代码块或额外解释。\n")
            append("2. 忠实度第一：严格区分作者原话/实证、作者存疑或保留意见、以及伴读补充背景；严禁脑补作者没说过的结论。\n")
            append("3. 引文必须逐字复制原文中的连续子串（10–36 字），并填准所属 block_id（格式如 B03）。\n")
            append("4. 面向读者行文自然克制，绝不在文案里出现 B03/B12 等内部块号，也不提及任何版本对比或工具重构。\n")
            append("5. terms 严格区分两类：\n")
            append("   - group=\"background\"（仅限${spec.termBgHint}，必须原文原样出现；inline=true）\n")
            append("   - group=\"concept\"（作者核心概念与论点词，如主线术语，inline=false）\n")
            append("6. people 只列出${spec.peopleHint}，绝不与 terms 重复，纯理论/数学无人物章返回 []。\n")
            append("7. post.debunked（常见误区/旧说澄清）与 post.uncertainties（作者保留/未定论处）若本章确实没有，请返回空数组 []，不要硬凑。")
            append(extraLine)
        }
    }

    private fun buildUserPrompt(
        title: String,
        chapterTitle: String,
        blockCount: Int,
        digest: String,
        sampled: Boolean,
        spec: CompanionProfileSpec,
    ): String {
        val cleanTitle = CompanionGuideAuditor.cleanText(title)
        val cleanChTitle = CompanionGuideAuditor.cleanText(chapterTitle)
        val sampledNote = if (sampled) "（本章超长，已按全文比例均匀采样。）" else ""

        val extraPostFields = buildString {
            if (spec.showCoreThesis) {
                append("    \"core_thesis\": \"${spec.coreThesisHint}\",\n")
            }
        }
        val extraPostRest = buildString {
            if (spec.tensionsLabel.isNotEmpty()) {
                append("    \"tensions\": [\n")
                append("      {\n")
                append("        \"title\": \"≤20字${spec.tensionsTitleHint}\",\n")
                append("        \"tag\": \"≤8字标签\",\n")
                append("        \"tag_kind\": \"primary|err|context|rescued\",\n")
                append("        \"left_title\": \"≤14字一方标题\",\n")
                append("        \"left_body\": \"≤80字逻辑与依据\",\n")
                append("        \"right_title\": \"≤14字另一方标题\",\n")
                append("        \"right_body\": \"≤80字逻辑与依据\",\n")
                append("        \"deadlock\": \"≤55字${spec.tensionsDeadlockHint}\",\n")
                append("        \"block_id\": \"B03\"\n")
                append("      }\n")
                append("    ],\n")
            }
            if (spec.showEvidenceNote) {
                append("    \"evidence\": {\n")
                append("      \"method\": \"${spec.evidenceMethodHint}\",\n")
                append("      \"limits\": [\"${spec.evidenceLimitsHint}\"]\n")
                append("    },\n")
            }
            if (spec.debunkedLabel.isNotEmpty()) {
                append("    \"debunked\": [\n")
                append("      {\n")
                append("        \"claim\": \"被澄清的常见说法或误区（${spec.debunkedLabel}）\", \"finding\": \"≤70字澄清依据\",\n")
                append("        \"quote\": \"逐字原句\", \"block_id\": \"B03\", \"section_label\": \"§ 节名 · 百分比\"\n")
                append("      }\n")
                append("    ],\n")
            }
            if (spec.uncertainLabel.isNotEmpty()) {
                append("    \"uncertainties\": [\n")
                append("      {\"topic\": \"${spec.uncertainLabel}（若无则 []）\", \"note\": \"≤60字保留态度说明\", \"quote\": \"逐字原句\", \"block_id\": \"B03\"}\n")
                append("    ],\n")
            }
        }
        val tensionsCountRule = if (spec.tensionsLabel.isNotEmpty()) {
            "；post.tensions：${spec.tensionsHint}"
        } else {
            "；本书型不要输出 post.tensions"
        }

        return """书名：《$cleanTitle》
章节：$cleanChTitle（共 $blockCount 个正文块）$sampledNote

请返回如下 JSON 结构：
{
  "genre_label": "≤18字，按本章真实写法概括（如偏理论/叙事/实证/田野/辨析，勿套固定词）",
  "read_minutes": "如：20–30 分钟",
  "concept_terms": ["作者核心概念词（不划正文虚线）"],
  "people": [
    {
      "name": "人物姓名或关键群体",
      "stance": "≤12字身份/立场",
      "role": "≤55字在本章的关键作用（不剧透核心结论或包袱）",
      "block_id": "B03"
    }
  ],
  "pre": {
    "opening": "60–110字，开卷一句话立冲突或核心问题，不剧透核心结论或包袱",
    "stops": [
      {
        "title": "≤10字路标标题", "pct_label": "如 0–20%", "pct_span": 20,
        "desc": "≤48字说明这一站推进什么", "block_id": "B03"
      }
    ],
    "questions": [
      {"q": "悬念问题", "hint": "不直接泄底的阅读线索", "block_id": "B12"}
    ],
    "glossary": [
      {"term": "≤8字读前先认的词", "def": "≤50字极简解释", "kind": "context"}
    ],
    "scope_note": "≤60字，纯现在时交代读前先立主干、哪些细节留待读中看"
  },
  "during": {
    "notes": [
      {
        "block_ids": ["B02", "B03"],
        "title": "≤14字站名",
        "pct_label": "如 1–18%",
        "action": "≤6字章节推进动作，如：${spec.actionExamples}",
        "action_kind": "primary|context|quote|uncertain|rescued",
        "move": "≤95字，本节在全章里的作用与推进",
        "terms": [
          {
            "key": "原文逐字出现的词（优先新背景词，少重复 pre.glossary）",
            "group": "background|concept", "kind": "context|quote",
            "inline": true, "label": "伴读补充|作者原话", "def": "≤75字简洁准确解释"
          }
        ],
        "quotes": [
          {"block_id": "B03", "text": "逐字原句连续子串", "note": "≤20字点睛"}
        ],
        "uncertain": "若本节作者明确表示无法确知/推测，在此简述；否则为空字符串",
        "next_tip": "≤48字，往下读可以留意什么"
      }
    ]
  },
  "post": {
${extraPostFields}    "hooks": [
      {
        "kind_label": "反常识洞见|核心观点|鲜明画面", "kind": "primary|rescued|quote",
        "headline": "≤40字一句话记忆点", "quote": "逐字原句", "block_id": "B03", "section_label": "§ 节名 · 百分比"
      }
    ],
${extraPostRest}    "scope_note": "≤70字，纯现在时交代本页聚焦了什么、略去了哪些次要细节"
  }
}

要求数量：people 4–8 位（无人物则 []），pre.stops 3–5 站，pre.questions 2–3 个，pre.glossary 2–4 词，
during.notes 4–7 站（尽量按原书顺序覆盖全文），post.hooks 3 个$tensionsCountRule。

章节正文：
$digest"""
    }
}
