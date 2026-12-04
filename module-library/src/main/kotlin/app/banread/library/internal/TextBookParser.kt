package app.banread.library.internal

import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.ChapterRole
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * TXT / Markdown import support: encoding sniffing, chapter detection and Markdown block extraction.
 */
internal object TextBookParser {
    const val MAX_TEXT_BOOK_BYTES = 64L * 1024L * 1024L
    private const val MAX_CHAPTER_TITLE_CHARS = 60
    private const val MAX_CHAPTERS = 20_000

    data class ParsedTextBook(
        val formatName: String,
        val title: String,
        val author: String,
        val subjects: List<String>,
        val chapters: List<RoleAndSplit.RawChapterCandidate>,
    )

    fun parse(file: File, format: DetectedFormat, displayName: String): ParsedTextBook {
        val isMarkdown = format == DetectedFormat.MD
        if (file.length() > MAX_TEXT_BOOK_BYTES) fail("Text book exceeds 64 MiB")
        val rawBytes = file.readBytes()
        if (rawBytes.size.toLong() > MAX_TEXT_BOOK_BYTES) {
            fail("Text book exceeds 64 MiB")
        }
        val text = decodeTextBookBytes(rawBytes)
        val fallbackTitle = LocalBookInspector.cleanImportedBookTitle(
            displayName.ifBlank { file.name },
            file.nameWithoutExtension.ifBlank { "未命名图书" },
        )
        return if (isMarkdown) {
            parseMarkdown(text, fallbackTitle)
        } else {
            parsePlainText(text, fallbackTitle)
        }
    }

    fun decodeTextBookBytes(rawBytes: ByteArray): String {
        if (rawBytes.isEmpty()) fail("Text book is empty")
        if (rawBytes.size.toLong() > MAX_TEXT_BOOK_BYTES) fail("Text book exceeds 64 MiB")
        // BOM detection must run before the NUL probe: UTF-16 text legitimately contains zero bytes.
        val charsetAndOffset = detectBom(rawBytes)
        if (charsetAndOffset == null) {
            val probeLength = minOf(rawBytes.size, 8192)
            for (i in 0 until probeLength) {
                if (rawBytes[i] == 0.toByte()) fail("Text book looks like binary data")
            }
        }
        val (charset, offset) = if (charsetAndOffset != null) {
            charsetAndOffset
        } else {
            decodeStrictUtf8(rawBytes)?.let { return normalizeNewlines(it).ifBlank { fail("Text book is empty") } }
            Charset.forName("GB18030") to 0
        }
        val decoded = try {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(rawBytes, offset, rawBytes.size - offset))
                .toString()
        } catch (ex: CharacterCodingException) {
            fail("Text book encoding could not be decoded")
        }
        val normalized = normalizeNewlines(decoded)
        if (normalized.isBlank()) fail("Text book is empty")
        return normalized
    }

    private fun detectBom(bytes: ByteArray): Pair<Charset, Int>? {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return Charsets.UTF_8 to 3
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return Charsets.UTF_16LE to 2
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return Charsets.UTF_16BE to 2
        }
        return null
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (ex: CharacterCodingException) {
        null
    }

    private fun normalizeNewlines(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n')


    private fun parseMarkdown(text: String, fallbackTitle: String): ParsedTextBook {
        val (meta, body) = TextSanitizer.stripYamlFrontMatter(text)
        val lines = body.lines()
        val h1 = mutableListOf<Int>()
        val h2 = mutableListOf<Int>()
        var fence: String? = null
        for ((index, line) in lines.withIndex()) {
            val trimmed = line.trimStart()
            val fenceMarker = when {
                trimmed.startsWith("```") -> "```"
                trimmed.startsWith("~~~") -> "~~~"
                else -> null
            }
            if (fenceMarker != null) {
                if (fence == null) fence = fenceMarker else if (fence == fenceMarker) fence = null
                continue
            }
            if (fence != null) continue
            if (line.startsWith("# ")) h1 += index
            else if (line.startsWith("## ")) h2 += index
        }

        val metaTitle = meta["title"]?.trim().orEmpty()
        val metaAuthor = meta["author"]?.trim().orEmpty()

        var headingIndexes: List<Int>
        var bookTitle = metaTitle.ifBlank { fallbackTitle }
        var subtitleFromH1 = false
        when {
            h1.size >= 2 -> headingIndexes = h1
            h1.size == 1 && h2.size >= 2 -> {
                bookTitle = metaTitle.ifBlank { headingText(lines[h1.first()]).ifBlank { fallbackTitle } }
                headingIndexes = h2
                subtitleFromH1 = true
            }
            h2.size >= 2 -> headingIndexes = h2
            h1.size == 1 -> headingIndexes = h1
            else -> headingIndexes = emptyList()
        }
        if (headingIndexes.isEmpty()) headingIndexes = (h1 + h2).sorted()

        val chapters = mutableListOf<RoleAndSplit.RawChapterCandidate>()
        if (headingIndexes.size >= 1) {
            val firstHeading = headingIndexes.first()
            val preface = lines.subList(0, firstHeading)
                .filterNot { it.trimStart().startsWith("#") }
                .filterNot { META_LINE_RE.matches(it.trim()) }
                .joinToString("\n")
                .trim()
            val hasPrefaceChapter = preface.isNotBlank() && TextSanitizer.nonSpaceCount(preface) > 0 && !subtitleFromH1
            if (hasPrefaceChapter) {
                chapters += buildChapter(
                    title = "序言",
                    content = preface,
                    index = chapters.size + 1,
                    bookTitle = bookTitle,
                )
            }
            val singleNonEmptyHeading = !hasPrefaceChapter && headingIndexes.size == 1
            for ((position, start) in headingIndexes.withIndex()) {
                val end = headingIndexes.getOrNull(position + 1) ?: lines.size
                var content = lines.subList(start, end).joinToString("\n").trim()
                if (position == 0 && subtitleFromH1 && preface.isNotBlank()) {
                    content = preface + "\n\n" + content
                }
                if (content.isBlank()) continue
                val title = headingText(lines[start]).ifBlank { "第 ${position + 1} 节" }
                chapters += buildChapter(
                    title = title,
                    content = content,
                    index = chapters.size + 1,
                    bookTitle = bookTitle,
                    isOnlyChapter = singleNonEmptyHeading,
                )
            }
        }

        if (chapters.isEmpty()) {
            chapters += buildChapter(
                title = bookTitle,
                content = body.trim(),
                index = 1,
                bookTitle = bookTitle,
                isOnlyChapter = true,
            )
        }

        val author = metaAuthor.ifBlank { extractAuthorFromText(body) }
        return ParsedTextBook("MD", bookTitle, author, emptyList(), chapters.take(MAX_CHAPTERS))
    }

    private fun headingText(line: String): String =
        line.trimStart('#').trim().trimEnd('#').trim().take(MAX_CHAPTER_TITLE_CHARS)


    private fun parsePlainText(text: String, fallbackTitle: String): ParsedTextBook {
        val lines = text.lines()
        val chapterLines = mutableListOf<Int>()
        for ((index, line) in lines.withIndex()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.length > MAX_CHAPTER_TITLE_CHARS) continue
            val prevBlank = index == 0 || lines[index - 1].isBlank()
            val nextBlank = index + 1 >= lines.size || lines[index + 1].isBlank()
            if (isChineseChapterTitle(trimmed) ||
                isSpecialSectionTitle(trimmed) ||
                isEnglishChapterTitle(trimmed) ||
                (prevBlank && nextBlank && NUMBERED_TITLE_RE.matches(trimmed))
            ) {
                chapterLines += index
            }
        }

        val hasPreface = chapterLines.firstOrNull()?.let { first ->
            lines.subList(0, first).any { it.isNotBlank() }
        } == true

        val chapters = mutableListOf<RoleAndSplit.RawChapterCandidate>()
        val metaTitle = extractTitleFromText(lines.take(20))
        val metaAuthor = extractAuthorFromText(lines.take(40).joinToString("\n"))
        var bookTitle = metaTitle.ifBlank { fallbackTitle }
        if (chapterLines.size >= 2 || (chapterLines.size == 1 && hasPreface)) {
            val firstHeading = chapterLines.first()
            val prefaceLines = lines.subList(0, firstHeading)
                .filterNot { META_LINE_RE.matches(it.trim()) }
            val preface = prefaceLines.joinToString("\n").trim()
            val firstTitle = lines[firstHeading].trim()
            val prefaceMergesIntoFirst = preface.isNotBlank() &&
                isSpecialSectionTitle(firstTitle) &&
                PREFACE_TITLE_RE.matches(firstTitle)
            val hasPrefaceChapter = preface.isNotBlank() && !prefaceMergesIntoFirst
            if (hasPrefaceChapter) {
                chapters += buildChapter("序言", normalizeTextBody(preface), chapters.size + 1, bookTitle)
            }
            val singleChapter = !hasPrefaceChapter && chapterLines.size == 1
            for ((position, start) in chapterLines.withIndex()) {
                val end = chapterLines.getOrNull(position + 1) ?: lines.size
                val bodyLines = lines.subList(start + 1, end)
                val title = lines[start].trim()
                val content = if (position == 0 && prefaceMergesIntoFirst) {
                    (preface + "\n\n" + bodyLines.joinToString("\n")).trim()
                } else {
                    bodyLines.joinToString("\n").trim()
                }
                if (content.isBlank()) {
                    chapters += buildChapter(
                        title = title,
                        content = normalizeTextBody(content.ifBlank { title }),
                        index = chapters.size + 1,
                        bookTitle = bookTitle,
                        isOnlyChapter = singleChapter,
                    )
                    continue
                }
                chapters += buildChapter(
                    title = title,
                    content = normalizeTextBody(content),
                    index = chapters.size + 1,
                    bookTitle = bookTitle,
                    isOnlyChapter = singleChapter,
                )
            }
        }

        if (chapters.isEmpty()) {
            val head = lines.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (metaTitle.isBlank() && head.isNotEmpty() && head.length <= 40 &&
                !head.startsWith("作者") && !head.contains('。') && !head.contains('.')
            ) {
                bookTitle = head
            }
            chapters += buildChapter(bookTitle, normalizeTextBody(text.trim()), 1, bookTitle, isOnlyChapter = true)
        }

        return ParsedTextBook("TXT", bookTitle, metaAuthor, emptyList(), chapters.take(MAX_CHAPTERS))
    }

    private fun isChineseChapterTitle(line: String): Boolean =
        CHINESE_CHAPTER_RE.matches(line) || SPECIAL_SECTION_RE.matches(line)

    private fun isSpecialSectionTitle(line: String): Boolean = SPECIAL_SECTION_RE.matches(line)

    private fun isEnglishChapterTitle(line: String): Boolean = ENGLISH_CHAPTER_RE.matches(line)

    /**
     * Chinese TXT files come in two shapes: paragraphs separated by blank lines, or paragraphs
     * separated only by a line break (usually with full-width indentation). Both are converted to
     * blank-line separated Markdown paragraphs so [MarkdownBlockParser] keeps real paragraphs.
     */
    private fun normalizeTextBody(body: String): String {
        val lines = body.lines()
        val paragraphs = mutableListOf<String>()
        val buffer = StringBuilder()
        var previousEnded = false
        fun flush() {
            val text = buffer.toString().trim()
            if (text.isNotEmpty()) paragraphs += text
            buffer.setLength(0)
            previousEnded = false
        }
        for (raw in lines) {
            if (raw.isBlank()) {
                flush()
                continue
            }
            val trimmed = raw.trim()
            val indented = raw.firstOrNull()?.let { it == '\u3000' || it == ' ' || it == '\t' } == true
            if (buffer.isNotEmpty() && (indented || previousEnded)) flush()
            if (buffer.isNotEmpty()) buffer.append(' ')
            buffer.append(trimmed)
            previousEnded = endsParagraph(trimmed)
        }
        flush()
        if (paragraphs.size <= 1) return collapseBlankLines(lines.joinToString("\n"))
        return paragraphs.joinToString("\n\n")
    }

    private fun endsParagraph(line: String): Boolean {
        val text = line.trimEnd().trimEnd('”', '』', '」', '》', ')', '）')
        if (text.isEmpty()) return false
        return text.last() in "。！？…；;.!?"
    }

    private fun extractTitleFromText(lines: List<String>): String =
        lines.asSequence().firstNotNullOfOrNull { line ->
            TITLE_LINE_RE.find(line.trim())?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_CHAPTER_TITLE_CHARS }
        }.orEmpty()

    private fun collapseBlankLines(text: String): String =
        text.split(Regex("\\n\\s*\\n+")).joinToString("\n\n") { it.trim() }.trim()

    private fun extractAuthorFromText(text: String): String {
        for (line in text.lineSequence().take(60)) {
            val trimmed = line.trim()
            val match = AUTHOR_LINE_RE.find(trimmed) ?: continue
            val value = match.groupValues[1].trim()
            if (value.isNotEmpty() && value.length <= 60) return value
        }
        return ""
    }

    private fun buildChapter(
        title: String,
        content: String,
        index: Int,
        bookTitle: String,
        isOnlyChapter: Boolean = false,
    ): RoleAndSplit.RawChapterCandidate {
        val safeTitle = title.trim().take(MAX_CHAPTER_TITLE_CHARS).ifBlank { "第 $index 节" }
        val parsed = MarkdownBlockParser.parse(content, fallbackTitle = safeTitle)
        val blocks = parsed.blocks
        val chars = blocks.sumOf { TextSanitizer.nonSpaceCount(it.cleanText) }
        val role: ChapterRole = RoleAndSplit.classifyChapterRole(
            title = safeTitle,
            body = blocks.joinToString("\n\n") { it.cleanText },
            fileName = "chapter_$index.txt",
            bookTitle = bookTitle,
            isOnlyChapter = isOnlyChapter,
        )
        val n = index.toString().padStart(2, '0')
        return RoleAndSplit.RawChapterCandidate(
            n = n,
            stem = "${n}_${safeStem(safeTitle)}",
            fileName = "${n}_book.txt",
            title = safeTitle,
            role = role,
            chars = chars,
            blocks = blocks,
            rawMarkdown = content,
            rawContentBytes = content.toByteArray(Charsets.UTF_8),
        )
    }

    private fun safeStem(title: String): String = title
        .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
        .trim('_')
        .ifBlank { "chapter" }
        .take(48)

    private fun fail(message: String): Nothing =
        throw AppFailureException(AppFailure.UnsupportedDrmOrFormat(message), message)

    private val CHINESE_CHAPTER_RE = Regex(
        "^第[零一二三四五六七八九十百千万两0-9]{1,8}[章节回卷部篇节集话](?:[\\s:：·—-].*)?$",
    )
    private val SPECIAL_SECTION_RE = Regex(
        "^(?:序章|序言|前言|引子|楔子|后记|尾声|番外|附录)(?:[\\s:：·—-].*)?$",
    )
    private val ENGLISH_CHAPTER_RE = Regex(
        "^(?:Chapter|Part|Book|Prologue|Epilogue|Preface|Appendix)\\b.*$",
        RegexOption.IGNORE_CASE,
    )
    private val NUMBERED_TITLE_RE = Regex("^\\d{1,3}[.、]\\s+.+$")
    private val TITLE_LINE_RE = Regex("^(?:书名|标题|title)\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val META_LINE_RE = Regex("^(?:书名|标题|作者|title|author)\\s*[:：].*$", RegexOption.IGNORE_CASE)
    private val PREFACE_TITLE_RE = Regex("^(?:序章|序言|前言|引子|楔子)$")
    private val AUTHOR_LINE_RE = Regex("^作者\\s*[:：]\\s*(.+)$")
}
