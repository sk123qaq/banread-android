package app.banread.library.internal

import app.banread.model.ChapterRole
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class XhtmlBookCompilerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `compiles chapter hierarchy and reading blocks into xhtml`() {
        val blocks = listOf(
            block(0, MarkdownBlockKind.HEADING, "慢读的秩序", level = 1),
            block(1, MarkdownBlockKind.HEADING, "一、把速度放下来", level = 2),
            block(2, MarkdownBlockKind.PARAGRAPH, "第一段正文。"),
            block(3, MarkdownBlockKind.QUOTE, "引文也应有自己的呼吸。"),
            block(4, MarkdownBlockKind.LIST, "无序一\n无序二", listItems = listOf("无序一", "无序二")),
            block(5, MarkdownBlockKind.ORDERED_LIST, "第一项\n第二项", listItems = listOf("第一项", "第二项")),
            block(
                6,
                MarkdownBlockKind.TABLE,
                "甲 乙",
                tableHead = listOf("列一", "列二"),
                tableRows = listOf(listOf("甲", "乙")),
            ),
            block(7, MarkdownBlockKind.CODE, "val answer = 42", lang = "kotlin"),
            block(8, MarkdownBlockKind.IMAGE, "", imageRel = "images/figure.png", imageAlt = "插图图注"),
            block(9, MarkdownBlockKind.FOOTNOTE, "脚注正文", fnMarkerDisplay = "1", fnMarkerKey = "1"),
            block(10, MarkdownBlockKind.HR, ""),
            block(11, MarkdownBlockKind.PARAGRAPH, "最后一段。"),
        )
        val chapter = RoleAndSplit.FinalizedChapter(
            ordinal = 1,
            originalOrdinal = 1,
            n = "1",
            title = "慢读的秩序",
            role = ChapterRole.BODY,
            merged = false,
            sourceFiles = listOf("ch1.md"),
            contentSha256 = "",
            chars = blocks.sumOf { it.cleanText.length },
            blocks = blocks,
            virtualSplitParentOrdinal = null,
            oldToNewBlockMap = emptyMap(),
        )
        val compiled = File(tempFolder.root, "compiled")
        XhtmlBookCompiler.compile(
            compiled,
            XhtmlBookCompiler.CompileInput(
                workId = "test-work",
                title = "慢读",
                author = "测试",
                chapters = listOf(chapter),
                inlineTargets = emptyMap(),
                images = emptyMap(),
            ),
        )

        val xhtml = File(compiled, "OEBPS/ch_01.xhtml").readText()
        assertTrue(
            xhtml.contains(
                """<header class="book-chapter-head" id="B01" data-block-id="B01" data-block-index="0">""",
            ),
        )
        assertTrue(xhtml.contains("""<p class="chapter-kicker">第 1 章</p>"""))
        assertTrue(xhtml.contains("""<h1 class="book-chapter-title">慢读的秩序</h1>"""))
        assertEquals(1, Regex("<h1[ >]").findAll(xhtml).count())
        assertTrue(xhtml.contains("""<h2 class="reader-block reader-block-heading" """))
        assertTrue(xhtml.contains("""<blockquote class="reader-block reader-block-quote" """))
        assertTrue(xhtml.contains("""<ul class="reader-block reader-block-list" """))
        assertTrue(xhtml.contains("""<ol class="reader-block reader-block-list" """))
        assertTrue(xhtml.contains("""<div class="table-wrap reader-block">"""))
        assertTrue(xhtml.contains("""<figure class="reader-block reader-block-figure" """))
        assertTrue(xhtml.contains("<figcaption>插图图注</figcaption>"))
        assertTrue(xhtml.contains("""<hr class="section-break" """))
    }

    @Test
    fun `normalizes image paths from epub hrefs without doubling the images prefix`() {
        val chapter = RoleAndSplit.FinalizedChapter(
            ordinal = 1,
            originalOrdinal = 1,
            n = "1",
            title = "插图",
            role = ChapterRole.BODY,
            merged = false,
            sourceFiles = listOf("ch1.md"),
            contentSha256 = "",
            chars = 0,
            blocks = listOf(
                block(0, MarkdownBlockKind.IMAGE, "", imageRel = "OEBPS/images/pic.png", imageAlt = "图注"),
            ),
            virtualSplitParentOrdinal = null,
            oldToNewBlockMap = emptyMap(),
        )
        val compiled = File(tempFolder.root, "compiled-image")
        XhtmlBookCompiler.compile(
            compiled,
            XhtmlBookCompiler.CompileInput(
                workId = "test-image",
                title = "插图",
                author = "测试",
                chapters = listOf(chapter),
                inlineTargets = emptyMap(),
                images = mapOf("OEBPS/images/pic.png" to byteArrayOf(1, 2, 3)),
            ),
        )

        val xhtml = File(compiled, "OEBPS/ch_01.xhtml").readText()
        assertTrue(xhtml.contains("""<img src="images/pic.png" alt="图注"/>"""))
        assertTrue(File(compiled, "OEBPS/images/pic.png").exists())
    }

    @Test
    fun `emits compact noterefs without outer brackets, marks external notes, and keeps reader-block-footnote aside`() {
        val blocks = listOf(
            ParsedBlock(
                id = "B01",
                blockIndex = 0,
                kind = MarkdownBlockKind.PARAGRAPH,
                headingPath = "正文",
                cleanText = "本地注，跨章注，未知注。",
                charStart = 0,
                charEnd = 11,
                fnRefs = listOf(
                    InlineFnRef("2", "2", "", "", charOffsetInBlock = 3),
                    InlineFnRef("12", "12", "notes.md", "", charOffsetInBlock = 7),
                    InlineFnRef("9", "9", "", "", charOffsetInBlock = 11),
                ),
            ),
            block(1, MarkdownBlockKind.FOOTNOTE, "本地注内容。", fnMarkerDisplay = "2", fnMarkerKey = "2"),
        )
        val chapter = RoleAndSplit.FinalizedChapter(
            ordinal = 1,
            originalOrdinal = 1,
            n = "01",
            title = "第一章",
            role = ChapterRole.BODY,
            merged = false,
            sourceFiles = listOf("ch1.md"),
            contentSha256 = "",
            chars = 18,
            blocks = blocks,
            virtualSplitParentOrdinal = null,
            oldToNewBlockMap = emptyMap(),
        )
        val inlineTargets = mapOf(
            RefLookupKey(1, "B01", "2", 0, -1) to ResolvedRefTarget(1, "B02", "#B02", "本地注内容。", "2"),
            RefLookupKey(1, "B01", "12", 0, -1) to ResolvedRefTarget(5, "B04", "ch_05.xhtml#B04", "跨章注内容。", "12"),
        )
        val compiled = File(tempFolder.root, "compiled-noteref")
        XhtmlBookCompiler.compile(
            compiled,
            XhtmlBookCompiler.CompileInput(
                workId = "test-noteref",
                title = "测试书",
                author = "作者",
                chapters = listOf(chapter),
                inlineTargets = inlineTargets,
                images = emptyMap(),
            ),
        )

        val xhtml = File(compiled, "OEBPS/ch_01.xhtml").readText()
        assertTrue(xhtml.contains("""<a epub:type="noteref" role="doc-noteref" href="#B02" data-fn-marker="2" class="fn-ref">2</a>"""))
        assertTrue(xhtml.contains("""<a epub:type="noteref" role="doc-noteref" href="ch_05.xhtml#B04" data-fn-marker="12" class="fn-ref is-external">12</a>"""))
        assertTrue(xhtml.contains("""<a epub:type="noteref" role="doc-noteref" href="#fn-9" data-fn-marker="9" class="fn-ref is-external">9</a>"""))
        assertTrue(xhtml.contains("""<aside class="reader-block reader-block-footnote" id="B02" data-block-id="B02" data-block-index="1" epub:type="footnote" role="doc-footnote" data-fn-marker="2">"""))
    }

    @Test
    fun `compiles html table parsed by MarkdownBlockParser into table-wrap with thead and tbody`() {
        val parsed = MarkdownBlockParser.parse(
            """
            # 表格章

            <table>
              <thead><tr><th>年份</th><th>事件</th></tr></thead>
              <tbody><tr><td>1587</td><td>丁亥年</td></tr></tbody>
            </table>
            """.trimIndent(),
            chapterRoleHint = ChapterRole.BODY,
        )
        val chapter = RoleAndSplit.FinalizedChapter(
            ordinal = 1,
            originalOrdinal = 1,
            n = "01",
            title = "表格章",
            role = ChapterRole.BODY,
            merged = false,
            sourceFiles = listOf("ch1.md"),
            contentSha256 = "",
            chars = parsed.nonSpaceChars,
            blocks = parsed.blocks,
            virtualSplitParentOrdinal = null,
            oldToNewBlockMap = emptyMap(),
        )
        val compiled = File(tempFolder.root, "compiled-html-table")
        XhtmlBookCompiler.compile(
            compiled,
            XhtmlBookCompiler.CompileInput(
                workId = "test-html-table",
                title = "表格书",
                author = "作者",
                chapters = listOf(chapter),
                inlineTargets = emptyMap(),
                images = emptyMap(),
            ),
        )
        val xhtml = File(compiled, "OEBPS/ch_01.xhtml").readText()
        assertTrue(xhtml.contains("""<div class="table-wrap reader-block">"""))
        assertTrue(xhtml.contains("""<thead><tr><th>年份</th><th>事件</th></tr></thead>"""))
        assertTrue(xhtml.contains("""<tr><td>1587</td><td>丁亥年</td></tr>"""))
    }

    @Test
    fun `dedupes leading h2 heading modulo punctuation and whitespace`() {
        val chapter = RoleAndSplit.FinalizedChapter(
            ordinal = 1,
            originalOrdinal = 1,
            n = "1",
            title = "第一章：汴京漕运",
            role = ChapterRole.BODY,
            merged = false,
            sourceFiles = listOf("ch1.md"),
            contentSha256 = "",
            chars = 16,
            blocks = listOf(
                block(0, MarkdownBlockKind.HEADING, "《第一章 汴京漕运》", level = 2),
                block(1, MarkdownBlockKind.PARAGRAPH, "正文开篇。"),
            ),
            virtualSplitParentOrdinal = null,
            oldToNewBlockMap = emptyMap(),
        )
        val compiled = File(tempFolder.root, "compiled-dedupe-h2")
        XhtmlBookCompiler.compile(
            compiled,
            XhtmlBookCompiler.CompileInput(
                workId = "test-dedupe-h2",
                title = "江河纪事",
                author = "林栖",
                chapters = listOf(chapter),
                inlineTargets = emptyMap(),
                images = emptyMap(),
            ),
        )
        val xhtml = File(compiled, "OEBPS/ch_01.xhtml").readText()
        assertEquals(1, Regex("<h1[ >]").findAll(xhtml).count())
        assertEquals(0, Regex("<h2[ >]").findAll(xhtml).count())
        assertTrue(xhtml.contains("""<header class="book-chapter-head" id="B01" data-block-id="B01" data-block-index="0">"""))
        assertTrue(xhtml.contains("正文开篇。"))
    }

    @Test
    fun `does not swallow punctuation-only leading heading when normalized title is empty`() {
        val chapter = RoleAndSplit.FinalizedChapter(
            ordinal = 1,
            originalOrdinal = 1,
            n = "1",
            title = "——",
            role = ChapterRole.BODY,
            merged = false,
            sourceFiles = listOf("ch1.md"),
            contentSha256 = "",
            chars = 8,
            blocks = listOf(
                block(0, MarkdownBlockKind.HEADING, "···", level = 2),
                block(1, MarkdownBlockKind.PARAGRAPH, "正文开篇。"),
            ),
            virtualSplitParentOrdinal = null,
            oldToNewBlockMap = emptyMap(),
        )
        val compiled = File(tempFolder.root, "compiled-punct-heading")
        XhtmlBookCompiler.compile(
            compiled,
            XhtmlBookCompiler.CompileInput(
                workId = "test-punct-heading",
                title = "测试书",
                author = "作者",
                chapters = listOf(chapter),
                inlineTargets = emptyMap(),
                images = emptyMap(),
            ),
        )
        val xhtml = File(compiled, "OEBPS/ch_01.xhtml").readText()
        assertEquals(1, Regex("<h2[ >]").findAll(xhtml).count())
    }

    private fun block(
        index: Int,
        kind: MarkdownBlockKind,
        text: String,
        level: Int? = null,
        lang: String = "",
        imageRel: String = "",
        imageAlt: String = "",
        listItems: List<String> = emptyList(),
        tableHead: List<String> = emptyList(),
        tableRows: List<List<String>> = emptyList(),
        fnMarkerDisplay: String = "",
        fnMarkerKey: String = "",
    ): ParsedBlock = ParsedBlock(
        id = "B${(index + 1).toString().padStart(2, '0')}",
        blockIndex = index,
        kind = kind,
        headingPath = "",
        cleanText = text,
        charStart = 0,
        charEnd = text.length,
        level = level,
        lang = lang,
        imageRel = imageRel,
        imageAlt = imageAlt,
        listItems = listItems,
        tableHead = tableHead,
        tableRows = tableRows,
        fnMarkerDisplay = fnMarkerDisplay,
        fnMarkerKey = fnMarkerKey,
    )
}
