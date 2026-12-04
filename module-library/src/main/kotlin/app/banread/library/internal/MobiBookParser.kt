package app.banread.library.internal

import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.ChapterRole
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset

/**
 * Offline MOBI/AZW3 parser ported from the foliate-js MOBI implementation.
 *
 * Everything here works on raw PalmDB records so it can run on the JVM in tests and on
 * Dispatchers.IO during import. All file offsets are widened to Long before arithmetic.
 */
internal object MobiBookParser {
    const val MAX_MOBI_UNCOMPRESSED_BYTES = 64L * 1024L * 1024L
    const val MAX_HUFF_RECURSION_DEPTH = 32
    const val MAX_IMAGE_COUNT = 2000
    const val MAX_SINGLE_IMAGE_BYTES = 16L * 1024L * 1024L
    const val MAX_TOTAL_IMAGE_BYTES = 64L * 1024L * 1024L

    private const val NONE_OFFSET = 0xFFFFFFFFL

    data class ExtractedCover(
        val bytes: ByteArray,
        val formatExt: String,
        val width: Int,
        val height: Int,
    )

    data class ParsedBook(
        val formatName: String,
        val title: String,
        val author: String,
        val subjects: List<String>,
        val chapters: List<RoleAndSplit.RawChapterCandidate>,
        val images: Map<String, ByteArray>,
        val cover: ExtractedCover?,
    )

    fun parse(file: File): ParsedBook = Parser(file.readBytes(), file.nameWithoutExtension).parse()

    private class Parser(private val bytes: ByteArray, private val fallbackName: String) {
        private val numRecords: Int
        private val offsets: LongArray

        init {
            if (bytes.size < 86) fail("Corrupt MOBI/AZW3 header")
            numRecords = u16(bytes, 76)
            if (numRecords < 1 || 78L + numRecords.toLong() * 8L > bytes.size.toLong()) {
                fail("Invalid PalmDB record table")
            }
            offsets = LongArray(numRecords)
            for (i in 0 until numRecords) {
                val off = u32(bytes, 78 + i * 8)
                if (off < 0L || off > bytes.size.toLong()) fail("Record offset out of bounds")
                offsets[i] = off
            }
        }

        fun parse(): ParsedBook {
            val pdbName = String(bytes, 0, 32, Charsets.UTF_8).trimEnd('\u0000').trim()
            var base = 0
            var palm = readPalmDoc(0)
            var mobi = readMobiHeader(0)
            var exth = readExth(0, mobi)

            if (mobi.version < 8 && exth.boundary != NONE_OFFSET) {
                val candidate = exth.boundary.toInt()
                if (candidate > 0 && candidate < numRecords) {
                    val kf8Mobi = runCatching { readMobiHeader(candidate) }.getOrNull()
                    if (kf8Mobi != null && kf8Mobi.version >= 8) {
                        base = candidate
                        palm = readPalmDoc(candidate)
                        mobi = readMobiHeader(candidate)
                        exth = readExth(candidate, mobi)
                    }
                }
            }

            if (palm.encryption != 0) {
                fail("MOBI/AZW3 is DRM-encrypted (encryption_type=${palm.encryption})")
            }

            val charset = if (mobi.encoding == 1252) Charset.forName("windows-1252") else Charsets.UTF_8
            val textBytes = decodeTextRecords(base, palm, mobi)

            val title = exth.title.ifBlank {
                val raw = readMobiTitle(base, mobi, charset)
                raw.ifBlank { pdbName.ifBlank { fallbackName } }
            }.trim()
            val author = exth.creator.joinToString("、").trim()
            val subjects = exth.subjects
            val formatName = if (mobi.version >= 8) "AZW3" else "MOBI"

            val images = loadImages(base, mobi, textBytes, charset)
            val cover = loadCover(mobi, exth) { bytes, formatExt, width, height ->
                ExtractedCover(bytes, formatExt, width, height)
            }

            val rawSections = buildSections(base, palm, mobi, textBytes, charset)
            val chapters = buildChapters(rawSections, title, charset)
            if (chapters.isEmpty()) {
                fail("MOBI/AZW3 contains no readable text")
            }

            return ParsedBook(
                formatName = formatName,
                title = title.ifBlank { fallbackName },
                author = author,
                subjects = subjects,
                chapters = chapters,
                images = images,
                cover = cover,
            )
        }


        private data class PalmDocHeader(
            val compression: Int,
            val textRecordCount: Int,
            val recordSize: Int,
            val encryption: Int,
        )

        private data class MobiHeader(
            val version: Int,
            val encoding: Int,
            val titleOffset: Long,
            val titleLength: Long,
            val resourceStart: Long,
            val huffcdic: Long,
            val numHuffcdic: Int,
            val exthFlag: Long,
            val trailingFlags: Long,
            val indx: Long,
            val fdst: Long,
            val numFdst: Int,
            val frag: Long,
            val skel: Long,
            val guide: Long,
            val headerLength: Long,
        )

        private data class ExthData(
            val creator: List<String>,
            val subjects: List<String>,
            val title: String,
            val boundary: Long,
            val coverOffset: Long,
            val thumbnailOffset: Long,
        )

        private fun record(index: Int): ByteArray? {
            if (index < 0 || index >= numRecords) return null
            val start = offsets[index]
            val end = if (index + 1 < numRecords) offsets[index + 1] else bytes.size.toLong()
            if (start < 0L || end > bytes.size.toLong() || end < start) return null
            if (end - start > Int.MAX_VALUE) return null
            return bytes.copyOfRange(start.toInt(), end.toInt())
        }

        private fun readPalmDoc(index: Int): PalmDocHeader {
            val r0 = record(index) ?: fail("Invalid MOBI Record 0")
            if (r0.size < 16) fail("Invalid MOBI Record 0")
            return PalmDocHeader(
                compression = u16(r0, 0),
                textRecordCount = u16(r0, 8),
                recordSize = u16(r0, 10),
                encryption = u16(r0, 12),
            )
        }

        private fun readMobiHeader(index: Int): MobiHeader {
            val r0 = record(index) ?: fail("Invalid MOBI Record 0")
            if (r0.size < 20 || String(r0, 16, 4, Charsets.US_ASCII) != "MOBI") {
                fail("Missing MOBI header")
            }
            val headerLength = u32(r0, 20).coerceAtLeast(0L).coerceAtMost(r0.size.toLong())
            fun field(off: Int): Long = if (r0.size >= off + 4) u32(r0, off) else NONE_OFFSET
            return MobiHeader(
                version = u32(r0, 36).toInt(),
                encoding = u32(r0, 28).toInt(),
                titleOffset = field(84),
                titleLength = field(88),
                resourceStart = field(108),
                huffcdic = field(112),
                numHuffcdic = field(116).let { if (it == NONE_OFFSET) 0 else it.toInt() },
                exthFlag = field(128),
                trailingFlags = field(240),
                indx = field(244),
                fdst = field(192),
                numFdst = field(196).let { if (it == NONE_OFFSET) 0 else it.toInt() },
                frag = field(248),
                skel = field(252),
                guide = field(260),
                headerLength = headerLength,
            )
        }

        private fun readExth(index: Int, mobi: MobiHeader): ExthData {
            val r0 = record(index) ?: return emptyExth()
            if ((mobi.exthFlag and 0x40L) == 0L) return emptyExth()
            val start = 16L + mobi.headerLength
            if (start + 12L > r0.size.toLong()) return emptyExth()
            if (String(r0, start.toInt(), 4, Charsets.US_ASCII) != "EXTH") return emptyExth()
            val charset = if (mobi.encoding == 1252) Charset.forName("windows-1252") else Charsets.UTF_8
            val count = u32(r0, start.toInt() + 8).coerceIn(0L, 512L)
            val creators = mutableListOf<String>()
            val subjects = mutableListOf<String>()
            var title = ""
            var boundary = NONE_OFFSET
            var coverOffset = NONE_OFFSET
            var thumbnailOffset = NONE_OFFSET
            var pos = start + 12L
            var i = 0
            while (i < count && pos + 8L <= r0.size.toLong()) {
                val type = u32(r0, pos.toInt())
                val len = u32(r0, pos.toInt() + 4)
                if (len < 8L || pos + len > r0.size.toLong()) break
                val valueStart = (pos + 8L).toInt()
                val valueLen = (len - 8L).toInt()
                when (type) {
                    100L -> readExthString(r0, valueStart, valueLen, charset)?.let { creators += it }
                    105L -> readExthString(r0, valueStart, valueLen, charset)?.let { subjects += it }
                    503L -> readExthString(r0, valueStart, valueLen, charset)?.let { title = it }
                    121L -> if (valueLen >= 4) boundary = u32(r0, valueStart)
                    201L -> if (valueLen >= 4) coverOffset = u32(r0, valueStart)
                    202L -> if (valueLen >= 4) thumbnailOffset = u32(r0, valueStart)
                }
                pos += len
                i++
            }
            return ExthData(creators, subjects, title, boundary, coverOffset, thumbnailOffset)
        }

        private fun emptyExth() = ExthData(emptyList(), emptyList(), "", NONE_OFFSET, NONE_OFFSET, NONE_OFFSET)

        private fun readExthString(src: ByteArray, start: Int, len: Int, charset: Charset): String? {
            if (start < 0 || len <= 0 || start.toLong() + len > src.size.toLong()) return null
            return String(src, start, len, charset).trim('\u0000').trim().ifBlank { null }
        }

        private fun readMobiTitle(index: Int, mobi: MobiHeader, charset: Charset): String {
            val r0 = record(index) ?: return ""
            val off = mobi.titleOffset
            val len = mobi.titleLength
            if (off <= 0L || len <= 0L || off + len > r0.size.toLong()) return ""
            return String(r0, off.toInt(), len.toInt(), charset).trim('\u0000').trim()
        }


        private fun decodeTextRecords(base: Int, palm: PalmDocHeader, mobi: MobiHeader): ByteArray {
            val huff = if (palm.compression == 17480) buildHuffDecoder(base, mobi) else null
            val out = ByteArrayOutputStream()
            val maxRecords = minOf(palm.textRecordCount, numRecords - base - 1).coerceAtLeast(0)
            for (i in 0 until maxRecords) {
                val raw = record(base + 1 + i) ?: break
                val stripped = stripTrailingBytes(raw, mobi.trailingFlags)
                val decoded = when (palm.compression) {
                    1 -> stripped
                    2 -> decompressPalmDoc(stripped)
                    17480 -> huff?.decode(stripped) ?: ByteArray(0)
                    else -> fail("Unknown compression type ${palm.compression}")
                }
                if (out.size().toLong() + decoded.size > MAX_MOBI_UNCOMPRESSED_BYTES) {
                    fail("MOBI text exceeds size limit")
                }
                out.write(decoded)
            }
            return out.toByteArray()
        }

        private fun stripTrailingBytes(src: ByteArray, flags: Long): ByteArray {
            if (flags == 0L || flags == NONE_OFFSET) return src
            var end = src.size
            val entries = Integer.bitCount((flags ushr 1).toInt())
            repeat(entries) {
                val amount = readVarintFromEnd(src, end)
                if (amount <= 0L) return@repeat
                end = (end.toLong() - amount).coerceAtLeast(0L).toInt()
            }
            if ((flags and 1L) != 0L && end > 0) {
                val overlap = (src[end - 1].toInt() and 0x03) + 1
                end = (end - overlap).coerceAtLeast(0)
            }
            return if (end == src.size) src else src.copyOf(end)
        }

        private fun readVarintFromEnd(src: ByteArray, endExclusive: Int): Long {
            var acc = 0L
            val start = (endExclusive - 4).coerceAtLeast(0)
            for (i in start until endExclusive) {
                val b = src[i].toInt() and 0xFF
                if ((b and 0x80) != 0) acc = 0L
                acc = (acc shl 7) or (b and 0x7F).toLong()
            }
            return acc
        }

        private fun decompressPalmDoc(src: ByteArray): ByteArray {
            val out = ByteSink(maxOf(src.size * 2, 4096))
            var i = 0
            while (i < src.size) {
                val b = src[i].toInt() and 0xFF
                i++
                when {
                    b == 0 -> out.write(0)
                    b in 1..8 -> {
                        val count = minOf(b, src.size - i)
                        out.write(src, i, count)
                        i += count
                    }
                    b in 0x09..0x7F -> out.write(b)
                    b in 0x80..0xBF -> {
                        if (i >= src.size) break
                        val b2 = src[i].toInt() and 0xFF
                        i++
                        val pair = (b shl 8) or b2
                        val dist = (pair ushr 3) and 0x07FF
                        val len = (pair and 0x07) + 3
                        if (dist > 0 && dist <= out.size) {
                            var pos = out.size - dist
                            repeat(len) {
                                out.write(out[pos].toInt() and 0xFF)
                                pos++
                            }
                        }
                    }
                    else -> {
                        out.write(' '.code)
                        out.write(b xor 0x80)
                    }
                }
                if (out.size.toLong() > MAX_MOBI_UNCOMPRESSED_BYTES) fail("MOBI text exceeds size limit")
            }
            return out.toByteArray()
        }


        private fun buildHuffDecoder(base: Int, mobi: MobiHeader): HuffDecoder {
            val huffRecord = record(base + mobi.huffcdic.toInt())
                ?: fail("Missing HUFF/CDIC records")
            val cdic = ArrayList<ByteArray>()
            val recursive = ArrayList<Boolean>()
            for (i in 1 until mobi.numHuffcdic) {
                val rec = record(base + mobi.huffcdic.toInt() + i) ?: break
                if (rec.size < 16 || String(rec, 0, 4, Charsets.US_ASCII) != "CDIC") {
                    fail("Invalid CDIC record")
                }
                val len = u32(rec, 4)
                val numEntries = u32(rec, 8)
                val codeLength = u32(rec, 12)
                if (len < 16L || len > rec.size.toLong() || codeLength <= 0L || codeLength > 16L) {
                    fail("Invalid CDIC record")
                }
                val payload = rec.copyOfRange(len.toInt(), rec.size)
                val wanted = minOf(1L shl codeLength.toInt(), numEntries - cdic.size)
                var i2 = 0
                while (i2 < wanted) {
                    if (i2 * 2 + 2 > payload.size) break
                    val off = u16(payload, i2 * 2)
                    if (off + 2 > payload.size) break
                    val entry = u16(payload, off)
                    val size = entry and 0x7FFF
                    val isRecursive = (entry and 0x8000) != 0
                    if (off + 2L + size > payload.size.toLong()) break
                    cdic += payload.copyOfRange(off + 2, off + 2 + size)
                    recursive += isRecursive
                    i2++
                }
            }
            return HuffDecoder(huffRecord, cdic, recursive)
        }

        private class HuffDecoder(
            huffRecord: ByteArray,
            private val phrases: List<ByteArray>,
            private val recursive: List<Boolean>,
        ) {
            private val dict1 = IntArray(256)
            private val mincode = LongArray(33)
            private val maxcode = LongArray(33)

            init {
                if (huffRecord.size < 16 || String(huffRecord, 0, 4, Charsets.US_ASCII) != "HUFF") {
                    fail("Invalid HUFF record")
                }
                val offset1 = u32(huffRecord, 8)
                val offset2 = u32(huffRecord, 12)
                if (offset1 + 256L * 4L > huffRecord.size.toLong() || offset2 + 32L * 8L > huffRecord.size.toLong()) {
                    fail("Invalid HUFF record")
                }
                for (i in 0 until 256) {
                    dict1[i] = u32(huffRecord, (offset1 + i * 4L).toInt()).toInt()
                }
                for (i in 1..32) {
                    mincode[i] = u32(huffRecord, (offset2 + i * 8L).toInt())
                    maxcode[i] = u32(huffRecord, (offset2 + i * 8L + 4L).toInt())
                }
            }

            fun decode(data: ByteArray): ByteArray {
                val output = ByteArrayOutputStream()
                expand(data, output, 0)
                return output.toByteArray()
            }

            private fun expand(data: ByteArray, output: ByteArrayOutputStream, depth: Int) {
                if (depth > MAX_HUFF_RECURSION_DEPTH) return
                var bitPos = 0
                val totalBits = data.size.toLong() * 8L
                while (bitPos < totalBits) {
                    val window = peek32(data, bitPos)
                    val entry = dict1[((window ushr 24) and 0xFF).toInt()]
                    var len = entry and 0x1F
                    val phraseIndex: Long
                    if ((entry and 0x80) == 0) {
                        var code = codeAt(window, len)
                        while (len < 32 && code < mincode[len]) {
                            len++
                            code = codeAt(window, len)
                        }
                        if (len <= 0 || len > 32) break
                        phraseIndex = maxcode[len] - code
                    } else {
                        if (len <= 0 || len > 32) break
                        phraseIndex = ((entry ushr 8) and 0xFFFF).toLong()
                    }
                    bitPos += len
                    if (bitPos > totalBits) break
                    val idx = phraseIndex.toInt()
                    if (idx < 0 || idx >= phrases.size) break
                    val phrase = phrases[idx]
                    if (recursive[idx]) {
                        expand(phrase, output, depth + 1)
                    } else {
                        output.write(phrase)
                    }
                    if (output.size().toLong() > MAX_MOBI_UNCOMPRESSED_BYTES) {
                        fail("MOBI text exceeds size limit")
                    }
                }
            }

            private fun codeAt(window: Long, len: Int): Long = if (len >= 32) window else (window ushr (32 - len)) and 0xFFFFFFFFL

            private fun peek32(data: ByteArray, bitPos: Int): Long {
                val start = bitPos ushr 3
                val end = (bitPos + 32) ushr 3
                var value = 0L
                for (i in start..end) {
                    value = (value shl 8) or (if (i < data.size) (data[i].toLong() and 0xFF) else 0L)
                }
                return (value ushr (8 - ((bitPos + 32) and 7))) and 0xFFFFFFFFL
            }
        }


        private fun loadImages(
            base: Int,
            mobi: MobiHeader,
            textBytes: ByteArray,
            charset: Charset,
        ): Map<String, ByteArray> {
            if (mobi.resourceStart == NONE_OFFSET) return emptyMap()
            val html = String(textBytes, charset)
            val wanted = linkedSetOf<Int>()
            for (match in RECINDEX_RE.findAll(html)) {
                match.groupValues[1].toIntOrNull()?.let { wanted += it - 1 }
            }
            for (match in KINDLE_EMBED_RE.findAll(html)) {
                parseBase32(match.groupValues[1])?.let { wanted += it - 1 }
            }
            val images = LinkedHashMap<String, ByteArray>()
            var totalBytes = 0L
            for (resIdx in wanted) {
                if (resIdx < 0 || images.size >= MAX_IMAGE_COUNT) continue
                val recIdx = mobi.resourceStart.toLong() + resIdx.toLong()
                if (recIdx > Int.MAX_VALUE) continue
                val rec = record(base + recIdx.toInt()) ?: continue
                if (rec.size.toLong() > MAX_SINGLE_IMAGE_BYTES) continue
                if (rec.size >= 4) {
                    val magic = String(rec, 0, 4, Charsets.US_ASCII)
                    if (magic == "FONT" || magic == "VIDE" || magic == "AUDI") continue
                }
                val inspected = ImageHeaderInspector.inspect(rec) ?: continue
                if (totalBytes + rec.size > MAX_TOTAL_IMAGE_BYTES) break
                totalBytes += rec.size
                images[imageRel(resIdx, inspected.format.extension)] = rec
            }
            return images
        }

        private fun loadCover(
            mobi: MobiHeader,
            exth: ExthData,
            factory: (ByteArray, String, Int, Int) -> ExtractedCover,
        ): ExtractedCover? {
            if (mobi.resourceStart == NONE_OFFSET) return null
            val offset = when {
                exth.coverOffset != NONE_OFFSET -> exth.coverOffset
                exth.thumbnailOffset != NONE_OFFSET -> exth.thumbnailOffset
                else -> return null
            }
            val recIdx = mobi.resourceStart + offset
            if (recIdx > Int.MAX_VALUE) return null
            val rec = record(recIdx.toInt()) ?: return null
            if (rec.size.toLong() > MAX_SINGLE_IMAGE_BYTES) return null
            val inspected = ImageHeaderInspector.inspect(rec) ?: return null
            return factory(rec, inspected.format.extension, inspected.width, inspected.height)
        }


        private data class RawSection(
            val html: String,
            val start: Int,
            val end: Int,
        )

        private fun buildSections(
            base: Int,
            palm: PalmDocHeader,
            mobi: MobiHeader,
            textBytes: ByteArray,
            charset: Charset,
        ): List<RawSection> {
            val kf8 = if (mobi.version >= 8) runCatching { buildKf8Sections(base, palm, mobi, textBytes, charset) }.getOrNull() else null
            if (kf8 != null && kf8.isNotEmpty()) return kf8

            val html = String(textBytes, charset)
            val breaks = PAGEBREAK_RE.findAll(html).map { it.range.first }.toList()
            if (breaks.isNotEmpty()) {
                val starts = mutableListOf(0)
                starts += breaks
                val sections = mutableListOf<RawSection>()
                for ((index, start) in starts.withIndex()) {
                    val end = starts.getOrNull(index + 1) ?: html.length
                    if (end > start) sections += RawSection(html.substring(start, end), start, end)
                }
                if (sections.size > 1) return sections
            }

            val headingRegex = if (H1_RE.containsMatchIn(html)) H1_RE else H2_RE
            val headingMatches = headingRegex.findAll(html).toList()
            if (headingMatches.size >= 2) {
                val sections = mutableListOf<RawSection>()
                val starts = mutableListOf(0)
                starts += headingMatches.map { it.range.first }
                for ((index, start) in starts.withIndex()) {
                    val end = starts.getOrNull(index + 1) ?: html.length
                    if (end > start) sections += RawSection(html.substring(start, end), start, end)
                }
                return sections.filter { PLAIN_TEXT_RE.containsMatchIn(it.html) }
            }

            return listOf(RawSection(html, 0, html.length))
        }

        private fun buildKf8Sections(
            base: Int,
            palm: PalmDocHeader,
            mobi: MobiHeader,
            textBytes: ByteArray,
            charset: Charset,
        ): List<RawSection>? {
            if (mobi.fdst == NONE_OFFSET || mobi.skel == NONE_OFFSET || mobi.frag == NONE_OFFSET) return null
            val skelTable = parseIndx(base + mobi.skel.toInt()) ?: return null
            val fragTable = parseIndx(base + mobi.frag.toInt()) ?: return null
            val skels = skelTable.entries.mapNotNull { entry ->
                val numFrag = entry.tags[1]?.firstOrNull()?.toInt() ?: return@mapNotNull null
                val offset = entry.tags[6]?.getOrNull(0)?.toInt() ?: return@mapNotNull null
                val length = entry.tags[6]?.getOrNull(1)?.toInt() ?: return@mapNotNull null
                SkelEntry(entry.name, numFrag, offset, length)
            }
            val frags = fragTable.entries.mapNotNull { entry ->
                val insertOffset = entry.name.toIntOrNull() ?: return@mapNotNull null
                val index = entry.tags[4]?.firstOrNull()?.toInt() ?: return@mapNotNull null
                val offset = entry.tags[6]?.getOrNull(0)?.toInt() ?: return@mapNotNull null
                val length = entry.tags[6]?.getOrNull(1)?.toInt() ?: return@mapNotNull null
                FragEntry(insertOffset, index, offset, length)
            }
            if (skels.isEmpty()) return null

            var fragCursor = 0
            val sections = mutableListOf<RawSection>()
            for (skel in skels) {
                val myFrags = frags.subList(
                    fragCursor.coerceAtMost(frags.size),
                    (fragCursor + skel.numFrag).coerceAtMost(frags.size),
                )
                fragCursor += skel.numFrag
                if (myFrags.isEmpty()) continue
                val headEnd = (skel.offset.toLong() + skel.length.toLong())
                if (headEnd > textBytes.size) return null
                var assembled = textBytes.copyOfRange(skel.offset, headEnd.toInt())
                for (frag in myFrags) {
                    val insert = frag.insertOffset - skel.offset
                    val fragStart = skel.offset.toLong() + skel.length.toLong() + frag.offset
                    val fragEnd = fragStart + frag.length
                    if (insert < 0 || insert > assembled.size || fragStart < 0 || fragEnd > textBytes.size) return null
                    val bytes = textBytes.copyOfRange(fragStart.toInt(), fragEnd.toInt())
                    val merged = ByteArray(assembled.size + bytes.size)
                    System.arraycopy(assembled, 0, merged, 0, insert)
                    System.arraycopy(bytes, 0, merged, insert, bytes.size)
                    System.arraycopy(assembled, insert, merged, insert + bytes.size, assembled.size - insert)
                    assembled = merged
                }
                sections += RawSection(String(assembled, charset), 0, 0)
            }
            return sections.ifEmpty { null }
        }

        private data class SkelEntry(val name: String, val numFrag: Int, val offset: Int, val length: Int)
        private data class FragEntry(val insertOffset: Int, val index: Int, val offset: Int, val length: Int)

        private fun normalizeSectionHtml(html: String): String {
            var text = html
            text = text.replace(MBP_TAG_RE, "")
            text = text.replace(FILEPOS_ANCHOR_RE, "")
            text = VOID_TAG_RE.replace(text) { match ->
                val tag = match.value.trimEnd('>').trimEnd()
                if (tag.endsWith("/")) match.value else "$tag/>"
            }
            text = text.replace("&nbsp;", "\u00A0")
            text = DOCUMENT_TAG_RE.replace(text, "")
            text = HEAD_BLOCK_RE.replace(text, "")
            if (!BLOCK_TAG_RE.containsMatchIn(text)) {
                text = escapePlainText(text).replace(BLANK_LINE_RE, "</p><p>").replace("\n", "<br/>")
                text = "<p>$text</p>"
            }
            return "<html><body>$text</body></html>"
        }

        private fun escapePlainText(text: String): String {
            val escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            return escaped
        }

        private fun buildChapters(sections: List<RawSection>, bookTitle: String, charset: Charset): List<RoleAndSplit.RawChapterCandidate> {
            val chapters = mutableListOf<RoleAndSplit.RawChapterCandidate>()
            var ordinal = 0
            for ((index, section) in sections.withIndex()) {
                val withImages = normalizeSectionHtml(section.html)
                val extraction = runCatching {
                    LocalBookInspector.extractBlocksFromXhtmlForMobi(withImages, "ch/${index + 1}.xhtml")
                }.getOrNull()
                val blocks = extraction?.blocks.orEmpty().filter { it.kind != MarkdownBlockKind.HR }
                if (blocks.isEmpty()) continue
                val plainChars = blocks.sumOf { TextSanitizer.nonSpaceCount(it.cleanText) }
                if (plainChars == 0 && blocks.none { it.kind == MarkdownBlockKind.IMAGE }) continue
                val heading = extraction?.title?.trim().orEmpty()
                val title = heading.ifBlank {
                    if (sections.size == 1) bookTitle else "第 ${index + 1} 节"
                }
                ordinal++
                val n = ordinal.toString().padStart(2, '0')
                val plainText = blocks.joinToString("\n\n") { it.cleanText }
                val role = RoleAndSplit.classifyChapterRole(
                    title = title,
                    body = plainText,
                    fileName = "section_${n}.html",
                    bookTitle = bookTitle,
                    isOnlyChapter = sections.size == 1,
                )
                chapters += RoleAndSplit.RawChapterCandidate(
                    n = n,
                    stem = "${n}_${safeStem(title)}",
                    fileName = "${n}_book.html",
                    title = title,
                    role = role,
                    chars = plainChars,
                    blocks = blocks,
                    rawMarkdown = plainText,
                    rawContentBytes = plainText.toByteArray(charset),
                    blockIdToHtmlIds = extraction?.blockIndexToHtmlIds
                        ?.mapValues { it.value.toSet() }
                        ?.mapKeys { (idx, _) -> "B" + (idx + 1).toString().padStart(2, '0') }
                        .orEmpty(),
                )
            }
            return chapters
        }


        private data class IndxEntry(val name: String, val tags: Map<Int, LongArray>)
        private data class IndxTable(val entries: List<IndxEntry>, val cncx: Map<Long, String>)

        private fun parseIndx(index: Int): IndxTable? {
            val first = record(index) ?: return null
            if (first.size < 56 || String(first, 0, 4, Charsets.US_ASCII) != "INDX") return null
            val headerLen = u32(first, 4).toInt()
            val idxt = u32(first, 20).toInt()
            val numRecords = u32(first, 24).toInt()
            val encoding = u32(first, 28).toInt()
            val numCncx = u32(first, 52).toInt()
            if (headerLen < 56 || headerLen > first.size || numRecords < 1 || numRecords > 4096) return null
            if (idxt < 0 || idxt + 4 > first.size) return null

            val tagxStart = headerLen
            if (tagxStart + 12 > first.size || String(first, tagxStart, 4, Charsets.US_ASCII) != "TAGX") return null
            val numControlBytes = u32(first, tagxStart + 8).toInt()
            if (numControlBytes < 0 || tagxStart + 12 + numControlBytes * 4 > first.size) return null
            val controls = ArrayList<IntArray>(numControlBytes)
            for (i in 0 until numControlBytes) {
                val base = tagxStart + 12 + i * 4
                controls += intArrayOf(first[base].toInt() and 0xFF, first[base + 1].toInt() and 0xFF, first[base + 2].toInt() and 0xFF, first[base + 3].toInt() and 0xFF)
            }

            val charset = if (encoding == 65001) Charsets.UTF_8 else Charsets.UTF_8
            val cncx = HashMap<Long, String>()
            var cncxBase = 0L
            for (block in 0 until numCncx) {
                val rec = record(index + numRecords + block + 1) ?: break
                var pos = 0
                while (pos < rec.size) {
                    val key = pos
                    val (value, length) = readVarint(rec, pos) ?: break
                    pos += length
                    if (value < 0L || value > rec.size - pos) break
                    val text = String(rec, pos, value.toInt(), charset)
                    pos += value.toInt()
                    cncx[cncxBase + key.toLong()] = text
                }
                cncxBase += 65536L
            }

            val entries = ArrayList<IndxEntry>()
            for (recIdx in 0 until numRecords) {
                val rec = record(index + 1 + recIdx) ?: break
                if (rec.size < 56 || String(rec, 0, 4, Charsets.US_ASCII) != "INDX") continue
                val recIdxt = u32(rec, 20).toInt()
                val recCount = u32(rec, 24).toInt()
                if (recIdxt < 0 || recCount < 0 || recCount > 8192) continue
                for (e in 0 until recCount) {
                    val offPos = recIdxt + 4 + e * 2
                    if (offPos + 2 > rec.size) break
                    val entryStart = u16(rec, offPos)
                    if (entryStart <= 0 || entryStart >= rec.size) continue
                    val nameLen = rec[entryStart].toInt() and 0xFF
                    if (entryStart + 1 + nameLen > rec.size) continue
                    val name = String(rec, entryStart + 1, nameLen, charset)
                    val controlStart = entryStart + 1 + nameLen
                    if (controlStart + numControlBytes > rec.size) continue
                    var valuePos = controlStart + numControlBytes
                    var endFlagCount = 0
                    val collected = ArrayList<Pair<Int, LongArray>>()
                    for (control in controls) {
                        val tag = control[0]
                        val count = control[1]
                        val mask = control[2]
                        val endFlag = control[3]
                        if ((endFlag and 1) != 0) {
                            endFlagCount++
                            continue
                        }
                        val ctrlIndex = controlStart + endFlagCount
                        if (ctrlIndex >= rec.size) break
                        val ctrl = rec[ctrlIndex].toInt() and mask
                        if (ctrl == mask) {
                            if (Integer.bitCount(mask) > 1) {
                                val (value, length) = readVarint(rec, valuePos) ?: break
                                valuePos += length
                                collected += tag to longArrayOf(value)
                            } else {
                                collected += tag to longArrayOf(count.toLong())
                            }
                        } else {
                            val shift = Integer.numberOfTrailingZeros(mask).coerceAtLeast(0)
                            collected += tag to longArrayOf((ctrl ushr shift).toLong())
                        }
                    }
                    val tags = LinkedHashMap<Int, LongArray>()
                    for ((tag, values) in collected) {
                        tags[tag] = values
                    }
                    entries += IndxEntry(name, tags)
                }
            }
            return IndxTable(entries, cncx)
        }

        private fun readVarint(src: ByteArray, start: Int): Pair<Long, Int>? {
            var value = 0L
            var length = 0
            var pos = start
            while (pos < src.size) {
                val b = src[pos].toInt() and 0xFF
                value = (value shl 7) or (b and 0x7F).toLong()
                length++
                pos++
                if ((b and 0x80) != 0) return value to length
            }
            return null
        }
    }

    private fun imageRel(resIdx: Int, ext: String): String = "images/mobi_$resIdx.$ext"

    private fun safeStem(title: String): String = title
        .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
        .trim('_')
        .ifBlank { "chapter" }
        .take(48)

    private fun parseBase32(raw: String): Int? {
        if (raw.isEmpty()) return null
        var value = 0L
        for (ch in raw) {
            val digit = when (ch) {
                in '0'..'9' -> ch - '0'
                in 'a'..'v' -> ch - 'a' + 10
                in 'A'..'V' -> ch - 'A' + 10
                else -> return if (value > 0L) value.toInt() else null
            }
            value = value * 32 + digit
            if (value > Int.MAX_VALUE) return null
        }
        return value.toInt()
    }

    private class ByteSink(initialCapacity: Int) {
        private var buffer = ByteArray(initialCapacity.coerceAtLeast(16))
        var size = 0
            private set

        fun write(value: Int) {
            ensure(1)
            buffer[size++] = value.toByte()
        }

        fun write(src: ByteArray, offset: Int, length: Int) {
            ensure(length)
            System.arraycopy(src, offset, buffer, size, length)
            size += length
        }

        operator fun get(index: Int): Byte = buffer[index]

        fun toByteArray(): ByteArray = buffer.copyOf(size)

        private fun ensure(extra: Int) {
            val needed = size.toLong() + extra.toLong()
            if (needed <= buffer.size.toLong()) return
            if (needed > MAX_MOBI_UNCOMPRESSED_BYTES) fail("MOBI text exceeds size limit")
            var newSize = buffer.size.toLong() * 2L
            while (newSize < needed) newSize *= 2L
            buffer = buffer.copyOf(newSize.coerceAtMost(MAX_MOBI_UNCOMPRESSED_BYTES).toInt())
        }
    }

    private fun fail(message: String): Nothing =
        throw AppFailureException(AppFailure.UnsupportedDrmOrFormat(message), message)

    private fun u16(src: ByteArray, at: Int): Int {
        if (at < 0 || at + 2 > src.size) return 0
        return ((src[at].toInt() and 0xFF) shl 8) or (src[at + 1].toInt() and 0xFF)
    }

    private fun u32(src: ByteArray, at: Int): Long {
        if (at < 0 || at + 4 > src.size) return 0L
        return ((src[at].toLong() and 0xFF) shl 24) or
            ((src[at + 1].toLong() and 0xFF) shl 16) or
            ((src[at + 2].toLong() and 0xFF) shl 8) or
            (src[at + 3].toLong() and 0xFF)
    }

    private val PAGEBREAK_RE = Regex("<\\s*(?:mbp:)?pagebreak[^>]*>", RegexOption.IGNORE_CASE)
    private val MBP_TAG_RE = Regex("</?mbp:[^>]*>", RegexOption.IGNORE_CASE)
    private val FILEPOS_ANCHOR_RE = Regex("<a\\s+[^>]*filepos=[^>]*>|</a>", RegexOption.IGNORE_CASE)
    private val BLOCK_TAG_RE = Regex("<(?:p|h[1-6]|li|ul|ol|div|blockquote|table|br)\\b", RegexOption.IGNORE_CASE)
    private val BLANK_LINE_RE = Regex("\\n\\s*\\n")
    private val DOCUMENT_TAG_RE = Regex("</?(?:html|body)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val HEAD_BLOCK_RE = Regex("<head\\b[^>]*>.*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val VOID_TAG_RE = Regex("<(?:br|hr|img|wbr|area|base|col|embed|input|link|meta|param|source|track)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val H1_RE = Regex("<h1[^>]*>", RegexOption.IGNORE_CASE)
    private val H2_RE = Regex("<h2[^>]*>", RegexOption.IGNORE_CASE)
    private val RECINDEX_RE = Regex("recindex\\s*=\\s*[\"']?(\\d+)", RegexOption.IGNORE_CASE)
    private val KINDLE_EMBED_RE = Regex("kindle:embed:([0-9A-Va-v]+)", RegexOption.IGNORE_CASE)
    private val PLAIN_TEXT_RE = Regex("[\\p{L}\\p{N}]")
}
