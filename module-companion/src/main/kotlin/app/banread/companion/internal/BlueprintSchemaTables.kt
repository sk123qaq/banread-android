package app.banread.companion.internal

import app.banread.model.BlockId
import app.banread.model.Provenance
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

internal object BlueprintSchemaTables {
    const val NODE_LABEL_LIMIT = 18
    const val EDGE_LABEL_LIMIT = 6
    const val SPATIAL_EDGE_LABEL_LIMIT = 14
    const val MAX_GRAPH_NODES = 16
    const val QUADRANT_MAX_ITEMS = 4
    const val SOCIAL_METRIC_MAX_SERIES = 4
    const val SOCIAL_METRIC_MAX_POINTS = 12
    const val SOCIAL_CONCEPT_MAX_BLOCKS = 3

    val blockIdRegex = Regex("""^B\d+$""")
    val sourcePrefixRegex = Regex("""^(?:【(?:原文|补充)】\s*|\[(?:原文|补充)\]\s*|(?:原文|补充对照|补充|延伸)\s*[:：]\s*)+""")
    val boundaryPrefixRegex = Regex("""^(?:公式/规律失效提示\s*[:：]\s*)+""")
    val emptyTermValues = setOf("无", "暂无", "无对应", "无原词", "none", "n/a", "na", "-", "—", "/")
    val timeBcRegex = Regex("""(?:公元前|前)\s*(\d{1,4})\s*年?""")
    val timeAdRegex = Regex("""(-?\d{1,4})\s*年""")
    val metricGuessNoteRegex = Regex("""示意|估算|中值|取中|补值|推测|推断|未见具体|未给(?:出)?具体""")
    val metricNumRegex = Regex("""[+-]?\d+(?:\.\d+)?""")
    val yLabelUnitRegex = Regex("""[（(]\s*([^（）()]{1,10})\s*[）)]""")
    val matrixCloneSplitRegex = Regex("""[：:｜|]""")
    val socialMethodCritiqueRegex = Regex("""(测量误区|测量偏差|测量局限|方法论反思|方法论局限|口径偏差|口径缺陷|统计口径之争|样本局限)""")

    const val SPARRING_PLACEHOLDER_NOTE = "先看清作者到底在反驳谁"
    const val BOUNDARY_PLACEHOLDER_NOTE = "公式/规律失效提示"
    const val METHOD_PLACEHOLDER_NOTE = "切忌把局部样本直接绝对化"
    val CHECKLIST_PLACEHOLDER_NOTES = listOf("适用前置条件", "动作转化", "行动自检清单")
    val POSTMORTEM_PLACEHOLDER_NOTES = listOf("避坑指南", "拆解反面案例", "反例与失效复盘")

    val ARGUMENT_ROLES = setOf("premise", "inference", "rebuttal", "conclusion", "condition")
    val LINEAGE_ROLES = setOf("predecessor", "ally", "mediator", "target", "author")
    val LINEAGE_RELATIONS = setOf("inherit", "transform", "critique", "contrast")
    val FLOW_ROLES = setOf("input", "action", "gate", "pitfall", "output")
    val DECISION_ROLES = setOf("diagnosis", "condition", "strategy", "fallback")
    val DERIVATION_ROLES = setOf("axiom", "condition", "lemma", "theorem", "observation", "hypothesis", "experiment", "finding")
    val DERIVATION_PARADIGMS = setOf("deductive", "experimental")
    val SYSTEM_FLOW_ROLES = setOf("input_energy", "component", "process", "bottleneck", "output_effect")
    val SENSITIVITY_TONES = setOf("stable", "critical", "breakdown")
    val POWER_ROLES = setOf("sovereign", "faction", "ally", "rival", "constraint")
    val POWER_RELATIONS = setOf("subordinate", "balance", "alliance", "hostile", "constraint")
    val SOCIAL_CAUSAL_ROLE_SET = setOf("driver", "policy", "mechanism", "outcome", "lockin")
    val SOCIAL_METRIC_MODES = setOf("series", "comparison", "not_applicable")
    val SOCIAL_METRIC_MODE_ALIASES = mapOf(
        "trend" to "series",
        "time_series" to "series",
        "timeseries" to "series",
        "line" to "series",
        "compare" to "comparison",
        "bar" to "comparison",
        "bars" to "comparison",
        "grouped_bar" to "comparison",
        "na" to "not_applicable",
        "none" to "not_applicable",
        "not_applicable" to "not_applicable",
    )
    val SPATIAL_ROLES = setOf(
        "capital", "fortress", "corridor", "neutral", "front",
        "home", "public", "threshold", "transit", "destination", "prop", "zone", "outside",
    )
    val SPATIAL_EDGE_KINDS = setOf("advance", "flank", "defense", "diplomacy", "move", "gaze", "barrier", "parallel")
    val BEAT_KINDS = setOf("setup", "foreshadow", "relief", "escalation", "climax", "aftermath")

    val DEFAULT_NODE_ROLE = mapOf(
        "power_hierarchy" to "faction",
        "historical_causality" to "mechanism",
        "flow_swimlane" to "action",
        "decision_tree" to "condition",
        "derivation_dag" to "lemma",
        "system_flow" to "process",
    )

    val LEGACY_FAMILY_TO_BLUEPRINT = mapOf(
        "flow" to "flow_swimlane",
        "tree" to "decision_tree",
        "argument" to "argument_map",
        "network" to "relation_graph",
        "timeline" to "flow_swimlane",
        "matrix" to "concept_matrix",
        "quantity" to "metric_chart",
    )

    val EXTENSION_SECTION_META: Map<String, List<Pair<String, String>>> = mapOf(
        "checklist" to listOf(
            "before" to "启动前准备",
            "during" to "执行与核验",
            "redline" to "失效边界与踩坑红线",
        ),
        "method_audit" to listOf(
            "evidence_method" to "研究方法与证据来源",
            "identification_bias" to "因果识别与样本局限",
            "evolution_boundary" to "后续学界演进与经典对照",
        ),
        "compare_context" to listOf(
            "historiography" to "史观与归因对撞",
            "blindspots" to "作者视角与史料盲区",
            "world_anchors" to "同代世界史横向锚点",
        ),
        "sparring_dossier" to listOf(
            "debate" to "核心论战交锋",
            "thought_experiment" to "思想实验与核心隐喻",
        ),
        "counterexample_lab" to listOf(
            "hidden_premise" to "隐含未言明前提",
            "counterexample" to "哲学反例与极端压力测试",
            "modern_boundary" to "当代现实映射与适用边界",
        ),
        "boundary_check" to listOf(
            "paradigm_shift" to "旧认知推翻与范式演进",
            "intuition_analogy" to "直观类比与物理直觉",
            "breakdown_boundary" to "极端失效条件与未解边界",
        ),
    )

    fun cleanBlocks(
        rawBlocks: JsonElement?,
        validIds: Set<String>,
        defaultBlocks: List<String>,
        hint: String,
        logs: MutableList<String>,
    ): List<BlockId> {
        val candidates = when (rawBlocks) {
            is JsonPrimitive -> listOfNotNull(rawBlocks.contentOrNull?.trim()?.takeIf { it.isNotEmpty() })
            is JsonArray -> rawBlocks.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            else -> emptyList()
        }
        val cleaned = mutableListOf<String>()
        for (bid in candidates) {
            if (!blockIdRegex.matches(bid)) {
                logs += "过滤非法块号格式 \"$bid\"（条目：$hint）"
                continue
            }
            if (validIds.isEmpty() || bid in validIds) {
                if (bid !in cleaned) cleaned += bid
            } else {
                logs += "过滤不存在块号 \"$bid\"（条目：$hint）"
            }
        }
        if (cleaned.isEmpty() && defaultBlocks.isNotEmpty()) {
            val fallback = defaultBlocks.first()
            cleaned += fallback
            if (candidates.isNotEmpty()) {
                logs += "\"$hint\" 锚点无效，已自动回退到 $fallback"
            }
        }
        return cleaned.mapNotNull { runCatching { BlockId(it) }.getOrNull() }
    }

    fun normProvenance(raw: JsonElement?): Provenance {
        val txt = (raw as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        return if (txt in setOf("补充", "ext", "external", "SUPPLEMENT")) {
            Provenance.SUPPLEMENT
        } else {
            Provenance.SOURCE_TEXT
        }
    }

    fun stripSourcePrefix(text: String): String =
        sourcePrefixRegex.replace(text, "").trim()

    fun cleanOriginalTerm(raw: JsonElement?): String {
        val txt = (raw as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (txt.isEmpty() || txt.lowercase() in emptyTermValues) return ""
        return txt.take(80)
    }

    fun parseSortYear(rawVal: JsonElement?, timeLabel: String): Int? {
        val prim = rawVal as? JsonPrimitive
        if (prim != null && prim.booleanOrNull == null) {
            prim.doubleOrNull?.let { return it.toInt() }
            prim.contentOrNull?.trim()?.toDoubleOrNull()?.let { return it.toInt() }
        }
        timeBcRegex.find(timeLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return -it }
        timeAdRegex.find(timeLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        return null
    }

    fun normLineageRole(raw: String): String {
        val r = raw.trim().lowercase()
        if (r in LINEAGE_ROLES) return r
        return mapOf(
            "premise" to "predecessor",
            "axiom" to "predecessor",
            "condition" to "mediator",
            "inference" to "mediator",
            "rebuttal" to "target",
            "rival" to "target",
            "conclusion" to "author",
        )[r] ?: "mediator"
    }

    fun normLineageRelation(raw: String, label: String): String {
        val r = raw.trim().lowercase()
        if (r in LINEAGE_RELATIONS) return r
        return when {
            listOf("批", "驳", "反", "敌", "拒", "破").any { it in label } -> "critique"
            listOf("改", "转", "修", "重", "化", "发展").any { it in label } -> "transform"
            listOf("对", "比", "异", "分", "参").any { it in label } -> "contrast"
            else -> "inherit"
        }
    }

    fun normFlowRole(raw: String): String {
        val r = raw.trim().lowercase()
        if (r in FLOW_ROLES) return r
        return mapOf(
            "premise" to "input", "axiom" to "input", "structural" to "input",
            "step" to "action", "inference" to "action", "lemma" to "action",
            "condition" to "gate", "mediator" to "gate",
            "rebuttal" to "pitfall", "risk" to "pitfall", "target" to "pitfall",
            "conclusion" to "output", "theorem" to "output", "outcome" to "output", "author" to "output",
        )[r] ?: "action"
    }

    fun normDecisionRole(raw: String): String {
        val r = raw.trim().lowercase()
        if (r in DECISION_ROLES) return r
        return mapOf(
            "premise" to "diagnosis", "axiom" to "diagnosis", "sovereign" to "diagnosis",
            "structural" to "diagnosis", "input" to "diagnosis",
            "condition" to "condition", "inference" to "condition", "gate" to "condition", "mediator" to "condition",
            "conclusion" to "strategy", "theorem" to "strategy", "action" to "strategy", "output" to "strategy", "author" to "strategy",
            "rebuttal" to "fallback", "risk" to "fallback", "pitfall" to "fallback", "target" to "fallback",
        )[r] ?: "condition"
    }

    fun normDerivationRole(raw: String): String {
        val r = raw.trim().lowercase()
        if (r in DERIVATION_ROLES) return r
        return mapOf(
            "premise" to "axiom", "inference" to "lemma", "conclusion" to "theorem",
            "rebuttal" to "condition", "constraint" to "condition",
            "structural" to "axiom", "trigger" to "observation", "mechanism" to "experiment", "consequence" to "finding",
        )[r] ?: "lemma"
    }

    fun normSystemFlowRole(raw: String): String {
        val r = raw.trim().lowercase()
        if (r in SYSTEM_FLOW_ROLES) return r
        return mapOf(
            "axiom" to "input_energy", "premise" to "input_energy", "observation" to "input_energy", "trigger" to "input_energy",
            "condition" to "bottleneck", "constraint" to "bottleneck", "rebuttal" to "bottleneck",
            "inference" to "process", "lemma" to "process", "mechanism" to "process", "experiment" to "process", "step" to "process",
            "conclusion" to "output_effect", "theorem" to "output_effect", "finding" to "output_effect",
            "consequence" to "output_effect", "outcome" to "output_effect",
        )[r] ?: "process"
    }

    fun normCausalPolarity(raw: String, label: String): String {
        val text = raw.trim().lowercase()
        if (text in setOf("+", "positive", "pos", "增强", "正向", "促进")) return "+"
        if (text in setOf("-", "negative", "neg", "抑制", "负向", "削弱")) return "-"
        val probe = "$text$label"
        return if (listOf("抑制", "削弱", "降低", "挤压", "负向", "递减", "抵消").any { it in probe }) "-" else "+"
    }

    fun isTruthy(el: JsonElement?): Boolean {
        val p = el as? JsonPrimitive ?: return false
        p.booleanOrNull?.let { return it }
        return p.contentOrNull?.trim()?.lowercase() in setOf("true", "1", "yes", "y", "是", "滞后")
    }
}
