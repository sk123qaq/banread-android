package app.banread.companion.internal

import app.banread.model.AuditedArtifact
import app.banread.model.BlockId
import app.banread.model.ExtItem
import app.banread.model.ExtSection
import app.banread.model.FallbackItem
import app.banread.model.Provenance
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

internal fun JsonObject.str(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun List<BlockId>.toJsonArray(): JsonArray =
    JsonArray(map { JsonPrimitive(it.value) })

internal object BlueprintExtensionAuditor {

    private fun normChecklistSection(raw: String): String {
        val sec = raw.trim().lowercase()
        if (sec.isEmpty()) return ""
        if (sec in setOf("before", "during", "redline")) return sec
        return when {
            listOf("前", "准备", "启动", "prereq", "pre").any { it in sec } -> "before"
            listOf("红线", "失效", "避坑", "边界", "警告", "stop", "risk", "pitfall").any { it in sec } -> "redline"
            listOf("中", "执行", "核验", "步骤", "操作", "check", "exec").any { it in sec } -> "during"
            else -> "during"
        }
    }

    fun auditExtensionItems(
        rawItems: JsonArray?,
        bp: String,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
    ): List<ExtItem> {
        if (rawItems == null) return emptyList()
        val items = mutableListOf<ExtItem>()
        for (el in rawItems) {
            val it = el as? JsonObject ?: continue
            val prov = BlueprintSchemaTables.normProvenance(it["source"])
            var term = BlueprintSchemaTables.stripSourcePrefix(it.str("term"))
            val name = BlueprintSchemaTables.stripSourcePrefix(it.str("name"))
            val title = BlueprintSchemaTables.stripSourcePrefix(it.str("title").ifBlank { it.str("text") }.ifBlank { term }.ifBlank { name })
            val pitfall = BlueprintSchemaTables.stripSourcePrefix(it.str("pitfall"))
            val caseText = BlueprintSchemaTables.stripSourcePrefix(it.str("case"))
            val rootCause = BlueprintSchemaTables.stripSourcePrefix(it.str("root_cause"))
            val fix = BlueprintSchemaTables.stripSourcePrefix(it.str("fix"))
            val rawBody = BlueprintSchemaTables.stripSourcePrefix(it.str("body").ifBlank { it.str("detail") })
            val intuition = BlueprintSchemaTables.stripSourcePrefix(it.str("intuition").ifBlank { it.str("analogy") })
            var definition = BlueprintSchemaTables.stripSourcePrefix(it.str("definition"))
            val symbol = BlueprintSchemaTables.cleanOriginalTerm(it["symbol"] ?: it["formula"] ?: it["original_term"])

            var body = if (bp == "extension_glossary" || term.isNotEmpty() || definition.isNotEmpty() || intuition.isNotEmpty()) {
                if (term.isEmpty()) term = title
                if (definition.isEmpty()) definition = rawBody
                if (intuition.isNotEmpty() && definition.isNotEmpty()) {
                    "$intuition — $definition".trim(' ', '—')
                } else {
                    definition.ifEmpty { intuition }.ifEmpty { rawBody }
                }
            } else {
                BlueprintSchemaTables.boundaryPrefixRegex.replace(rawBody, "").trim()
            }

            if (body.isEmpty() && (pitfall.isNotEmpty() || caseText.isNotEmpty() || rootCause.isNotEmpty() || fix.isNotEmpty())) {
                body = listOfNotNull(
                    pitfall.takeIf { it.isNotEmpty() }?.let { "误区：$it" },
                    caseText.takeIf { it.isNotEmpty() }?.let { "反例：$it" },
                    rootCause.takeIf { it.isNotEmpty() }?.let { "根因：$it" },
                    fix.takeIf { it.isNotEmpty() }?.let { "纠偏：$it" },
                ).joinToString(" · ")
            }

            val roleTag = BlueprintSchemaTables.stripSourcePrefix(it.str("role_tag")).take(16)
            val incentive = BlueprintSchemaTables.stripSourcePrefix(it.str("incentive")).take(60)
            val constraint = BlueprintSchemaTables.stripSourcePrefix(it.str("constraint")).take(60)
            val strategy = BlueprintSchemaTables.stripSourcePrefix(it.str("strategy")).take(70)
            if (body.isEmpty() && (incentive.isNotEmpty() || constraint.isNotEmpty() || strategy.isNotEmpty())) {
                body = listOfNotNull(
                    incentive.takeIf { it.isNotEmpty() }?.let { "激励：$it" },
                    constraint.takeIf { it.isNotEmpty() }?.let { "约束：$it" },
                    strategy.takeIf { it.isNotEmpty() }?.let { "策略：$it" },
                ).joinToString("；")
            }

            if (title.isEmpty() && body.isEmpty() && pitfall.isEmpty() && caseText.isEmpty() && rootCause.isEmpty() && fix.isEmpty()) {
                continue
            }

            val blocks = BlueprintSchemaTables.cleanBlocks(it["blocks"], validIds, defaultBlocks, title.ifEmpty { "扩展项" }, logs)
            val extras = linkedMapOf<String, String>()
            if (bp == "extension_glossary" || term.isNotEmpty() || definition.isNotEmpty() || intuition.isNotEmpty()) {
                extras["term"] = term
                extras["symbol"] = symbol
                extras["intuition"] = intuition
                extras["definition"] = definition
            }
            if (name.isNotEmpty()) extras["name"] = name
            if (pitfall.isNotEmpty()) extras["pitfall"] = pitfall
            if (caseText.isNotEmpty()) extras["case"] = caseText
            if (rootCause.isNotEmpty()) extras["root_cause"] = rootCause
            if (fix.isNotEmpty()) extras["fix"] = fix
            if (roleTag.isNotEmpty()) extras["role_tag"] = roleTag
            if (incentive.isNotEmpty()) extras["incentive"] = incentive
            if (constraint.isNotEmpty()) extras["constraint"] = constraint
            if (strategy.isNotEmpty()) extras["strategy"] = strategy
            val roleBadge = it.str("role_badge").trim().ifEmpty { roleTag }
            if (roleBadge.isNotEmpty()) extras["role_badge"] = roleBadge
            val stance = it.str("stance").trim()
            if (stance.isNotEmpty()) extras["stance"] = stance
            val workRef = it.str("work_ref").trim().take(60)
            if (workRef.isNotEmpty()) extras["work_ref"] = workRef
            val methodType = it.str("method_type").trim().take(20)
            if (methodType.isNotEmpty()) extras["method_type"] = methodType
            val biasTag = it.str("bias_tag").trim().take(20)
            if (biasTag.isNotEmpty()) extras["bias_tag"] = biasTag
            val biasType = it.str("bias_type").trim().take(20)
            if (biasType.isNotEmpty()) extras["bias_type"] = biasType
            val eraRegion = it.str("era_region").trim().take(24)
            if (eraRegion.isNotEmpty()) extras["era_region"] = eraRegion
            val rawSection = it.str("section").ifBlank { it.str("group") }.trim().take(24)
            val section = if (bp == "extension_checklist") normChecklistSection(rawSection) else rawSection
            if (section.isNotEmpty()) extras["section"] = section

            val checked = if (bp == "extension_checklist") {
                (it["checked"] as? JsonPrimitive)?.booleanOrNull ?: false
            } else {
                null
            }

            items += ExtItem(
                title = title,
                text = title,
                body = body,
                detail = body,
                blocks = blocks,
                source = prov,
                extraFields = extras,
                checked = checked,
            )
        }
        return items
    }

    fun tailorReadingNote(
        readingNote: String,
        action: String,
        caption: String,
        items: List<ExtItem>,
        logs: MutableList<String>,
    ): String {
        val note = readingNote.trim()
        val titles = items.take(2).mapNotNull { it.title.ifBlank { it.text }.trim().takeIf { s -> s.isNotEmpty() } }
        if (action == "method_audit" && (note.isEmpty() || BlueprintSchemaTables.METHOD_PLACEHOLDER_NOTE in note)) {
            if (BlueprintSchemaTables.METHOD_PLACEHOLDER_NOTE in note) logs += "检测到方法局限的通用占位 reading_note，已按本章证据链定制替换"
            return if (titles.isNotEmpty()) {
                "先看本章用「${titles.joinToString(" / ")}」等证据能推到哪一步".take(40)
            } else {
                "先看「$caption」的证据链与反事实缺口".take(40)
            }
        }
        if (action == "actor_incentives" && (note.isEmpty() || BlueprintSchemaTables.METHOD_PLACEHOLDER_NOTE in note)) {
            return if (titles.isNotEmpty()) {
                "盯住「${titles.joinToString(" / ")}」之间的激励错位与非预期后果".take(40)
            } else {
                "盯住「$caption」里的利益错位".take(40)
            }
        }
        if ((action == "sparring_dossier" || BlueprintSchemaTables.SPARRING_PLACEHOLDER_NOTE in note) && (note.isEmpty() || BlueprintSchemaTables.SPARRING_PLACEHOLDER_NOTE in note)) {
            if (BlueprintSchemaTables.SPARRING_PLACEHOLDER_NOTE in note) logs += "检测到泛泛占位 reading_note，已按本章交锋对象定制替换"
            return if (titles.isNotEmpty()) {
                "围绕「${titles.joinToString(" / ")}」把握本章论战靶子与思想实验".take(40)
            } else {
                "聚焦「$caption」拆解论战交锋与核心隐喻".take(40)
            }
        }
        if (action == "checklist" && (note.isEmpty() || BlueprintSchemaTables.CHECKLIST_PLACEHOLDER_NOTES.any { it in note })) {
            if (note.isNotEmpty()) logs += "检测到模板占位 reading_note，已按本章自检重点定制替换"
            return if (titles.isNotEmpty()) {
                "围绕「${titles.joinToString(" / ")}」核验启动条件与踩坑红线".take(40)
            } else {
                "对照「$caption」逐项核验落地前置条件与红线".take(40)
            }
        }
        if (action == "failure_postmortem" && (note.isEmpty() || BlueprintSchemaTables.POSTMORTEM_PLACEHOLDER_NOTES.any { it in note })) {
            if (note.isNotEmpty()) logs += "检测到模板占位 reading_note，已按本章失效案例定制替换"
            return if (titles.isNotEmpty()) {
                "聚焦「${titles.joinToString(" / ")}」反例，先排查常见误区再行动".take(40)
            } else {
                "对照「$caption」反例定位失效根因与纠偏动作".take(40)
            }
        }
        if (action == "boundary_check" || BlueprintSchemaTables.BOUNDARY_PLACEHOLDER_NOTE in note) {
            val stripped = BlueprintSchemaTables.boundaryPrefixRegex.replace(note, "").trim()
            if (stripped.isEmpty() || stripped == BlueprintSchemaTables.BOUNDARY_PLACEHOLDER_NOTE) {
                logs += "已剥离模板前缀「公式/规律失效提示」，定制本章边界导读"
                return if (titles.isNotEmpty()) {
                    "围绕「${titles.joinToString(" / ")}」把握范式演进与失效边界".take(40)
                } else {
                    "聚焦「$caption」厘清适用条件与极端边界".take(40)
                }
            }
            if (stripped != note) logs += "已剥离模板前缀「公式/规律失效提示：」"
            return stripped
        }
        return note
    }

    fun groupExtensionSections(items: List<ExtItem>, requestedAction: String): List<ExtSection> {
        if (requestedAction == "checklist" && items.none { !it.extraFields["section"].isNullOrBlank() }) {
            return emptyList()
        }
        var meta = BlueprintSchemaTables.EXTENSION_SECTION_META[requestedAction]
        if (meta == null) {
            val itemSecs = items.mapNotNull { it.extraFields["section"]?.trim()?.takeIf { s -> s.isNotEmpty() } }.toSet()
            for (actMeta in BlueprintSchemaTables.EXTENSION_SECTION_META.values) {
                val known = actMeta.map { it.first }.toSet()
                if (itemSecs.intersect(known).isNotEmpty()) {
                    meta = actMeta
                    break
                }
            }
        }
        if (meta == null) return emptyList()
        if (requestedAction == "boundary_check" && items.none { !it.extraFields["section"].isNullOrBlank() }) {
            return emptyList()
        }
        val titleById = meta.toMap()
        val idByTitle = meta.associate { it.second to it.first }
        val buckets = linkedMapOf<String, MutableList<ExtItem>>()
        meta.forEach { (sid, _) -> buckets[sid] = mutableListOf() }
        val fallbackSid = meta.first().first

        for (it in items) {
            var sid = it.extraFields["section"].orEmpty().trim()
            if (sid !in buckets) sid = idByTitle[sid].orEmpty()
            if (sid !in buckets) sid = fallbackSid
            buckets.getValue(sid) += it
        }
        return meta.mapNotNull { (sid, _) ->
            val list = buckets.getValue(sid)
            if (list.isEmpty()) null else ExtSection(id = sid, title = titleById.getValue(sid), items = list)
        }
    }

    fun buildFallbackArtifact(
        caption: String,
        summary: String,
        rawText: String,
        parsed: JsonObject?,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        logs: MutableList<String>,
    ): AuditedArtifact.FallbackList {
        val items = mutableListOf<FallbackItem>()
        val dataObj = parsed?.get("data") as? JsonObject
        if (dataObj != null) {
            val rawList = (dataObj["nodes"] as? JsonArray)
                ?: (dataObj["regimes"] as? JsonArray)
                ?: (dataObj["points"] as? JsonArray)
                ?: (dataObj["rows"] as? JsonArray)
                ?: (dataObj["highlights"] as? JsonArray)
            rawList?.forEach { el ->
                val entry = el as? JsonObject ?: return@forEach
                val prov = BlueprintSchemaTables.normProvenance(entry["source"])
                val label = BlueprintSchemaTables.stripSourcePrefix(
                    entry.str("label").ifBlank { entry.str("title") }.ifBlank { entry.str("state") }
                        .ifBlank { entry.str("range") }.ifBlank { entry.str("beat") }
                        .ifBlank { entry.str("x") }.ifBlank { entry.str("key") },
                )
                if (label.isEmpty()) return@forEach
                val detail = BlueprintSchemaTables.stripSourcePrefix(
                    entry.str("detail").ifBlank { entry.str("mechanism") }.ifBlank { entry.str("note") }
                        .ifBlank { entry.str("emotion") }.ifBlank {
                            listOf(entry.str("everyday"), entry.str("author")).filter { it.isNotEmpty() }.joinToString(" · ")
                        },
                )
                val blocks = BlueprintSchemaTables.cleanBlocks(entry["blocks"] ?: entry["block"], validIds, defaultBlocks, label.take(12), logs)
                items += FallbackItem(label = label, detail = detail, blocks = blocks, source = prov)
            }
        }
        if (items.isEmpty()) {
            val snippet = summary.ifBlank { rawText }.trim().ifEmpty { "模型未返回完整图表结构" }.take(160)
            val fallbackBlock = defaultBlocks.mapNotNull { runCatching { BlockId(it) }.getOrNull() }.take(1)
            items += FallbackItem(
                label = snippet,
                detail = "点击下方块号可直跳对应原文复核。",
                blocks = fallbackBlock,
                source = Provenance.SOURCE_TEXT,
            )
        }
        val notice = "由于原图节点超限或字段不完整，系统已自动降级为保留原段落锚点的结构化清单。"
        logs += "已触发 fallback_list 安全降级，确保不白屏且保留各条原文块锚点"
        return AuditedArtifact.FallbackList(
            caption = caption.ifBlank { "结构化阅读要点（已安全降级）" },
            readingNote = notice,
            summary = summary,
            auditLog = logs,
            fallbackNotice = notice,
            items = items,
        )
    }
}
