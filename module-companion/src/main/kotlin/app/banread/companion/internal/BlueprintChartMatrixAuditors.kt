package app.banread.companion.internal

import app.banread.model.Provenance
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.math.round

internal object BlueprintChartMatrixAuditors {

    fun auditMatrixData(
        rawData: JsonObject,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
        blueprint: String,
    ): JsonObject? {
        var cols = (rawData["columns"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
        if (cols.isEmpty() && blueprint == "concept_matrix") {
            cols = listOf("学派/学者/政策立场", "核心界定", "关键机制", "盲区/反例", "出处")
        }
        val rawRows = rawData["rows"] as? JsonArray
        if (cols.isEmpty() || rawRows == null || rawRows.isEmpty()) return null

        var rows = mutableListOf<JsonObject>()
        for (rowEl in rawRows) {
            when (rowEl) {
                is JsonObject -> {
                    val prov = BlueprintSchemaTables.normProvenance(rowEl["source"])
                    val key = BlueprintSchemaTables.stripSourcePrefix(rowEl.str("key").ifBlank { rowEl.str("term") })
                    val origTerm = BlueprintSchemaTables.cleanOriginalTerm(rowEl["original_term"] ?: rowEl["orig_term"])
                    val everyday = BlueprintSchemaTables.stripSourcePrefix(rowEl.str("everyday").ifBlank { rowEl.str("col1") })
                    val author = BlueprintSchemaTables.stripSourcePrefix(rowEl.str("author").ifBlank { rowEl.str("col2") })
                    val extra = BlueprintSchemaTables.stripSourcePrefix(rowEl.str("extra").ifBlank { rowEl.str("col3") })
                    val blocks = BlueprintSchemaTables.cleanBlocks(rowEl["blocks"], validIds, defaultBlocks, key.ifEmpty { "矩阵行" }, logs)
                    rows += buildJsonObject {
                        put("key", key)
                        put("everyday", everyday)
                        put("author", author)
                        put("extra", extra)
                        put("blocks", blocks.toJsonArray())
                        put("source", prov.wireValue)
                        if (origTerm.isNotEmpty() || "original_term" in rowEl || "orig_term" in rowEl) {
                            put("original_term", origTerm)
                        }
                    }
                }
                is JsonArray -> if (rowEl.isNotEmpty()) {
                    val cells = rowEl.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
                    rows += buildJsonObject {
                        put("key", cells[0])
                        put("everyday", cells.getOrElse(1) { "" })
                        put("author", cells.getOrElse(2) { "" })
                        put("extra", if (cells.size > 3) cells.drop(3).joinToString(" | ") else "")
                        put("blocks", buildJsonArray { defaultBlocks.firstOrNull()?.let { add(JsonPrimitive(it)) } })
                        put("source", Provenance.SOURCE_TEXT.wireValue)
                    }
                }
                else -> Unit
            }
        }
        if (rows.isEmpty()) return null
        if (blueprint == "concept_matrix") {
            rows = tidyConceptMatrixRows(rows, logs).toMutableList()
        }
        return buildJsonObject {
            put("columns", JsonArray(cols.map { JsonPrimitive(it) }))
            put("rows", JsonArray(rows))
        }
    }

    private fun tidyConceptMatrixRows(rows: List<JsonObject>, logs: MutableList<String>): List<JsonObject> {
        var trimmed = 0
        val afterTrim = rows.map { row ->
            val blocks = row["blocks"] as? JsonArray
            if (blocks != null && blocks.size > BlueprintSchemaTables.SOCIAL_CONCEPT_MAX_BLOCKS) {
                trimmed++
                buildJsonObject {
                    row.forEach { (k, v) ->
                        if (k == "blocks") put(k, JsonArray(blocks.take(BlueprintSchemaTables.SOCIAL_CONCEPT_MAX_BLOCKS))) else put(k, v)
                    }
                }
            } else {
                row
            }
        }
        if (trimmed > 0) {
            logs += "概念矩阵有 $trimmed 行块号超过 ${BlueprintSchemaTables.SOCIAL_CONCEPT_MAX_BLOCKS} 个，已收缩到最核心的 ${BlueprintSchemaTables.SOCIAL_CONCEPT_MAX_BLOCKS} 个"
        }
        val pairs = afterTrim.map { BlueprintSchemaTables.matrixCloneSplitRegex.split(it.str("key"), limit = 2) }
        val prefixes = pairs.filter { it.size == 2 && it[0].trim().isNotEmpty() && it[1].trim().isNotEmpty() }.map { it[0].trim() }
        if (afterTrim.size >= 4 && prefixes.size == afterTrim.size && prefixes.toSet().size == 1) {
            logs += "概念矩阵 ${afterTrim.size} 行均以同一小节名「${prefixes[0]}：」开头，已剥离公共前缀"
            return afterTrim.zip(pairs) { row, pair ->
                buildJsonObject {
                    row.forEach { (k, v) ->
                        if (k == "key") put("key", pair[1].trim().take(24)) else put(k, v)
                    }
                }
            }
        }
        return afterTrim
    }

    fun auditCurveData(
        rawData: JsonObject,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
    ): JsonObject? {
        var rawPoints = rawData["points"] as? JsonArray
        if (rawPoints == null) {
            val items = rawData["items"] as? JsonArray
            if (items != null) {
                rawPoints = buildJsonArray {
                    items.forEachIndexed { idx, el ->
                        val it = el as? JsonObject ?: return@forEachIndexed
                        add(
                            buildJsonObject {
                                put("beat", it.str("label").ifBlank { "点${idx + 1}" })
                                put("tension", (it["value"] as? JsonPrimitive)?.doubleOrNull ?: 0.0)
                                put("emotion", it.str("note").ifBlank { it.str("label") })
                                it["blocks"]?.let { b -> put("blocks", b) }
                                it["source"]?.let { s -> put("source", s) }
                            },
                        )
                    }
                }
            }
        }
        if (rawPoints == null || rawPoints.isEmpty()) return null

        val points = mutableListOf<JsonObject>()
        rawPoints.forEachIndexed { idx, el ->
            val pt = el as? JsonObject ?: return@forEachIndexed
            val prov = BlueprintSchemaTables.normProvenance(pt["source"])
            val beat = BlueprintSchemaTables.stripSourcePrefix(pt.str("beat").ifBlank { "节拍${idx + 1}" }).take(12)
            val rawVal = pt["tension"] ?: pt["value"]
            val tension = ((rawVal as? JsonPrimitive)?.doubleOrNull
                ?: (rawVal as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
                ?: 50.0).coerceIn(0.0, 100.0)
            val emotion = BlueprintSchemaTables.stripSourcePrefix(pt.str("emotion").ifBlank { pt.str("note") }).take(28)
            val note = BlueprintSchemaTables.stripSourcePrefix(pt.str("note")).take(120)
            val beatKind = pt.str("beat_kind").trim().lowercase().takeIf { it in BlueprintSchemaTables.BEAT_KINDS }.orEmpty()
            val blocks = BlueprintSchemaTables.cleanBlocks(pt["blocks"], validIds, defaultBlocks, beat, logs)
            points += buildJsonObject {
                put("beat", beat)
                put("tension", tension)
                put("emotion", emotion)
                put("blocks", blocks.toJsonArray())
                put("source", prov.wireValue)
                if (beatKind.isNotEmpty()) put("beat_kind", beatKind)
                if (note.isNotEmpty() && note != emotion) put("note", note)
            }
        }
        if (points.isEmpty()) return null
        return buildJsonObject {
            put("yLabel", rawData.str("yLabel").ifBlank { "强度" })
            put("points", JsonArray(points))
        }
    }

    private fun normSensitivityTone(rawTone: String, state: String = ""): String {
        val t = rawTone.trim().lowercase()
        if (t in BlueprintSchemaTables.SENSITIVITY_TONES) return t
        val txt = "$t $state"
        return when {
            listOf("崩溃", "失效", "坍缩", "灭绝", "消亡", "奇点", "breakdown").any { it in txt } -> "breakdown"
            listOf("临界", "阈值", "极限", "相变", "转折", "critical").any { it in txt } -> "critical"
            else -> "stable"
        }
    }

    fun auditSensitivityData(
        rawData: JsonObject,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
    ): JsonObject? {
        val mode = rawData.str("mode").trim().lowercase()
        val rawRegimes = rawData["regimes"] as? JsonArray
        val rawPoints = rawData["points"] as? JsonArray

        if (mode == "not_applicable" || (rawData.str("not_applicable_reason").isNotBlank() && rawRegimes == null && rawPoints == null)) {
            val reason = rawData.str("not_applicable_reason").ifBlank { rawData.str("reason") }
                .trim().ifEmpty { "本章集中展开定性公理或概念推演，未出现定量参数响应或相变临界阈值。" }.take(200)
            val highlights = mutableListOf<JsonObject>()
            (rawData["highlights"] as? JsonArray)?.forEachIndexed { idx, el ->
                val hl = el as? JsonObject ?: return@forEachIndexed
                val prov = BlueprintSchemaTables.normProvenance(hl["source"])
                val title = BlueprintSchemaTables.stripSourcePrefix(hl.str("title").ifBlank { hl.str("label") }.ifBlank { "定性制约 ${idx + 1}" }).take(24)
                val detail = BlueprintSchemaTables.stripSourcePrefix(hl.str("detail").ifBlank { hl.str("body") }.ifBlank { hl.str("note") }).take(90)
                val blocks = BlueprintSchemaTables.cleanBlocks(hl["blocks"], validIds, defaultBlocks, title, logs)
                highlights += buildJsonObject {
                    put("title", title)
                    put("detail", detail)
                    put("blocks", blocks.toJsonArray())
                    put("source", prov.wireValue)
                }
            }
            logs += "本章无定量曲线或临界阈值，已按 not_applicable 呈现定性制约"
            return buildJsonObject {
                put("mode", "not_applicable")
                put("reason", reason)
                put("not_applicable_reason", reason)
                put("highlights", JsonArray(highlights))
            }
        }

        if (mode == "regime_threshold" || (rawRegimes != null && rawRegimes.isNotEmpty())) {
            if (rawRegimes == null || rawRegimes.isEmpty()) return null
            val parameter = rawData.str("parameter").trim().ifEmpty { "控制参数" }.take(40)
            val regimes = mutableListOf<JsonObject>()
            rawRegimes.forEachIndexed { idx, el ->
                val rg = el as? JsonObject ?: return@forEachIndexed
                val prov = BlueprintSchemaTables.normProvenance(rg["source"])
                val rng = BlueprintSchemaTables.stripSourcePrefix(rg.str("range").ifBlank { rg.str("condition") }.ifBlank { "区间 ${idx + 1}" }).take(28)
                val threshold = BlueprintSchemaTables.stripSourcePrefix(rg.str("threshold")).take(28)
                val state = BlueprintSchemaTables.stripSourcePrefix(rg.str("state").ifBlank { rg.str("outcome") }).take(24)
                val mechanism = BlueprintSchemaTables.stripSourcePrefix(rg.str("mechanism").ifBlank { rg.str("detail") }).take(100)
                if (state.isEmpty() && mechanism.isEmpty()) return@forEachIndexed
                val blocks = BlueprintSchemaTables.cleanBlocks(rg["blocks"], validIds, defaultBlocks, rng, logs)
                regimes += buildJsonObject {
                    put("range", rng)
                    put("threshold", threshold)
                    put("state", state.ifEmpty { rng })
                    put("mechanism", mechanism)
                    put("tone", normSensitivityTone(rg.str("tone"), "$state $threshold"))
                    put("blocks", blocks.toJsonArray())
                    put("source", prov.wireValue)
                }
            }
            if (regimes.isEmpty()) return null
            return buildJsonObject {
                put("mode", "regime_threshold")
                put("parameter", parameter)
                put("regimes", JsonArray(regimes))
            }
        }

        if (rawPoints != null && rawPoints.isNotEmpty()) {
            val yLabel = rawData.str("yLabel").trim()
            val xLabel = rawData.str("xLabel").trim()
            val unit = rawData.str("unit").trim().take(20)
            val hasRealXy = rawPoints.any { el ->
                val pt = el as? JsonObject ?: return@any false
                "y" in pt || "x" in pt
            }
            val looksFakePct = !hasRealXy && ("变化幅度" in yLabel || yLabel in setOf("", "强度", "变化幅度(%)"))
            if (looksFakePct) {
                val converted = mutableListOf<JsonObject>()
                rawPoints.forEachIndexed { idx, el ->
                    val pt = el as? JsonObject ?: return@forEachIndexed
                    val prov = BlueprintSchemaTables.normProvenance(pt["source"])
                    val rng = BlueprintSchemaTables.stripSourcePrefix(pt.str("beat").ifBlank { "档位 ${idx + 1}" }).take(28)
                    val state = BlueprintSchemaTables.stripSourcePrefix(pt.str("emotion").ifBlank { rng }).take(24)
                    val mech = BlueprintSchemaTables.stripSourcePrefix(pt.str("note")).take(100)
                    val blocks = BlueprintSchemaTables.cleanBlocks(pt["blocks"], validIds, defaultBlocks, rng, logs)
                    converted += buildJsonObject {
                        put("range", rng)
                        put("threshold", "")
                        put("state", state)
                        put("mechanism", mech)
                        put("tone", normSensitivityTone("", state))
                        put("blocks", blocks.toJsonArray())
                        put("source", prov.wireValue)
                    }
                }
                if (converted.isNotEmpty()) {
                    logs += "检测到无实测单位的 0–100 假分数，已剥除伪量化并转为临界分档视图"
                    return buildJsonObject {
                        put("mode", "regime_threshold")
                        put("parameter", xLabel.ifEmpty { "参数变化档位" })
                        put("regimes", JsonArray(converted))
                    }
                }
                return null
            }

            val points = mutableListOf<JsonObject>()
            rawPoints.forEachIndexed { idx, el ->
                val pt = el as? JsonObject ?: return@forEachIndexed
                val prov = BlueprintSchemaTables.normProvenance(pt["source"])
                val xVal = BlueprintSchemaTables.stripSourcePrefix(pt.str("x").ifBlank { pt.str("beat") }.ifBlank { "点${idx + 1}" }).take(24)
                val rawY = (pt["y"] ?: pt["value"]) as? JsonPrimitive ?: return@forEachIndexed
                if (rawY.booleanOrNull != null) return@forEachIndexed
                val yVal = rawY.doubleOrNull ?: rawY.contentOrNull?.toDoubleOrNull() ?: return@forEachIndexed
                val note = BlueprintSchemaTables.stripSourcePrefix(pt.str("note").ifBlank { pt.str("emotion") }).take(100)
                val blocks = BlueprintSchemaTables.cleanBlocks(pt["blocks"], validIds, defaultBlocks, xVal, logs)
                points += buildJsonObject {
                    put("x", xVal)
                    put("y", yVal)
                    put("note", note)
                    put("blocks", blocks.toJsonArray())
                    put("source", prov.wireValue)
                }
            }
            if (points.isEmpty()) return null
            return buildJsonObject {
                put("mode", "numeric_curve")
                put("xLabel", xLabel.ifEmpty { "自变量" })
                put("yLabel", yLabel.ifEmpty { "响应量" })
                put("unit", unit)
                put("points", JsonArray(points))
            }
        }
        return null
    }

    private fun metricNumber(raw: JsonElement?): Double? {
        val prim = raw as? JsonPrimitive ?: return null
        if (prim.booleanOrNull != null) return null
        val num = prim.doubleOrNull ?: run {
            val cleaned = prim.contentOrNull?.trim()
                ?.replace(",", "")
                ?.replace("，", "")
                ?.replace("％", "%")
                ?: return null
            val match = BlueprintSchemaTables.metricNumRegex.find(cleaned) ?: return null
            match.value.toDoubleOrNull() ?: return null
        }
        if (!num.isFinite()) return null
        return round(num * 10_000.0) / 10_000.0
    }

    fun auditMetricData(
        rawData: JsonObject,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
    ): JsonObject? {
        val rawMode = rawData.str("mode").trim().lowercase()
        var mode = BlueprintSchemaTables.SOCIAL_METRIC_MODE_ALIASES[rawMode] ?: rawMode
        if (mode !in BlueprintSchemaTables.SOCIAL_METRIC_MODES) {
            mode = when {
                rawData["series"] is JsonArray || rawData["points"] is JsonArray -> "series"
                rawData["rows"] is JsonArray -> "comparison"
                rawData.str("reason").isNotBlank() || rawData.str("not_applicable_reason").isNotBlank() -> "not_applicable"
                else -> "series"
            }
        }

        if (mode == "not_applicable") {
            val reason = rawData.str("reason").ifBlank { rawData.str("not_applicable_reason") }.ifBlank { rawData.str("summary") }.trim()
            if (reason.isEmpty()) {
                logs += "not_applicable 缺少 reason，无法诚实退场，已转安全降级"
                return null
            }
            val highlights = mutableListOf<JsonObject>()
            val rawHighlights = (rawData["highlights"] as? JsonArray) ?: (rawData["items"] as? JsonArray)
            rawHighlights?.forEach { el ->
                if (highlights.size >= 4) return@forEach
                val item = el as? JsonObject ?: return@forEach
                val prov = BlueprintSchemaTables.normProvenance(item["source"])
                val txt = BlueprintSchemaTables.stripSourcePrefix(item.str("text").ifBlank { item.str("title") }.ifBlank { item.str("label") })
                if (txt.isEmpty()) return@forEach
                val blocks = BlueprintSchemaTables.cleanBlocks(item["blocks"] ?: item["block"], validIds, defaultBlocks, txt.take(10), logs)
                highlights += buildJsonObject {
                    put("text", txt.take(40))
                    put("blocks", blocks.toJsonArray())
                    put("source", prov.wireValue)
                }
            }
            if (highlights.isEmpty()) {
                logs += "not_applicable 缺少定性史例锚点，已补本章默认块号"
                highlights += buildJsonObject {
                    put("text", "本章以定性论述为主，无可比量化统计")
                    put("blocks", buildJsonArray { defaultBlocks.firstOrNull()?.let { add(JsonPrimitive(it)) } })
                    put("source", Provenance.SOURCE_TEXT.wireValue)
                }
            }
            logs += "本章未提供可对比的量化统计数据，已诚实返回 not_applicable"
            return buildJsonObject {
                put("mode", "not_applicable")
                put("reason", reason.take(160))
                put("highlights", JsonArray(highlights))
                put("yLabel", "")
                put("unit", "")
                put("series", buildJsonArray { })
            }
        }

        val rawYLabel = BlueprintSchemaTables.stripSourcePrefix(rawData.str("yLabel").ifBlank { rawData.str("ylabel") }.ifBlank { rawData.str("y_label") }).trim().take(24)
        var unit = rawData.str("unit").trim().take(12)
        if (unit.isEmpty()) {
            BlueprintSchemaTables.yLabelUnitRegex.find(rawYLabel)?.groupValues?.getOrNull(1)?.trim()?.let { unit = it }
        }
        val yLabel = rawYLabel.ifEmpty { "指标" }

        var rawSeries: List<JsonObject> = when (val s = rawData["series"]) {
            is JsonArray -> s.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(s)
            else -> emptyList()
        }
        if (rawSeries.isEmpty() && rawData["points"] is JsonArray) {
            val legacyPts = (rawData["points"] as JsonArray).mapNotNull { el ->
                val pt = el as? JsonObject ?: return@mapNotNull null
                buildJsonObject {
                    put("x", pt.str("beat").ifBlank { pt.str("x") }.ifBlank { pt.str("label") })
                    (pt["value"] ?: pt["tension"])?.let { put("value", it) }
                    put("note", pt.str("note").ifBlank { pt.str("emotion") })
                    pt["blocks"]?.let { put("blocks", it) }
                    pt["source"]?.let { put("source", it) }
                }
            }
            rawSeries = listOf(
                buildJsonObject {
                    put("name", rawData.str("seriesName").ifBlank { "指标" })
                    put("points", JsonArray(legacyPts))
                },
            )
            logs += "检测到旧缓存 points/beat/tension 结构，已按真实数值转为 series"
        }

        val auditedSeries = mutableListOf<JsonObject>()
        var totalPoints = 0
        rawSeries.take(BlueprintSchemaTables.SOCIAL_METRIC_MAX_SERIES).forEachIndexed { sIdx, rawS ->
            val rawPoints = rawS["points"] as? JsonArray ?: return@forEachIndexed
            val points = mutableListOf<JsonObject>()
            rawPoints.take(BlueprintSchemaTables.SOCIAL_METRIC_MAX_POINTS).forEachIndexed { pIdx, pEl ->
                val pt = pEl as? JsonObject ?: return@forEachIndexed
                val prov = BlueprintSchemaTables.normProvenance(pt["source"])
                val label = pt.str("x").ifBlank { pt.str("beat") }.ifBlank { pt.str("label") }
                    .ifBlank { pt.str("category") }.ifBlank { pt.str("time") }.ifBlank { "点${pIdx + 1}" }.trim()
                val value = metricNumber(pt["value"] ?: pt["tension"])
                if (value == null) {
                    logs += "指标图第 ${pIdx + 1} 个数据点缺少真实数值，已剔除（绝不补造）"
                    return@forEachIndexed
                }
                val note = BlueprintSchemaTables.stripSourcePrefix(pt.str("note").ifBlank { pt.str("emotion") }).take(60)
                if (prov != Provenance.SOURCE_TEXT || BlueprintSchemaTables.metricGuessNoteRegex.containsMatchIn(note)) {
                    logs += "指标图第 ${pIdx + 1} 个数据点不是原文直引数值（来源或备注含推测），已剔除：${label.take(12)}"
                    return@forEachIndexed
                }
                val blocks = BlueprintSchemaTables.cleanBlocks(pt["blocks"] ?: pt["block"], validIds, defaultBlocks, label.take(12).ifEmpty { "指标点" }, logs)
                points += buildJsonObject {
                    put("x", label.take(24))
                    put("value", value)
                    put("note", note)
                    put("blocks", blocks.toJsonArray())
                    put("source", prov.wireValue)
                }
            }
            if (points.isNotEmpty()) {
                val name = rawS.str("name").ifBlank { rawS.str("label") }.ifBlank { if (sIdx == 0) "指标" else "序列${sIdx + 1}" }
                auditedSeries += buildJsonObject {
                    put("name", name.trim().take(20))
                    put("points", JsonArray(points))
                }
                totalPoints += points.size
            }
        }

        if (rawSeries.size > BlueprintSchemaTables.SOCIAL_METRIC_MAX_SERIES) {
            logs += "指标序列超过 ${BlueprintSchemaTables.SOCIAL_METRIC_MAX_SERIES} 条，已保留前 ${BlueprintSchemaTables.SOCIAL_METRIC_MAX_SERIES} 条"
        }
        if (totalPoints < 2) {
            logs += "有效真实数据点不足 2 个，无法成图"
            return null
        }
        if (mode == "comparison" && auditedSeries.size < 2) {
            logs += "对比模式至少需要两组数字，已按单序列渲染"
            mode = "series"
        }
        return buildJsonObject {
            put("mode", mode)
            put("yLabel", yLabel)
            put("unit", unit)
            put("series", JsonArray(auditedSeries))
        }
    }

    fun auditQuadrantData(
        rawData: JsonObject,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
    ): JsonObject? {
        val rawQuads = rawData["quadrants"] as? JsonArray ?: return null
        if (rawQuads.isEmpty()) return null
        val validPos = listOf("q-top-left", "q-top-right", "q-bot-left", "q-bot-right")
        val quads = mutableListOf<JsonObject>()
        rawQuads.take(4).forEachIndexed { idx, el ->
            val q = el as? JsonObject ?: return@forEachIndexed
            val pos = q.str("pos").takeIf { it in validPos } ?: validPos[idx]
            val title = q.str("title").trim().ifEmpty { pos }
            val actionHint = BlueprintSchemaTables.stripSourcePrefix(q.str("action_hint").ifBlank { q.str("action") }).take(20)
            val items = mutableListOf<JsonObject>()
            (q["items"] as? JsonArray)?.forEach { itEl ->
                val it = itEl as? JsonObject ?: return@forEach
                val prov = BlueprintSchemaTables.normProvenance(it["source"])
                val txt = BlueprintSchemaTables.stripSourcePrefix(it.str("text"))
                if (txt.isEmpty()) return@forEach
                val blocks = BlueprintSchemaTables.cleanBlocks(it["blocks"], validIds, defaultBlocks, txt.take(10), logs)
                items += buildJsonObject {
                    put("text", txt)
                    put("blocks", blocks.toJsonArray())
                    put("source", prov.wireValue)
                }
            }
            val finalItems = if (items.size > BlueprintSchemaTables.QUADRANT_MAX_ITEMS) {
                logs += "象限 \"$title\" 原有 ${items.size} 条，已精简截断为前 ${BlueprintSchemaTables.QUADRANT_MAX_ITEMS} 条"
                items.take(BlueprintSchemaTables.QUADRANT_MAX_ITEMS)
            } else {
                items
            }
            quads += buildJsonObject {
                put("pos", pos)
                put("title", title)
                put("items", JsonArray(finalItems))
                if (actionHint.isNotEmpty()) put("action_hint", actionHint)
            }
        }
        return buildJsonObject {
            put("xAxis", rawData.str("xAxis").ifBlank { "横轴（低 → 高）" })
            put("yAxis", rawData.str("yAxis").ifBlank { "纵轴（低 → 高）" })
            put("quadrants", JsonArray(quads))
        }
    }
}
