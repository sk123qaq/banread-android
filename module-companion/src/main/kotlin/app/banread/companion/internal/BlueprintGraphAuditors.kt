package app.banread.companion.internal

import app.banread.model.Provenance
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.math.round

internal object BlueprintGraphAuditors {

    fun auditDagData(
        rawData: JsonObject,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
        blueprint: String,
    ): JsonObject? {
        if (blueprint in setOf("lineage_dag", "flow_swimlane", "system_flow") &&
            rawData.str("mode").trim().lowercase() == "not_applicable"
        ) {
            val defaultNa = when (blueprint) {
                "flow_swimlane" -> "本章属理念综述或概念阐发，未包含可复用的先后操作步骤。"
                "system_flow" -> "本章属纯公理或概念推演，未涉及实体实验装置、物理过程或演化迭代机制。"
                else -> "本章集中展开内部论证或对话，未涉及外部思想家或学派谱系。"
            }
            val reason = rawData.str("not_applicable_reason").ifBlank { rawData.str("reason") }.trim().ifBlank { defaultNa }
            logs += "$blueprint 判定当前章节不适用该流程模型，已返回 not_applicable 提示"
            return buildJsonObject {
                put("mode", "not_applicable")
                put("reason", reason)
                put("not_applicable_reason", reason)
                put("nodes", buildJsonArray { })
                put("edges", buildJsonArray { })
            }
        }

        val rawNodes = rawData["nodes"] as? JsonArray ?: return null
        if (rawNodes.isEmpty()) return null
        if (rawNodes.size > BlueprintSchemaTables.MAX_GRAPH_NODES) {
            logs += "节点数 ${rawNodes.size} 超出单图上限 ${BlueprintSchemaTables.MAX_GRAPH_NODES}，触发结构化清单降级"
            return null
        }

        val fallbackRole = if (blueprint == "causal_loop") "mechanism" else BlueprintSchemaTables.DEFAULT_NODE_ROLE[blueprint] ?: "inference"
        val nodes = mutableListOf<JsonObject>()
        val nodeIds = hashSetOf<String>()
        val droppedCritique = mutableListOf<String>()

        rawNodes.forEachIndexed { idx, el ->
            val item = el as? JsonObject ?: return@forEachIndexed
            val nid = item.str("id").trim().ifEmpty { "N${idx + 1}" }
            val prov = BlueprintSchemaTables.normProvenance(item["source"])
            val rawLabel = BlueprintSchemaTables.stripSourcePrefix(item.str("label").ifBlank { item.str("title") }.ifBlank { nid })
            if (blueprint == "causal_loop" && BlueprintSchemaTables.socialMethodCritiqueRegex.containsMatchIn(rawLabel)) {
                droppedCritique += rawLabel
                return@forEachIndexed
            }
            var detail = BlueprintSchemaTables.stripSourcePrefix(item.str("detail").ifBlank { item.str("note") })
            val label = if (rawLabel.length > BlueprintSchemaTables.NODE_LABEL_LIMIT) {
                detail = if (detail.isNotEmpty()) "$rawLabel · $detail" else rawLabel
                logs += "节点 \"$nid\" 标题超过 ${BlueprintSchemaTables.NODE_LABEL_LIMIT} 字，已自动分流至 detail"
                rawLabel.take(BlueprintSchemaTables.NODE_LABEL_LIMIT) + "…"
            } else {
                rawLabel
            }
            val blocks = BlueprintSchemaTables.cleanBlocks(item["blocks"] ?: item["block"], validIds, defaultBlocks, label, logs)
            val rawRole = item.str("role").trim().ifEmpty { fallbackRole }
            val role = when (blueprint) {
                "argument_map" -> rawRole.lowercase().takeIf { it in BlueprintSchemaTables.ARGUMENT_ROLES } ?: "inference"
                "lineage_dag" -> BlueprintSchemaTables.normLineageRole(rawRole)
                "flow_swimlane" -> BlueprintSchemaTables.normFlowRole(rawRole)
                "decision_tree" -> BlueprintSchemaTables.normDecisionRole(rawRole)
                "derivation_dag" -> BlueprintSchemaTables.normDerivationRole(rawRole)
                "system_flow" -> BlueprintSchemaTables.normSystemFlowRole(rawRole)
                "power_hierarchy" -> if (rawRole in BlueprintSchemaTables.POWER_ROLES) rawRole else fallbackRole
                "causal_loop" -> rawRole.lowercase().takeIf { it in BlueprintSchemaTables.SOCIAL_CAUSAL_ROLE_SET } ?: "mechanism"
                else -> rawRole.ifEmpty { fallbackRole }
            }
            nodeIds += nid
            nodes += buildJsonObject {
                put("id", nid)
                put("role", role)
                put("label", label)
                put("detail", detail)
                put("blocks", blocks.toJsonArray())
                put("source", prov.wireValue)
                item.str("camp").trim().take(24).takeIf { it.isNotEmpty() }?.let { put("camp", it) }
                item.str("arc").trim().take(60).takeIf { it.isNotEmpty() }?.let { put("arc", it) }
            }
        }
        if (nodes.isEmpty()) return null
        if (droppedCritique.isNotEmpty()) {
            logs += "已剔除混入因果链的方法论评价/测量误区节点：${droppedCritique.take(3).joinToString("、")}"
        }

        val edges = mutableListOf<JsonObject>()
        (rawData["edges"] as? JsonArray)?.forEach { edgeEl ->
            val edge = edgeEl as? JsonObject ?: return@forEach
            val src = edge.str("from").trim()
            val dst = edge.str("to").trim()
            if (src !in nodeIds || dst !in nodeIds) return@forEach
            val rawLbl = edge.str("label").trim()
            var note = edge.str("note").trim()
            val shortLbl = if (rawLbl.length > BlueprintSchemaTables.EDGE_LABEL_LIMIT) {
                note = if (note.isNotEmpty()) "$rawLbl · $note" else rawLbl
                val s = rawLbl.take(BlueprintSchemaTables.EDGE_LABEL_LIMIT) + "…"
                logs += "边 \"$src→$dst\" 标签超长，已收缩为 \"$s\""
                s
            } else {
                rawLbl
            }
            edges += buildJsonObject {
                put("from", src)
                put("to", dst)
                put("label", shortLbl)
                put("note", note)
                val relType = edge.str("relation_type").trim()
                if (relType in BlueprintSchemaTables.POWER_RELATIONS) put("relation_type", relType)
                val relKind = edge.str("rel_kind").trim()
                if (relKind.isNotEmpty()) put("rel_kind", relKind)
                if (blueprint == "lineage_dag") {
                    put("relation", BlueprintSchemaTables.normLineageRelation(edge.str("relation").ifBlank { relType }, shortLbl))
                }
                if (blueprint == "causal_loop") {
                    put("polarity", BlueprintSchemaTables.normCausalPolarity(edge.str("polarity"), shortLbl))
                    if (BlueprintSchemaTables.isTruthy(edge["delay"])) put("delay", true)
                }
            }
        }

        if (blueprint == "decision_tree" && nodes.size >= 5) {
            val outDeg = edges.groupingBy { it.str("from") }.eachCount()
            if (outDeg.values.none { it >= 2 }) {
                logs += "决策树未检出多分支条件节点，已保留结构供核对"
            }
        }

        return buildJsonObject {
            put("nodes", JsonArray(nodes))
            put("edges", JsonArray(edges))
            when (blueprint) {
                "lineage_dag" -> put("mode", "lineage")
                "flow_swimlane", "system_flow" -> put("mode", "flow")
                "derivation_dag" -> {
                    val p = rawData.str("paradigm").trim().lowercase()
                    val paradigm = if (p in BlueprintSchemaTables.DERIVATION_PARADIGMS) {
                        p
                    } else {
                        val expRoles = setOf("observation", "hypothesis", "experiment", "finding")
                        if (nodes.any { it.str("role") in expRoles }) "experimental" else "deductive"
                    }
                    put("paradigm", paradigm)
                }
                "causal_loop" -> {
                    val rawLoops = rawData["loops"] as? JsonArray
                    if (rawLoops != null && rawLoops.isNotEmpty()) {
                        val loops = mutableListOf<JsonObject>()
                        rawLoops.take(4).forEachIndexed { idx, lEl ->
                            val lbl: String
                            val lid: String
                            when (lEl) {
                                is JsonPrimitive -> {
                                    lbl = lEl.contentOrNull?.trim().orEmpty()
                                    lid = ""
                                }
                                is JsonObject -> {
                                    lbl = lEl.str("label").ifBlank { lEl.str("name") }.ifBlank { lEl.str("title") }.trim()
                                    lid = lEl.str("id").trim()
                                }
                                else -> return@forEachIndexed
                            }
                            if (lbl.isNotEmpty()) {
                                loops += buildJsonObject {
                                    put("id", lid.ifEmpty { "L${idx + 1}" }.take(8))
                                    put("label", lbl.take(24))
                                }
                            }
                        }
                        if (rawLoops.size > 4) {
                            logs += "反馈环 ${rawLoops.size} 条超出上限 4，已保留前 4 条"
                        }
                        if (loops.isNotEmpty()) put("loops", JsonArray(loops))
                    }
                }
            }
        }
    }

    private fun clampPct(raw: JsonElement?, defaultVal: Double = 50.0): Double {
        val num = (raw as? JsonPrimitive)?.doubleOrNull
            ?: (raw as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
            ?: defaultVal
        val clamped = num.coerceIn(0.0, 100.0)
        return round(clamped * 10.0) / 10.0
    }

    fun auditSpatialData(
        rawData: JsonObject,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
    ): JsonObject? {
        val mode = rawData.str("mode").trim().lowercase()
        val rawNodes = rawData["nodes"] as? JsonArray
        if (mode == "not_applicable" || (rawData.str("not_applicable_reason").isNotBlank() && (rawNodes == null || rawNodes.isEmpty()))) {
            val reason = rawData.str("not_applicable_reason").trim()
                .ifEmpty { "本章无显著物理空间转换、地缘约束或舞台调度，无需强行绘制空间图。" }
                .take(180)
            return buildJsonObject {
                put("mode", "not_applicable")
                put("not_applicable_reason", reason)
                put("nodes", buildJsonArray { })
                put("edges", buildJsonArray { })
            }
        }

        val litMode = mode in setOf("route_map", "stage_blocking")
        val hasCoords = rawNodes?.any { el ->
            val nd = el as? JsonObject ?: return@any false
            nd["x"] != null && nd["y"] != null && nd["x"] !is JsonNull && nd["y"] !is JsonNull
        } == true

        if (!litMode && !hasCoords) {
            if (rawNodes == null || rawNodes.isEmpty()) return null
            logs += "兼容旧版无坐标空间图缓存，按拓扑模式渲染"
            return auditDagData(rawData, validIds, defaultBlocks, logs, "spatial_route")
        }

        if (rawNodes == null || rawNodes.isEmpty()) return null
        if (rawNodes.size > BlueprintSchemaTables.MAX_GRAPH_NODES) {
            logs += "空间节点数 ${rawNodes.size} 超出单图上限 ${BlueprintSchemaTables.MAX_GRAPH_NODES}，触发结构化清单降级"
            return null
        }

        val nodes = mutableListOf<JsonObject>()
        val nodeIds = hashSetOf<String>()
        val xs = mutableListOf<Double>()
        val ys = mutableListOf<Double>()

        rawNodes.forEachIndexed { idx, el ->
            val item = el as? JsonObject ?: return@forEachIndexed
            val rawX = item["x"] as? JsonPrimitive
            val rawY = item["y"] as? JsonPrimitive
            val x: Double
            val y: Double
            if (!litMode) {
                val parsedX = rawX?.takeIf { it.booleanOrNull == null }?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
                val parsedY = rawY?.takeIf { it.booleanOrNull == null }?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
                if (parsedX == null || parsedY == null) {
                    logs += "空间节点 ${item.str("id").ifBlank { "${idx + 1}" }} 坐标缺失或非数字，已跳过"
                    return@forEachIndexed
                }
                x = clampPct(JsonPrimitive(parsedX))
                y = clampPct(JsonPrimitive(parsedY))
            } else {
                x = clampPct(rawX, 18.0 + (idx % 4) * 21.0)
                y = clampPct(rawY, 20.0 + (idx / 4) * 28.0)
            }

            val nid = item.str("id").trim().ifEmpty { "S${idx + 1}" }
            val prov = BlueprintSchemaTables.normProvenance(item["source"])
            val rawLabel = BlueprintSchemaTables.stripSourcePrefix(item.str("label").ifBlank { item.str("title") }.ifBlank { nid })
            var detail = BlueprintSchemaTables.stripSourcePrefix(item.str("detail").ifBlank { item.str("note") })
            val label = if (rawLabel.length > BlueprintSchemaTables.NODE_LABEL_LIMIT) {
                detail = if (detail.isNotEmpty()) "$rawLabel · $detail" else rawLabel
                logs += "空间节点 \"$nid\" 标题超过 ${BlueprintSchemaTables.NODE_LABEL_LIMIT} 字，已自动分流至 detail"
                rawLabel.take(BlueprintSchemaTables.NODE_LABEL_LIMIT) + "…"
            } else {
                rawLabel
            }
            val blocks = BlueprintSchemaTables.cleanBlocks(item["blocks"] ?: item["block"], validIds, defaultBlocks, label, logs)
            val defaultRole = when {
                mode == "stage_blocking" -> "zone"
                litMode -> "public"
                else -> "corridor"
            }
            val role = item.str("role").trim().takeIf { it in BlueprintSchemaTables.SPATIAL_ROLES } ?: defaultRole
            val zone = item.str("zone").trim().take(20)
            nodeIds += nid
            xs += x
            ys += y
            nodes += buildJsonObject {
                put("id", nid)
                put("label", label)
                put("x", x)
                put("y", y)
                put("role", role)
                put("detail", detail)
                put("blocks", blocks.toJsonArray())
                put("source", prov.wireValue)
                if (zone.isNotEmpty() || !litMode) put("zone", zone)
            }
        }

        if (nodes.isEmpty()) return null
        if (nodes.size >= 3 && (xs.max() - xs.min() < 8.0) && (ys.max() - ys.min() < 8.0)) {
            logs += "空间节点坐标过度聚拢且缺少二维分布，触发结构化清单降级"
            return null
        }

        val edgeLimit = if (!litMode) BlueprintSchemaTables.SPATIAL_EDGE_LABEL_LIMIT else BlueprintSchemaTables.EDGE_LABEL_LIMIT
        val defaultKind = if (litMode) "move" else "advance"
        val edges = mutableListOf<JsonObject>()
        (rawData["edges"] as? JsonArray)?.forEach { edgeEl ->
            val edge = edgeEl as? JsonObject ?: return@forEach
            val src = edge.str("from").trim()
            val dst = edge.str("to").trim()
            if (src !in nodeIds || dst !in nodeIds) return@forEach
            val rawLbl = edge.str("label").trim()
            var note = edge.str("note").trim()
            val shortLbl = if (rawLbl.length > edgeLimit) {
                note = if (note.isNotEmpty()) "$rawLbl · $note" else rawLbl
                val s = rawLbl.take(edgeLimit) + "…"
                if (litMode) logs += "边 \"$src→$dst\" 标签超长，已收缩为 \"$s\""
                s
            } else {
                rawLbl
            }
            val kind = edge.str("kind").trim().takeIf { it in BlueprintSchemaTables.SPATIAL_EDGE_KINDS } ?: defaultKind
            val routeGroup = edge.str("route_group").trim()
            val actor = edge.str("actor").trim().take(16)
            edges += buildJsonObject {
                put("from", src)
                put("to", dst)
                put("label", shortLbl)
                put("note", note)
                put("kind", kind)
                if (routeGroup.isNotEmpty() || !litMode) put("route_group", routeGroup)
                if (actor.isNotEmpty()) put("actor", actor)
            }
        }

        val cleanMode = if (mode in setOf("campaign", "geopolitics", "route_map", "stage_blocking")) mode else "geopolitics"
        return buildJsonObject {
            put("mode", cleanMode)
            put("nodes", JsonArray(nodes))
            put("edges", JsonArray(edges))
            rawData.str("scope_note").trim().takeIf { it.isNotEmpty() }?.let { put("scope_note", it) }
            rawData.str("stage_desc").trim().take(60).takeIf { it.isNotEmpty() }?.let { put("stage_desc", it) }
        }
    }

    fun auditTimelineData(
        rawData: JsonObject,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
    ): JsonObject? {
        val lanes = (rawData["lanes"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
        val rawRows = rawData["rows"] as? JsonArray
        if (lanes.isEmpty() || rawRows == null || rawRows.isEmpty()) return null

        val rows = mutableListOf<Pair<Int?, JsonObject>>()
        for (rEl in rawRows) {
            val row = rEl as? JsonObject ?: continue
            val timeLbl = row.str("time").trim().ifEmpty { "时间点" }
            val sortYear = BlueprintSchemaTables.parseSortYear(row["sort_year"], timeLbl)
            val rawCells = row["cells"] as? JsonArray
            val cells = buildJsonArray {
                for (idx in lanes.indices) {
                    val cell = rawCells?.getOrNull(idx) as? JsonObject
                    if (cell == null) {
                        add(JsonNull)
                    } else {
                        val prov = BlueprintSchemaTables.normProvenance(cell["source"])
                        val title = BlueprintSchemaTables.stripSourcePrefix(cell.str("title")).ifEmpty { "事件" }
                        val note = BlueprintSchemaTables.stripSourcePrefix(cell.str("note"))
                        val blocks = BlueprintSchemaTables.cleanBlocks(cell["blocks"], validIds, defaultBlocks, title, logs)
                        add(
                            buildJsonObject {
                                put("title", title)
                                put("note", note)
                                put("blocks", blocks.toJsonArray())
                                put("source", prov.wireValue)
                            },
                        )
                    }
                }
            }
            val rowObj = buildJsonObject {
                put("time", timeLbl)
                put("cells", cells)
                if (sortYear != null) put("sort_year", sortYear)
            }
            rows += sortYear to rowObj
        }
        if (rows.isEmpty()) return null

        val datedYears = rows.mapNotNull { it.first }
        val isOutOfOrder = datedYears.size >= 2 && (1 until datedYears.size).any { datedYears[it] < datedYears[it - 1] }
        val sortedRows = if (isOutOfOrder) {
            logs += "时间轴检测到年份逆序，已按 sort_year 自动重排"
            rows.withIndex()
                .sortedWith(compareBy({ if (it.value.first != null) 0 else 1 }, { it.value.first ?: 0 }, { it.index }))
                .map { it.value.second }
        } else {
            rows.map { it.second }
        }

        val aftermathList = mutableListOf<JsonObject>()
        (rawData["aftermath"] as? JsonArray)?.forEach { el ->
            val af = el as? JsonObject ?: return@forEach
            val prov = BlueprintSchemaTables.normProvenance(af["source"])
            val title = BlueprintSchemaTables.stripSourcePrefix(af.str("title").ifBlank { af.str("name") })
            val body = BlueprintSchemaTables.stripSourcePrefix(af.str("body").ifBlank { af.str("detail") }.ifBlank { af.str("note") })
            if (title.isEmpty() && body.isEmpty()) return@forEach
            val blocks = BlueprintSchemaTables.cleanBlocks(af["blocks"], validIds, defaultBlocks, title.ifEmpty { "后世回响" }, logs)
            aftermathList += buildJsonObject {
                put("title", title)
                put("body", body)
                put("blocks", blocks.toJsonArray())
                put("source", prov.wireValue)
            }
        }

        return buildJsonObject {
            put("lanes", JsonArray(lanes.map { JsonPrimitive(it) }))
            put("rows", JsonArray(sortedRows))
            if (aftermathList.isNotEmpty()) put("aftermath", JsonArray(aftermathList))
        }
    }

    fun auditChapterMapData(
        rawData: JsonObject,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
    ): JsonObject? {
        val rawSections = rawData["sections"] as? JsonArray
        val rawTerms = rawData["terms"] as? JsonArray
        if (rawSections == null && rawTerms == null) return null

        val sections = mutableListOf<JsonObject>()
        rawSections?.forEachIndexed { sIdx, el ->
            val sec = el as? JsonObject ?: return@forEachIndexed
            val secBlocks = BlueprintSchemaTables.cleanBlocks(sec["block_ids"] ?: sec["blocks"], validIds, defaultBlocks, sec.str("title").ifBlank { "节拍${sIdx + 1}" }, logs)
            val nodes = mutableListOf<JsonObject>()
            (sec["nodes"] as? JsonArray)?.forEachIndexed { nIdx, nEl ->
                val nd = nEl as? JsonObject ?: return@forEachIndexed
                val nBlocks = BlueprintSchemaTables.cleanBlocks(nd["block_ids"] ?: nd["blocks"], validIds, defaultBlocks, nd.str("summary").take(12), logs)
                val prov = BlueprintSchemaTables.normProvenance(nd["source"])
                nodes += buildJsonObject {
                    put("id", nd.str("id").ifBlank { "u${nIdx + 1}" })
                    put("kind", nd.str("kind").ifBlank { "claim" })
                    put("importance", nd.str("importance").ifBlank { "support" })
                    put("summary", nd.str("summary"))
                    put("blocks", nBlocks.toJsonArray())
                    put("source", prov.wireValue)
                }
            }
            sections += buildJsonObject {
                put("id", sec.str("id").ifBlank { "sec-${sIdx + 1}" })
                put("title", sec.str("title").ifBlank { "未命名节拍" })
                put("summary", sec.str("summary"))
                put("blocks", secBlocks.toJsonArray())
                put("source", Provenance.SOURCE_TEXT.wireValue)
                put("nodes", JsonArray(nodes))
            }
        }

        val terms = mutableListOf<JsonObject>()
        rawTerms?.forEach { el ->
            val t = el as? JsonObject ?: return@forEach
            val termName = t.str("term").trim()
            if (termName.isEmpty()) return@forEach
            val tBlocks = BlueprintSchemaTables.cleanBlocks(t["blocks"] ?: t["source_block"], validIds, defaultBlocks, termName, logs)
            val prov = BlueprintSchemaTables.normProvenance(t["source"])
            terms += buildJsonObject {
                put("term", termName)
                put("definition", t.str("definition"))
                put("blocks", tBlocks.toJsonArray())
                put("source", prov.wireValue)
            }
        }
        return buildJsonObject {
            put("sections", JsonArray(sections))
            put("terms", JsonArray(terms))
        }
    }
}
