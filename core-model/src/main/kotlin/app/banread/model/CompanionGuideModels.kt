package app.banread.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class CompanionPerson(
    val name: String,
    val stance: String = "",
    val role: String,
    @SerialName("block_id")
    val blockId: String = "",
)

@Serializable
data class CompanionStop(
    val title: String,
    @SerialName("pct_label")
    val pctLabel: String = "",
    @SerialName("pct_span")
    val pctSpan: Int = 20,
    val desc: String = "",
    @SerialName("block_id")
    val blockId: String = "",
)

@Serializable
data class CompanionQuestion(
    val q: String,
    val hint: String = "",
    @SerialName("block_id")
    val blockId: String = "",
)

@Serializable
data class CompanionPreGlossaryItem(
    val term: String,
    val def: String = "",
    val kind: String = "context",
)

@Serializable
data class CompanionPre(
    val opening: String = "",
    val stops: List<CompanionStop> = emptyList(),
    val questions: List<CompanionQuestion> = emptyList(),
    val glossary: List<CompanionPreGlossaryItem> = emptyList(),
    @SerialName("scope_note")
    val scopeNote: String = "",
)

@Serializable
data class CompanionDuringTerm(
    val key: String,
    val group: String = "background",
    val kind: String = "context",
    val inline: Boolean = true,
    val label: String = "",
    val def: String = "",
)

@Serializable
data class CompanionDuringQuote(
    @SerialName("block_id")
    val blockId: String = "",
    val text: String,
    val note: String = "",
)

@Serializable
data class CompanionDuringNote(
    @SerialName("block_ids")
    val blockIds: List<String> = emptyList(),
    val title: String,
    @SerialName("pct_label")
    val pctLabel: String = "",
    val action: String = "",
    @SerialName("action_kind")
    val actionKind: String = "primary",
    val move: String = "",
    val terms: List<CompanionDuringTerm> = emptyList(),
    val quotes: List<CompanionDuringQuote> = emptyList(),
    val uncertain: String = "",
    @SerialName("next_tip")
    val nextTip: String = "",
)

@Serializable
data class CompanionDuring(
    val notes: List<CompanionDuringNote> = emptyList(),
)

@Serializable
data class CompanionHook(
    @SerialName("kind_label")
    val kindLabel: String = "要点",
    val kind: String = "primary",
    val headline: String,
    val quote: String = "",
    @SerialName("block_id")
    val blockId: String = "",
    @SerialName("section_label")
    val sectionLabel: String = "",
)

@Serializable
data class CompanionTension(
    val title: String,
    val tag: String = "",
    @SerialName("tag_kind")
    val tagKind: String = "primary",
    @SerialName("left_title")
    val leftTitle: String = "",
    @SerialName("left_body")
    val leftBody: String = "",
    @SerialName("right_title")
    val rightTitle: String = "",
    @SerialName("right_body")
    val rightBody: String = "",
    val deadlock: String = "",
    @SerialName("block_id")
    val blockId: String = "",
)

@Serializable
data class CompanionDebunked(
    val claim: String,
    val finding: String = "",
    val quote: String = "",
    @SerialName("block_id")
    val blockId: String = "",
    @SerialName("section_label")
    val sectionLabel: String = "",
)

@Serializable
data class CompanionUncertainty(
    val topic: String,
    val note: String = "",
    val quote: String = "",
    @SerialName("block_id")
    val blockId: String = "",
)

@Serializable
data class CompanionEvidence(
    val method: String = "",
    val limits: List<String> = emptyList(),
)

@Serializable
data class CompanionPost(
    @SerialName("core_thesis")
    val coreThesis: String = "",
    val hooks: List<CompanionHook> = emptyList(),
    val tensions: List<CompanionTension> = emptyList(),
    val debunked: List<CompanionDebunked> = emptyList(),
    val evidence: CompanionEvidence? = null,
    val uncertainties: List<CompanionUncertainty> = emptyList(),
    @SerialName("scope_note")
    val scopeNote: String = "",
)
