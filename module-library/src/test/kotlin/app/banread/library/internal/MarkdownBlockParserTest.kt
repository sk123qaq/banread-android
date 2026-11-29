package app.banread.library.internal

import app.banread.model.ChapterRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownBlockParserTest {

    @Test
    fun `parses section separators and ordered lists into distinct blocks`() {
        val parsed = MarkdownBlockParser.parse(
            """
            ## 小节标题

            第一段正文。

            ---

            1. 第一项
            2. 第二项

            - 无序一
            - 无序二

            > 引文段落

            | 列一 | 列二 |
            | --- | --- |
            | 甲 | 乙 |

            ![插图图注](images/figure.png)

            ```kotlin
            val answer = 42
            ```

            [^1]: 脚注正文
            """.trimIndent(),
            fallbackTitle = "慢读的秩序",
            chapterRoleHint = ChapterRole.BODY,
        )

        val kinds = parsed.blocks.map { it.kind }
        assertTrue("section separator should survive parsing", kinds.contains(MarkdownBlockKind.HR))
        assertTrue("numbered list should be ordered", kinds.contains(MarkdownBlockKind.ORDERED_LIST))
        assertTrue("bullet list should stay unordered", kinds.contains(MarkdownBlockKind.LIST))
        assertTrue(kinds.contains(MarkdownBlockKind.QUOTE))
        assertTrue(kinds.contains(MarkdownBlockKind.TABLE))
        assertTrue(kinds.contains(MarkdownBlockKind.IMAGE))
        assertTrue(kinds.contains(MarkdownBlockKind.CODE))
        assertTrue(kinds.contains(MarkdownBlockKind.FOOTNOTE))

        val ordered = parsed.blocks.first { it.kind == MarkdownBlockKind.ORDERED_LIST }
        assertEquals(listOf("第一项", "第二项"), ordered.listItems)
        val image = parsed.blocks.first { it.kind == MarkdownBlockKind.IMAGE }
        assertEquals("插图图注", image.imageAlt)
        val footnote = parsed.blocks.first { it.kind == MarkdownBlockKind.FOOTNOTE }
        assertEquals("1", footnote.fnMarkerDisplay)
    }

    @Test
    fun `parses nested bracket caret footnotes without residual syntax and guards ordinary brackets`() {
        val parsed = MarkdownBlockParser.parse(
            """
            # 第三章

            万历十五年[1587]的制度困境[注：并非脚注]，见前句[^[2]^]()，次句^[^[3]^]()^，跨链[^[12]^](#fn12)，以及普通链接[官网](https://example.com)。

            ## 注释

            [[2]]()关于田赋与财政。

            [[3]]()关于文官体系。

            [[12]]()关于地方治理。
            """.trimIndent(),
            chapterRoleHint = ChapterRole.BODY,
        )

        val bodyPara = parsed.blocks.first { it.kind == MarkdownBlockKind.PARAGRAPH }
        assertEquals(
            "万历十五年[1587]的制度困境[注：并非脚注]，见前句，次句，跨链，以及普通链接官网。",
            bodyPara.cleanText,
        )
        assertTrue(bodyPara.cleanText.none { it == '^' })
        assertEquals(listOf("2", "3", "12"), bodyPara.fnRefs.map { it.markerDisplay })
        assertEquals("fn12", bodyPara.fnRefs[2].targetFragment)

        val footnotes = parsed.blocks.filter { it.kind == MarkdownBlockKind.FOOTNOTE }
        assertEquals(listOf("2", "3", "12"), footnotes.map { it.fnMarkerDisplay })
    }

    @Test
    fun `handles word conditional notes, inline footnote icons, bare refs with alt keys, and trailing notes`() {
        val parsed = MarkdownBlockParser.parse(
            """
            # 第四章

            第一句[^[if !supportFootnotes]^[7]^^]()，第二句^![note](images/note_2.png)^，第三句^[![icon](images/note.png)]()^，第四句有注6，第五句有[4]与①，以及非脚注[1999]。

            - [[1]]() 列表尾注一
            - [[2]]() 列表尾注二
            - [[6]]() 列表尾注六
            """.trimIndent(),
            chapterRoleHint = ChapterRole.BODY,
        )

        val bodyPara = parsed.blocks.first { it.kind == MarkdownBlockKind.PARAGRAPH }
        assertTrue("Residual icon wrapper remained: ${bodyPara.cleanText}", !bodyPara.cleanText.contains("^"))
        assertTrue("Residual empty link remained: ${bodyPara.cleanText}", !bodyPara.cleanText.contains("[]()"))
        assertTrue("Ordinary bracketed year must remain intact: ${bodyPara.cleanText}", bodyPara.cleanText.contains("[1999]"))
        assertTrue("Bare note ref should be extracted: ${bodyPara.cleanText}", !bodyPara.cleanText.contains("注6"))
        assertEquals(listOf("7", "2", "note", "注6", "①"), bodyPara.fnRefs.map { it.markerDisplay })
        assertEquals("1", bodyPara.fnRefs.last().markerKey)

        val genericIconPaired = MarkdownBlockParser.parse(
            """
            # 图标配对

            文中插入无编号图标^![note](images/note.png)^。

            ## 注释

            [[8]]() 对应唯一的孤立尾注。
            """.trimIndent(),
            chapterRoleHint = ChapterRole.BODY,
        )
        val iconRef = genericIconPaired.blocks.first { it.kind == MarkdownBlockKind.PARAGRAPH }.fnRefs.single()
        assertEquals("8", iconRef.markerDisplay)
        assertEquals("8", iconRef.markerKey)

        val footnotes = parsed.blocks.filter { it.kind == MarkdownBlockKind.FOOTNOTE }
        assertEquals(listOf("1", "2", "6"), footnotes.map { it.fnMarkerDisplay })

        val trailingParaNotes = MarkdownBlockParser.parse(
            """
            # 第五章

            正文段落提及三条注记^[[1]]()^与^[[2]]()^与^[[3]]()^。

            [1] 第一条无标题尾注。

            [2] 第二条无标题尾注。

            [3] 第三条无标题尾注。
            """.trimIndent(),
            chapterRoleHint = ChapterRole.BODY,
        )
        val promotedNotes = trailingParaNotes.blocks.filter { it.kind == MarkdownBlockKind.FOOTNOTE }
        assertEquals(3, promotedNotes.size)
        assertEquals(listOf("1", "2", "3"), promotedNotes.map { it.fnMarkerDisplay })
    }

    @Test
    fun `parses embedded html tables into structured TABLE blocks`() {
        val parsed = MarkdownBlockParser.parse(
            """
            # 第六章

            表格说明如下：

            <table border="1">
              <thead><tr><th>年份</th><th>事件 &amp; 备注{.calibre1}</th></tr></thead>
              <tbody>
                <tr><td>1587</td><td>丁亥年<br/>万历十五年[[2]]()</td></tr>
              </tbody>
            </table>

            表后正文。
            """.trimIndent(),
            chapterRoleHint = ChapterRole.BODY,
        )

        val table = parsed.blocks.first { it.kind == MarkdownBlockKind.TABLE }
        assertEquals(listOf("年份", "事件 & 备注"), table.tableHead)
        assertEquals(listOf(listOf("1587", "丁亥年 万历十五年")), table.tableRows)
        assertTrue(table.cleanText.contains("年份: 1587; 事件 & 备注: 丁亥年 万历十五年"))
        assertTrue(!table.cleanText.contains("<table"))
        assertTrue(!table.cleanText.contains(".calibre1"))
    }
}
