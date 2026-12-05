package app.banread.app

import app.banread.app.ui.companion.CompanionArtifactFormatter
import app.banread.model.AuditedArtifact
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionArtifactFormatterTest {

    @Test
    fun `chapter_map formats sections, nodes, provenance, block anchors, and terms without raw json`() {
        val data = buildJsonObject {
            put(
                "sections",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("id", "sec-1")
                            put("title", "一、开埠前的贸易格局")
                            put("summary", "阐述白银流入与区域市场分工。")
                            put("blocks", JsonArray(listOf(JsonPrimitive("B01"), JsonPrimitive("B02"))))
                            put("source", "原文")
                            put(
                                "nodes",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("id", "u1")
                                            put("kind", "claim")
                                            put("importance", "core")
                                            put("summary", "白银内流推动江南手工业专业化")
                                            put("blocks", JsonArray(listOf(JsonPrimitive("B02"))))
                                            put("source", "原文")
                                        },
                                    )
                                    add(
                                        buildJsonObject {
                                            put("id", "u2")
                                            put("kind", "evidence")
                                            put("importance", "support")
                                            put("summary", "对照同期欧洲物价革命背景")
                                            put("blocks", JsonArray(listOf(JsonPrimitive("B03"))))
                                            put("source", "补充")
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "terms",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("term", "公行制度")
                            put("definition", "清代广州十三行垄断对外贸易的特许制度")
                            put("blocks", JsonArray(listOf(JsonPrimitive("B04"))))
                            put("source", "原文")
                        },
                    )
                },
            )
        }
        val artifact = AuditedArtifact.StructuredDiagram(
            blueprint = "chapter_map",
            caption = "第一章 导读地图",
            readingNote = "先看核心论点，再核对术语锚点",
            summary = "本章梳理白银流动与制度约束。",
            data = data,
        )

        val md = CompanionArtifactFormatter.formatArtifactAsMarkdown(artifact)
        assertFalse("Must never emit raw json fence", md.contains("```json"))
        assertTrue(md.startsWith("# 第一章 导读地图"))
        assertTrue(md.contains("本章梳理白银流动与制度约束。"))
        assertTrue(md.contains("> 先看核心论点，再核对术语锚点"))
        assertTrue(md.contains("## 一、开埠前的贸易格局"))
        assertTrue(md.contains("[原文]"))
        assertTrue(md.contains("[B01] [B02]"))
        assertTrue(md.contains("阐述白银流入与区域市场分工。"))
        assertTrue(md.contains("核心"))
        assertTrue(md.contains("白银内流推动江南手工业专业化"))
        assertTrue(md.contains("[补充]"))
        assertTrue(md.contains("## 核心术语"))
        assertTrue(md.contains("**公行制度**：清代广州十三行垄断对外贸易的特许制度"))
        assertTrue(md.contains("[B04]"))
    }

    @Test
    fun `dag and spatial_route format nodes, resolved edge labels, loops, and not_applicable reason`() {
        val dagData = buildJsonObject {
            put(
                "nodes",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("id", "N1")
                            put("role", "driver")
                            put("label", "税率提高")
                            put("detail", "地方加征摊派")
                            put("blocks", JsonArray(listOf(JsonPrimitive("B05"))))
                            put("source", "原文")
                        },
                    )
                    add(
                        buildJsonObject {
                            put("id", "N2")
                            put("role", "outcome")
                            put("label", "商路改道")
                            put("detail", "")
                            put("blocks", JsonArray(listOf(JsonPrimitive("B06"))))
                            put("source", "原文")
                        },
                    )
                },
            )
            put(
                "edges",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("from", "N1")
                            put("to", "N2")
                            put("label", "迫使")
                            put("note", "转入内河走私")
                        },
                    )
                },
            )
            put(
                "loops",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("id", "L1")
                            put("label", "税负-逃税正反馈")
                        },
                    )
                },
            )
        }
        val dagArtifact = AuditedArtifact.StructuredDiagram(
            blueprint = "causal_loop",
            caption = "财政因果回路",
            data = dagData,
        )
        val dagMd = CompanionArtifactFormatter.formatArtifactAsMarkdown(dagArtifact)
        assertFalse(dagMd.contains("```json"))
        assertTrue(dagMd.contains("## 要点"))
        assertTrue(dagMd.contains("税率提高"))
        assertTrue(dagMd.contains("地方加征摊派"))
        assertTrue(dagMd.contains("## 关系"))
        assertTrue(dagMd.contains("税率提高 → 商路改道"))
        assertTrue(dagMd.contains("迫使"))
        assertTrue(dagMd.contains("转入内河走私"))
        assertTrue(dagMd.contains("税负-逃税正反馈"))

        val naSpatial = AuditedArtifact.StructuredDiagram(
            blueprint = "spatial_route",
            caption = "空间路径",
            data = buildJsonObject {
                put("mode", "not_applicable")
                put("not_applicable_reason", "本章无显著地理迁徙。")
                put("nodes", JsonArray(emptyList()))
                put("edges", JsonArray(emptyList()))
            },
        )
        val naMd = CompanionArtifactFormatter.formatArtifactAsMarkdown(naSpatial)
        assertFalse(naMd.contains("```json"))
        assertTrue(naMd.contains("本章无显著地理迁徙。"))
    }

    @Test
    fun `matrix formats columns and rows cleanly without json`() {
        val matrixData = buildJsonObject {
            put(
                "columns",
                JsonArray(
                    listOf(
                        JsonPrimitive("概念"),
                        JsonPrimitive("日常理解"),
                        JsonPrimitive("作者界定"),
                        JsonPrimitive("边界说明"),
                    ),
                ),
            )
            put(
                "rows",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("key", "内卷化")
                            put("original_term", "involution")
                            put("everyday", "恶性竞争")
                            put("author", "无发展的增长")
                            put("extra", "受制于人地比")
                            put("blocks", JsonArray(listOf(JsonPrimitive("B07"))))
                            put("source", "原文")
                        },
                    )
                },
            )
        }
        val artifact = AuditedArtifact.StructuredDiagram(
            blueprint = "concept_matrix",
            caption = "核心概念对照",
            data = matrixData,
        )
        val md = CompanionArtifactFormatter.formatArtifactAsMarkdown(artifact)
        assertFalse(md.contains("```json"))
        assertTrue(md.contains("内卷化"))
        assertTrue(md.contains("involution"))
        assertTrue(md.contains("日常理解：恶性竞争"))
        assertTrue(md.contains("作者界定：无发展的增长"))
        assertTrue(md.contains("边界说明：受制于人地比"))
        assertTrue(md.contains("[B07]"))
    }

    @Test
    fun `curve, sensitivity, metric, timeline, quadrant, and generic json fallback format cleanly`() {
        val curveMd = CompanionArtifactFormatter.formatArtifactAsMarkdown(
            AuditedArtifact.StructuredDiagram(
                blueprint = "tension_curve",
                caption = "叙事张力",
                data = buildJsonObject {
                    put("yLabel", "冲突烈度")
                    put(
                        "points",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("beat", "夜审")
                                    put("tension", 85.0)
                                    put("emotion", "紧绷")
                                    put("note", "证词矛盾暴露")
                                    put("blocks", JsonArray(listOf(JsonPrimitive("B08"))))
                                    put("source", "原文")
                                },
                            )
                        },
                    )
                },
            ),
        )
        assertFalse(curveMd.contains("```json"))
        assertTrue(curveMd.contains("夜审"))
        assertTrue(curveMd.contains("紧绷"))
        assertTrue(curveMd.contains("证词矛盾暴露"))

        val sensitivityMd = CompanionArtifactFormatter.formatArtifactAsMarkdown(
            AuditedArtifact.StructuredDiagram(
                blueprint = "sensitivity_chart",
                caption = "相变临界",
                data = buildJsonObject {
                    put("mode", "regime_threshold")
                    put("parameter", "白银供给")
                    put(
                        "regimes",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("range", "低流入")
                                    put("threshold", "低于年均百吨")
                                    put("state", "通缩")
                                    put("mechanism", "银贵钱贱拖累税赋")
                                    put("tone", "critical")
                                    put("blocks", JsonArray(listOf(JsonPrimitive("B09"))))
                                    put("source", "原文")
                                },
                            )
                        },
                    )
                },
            ),
        )
        assertFalse(sensitivityMd.contains("```json"))
        assertTrue(sensitivityMd.contains("白银供给"))
        assertTrue(sensitivityMd.contains("低流入"))
        assertTrue(sensitivityMd.contains("通缩"))
        assertTrue(sensitivityMd.contains("银贵钱贱拖累税赋"))

        val metricMd = CompanionArtifactFormatter.formatArtifactAsMarkdown(
            AuditedArtifact.StructuredDiagram(
                blueprint = "metric_chart",
                caption = "关税趋势",
                data = buildJsonObject {
                    put("mode", "series")
                    put("yLabel", "关税")
                    put("unit", "万两")
                    put(
                        "series",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("name", "粤海关")
                                    put(
                                        "points",
                                        buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("x", "1760")
                                                    put("value", 45.0)
                                                    put("note", "一口通商后")
                                                    put("blocks", JsonArray(listOf(JsonPrimitive("B10"))))
                                                    put("source", "原文")
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            ),
        )
        assertFalse(metricMd.contains("```json"))
        assertTrue(metricMd.contains("粤海关"))
        assertTrue(metricMd.contains("1760"))
        assertTrue(metricMd.contains("45"))
        assertTrue(metricMd.contains("万两"))

        val timelineMd = CompanionArtifactFormatter.formatArtifactAsMarkdown(
            AuditedArtifact.StructuredDiagram(
                blueprint = "parallel_timeline",
                caption = "平行年表",
                data = buildJsonObject {
                    put("lanes", JsonArray(listOf(JsonPrimitive("清廷"), JsonPrimitive("英方"))))
                    put(
                        "rows",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("time", "1793年")
                                    put(
                                        "cells",
                                        buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("title", "拒绝通商")
                                                    put("note", "乾隆敕谕")
                                                    put("blocks", JsonArray(listOf(JsonPrimitive("B11"))))
                                                    put("source", "原文")
                                                },
                                            )
                                            add(JsonNull)
                                        },
                                    )
                                },
                            )
                        },
                    )
                    put(
                        "aftermath",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("title", "外交僵局")
                                    put("body", "双方认知错位深化")
                                    put("blocks", JsonArray(listOf(JsonPrimitive("B12"))))
                                    put("source", "原文")
                                },
                            )
                        },
                    )
                },
            ),
        )
        assertFalse(timelineMd.contains("```json"))
        assertTrue(timelineMd.contains("1793年"))
        assertTrue(timelineMd.contains("清廷"))
        assertTrue(timelineMd.contains("拒绝通商"))
        assertTrue(timelineMd.contains("外交僵局"))

        val quadrantMd = CompanionArtifactFormatter.formatArtifactAsMarkdown(
            AuditedArtifact.StructuredDiagram(
                blueprint = "quadrant_matrix",
                caption = "策略四象限",
                data = buildJsonObject {
                    put("xAxis", "成本（低 → 高）")
                    put("yAxis", "收益（低 → 高）")
                    put(
                        "quadrants",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("pos", "q-top-right")
                                    put("title", "高收益高成本")
                                    put("action_hint", "审慎推进")
                                    put(
                                        "items",
                                        buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("text", "制度重塑")
                                                    put("blocks", JsonArray(listOf(JsonPrimitive("B13"))))
                                                    put("source", "原文")
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            ),
        )
        assertFalse(quadrantMd.contains("```json"))
        assertTrue(quadrantMd.contains("高收益高成本"))
        assertTrue(quadrantMd.contains("审慎推进"))
        assertTrue(quadrantMd.contains("制度重塑"))

        val genericMd = CompanionArtifactFormatter.formatArtifactAsMarkdown(
            AuditedArtifact.StructuredDiagram(
                blueprint = "custom_unknown",
                caption = "未知蓝图",
                data = buildJsonObject {
                    put("topic", "制度演化")
                    put(
                        "details",
                        buildJsonObject {
                            put("cause", "财政压力")
                        },
                    )
                },
            ),
        )
        assertFalse(genericMd.contains("```json"))
        assertTrue(genericMd.contains("制度演化"))
        assertTrue(genericMd.contains("财政压力"))
    }

    @Test
    fun `formatArtifactContextSummary uses readable formatted text instead of raw json`() {
        val artifact = AuditedArtifact.StructuredDiagram(
            blueprint = "chapter_map",
            caption = "导读地图",
            summary = "梳理核心脉络",
            data = buildJsonObject {
                put(
                    "sections",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("title", "核心命题")
                                put("summary", "制度变迁的动力")
                                put("blocks", JsonArray(listOf(JsonPrimitive("B01"))))
                                put("source", "原文")
                                put("nodes", JsonArray(emptyList()))
                            },
                        )
                    },
                )
                put("terms", JsonArray(emptyList()))
            },
        )
        val ctx = CompanionArtifactFormatter.formatArtifactContextSummary(artifact, maxChars = 120)
        assertFalse(ctx.contains("{\"sections\""))
        assertTrue(ctx.contains("核心命题"))
        assertTrue(ctx.contains("制度变迁的动力"))
    }

    @Test
    fun `generic json fallback bounds recursion depth on deeply nested objects and arrays`() {
        var nested: JsonObject = buildJsonObject { put("leaf", "deep_leaf_value") }
        for (level in 11 downTo 1) {
            val child = nested
            nested = buildJsonObject {
                put(
                    "level_$level",
                    buildJsonArray {
                        add(child)
                    },
                )
            }
        }
        val artifact = AuditedArtifact.StructuredDiagram(
            blueprint = "custom_deep",
            caption = "深层嵌套蓝图",
            data = nested,
        )
        val md = CompanionArtifactFormatter.formatArtifactAsMarkdown(artifact)
        assertFalse(md.contains("```json"))
        assertTrue(md.contains("level_1"))
        assertFalse("Deeply nested leaf beyond depth limit should be truncated", md.contains("deep_leaf_value"))
        assertTrue(md.contains("已截断"))
    }
}
