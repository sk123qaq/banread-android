package app.banread.model

import app.banread.model.registry.CompanionProfileSpecs
import app.banread.model.registry.ProfileRegistry
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CompanionGuideAndProfileSpecTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `CompanionGuide round-trips through polymorphic AuditedArtifact serializer`() {
        val original: AuditedArtifact = AuditedArtifact.CompanionGuide(
            caption = "第一章 · 三态伴读",
            readType = "social",
            model = "gpt-test",
            elapsedMs = 1234L,
            genreLabel = "制度分析",
            readMinutes = "15–20 分钟",
            conceptTerms = listOf("交易成本", "合约执行"),
            people = listOf(
                CompanionPerson(name = "诺斯", stance = "新制度经济学", role = "界定制度约束", blockId = "B02"),
            ),
            pre = CompanionPre(
                opening = "本章讨论制度为何决定长期绩效。",
                stops = listOf(
                    CompanionStop(title = "问题提出", pctLabel = "0–30%", pctSpan = 30, desc = "先立核心问题", blockId = "B01"),
                ),
                questions = listOf(
                    CompanionQuestion(q = "规则由谁执行？", hint = "留意中后段的执行成本", blockId = "B04"),
                ),
                glossary = listOf(
                    CompanionPreGlossaryItem(term = "产权", def = "界定收益归属的规则"),
                ),
                scopeNote = "读前先搭框架。",
            ),
            during = CompanionDuring(
                notes = listOf(
                    CompanionDuringNote(
                        blockIds = listOf("B01", "B02"),
                        title = "开篇立论",
                        pctLabel = "1–35%",
                        action = "界定问题",
                        actionKind = "primary",
                        move = "从交易摩擦切入。",
                        terms = listOf(
                            CompanionDuringTerm(
                                key = "交易成本",
                                group = "concept",
                                kind = "quote",
                                inline = false,
                                label = "核心概念",
                                def = "达成与执行契约的代价。",
                            ),
                        ),
                        quotes = listOf(
                            CompanionDuringQuote(blockId = "B02", text = "制度降低不确定性", note = "主线定义"),
                        ),
                        uncertain = "作者对早期样本持保留。",
                        nextTip = "后文转入历史比较。",
                    ),
                ),
            ),
            post = CompanionPost(
                coreThesis = "规则通过降低不确定性促进协作。",
                hooks = listOf(
                    CompanionHook(
                        kindLabel = "核心观点",
                        kind = "primary",
                        headline = "制度是博弈规则",
                        quote = "制度降低不确定性",
                        blockId = "B02",
                        sectionLabel = "§ 1 · 35%",
                    ),
                ),
                tensions = listOf(
                    CompanionTension(
                        title = "效率 vs 既得利益",
                        tag = "张力",
                        tagKind = "primary",
                        leftTitle = "效率导向",
                        leftBody = "降低交易摩擦",
                        rightTitle = "既有权力",
                        rightBody = "维持分配格局",
                        deadlock = "规则往往并非最优。",
                        blockId = "B03",
                    ),
                ),
                debunked = listOf(
                    CompanionDebunked(
                        claim = "市场总能自发演化至最优",
                        finding = "历史路径存在锁定效应",
                        quote = "制度降低不确定性",
                        blockId = "B02",
                        sectionLabel = "§ 2 · 60%",
                    ),
                ),
                evidence = CompanionEvidence(
                    method = "历史比较与制度分析",
                    limits = listOf("样本集中于西欧"),
                ),
                uncertainties = listOf(
                    CompanionUncertainty(topic = "文化信念度量", note = "难以量化", blockId = "B05"),
                ),
                scopeNote = "聚焦核心命题。",
            ),
        )

        val encoded = json.encodeToString(AuditedArtifact.serializer(), original)
        val decoded = json.decodeFromString(AuditedArtifact.serializer(), encoded)
        assertTrue(decoded is AuditedArtifact.CompanionGuide)
        assertEquals(original, decoded)
    }

    @Test
    fun `all 7 book types expose exact APK post_tools without compare_context`() {
        val registry = ProfileRegistry.loadFromClasspath()
        assertEquals(7, CompanionProfileSpecs.allReadTypes.size)

        val expectedPostTools = mapOf(
            "practical" to listOf("checklist", "decision_tree"),
            "literature" to listOf("relation_graph", "imagery"),
            "history" to listOf("parallel_timeline"),
            "science" to listOf("derivation_dag", "sensitivity_chart"),
            "philosophy" to listOf("argument_map", "lineage_dag", "term_contrast"),
            "social" to listOf("causal_loop", "metric_chart"),
            "visual" to emptyList(),
        )

        for ((rt, expectedKeys) in expectedPostTools) {
            val spec = registry.companionSpec(ReadProfileId(rt))
            assertEquals(expectedKeys, spec.postTools.map { it.key }, "postTools mismatch for $rt")
            assertFalse(
                spec.postTools.any { it.key == "compare_context" || it.label.contains("他书") },
                "compare_context must be excluded for APK on $rt",
            )
        }

        val practical = registry.companionSpec(ReadProfileId("practical"))
        assertFalse(practical.showCoreThesis)
        assertFalse(practical.showEvidenceNote)
        assertEquals("", practical.tensionsLabel)
        assertEquals("常见误区", practical.debunkedLabel)

        val social = registry.companionSpec(ReadProfileId("social"))
        assertTrue(social.showCoreThesis)
        assertTrue(social.showEvidenceNote)
        assertEquals("核心张力", social.tensionsLabel)

        val phil = registry.companionSpec(ReadProfileId("philosophy"))
        assertTrue(phil.showCoreThesis)
        assertEquals("核心命题 / 立场", phil.coreThesisLabel)
        assertEquals("论证路径与隐含前提", phil.evidenceNoteLabel)

        val litDrama = registry.companionSpec(ReadProfileId("literature"), "drama")
        assertEquals("默认不剧透", litDrama.questionsBadge)
        assertTrue(litDrama.subKindHint.contains("戏剧"))
    }
}
