package app.banread.library.internal

import app.banread.model.ChapterRole
import java.text.Normalizer

internal data class InlineFnRef(
    val markerDisplay: String,
    val markerKey: String,
    val targetFile: String,
    val targetFragment: String,
    val charOffsetInBlock: Int,
    val isIcon: Boolean = false,
)

internal data class ParsedBlock(
    val id: String,
    val blockIndex: Int,
    val kind: MarkdownBlockKind,
    val headingPath: String,
    val cleanText: String,
    val charStart: Int,
    val charEnd: Int,
    val level: Int? = null,
    val lang: String = "",
    val imageRel: String = "",
    val imageAlt: String = "",
    val listItems: List<String> = emptyList(),
    val listItemRefs: List<List<InlineFnRef>> = emptyList(),
    val tableHead: List<String> = emptyList(),
    val tableRows: List<List<String>> = emptyList(),
    val fnRefs: List<InlineFnRef> = emptyList(),
    val fnMarkerDisplay: String = "",
    val fnMarkerKey: String = "",
    val fnBackFile: String = "",
    val isTranslatorOrBib: Boolean = false,
    val isBoldOnly: Boolean = false,
)

internal data class ParsedChapterMarkdown(
    val title: String,
    val h1: String,
    val blocks: List<ParsedBlock>,
    val meta: Map<String, String>,
    val nonSpaceChars: Int,
)

internal object MarkdownBlockParser {
    private val HEADING_RE = Regex("""^(#{1,6})\s+(.+?)\s*$""")
    private val HR_RE = Regex("""^(?:-{3,}|\*{3,}|_{3,})$""")
    private val QUOTE_RE = Regex("""^>\s?(.*)$""")
    private val LIST_RE = Regex("""^(?:[-*+]|\d+[.)])\s+(.*)$""")
    private val CODE_FENCE_RE = Regex("""^```(\S*)\s*$""")
    private val TABLE_ROW_RE = Regex("""^\|.*\|\s*$""")
    private val TABLE_ALIGN_RE = Regex(""":?-{1,}:?""")
    private val IMAGE_RE = Regex("""!\[([^\]]*)\]\(([^)\s]+)(?:\s+"[^"]*")?\)""")
    private val FOOTNOTE_DEF_STD_RE = Regex("""^\[\^([^\]]+)\]:\s*(.*)$""")
    private val ICON_STEM_RE = Regex("""^(?:note|footnote|tip|icon|fn)[_-]?\d*$""", RegexOption.IGNORE_CASE)
    private val ICON_DIGITS_RE = Regex("""(\d{1,3})""")
    private val GENERIC_ICON_MARKERS = setOf("", "note", "notes", "footnote", "tip", "icon", "fn", "注", "脚注")

    private const val HTML_ATTR_QUOTED =
        """[A-Za-z_:][A-Za-z0-9_.:-]{0,40}[ \t]*=[ \t]*(?:"[^"\r\n]{0,400}"|'[^'\r\n]{0,400}')"""
    private const val HTML_ATTR_UNQUOTED =
        """[A-Za-z_:][A-Za-z0-9_.:-]{0,40}[ \t]*=[ \t]*[A-Za-z0-9_.:/%#-]{1,120}"""
    private const val HTML_ATTR_ONE = """(?:$HTML_ATTR_QUOTED|$HTML_ATTR_UNQUOTED)"""
    private const val HTML_ATTRS_SPEC = """(?:[ \t]+$HTML_ATTR_ONE|(?<=["'])$HTML_ATTR_ONE){0,16}"""
    private val HTML_TABLE_RE = Regex(
        """<table$HTML_ATTRS_SPEC[ \t]*>.*?</table[ \t]*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val HTML_TABLE_OPEN_RE = Regex("""<table\b""", RegexOption.IGNORE_CASE)
    private val HTML_TABLE_CLOSE_RE = Regex("""</table\s*>""", RegexOption.IGNORE_CASE)
    private val HTML_TAG_TOKEN_RE = Regex("""<(/?)([A-Za-z][A-Za-z0-9]*)\b[^>]*>""")
    private const val HTML_TABLE_LIMIT_ROWS = 300
    private const val HTML_TABLE_LIMIT_COLS = 30
    private const val HTML_TABLE_LIMIT_CELL = 400

    private val CIRCLED_MAP: Map<Char, String> = buildMap {
        (0x2460..0x2473).forEachIndexed { i, cp -> put(cp.toChar(), (i + 1).toString()) }
        (0x3251..0x325F).forEachIndexed { i, cp -> put(cp.toChar(), (i + 21).toString()) }
        (0x32B1..0x32BF).forEachIndexed { i, cp -> put(cp.toChar(), (i + 36).toString()) }
    }
    private const val CIRCLED_CHARS = "\u2460-\u2473\u3251-\u325F\u32B1-\u32BF"
    private const val CORE_NUM = """\d{1,4}(?:[.-]\d{1,3}|[a-zA-Z])?"""
    private const val ZHU_CORE = """(?:卢梭|编者|译|原)?[注註]释?\s*[0-9一二三四五六七八九十*]*"""
    private const val CORE_LABEL = """(?:$CORE_NUM|[a-zA-Z]|[$CIRCLED_CHARS]|[*†‡]+|$ZHU_CORE)"""
    private const val BRACKETED_OR_CORE = """(?:\[$CORE_LABEL\]|[（(]$CORE_LABEL[）)]|[〔［【]$CORE_LABEL[〕］】]|$CORE_LABEL)"""
    private const val DBL_LABEL = """(?:$CORE_LABEL|[^\[\]\n]{1,12})"""
    private const val TARGET = """(?:<[^>\n]*>|[^)\n]*?)"""
    private const val EMPH = """(?:\*\*|\*)?"""

    private val INLINE_FOOTNOTE_RE = Regex(
        """(?<wordCond>\[\^\[if\s+!supportFootnotes\]\^\[(?<wordCondLabel>\d{1,4})\]\^{1,2}\]\((?<wordCondTarget>$TARGET)\))""" +
            """|(?<hatDbl>\^\[\[$EMPH(?<hatDblLabel>$DBL_LABEL)$EMPH\.?\]\]\((?<hatDblTarget>$TARGET)\)\^)""" +
            """|(?<dblHat>\^\[\^$EMPH(?<dblHatLabel>$BRACKETED_OR_CORE)$EMPH\^\]\((?<dblHatTarget>$TARGET)\)\^)""" +
            """|(?<hatSgl>\^\[$EMPH(?<hatSglLabel>$BRACKETED_OR_CORE)$EMPH\.?\]\((?<hatSglTarget>$TARGET)\)\^)""" +
            """|(?<innerHat>\[\^$EMPH(?<innerHatLabel>$BRACKETED_OR_CORE)$EMPH\^\]\((?<innerHatTarget>$TARGET)\))""" +
            """|(?<dblBr>(?<!\!)\[\[$EMPH(?<dblBrLabel>$DBL_LABEL)$EMPH\.?\]\]\((?<dblBrTarget>$TARGET)\))""" +
            """|(?<sglLink>(?<![!\[\^])\[$EMPH(?<sglLinkLabel>$BRACKETED_OR_CORE)$EMPH\.?\]\((?<sglLinkTarget>$TARGET)\))""" +
            """|(?<stdMd>(?<!\[)\[\^(?<stdMdLabel>[0-9A-Za-z_-]{1,20})\](?![:(]))""" +
            """|(?<bareSup>(?<!\[)\^(?:\[(?:$CORE_NUM)\]|[（(](?:$CORE_NUM)[）)]|[〔［【](?:$CORE_NUM)[〕］】]|[$CIRCLED_CHARS]|(?:$ZHU_CORE))\^(?!\]))""",
    )

    private val DEF_DBL_BRACKET_RE = Regex(
        """^\[\[$EMPH($DBL_LABEL)$EMPH[.。:：]?\]\]\((<[^>\n]*>|[^)\n]*?)\)(?:\.(?!\.)\s*|、\s*|\s*)(.*)$""",
    )
    private val DEF_MD_BACKLINK_RE = Regex(
        """^\[$EMPH($BRACKETED_OR_CORE)$EMPH[.。:：]?\]\((<[^>\n]*>|[^)\n]*?)\)(?:\.(?!\.)\s*|、\s*|\s*)(.+)$""",
    )
    private val DEF_CARET_BACKLINK_RE = Regex(
        """^\[\^$EMPH($BRACKETED_OR_CORE)$EMPH\^[.。:：]?\]\((<[^>\n]*>|[^)\n]*?)\)(?:\.(?!\.)\s*|、\s*|\s*)(.+)$""",
    )

    private enum class Tier2Category { A, B, C }

    private data class Tier2PatternSpec(
        val category: Tier2Category,
        val family: String,
        val regex: Regex,
    )

    private val TIER2_SPECS = listOf(
        Tier2PatternSpec(Tier2Category.A, "a_bracket", Regex("""^(\[(\d{1,4}(?:[.-]\d{1,3})?)\]\s*)(\S.*)$""")),
        Tier2PatternSpec(Tier2Category.A, "a_fullbr", Regex("""^([〔［【](\d{1,4})[〕］】]\s*)(\S.*)$""")),
        Tier2PatternSpec(Tier2Category.A, "a_dbl", Regex("""^(\[\[(\d{1,4})\]\]\(\)\s*)(\S.*)$""")),
        Tier2PatternSpec(Tier2Category.A, "a_zhu", Regex("""^(($ZHU_CORE)(?:[：:.、]\s*|\s+))(\S.*)$""")),
        Tier2PatternSpec(Tier2Category.A, "a_zhu_num", Regex("""^(((?:卢梭|编者|译|原)?[注註]释?\s*[0-9一二三四五六七八九十*]+))(\S.*)$""")),
        Tier2PatternSpec(Tier2Category.B, "b_paren", Regex("""^([（(](\d{1,4})[）)]\s*)(\S.*)$""")),
        Tier2PatternSpec(Tier2Category.B, "b_circled", Regex("""^(([$CIRCLED_CHARS])\s*)(\S.*)$""")),
    )
    private val TIER2_DOT_RE = Regex("""^(\s*(\d{1,4})\s*[.、．]\s*)(\S.*)$""")
    private val PLAIN_ENDNOTE_LINE_RE = Regex("""^\s*(\d{1,4})\s+(\S.*)$""")

    private val BARE_REF_RE = Regex(
        """(?<![0-9A-Za-z])(?:注\s*(?<zhu>[0-9]{1,4})|註\s*(?<zhuT>[0-9]{1,4})|\[(?<bracket>[0-9]{1,4})\]|〔(?<fullbr>[0-9]{1,4})〕|［(?<fullwidth>[0-9]{1,4})］|【(?<lenticular>[0-9]{1,4})】|(?<circled>[$CIRCLED_CHARS]))""",
    )
    private val ALT_ZHU_NUM_RE = Regex("""^(?:卢梭|编者|译|原)?[注註]释?\s*(\d+|[*†‡]+)$""")

    private val NOTE_HEADING_RE = Regex(
        """^\s*[【\[(（〔［〈《]?\s*(?:(?:作者|译者|譯者|编者|編者|校者|校|编|編|译|譯|原)?[注註](?:释|釋)?\s*\d{0,4}|(?:原书|全书|本书|本章|本节|各章|分章|附录)\s*(?:脚注|腳注|尾注|注释|註釋|注解|引注|译注|譯注|备注|備註)[^\n]{0,20}|(?:脚注|腳注|尾注|注释|註釋|注解|引注|译注|譯注|备注|備註)|notes?|footnotes?|endnotes?)\s*(?:[（(][^）)]*[）)])?\s*[】\])）〕］〉》]?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val TRANSLATOR_OR_BIB_RE = Regex(
        """(?:^|[\s\[【(（])(?:译注|譯注|译者注|譯者注|编者注|編者注|校注|校者注|编者按|\[译\]|\[编\]|参考文献|参考书目|bibliography|works\s+cited|further\s+reading)(?:$|[\s\]】)）：:，,])""",
        RegexOption.IGNORE_CASE,
    )

    private val OUTER_PAIRS = listOf(
        "[" to "]",
        "(" to ")",
        "（" to "）",
        "〔" to "〕",
        "［" to "］",
        "【" to "】",
    )

    fun normalizeMarker(raw: String): Pair<String, String> {
        var text = raw.trim().trim('*').trim()
        var changed = true
        while (changed && text.isNotEmpty()) {
            changed = false
            for ((left, right) in OUTER_PAIRS) {
                if (text.startsWith(left) && text.endsWith(right) && text.length > left.length + right.length) {
                    text = text.substring(left.length, text.length - right.length).trim().trim('*').trim()
                    changed = true
                    break
                }
            }
        }
        text = text.replace(Regex("""[.。、:：]+$"""), "").trim()
        val display = text.ifEmpty { raw.trim() }
        val nfkc = Normalizer.normalize(display, Normalizer.Form.NFKC).trim().lowercase().replace(Regex("""\s+"""), "")
        val key = if (display.length == 1 && display[0] in CIRCLED_MAP) {
            CIRCLED_MAP[display[0]] ?: nfkc
        } else {
            nfkc
        }
        return display to key
    }

    fun markerAltKeys(key: String): List<String> {
        if (key.isEmpty()) return emptyList()
        val keys = mutableListOf(key)
        if (key.length == 1) {
            CIRCLED_MAP[key[0]]?.let { numKey ->
                if (numKey !in keys) keys += numKey
            }
        }
        ALT_ZHU_NUM_RE.matchEntire(key)?.let { m ->
            val core = m.groupValues[1]
            if (core.isNotEmpty() && core !in keys) keys += core
        }
        return keys
    }

    fun isTranslatorOrBibNote(marker: String, noteText: String, headingPath: String): Boolean {
        return TRANSLATOR_OR_BIB_RE.containsMatchIn(marker) ||
            TRANSLATOR_OR_BIB_RE.containsMatchIn(noteText) ||
            TRANSLATOR_OR_BIB_RE.containsMatchIn(headingPath)
    }

    fun parse(
        rawMarkdown: String,
        fallbackTitle: String = "",
        chapterRoleHint: ChapterRole? = null,
        hasNoteChapters: Boolean = false,
    ): ParsedChapterMarkdown {
        val sanitized = TextSanitizer.sanitizeRawPreservingMath(rawMarkdown)
        val (meta, bodyAfterFm) = TextSanitizer.stripYamlFrontMatter(sanitized)
        val (h1, rest) = takeFirstH1(bodyAfterFm)
        val resolvedTitle = TextSanitizer.cleanInline(meta["title"] ?: h1.ifEmpty { fallbackTitle })

        val rawBlocks = mutableListOf<ParsedBlock>()
        val segments = splitCodeSegments(rest)
        for (seg in segments) {
            when (seg) {
                is Segment.Code -> {
                    rawBlocks += makeBlock(
                        index = rawBlocks.size,
                        kind = MarkdownBlockKind.CODE,
                        cleanText = seg.code,
                        lang = seg.lang,
                    )
                }
                is Segment.Md -> {
                    for (chunk in splitByBlankLines(seg.text)) {
                        parseChunk(rawBlocks, chunk)
                    }
                }
            }
        }

        val withOrphansAttached = attachOrphanFootnotes(rawBlocks)
        val withTrailingListPromoted = promoteTrailingNoteList(withOrphansAttached)
        val promoted = promoteNotesAndExtractBareRefs(
            blocks = withTrailingListPromoted,
            chapterRoleHint = chapterRoleHint,
            hasNoteChapters = hasNoteChapters,
        )
        val paired = pairGenericIconsWithLoneDefs(promoted)
        val withHeadings = assignHeadingPaths(paired, resolvedTitle)
        val numbered = RoleAndSplit.renumberBlocks(withHeadings)
        val nonSpaceChars = numbered.sumOf { TextSanitizer.nonSpaceCount(it.cleanText) }

        return ParsedChapterMarkdown(
            title = resolvedTitle,
            h1 = h1,
            blocks = numbered,
            meta = meta,
            nonSpaceChars = nonSpaceChars,
        )
    }

    private fun takeFirstH1(body: String): Pair<String, String> {
        val lines = body.split('\n')
        for (i in lines.indices) {
            val trimmed = lines[i].trim().trimStart('\uFEFF')
            if (trimmed.isEmpty()) continue
            return if (trimmed.startsWith("# ")) {
                val h1 = trimmed.substring(2).trim()
                val rest = if (i + 1 < lines.size) lines.subList(i + 1, lines.size).joinToString("\n") else ""
                h1 to rest
            } else {
                "" to body
            }
        }
        return "" to body
    }

    private sealed interface Segment {
        data class Md(val text: String) : Segment
        data class Code(val lang: String, val code: String) : Segment
    }

    private fun splitCodeSegments(body: String): List<Segment> {
        val lines = body.split('\n')
        val out = mutableListOf<Segment>()
        val mdBuf = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val fence = CODE_FENCE_RE.matchEntire(lines[i].trim())
            if (fence != null) {
                if (mdBuf.isNotEmpty()) {
                    out += Segment.Md(mdBuf.joinToString("\n"))
                    mdBuf.clear()
                }
                val lang = fence.groupValues[1]
                i++
                val codeBuf = mutableListOf<String>()
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeBuf += lines[i]
                    i++
                }
                i++
                out += Segment.Code(lang, codeBuf.joinToString("\n").trim('\n'))
            } else {
                mdBuf += lines[i]
                i++
            }
        }
        if (mdBuf.isNotEmpty()) {
            out += Segment.Md(mdBuf.joinToString("\n"))
        }
        return out
    }

    private fun splitByBlankLines(text: String): List<String> {
        val out = mutableListOf<String>()
        val buf = mutableListOf<String>()
        var htmlTableDepth = 0
        for (line in text.split('\n')) {
            val openCount = HTML_TABLE_OPEN_RE.findAll(line).count()
            val closeCount = HTML_TABLE_CLOSE_RE.findAll(line).count()
            if (line.isBlank() && htmlTableDepth <= 0) {
                if (buf.isNotEmpty()) {
                    out += buf.joinToString("\n")
                    buf.clear()
                }
            } else {
                buf += line
                htmlTableDepth = maxOf(0, htmlTableDepth + openCount - closeCount)
                if (buf.size >= 600) {
                    htmlTableDepth = 0
                }
            }
        }
        if (buf.isNotEmpty()) out += buf.joinToString("\n")
        return out
    }

    private fun parseChunk(out: MutableList<ParsedBlock>, chunk: String) {
        val lines = chunk.split('\n').filter { it.isNotBlank() }
        if (lines.isEmpty()) return
        if (lines.all { HR_RE.matches(it.trim()) }) {
            out += makeBlock(
                index = out.size,
                kind = MarkdownBlockKind.HR,
                cleanText = "",
            )
            return
        }

        if (HTML_TABLE_RE.containsMatchIn(chunk)) {
            var cursor = 0
            var matchedAny = false
            for (tableMatch in HTML_TABLE_RE.findAll(chunk)) {
                val before = chunk.substring(cursor, tableMatch.range.first)
                if (before.isNotBlank()) {
                    emitInlineParagraphsAndImages(out, before.replace('\n', ' ').trim())
                }
                if (appendHtmlTables(out, tableMatch.value)) {
                    matchedAny = true
                }
                cursor = tableMatch.range.last + 1
            }
            val tail = chunk.substring(cursor)
            if (tail.isNotBlank()) {
                emitInlineParagraphsAndImages(out, tail.replace('\n', ' ').trim())
            }
            if (matchedAny) return
        }

        val heading = HEADING_RE.matchEntire(lines[0].trim())
        if (heading != null && lines.size == 1) {
            val level = heading.groupValues[1].length
            val (cleanHeading, refs) = extractInlineFootnotes(heading.groupValues[2].replace("**", ""))
            out += makeBlock(
                index = out.size,
                kind = MarkdownBlockKind.HEADING,
                cleanText = cleanHeading,
                level = level,
                fnRefs = refs,
            )
            return
        }

        val stdDef = FOOTNOTE_DEF_STD_RE.matchEntire(lines[0].trim())
        if (stdDef != null) {
            val rawLabel = stdDef.groupValues[1]
            val (display, key) = normalizeMarker(rawLabel)
            val rawBody = (listOf(stdDef.groupValues[2].trim()) + lines.drop(1).map { it.trim() })
                .filter { it.isNotEmpty() }
                .joinToString(" ")
            val (cleanBody, refs) = extractInlineFootnotes(rawBody)
            out += makeBlock(
                index = out.size,
                kind = MarkdownBlockKind.FOOTNOTE,
                cleanText = cleanBody,
                fnRefs = refs,
                fnMarkerDisplay = display,
                fnMarkerKey = key,
            )
            return
        }

        val joined = lines.joinToString(" ") { it.trim() }
        val explicitDef = parseExplicitFootnoteDef(joined)
        if (explicitDef != null) {
            val (cleanBody, refs) = extractInlineFootnotes(explicitDef.body)
            out += makeBlock(
                index = out.size,
                kind = MarkdownBlockKind.FOOTNOTE,
                cleanText = cleanBody,
                fnRefs = refs,
                fnMarkerDisplay = explicitDef.display,
                fnMarkerKey = explicitDef.key,
                fnBackFile = explicitDef.backFile,
            )
            return
        }

        if (lines.all { QUOTE_RE.matches(it.trim()) }) {
            val quoteText = lines.joinToString(" ") { ln ->
                QUOTE_RE.matchEntire(ln.trim())?.groupValues?.get(1)?.trim().orEmpty()
            }
            if (quoteText.startsWith("`") && quoteText.endsWith("`") && quoteText.length >= 2 &&
                '`' !in quoteText.substring(1, quoteText.length - 1)
            ) {
                out += makeBlock(
                    index = out.size,
                    kind = MarkdownBlockKind.CODE,
                    cleanText = quoteText.substring(1, quoteText.length - 1).trim(),
                )
            } else {
                val (cleanQuote, refs) = extractInlineFootnotes(quoteText)
                out += makeBlock(
                    index = out.size,
                    kind = MarkdownBlockKind.QUOTE,
                    cleanText = cleanQuote,
                    fnRefs = refs,
                )
            }
            return
        }

        if (lines.all { LIST_RE.matches(it.trim()) }) {
            val items = mutableListOf<String>()
            val itemRefs = mutableListOf<List<InlineFnRef>>()
            for (line in lines) {
                val itemRaw = LIST_RE.matchEntire(line.trim())?.groupValues?.get(1)?.trim() ?: line.trim()
                val (cleanItem, refs) = extractInlineFootnotes(itemRaw)
                items += cleanItem
                itemRefs += refs
            }
            val ordered = lines.all { it.trim().matches(Regex("""^\d+[.)]\s+.*""")) }
            out += makeBlock(
                index = out.size,
                kind = if (ordered) MarkdownBlockKind.ORDERED_LIST else MarkdownBlockKind.LIST,
                cleanText = items.joinToString("\n"),
                listItems = items,
                listItemRefs = itemRefs,
                fnRefs = itemRefs.flatten(),
            )
            return
        }

        if (lines.all { TABLE_ROW_RE.matches(it.trim()) }) {
            val grid = lines.map { row -> row.trim().trim('|').split('|').map { it.trim() } }
            val hasHeader = grid.size >= 2 && grid[1].isNotEmpty() && grid[1].all { TABLE_ALIGN_RE.matches(it) }
            val head = if (hasHeader) grid[0].map { extractInlineFootnotes(it).first } else emptyList()
            val bodyRows = (if (hasHeader) grid.drop(2) else grid).map { r -> r.map { extractInlineFootnotes(it).first } }
            out += makeBlock(
                index = out.size,
                kind = MarkdownBlockKind.TABLE,
                cleanText = linearizeTable(head, bodyRows),
                tableHead = head,
                tableRows = bodyRows,
            )
            return
        }

        val onlyImg = IMAGE_RE.matchEntire(chunk.trim())
        if (onlyImg != null) {
            val alt = onlyImg.groupValues[1]
            val rel = onlyImg.groupValues[2]
            if (!isFootnoteIcon(rel)) {
                out += makeBlock(
                    index = out.size,
                    kind = MarkdownBlockKind.IMAGE,
                    cleanText = TextSanitizer.cleanInline(alt),
                    imageRel = rel,
                    imageAlt = TextSanitizer.cleanInline(alt),
                )
            }
            return
        }

        emitInlineParagraphsAndImages(out, joined)
    }

    private fun linearizeTable(head: List<String>, rows: List<List<String>>): String = buildString {
        if (head.isNotEmpty() && rows.isEmpty()) {
            append(head.filter { it.isNotEmpty() }.joinToString("; "))
            return@buildString
        }
        rows.forEachIndexed { rIdx, row ->
            if (rIdx > 0) append('\n')
            val parts = if (head.isNotEmpty()) {
                row.mapIndexedNotNull { cIdx, cell ->
                    if (cell.isEmpty()) null
                    else {
                        val h = head.getOrElse(cIdx) { "" }
                        if (h.isNotEmpty()) "$h: $cell" else cell
                    }
                }
            } else {
                row.filter { it.isNotEmpty() }
            }
            append(parts.joinToString("; "))
        }
    }

    private data class HtmlTableRow(val isHead: Boolean, val cells: List<String>)

    private fun appendHtmlTables(out: MutableList<ParsedBlock>, htmlSnippet: String): Boolean {
        val tables = parseHtmlTables(htmlSnippet)
        if (tables.isEmpty()) return false
        for (grid in tables) {
            var head: List<String> = emptyList()
            val bodyRows = mutableListOf<List<String>>()
            for (row in grid) {
                if (row.isHead && head.isEmpty()) {
                    head = row.cells
                } else {
                    bodyRows += row.cells
                }
            }
            val limitedRows = bodyRows.take(HTML_TABLE_LIMIT_ROWS)
            out += makeBlock(
                index = out.size,
                kind = MarkdownBlockKind.TABLE,
                cleanText = linearizeTable(head, limitedRows),
                tableHead = head,
                tableRows = limitedRows,
            )
        }
        return true
    }

    private fun parseHtmlTables(htmlSnippet: String): List<List<HtmlTableRow>> {
        val tables = mutableListOf<List<HtmlTableRow>>()
        var depth = 0
        var rows: MutableList<HtmlTableRow>? = null
        var currentRow: MutableList<String>? = null
        var rowHasHead = false
        var currentCell: StringBuilder? = null
        var textCursor = 0

        fun flushCell() {
            val cellBuf = currentCell ?: return
            val row = currentRow ?: run {
                currentCell = null
                return
            }
            val cleaned = extractInlineFootnotes(cellBuf.toString()).first.take(HTML_TABLE_LIMIT_CELL)
            row += cleaned
            currentCell = null
        }

        fun flushRow() {
            flushCell()
            val row = currentRow ?: return
            if (row.isNotEmpty()) {
                rows?.add(HtmlTableRow(isHead = rowHasHead, cells = row.take(HTML_TABLE_LIMIT_COLS)))
            }
            currentRow = null
            rowHasHead = false
        }

        for (tagMatch in HTML_TAG_TOKEN_RE.findAll(htmlSnippet)) {
            if (depth == 1 && tagMatch.range.first > textCursor) {
                currentCell?.append(htmlSnippet, textCursor, tagMatch.range.first)
            }
            textCursor = tagMatch.range.last + 1
            val isClose = tagMatch.groupValues[1] == "/"
            val tag = tagMatch.groupValues[2].lowercase()
            if (tag == "table") {
                if (!isClose) {
                    if (depth == 0) rows = mutableListOf()
                    depth++
                } else {
                    if (depth == 1) {
                        flushRow()
                        rows?.takeIf { it.isNotEmpty() }?.let { tables += it }
                        rows = null
                    }
                    depth = maxOf(0, depth - 1)
                }
                continue
            }
            if (depth != 1) continue
            when {
                !isClose && tag == "tr" -> {
                    flushRow()
                    currentRow = mutableListOf()
                    rowHasHead = false
                }
                isClose && tag == "tr" -> flushRow()
                !isClose && (tag == "td" || tag == "th") -> {
                    flushCell()
                    if (currentRow == null) currentRow = mutableListOf()
                    currentCell = StringBuilder()
                    if (tag == "th") rowHasHead = true
                }
                isClose && (tag == "td" || tag == "th") -> flushCell()
                !isClose && tag == "br" -> currentCell?.append(' ')
            }
        }
        return tables
    }

    private fun emitInlineParagraphsAndImages(out: MutableList<ParsedBlock>, text: String) {
        var pos = 0
        for (m in IMAGE_RE.findAll(text)) {
            val alt = m.groupValues[1]
            val rel = m.groupValues[2]
            if (isFootnoteIcon(rel)) continue
            val before = text.substring(pos, m.range.first)
            if (before.isNotBlank()) {
                val (clean, refs) = extractInlineFootnotes(before)
                if (clean.isNotEmpty() || refs.isNotEmpty()) {
                    out += makeBlock(index = out.size, kind = MarkdownBlockKind.PARAGRAPH, cleanText = clean, fnRefs = refs)
                }
            }
            out += makeBlock(
                index = out.size,
                kind = MarkdownBlockKind.IMAGE,
                cleanText = TextSanitizer.cleanInline(alt),
                imageRel = rel,
                imageAlt = TextSanitizer.cleanInline(alt),
            )
            pos = m.range.last + 1
        }
        val tail = text.substring(pos)
        if (tail.isNotBlank()) {
            val (clean, refs) = extractInlineFootnotes(tail)
            if (clean.isNotEmpty() || refs.isNotEmpty()) {
                out += makeBlock(index = out.size, kind = MarkdownBlockKind.PARAGRAPH, cleanText = clean, fnRefs = refs)
            }
        }
    }

    private fun isFootnoteIcon(rel: String): Boolean {
        val fileName = rel.substringAfterLast('/')
        val stem = fileName.substringBeforeLast('.').trim()
        return ICON_STEM_RE.matches(stem) ||
            stem.lowercase().endsWith("_icon") ||
            stem.lowercase().endsWith("-icon")
    }

    private data class ExplicitDef(
        val display: String,
        val key: String,
        val body: String,
        val backFile: String,
    )

    private fun parseExplicitFootnoteDef(text: String): ExplicitDef? {
        DEF_DBL_BRACKET_RE.matchEntire(text)?.let { m ->
            val target = cleanTarget(m.groupValues[2])
            if (isExternalUrl(target)) return null
            val (display, key) = normalizeMarker(m.groupValues[1])
            if (key.isEmpty()) return null
            return ExplicitDef(display, key, m.groupValues[3].trim(), target.substringAfterLast('/'))
        }
        DEF_MD_BACKLINK_RE.matchEntire(text)?.let { m ->
            val target = cleanTarget(m.groupValues[2])
            if (target.isEmpty() || isExternalUrl(target) || !target.lowercase().endsWith(".md")) return null
            val (display, key) = normalizeMarker(m.groupValues[1])
            val body = m.groupValues[3].trim()
            if (key.isEmpty() || body.isEmpty()) return null
            return ExplicitDef(display, key, body, target.substringAfterLast('/'))
        }
        DEF_CARET_BACKLINK_RE.matchEntire(text)?.let { m ->
            val target = cleanTarget(m.groupValues[2])
            if (target.isEmpty() || isExternalUrl(target) || !target.lowercase().endsWith(".md")) return null
            val (display, key) = normalizeMarker(m.groupValues[1])
            val body = m.groupValues[3].trim()
            if (key.isEmpty() || body.isEmpty()) return null
            return ExplicitDef(display, key, body, target.substringAfterLast('/'))
        }
        return null
    }

    private data class CapturedRef(
        val markerDisplay: String,
        val markerKey: String,
        val targetFile: String,
        val targetFragment: String,
        val isIcon: Boolean = false,
    )

    private fun foldInlineIcons(
        source: String,
        iconPrefix: String,
    ): Pair<String, List<CapturedRef>> {
        val out = StringBuilder()
        val refs = mutableListOf<CapturedRef>()
        var cursor = 0
        for (match in IMAGE_RE.findAll(source)) {
            val rel = match.groupValues[2]
            if (!isFootnoteIcon(rel)) continue
            var left = match.range.first
            var right = match.range.last + 1
            if (left > 0 && source[left - 1] == '^') left--
            if (right < source.length && source[right] == '^') right++
            var rawTarget = ""
            if (left > 0 && source[left - 1] == '[' && right < source.length && source[right] == ']') {
                val parenOpen = right + 1
                if (parenOpen < source.length && source[parenOpen] == '(') {
                    val parenClose = source.indexOf(')', parenOpen + 1)
                    val newlineIdx = source.indexOf('\n', parenOpen + 1)
                    if (parenClose >= 0 && (newlineIdx < 0 || parenClose < newlineIdx)) {
                        rawTarget = source.substring(parenOpen + 1, parenClose)
                        left--
                        right = parenClose + 1
                        if (right < source.length && source[right] == '^') right++
                        if (left > 0 && source[left - 1] == '^') left--
                    }
                }
            }
            if (left < cursor) continue
            val stem = rel.substringAfterLast('/').substringBeforeLast('.').trim().ifEmpty { "note" }
            val digits = ICON_DIGITS_RE.find(stem)?.groupValues?.get(1)
            val display = digits ?: stem
            val (_, key) = normalizeMarker(display)
            val cleanedTarget = cleanTargetFull(rawTarget)
            val filePart = cleanedTarget.substringBefore('#').trim()
            val fragmentPart = cleanedTarget.substringAfter('#', "").trim()
            out.append(source, cursor, left)
            out.append("$iconPrefix${refs.size}END")
            refs += CapturedRef(
                markerDisplay = display,
                markerKey = key,
                targetFile = if (isExternalUrl(filePart)) "" else filePart.substringAfterLast('/'),
                targetFragment = fragmentPart,
                isIcon = true,
            )
            cursor = right
        }
        if (refs.isEmpty()) return source to emptyList()
        out.append(source, cursor, source.length)
        return out.toString() to refs
    }

    fun extractInlineFootnotes(rawText: String): Pair<String, List<InlineFnRef>> {
        val source = rawText.trim()
        if (source.isEmpty()) return "" to emptyList()

        var fnPrefix = "BCFNREF"
        while (fnPrefix in source) fnPrefix += "X"
        var iconPrefix = "BCICON"
        while (iconPrefix in source || iconPrefix in fnPrefix) iconPrefix += "X"

        val (afterIcons, capturedIcons) = foldInlineIcons(source, iconPrefix)

        val captured = mutableListOf<CapturedRef>()
        val replaced = INLINE_FOOTNOTE_RE.replace(afterIcons) { match ->
            val fields = extractMatchFields(match) ?: return@replace match.value
            val (rawLabel, rawTarget, isSglLink) = fields
            val cleanedTarget = cleanTargetFull(rawTarget)
            val filePart = cleanedTarget.substringBefore('#').trim()
            val fragmentPart = cleanedTarget.substringAfter('#', "").trim()

            if (filePart.isNotEmpty() && isExternalUrl(filePart)) return@replace match.value
            if (isSglLink && filePart.isNotEmpty() &&
                !filePart.lowercase().endsWith(".md") &&
                !filePart.lowercase().endsWith(".xhtml") &&
                !filePart.lowercase().endsWith(".html")
            ) {
                return@replace match.value
            }

            val (display, key) = normalizeMarker(rawLabel)
            if (key.isEmpty() || display.length > 20) return@replace match.value
            val idx = captured.size
            captured += CapturedRef(
                markerDisplay = display,
                markerKey = key,
                targetFile = filePart.substringAfterLast('/'),
                targetFragment = fragmentPart,
            )
            "$fnPrefix${idx}END"
        }

        val cleaned = TextSanitizer.cleanInline(replaced)
        if (captured.isEmpty() && capturedIcons.isEmpty()) return cleaned to emptyList()

        val sentinelRegex = Regex("""(?:${Regex.escape(fnPrefix)}|${Regex.escape(iconPrefix)})(\d+)END""")
        val outBuilder = StringBuilder()
        val refs = mutableListOf<InlineFnRef>()
        var cursor = 0
        for (m in sentinelRegex.findAll(cleaned)) {
            outBuilder.append(cleaned, cursor, m.range.first)
            val idx = m.groupValues[1].toIntOrNull()
            val isIconToken = m.value.startsWith(iconPrefix)
            val cap = if (isIconToken) capturedIcons.getOrNull(idx ?: -1) else captured.getOrNull(idx ?: -1)
            if (cap != null) {
                refs += InlineFnRef(
                    markerDisplay = cap.markerDisplay,
                    markerKey = cap.markerKey,
                    targetFile = cap.targetFile,
                    targetFragment = cap.targetFragment,
                    charOffsetInBlock = outBuilder.length,
                    isIcon = cap.isIcon,
                )
            }
            cursor = m.range.last + 1
        }
        outBuilder.append(cleaned, cursor, cleaned.length)
        return outBuilder.toString().trim() to refs
    }

    private fun extractMatchFields(match: MatchResult): Triple<String, String, Boolean>? {
        val groups = match.groups
        groups["stdMdLabel"]?.let {
            return Triple(it.value, "", false)
        }
        groups["bareSup"]?.let {
            val raw = it.value
            return Triple(raw.substring(1, raw.length - 1), "", false)
        }
        val linkGroupNames = listOf("wordCond", "hatDbl", "dblHat", "hatSgl", "innerHat", "dblBr", "sglLink")
        for (name in linkGroupNames) {
            groups[name] ?: continue
            val label = groups["${name}Label"]?.value ?: continue
            val target = groups["${name}Target"]?.value ?: ""
            return Triple(label, target, name == "sglLink")
        }
        return null
    }

    private fun cleanTargetFull(raw: String): String {
        var t = raw.trim()
        if (t.length >= 2 && t.startsWith("<") && t.endsWith(">")) {
            t = t.substring(1, t.length - 1).trim()
        }
        return t
    }

    private fun cleanTarget(raw: String): String =
        cleanTargetFull(raw).substringBefore('#').trim()

    private fun isExternalUrl(target: String): Boolean {
        val lower = target.lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("mailto:")
    }

    private data class Tier2Match(
        val category: Tier2Category,
        val family: String,
        val display: String,
        val key: String,
        val prefixLen: Int,
    )

    private fun matchTier2Prefix(text: String, allowDot: Boolean = false): Tier2Match? {
        for (spec in TIER2_SPECS) {
            val m = spec.regex.matchEntire(text) ?: continue
            val (display, key) = normalizeMarker(m.groupValues[2])
            if (key.isNotEmpty()) {
                return Tier2Match(
                    category = spec.category,
                    family = spec.family,
                    display = display,
                    key = key,
                    prefixLen = m.groupValues[1].length,
                )
            }
        }
        if (allowDot) {
            val mDot = TIER2_DOT_RE.matchEntire(text) ?: PLAIN_ENDNOTE_LINE_RE.matchEntire(text)
            if (mDot != null) {
                val rawLabel = mDot.groupValues[mDot.groupValues.size - 2]
                val (display, key) = normalizeMarker(rawLabel)
                val body = mDot.groupValues.last().trim()
                if (key.isNotEmpty() && body.isNotEmpty()) {
                    val prefixLen = text.length - body.length
                    return Tier2Match(
                        category = Tier2Category.C,
                        family = "c_dot",
                        display = display,
                        key = key,
                        prefixLen = prefixLen.coerceAtLeast(0),
                    )
                }
            }
        }
        return null
    }

    private fun promoteBlockToFootnote(blk: ParsedBlock, info: Tier2Match): ParsedBlock {
        val stripped = blk.cleanText.substring(info.prefixLen.coerceAtMost(blk.cleanText.length)).trim()
        val adjustedRefs = blk.fnRefs.mapNotNull { ref ->
            val newPos = ref.charOffsetInBlock - info.prefixLen
            if (newPos >= 0) ref.copy(charOffsetInBlock = newPos) else null
        }
        return blk.copy(
            kind = MarkdownBlockKind.FOOTNOTE,
            cleanText = stripped,
            fnMarkerDisplay = info.display,
            fnMarkerKey = info.key,
            fnRefs = adjustedRefs,
        )
    }

    private fun attachOrphanFootnotes(blocks: List<ParsedBlock>): List<ParsedBlock> {
        val hasOrphans = blocks.any { it.kind == MarkdownBlockKind.FOOTNOTE && it.cleanText.isBlank() }
        val last = blocks.lastOrNull()
        if (!hasOrphans || last == null || last.kind != MarkdownBlockKind.LIST) return blocks
        val orphanCount = blocks.count { it.kind == MarkdownBlockKind.FOOTNOTE && it.cleanText.isBlank() }
        val items = last.listItems
        if (items.size < orphanCount) return blocks

        val out = blocks.toMutableList()
        val used = mutableSetOf<Int>()
        for (bIdx in 0 until out.size - 1) {
            val blk = out[bIdx]
            if (blk.kind != MarkdownBlockKind.FOOTNOTE || blk.cleanText.isNotBlank()) continue
            val (_, key) = normalizeMarker(blk.fnMarkerDisplay.ifEmpty { blk.fnMarkerKey })
            var chosen: Int? = null
            if (key.isNotEmpty()) {
                for (i in items.indices) {
                    if (i in used) continue
                    val info = matchTier2Prefix(items[i])
                    if (info != null && key in markerAltKeys(info.key)) {
                        chosen = i
                        break
                    }
                }
            }
            if (chosen == null) {
                chosen = items.indices.firstOrNull { it !in used }
            }
            if (chosen == null) break
            used += chosen
            val itemText = items[chosen]
            val info = matchTier2Prefix(itemText)
            val cleanedBody = if (info != null) {
                itemText.substring(info.prefixLen.coerceAtMost(itemText.length)).trim()
            } else {
                val plain = PLAIN_ENDNOTE_LINE_RE.matchEntire(itemText)
                if (plain != null) plain.groupValues[2].trim() else itemText.trim()
            }
            val itemRefs = last.listItemRefs.getOrNull(chosen).orEmpty().mapNotNull { ref ->
                val shift = itemText.length - cleanedBody.length
                val newPos = ref.charOffsetInBlock - shift
                if (newPos >= 0) ref.copy(charOffsetInBlock = newPos) else null
            }
            out[bIdx] = blk.copy(cleanText = cleanedBody, fnRefs = itemRefs)
        }

        val keptIndices = items.indices.filter { it !in used }
        if (keptIndices.isEmpty()) {
            out.removeAt(out.lastIndex)
        } else {
            val keptItems = keptIndices.map { items[it] }
            val keptRefs = keptIndices.map { last.listItemRefs.getOrNull(it).orEmpty() }
            out[out.lastIndex] = last.copy(
                cleanText = keptItems.joinToString("\n"),
                listItems = keptItems,
                listItemRefs = keptRefs,
                fnRefs = keptRefs.flatten(),
            )
        }
        return out
    }

    private fun promoteTrailingNoteList(blocks: List<ParsedBlock>): List<ParsedBlock> {
        val last = blocks.lastOrNull() ?: return blocks
        if (last.kind != MarkdownBlockKind.LIST && last.kind != MarkdownBlockKind.ORDERED_LIST) return blocks
        val items = last.listItems
        if (items.size < 3) return blocks
        val infos = items.map { matchTier2Prefix(it) }
        val markers = items.indices.map { idx ->
            val info = infos[idx]
            val leadRef = last.listItemRefs.getOrNull(idx)?.firstOrNull()?.takeIf { it.charOffsetInBlock == 0 }
            when {
                info != null && info.category != Tier2Category.C -> info.display to info.key
                leadRef != null -> leadRef.markerDisplay to leadRef.markerKey
                else -> "" to ""
            }
        }
        val matchedCount = markers.count { it.first.isNotEmpty() }
        val required = maxOf(3, (items.size * 0.6).toInt())
        if (matchedCount < required) return blocks

        val out = blocks.dropLast(1).toMutableList()
        items.forEachIndexed { idx, item ->
            val info = infos[idx]
            val (display, key) = markers[idx]
            val body = if (info != null && info.category != Tier2Category.C) {
                item.substring(info.prefixLen.coerceAtMost(item.length)).trim()
            } else {
                item.trim()
            }
            val rawRefs = last.listItemRefs.getOrNull(idx).orEmpty()
            val adjustedRefs = if (info != null && info.category != Tier2Category.C) {
                rawRefs.mapNotNull { ref ->
                    val np = ref.charOffsetInBlock - info.prefixLen
                    if (np >= 0) ref.copy(charOffsetInBlock = np) else null
                }
            } else {
                rawRefs.filterNot { it.charOffsetInBlock == 0 && it.markerKey == key }
            }
            out += makeBlock(
                index = out.size,
                kind = MarkdownBlockKind.FOOTNOTE,
                cleanText = body,
                fnRefs = adjustedRefs,
                fnMarkerDisplay = display,
                fnMarkerKey = key,
            )
        }
        return out
    }

    private fun promoteNotesAndExtractBareRefs(
        blocks: List<ParsedBlock>,
        chapterRoleHint: ChapterRole?,
        hasNoteChapters: Boolean,
    ): List<ParsedBlock> {
        val isNotesChapter = chapterRoleHint == ChapterRole.NOTES
        val notesStartIdx: Int? = if (isNotesChapter) {
            -1
        } else {
            blocks.indexOfFirst { it.kind == MarkdownBlockKind.HEADING && NOTE_HEADING_RE.matches(it.cleanText) }
                .takeIf { it >= 0 }
        }

        val working = blocks.toMutableList()
        if (notesStartIdx != null) {
            for (idx in (notesStartIdx + 1) until working.size) {
                val blk = working[idx]
                if (blk.kind != MarkdownBlockKind.PARAGRAPH) continue
                val info = matchTier2Prefix(blk.cleanText, allowDot = true) ?: continue
                working[idx] = promoteBlockToFootnote(blk, info)
            }
        } else {
            val trailingRun = mutableListOf<Pair<Int, Tier2Match>>()
            var family = ""
            for (idx in working.indices.reversed()) {
                val blk = working[idx]
                if (blk.kind != MarkdownBlockKind.PARAGRAPH) break
                val info = matchTier2Prefix(blk.cleanText)
                if (info == null || info.category == Tier2Category.C) break
                if (family.isEmpty()) {
                    family = info.family
                } else if (info.family != family) {
                    break
                }
                trailingRun += idx to info
            }
            if (trailingRun.size >= 3) {
                for ((idx, info) in trailingRun) {
                    working[idx] = promoteBlockToFootnote(working[idx], info)
                }
            }

            val allRefKeys = working.asSequence()
                .flatMap { it.fnRefs.asSequence() }
                .flatMap { markerAltKeys(it.markerKey).asSequence() }
                .toSet()
            if (allRefKeys.isNotEmpty()) {
                for (idx in working.indices) {
                    val blk = working[idx]
                    if (blk.kind != MarkdownBlockKind.PARAGRAPH) continue
                    val info = matchTier2Prefix(blk.cleanText) ?: continue
                    if (markerAltKeys(info.key).any { it in allRefKeys }) {
                        working[idx] = promoteBlockToFootnote(blk, info)
                    }
                }
            }
        }

        if (isNotesChapter) return working

        val candidateKeys = buildSet {
            for (blk in working) {
                if (blk.kind == MarkdownBlockKind.FOOTNOTE && blk.fnMarkerKey.isNotEmpty()) {
                    addAll(markerAltKeys(blk.fnMarkerKey))
                }
            }
        }
        if (candidateKeys.isEmpty() && !hasNoteChapters) return working

        val scanLimit = notesStartIdx ?: working.size
        for (idx in 0 until scanLimit) {
            val blk = working[idx]
            if (blk.kind != MarkdownBlockKind.PARAGRAPH && blk.kind != MarkdownBlockKind.QUOTE) continue
            val text = blk.cleanText
            if (text.isEmpty()) continue
            val accepted = mutableListOf<Tuple4<Int, Int, String, String>>()
            for (m in BARE_REF_RE.findAll(text)) {
                val before = text.substring(0, m.range.first)
                if (before.isBlank()) continue
                if (before.trimEnd().endsWith("^")) continue
                val (display, key, style) = bareRefKey(m)
                if (key.isEmpty()) continue
                val hasLocalCandidate = markerAltKeys(key).any { it in candidateKeys }
                val allowedByCrossFile = hasNoteChapters && (style == "zhu" || style == "circled")
                if (!hasLocalCandidate && !allowedByCrossFile) continue
                accepted += Tuple4(m.range.first, m.range.last + 1, display, key)
            }
            if (accepted.isEmpty()) continue

            val spans = accepted.map { it.first to it.second }
            val shiftedExisting = blk.fnRefs.map { ref ->
                var pos = ref.charOffsetInBlock
                var removed = 0
                for ((start, end) in spans) {
                    if (end <= pos) {
                        removed += end - start
                    } else if (start < pos) {
                        pos = start
                    }
                }
                ref.copy(charOffsetInBlock = (pos - removed).coerceAtLeast(0))
            }

            val updatedBuf = StringBuilder()
            val addedRefs = mutableListOf<InlineFnRef>()
            var cursor = 0
            for ((start, end, display, key) in accepted) {
                updatedBuf.append(text, cursor, start)
                addedRefs += InlineFnRef(
                    markerDisplay = display,
                    markerKey = key,
                    targetFile = "",
                    targetFragment = "",
                    charOffsetInBlock = updatedBuf.length,
                )
                cursor = end
            }
            updatedBuf.append(text, cursor, text.length)
            val combinedRefs = (shiftedExisting + addedRefs).sortedBy { it.charOffsetInBlock }
            working[idx] = blk.copy(
                cleanText = updatedBuf.toString(),
                fnRefs = combinedRefs,
            )
        }
        return working
    }

    private data class Tuple4<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private fun bareRefKey(match: MatchResult): Triple<String, String, String> {
        val groups = match.groups
        val mapping = listOf(
            "zhu" to "zhu",
            "zhuT" to "zhu",
            "bracket" to "bracket",
            "fullbr" to "bracket",
            "fullwidth" to "bracket",
            "lenticular" to "bracket",
            "circled" to "circled",
        )
        for ((gName, style) in mapping) {
            val g = groups[gName] ?: continue
            val raw = if (style == "zhu") match.value.trim() else g.value
            val (display, key) = normalizeMarker(raw)
            return Triple(display, key, style)
        }
        return Triple("", "", "")
    }

    private fun pairGenericIconsWithLoneDefs(blocks: List<ParsedBlock>): List<ParsedBlock> {
        val localDefKeys = blocks.asSequence()
            .filter { it.kind == MarkdownBlockKind.FOOTNOTE && it.fnMarkerKey.isNotEmpty() }
            .flatMap { markerAltKeys(it.fnMarkerKey).asSequence() }
            .toSet()
        val referencedKeys = blocks.asSequence()
            .flatMap { it.fnRefs.asSequence() }
            .filter { it.targetFile.isEmpty() }
            .flatMap { markerAltKeys(it.markerKey).asSequence() }
            .toSet()

        val loneDefs = blocks.filter {
            it.kind == MarkdownBlockKind.FOOTNOTE &&
                it.fnMarkerKey.isNotEmpty() &&
                markerAltKeys(it.fnMarkerKey).none { k -> k in referencedKeys }
        }
        if (loneDefs.isEmpty()) return blocks

        val genericRefLocations = mutableListOf<Triple<Int, Int, Int>>()
        blocks.forEachIndexed { bIdx, blk ->
            if (blk.listItemRefs.isNotEmpty()) {
                blk.listItemRefs.forEachIndexed { itemIdx, refs ->
                    refs.forEachIndexed { rIdx, ref ->
                        if (ref.isIcon &&
                            ref.markerDisplay.lowercase() in GENERIC_ICON_MARKERS &&
                            markerAltKeys(ref.markerKey).none { it in localDefKeys }
                        ) {
                            genericRefLocations += Triple(bIdx, itemIdx, rIdx)
                        }
                    }
                }
            } else {
                blk.fnRefs.forEachIndexed { rIdx, ref ->
                    if (ref.isIcon &&
                        ref.markerDisplay.lowercase() in GENERIC_ICON_MARKERS &&
                        markerAltKeys(ref.markerKey).none { it in localDefKeys }
                    ) {
                        genericRefLocations += Triple(bIdx, -1, rIdx)
                    }
                }
            }
        }
        if (genericRefLocations.size != loneDefs.size) return blocks

        val out = blocks.toMutableList()
        genericRefLocations.zip(loneDefs).forEach { (loc, defBlk) ->
            val (bIdx, itemIdx, rIdx) = loc
            val blk = out[bIdx]
            val (disp, key) = normalizeMarker(defBlk.fnMarkerDisplay.ifEmpty { defBlk.fnMarkerKey })
            if (itemIdx < 0) {
                val updatedRefs = blk.fnRefs.toMutableList()
                updatedRefs[rIdx] = updatedRefs[rIdx].copy(markerDisplay = disp, markerKey = key)
                out[bIdx] = blk.copy(fnRefs = updatedRefs)
            } else {
                val updatedItems = blk.listItemRefs.toMutableList()
                val updatedList = updatedItems[itemIdx].toMutableList()
                updatedList[rIdx] = updatedList[rIdx].copy(markerDisplay = disp, markerKey = key)
                updatedItems[itemIdx] = updatedList
                out[bIdx] = blk.copy(listItemRefs = updatedItems, fnRefs = updatedItems.flatten())
            }
        }
        return out
    }

    private fun assignHeadingPaths(blocks: List<ParsedBlock>, chapterTitle: String): List<ParsedBlock> {
        val stack = mutableListOf<Pair<Int, String>>()
        val cleanTitle = TextSanitizer.cleanInline(chapterTitle)
        if (cleanTitle.isNotEmpty()) {
            stack += 1 to cleanTitle
        }
        return blocks.map { blk ->
            if (blk.kind == MarkdownBlockKind.HEADING) {
                val lvl = blk.level ?: 2
                val headingText = blk.cleanText.trim()
                while (stack.isNotEmpty() && stack.last().first >= lvl) {
                    stack.removeAt(stack.lastIndex)
                }
                if (headingText.isNotEmpty()) {
                    stack += lvl to headingText
                }
            }
            val path = stack.joinToString(" > ") { it.second }
            blk.copy(headingPath = path)
        }
    }

    private fun makeBlock(
        index: Int,
        kind: MarkdownBlockKind,
        cleanText: String,
        level: Int? = null,
        lang: String = "",
        imageRel: String = "",
        imageAlt: String = "",
        listItems: List<String> = emptyList(),
        listItemRefs: List<List<InlineFnRef>> = emptyList(),
        tableHead: List<String> = emptyList(),
        tableRows: List<List<String>> = emptyList(),
        fnRefs: List<InlineFnRef> = emptyList(),
        fnMarkerDisplay: String = "",
        fnMarkerKey: String = "",
        fnBackFile: String = "",
    ): ParsedBlock = ParsedBlock(
        id = "B${(index + 1).toString().padStart(2, '0')}",
        blockIndex = index,
        kind = kind,
        headingPath = "",
        cleanText = cleanText,
        charStart = 0,
        charEnd = cleanText.length,
        level = level,
        lang = lang,
        imageRel = imageRel,
        imageAlt = imageAlt,
        listItems = listItems,
        listItemRefs = listItemRefs,
        tableHead = tableHead,
        tableRows = tableRows,
        fnRefs = fnRefs,
        fnMarkerDisplay = fnMarkerDisplay,
        fnMarkerKey = fnMarkerKey,
        fnBackFile = fnBackFile,
    )
}
