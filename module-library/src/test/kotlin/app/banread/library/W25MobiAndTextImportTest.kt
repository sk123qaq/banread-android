package app.banread.library

import androidx.test.core.app.ApplicationProvider
import app.banread.library.LibraryVaultFactory
import app.banread.library.internal.DetectedFormat
import app.banread.library.internal.LibraryDatabase
import app.banread.library.internal.LocalBookInspector
import app.banread.library.internal.MarkdownBlockKind
import app.banread.library.internal.MobiBookParser
import app.banread.library.internal.TextBookParser
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.BcBookManifest
import app.banread.model.BookSourceHash
import app.banread.model.ChapterContentHash
import app.banread.model.ChapterOrdinal
import app.banread.model.ChapterRole
import app.banread.model.LibraryVault
import app.banread.model.LogicalChapterEntry
import app.banread.model.ReadProfileId
import app.banread.model.WorkId
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W25MobiAndTextImportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val closeables = mutableListOf<Closeable>()

    private val context: android.content.Context
        get() = ApplicationProvider.getApplicationContext()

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
    fun `palmdoc compressed mobi parses sections images and cover`() {
        val html = buildString {
            append("<html><body><h1>第一章 风起</h1><p>第一章正文：风从山谷吹来，带着凉意。</p>")
            append("<img recindex=\"2\">")
            append("<h1>第二章 雨落</h1><p>第二章正文：雨落在瓦上，声音很密。</p></body></html>")
        }
        val file = buildMobi(MobiSpec(html = html, compression = 1, inlineImage = true, cover = true))

        val parsed = MobiBookParser.parse(file)

        assertEquals("MOBI", parsed.formatName)
        assertEquals("W25 样例书", parsed.title)
        assertEquals("样例作者", parsed.author)
        assertTrue("chapters=${parsed.chapters.map { it.title }}", parsed.chapters.size >= 2)
        assertTrue(parsed.chapters[0].blocks.any { it.cleanText.contains("第一章正文") })
        assertTrue(parsed.chapters[0].blocks.any { it.kind == MarkdownBlockKind.IMAGE })
        assertTrue(parsed.chapters[1].blocks.any { it.cleanText.contains("第二章正文") })
        assertTrue(parsed.images.containsKey("images/mobi_1.png"))
        assertNotNull(parsed.cover)
        assertEquals("png", parsed.cover?.formatExt)
    }

    @Test
    fun `palmdoc lz77 with back references and trailing bytes decodes ascii text`() {
        val body = buildString {
            append("<html><body><h1>First chapter</h1>")
            repeat(8) { append("<p>First chapter body text repeated for back references.</p>") }
            append("<h1>Second chapter</h1>")
            repeat(8) { append("<p>Second chapter body text repeated for back references.</p>") }
            append("</body></html>")
        }
        val file = buildMobi(MobiSpec(html = body, compression = 2, trailingBytes = true))

        val parsed = MobiBookParser.parse(file)

        assertTrue(parsed.chapters.size >= 2)
        assertTrue(parsed.chapters[0].blocks.any { it.cleanText.contains("First chapter body") })
        assertTrue(parsed.chapters[1].blocks.any { it.cleanText.contains("Second chapter body") })
    }

    @Test
    fun `huffcdic mobi with recursive phrase matches foliate bundle decoding`() {
        val html = buildString {
            append("<html><body><h1>第一章 起笔</h1>")
            repeat(4) { append("<p>第一章正文：HuffCDIC 解码与章节切分协同工作。</p>") }
            append("<h1>第二章 承转</h1>")
            repeat(4) { append("<p>第二章正文：词典递归展开后仍然是完整段落。</p>") }
            append("</body></html>")
        }
        val file = buildMobi(
            MobiSpec(html = html, compression = HUFFCDIC, cover = true, trailingBytes = true),
        )

        val foliateText = runFoliateBundle(file)
        assertEquals(html, foliateText)

        val parsed = MobiBookParser.parse(file)
        assertEquals("MOBI", parsed.formatName)
        assertEquals("W25 样例书", parsed.title)
        assertEquals("样例作者", parsed.author)
        assertTrue(parsed.chapters.size >= 2)
        assertEquals("第一章 起笔", parsed.chapters.first().title)
        assertTrue(parsed.chapters.first().blocks.size > 1)
        assertTrue(parsed.chapters.first().blocks.any { it.cleanText.contains("HuffCDIC 解码") })
        assertNotNull(parsed.cover)
        assertEquals("png", parsed.cover?.formatExt)
        assertEquals(1, parsed.cover?.width)
    }

    @Test
    fun `palmdoc mobi with trailing flags matches foliate bundle decoding`() {
        val html = "<html><body><h1>Chapter One</h1><p>Trailing flags body text.</p></body></html>"
        val file = buildMobi(MobiSpec(html = html, compression = 2, trailingBytes = true))

        assertEquals(html, runFoliateBundle(file))
        val parsed = MobiBookParser.parse(file)
        assertEquals(1, parsed.chapters.size)
        assertTrue(parsed.chapters.first().blocks.any { it.cleanText.contains("Trailing flags body") })
    }

    @Test
    fun `drm encrypted mobi is rejected with unsupported drm`() {
        val file = buildMobi(MobiSpec(html = "<html><body><p>x</p></body></html>", encryptionType = 1))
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
        val opaque = textFile("C1A2B3", "第一章 起\n正文。\n第二章 落\n正文。\n")
        assertEquals(
            DetectedFormat.TXT,
            LocalBookInspector.sniffFormat(
                opaque,
                displayName = null,
                sourceUri = "content://com.android.providers.downloads.documents/document/msf%3A1000000042",
            ),
        )
    }

    @Test
    fun `utf16 little endian txt with bom is decoded and not rejected as binary`() {
        val file = File(tempFolder.newFolder("utf16_${System.nanoTime()}"), "u16.txt")
        val body = "第一章 春\n\n　　花开满城。\n\n第二章 夏\n\n　　蝉声不断。\n"
        file.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + body.toByteArray(Charsets.UTF_16LE))

        val decoded = TextBookParser.decodeTextBookBytes(file.readBytes())

        assertTrue(decoded.startsWith("第一章 春"))
        assertTrue(decoded.contains("蝉声不断"))
    }

    @Test
    fun `markdown with book h1 and h2 chapters skips fenced code headings`() {
        val markdown = """
            # 山海笔记
            开篇一句。

            ## 第一章 山
            山在雾里。

            ```
            ## 这不是标题
            ```

            ## 第二章 海
            海面很平。
        """.trimIndent()
        val file = textFile("h2.md", markdown)

        val parsed = LocalBookInspector.inspectAndParseTextOrMarkdown(file, DetectedFormat.MD, "h2.md")

        assertEquals("山海笔记", parsed.title)
        assertEquals(2, parsed.chapters.size)
        assertEquals(listOf("第一章 山", "第二章 海"), parsed.chapters.map { it.title })
        assertTrue(parsed.chapters.none { it.title.contains("这不是标题") })
    }

    @After
    fun closeVaults() {
        closeables.forEach { runCatching { it.close() } }
        closeables.clear()
    }

    private fun palmdocEncode(text: String): ByteArray {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        val lastSeen = HashMap<Int, Int>()
        var index = 0
        while (index < bytes.size) {
            val current = bytes[index].toInt() and 0xFF
            var matchLength = 0
            var matchDistance = 0
            if (index + 2 < bytes.size) {
                val key = (bytes[index].toInt() and 0xFF shl 16) or
                    (bytes[index + 1].toInt() and 0xFF shl 8) or
                    (bytes[index + 2].toInt() and 0xFF)
                val previous = lastSeen[key]
                if (previous != null && index - previous in 1..2047) {
                    var length = 3
                    while (length < 10 && index + length < bytes.size &&
                        bytes[previous + length] == bytes[index + length]
                    ) {
                        length++
                    }
                    matchLength = length
                    matchDistance = index - previous
                }
                lastSeen[key] = index
            }
            if (matchLength >= 3) {
                val pair = (matchDistance shl 3) or (matchLength - 3)
                out.write(0x80 or (pair shr 8))
                out.write(pair and 0xFF)
                index += matchLength
                continue
            }
            if (current == 0x20 && index + 1 < bytes.size && (bytes[index + 1].toInt() and 0xFF) in 0x40..0x7F) {
                out.write(0xC0 or (bytes[index + 1].toInt() and 0xFF))
                index += 2
                continue
            }
            if (current in 0x09..0x7F) {
                out.write(current)
            } else {
                out.write(0x01)
                out.write(current)
            }
            index++
        }
        return out.toByteArray()
    }


    @Test
    fun `duplicate txt import reports alreadyExisted and keeps one shelf row`() = runTest {
        val vault = createVault()
        val body = "书名：重复之书\n作者：重复作者\n\n第一章 起\n正文一。\n\n第二章 落\n正文二。\n"
        val file = textFile("dup.txt", body)

        val first = vault.importLocalBook(file.absolutePath, "dup.txt").getOrThrow()
        val second = vault.importLocalBook(file.absolutePath, "dup.txt").getOrThrow()

        assertFalse(first.alreadyExisted)
        assertTrue(second.alreadyExisted)
        assertEquals(first.workId, second.workId)
        assertEquals(1, vault.listWorks().size)
    }

    @Test
    fun `update work metadata persists edits and clears the cover`() = runTest {
        val vault = createVault()
        val html = "<html><body><h1>第一章 起</h1><p>正文一。</p><h1>第二章 落</h1><p>正文二。</p></body></html>"
        val mobi = buildMobi(MobiSpec(html = html, cover = true))
        val imported = vault.importLocalBook(mobi.absolutePath).getOrThrow()
        assertNotNull(imported.coverRel)

        val updated = vault.updateWorkMetadata(
            workId = imported.workId,
            title = "新书名",
            author = "新作者",
            clothColor = "#2F6A52",
        ).getOrThrow()
        assertEquals("新书名", updated.title)
        assertEquals("新作者", updated.author)
        assertEquals("#2F6A52", updated.clothColor)

        val cleared = vault.updateWorkMetadata(
            workId = imported.workId,
            title = "新书名",
            author = "新作者",
            clearCover = true,
        ).getOrThrow()
        assertNull(cleared.coverRel)
        assertNull(vault.resolveCoverFile(imported.workId))

        val failure = vault.updateWorkMetadata(imported.workId, "   ", "作者").exceptionOrNull()
        assertTrue("expected failure, got $failure", failure is AppFailureException)
    }

    @Test
    fun `huffcdic slow path over 8 bits matches foliate bundle decoding`() {
        val html = buildString {
            append("<html><body><h1>第一章 慢路径</h1>")
            repeat(3) { append("<p>HuffCDIC 慢路径测试：包含 9-bit 码字 Z 与 W 的混合编码。</p>") }
            append("<h1>第二章 终章</h1>")
            append("<p>Z 和 W 在多码长下均应与 foliate-bundle 一致。</p>")
            append("</body></html>")
        }
        val file = buildMobi(
            MobiSpec(html = html, compression = HUFFCDIC, trailingBytes = true, slowPathHuff = true),
        )

        val foliateText = runFoliateBundle(file)
        assertEquals(html, foliateText)

        val parsed = MobiBookParser.parse(file)
        assertEquals(2, parsed.chapters.size)
        assertTrue(parsed.chapters[0].blocks.any { it.cleanText.contains("9-bit 码字 Z 与 W") })
        assertTrue(parsed.chapters[1].blocks.any { it.cleanText.contains("Z 和 W") })
    }

    @Test
    fun `kf8 azw3 and combo mobi with multi level ncx and kindle embed match foliate bundle`() = runTest {
        val sec1 = "<html><head><title>Sec1</title></head><body><h1>第一章 KF8 启程</h1><p>KF8 正文第一段。</p><img src=\"kindle:embed:0002\" alt=\"插图\"/></body></html>"
        val sec2 = "<html><head><title>Sec2</title></head><body><p>第二章没有 h1，标题必须来自 NCX headingLevel=1。</p></body></html>"
        val kf8File = buildKf8(sec1 = sec1, sec2 = sec2, comboMobi6 = false)

        val foliateKf8 = runFoliateBundleKf8(kf8File)
        assertEquals(listOf(sec1, sec2), foliateKf8.sections)
        assertEquals(listOf("第一卷"), foliateKf8.topTocLabels)
        assertEquals(listOf("第一章 KF8 启程", "第二章 归港"), foliateKf8.childTocLabels)

        val parsedKf8 = MobiBookParser.parse(kf8File)
        assertEquals("AZW3", parsedKf8.formatName)
        assertEquals(2, parsedKf8.chapters.size)
        assertEquals("第一章 KF8 启程", parsedKf8.chapters[0].title)
        assertEquals("第二章 归港", parsedKf8.chapters[1].title)
        assertTrue(parsedKf8.chapters[0].blocks.any { it.cleanText.contains("KF8 正文第一段") })
        assertTrue(parsedKf8.chapters[1].blocks.any { it.cleanText.contains("标题必须来自 NCX headingLevel=1") })
        assertTrue(parsedKf8.chapters[0].blocks.any { it.kind == MarkdownBlockKind.IMAGE && it.imageRel == "images/mobi_1.png" })
        assertTrue(parsedKf8.images.containsKey("images/mobi_1.png"))
        assertNotNull(parsedKf8.cover)

        val comboFile = buildKf8(sec1 = sec1, sec2 = sec2, comboMobi6 = true)
        val foliateCombo = runFoliateBundleKf8(comboFile)
        assertEquals(listOf(sec1, sec2), foliateCombo.sections)

        val vault = createVault()
        val imported = vault.importLocalBook(comboFile.absolutePath, "combo.azw3").getOrThrow()
        assertEquals("W25 KF8 样书", imported.title)
        val outline = vault.getWorkOutline(imported.workId)!!
        assertEquals(2, outline.bodyChapters.size)
        assertEquals("第二章 归港", outline.bodyChapters[1].title)
        val ch1Html = File(tempFolder.root.walkTopDown().first { it.name == "ch_01.xhtml" }.absolutePath).readText()
        assertTrue(ch1Html.contains("src=\"images/mobi_1.png\""))
        assertTrue(
            tempFolder.root.walkTopDown().any {
                it.invariantSeparatorsPath.endsWith("OEBPS/images/mobi_1.png")
            },
        )
    }

    @Test
    fun `mobi html entities, loose ampersands, quoted url with equals, self closing attrs and tables preserve full chapter`() {
        val html = """
            <html><body>
            <h1>第一章 特殊实体</h1>
            <p>比较符 a &lt; b &amp; c &gt; d，法文 &eacute; 与孤立 & 符号。</p>
            <p><a href="https://a.example/path?k=1&amp;b=2" class=link>链接</a></p>
            <img recindex=1 width=100/>
            <br clear=all/>
            <table><tbody><tr><td>表格单元格一</td><td>表格单元格二</td></tr></tbody></table>
            <p>结尾段落完整保留。</p>
            </body></html>
        """.trimIndent()
        val file = buildMobi(MobiSpec(html = html, inlineImage = true))

        val parsed = MobiBookParser.parse(file)
        assertEquals(1, parsed.chapters.size)
        val texts = parsed.chapters[0].blocks.joinToString("\n") { it.cleanText }
        assertTrue(texts, texts.contains("a < b & c > d"))
        assertTrue(texts, texts.contains("&eacute;"))
        assertTrue(texts, texts.contains("孤立 & 符号"))
        assertTrue(texts, texts.contains("表格单元格一"))
        assertTrue(texts, texts.contains("结尾段落完整保留"))
        assertTrue(parsed.chapters[0].blocks.any { it.kind == MarkdownBlockKind.IMAGE && it.imageRel == "images/mobi_0.png" })
    }

    @Test
    fun `mobi6 filepos utf8 byte offsets and guide toc with filepos before type map chapters accurately`() {
        val sec0 = "<html><body><h1>目录</h1><p><a filepos=\"FILEPOS_CH1\">第一章 汉字字节</a></p><p><a filepos=\"FILEPOS_CH2\">第二章 尾声</a></p><reference filepos=\"0\" type=\"toc\" title=\"目录\"/></body></html>"
        val ch1 = "<mbp:pagebreak/><p>这里先写几句中文前缀再出现锚点。</p><p>第一章正文锚点在此。</p>"
        val ch2 = "<mbp:pagebreak/><p>第二章正文也必须准确切分。</p>"
        val preBytes = sec0.toByteArray(Charsets.UTF_8)
        val ch1Offset = preBytes.size
        val ch1Bytes = ch1.toByteArray(Charsets.UTF_8)
        val ch2Offset = ch1Offset + ch1Bytes.size
        val resolvedSec0 = sec0
            .replace("FILEPOS_CH1", ch1Offset.toString().padStart(11, '0'))
            .replace("FILEPOS_CH2", ch2Offset.toString().padStart(11, '0'))
        // Keep sec0 byte length identical by padding with spaces inside digits if needed
        assertEquals(preBytes.size, resolvedSec0.toByteArray(Charsets.UTF_8).size)
        val fullHtml = resolvedSec0 + ch1 + ch2
        val file = buildMobi(MobiSpec(html = fullHtml))

        val parsed = MobiBookParser.parse(file)
        assertEquals(3, parsed.chapters.size)
        assertEquals("第一章 汉字字节", parsed.chapters[1].title)
        assertEquals("第二章 尾声", parsed.chapters[2].title)
        val ch1Ids = parsed.chapters[1].blockIdToHtmlIds.values.flatten()
        assertTrue("expected filepos$ch1Offset in $ch1Ids", "filepos$ch1Offset" in ch1Ids)
    }

    @Test
    fun `sniff format covers utf16be bom, long utf8 chinese opaque saf, and book bin with md uri`() {
        val dir = tempFolder.newFolder("sniff_${System.nanoTime()}")
        val utf16Be = File(dir, "u16be.txt")
        val body = "第一章 秋\n\n秋风起。\n"
        utf16Be.writeBytes(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + body.toByteArray(Charsets.UTF_16BE))
        assertEquals(DetectedFormat.TXT, LocalBookInspector.sniffFormat(utf16Be))
        assertTrue(TextBookParser.decodeTextBookBytes(utf16Be.readBytes()).contains("秋风起"))

        val utf16Le = File(dir, "u16le.txt")
        utf16Le.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + body.toByteArray(Charsets.UTF_16LE))
        assertEquals(DetectedFormat.TXT, LocalBookInspector.sniffFormat(utf16Le))

        // Build >1 KiB UTF-8 Chinese file whose 1024-byte boundary splits a 3-byte Chinese character
        val longChinese = "甲".repeat(341) + "乙".repeat(50) // 341 * 3 = 1023 bytes, byte 1024 splits '乙'
        val opaqueLong = File(dir, "opaque_1024")
        opaqueLong.writeBytes(longChinese.toByteArray(Charsets.UTF_8))
        assertEquals(
            DetectedFormat.TXT,
            LocalBookInspector.sniffFormat(
                opaqueLong,
                displayName = null,
                sourceUri = "content://com.android.providers.downloads.documents/document/msf%3A999",
            ),
        )

        val tempBin = File(dir, "book.bin")
        tempBin.writeText("# 标题\n正文。\n")
        assertEquals(
            DetectedFormat.MD,
            LocalBookInspector.sniffFormat(
                tempBin,
                displayName = null,
                sourceUri = "file:///sdcard/Download/notes.md",
            ),
        )
        assertEquals("notes", LocalBookInspector.cleanImportedBookTitle("file:///sdcard/Download/notes.md", "fallback"))
        assertEquals("fallback", LocalBookInspector.cleanImportedBookTitle("content://com.android.providers.downloads.documents/document/msf%3A123", "fallback"))
    }

    @Test
    fun `update work metadata sets custom cover, rejects over 10mib, keeps file uri, and fails cleanly when deleted`() = runTest {
        val vault = createVault()
        val txt = textFile("novel.txt", "第一章 起\n正文一。\n\n第二章 落\n正文二。\n")
        val imported = vault.importLocalBook(txt.toURI().toString()).getOrThrow()
        assertEquals("novel", imported.title)

        val coverFile = File(tempFolder.newFolder("cov_${System.nanoTime()}"), "custom.png")
        coverFile.writeBytes(PNG_ONE_PIXEL)
        val updated = vault.updateWorkMetadata(
            workId = imported.workId,
            title = "自定义书名",
            author = "自定义作者",
            coverSourceUri = coverFile.toURI().toString(),
        ).getOrThrow()
        assertNotNull(updated.coverRel)
        assertTrue(coverFile.exists())

        val tooBig = File(tempFolder.newFolder("big_${System.nanoTime()}"), "huge.png")
        tooBig.writeBytes(ByteArray(10 * 1024 * 1024 + 64))
        val bigErr = vault.updateWorkMetadata(
            workId = imported.workId,
            title = "自定义书名",
            author = "自定义作者",
            coverSourceUri = tooBig.toURI().toString(),
        ).exceptionOrNull()
        assertTrue("expected 10 MiB error, got $bigErr", bigErr is AppFailureException)
        assertTrue(bigErr!!.message!!.contains("10 MiB"))

        vault.deleteWork(imported.workId).getOrThrow()
        val afterDelete = vault.updateWorkMetadata(
            workId = imported.workId,
            title = "幽灵书",
            author = "幽灵",
            coverSourceUri = coverFile.toURI().toString(),
        )
        assertTrue(afterDelete.isFailure)
        val worksRoot = tempFolder.root.walkTopDown().firstOrNull { it.name == "works" }
        val orphanFiles = worksRoot?.walkTopDown()?.filter { it.isFile }?.toList().orEmpty()
        assertTrue("unexpected orphan files: $orphanFiles", orphanFiles.isEmpty())
    }

    @Test
    fun `failed txt md and mobi imports roll back with no leftover files`() = runTest {
        val vaultRoot = tempFolder.newFolder("rollback_${System.nanoTime()}")
        val vault = LibraryVaultFactory.createForTest(
            context = ApplicationProvider.getApplicationContext(),
            filesRoot = vaultRoot,
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = true,
        )
        closeables += vault as Closeable

        val blankTxt = File(tempFolder.newFolder("badtxt_${System.nanoTime()}"), "bad.txt").apply {
            writeText("   \n\t  ", Charsets.UTF_8)
        }
        val blankMd = File(tempFolder.newFolder("badmd_${System.nanoTime()}"), "bad.md").apply {
            writeText("  \n  ", Charsets.UTF_8)
        }
        val badMobi = buildMobi(MobiSpec(html = "<html><body><p>x</p></body></html>", encryptionType = 2))

        assertTrue(vault.importLocalBook(blankTxt.absolutePath, "bad.txt").isFailure)
        assertTrue(vault.importLocalBook(blankMd.absolutePath, "bad.md").isFailure)
        assertTrue(vault.importLocalBook(badMobi.absolutePath, "bad.mobi").isFailure)

        assertTrue(vault.listWorks().isEmpty())
        val leftover = listOf("books", "compiled", "works").flatMap { sub ->
            File(vaultRoot, sub).walkTopDown().filter { it.isFile }.toList()
        }
        assertTrue("expected zero leftover files, got $leftover", leftover.isEmpty())
    }

    @Test
    fun `epub recompile and duplicate bcbook ingest preserve user metadata and custom cover`() = runTest {
        val vault = createVault(allowInMemory = false)
        val epub = buildMinimalEpub(title = "原始EPUB", author = "原作者")
        val importedEpub = vault.importLocalBook(epub.absolutePath, "orig.epub").getOrThrow()
        val customCover = File(tempFolder.newFolder("c1_${System.nanoTime()}"), "c1.png").apply {
            writeBytes(PNG_ONE_PIXEL)
        }
        vault.updateWorkMetadata(
            workId = importedEpub.workId,
            title = "用户EPUB书名",
            author = "用户EPUB作者",
            clothColor = "#123456",
            coverSourceUri = customCover.toURI().toString(),
        ).getOrThrow()

        val db = LibraryDatabase.build(context, allowInMemory = false)
        db.openHelper.writableDatabase.execSQL(
            "UPDATE works SET parserVersion = 4 WHERE workId = '${importedEpub.workId.raw}'",
        )
        db.close()

        val upgraded = vault.getWorkSummary(importedEpub.workId)!!
        val checkDb = LibraryDatabase.build(context, allowInMemory = false)
        val versionAfter = checkDb.openHelper.readableDatabase.query(
            "SELECT parserVersion FROM works WHERE workId = ?",
            arrayOf(importedEpub.workId.raw),
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else -1
        }
        checkDb.close()
        assertEquals(5, versionAfter)
        assertEquals("用户EPUB书名", upgraded.title)
        assertEquals("用户EPUB作者", upgraded.author)
        assertEquals("#123456", upgraded.clothColor)
        assertNotNull(upgraded.coverRel)

        val bcbook = buildMinimalBcBook(workId = "pack_keep_meta", title = "包原名", author = "包作者", clothColor = "#654321")
        val firstPack = vault.ingestStudyPack(bcbook.absolutePath).getOrThrow()
        vault.updateWorkMetadata(
            workId = firstPack.workId,
            title = "用户包书名",
            author = "用户包作者",
            clothColor = "#ABCDEF",
            coverSourceUri = customCover.toURI().toString(),
        ).getOrThrow()

        val secondPack = vault.ingestStudyPack(bcbook.absolutePath).getOrThrow()
        assertTrue(secondPack.alreadyExisted)
        assertEquals("用户包书名", secondPack.title)
        assertEquals("用户包作者", secondPack.author)
        assertEquals("#ABCDEF", secondPack.clothColor)
        assertNotNull(secondPack.coverRel)
    }

    @Test
    fun `single short markdown chapter stays BODY not FRONT_BACK`() {
        val md = textFile("short.md", "# 前言笔记\n\n只有这一章短内容。")
        val parsed = LocalBookInspector.inspectAndParseTextOrMarkdown(md, DetectedFormat.MD, "short.md")
        assertEquals(1, parsed.chapters.size)
        assertEquals(ChapterRole.BODY, parsed.chapters[0].role)
    }

    @Test
    fun `mobi parser version upgrade keeps user edited metadata`() = runTest {
        val vault = createVault(allowInMemory = false)
        val html = "<html><body><h1>第一章 起</h1><p>正文一。</p><h1>第二章 落</h1><p>正文二。</p></body></html>"
        val mobi = buildMobi(MobiSpec(html = html, cover = true))
        val imported = vault.importLocalBook(mobi.absolutePath).getOrThrow()
        vault.updateWorkMetadata(imported.workId, "用户书名", "用户作者", clothColor = "#5B3D5C").getOrThrow()

        val database = LibraryDatabase.build(context, allowInMemory = false)
        database.openHelper.writableDatabase.execSQL(
            "UPDATE works SET parserVersion = 4 WHERE workId = '${imported.workId.raw}'",
        )
        database.close()

        val reimported = vault.importLocalBook(mobi.absolutePath).getOrThrow()

        assertTrue(reimported.alreadyExisted)
        assertEquals("用户书名", reimported.title)
        assertEquals("用户作者", reimported.author)
        assertEquals("#5B3D5C", reimported.clothColor)
        assertEquals(2, vault.getWorkOutline(imported.workId)!!.bodyChapters.size)
        assertNotNull(vault.getWorkSummary(imported.workId)!!.coverRel)
    }

    private fun createVault(allowInMemory: Boolean = true): LibraryVault {
        val vault = LibraryVaultFactory.createForTest(
            context = ApplicationProvider.getApplicationContext(),
            filesRoot = tempFolder.newFolder("vault_${System.nanoTime()}"),
            profileRegistry = ProfileRegistry.loadFromClasspath(),
            allowInMemory = allowInMemory,
        )
        closeables += vault as Closeable
        return vault
    }

    private data class MobiSpec(
        val html: String,
        val compression: Int = 1,
        val encryptionType: Int = 0,
        val cover: Boolean = false,
        val inlineImage: Boolean = false,
        val trailingBytes: Boolean = false,
        val slowPathHuff: Boolean = false,
    )

    private fun buildMobi(spec: MobiSpec): File {
        val title = "W25 样例书"
        val author = "样例作者"
        val titleBytes = title.toByteArray(Charsets.UTF_8)
        val authorBytes = author.toByteArray(Charsets.UTF_8)
        val htmlBytes = spec.html.toByteArray(Charsets.UTF_8)

        val phraseTable = HuffPhraseTable(spec.html, slowPath = spec.slowPathHuff)
        val stream = when (spec.compression) {
            1 -> htmlBytes
            2 -> palmdocEncode(spec.html)
            else -> phraseTable.encode(htmlBytes)
        }
        val textRecords = stream.toList().chunked(4000).map { it.toByteArray() }
        val resourceBase = 1 + textRecords.size

        val huffResources = if (spec.compression == HUFFCDIC) phraseTable.resources() else emptyList()
        val imageResources = buildList {
            if (spec.cover) add(PNG_ONE_PIXEL)
            if (spec.inlineImage) add(PNG_ONE_PIXEL)
        }

        val mobiHeaderLen = 232
        val exthStart = 16 + mobiHeaderLen
        val exthBytes = buildExth(titleBytes, authorBytes, if (spec.cover) 0 else null)
        val titleOffset = exthStart + exthBytes.size
        val record0 = ByteArray(titleOffset + titleBytes.size)
        val buf = ByteBuffer.wrap(record0).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(0, spec.compression.toShort())
        buf.putShort(2, 0)
        buf.putInt(4, htmlBytes.size)
        buf.putShort(8, textRecords.size.toShort())
        buf.putShort(10, 4096)
        buf.putShort(12, spec.encryptionType.toShort())
        buf.putInt(16, 0x4D4F4249)
        buf.putInt(20, mobiHeaderLen)
        buf.putInt(24, 2)
        buf.putInt(28, 65001)
        buf.putInt(32, 1)
        buf.putInt(36, 6)
        buf.putInt(84, titleOffset)
        buf.putInt(88, titleBytes.size)
        buf.putInt(108, resourceBase)
        val huffBase = resourceBase + imageResources.size
        buf.putInt(112, huffBase)
        buf.putInt(116, if (huffResources.isEmpty()) 0 else 2)
        buf.putInt(128, 0x40)
        buf.putInt(240, if (spec.trailingBytes) 2 else 0)
        buf.putInt(244, -1)
        buf.putInt(248, -1)
        buf.putInt(252, -1)
        exthBytes.copyInto(record0, exthStart)
        titleBytes.copyInto(record0, titleOffset)

        val records = mutableListOf(record0)
        textRecords.forEach { records += if (spec.trailingBytes) it + TRAILING_SUFFIX else it }
        records += imageResources
        records += huffResources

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

        val out = ByteArrayOutputStream()
        out.write(header)
        records.forEach { out.write(it) }
        val file = File(tempFolder.newFolder("mobi_${System.nanoTime()}"), "sample.mobi")
        file.writeBytes(out.toByteArray())
        return file
    }

    private fun buildExth(title: ByteArray, author: ByteArray, coverOffset: Int?): ByteArray {
        val entries = buildList {
            add(100 to author)
            add(503 to title)
            if (coverOffset != null) add(201 to u32(coverOffset))
        }
        val body = ByteArrayOutputStream()
        entries.forEach { (type, data) ->
            body.write(u32(type))
            body.write(u32(data.size + 8))
            body.write(data)
        }
        val payload = body.toByteArray()
        return "EXTH".toByteArray(Charsets.US_ASCII) +
            u32(12 + payload.size) +
            u32(entries.size) +
            payload
    }

    private class HuffPhraseTable(private val html: String, private val slowPath: Boolean = false) {
        private val characters = html.toSet().toList()
        private val indexByChar = characters.withIndex().associate { it.value to it.index }
        private val totalEntries = if (slowPath) 257 else 256
        private val phrases = MutableList(totalEntries) { ByteArray(0) }
        private val recursiveIndex = 254

        init {
            val maxFastChars = if (slowPath) 252 else recursiveIndex
            val fastChars = characters.filterNot { slowPath && (it == 'Z' || it == 'W') }
            require(fastChars.size < maxFastChars) { "sample uses too many distinct characters" }
            if (slowPath) {
                var idx = 0
                for (ch in characters) {
                    if (ch == 'Z' || ch == 'W') continue
                    phrases[idx++] = ch.toString().toByteArray(Charsets.UTF_8)
                }
                phrases[255] = "Z".toByteArray(Charsets.UTF_8)
                phrases[256] = "W".toByteArray(Charsets.UTF_8)
            } else {
                characters.forEachIndexed { index, char ->
                    phrases[index] = char.toString().toByteArray(Charsets.UTF_8)
                }
            }
            val bigram = fastChars.take(2).joinToString("")
            if (bigram.length == 2 && html.contains(bigram)) {
                phrases[recursiveIndex] = byteArrayOf(fastByte(bigram[0]), fastByte(bigram[1]))
            }
        }

        private fun fastIndex(char: Char): Int {
            if (!slowPath) return indexByChar.getValue(char)
            var idx = 0
            for (c in characters) {
                if (c == 'Z' || c == 'W') continue
                if (c == char) return idx
                idx++
            }
            error("Unexpected char $char")
        }

        private fun fastByte(char: Char): Byte = ((if (slowPath) 254 else 255) - fastIndex(char)).toByte()

        fun encode(bytes: ByteArray): ByteArray {
            val fastChars = characters.filterNot { slowPath && (it == 'Z' || it == 'W') }
            val bigram = fastChars.take(2).joinToString("")
            val text = String(bytes, Charsets.UTF_8)
            if (!slowPath) {
                val out = ByteArrayOutputStream()
                var cursor = 0
                while (cursor < text.length) {
                    if (bigram.length == 2 && text.startsWith(bigram, cursor)) {
                        out.write(255 - recursiveIndex)
                        cursor += 2
                    } else {
                        out.write(fastByte(text[cursor]).toInt() and 0xFF)
                        cursor++
                    }
                }
                return out.toByteArray()
            }
            val bits = mutableListOf<Int>()
            fun pushBits(value: Int, width: Int) {
                for (b in width - 1 downTo 0) {
                    bits += (value ushr b) and 1
                }
            }
            var cursor = 0
            while (cursor < text.length) {
                val ch = text[cursor]
                if (ch == 'Z') {
                    pushBits(0x1FF, 9)
                    cursor++
                } else if (ch == 'W') {
                    pushBits(0x1FE, 9)
                    cursor++
                } else if (bigram.length == 2 && text.startsWith(bigram, cursor)) {
                    pushBits(254 - recursiveIndex, 8)
                    cursor += 2
                } else {
                    pushBits(fastByte(ch).toInt() and 0xFF, 8)
                    cursor++
                }
            }
            while (bits.size % 8 != 0) bits += 0
            val out = ByteArray(bits.size / 8)
            for (i in out.indices) {
                var byteVal = 0
                for (b in 0 until 8) {
                    byteVal = (byteVal shl 1) or bits[i * 8 + b]
                }
                out[i] = byteVal.toByte()
            }
            return out
        }

        fun resources(): List<ByteArray> {
            val huff = ByteArrayOutputStream()
            huff.write("HUFF".toByteArray(Charsets.US_ASCII))
            huff.write(u32(16 + 256 * 4 + 32 * 8))
            huff.write(u32(16))
            huff.write(u32(16 + 256 * 4))
            val dict1 = ByteBuffer.allocate(256 * 4).order(ByteOrder.BIG_ENDIAN)
            if (slowPath) {
                for (i in 0 until 255) dict1.putInt(i * 4, (254 shl 8) or 8 or 0x80)
                dict1.putInt(255 * 4, 8) // term = 0x00, codeLen = 8 -> slow path
            } else {
                for (i in 0 until 256) dict1.putInt(i * 4, (255 shl 8) or 8 or 0x80)
            }
            huff.write(dict1.array())
            val minmax = ByteBuffer.allocate(32 * 8).order(ByteOrder.BIG_ENDIAN)
            for (level in 0 until 32) {
                if (slowPath) {
                    when (level) {
                        7 -> { // codeLength 8 -> force 0xFF (< 0x100) into codeLength 9
                            minmax.putInt(level * 8, 0x100)
                            minmax.putInt(level * 8 + 4, 254)
                        }
                        8 -> { // codeLength 9 -> 0x1FE -> 256, 0x1FF -> 255
                            minmax.putInt(level * 8, 0x1FE)
                            minmax.putInt(level * 8 + 4, 255 + 0x1FF)
                        }
                        else -> {
                            minmax.putInt(level * 8, 0x7FFFFFFF)
                            minmax.putInt(level * 8 + 4, 0)
                        }
                    }
                } else {
                    minmax.putInt(level * 8, 0)
                    minmax.putInt(level * 8 + 4, if (level == 7) 255 else 0)
                }
            }
            huff.write(minmax.array())

            val entries = ByteArrayOutputStream()
            val tableSize = if (slowPath) 512 else 256
            val codeLenBits = if (slowPath) 9 else 8
            val offsets = ByteBuffer.allocate(totalEntries * 2).order(ByteOrder.BIG_ENDIAN)
            for (i in 0 until totalEntries) {
                offsets.putShort(i * 2, (totalEntries * 2 + entries.size()).toShort())
                val payload = phrases[i]
                val flag = if (i == recursiveIndex) 0 else 0x8000
                val size = flag or payload.size
                entries.write((size shr 8) and 0xFF)
                entries.write(size and 0xFF)
                entries.write(payload)
            }
            val cdic = ByteArrayOutputStream()
            cdic.write("CDIC".toByteArray(Charsets.US_ASCII))
            cdic.write(u32(16))
            cdic.write(u32(totalEntries))
            cdic.write(u32(codeLenBits))
            cdic.write(offsets.array())
            cdic.write(entries.toByteArray())
            return listOf(huff.toByteArray(), cdic.toByteArray())
        }
    }

    private data class FoliateKf8Result(
        val sections: List<String>,
        val topTocLabels: List<String>,
        val childTocLabels: List<String>,
    )

    private fun buildKf8(sec1: String, sec2: String, comboMobi6: Boolean): File {
        val titleBytes = "W25 KF8 样书".toByteArray(Charsets.UTF_8)
        val authorBytes = "KF8 作者".toByteArray(Charsets.UTF_8)
        val skel1 = "<html><head><title>Sec1</title></head><body></body></html>".toByteArray(Charsets.UTF_8)
        val frag1 = sec1.removePrefix("<html><head><title>Sec1</title></head><body>").removeSuffix("</body></html>").toByteArray(Charsets.UTF_8)
        val skel1Insert = "<html><head><title>Sec1</title></head><body>".toByteArray(Charsets.UTF_8).size
        val skel2 = "<html><head><title>Sec2</title></head><body></body></html>".toByteArray(Charsets.UTF_8)
        val frag2 = sec2.removePrefix("<html><head><title>Sec2</title></head><body>").removeSuffix("</body></html>").toByteArray(Charsets.UTF_8)
        val skel2Insert = "<html><head><title>Sec2</title></head><body>".toByteArray(Charsets.UTF_8).size

        val stream = ByteArrayOutputStream()
        val skel1Offset = 0
        stream.write(skel1)
        val frag1OffsetInSkel = 0
        stream.write(frag1)
        val skel2Offset = stream.size()
        stream.write(skel2)
        val frag2OffsetInSkel = 0
        stream.write(frag2)
        val rawText = stream.toByteArray()
        val textRecords = rawText.toList().chunked(4000).map { it.toByteArray() }

        fun writeVarint(out: ByteArrayOutputStream, value: Int) {
            val parts = mutableListOf<Int>()
            var v = value
            do {
                parts += v and 0x7F
                v = v ushr 7
            } while (v > 0)
            for (i in parts.size - 1 downTo 0) {
                val b = parts[i] or if (i == 0) 0x80 else 0
                out.write(b)
            }
        }

        fun buildIndxPair(
            tagxControls: List<IntArray>,
            entriesData: List<Pair<String, ByteArray>>,
            cncxStrings: List<String> = emptyList(),
        ): List<ByteArray> {
            val headerLen = 192
            val tagxLen = 12 + tagxControls.size * 4
            val headerRec = ByteArray(headerLen + tagxLen + 4)
            val hbuf = ByteBuffer.wrap(headerRec).order(ByteOrder.BIG_ENDIAN)
            "INDX".toByteArray(Charsets.US_ASCII).copyInto(headerRec, 0)
            hbuf.putInt(4, headerLen)
            hbuf.putInt(20, headerLen + tagxLen)
            hbuf.putInt(24, 1) // numRecords
            hbuf.putInt(28, 65001)
            hbuf.putInt(36, entriesData.size)
            hbuf.putInt(52, if (cncxStrings.isEmpty()) 0 else 1)
            "TAGX".toByteArray(Charsets.US_ASCII).copyInto(headerRec, headerLen)
            hbuf.putInt(headerLen + 4, tagxLen)
            hbuf.putInt(headerLen + 8, 1) // numControlBytes = 1
            tagxControls.forEachIndexed { idx, ctrl ->
                val off = headerLen + 12 + idx * 4
                headerRec[off] = ctrl[0].toByte()
                headerRec[off + 1] = ctrl[1].toByte()
                headerRec[off + 2] = ctrl[2].toByte()
                headerRec[off + 3] = ctrl[3].toByte()
            }
            "IDXT".toByteArray(Charsets.US_ASCII).copyInto(headerRec, headerLen + tagxLen)

            val dataBody = ByteArrayOutputStream()
            val entryOffsets = mutableListOf<Int>()
            val dataHeaderLen = 192
            for ((name, payload) in entriesData) {
                entryOffsets += dataHeaderLen + dataBody.size()
                val nameBytes = name.toByteArray(Charsets.UTF_8)
                dataBody.write(nameBytes.size)
                dataBody.write(nameBytes)
                dataBody.write(payload)
            }
            val idxtStart = dataHeaderLen + dataBody.size()
            val idxt = ByteArrayOutputStream()
            idxt.write("IDXT".toByteArray(Charsets.US_ASCII))
            entryOffsets.forEach { off ->
                idxt.write((off ushr 8) and 0xFF)
                idxt.write(off and 0xFF)
            }
            val dataRec = ByteArray(idxtStart + idxt.size())
            val dbuf = ByteBuffer.wrap(dataRec).order(ByteOrder.BIG_ENDIAN)
            "INDX".toByteArray(Charsets.US_ASCII).copyInto(dataRec, 0)
            dbuf.putInt(4, dataHeaderLen)
            dbuf.putInt(20, idxtStart)
            dbuf.putInt(24, entriesData.size)
            dataBody.toByteArray().copyInto(dataRec, dataHeaderLen)
            idxt.toByteArray().copyInto(dataRec, idxtStart)

            val out = mutableListOf(headerRec, dataRec)
            if (cncxStrings.isNotEmpty()) {
                val cncxOut = ByteArrayOutputStream()
                for (str in cncxStrings) {
                    val sb = str.toByteArray(Charsets.UTF_8)
                    writeVarint(cncxOut, sb.size)
                    cncxOut.write(sb)
                }
                out += cncxOut.toByteArray()
            }
            return out
        }

        // SKEL table: tag 1 (numFrag), tag 6 (offset, len)
        val skelEntries = listOf(
            "SKEL0000000000" to ByteArrayOutputStream().apply {
                write(0x03) // ctrl: tag1=1, tag6=1
                writeVarint(this, 1)
                writeVarint(this, skel1Offset)
                writeVarint(this, skel1.size)
            }.toByteArray(),
            "SKEL0000000001" to ByteArrayOutputStream().apply {
                write(0x03)
                writeVarint(this, 1)
                writeVarint(this, skel2Offset)
                writeVarint(this, skel2.size)
            }.toByteArray(),
        )
        val skelRecords = buildIndxPair(
            tagxControls = listOf(
                intArrayOf(1, 1, 0x01, 0),
                intArrayOf(6, 2, 0x02, 0),
                intArrayOf(0, 0, 0x00, 1),
            ),
            entriesData = skelEntries,
        )

        // FRAG table: tag 2 (selector CNCX), tag 4 (index), tag 6 (offset, len)
        val fragEntries = listOf(
            (skel1Offset + skel1Insert).toString().padStart(10, '0') to ByteArrayOutputStream().apply {
                write(0x07)
                writeVarint(this, 0)
                writeVarint(this, 0)
                writeVarint(this, frag1OffsetInSkel)
                writeVarint(this, frag1.size)
            }.toByteArray(),
            (skel2Offset + skel2Insert).toString().padStart(10, '0') to ByteArrayOutputStream().apply {
                write(0x07)
                writeVarint(this, 0)
                writeVarint(this, 1)
                writeVarint(this, frag2OffsetInSkel)
                writeVarint(this, frag2.size)
            }.toByteArray(),
        )
        val fragRecords = buildIndxPair(
            tagxControls = listOf(
                intArrayOf(2, 1, 0x01, 0),
                intArrayOf(4, 1, 0x02, 0),
                intArrayOf(6, 2, 0x04, 0),
                intArrayOf(0, 0, 0x00, 1),
            ),
            entriesData = fragEntries,
            cncxStrings = listOf(""),
        )

        // CNCX strings: offset 0 = "第一卷", offset N = "第一章 KF8 启程", offset M = "第二章 归港"
        val cncxLabels = listOf("第一卷", "第一章 KF8 启程", "第二章 归港")
        val cncxOffsets = mutableListOf<Int>()
        run {
            val probe = ByteArrayOutputStream()
            for (lbl in cncxLabels) {
                cncxOffsets += probe.size()
                val sb = lbl.toByteArray(Charsets.UTF_8)
                writeVarint(probe, sb.size)
                probe.write(sb)
            }
        }
        // NCX table exercises ctrl==0 (tag21 on root), 0<ctrl<mask (tag21=0x20 on child), ctrl==mask multi-bit (tag21=0x60 byteLength on leaf)
        val ncxEntries = listOf(
            "000" to ByteArrayOutputStream().apply {
                // tag1=1(0x01), tag2=1(0x02), tag3=1(0x04), tag4=1(0x08), tag6=1(0x10), tag21=0(0x00), tag22=1(0x80)
                write(0x9F)
                writeVarint(this, 0) // offset
                writeVarint(this, 10) // size
                writeVarint(this, cncxOffsets[0]) // "第一卷"
                writeVarint(this, 0) // headingLevel 0
                writeVarint(this, 0) // fid 0
                writeVarint(this, 0) // frag off
                writeVarint(this, 1) // firstChild = 1
            }.toByteArray(),
            "001" to ByteArrayOutputStream().apply {
                // tag1,2,3,4,6 on + tag21 = 0x20 (0 < ctrl < 0x60 -> valueCount=1)
                write(0x3F)
                writeVarint(this, 0)
                writeVarint(this, 10)
                writeVarint(this, cncxOffsets[1]) // "第一章 KF8 启程"
                writeVarint(this, 1) // headingLevel 1
                writeVarint(this, 0) // fid 0
                writeVarint(this, 0) // frag off
                writeVarint(this, 0) // parent = 0
            }.toByteArray(),
            "002" to ByteArrayOutputStream().apply {
                val valBuf = ByteArrayOutputStream().apply { writeVarint(this, 0) }.toByteArray()
                write(0x7F) // 0x1F + 0x60 (tag21 ctrl==mask multi-bit, parent=0)
                writeVarint(this, valBuf.size)
                writeVarint(this, 10)
                writeVarint(this, 10)
                writeVarint(this, cncxOffsets[2]) // "第二章 归港"
                writeVarint(this, 1) // headingLevel 1: ensures non-zero heading levels are preserved
                writeVarint(this, 1) // fid 1
                writeVarint(this, 0) // frag off
                write(valBuf)
            }.toByteArray(),
        )
        val ncxRecords = buildIndxPair(
            tagxControls = listOf(
                intArrayOf(1, 1, 0x01, 0),
                intArrayOf(2, 1, 0x02, 0),
                intArrayOf(3, 1, 0x04, 0),
                intArrayOf(4, 1, 0x08, 0),
                intArrayOf(6, 2, 0x10, 0),
                intArrayOf(21, 1, 0x60, 0),
                intArrayOf(22, 1, 0x80, 0),
                intArrayOf(0, 0, 0x00, 1),
            ),
            entriesData = ncxEntries,
            cncxStrings = cncxLabels,
        )

        val fdstRec = ByteArray(20).apply {
            "FDST".toByteArray(Charsets.US_ASCII).copyInto(this, 0)
            val fb = ByteBuffer.wrap(this).order(ByteOrder.BIG_ENDIAN)
            fb.putInt(4, 12)
            fb.putInt(8, 1)
            fb.putInt(12, 0)
            fb.putInt(16, rawText.size)
        }

        val imageRecords = listOf(PNG_ONE_PIXEL, PNG_ONE_PIXEL) // 0=cover, 1=inline (kindle:embed:0002 -> 2-1=1)

        fun buildKf8HeaderRecord(
            textCount: Int,
            resourceBase: Int,
            fdstIdx: Int,
            indxIdx: Int,
            fragIdx: Int,
            skelIdx: Int,
        ): ByteArray {
            val mobiHeaderLen = 248
            val exthStart = 16 + mobiHeaderLen
            val exthBytes = buildExth(titleBytes, authorBytes, coverOffset = 0)
            val titleOffset = exthStart + exthBytes.size
            val r0 = ByteArray(titleOffset + titleBytes.size)
            val b = ByteBuffer.wrap(r0).order(ByteOrder.BIG_ENDIAN)
            b.putShort(0, 1)
            b.putInt(4, rawText.size)
            b.putShort(8, textCount.toShort())
            b.putShort(10, 4096)
            b.putShort(12, 0)
            b.putInt(16, 0x4D4F4249)
            b.putInt(20, mobiHeaderLen)
            b.putInt(24, 2)
            b.putInt(28, 65001)
            b.putInt(32, 1)
            b.putInt(36, 8)
            b.putInt(84, titleOffset)
            b.putInt(88, titleBytes.size)
            b.putInt(108, resourceBase)
            b.putInt(128, 0x40)
            b.putInt(192, fdstIdx)
            b.putInt(196, 1)
            b.putInt(240, 0)
            b.putInt(244, indxIdx)
            b.putInt(248, fragIdx)
            b.putInt(252, skelIdx)
            b.putInt(260, -1)
            exthBytes.copyInto(r0, exthStart)
            titleBytes.copyInto(r0, titleOffset)
            return r0
        }

        val records = mutableListOf<ByteArray>()
        if (!comboMobi6) {
            val resBase = 1 + textRecords.size
            val fdstIdx = resBase + imageRecords.size
            val skelIdx = fdstIdx + 1
            val fragIdx = skelIdx + skelRecords.size
            val indxIdx = fragIdx + fragRecords.size
            records += buildKf8HeaderRecord(textRecords.size, resBase, fdstIdx, indxIdx, fragIdx, skelIdx)
            records += textRecords
            records += imageRecords
            records += fdstRec
            records += skelRecords
            records += fragRecords
            records += ncxRecords
        } else {
            val mobi6Html = "<html><body><h1>MOBI6</h1><p>Fallback</p></body></html>".toByteArray(Charsets.UTF_8)
            val mobi6ResBase = 2
            val boundary = mobi6ResBase + imageRecords.size
            val mobiHeaderLen = 232
            val exthStart = 16 + mobiHeaderLen
            val exthBody = ByteArrayOutputStream().apply {
                listOf(100 to authorBytes, 503 to titleBytes, 121 to u32(boundary), 201 to u32(0)).forEach { (t, d) ->
                    write(u32(t))
                    write(u32(d.size + 8))
                    write(d)
                }
            }.toByteArray()
            val exthBytes = "EXTH".toByteArray(Charsets.US_ASCII) + u32(12 + exthBody.size) + u32(4) + exthBody
            val titleOffset = exthStart + exthBytes.size
            val r0 = ByteArray(titleOffset + titleBytes.size)
            val b = ByteBuffer.wrap(r0).order(ByteOrder.BIG_ENDIAN)
            b.putShort(0, 1)
            b.putInt(4, mobi6Html.size)
            b.putShort(8, 1)
            b.putShort(10, 4096)
            b.putInt(16, 0x4D4F4249)
            b.putInt(20, mobiHeaderLen)
            b.putInt(24, 2)
            b.putInt(28, 65001)
            b.putInt(36, 6)
            b.putInt(84, titleOffset)
            b.putInt(88, titleBytes.size)
            b.putInt(108, mobi6ResBase)
            b.putInt(128, 0x40)
            b.putInt(244, -1)
            exthBytes.copyInto(r0, exthStart)
            titleBytes.copyInto(r0, titleOffset)
            records += r0
            records += mobi6Html
            records += imageRecords

            val kf8TextRelStart = 1
            val fdstRel = kf8TextRelStart + textRecords.size
            val skelRel = fdstRel + 1
            val fragRel = skelRel + skelRecords.size
            val indxRel = fragRel + fragRecords.size
            records += buildKf8HeaderRecord(textRecords.size, 0, fdstRel, indxRel, fragRel, skelRel)
            records += textRecords
            records += fdstRec
            records += skelRecords
            records += fragRecords
            records += ncxRecords
        }

        val headerLen = 78 + records.size * 8
        val header = ByteArray(headerLen)
        val hbuf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        "w25kf8".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        "BOOK".toByteArray(Charsets.US_ASCII).copyInto(header, 60)
        "MOBI".toByteArray(Charsets.US_ASCII).copyInto(header, 64)
        hbuf.putShort(76, records.size.toShort())
        var offset = headerLen
        records.forEachIndexed { index, rec ->
            hbuf.putInt(78 + index * 8, offset)
            offset += rec.size
        }
        val out = ByteArrayOutputStream()
        out.write(header)
        records.forEach { out.write(it) }
        val file = File(tempFolder.newFolder("kf8_${System.nanoTime()}"), "sample.azw3")
        file.writeBytes(out.toByteArray())
        return file
    }

    private fun runFoliateBundleKf8(file: File): FoliateKf8Result {
        val bundle = sequenceOf(
            File("../module-reader/src/main/assets/reader/foliate-bundle.js"),
            File("module-reader/src/main/assets/reader/foliate-bundle.js"),
        ).firstOrNull { it.isFile } ?: error("foliate-bundle.js not found for interop test")
        val script = File(tempFolder.newFolder("nodekf8_${System.nanoTime()}"), "decode_kf8.js")
        script.writeText(FOLIATE_HARNESS)
        val process = ProcessBuilder("node", script.absolutePath, bundle.absolutePath, file.absolutePath, "kf8")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exit = process.waitFor()
        assertTrue("node kf8 interop failed (exit=$exit): $output", exit == 0)
        assertTrue("node kf8 interop did not decode: $output", output.startsWith("KF8_OK\n"))
        val payload = output.substringAfter("KF8_OK\n")
        val parsed = Json.parseToJsonElement(payload)
        val obj = parsed as kotlinx.serialization.json.JsonObject
        val sections = (obj["sections"] as kotlinx.serialization.json.JsonArray).map {
            (it as kotlinx.serialization.json.JsonPrimitive).content
        }
        val topToc = (obj["topToc"] as kotlinx.serialization.json.JsonArray).map {
            (it as kotlinx.serialization.json.JsonPrimitive).content
        }
        val childToc = (obj["childToc"] as kotlinx.serialization.json.JsonArray).map {
            (it as kotlinx.serialization.json.JsonPrimitive).content
        }
        return FoliateKf8Result(sections, topToc, childToc)
    }

    private fun buildMinimalEpub(title: String, author: String): File {
        val file = File(tempFolder.newFolder("epub_${System.nanoTime()}"), "book.epub")
        ZipOutputStream(file.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("mimetype"))
            zos.write("application/epub+zip".toByteArray(Charsets.US_ASCII))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("META-INF/container.xml"))
            zos.write(
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray(),
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("OEBPS/content.opf"))
            zos.write(
                """<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>$title</dc:title><dc:creator>$author</dc:creator></metadata><manifest><item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="ch1"/></spine></package>""".toByteArray(),
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("OEBPS/ch1.xhtml"))
            zos.write(
                """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><body><h1>第一章</h1><p>正文段落。</p></body></html>""".toByteArray(),
            )
            zos.closeEntry()
        }
        return file
    }

    private fun buildMinimalBcBook(workId: String, title: String, author: String, clothColor: String): File {
        val mdContent = "# 第一章\n\n这是 study pack 正文内容。\n"
        val mdBytes = mdContent.toByteArray(Charsets.UTF_8)
        val shaHex = MessageDigest.getInstance("SHA-256").digest(mdBytes).joinToString("") { "%02x".format(it) }
        val manifest = BcBookManifest(
            schemaVersion = 1,
            uid = WorkId(workId),
            title = title,
            author = author,
            readType = ReadProfileId("literature_narrative"),
            subKind = "",
            clothColor = clothColor,
            bookSourceSha256 = BookSourceHash(shaHex),
            logicalChapters = listOf(
                LogicalChapterEntry(
                    ordinal = ChapterOrdinal(1),
                    n = "01",
                    title = "第一章",
                    chapterRole = ChapterRole.BODY,
                    sourceFiles = listOf("01.md"),
                    chapterContentSha256 = ChapterContentHash(shaHex),
                    chars = mdContent.length,
                ),
            ),
        )
        val file = File(tempFolder.newFolder("bc_${System.nanoTime()}"), "$workId.bcbook")
        val json = Json { encodeDefaults = true }
        ZipOutputStream(file.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(BcBookManifest.serializer(), manifest).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("md/01.md"))
            zos.write(mdBytes)
            zos.closeEntry()
        }
        return file
    }

    private fun runFoliateBundle(file: File): String {
        val bundle = sequenceOf(
            File("../module-reader/src/main/assets/reader/foliate-bundle.js"),
            File("module-reader/src/main/assets/reader/foliate-bundle.js"),
        ).firstOrNull { it.isFile } ?: error("foliate-bundle.js not found for interop test")
        val script = File(tempFolder.newFolder("node_${System.nanoTime()}"), "decode.js")
        script.writeText(FOLIATE_HARNESS)
        val process = ProcessBuilder("node", script.absolutePath, bundle.absolutePath, file.absolutePath)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exit = process.waitFor()
        assertTrue("node interop failed (exit=$exit): $output", exit == 0)
        assertTrue("node interop did not decode: $output", output.startsWith("OPEN_OK"))
        return output.substringAfter("OPEN_OK").removePrefix("\n")
    }

    private fun textFile(name: String, content: String): File {
        val file = File(tempFolder.newFolder("txt_${System.nanoTime()}"), name)
        file.writeText(content)
        return file
    }

    companion object {
        private const val HUFFCDIC = 17480

        private fun u32(value: Int): ByteArray =
            ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array()
        private val TRAILING_SUFFIX = byteArrayOf(0x00, 0x82.toByte())
        private val PNG_ONE_PIXEL = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
        )

        private val FOLIATE_HARNESS = """
            const fs = require('fs');
            global.window = global;
            global.navigator = { userAgent: 'node' };
            global.HTMLElement = class {};
            global.Element = class {};
            global.SVGElement = class {};
            global.Node = class {};
            global.customElements = { define() {}, get() {} };
            global.MutationObserver = class { observe() {} disconnect() {} };
            global.requestAnimationFrame = () => 0;
            global.cancelAnimationFrame = () => {};
            global.getComputedStyle = () => ({ getPropertyValue: () => '' });
            global.CSS = { supports: () => false };
            global.Event = class { constructor(type) { this.type = type; } };
            global.CustomEvent = global.Event;
            global.NodeFilter = { SHOW_ELEMENT: 1, SHOW_TEXT: 4, SHOW_COMMENT: 128, SHOW_DOCUMENT: 256, FILTER_ACCEPT: 1, FILTER_REJECT: 2, FILTER_SKIP: 3 };
            const anyObj = () => new Proxy(function () {}, {
              get(target, prop) {
                if (Object.prototype.hasOwnProperty.call(target, prop)) return target[prop];
                if (prop === 'length') return 0;
                if (prop === Symbol.iterator) return function* () {};
                if (prop === 'then') return undefined;
                if (prop === 'textContent' || prop === 'innerHTML' || prop === 'nodeValue') return '';
                return anyObj();
              },
              apply() { return anyObj(); },
              construct() { return anyObj(); },
              set(target, prop, value) { target[prop] = value; return true; },
            });
            global.document = anyObj();
            global.document.createElement = (tag) => {
              if (tag === 'textarea') {
                return { _v: '', set innerHTML(s) { this._v = String(s); }, get value() { return this._v; } };
              }
              return anyObj();
            };
            global.document.createTextNode = () => anyObj();
            global.document.createTreeWalker = () => ({ nextNode: () => null });
            global.document.addEventListener = () => {};
            global.document.removeEventListener = () => {};
            global.document.documentElement = anyObj();
            global.document.body = anyObj();
            global.document.head = anyObj();
            global.document.implementation = { createHTMLDocument: () => anyObj() };
            let capturedHtml = '';
            global.DOMParser = class {
              parseFromString(str) {
                capturedHtml = str;
                return anyObj();
              }
            };
            global.XMLSerializer = class { serializeToString() { return '<html></html>'; } };
            require(process.argv[2]);
            (async () => {
              const buf = fs.readFileSync(process.argv[3]);
              const mode = process.argv[4] || 'text';
              const file = {
                name: mode === 'kf8' ? 'sample.azw3' : 'sample.mobi',
                size: buf.length,
                slice: (start, end) => ({
                  arrayBuffer: async () => buf.buffer.slice(buf.byteOffset + (start || 0), buf.byteOffset + (end === undefined ? buf.length : end)),
                }),
              };
              const book = new globalThis.Foliate.MOBI({});
              let opened = null;
              try { opened = await book.open(file); } catch (error) {
                if (mode === 'kf8') throw error;
              }
              if (mode === 'kf8') {
                const sections = [];
                for (const sec of opened.sections) {
                  if (!sec.createDocument) continue;
                  capturedHtml = '';
                  await sec.createDocument();
                  sections.push(capturedHtml);
                }
                const topToc = (opened.toc || []).map(x => x.label);
                const childToc = (opened.toc || []).flatMap(x => (x.subitems || []).map(c => c.label));
                process.stdout.write('KF8_OK\n' + JSON.stringify({ sections, topToc, childToc }));
                return;
              }
              let text = '';
              const count = book.headers.palmdoc.numTextRecords;
              for (let index = 0; index < count; index++) {
                const value = await book.loadText(index);
                text += typeof value === 'string' ? value : new TextDecoder('utf-8').decode(value);
              }
              process.stdout.write('OPEN_OK\n' + text);
            })();
        """.trimIndent()
    }
}
