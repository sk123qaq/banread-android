package app.banread.companion.internal

import app.banread.model.AuditedArtifact
import app.banread.model.BookBlock
import app.banread.model.CompanionDebunked
import app.banread.model.CompanionDuring
import app.banread.model.CompanionDuringNote
import app.banread.model.CompanionDuringQuote
import app.banread.model.CompanionDuringTerm
import app.banread.model.CompanionEvidence
import app.banread.model.CompanionHook
import app.banread.model.CompanionPerson
import app.banread.model.CompanionPost
import app.banread.model.CompanionPre
import app.banread.model.CompanionPreGlossaryItem
import app.banread.model.CompanionQuestion
import app.banread.model.CompanionStop
import app.banread.model.CompanionTension
import app.banread.model.CompanionUncertainty
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.roundToInt

internal data class CompanionGuideAuditOutcome(
    val guide: AuditedArtifact.CompanionGuide,
    val missingSections: List<String>,
)

internal object CompanionGuideAuditor {
    const val TOOL_ID = "companion_guide"

    private val VALID_ACTION_KINDS = setOf("primary", "context", "quote", "uncertain", "rescued")
    private val VALID_TAG_KINDS = setOf("primary", "context", "quote", "uncertain", "rescued", "err")
    private val QUOTE_CHARS = charArrayOf('“', '”', '"', '\'', '「', '」', '『', '』')
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun auditRawResponse(
        rawText: String,
        blocks: List<BookBlock>,
        chapterTitle: String,
        readType: String,
        model: String = "",
        elapsedMs: Long = 0L,
    ): CompanionGuideAuditOutcome? {
        val parsed = JsonRepair.parseObject(rawText) ?: return null
        return auditJsonObject(
            parsed = parsed,
            blocks = blocks,
            chapterTitle = chapterTitle,
            readType = readType,
            model = model,
            elapsedMs = elapsedMs,
        )
    }

    fun auditJsonObject(
        parsed: JsonObject,
        blocks: List<BookBlock>,
        chapterTitle: String,
        readType: String,
        model: String = "",
        elapsedMs: Long = 0L,
    ): CompanionGuideAuditOutcome {
        val blockOrder = blocks.map { it.blockId.value }.filter { it.isNotBlank() }
        val validIds = blockOrder.toSet()
        val idxMap = blockOrder.withIndex().associate { (i, bid) -> bid to i }
        val blockTexts = blocks.associate { it.blockId.value to cleanText(it.text) }
        val total = blockOrder.size
        val firstBid = blockOrder.firstOrNull().orEmpty()
        val auditLogs = mutableListOf<String>()
        var droppedQuotes = 0
        var reanchoredQuotes = 0

        val conceptTerms = parsed.array("concept_terms")
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .map { cleanText(it, 24) }
            .filter { it.isNotEmpty() }
            .take(16)
        val conceptNorm = conceptTerms.map { it.replace("·", "").replace("、", "").trim() }.toSet()

        val people = mutableListOf<CompanionPerson>()
        val seenPeople = mutableSetOf<String>()
        for (el in parsed.array("people")) {
            val obj = el as? JsonObject ?: continue
            val name = cleanText(obj.text("name"), 24)
            val role = cleanText(obj.text("role"), 110)
            if (name.isEmpty() || role.isEmpty()) continue
            val normName = name.replace("·", "").replace(" ", "").trim().lowercase()
            if (normName.isEmpty() || !seenPeople.add(normName)) continue
            var bid = obj.text("block_id").trim()
            if (bid !in validIds) {
                bid = blockOrder.firstOrNull { name in blockTexts[it].orEmpty() } ?: firstBid
            }
            people += CompanionPerson(
                name = name,
                stance = cleanText(obj.text("stance"), 24),
                role = role,
                blockId = bid,
            )
            if (people.size >= 10) break
        }

        val rawPre = parsed["pre"] as? JsonObject ?: JsonObject(emptyMap())
        val stops = mutableListOf<CompanionStop>()
        for (el in rawPre.array("stops")) {
            val obj = el as? JsonObject ?: continue
            val title = cleanText(obj.text("title"), 24)
            if (title.isEmpty()) continue
            val rawBid = obj.text("block_id").trim()
            val bid = if (rawBid in validIds) rawBid else firstBid
            val span = (obj.int("pct_span") ?: 20).coerceIn(8, 60)
            stops += CompanionStop(
                title = title,
                pctLabel = cleanText(obj.text("pct_label"), 16),
                pctSpan = span,
                desc = cleanText(obj.text("desc"), 90),
                blockId = bid,
            )
            if (stops.size >= 6) break
        }

        val questions = mutableListOf<CompanionQuestion>()
        for (el in rawPre.array("questions")) {
            val obj = el as? JsonObject ?: continue
            val q = cleanText(obj.text("q"), 100)
            if (q.isEmpty()) continue
            val rawBid = obj.text("block_id").trim()
            questions += CompanionQuestion(
                q = q,
                hint = cleanText(obj.text("hint"), 120),
                blockId = if (rawBid in validIds) rawBid else firstBid,
            )
            if (questions.size >= 4) break
        }

        val glossary = mutableListOf<CompanionPreGlossaryItem>()
        for (el in rawPre.array("glossary")) {
            val obj = el as? JsonObject ?: continue
            val term = cleanText(obj.text("term"), 20)
            if (term.isEmpty()) continue
            glossary += CompanionPreGlossaryItem(
                term = term,
                def = cleanText(obj.text("def"), 90),
                kind = "context",
            )
            if (glossary.size >= 5) break
        }

        val pre = CompanionPre(
            opening = cleanText(rawPre.text("opening"), 180),
            stops = stops,
            questions = questions,
            glossary = glossary,
            scopeNote = cleanText(rawPre.text("scope_note"), 120),
        )

        val rawDuring = parsed["during"] as? JsonObject ?: JsonObject(emptyMap())
        val notes = mutableListOf<CompanionDuringNote>()
        val seenDuringTerms = mutableSetOf<String>()
        for (el in rawDuring.array("notes")) {
            val obj = el as? JsonObject ?: continue
            val bids = obj.array("block_ids")
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { it in validIds }
                .ifEmpty { if (firstBid.isNotEmpty()) listOf(firstBid) else emptyList() }
            val title = cleanText(obj.text("title"), 30)
            if (title.isEmpty()) continue
            val p1 = pctFor(bids.firstOrNull().orEmpty(), idxMap, total)
            val p2 = pctFor(bids.lastOrNull().orEmpty(), idxMap, total)
            val pctLabel = cleanText(obj.text("pct_label"), 16)
                .ifEmpty { if (p1 == p2) "$p1%" else "$p1–$p2%" }

            val terms = mutableListOf<CompanionDuringTerm>()
            for (tEl in obj.array("terms")) {
                val tObj = tEl as? JsonObject ?: continue
                val key = cleanText(tObj.text("key"), 24)
                val def = cleanText(tObj.text("def"), 140)
                if (key.isEmpty() || def.isEmpty()) continue
                val normKey = key.replace("·", "").replace("、", "").trim().lowercase()
                if (normKey.isEmpty() || !seenDuringTerms.add(normKey)) continue
                val rawGroup = tObj.text("group").trim().lowercase()
                val rawKind = tObj.text("kind").trim().lowercase()
                val inlineFlag = (tObj["inline"] as? JsonPrimitive)?.booleanOrNull
                val isConcept = rawGroup == "concept" ||
                    normKey in conceptNorm ||
                    inlineFlag == false ||
                    rawKind == "quote"
                terms += CompanionDuringTerm(
                    key = key,
                    group = if (isConcept) "concept" else "background",
                    kind = if (rawKind == "quote") "quote" else "context",
                    inline = !isConcept,
                    label = cleanText(tObj.text("label"), 12)
                        .ifEmpty { if (isConcept) "核心概念" else "伴读补充" },
                    def = def,
                )
                if (terms.size >= 6) break
            }

            val quotes = mutableListOf<CompanionDuringQuote>()
            for (qEl in obj.array("quotes")) {
                val qObj = qEl as? JsonObject ?: continue
                val prefBid = qObj.text("block_id").trim()
                val resolved = resolveVerbatim(qObj.text("text"), prefBid, blockTexts, blockOrder)
                if (resolved != null) {
                    if (resolved.first != prefBid && prefBid.isNotEmpty()) reanchoredQuotes++
                    quotes += CompanionDuringQuote(
                        blockId = resolved.first,
                        text = resolved.second,
                        note = cleanText(qObj.text("note"), 40),
                    )
                } else if (cleanText(qObj.text("text")).isNotEmpty()) {
                    droppedQuotes++
                }
                if (quotes.size >= 4) break
            }

            val ak = obj.text("action_kind").trim().lowercase()
            notes += CompanionDuringNote(
                blockIds = bids,
                title = title,
                pctLabel = pctLabel,
                action = cleanText(obj.text("action"), 12),
                actionKind = if (ak in VALID_ACTION_KINDS) ak else "primary",
                move = cleanText(obj.text("move"), 180),
                terms = terms,
                quotes = quotes,
                uncertain = cleanText(obj.text("uncertain"), 160),
                nextTip = cleanText(obj.text("next_tip"), 90),
            )
            if (notes.size >= 10) break
        }

        val rawPost = parsed["post"] as? JsonObject ?: JsonObject(emptyMap())
        val hooks = mutableListOf<CompanionHook>()
        for (el in rawPost.array("hooks")) {
            val obj = el as? JsonObject ?: continue
            val headline = cleanText(obj.text("headline"), 80)
            if (headline.isEmpty()) continue
            val prefBid = obj.text("block_id").trim()
            val resolved = resolveVerbatim(obj.text("quote"), prefBid, blockTexts, blockOrder)
            val bid = resolved?.first ?: if (prefBid in validIds) prefBid else firstBid
            val quoteText = resolved?.second.orEmpty()
            if (resolved == null && cleanText(obj.text("quote")).isNotEmpty()) droppedQuotes++
            if (resolved != null && resolved.first != prefBid && prefBid.isNotEmpty()) reanchoredQuotes++
            val hk = obj.text("kind").trim().lowercase()
            hooks += CompanionHook(
                kindLabel = cleanText(obj.text("kind_label"), 16).ifEmpty { "要点" },
                kind = if (hk in VALID_TAG_KINDS) hk else "primary",
                headline = headline,
                quote = quoteText,
                blockId = bid,
                sectionLabel = cleanText(obj.text("section_label"), 36),
            )
            if (hooks.size >= 4) break
        }

        val tensions = mutableListOf<CompanionTension>()
        for (el in rawPost.array("tensions")) {
            val obj = el as? JsonObject ?: continue
            val title = cleanText(obj.text("title"), 40)
            if (title.isEmpty()) continue
            val rawBid = obj.text("block_id").trim()
            val tk = obj.text("tag_kind").trim().lowercase()
            tensions += CompanionTension(
                title = title,
                tag = cleanText(obj.text("tag"), 16),
                tagKind = if (tk in VALID_TAG_KINDS) tk else "primary",
                leftTitle = cleanText(obj.text("left_title"), 26),
                leftBody = cleanText(obj.text("left_body"), 150),
                rightTitle = cleanText(obj.text("right_title"), 26),
                rightBody = cleanText(obj.text("right_body"), 150),
                deadlock = cleanText(obj.text("deadlock"), 100),
                blockId = if (rawBid in validIds) rawBid else firstBid,
            )
            if (tensions.size >= 5) break
        }

        val debunked = mutableListOf<CompanionDebunked>()
        for (el in rawPost.array("debunked")) {
            val obj = el as? JsonObject ?: continue
            val claim = cleanText(obj.text("claim"), 80)
            if (claim.isEmpty()) continue
            val prefBid = obj.text("block_id").trim()
            val resolved = resolveVerbatim(obj.text("quote"), prefBid, blockTexts, blockOrder)
            val bid = resolved?.first ?: if (prefBid in validIds) prefBid else firstBid
            val quoteText = resolved?.second.orEmpty()
            if (resolved == null && cleanText(obj.text("quote")).isNotEmpty()) droppedQuotes++
            debunked += CompanionDebunked(
                claim = claim,
                finding = cleanText(obj.text("finding"), 130),
                quote = quoteText,
                blockId = bid,
                sectionLabel = cleanText(obj.text("section_label"), 36),
            )
            if (debunked.size >= 4) break
        }

        val uncertainties = mutableListOf<CompanionUncertainty>()
        for (el in rawPost.array("uncertainties")) {
            val obj = el as? JsonObject ?: continue
            val topic = cleanText(obj.text("topic"), 80)
            if (topic.isEmpty()) continue
            val prefBid = obj.text("block_id").trim()
            val resolved = resolveVerbatim(obj.text("quote"), prefBid, blockTexts, blockOrder)
            val bid = resolved?.first ?: if (prefBid in validIds) prefBid else firstBid
            val quoteText = resolved?.second.orEmpty()
            if (resolved == null && cleanText(obj.text("quote")).isNotEmpty()) droppedQuotes++
            uncertainties += CompanionUncertainty(
                topic = topic,
                note = cleanText(obj.text("note"), 120),
                quote = quoteText,
                blockId = bid,
            )
            if (uncertainties.size >= 4) break
        }

        val rawEv = rawPost["evidence"] as? JsonObject
        val evidence = rawEv?.let { ev ->
            val method = cleanText(ev.text("method"), 140)
            val limits = ev.array("limits")
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .map { cleanText(it, 120) }
                .filter { it.isNotEmpty() }
                .take(3)
            if (method.isNotEmpty() || limits.isNotEmpty()) CompanionEvidence(method, limits) else null
        }

        val post = CompanionPost(
            coreThesis = cleanText(rawPost.text("core_thesis"), 180),
            hooks = hooks,
            tensions = tensions,
            debunked = debunked,
            evidence = evidence,
            uncertainties = uncertainties,
            scopeNote = cleanText(rawPost.text("scope_note"), 140),
        )

        if (reanchoredQuotes > 0) auditLogs += "已重新锚定 $reanchoredQuotes 条跨块引文"
        if (droppedQuotes > 0) auditLogs += "已剔除 $droppedQuotes 条未能逐字核验的引文"
        if (auditLogs.isEmpty()) auditLogs += "三态伴读块号与引文核验通过。"

        val guide = AuditedArtifact.CompanionGuide(
            caption = if (chapterTitle.isNotBlank()) "$chapterTitle · 三态伴读" else "三态伴读",
            readingNote = cleanText(parsed.text("genre_label"), 32),
            summary = pre.opening.ifBlank { post.coreThesis }.take(140),
            auditLog = auditLogs,
            readType = readType.trim().lowercase().ifEmpty { parsed.text("read_type").trim().lowercase() },
            model = model.ifEmpty { parsed.text("model") },
            elapsedMs = elapsedMs,
            genreLabel = cleanText(parsed.text("genre_label"), 32),
            readMinutes = cleanText(parsed.text("read_minutes"), 20),
            conceptTerms = conceptTerms,
            people = people,
            pre = pre,
            during = CompanionDuring(notes = notes),
            post = post,
        )

        return CompanionGuideAuditOutcome(
            guide = guide,
            missingSections = missingSections(guide, total),
        )
    }

    fun missingSections(guide: AuditedArtifact.CompanionGuide, blockCount: Int): List<String> {
        if (blockCount < 4) return emptyList()
        val missing = mutableListOf<String>()
        if (guide.pre.stops.isEmpty()) missing += "pre.stops"
        if (guide.during.notes.isEmpty()) missing += "during.notes"
        if (guide.post.hooks.isEmpty()) missing += "post.hooks"
        return missing
    }

    internal fun cleanText(value: String?, limit: Int = 0): String {
        val collapsed = WHITESPACE_REGEX.replace(value.orEmpty().replace('\r', ' ').replace('\n', ' '), " ").trim()
        if (limit > 0 && collapsed.length > limit) {
            return collapsed.take(limit - 1).trimEnd() + "…"
        }
        return collapsed
    }

    private fun resolveVerbatim(
        rawQuote: String,
        preferredBid: String,
        blockTexts: Map<String, String>,
        blockOrder: List<String>,
    ): Pair<String, String>? {
        val q = cleanText(rawQuote)
        if (q.length < 4) return null
        if (blockTexts.isEmpty()) return preferredBid to q
        findMatch(q, preferredBid, blockTexts, blockOrder)?.let { return it }
        val stripped = q.trim(*QUOTE_CHARS)
        if (stripped.length >= 4 && stripped != q) {
            findMatch(stripped, preferredBid, blockTexts, blockOrder)?.let { return it }
        }
        return null
    }

    private fun findMatch(
        needle: String,
        preferredBid: String,
        blockTexts: Map<String, String>,
        blockOrder: List<String>,
    ): Pair<String, String>? {
        if (preferredBid.isNotEmpty()) {
            val prefText = blockTexts[preferredBid]
            if (prefText != null && needle in prefText) return preferredBid to needle
        }
        for (bid in blockOrder) {
            if (needle in blockTexts[bid].orEmpty()) return bid to needle
        }
        return null
    }

    private fun pctFor(bid: String, idxMap: Map<String, Int>, total: Int): Int {
        val idx = idxMap[bid] ?: return 0
        if (total <= 0) return 0
        return (((idx + 1).toDouble() / total.toDouble()) * 100.0).roundToInt().coerceIn(1, 100)
    }

    private fun JsonObject.text(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.let { p -> p.intOrNull ?: p.contentOrNull?.toIntOrNull() }

    private fun JsonObject.array(key: String): List<kotlinx.serialization.json.JsonElement> =
        (this[key] as? JsonArray).orEmpty()
}
