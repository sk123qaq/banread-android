package app.banread.companion.internal

import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.ExtItem
import app.banread.model.ExtSection
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object BlueprintAuditor {

    fun auditRawResponse(
        rawText: String,
        validBlockIds: Set<BlockId>,
        fallbackBlockIds: List<BlockId>,
        requestedBlueprint: String = "",
        requestedAction: String = "",
    ): AuditedArtifact {
        val parsed = JsonRepair.parseObject(rawText)
        return auditJsonObject(
            parsed = parsed,
            rawText = rawText,
            validBlockIds = validBlockIds,
            fallbackBlockIds = fallbackBlockIds,
            requestedBlueprint = requestedBlueprint,
            requestedAction = requestedAction,
        )
    }

    fun auditJsonObject(
        parsed: JsonObject?,
        rawText: String = "",
        validBlockIds: Set<BlockId>,
        fallbackBlockIds: List<BlockId>,
        requestedBlueprint: String = "",
        requestedAction: String = "",
    ): AuditedArtifact {
        val validIds = validBlockIds.map { it.value }.toSet()
        val defaultBlocks = fallbackBlockIds
            .map { it.value }
            .filter { validIds.isEmpty() || it in validIds }
            .ifEmpty { validIds.sorted().take(1) }
            .ifEmpty { listOf("B01") }

        val logs = mutableListOf<String>()
        if (parsed == null) {
            return BlueprintExtensionAuditor.buildFallbackArtifact(
                caption = "模型输出未能解析为 JSON",
                summary = rawText.take(240),
                rawText = rawText,
                parsed = null,
                validIds = validIds,
                defaultBlocks = defaultBlocks,
                logs = logs,
            )
        }

        val caption = parsed.str("caption").trim().take(36).ifEmpty { "结构图解" }
        var readingNote = parsed.str("reading_note").trim().take(120)
        val summary = parsed.str("summary").trim()

        var bp = parsed.str("blueprint").trim()
        val legacyFamily = parsed.str("family").trim()
        if (bp.isEmpty()) {
            bp = BlueprintSchemaTables.LEGACY_FAMILY_TO_BLUEPRINT[legacyFamily] ?: requestedBlueprint.ifBlank { "flow_swimlane" }
            if (legacyFamily.isNotEmpty()) {
                logs += "兼容旧版 family='$legacyFamily'，已映射至蓝图 '$bp'"
            }
        }

        if (bp == "markdown_read_card" || ("markdown" in parsed && "data" !in parsed && "items" !in parsed && "sections" !in parsed)) {
            val md = parsed.str("markdown").ifBlank { summary }.ifBlank { rawText }
            if (logs.isEmpty()) logs += "Markdown伴读卡校验通过。"
            return AuditedArtifact.MarkdownReadCard(
                blueprint = "markdown_read_card",
                caption = caption,
                readingNote = readingNote,
                summary = summary,
                auditLog = logs,
                markdown = md,
            )
        }

        if (bp == "chapter_map") {
            val dataObj = parsed["data"] as? JsonObject ?: parsed
            val auditedMap = BlueprintGraphAuditors.auditChapterMapData(dataObj, validIds, defaultBlocks, logs)
            if (auditedMap != null) {
                if (logs.isEmpty()) logs += "全章知识地图字段与锚点审计通过。"
                return AuditedArtifact.StructuredDiagram(
                    blueprint = "chapter_map",
                    caption = caption,
                    readingNote = readingNote,
                    summary = summary,
                    auditLog = logs,
                    data = auditedMap,
                )
            }
        }

        val hasExtShape = bp in setOf("extension_dossier", "extension_checklist", "extension_glossary") || (
            "data" !in parsed &&
                listOf("sections", "items", "figures", "glossary").any { parsed[it] is JsonArray }
            )
        if (hasExtShape) {
            var rawSections = parsed["sections"] as? JsonArray
            if (rawSections == null && (parsed["figures"] is JsonArray || parsed["glossary"] is JsonArray)) {
                rawSections = buildJsonArray {
                    (parsed["figures"] as? JsonArray)?.let { figs ->
                        add(buildJsonObject {
                            put("id", "figures")
                            put("title", "出场人物与阵营速查")
                            put("items", figs)
                        })
                    }
                    (parsed["glossary"] as? JsonArray)?.let { gloss ->
                        add(buildJsonObject {
                            put("id", "glossary")
                            put("title", "关键制度·条约·名物注")
                            put("items", gloss)
                        })
                    }
                }
            }

            if (rawSections != null) {
                val sections = mutableListOf<ExtSection>()
                val flatItems = mutableListOf<ExtItem>()
                rawSections.forEachIndexed { idx, secEl ->
                    val sec = secEl as? JsonObject ?: return@forEachIndexed
                    val secItems = BlueprintExtensionAuditor.auditExtensionItems(
                        rawItems = sec["items"] as? JsonArray,
                        bp = bp,
                        validIds = validIds,
                        defaultBlocks = defaultBlocks,
                        logs = logs,
                    )
                    if (secItems.isNotEmpty()) {
                        flatItems += secItems
                        sections += ExtSection(
                            id = sec.str("id").trim().ifEmpty { "sec-${idx + 1}" },
                            title = sec.str("title").trim().ifEmpty { "分区 ${idx + 1}" },
                            items = secItems,
                        )
                    }
                }
                if (sections.isEmpty()) {
                    return BlueprintExtensionAuditor.buildFallbackArtifact(caption, summary, rawText, parsed, validIds, defaultBlocks, logs)
                }
                readingNote = BlueprintExtensionAuditor.tailorReadingNote(readingNote, requestedAction, caption, flatItems, logs)
                if (logs.isEmpty()) logs += "扩展分区卡片校验通过。"
                return AuditedArtifact.ExtensionDossier(
                    blueprint = bp.ifEmpty { "extension_dossier" },
                    caption = caption,
                    readingNote = readingNote,
                    summary = summary,
                    auditLog = logs,
                    sections = sections,
                    items = emptyList(),
                    variant = if (requestedAction == "actor_incentives") "actor_incentives" else null,
                    action = if (requestedAction == "actor_incentives") requestedAction else null,
                )
            }

            val items = BlueprintExtensionAuditor.auditExtensionItems(
                rawItems = parsed["items"] as? JsonArray,
                bp = bp,
                validIds = validIds,
                defaultBlocks = defaultBlocks,
                logs = logs,
            )
            if (items.isEmpty()) {
                return BlueprintExtensionAuditor.buildFallbackArtifact(caption, summary, rawText, parsed, validIds, defaultBlocks, logs)
            }
            readingNote = BlueprintExtensionAuditor.tailorReadingNote(readingNote, requestedAction, caption, items, logs)
            if (logs.isEmpty()) logs += "扩展卡片校验通过。"
            val sections = BlueprintExtensionAuditor.groupExtensionSections(items, requestedAction)
            return AuditedArtifact.ExtensionDossier(
                blueprint = bp.ifEmpty { "extension_dossier" },
                caption = caption,
                readingNote = readingNote,
                summary = summary,
                auditLog = logs,
                sections = sections,
                items = if (sections.isEmpty()) items else emptyList(),
                variant = if (requestedAction == "actor_incentives") "actor_incentives" else null,
                action = if (requestedAction == "actor_incentives") requestedAction else null,
            )
        }

        val rawData = parsed["data"] as? JsonObject
            ?: return BlueprintExtensionAuditor.buildFallbackArtifact(caption, summary, rawText, parsed, validIds, defaultBlocks, logs)

        val auditedData: JsonObject? = when (bp) {
            "spatial_route" -> BlueprintGraphAuditors.auditSpatialData(rawData, validIds, defaultBlocks, logs)
            in PromptCatalog.DAG_BLUEPRINTS -> BlueprintGraphAuditors.auditDagData(rawData, validIds, defaultBlocks, logs, bp)
            in PromptCatalog.MATRIX_BLUEPRINTS -> BlueprintChartMatrixAuditors.auditMatrixData(rawData, validIds, defaultBlocks, logs, bp)
            "sensitivity_chart" -> BlueprintChartMatrixAuditors.auditSensitivityData(rawData, validIds, defaultBlocks, logs)
            "metric_chart" -> BlueprintChartMatrixAuditors.auditMetricData(rawData, validIds, defaultBlocks, logs)
            in PromptCatalog.CURVE_BLUEPRINTS -> BlueprintChartMatrixAuditors.auditCurveData(rawData, validIds, defaultBlocks, logs)
            "parallel_timeline" -> BlueprintGraphAuditors.auditTimelineData(rawData, validIds, defaultBlocks, logs)
            "quadrant_matrix" -> BlueprintChartMatrixAuditors.auditQuadrantData(rawData, validIds, defaultBlocks, logs)
            else -> {
                val attempt = BlueprintGraphAuditors.auditDagData(rawData, validIds, defaultBlocks, logs, bp)
                if (attempt != null) bp = "flow_swimlane"
                attempt
            }
        }

        if (auditedData == null) {
            return BlueprintExtensionAuditor.buildFallbackArtifact(caption, summary, rawText, parsed, validIds, defaultBlocks, logs)
        }

        if (logs.isEmpty()) {
            logs += "蓝图字段、文本长度与正文锚点全部审计通过。"
        }
        return AuditedArtifact.StructuredDiagram(
            blueprint = bp,
            caption = caption,
            readingNote = readingNote,
            summary = summary,
            auditLog = logs,
            data = auditedData,
            variant = if (requestedAction == "actor_incentives") "actor_incentives" else null,
            action = if (requestedAction == "actor_incentives") requestedAction else null,
        )
    }
}
