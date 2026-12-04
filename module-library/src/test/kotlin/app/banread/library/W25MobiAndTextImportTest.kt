package app.banread.library

import app.banread.library.internal.DetectedFormat
import app.banread.library.internal.LocalBookInspector
import app.banread.library.internal.MobiBookParser
import app.banread.library.internal.TextBookParser
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W25MobiAndTextImportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `utf8 txt with chapter headings becomes multiple chapters with real blocks`() {
        val body = buildString {
            appendLine("第一章 起风")
            appendLine()
            appendLine("　　风从山口吹下来，带着一点潮气。")
            appendLine("　　他合上书，望向远处。")
            appendLine()
            appendLine("第二章 落雨")
            appendLine()
            appendLine("　　雨点砸在瓦上，响声密集。")
            appendLine("　　屋檐下的人都沉默了。")
            appendLine()
            appendLine("第三章 归途")
            appendLine()
            appendLine("　　路很长，但方向清楚。")
        }
        val file = textFile("sample.txt", body)

        val parsed = LocalBookInspector.inspectAndParseTextOrMarkdown(
            file,
            DetectedFormat.TXT,
            "sample.txt",
        )

        assertEquals(3, parsed.chapters.size)
        assertEquals("第一章 起风", parsed.chapters[0].title)
        assertTrue(parsed.chapters.all { it.blocks.isNotEmpty() })
        assertTrue(parsed.chapters[0].blocks.any { it.cleanText.contains("风从山口") })
        assertEquals("TXT", parsed.formatName)
    }


    @Test
    fun `txt header lines provide title and author without a duplicate preface chapter`() {
        val body = buildString {
            appendLine("书名：测试长卷")
            appendLine("作者：林间客")
            appendLine("序言")
            appendLine("这是一段序言。")
            appendLine()
            appendLine("第一章 初见")
            appendLine("第一章的正文段落，句子到这里结束。")
            appendLine("第二段继续展开细节。")
            appendLine()
            appendLine("第二章 风起")
            appendLine("第二章的正文。")
        }
        val file = textFile("header.txt", body)

        val parsed = LocalBookInspector.inspectAndParseTextOrMarkdown(
            file,
            DetectedFormat.TXT,
            "header.txt",
        )

        assertEquals("测试长卷", parsed.title)
        assertEquals("林间客", parsed.author)
        assertEquals(3, parsed.chapters.size)
        assertEquals(listOf("序言", "第一章 初见", "第二章 风起"), parsed.chapters.map { it.title })
        val first = parsed.chapters[1]
        assertFalse(first.blocks.any { it.cleanText.contains("第一章 初见") })
        assertTrue(first.blocks.size >= 2)
        assertTrue(first.blocks.any { it.cleanText.contains("第二段继续展开细节") })
    }

    @Test
    fun `gb18030 txt is decoded without mojibake`() {
        val body = "第一章 春\n\n　　花开满城。\n\n第二章 夏\n\n　　蝉声不断。\n"
        val file = File(tempFolder.newFolder("gb_${System.nanoTime()}"), "gbk.txt")
        file.writeBytes(body.toByteArray(charset("GB18030")))

        val decoded = TextBookParser.decodeTextBookBytes(file.readBytes())

        assertTrue(decoded.contains("花开满城"))
        assertTrue(decoded.contains("蝉声不断"))
    }

    @Test
    fun `markdown with frontmatter and h1 chapters is split by h1`() {
        val markdown = """
            ---
            title: 山海笔记
            author: 林间
            ---
            # 第一章 山
            山在雾里，轮廓模糊。

            # 第二章 海
            海面平得像一张纸。
        """.trimIndent()
        val file = textFile("notes.md", markdown)

        val parsed = LocalBookInspector.inspectAndParseTextOrMarkdown(
            file,
            DetectedFormat.MD,
            "notes.md",
        )

        assertEquals("山海笔记", parsed.title)
        assertEquals("林间", parsed.author)
        assertEquals(2, parsed.chapters.size)
        assertEquals("第一章 山", parsed.chapters[0].title)
        assertTrue(parsed.chapters[1].blocks.any { it.cleanText.contains("海面") })
        assertEquals("MD", parsed.formatName)
    }

    @Test
    fun `binary payload that claims to be text is rejected`() {
        val file = textFile("bad.txt", "abc\u0000def")
        val error = runCatching { TextBookParser.decodeTextBookBytes(file.readBytes()) }.exceptionOrNull()
        assertTrue("expected failure, got $error", error is AppFailureException)
        assertTrue((error as AppFailureException).failure is AppFailure.UnsupportedDrmOrFormat)
    }

    @Test
    fun `palmdoc compressed mobi with exth cover parses sections and images`() {
        val file = sampleMobi(encryptionType = 0)

        val parsed = MobiBookParser.parse(file)

        assertEquals("MOBI", parsed.formatName)
        assertEquals("W25 样例书", parsed.title)
        assertEquals("样例作者", parsed.author)
        println("W25 chapters=" + parsed.chapters.map { it.title to it.blocks.map { b -> b.cleanText } })
        println("W25 images=" + parsed.images.keys + " cover=" + parsed.cover)
        assertTrue("chapters=${parsed.chapters.map { it.title }}", parsed.chapters.size >= 2)
        assertTrue(parsed.chapters[0].blocks.any { it.cleanText.contains("第一章正文") })
        assertTrue(parsed.chapters[1].blocks.any { it.cleanText.contains("第二章正文") })
        assertTrue(parsed.images.containsKey("images/mobi_0.png"))
        assertNotNull(parsed.cover)
        assertEquals("png", parsed.cover?.formatExt)
        assertEquals(1, parsed.cover?.width)
    }

    @Test
    fun `palmdoc lz77 mobi still decodes ascii text into chapters`() {
        val file = sampleMobi(encryptionType = 0, compression = 2)

        val parsed = MobiBookParser.parse(file)

        assertTrue(parsed.chapters.size >= 2)
        assertTrue(parsed.chapters[0].blocks.any { it.cleanText.contains("First chapter body") })
        assertTrue(parsed.chapters[1].blocks.any { it.cleanText.contains("Second chapter body") })
    }

    @Test
    fun `drm encrypted mobi is rejected with unsupported drm`() {
        val file = sampleMobi(encryptionType = 1)
        val error = runCatching { MobiBookParser.parse(file) }.exceptionOrNull()
        assertTrue("expected failure, got $error", error is AppFailureException)
        assertTrue((error as AppFailureException).failure is AppFailure.UnsupportedDrmOrFormat)
        assertTrue((error as AppFailureException).message!!.contains("encryption_type=1"))
    }

    @Test
    fun `sniff format recognises txt and markdown extensions`() {
        val txt = textFile("a.txt", "hello")
        val md = textFile("b.markdown", "# title")
        assertEquals(DetectedFormat.TXT, LocalBookInspector.sniffFormat(txt))
        assertEquals(DetectedFormat.MD, LocalBookInspector.sniffFormat(md))
        assertEquals(
            DetectedFormat.MD,
            LocalBookInspector.sniffFormat(txt, displayName = "book.md"),
        )
    }


    @Test
    fun `huffcdic compressed mobi decodes chapters with a recursive phrase and cover`() {
        val html = buildString {
            append("<html><body>")
            append("<h1>第一章 起笔</h1>")
            repeat(6) { append("<p>第一章正文：HuffCDIC 解码与章节切分协同工作。</p>") }
            append("<mbp:pagebreak/>")
            append("<h1>第二章 承转</h1>")
            repeat(6) { append("<p>第二章正文：词典递归展开后仍然是完整段落。</p>") }
            append("</body></html>")
        }
        val file = huffcdicMobi(html, "编码样例", "样例作者")
        val parsed = MobiBookParser.parse(file)
        assertEquals("MOBI", parsed.formatName)
        assertEquals("编码样例", parsed.title)
        assertEquals("样例作者", parsed.author)
        assertTrue(parsed.chapters.size >= 2)
        assertEquals("第一章 起笔", parsed.chapters.first().title)
        assertTrue(parsed.chapters.first().blocks.size > 1)
        assertNotNull(parsed.cover)
        assertEquals("png", parsed.cover?.formatExt)
    }

    private fun huffcdicMobi(html: String, title: String, author: String): File {
        val chars = linkedSetOf<Char>()
        html.forEach { chars.add(it) }
        val charList = chars.toList()
        require(charList.size <= 254) { "sample uses too many distinct characters" }
        val index = charList.withIndex().associate { it.value to it.index }
        val phrases = mutableListOf<ByteArray>()
        charList.forEach { phrases += it.toString().toByteArray(Charsets.UTF_8) }
        while (phrases.size < 254) phrases += ByteArray(0)
        val recursiveCodes = byteArrayOf(
            (255 - index.getValue(charList[0])).toByte(),
            (255 - index.getValue(charList[1])).toByte(),
        )
        phrases += recursiveCodes
        while (phrases.size < 256) phrases += ByteArray(0)

        val bigram = charList[0].toString() + charList[1]
        val codes = ByteArrayOutputStream()
        var cursor = 0
        while (cursor < html.length) {
            if (html.startsWith(bigram, cursor)) {
                codes.write(255 - 254)
                cursor += 2
            } else {
                codes.write(255 - index.getValue(html[cursor]))
                cursor++
            }
        }
        val stream = codes.toByteArray()
        val textRecords = stream.toList().chunked(4000).map { it.toByteArray() }

        val dict1 = ByteArray(256 * 4)
        val d1 = ByteBuffer.wrap(dict1).order(ByteOrder.BIG_ENDIAN)
        for (i in 0 until 256) d1.putInt(i * 4, (i shl 8) or 8)
        val minmax = ByteArray(32 * 8)
        val mm = ByteBuffer.wrap(minmax).order(ByteOrder.BIG_ENDIAN)
        for (l in 0 until 32) {
            mm.putInt(l * 8, 0)
            mm.putInt(l * 8 + 4, if (l == 8) 255 else 0)
        }
        val huff = "HUFF".toByteArray(Charsets.US_ASCII) +
            u32(4 + 256 * 4 + 32 * 8) + u32(24) + u32(24 + 256 * 4) +
            ByteArray(8) + dict1 + minmax

        val entries = ByteArrayOutputStream()
        val offsets = ByteBuffer.allocate(256 * 2).order(ByteOrder.BIG_ENDIAN)
        for (i in 0 until 256) {
            offsets.putShort(i * 2, (512 + entries.size()).toShort())
            val payload = phrases[i]
            val flag = if (i == 254) 0x8000 else 0
            entries.write((flag or payload.size) shr 8)
            entries.write((flag or payload.size) and 0xFF)
            entries.write(payload)
        }
        val payload = offsets.array() + entries.toByteArray()
        val cdic = "CDIC".toByteArray(Charsets.US_ASCII) + u32(16) + u32(256) + u32(8) + payload

        val png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
        )

        val mobiHeaderLen = 232
        val exthStart = 16 + mobiHeaderLen
        val titleBytes = title.toByteArray(Charsets.UTF_8)
        val authorBytes = author.toByteArray(Charsets.UTF_8)
        val record0 = ByteArray(exthStart + 256)
        val buf = ByteBuffer.wrap(record0).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(0, 17480.toShort())
        buf.putShort(2, 0)
        buf.putInt(4, stream.size)
        buf.putShort(8, textRecords.size.toShort())
        buf.putShort(10, 4096)
        buf.putShort(12, 0)
        buf.putInt(16, 0x4D4F4249)
        buf.putInt(20, mobiHeaderLen)
        buf.putInt(24, 2)
        buf.putInt(28, 65001)
        buf.putInt(32, 1)
        buf.putInt(36, 6)
        val resourceStart = 1 + textRecords.size
        buf.putInt(84, exthStart + 128)
        buf.putInt(88, titleBytes.size)
        buf.putInt(108, resourceStart)
        buf.putInt(112, resourceStart)
        buf.putInt(116, 2)
        buf.putInt(128, 0x40)
        buf.putInt(240, 0)
        buf.putInt(244, -1)
        buf.putInt(248, -1)
        buf.putInt(252, -1)
        titleBytes.copyInto(record0, exthStart + 128)

        val exthLen = 12 + 8 + authorBytes.size + 8 + titleBytes.size + 8 + 4
        "EXTH".toByteArray(Charsets.US_ASCII).copyInto(record0, exthStart)
        buf.putInt(exthStart + 4, exthLen)
        buf.putInt(exthStart + 8, 3)
        var at = exthStart + 12
        buf.putInt(at, 100)
        buf.putInt(at + 4, authorBytes.size + 8)
        authorBytes.copyInto(record0, at + 8)
        at += 8 + authorBytes.size
        buf.putInt(at, 503)
        buf.putInt(at + 4, titleBytes.size + 8)
        titleBytes.copyInto(record0, at + 8)
        at += 8 + titleBytes.size
        buf.putInt(at, 201)
        buf.putInt(at + 4, 12)
        buf.putInt(at + 8, 2)

        val records = mutableListOf(record0)
        records += textRecords
        records += huff
        records += cdic
        records += png

        val headerLen = 78 + records.size * 8
        val header = ByteArray(headerLen)
        val hbuf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        "w25huff".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        "BOOK".toByteArray(Charsets.US_ASCII).copyInto(header, 60)
        "MOBI".toByteArray(Charsets.US_ASCII).copyInto(header, 64)
        hbuf.putShort(76, records.size.toShort())
        var offset = headerLen
        records.forEachIndexed { i, record ->
            hbuf.putInt(78 + i * 8, offset)
            offset += record.size
        }

        val file = File(tempFolder.newFolder("mobihuff_${System.nanoTime()}"), "huff.mobi")
        file.writeBytes(header + records.reduce { acc, bytes -> acc + bytes })
        return file
    }

    private fun u32(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array()

    private fun textFile(name: String, content: String): File {
        val file = File(tempFolder.newFolder("txt_${System.nanoTime()}"), name)
        file.writeText(content)
        return file
    }

    private fun sampleMobi(encryptionType: Int, compression: Int = 1): File {
        val title = "W25 样例书"
        val author = "样例作者"
        val titleBytes = title.toByteArray(Charsets.UTF_8)
        val first = if (compression == 1) {
            "<html><body><h1>第一章 风起</h1><p>第一章正文：风从山谷吹来。</p>" +
                "<img recindex=\"1\"></body></html>"
        } else {
            "<html><body><h1>Chapter One</h1><p>First chapter body text.</p>" +
                "<img recindex=\"1\"></body></html>"
        }
        val second = if (compression == 1) {
            "<html><body><h1>第二章 雨落</h1><p>第二章正文：雨落在瓦上。</p></body></html>"
        } else {
            "<html><body><h1>Chapter Two</h1><p>Second chapter body text.</p></body></html>"
        }
        val firstBytes = first.toByteArray(Charsets.UTF_8)
        val secondBytes = second.toByteArray(Charsets.UTF_8)

        val mobiHeaderLen = 232
        val exthStart = 16 + mobiHeaderLen
        val record0 = ByteArray(exthStart + 160)
        val buf = ByteBuffer.wrap(record0).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(0, compression.toShort())
        buf.putShort(2, 0)
        buf.putShort(8, 2)
        buf.putShort(10, 4096)
        buf.putShort(12, encryptionType.toShort())
        buf.putInt(16, 0x4D4F4249)
        buf.putInt(20, mobiHeaderLen)
        buf.putInt(24, 2)
        buf.putInt(28, 65001)
        buf.putInt(32, 1)
        buf.putInt(36, 6)
        buf.putInt(88, titleBytes.size)
        buf.putInt(108, 3)
        buf.putInt(128, 0x40)
        buf.putInt(240, 0)
        buf.putInt(244, -1)
        buf.putInt(248, -1)
        buf.putInt(252, -1)
        val titleOffset = exthStart + 64
        titleBytes.copyInto(record0, titleOffset)
        buf.putInt(84, titleOffset)

        val authorBytes = author.toByteArray(Charsets.UTF_8)
        val exthLen = 12 + 8 + authorBytes.size + 8 + 4 + 8 + 4
        "EXTH".toByteArray(Charsets.US_ASCII).copyInto(record0, exthStart)
        buf.putInt(exthStart + 4, exthLen)
        buf.putInt(exthStart + 8, 3)
        var cursor = exthStart + 12
        buf.putInt(cursor, 100)
        buf.putInt(cursor + 4, authorBytes.size + 8)
        authorBytes.copyInto(record0, cursor + 8)
        cursor += 8 + authorBytes.size
        buf.putInt(cursor, 201)
        buf.putInt(cursor + 4, 12)
        buf.putInt(cursor + 8, 0)
        cursor += 12
        buf.putInt(cursor, 202)
        buf.putInt(cursor + 4, 12)
        buf.putInt(cursor + 8, 0)

        val png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
        )

        val records = listOf(record0, firstBytes, secondBytes, png)
        val headerLen = 78 + records.size * 8
        val header = ByteArray(headerLen)
        val hbuf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        "w25sample".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        "BOOK".toByteArray(Charsets.US_ASCII).copyInto(header, 60)
        "MOBI".toByteArray(Charsets.US_ASCII).copyInto(header, 64)
        hbuf.putShort(76, records.size.toShort())
        var offset = headerLen
        records.forEachIndexed { index, record ->
            hbuf.putInt(78 + index * 8, offset)
            offset += record.size
        }

        val out = header + records.reduce { acc, bytes -> acc + bytes }
        val file = File(tempFolder.newFolder("mobi_${System.nanoTime()}"), "sample.mobi")
        file.writeBytes(out)
        return file
    }
}
