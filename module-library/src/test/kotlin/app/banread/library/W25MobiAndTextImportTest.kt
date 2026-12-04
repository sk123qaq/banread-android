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
import app.banread.model.LibraryVault
import app.banread.model.registry.ProfileRegistry
import kotlinx.coroutines.test.runTest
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
import java.nio.charset.Charset
import java.nio.ByteOrder
import java.util.Base64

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
            if (current == 0x20 && index + 1 < bytes.size && bytes[index + 1] < 0x80) {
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
    )

    private fun buildMobi(spec: MobiSpec): File {
        val title = "W25 样例书"
        val author = "样例作者"
        val titleBytes = title.toByteArray(Charsets.UTF_8)
        val authorBytes = author.toByteArray(Charsets.UTF_8)
        val htmlBytes = spec.html.toByteArray(Charsets.UTF_8)

        val phraseTable = HuffPhraseTable(spec.html)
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

    private class HuffPhraseTable(private val html: String) {
        private val characters = html.toSet().toList()
        private val indexByChar = characters.withIndex().associate { it.value to it.index }
        private val phrases = MutableList(256) { ByteArray(0) }
        private val recursiveIndex = 254

        init {
            require(characters.size < recursiveIndex) { "sample uses too many distinct characters" }
            characters.forEachIndexed { index, char ->
                phrases[index] = char.toString().toByteArray(Charsets.UTF_8)
            }
            val bigram = characters.take(2).joinToString("")
            if (bigram.length == 2 && html.contains(bigram)) {
                phrases[recursiveIndex] = byteArrayOf(code(bigram[0]), code(bigram[1]))
            }
        }

        private fun code(char: Char): Byte = (255 - indexByChar.getValue(char)).toByte()

        fun encode(bytes: ByteArray): ByteArray {
            val bigram = characters.take(2).joinToString("")
            val out = ByteArrayOutputStream()
            var cursor = 0
            val text = String(bytes, Charsets.UTF_8)
            while (cursor < text.length) {
                if (bigram.length == 2 && text.startsWith(bigram, cursor)) {
                    out.write(255 - recursiveIndex)
                    cursor += 2
                } else {
                    out.write(code(text[cursor]).toInt())
                    cursor++
                }
            }
            return out.toByteArray()
        }

        fun resources(): List<ByteArray> {
            val huff = ByteArrayOutputStream()
            huff.write("HUFF".toByteArray(Charsets.US_ASCII))
            huff.write(u32(16 + 256 * 4 + 32 * 8))
            huff.write(u32(16))
            huff.write(u32(16 + 256 * 4))
            val dict1 = ByteBuffer.allocate(256 * 4).order(ByteOrder.BIG_ENDIAN)
            for (i in 0 until 256) dict1.putInt(i * 4, (255 shl 8) or 8 or 0x80)
            huff.write(dict1.array())
            val minmax = ByteBuffer.allocate(32 * 8).order(ByteOrder.BIG_ENDIAN)
            for (level in 0 until 32) {
                minmax.putInt(level * 8, 0)
                minmax.putInt(level * 8 + 4, if (level == 8) 255 else 0)
            }
            huff.write(minmax.array())

            val entries = ByteArrayOutputStream()
            val offsets = ByteBuffer.allocate(256 * 2).order(ByteOrder.BIG_ENDIAN)
            for (i in 0 until 256) {
                offsets.putShort(i * 2, (512 + entries.size()).toShort())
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
            cdic.write(u32(256))
            cdic.write(u32(8))
            cdic.write(offsets.array())
            cdic.write(entries.toByteArray())
            return listOf(huff.toByteArray(), cdic.toByteArray())
        }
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
                if (prop === 'length') return 0;
                if (prop === Symbol.iterator) return function* () {};
                if (prop === 'then') return undefined;
                if (prop === 'textContent' || prop === 'innerHTML' || prop === 'nodeValue') return '';
                return anyObj();
              },
              apply() { return anyObj(); },
              construct() { return anyObj(); },
              set() { return true; },
            });
            global.document = anyObj();
            global.document.createElement = () => anyObj();
            global.document.createTextNode = () => anyObj();
            global.document.createTreeWalker = () => ({ nextNode: () => null });
            global.document.addEventListener = () => {};
            global.document.removeEventListener = () => {};
            global.document.documentElement = anyObj();
            global.document.body = anyObj();
            global.document.head = anyObj();
            global.document.implementation = { createHTMLDocument: () => anyObj() };
            global.DOMParser = class { parseFromString() { return anyObj(); } };
            global.XMLSerializer = class { serializeToString() { return '<html></html>'; } };
            require(process.argv[2]);
            (async () => {
              const buf = fs.readFileSync(process.argv[3]);
              const file = {
                name: 'sample.mobi',
                size: buf.length,
                slice: (start, end) => ({
                  arrayBuffer: async () => buf.buffer.slice(buf.byteOffset + (start || 0), buf.byteOffset + (end === undefined ? buf.length : end)),
                }),
              };
              const book = new globalThis.Foliate.MOBI({});
              try { await book.open(file); } catch (error) { }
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
