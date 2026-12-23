package app.banread.model.registry

import app.banread.model.ReadProfileId
import app.banread.model.ToolId
import kotlinx.serialization.Serializable

@Serializable
data class PostToolHint(
    val kind: String,
    val key: String,
    val label: String,
) {
    val toolId: ToolId get() = ToolId(key)
}

@Serializable
data class CompanionProfileSpec(
    val readType: String,
    val name: String,
    val postTools: List<PostToolHint> = emptyList(),
    val debunkedLabel: String = "误区澄清",
    val debunkedBadge: String = "作者实证",
    val uncertainLabel: String = "作者没下死话的地方",
    val tensionsLabel: String = "核心张力",
    val tensionsHint: String = "确有核心张力或立场冲突时写 1–3 组，纯概念分类或无冲突可返回 []",
    val tensionsTitleHint: String = "张力标题，如：① A vs B",
    val tensionsDeadlockHint: String = "核心两难或结论",
    val peopleLabel: String = "出场人物",
    val termBadge: String = "背景与术语",
    val questionsBadge: String = "先想再读",
    val showCoreThesis: Boolean = false,
    val showEvidenceNote: Boolean = false,
    val coreThesisLabel: String = "核心论点",
    val coreThesisHint: String = "1–2句（≤90字），概括本章到底想证明什么（前提 → 机制 → 结论）",
    val evidenceNoteLabel: String = "证据与方法",
    val evidenceMethodLabel: String = "主要证据与方法",
    val evidenceLimitsLabel: String = "识别与样本局限",
    val evidenceMethodHint: String =
        "≤75字，标明本章主要依赖哪类证据与方法（宏观统计/田野访谈/历史比较/政策文本/思辨推演等）",
    val evidenceLimitsHint: String = "≤65字，1–2条最关键的识别偏差、样本/地域局限或时代前提（无则 []）",
    val termBgHint: String = "生僻专名、背景术语、缩略语或典故等需要扫障的词",
    val actionExamples: String = "提出问题/概念界定/推进论证/案例举证/反例限定/收束总结",
    val peopleHint: String = "本章实际出场或被重点讨论的核心人物/关键群体（4–8 位）",
    val extraRule: String = "",
    val subKindHint: String = "",
)

object CompanionProfileSpecs {
    private const val DEFAULT_READ_TYPE = "social"

    val LITERATURE_SUBKIND_HINTS: Map<String, String> = mapOf(
        "fiction" to "小说：宜把握情节连贯与人物命运演变，先沉浸再结构复盘。",
        "drama" to "戏剧：把文本还原为舞台，留意人物动作、停顿神态与潜台词。",
        "poetry" to "抒情诗：先连读捕获全篇基调，再重音体会高频意象与节奏冲突。",
        "essay" to "散文随笔（边界体裁）：默认按文学意象与抒情结构伴读，亦可一键切为「历史书」或「哲学书」。",
    )

    private val specsByType: Map<String, CompanionProfileSpec> = mapOf(
        "practical" to CompanionProfileSpec(
            readType = "practical",
            name = "实用型书",
            postTools = listOf(
                PostToolHint("extension", "checklist", "自检清单"),
                PostToolHint("diagram", "decision_tree", "决策树"),
            ),
            debunkedLabel = "常见误区",
            debunkedBadge = "反例警示",
            uncertainLabel = "适用边界与待验证处",
            tensionsLabel = "",
            tensionsHint = "实用型书无需强造对决，返回空数组 []",
            peopleLabel = "核心主体 / 角色",
            termBadge = "术语与工具",
            termBgHint = "专业术语、指标缩略语、工具名或行业黑话等需要扫障的词",
            actionExamples = "定义目标/步骤拆解/决策分流/案例复盘/避坑警示/收束总结",
            peopleHint = "本章涉及的核心案例主体、角色或代表人物（无具体人物则返回 []）",
        ),
        "literature" to CompanionProfileSpec(
            readType = "literature",
            name = "想象文学",
            postTools = listOf(
                PostToolHint("diagram", "relation_graph", "人物关系"),
                PostToolHint("extension", "imagery", "意象与细读"),
            ),
            debunkedLabel = "误读提醒",
            debunkedBadge = "文本依据",
            uncertainLabel = "留白与未解处",
            tensionsLabel = "核心冲突",
            tensionsHint = "戏剧/小说有真实人物或价值冲突时写 1–3 组，抒情诗或散文无明显冲突返回 []",
            tensionsTitleHint = "冲突标题，如：① A vs B",
            tensionsDeadlockHint = "冲突焦点或未解张力",
            termBadge = "背景与典故",
            questionsBadge = "默认不剧透",
            termBgHint = "典故、方言旧词、器物名、地名或时代文化背景词",
            actionExamples = "铺陈起势/视角切换/冲突升级/伏笔埋设/意象呼应/情绪骤转/留白收束",
            peopleHint = "正文实际出场或直接对话的角色（4–8 位，严禁剧透后续命运）；" +
                "不含译注人物与仅作论据顺带提及的历史/文学典故，无则 []",
            extraRule = "严禁剧透本章之后尚未揭晓的真凶、秘密、结局或反转，所有分析严格限定在本章原文范围内。",
        ),
        "history" to CompanionProfileSpec(
            readType = "history",
            name = "历史书",
            postTools = listOf(
                PostToolHint("diagram", "parallel_timeline", "时间轴"),
            ),
            debunkedLabel = "史料辨伪",
            debunkedBadge = "作者实证",
            uncertainLabel = "作者没下死话的地方",
            tensionsLabel = "核心张力对决",
            tensionsHint = "确有权力/史观/路径对决时写 2–4 组，无则 []",
            tensionsTitleHint = "对决标题，如：① A vs B",
            tensionsDeadlockHint = "共同困局或史论结论",
            termBadge = "背景与典故",
            questionsBadge = "默认不剧透",
            termBgHint = "生僻历史名词、官制、典故、年号等需要扫障的词",
            actionExamples = "立论/冲突推进/反事实推演/史料证伪/结构溯源/历史镜像/首尾回扣",
            peopleHint = "本章实际出场或被重点讨论的核心人物/关键群体（4–8 位）",
        ),
        "science" to CompanionProfileSpec(
            readType = "science",
            name = "科学与数学",
            postTools = listOf(
                PostToolHint("diagram", "derivation_dag", "推导链"),
                PostToolHint("diagram", "sensitivity_chart", "临界与参数"),
            ),
            debunkedLabel = "旧说澄清",
            debunkedBadge = "科学依据",
            uncertainLabel = "适用边界与未解处",
            tensionsLabel = "",
            tensionsHint = "科学推导章无需硬凑对决，返回空数组 []",
            peopleLabel = "涉及学者 / 团队",
            termBadge = "术语与符号",
            showCoreThesis = true,
            showEvidenceNote = true,
            coreThesisLabel = "核心结论 / 规律",
            coreThesisHint = "1–2句（≤90字），概括本章最终推出的科学结论、定理或物理规律（勿写推导流水账）",
            evidenceNoteLabel = "理想化前提与检验依据",
            evidenceMethodLabel = "关键前提与检验方式",
            evidenceLimitsLabel = "成立条件与失效边界",
            evidenceMethodHint = "≤75字，点明本章依赖哪些理想化前提/公理与检验方式（观测/实验/思想实验/数学推导等）",
            evidenceLimitsHint = "≤65字，1–2条会让上述结论失效或需修正的极端条件/近似假设（无则 []）",
            termBgHint = "前置物理/数学/工程专有术语、实验装置专名、符号公式（如 ΔS≥0、F=ma）或物理常数；" +
                "严禁收录分子、蒸汽机、惩罚、减刑、井字棋、猜硬币、我的手表等日常常识词或普通短语",
            actionExamples = "提出问题/公理假设/观测举证/推导展开/临界分析/实验验证/边界收束",
            peopleHint = "实质推进理论、实验或工程的学者、学派或研究团队（纯公式/概念无人物则返回 []）；" +
                "不含顺带引用的非科学历史人物或文学典故",
            extraRule = "涉及数值、单位与公式必须忠实于原文，严禁编造原文没有的定量结果或推导结论。",
        ),
        "philosophy" to CompanionProfileSpec(
            readType = "philosophy",
            name = "哲学书",
            postTools = listOf(
                PostToolHint("diagram", "argument_map", "论证树"),
                PostToolHint("diagram", "lineage_dag", "思想谱系"),
                PostToolHint("diagram", "term_contrast", "词义辨析"),
            ),
            debunkedLabel = "常见误读",
            debunkedBadge = "论证辨析",
            uncertainLabel = "作者未定论与留白",
            tensionsLabel = "核心论辩",
            tensionsHint = "确有实质思想/学派/命题交锋时写 1–3 组；" +
                "勿把“地位衰落但影响仍大”等两面并存或普通并列硬凑成对决，纯词典或考据无交锋返回 []",
            tensionsTitleHint = "论辩标题，如：① A vs B",
            tensionsDeadlockHint = "核心分歧或结论",
            peopleLabel = "涉及思想家 / 学派",
            termBadge = "原词与背景",
            showCoreThesis = true,
            showEvidenceNote = true,
            coreThesisLabel = "核心命题 / 立场",
            coreThesisHint = "1–2句（≤90字），概括作者本章到底立了什么核心命题与立场（勿写成章节目录）",
            evidenceNoteLabel = "论证路径与隐含前提",
            evidenceMethodLabel = "主要论证方式 / 思想实验",
            evidenceLimitsLabel = "隐含前提与潜在反驳",
            evidenceMethodHint = "≤75字，点明本章主要靠哪些论证路径、概念辨析、经典文本考据或思想实验立论",
            evidenceLimitsHint = "≤65字，1–2条最关键的隐含未言明前提、潜在反例或适用边界（无则 []）",
            termBgHint = "外文/古文短词术语（不收整句引文）、哲学史专名、学派名或作者特定技术术语；" +
                "排除自然科学、科学方法、金饭碗等常见学科/日常词",
            actionExamples = "概念界定/提出论点/前提铺设/反驳靶子/思想实验/论证推进/边界收束",
            peopleHint = "本章实际讨论的思想家、论敌、神话原型或哲学学派（4–8 位，纯词条无焦点人物则 []）",
        ),
        "social" to CompanionProfileSpec(
            readType = "social",
            name = "社会科学",
            postTools = listOf(
                PostToolHint("diagram", "causal_loop", "因果回路"),
                PostToolHint("diagram", "metric_chart", "实证数据"),
            ),
            debunkedLabel = "误区澄清",
            debunkedBadge = "作者辨析",
            uncertainLabel = "作者没下死话的地方",
            tensionsLabel = "核心张力",
            tensionsHint = "确有制度/立场/因果两难张力时写 1–3 组；单纯概念分类对比不硬凑，无则 []",
            peopleLabel = "关键行动者 / 学者",
            termBadge = "制度与背景",
            showCoreThesis = true,
            showEvidenceNote = true,
            termBgHint = "特定制度名、专有经济/政治/法律/心理术语、缩略语或时代背景词",
            actionExamples = "界定问题/机制拆解/数据举证/案例对照/制度分析/局限提示/首尾回扣",
            peopleHint = "本章核心行动者/利益主体（写明激励与约束）或被重点引述的学者（写明核心主张）（4–8 位）",
        ),
        "visual" to CompanionProfileSpec(
            readType = "visual",
            name = "图册与视觉",
            postTools = emptyList(),
            debunkedLabel = "常见误读",
            debunkedBadge = "图注依据",
            uncertainLabel = "图注缺失与待考处",
            tensionsLabel = "",
            tensionsHint = "图册与设定集无需强造对决，返回空数组 []",
            peopleLabel = "画师 / 工艺与题材",
            termBadge = "技法与名词",
            termBgHint = "技法名、材料名词、流派名、器物或典故词",
            actionExamples = "主题交代/图注梳理/技法点拨/源流考据/细节对照",
            peopleHint = "本章涉及的画师、工匠、流派代表或题材角色（无具体人物则返回 []）",
            extraRule = "当前仅提供文字与图注，未输入图片像素；严禁臆造画面配色、笔触或构图细节。",
        ),
    )

    val allReadTypes: List<String> = specsByType.keys.toList()

    fun forReadType(readType: String, subKind: String? = null): CompanionProfileSpec {
        val base = specsByType[readType.trim().lowercase()] ?: specsByType.getValue(DEFAULT_READ_TYPE)
        val cleanSub = subKind?.trim()?.lowercase().orEmpty()
        val subHint = if (base.readType == "literature" && cleanSub.isNotEmpty()) {
            LITERATURE_SUBKIND_HINTS[cleanSub].orEmpty()
        } else {
            ""
        }
        return base.copy(subKindHint = subHint)
    }

    fun forReadType(readType: ReadProfileId, subKind: String? = null): CompanionProfileSpec =
        forReadType(readType.raw, subKind)
}
