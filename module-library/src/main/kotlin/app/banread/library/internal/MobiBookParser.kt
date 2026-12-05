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
    const val MAX_CDIC_TOTAL_BYTES = 32L * 1024L * 1024L
    const val MAX_MOBI_FILE_BYTES = 128L * 1024L * 1024L
    const val MAX_HUFF_RECURSION_DEPTH = 32
    const val MAX_IMAGE_COUNT = 2000
    const val MAX_SINGLE_IMAGE_BYTES = ImageHeaderInspector.MAX_COVER_BYTES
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

    fun parse(file: File): ParsedBook {
        val length = file.length()
        if (length <= 0L) fail("MOBI/AZW3 file is empty")
        if (length > MAX_MOBI_FILE_BYTES) fail("MOBI/AZW3 file exceeds size limit")
        return Parser(file.readBytes(), file.nameWithoutExtension).parse()
    }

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
            val rootPalm = readPalmDoc(0)
            if (rootPalm.encryption != 0) {
                fail("MOBI/AZW3 is DRM-encrypted (encryption_type=${rootPalm.encryption})")
            }
            var base = 0
            var palm = rootPalm
            var mobi = readMobiHeader(0)
            var exth = readExth(0, mobi)
            // foliate-js keeps the record-0 resourceStart for every loadResource() call, even
            // after switching a Combo file to its KF8 part. Capture it before the switch.
            val rootResourceStart = mobi.resourceStart

            if (mobi.version < 8 && exth.boundary != NONE_OFFSET && exth.boundary < numRecords.toLong()) {
                val candidateBase = exth.boundary.toInt()
                val kf8 = runCatching {
                    val candidatePalm = readPalmDoc(candidateBase)
                    val candidateMobi = readMobiHeader(candidateBase)
                    Triple(candidatePalm, candidateMobi, readExth(candidateBase, candidateMobi))
                }.getOrNull()
                if (kf8 != null && kf8.second.version >= 8) {
                    if (kf8.first.encryption != 0) {
                        fail("MOBI/AZW3 is DRM-encrypted (encryption_type=${kf8.first.encryption})")
                    }
                    base = candidateBase
                    palm = kf8.first
                    mobi = kf8.second
                    exth = kf8.third
                }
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

            val images = loadImages(rootResourceStart, textBytes, charset)
            val imageRels = images.entries.associate { (resIdx, image) -> resIdx to image.rel }
            val cover = loadCover(rootResourceStart, exth)

            val sections = buildSections(base, palm, mobi, textBytes, charset)
            val chapters = buildChapters(sections, title, charset, imageRels)
            if (chapters.isEmpty()) {
                fail("MOBI/AZW3 contains no readable text")
            }

            return ParsedBook(
                formatName = formatName,
                title = title.ifBlank { fallbackName },
                author = author,
                subjects = subjects,
                chapters = chapters,
                images = images.entries.associate { it.value.rel to it.value.bytes },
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
            val headerEnd = 16L + headerLength
            fun field(off: Int): Long {
                val at = off.toLong()
                if (at < 0L || headerEnd < at + 4L) return NONE_OFFSET
                if (at + 4L > r0.size.toLong()) return NONE_OFFSET
                return u32(r0, off)
            }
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
            val available = (numRecords - base - 1).coerceAtLeast(0)
            val maxRecords = minOf(palm.textRecordCount.coerceAtLeast(0), available)
            for (i in 0 until maxRecords) {
                val raw = record(base + 1 + i) ?: break
                val stripped = stripTrailingBytes(raw, mobi.trailingFlags)
                val decoded = when (palm.compression) {
                    1 -> stripped
                    2 -> decompressPalmDoc(stripped)
                    17480 -> huff?.decode(stripped) ?: ByteArray(0)
                    else -> fail("Unknown compression type ${palm.compression}")
                }
                if (out.size().toLong() + decoded.size.toLong() > MAX_MOBI_UNCOMPRESSED_BYTES) {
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
            if (mobi.huffcdic == NONE_OFFSET || mobi.numHuffcdic <= 0) {
                fail("Missing HUFF/CDIC records")
            }
            val huffIndex = base.toLong() + mobi.huffcdic
            if (huffIndex > Int.MAX_VALUE) fail("Invalid HUFF record index")
            val huffRecord = record(huffIndex.toInt()) ?: fail("Missing HUFF/CDIC records")
            val cdic = ArrayList<ByteArray>()
            val terminal = ArrayList<Boolean>()
            var totalCdicBytes = 0L
            for (i in 1 until mobi.numHuffcdic) {
                val recIndex = huffIndex + i.toLong()
                if (recIndex > Int.MAX_VALUE) break
                val rec = record(recIndex.toInt()) ?: break
                if (rec.size < 16 || String(rec, 0, 4, Charsets.US_ASCII) != "CDIC") {
                    fail("Invalid CDIC record")
                }
                val len = u32(rec, 4)
                val numEntries = u32(rec, 8)
                val codeLength = u32(rec, 12)
                if (len < 16L || len > rec.size.toLong() || codeLength <= 0L || codeLength > 32L) {
                    fail("Invalid CDIC record")
                }
                val payload = rec.copyOfRange(len.toInt(), rec.size)
                val blockSize = if (codeLength >= 31L) Int.MAX_VALUE.toLong() else 1L shl codeLength.toInt()
                val wanted = minOf(blockSize, (numEntries - cdic.size.toLong()).coerceAtLeast(0L))
                var i2 = 0L
                while (i2 < wanted) {
                    val offPos = i2 * 2L
                    if (offPos + 2L > payload.size.toLong()) break
                    val off = u16(payload, offPos.toInt())
                    if (off + 2L > payload.size.toLong()) break
                    val entry = u16(payload, off)
                    val size = entry and 0x7FFF
                    // Bit 0x8000 marks an already-expanded terminal phrase in foliate-js.
                    val isTerminal = (entry and 0x8000) != 0
                    if (off + 2L + size.toLong() > payload.size.toLong()) break
                    totalCdicBytes += size.toLong()
                    if (totalCdicBytes > MAX_CDIC_TOTAL_BYTES) {
                        fail("CDIC dictionary exceeds size limit")
                    }
                    cdic += payload.copyOfRange(off + 2, off + 2 + size)
                    terminal += isTerminal
                    i2++
                }
            }
            return HuffDecoder(huffRecord, cdic.toTypedArray(), terminal.toBooleanArray())
        }

        private class HuffDecoder(
            huffRecord: ByteArray,
            private val phrases: Array<ByteArray>,
            private val terminal: BooleanArray,
        ) {
            private val dict1 = IntArray(256)
            private val mincode = LongArray(33)
            private val maxcode = LongArray(33)
            private var expansionBudget = MAX_MOBI_UNCOMPRESSED_BYTES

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
                // foliate-js builds 32 entries from offset2 and prepends null: codelen 1 -> +0.
                for (i in 1..32) {
                    mincode[i] = u32(huffRecord, (offset2 + (i - 1) * 8L).toInt())
                    maxcode[i] = u32(huffRecord, (offset2 + (i - 1) * 8L + 4L).toInt())
                }
            }

            fun decode(data: ByteArray): ByteArray = expand(data, 0, mutableSetOf())

            private fun expand(data: ByteArray, depth: Int, visiting: MutableSet<Int>): ByteArray {
                if (depth > MAX_HUFF_RECURSION_DEPTH) {
                    fail("HUFF/CDIC recursion depth exceeded")
                }
                val out = ByteArrayOutputStream()
                var bitPos = 0L
                val totalBits = data.size.toLong() * 8L
                while (bitPos < totalBits) {
                    val window = peek32(data, bitPos)
                    val entry = dict1[((window ushr 24) and 0xFFL).toInt()]
                    val isTerminalEntry = (entry and 0x80) != 0
                    var codeLength = entry and 0x1F
                    var maxCode = ((entry ushr 8) and 0xFFFFFF).toLong()
                    if (codeLength <= 0 || codeLength > 32) break
                    if (!isTerminalEntry) {
                        while (codeLength < 32 && codeAt(window, codeLength) < mincode[codeLength]) {
                            codeLength++
                        }
                        if (codeLength > 32) break
                        maxCode = maxcode[codeLength]
                    }
                    val shift = 32 - codeLength
                    val phraseIndex = maxCode - ((window and 0xFFFFFFFFL) ushr shift)
                    bitPos += codeLength.toLong()
                    if (bitPos > totalBits) break
                    if (phraseIndex < 0L || phraseIndex >= phrases.size) break
                    val idx = phraseIndex.toInt()
                    val phrase = phrases[idx]
                    val bytesOut = if (terminal[idx]) {
                        phrase
                    } else {
                        if (!visiting.add(idx)) {
                            fail("HUFF/CDIC cyclic phrase reference at $idx")
                        }
                        try {
                            val expanded = expand(phrase, depth + 1, visiting)
                            phrases[idx] = expanded
                            terminal[idx] = true
                            expanded
                        } finally {
                            visiting.remove(idx)
                        }
                    }
                    expansionBudget -= bytesOut.size.toLong()
                    if (expansionBudget < 0L) fail("MOBI text exceeds size limit")
                    out.write(bytesOut)
                    if (out.size().toLong() > MAX_MOBI_UNCOMPRESSED_BYTES) {
                        fail("MOBI text exceeds size limit")
                    }
                }
                return out.toByteArray()
            }

            private fun codeAt(window: Long, len: Int): Long =
                if (len >= 32) (window and 0xFFFFFFFFL) else (window and 0xFFFFFFFFL) ushr (32 - len)

            private fun peek32(data: ByteArray, bitPos: Long): Long {
                val start = (bitPos ushr 3).toInt()
                val end = ((bitPos + 32L) ushr 3).toInt()
                var value = 0L
                for (i in start..end) {
                    value = (value shl 8) or (if (i in data.indices) (data[i].toLong() and 0xFF) else 0L)
                }
                val shift = 8 - ((bitPos + 32L) and 7L).toInt()
                return (value ushr shift) and 0xFFFFFFFFL
            }
        }

        private data class LoadedImage(val bytes: ByteArray, val rel: String, val formatExt: String)

        private fun loadImages(
            rootResourceStart: Long,
            textBytes: ByteArray,
            charset: Charset,
        ): Map<Int, LoadedImage> {
            if (rootResourceStart == NONE_OFFSET) return emptyMap()
            val html = String(textBytes, charset)
            val wanted = linkedSetOf<Int>()
            for (match in RECINDEX_ATTR_RE.findAll(html)) {
                match.groupValues[1].toIntOrNull()?.let { wanted += it - 1 }
            }
            for (match in KINDLE_EMBED_RE.findAll(html)) {
                parseBase32(match.groupValues[1])?.let { wanted += it - 1 }
            }
            val images = LinkedHashMap<Int, LoadedImage>()
            var totalBytes = 0L
            for (resIdx in wanted) {
                if (resIdx < 0 || images.size >= MAX_IMAGE_COUNT) continue
                val recIdx = rootResourceStart + resIdx.toLong()
                if (recIdx < 0L || recIdx > Int.MAX_VALUE) continue
                val rec = record(recIdx.toInt()) ?: continue
                if (rec.size.toLong() > MAX_SINGLE_IMAGE_BYTES) continue
                if (rec.size >= 4) {
                    val magic = String(rec, 0, 4, Charsets.US_ASCII)
                    if (magic == "FONT" || magic == "VIDE" || magic == "AUDI") continue
                }
                val inspected = ImageHeaderInspector.inspect(rec) ?: continue
                if (totalBytes + rec.size > MAX_TOTAL_IMAGE_BYTES) break
                totalBytes += rec.size
                images[resIdx] = LoadedImage(rec, imageRel(resIdx, inspected.format.extension), inspected.format.extension)
            }
            return images
        }

        private fun loadCover(rootResourceStart: Long, exth: ExthData): ExtractedCover? {
            if (rootResourceStart == NONE_OFFSET) return null
            val offset = when {
                exth.coverOffset != NONE_OFFSET -> exth.coverOffset
                exth.thumbnailOffset != NONE_OFFSET -> exth.thumbnailOffset
                else -> return null
            }
            val recIdx = rootResourceStart + offset
            if (recIdx < 0L || recIdx > Int.MAX_VALUE) return null
            val rec = record(recIdx.toInt()) ?: return null
            if (rec.size.toLong() > MAX_SINGLE_IMAGE_BYTES) return null
            val inspected = ImageHeaderInspector.inspect(rec) ?: return null
            return ExtractedCover(rec, inspected.format.extension, inspected.width, inspected.height)
        }

        private data class RawSection(
            val html: String,
            val start: Int,
            val end: Int,
            val tocLabel: String = "",
        )

        private data class SectionLayout(
            val sections: List<RawSection>,
            val fragSectionIndex: Map<Int, Int>,
        )

        private fun buildSections(
            base: Int,
            palm: PalmDocHeader,
            mobi: MobiHeader,
            textBytes: ByteArray,
            charset: Charset,
        ): List<RawSection> {
            if (mobi.version >= 8) {
                val kf8 = try {
                    buildKf8Sections(base, mobi, textBytes, charset)
                } catch (ex: AppFailureException) {
                    throw ex
                } catch (_: Exception) {
                    null
                }
                if (kf8 != null && kf8.sections.isNotEmpty()) return kf8.sections
            }
            return buildMobi6Sections(mobi, textBytes, charset)
        }

        private fun buildMobi6Sections(
            mobi: MobiHeader,
            textBytes: ByteArray,
            charset: Charset,
        ): List<RawSection> {
            val fallbackHtml = String(textBytes, charset)
            return runCatching { buildMobi6SectionsWithAnchors(textBytes, charset) }.getOrElse {
                listOf(RawSection(fallbackHtml, 0, textBytes.size))
            }.ifEmpty { listOf(RawSection(fallbackHtml, 0, textBytes.size)) }
        }

        private fun buildMobi6SectionsWithAnchors(textBytes: ByteArray, charset: Charset): List<RawSection> {
            // Map bytes 1:1 to Latin-1 chars so ASCII tag offsets match raw MOBI byte offsets (filepos).
            val byteMapped = String(textBytes, Charsets.ISO_8859_1)
            val byteLen = textBytes.size
            val breaks = PAGEBREAK_RE.findAll(byteMapped).map { it.range.first }.toList()
            val ranges: List<IntRange> = if (breaks.isNotEmpty()) {
                splitByteRanges(breaks, byteLen)
            } else {
                val headingRegex = if (H1_RE.findAll(byteMapped).count() >= 2) H1_RE else H2_RE
                val headingMatches = headingRegex.findAll(byteMapped).toList()
                if (headingMatches.size >= 2) {
                    splitByteRanges(headingMatches.map { it.range.first }, byteLen)
                } else {
                    val decodedHtml = String(textBytes, charset)
                    val chapterMatches = CHAPTER_LINE_RE.findAll(decodedHtml).toList()
                    if (chapterMatches.size >= 2) {
                        val charSplits = chapterMatches.map { match ->
                            if (match.value.startsWith(">")) {
                                val gtPos = match.range.first
                                val ltPos = decodedHtml.lastIndexOf('<', gtPos)
                                val tagInner = if (ltPos >= 0) {
                                    decodedHtml.substring(ltPos + 1, gtPos).trimStart().lowercase()
                                } else {
                                    ""
                                }
                                if (ltPos >= 0 &&
                                    (tagInner == "p" || tagInner.startsWith("p ") ||
                                        tagInner == "div" || tagInner.startsWith("div "))
                                ) {
                                    ltPos
                                } else {
                                    gtPos + 1
                                }
                            } else {
                                match.range.first
                            }
                        }
                        val byteSplits = charOffsetsToByteOffsets(textBytes, charset, charSplits)
                        splitByteRanges(byteSplits, byteLen)
                    } else {
                        listOf(0 until byteLen)
                    }
                }
            }

            var sections = if (ranges.size > 1) {
                injectFileposAnchors(textBytes, byteMapped, ranges, charset)
            } else {
                ranges.map { r ->
                    RawSection(String(textBytes, r.first, r.last - r.first + 1, charset), r.first, r.last + 1)
                }
            }
            val labels = mobi6TocLabels(byteMapped, sections)
            if (labels.isNotEmpty()) {
                sections = sections.mapIndexed { index, section ->
                    section.copy(tocLabel = labels[index].orEmpty())
                }
            }
            return sections.filter { PLAIN_TEXT_RE.containsMatchIn(it.html) || IMG_TAG_RE.containsMatchIn(it.html) }
        }

        private fun splitByteRanges(splitPoints: List<Int>, totalLength: Int): List<IntRange> {
            val starts = mutableListOf(0)
            starts += splitPoints.filter { it in 1 until totalLength }
            val distinctStarts = starts.distinct().sorted()
            val result = mutableListOf<IntRange>()
            for ((index, start) in distinctStarts.withIndex()) {
                val end = distinctStarts.getOrNull(index + 1) ?: totalLength
                if (end > start) result += start until end
            }
            return result
        }

        private fun charOffsetsToByteOffsets(
            textBytes: ByteArray,
            charset: Charset,
            charOffsets: List<Int>,
        ): List<Int> {
            if (charset != Charsets.UTF_8) {
                return charOffsets.map { it.coerceIn(0, textBytes.size) }
            }
            val sorted = charOffsets.distinct().sorted()
            val map = HashMap<Int, Int>(sorted.size)
            var targetIdx = 0
            var bytePos = 0
            var charPos = 0
            while (targetIdx < sorted.size && bytePos < textBytes.size) {
                while (targetIdx < sorted.size && sorted[targetIdx] <= charPos) {
                    map[sorted[targetIdx]] = bytePos
                    targetIdx++
                }
                if (targetIdx >= sorted.size) break
                val b = textBytes[bytePos].toInt() and 0xFF
                val seqLen: Int
                val utf16Units: Int
                when {
                    b < 0x80 -> {
                        seqLen = 1
                        utf16Units = 1
                    }
                    (b and 0xE0) == 0xC0 && bytePos + 1 < textBytes.size && (textBytes[bytePos + 1].toInt() and 0xC0) == 0x80 -> {
                        seqLen = 2
                        utf16Units = 1
                    }
                    (b and 0xF0) == 0xE0 && bytePos + 2 < textBytes.size &&
                        (textBytes[bytePos + 1].toInt() and 0xC0) == 0x80 &&
                        (textBytes[bytePos + 2].toInt() and 0xC0) == 0x80 -> {
                        seqLen = 3
                        utf16Units = 1
                    }
                    (b and 0xF8) == 0xF0 && bytePos + 3 < textBytes.size &&
                        (textBytes[bytePos + 1].toInt() and 0xC0) == 0x80 &&
                        (textBytes[bytePos + 2].toInt() and 0xC0) == 0x80 &&
                        (textBytes[bytePos + 3].toInt() and 0xC0) == 0x80 -> {
                        seqLen = 4
                        utf16Units = 2
                    }
                    else -> {
                        seqLen = 1
                        utf16Units = 1
                    }
                }
                bytePos += seqLen
                charPos += utf16Units
            }
            while (targetIdx < sorted.size) {
                map[sorted[targetIdx]] = textBytes.size
                targetIdx++
            }
            return charOffsets.map { map[it] ?: textBytes.size }
        }

        private fun injectFileposAnchors(
            textBytes: ByteArray,
            byteMapped: String,
            ranges: List<IntRange>,
            charset: Charset,
        ): List<RawSection> {
            val anchors = FILEPOS_NUMBER_RE.findAll(byteMapped).toList()
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .distinct()
                .sorted()
            if (anchors.isEmpty()) {
                return ranges.map { r ->
                    RawSection(String(textBytes, r.first, r.last - r.first + 1, charset), r.first, r.last + 1)
                }
            }
            return ranges.map { range ->
                val start = range.first
                val end = range.last + 1
                val local = anchors.filter { it in start until end }
                if (local.isEmpty()) {
                    RawSection(String(textBytes, start, end - start, charset), start, end)
                } else {
                    val out = ByteArrayOutputStream((end - start) + local.size * 32)
                    var cursor = start
                    for (filepos in local) {
                        if (filepos < cursor || filepos > end) continue
                        if (charset == Charsets.UTF_8 && filepos in 1 until textBytes.size &&
                            (textBytes[filepos].toInt() and 0xC0) == 0x80
                        ) {
                            continue
                        }
                        if (filepos > cursor) {
                            out.write(textBytes, cursor, filepos - cursor)
                        }
                        val marker = "<a id=\"filepos$filepos\"></a>".toByteArray(charset)
                        out.write(marker)
                        cursor = filepos
                    }
                    if (cursor < end) {
                        out.write(textBytes, cursor, end - cursor)
                    }
                    RawSection(String(out.toByteArray(), charset), start, end)
                }
            }
        }

        private fun mobi6TocLabels(byteMapped: String, sections: List<RawSection>): Map<Int, String> {
            val guidePos = findGuideTocFilepos(byteMapped) ?: return emptyMap()
            val tocSectionIndex = sections.indexOfFirst { guidePos >= it.start && guidePos < it.end }
            if (tocSectionIndex < 0) return emptyMap()
            val labels = LinkedHashMap<Int, String>()
            for (match in TOC_ANCHOR_RE.findAll(sections[tocSectionIndex].html)) {
                val filepos = match.groupValues[1].toIntOrNull() ?: continue
                val label = TextSanitizer.cleanInline(stripTags(match.groupValues[2])).trim()
                if (label.isBlank()) continue
                val index = sections.indexOfFirst { filepos >= it.start && filepos < it.end }
                if (index >= 0 && !labels.containsKey(index)) labels[index] = label
            }
            return labels
        }

        private fun findGuideTocFilepos(byteMapped: String): Int? {
            for (match in REFERENCE_TAG_RE.findAll(byteMapped)) {
                val tag = match.value
                if (!GUIDE_TYPE_TOC_RE.containsMatchIn(tag)) continue
                val pos = GUIDE_FILEPOS_ATTR_RE.find(tag)?.groupValues?.get(1)?.toIntOrNull()
                if (pos != null) return pos
            }
            return null
        }

        private fun buildKf8Sections(
            base: Int,
            mobi: MobiHeader,
            textBytes: ByteArray,
            charset: Charset,
        ): SectionLayout? {
            if (mobi.skel == NONE_OFFSET || mobi.frag == NONE_OFFSET) return null
            val skelIndex = base.toLong() + mobi.skel
            val fragIndex = base.toLong() + mobi.frag
            if (skelIndex > Int.MAX_VALUE || fragIndex > Int.MAX_VALUE) return null
            val skelTable = parseIndx(skelIndex.toInt()) ?: return null
            val fragTable = parseIndx(fragIndex.toInt()) ?: return null
            val skels = skelTable.entries.mapNotNull { entry ->
                val numFrag = entry.tags[1]?.firstOrNull()?.toInt() ?: return@mapNotNull null
                val offset = entry.tags[6]?.getOrNull(0)?.toInt() ?: return@mapNotNull null
                val length = entry.tags[6]?.getOrNull(1)?.toInt() ?: return@mapNotNull null
                SkelEntry(entry.name, numFrag, offset, length)
            }
            val frags = fragTable.entries.mapNotNull { entry ->
                val insertOffset = entry.name.trim().toIntOrNull() ?: return@mapNotNull null
                val index = entry.tags[4]?.firstOrNull()?.toInt() ?: return@mapNotNull null
                val offset = entry.tags[6]?.getOrNull(0)?.toInt() ?: return@mapNotNull null
                val length = entry.tags[6]?.getOrNull(1)?.toInt() ?: return@mapNotNull null
                FragEntry(insertOffset, index, offset, length)
            }
            if (skels.isEmpty()) return null

            var fragCursor = 0
            var totalKf8Bytes = 0L
            val sections = mutableListOf<RawSection>()
            val fragSection = LinkedHashMap<Int, Int>()
            for (skel in skels) {
                val from = fragCursor.coerceAtMost(frags.size)
                val to = (fragCursor + skel.numFrag).coerceAtMost(frags.size)
                val myFrags = if (to > from) frags.subList(from, to) else emptyList()
                fragCursor += skel.numFrag
                if (myFrags.isEmpty()) continue
                val headEnd = skel.offset.toLong() + skel.length.toLong()
                if (skel.offset < 0 || skel.length < 0 || headEnd > textBytes.size.toLong()) return null
                if (skel.length.toLong() > MAX_MOBI_UNCOMPRESSED_BYTES) fail("MOBI text exceeds size limit")
                var assembled = textBytes.copyOfRange(skel.offset, headEnd.toInt())
                var assembledStart = skel.offset
                for (frag in myFrags) {
                    val insert = frag.insertOffset - assembledStart
                    val fragStart = skel.offset.toLong() + skel.length.toLong() + frag.offset.toLong()
                    val fragEnd = fragStart + frag.length.toLong()
                    if (insert < 0 || insert > assembled.size || fragStart < 0L || fragEnd > textBytes.size.toLong()) return null
                    val fragBytes = textBytes.copyOfRange(fragStart.toInt(), fragEnd.toInt())
                    val nextSize = assembled.size.toLong() + fragBytes.size.toLong()
                    if (nextSize > MAX_MOBI_UNCOMPRESSED_BYTES || totalKf8Bytes + nextSize > MAX_MOBI_UNCOMPRESSED_BYTES) {
                        fail("MOBI text exceeds size limit")
                    }
                    val merged = ByteArray(nextSize.toInt())
                    System.arraycopy(assembled, 0, merged, 0, insert)
                    System.arraycopy(fragBytes, 0, merged, insert, fragBytes.size)
                    System.arraycopy(assembled, insert, merged, insert + fragBytes.size, assembled.size - insert)
                    assembled = merged
                    assembledStart = minOf(assembledStart, frag.insertOffset)
                }
                totalKf8Bytes += assembled.size.toLong()
                val sectionIndex = sections.size
                for (frag in myFrags) fragSection.putIfAbsent(frag.index, sectionIndex)
                sections += RawSection(String(assembled, charset), 0, assembled.size)
                if (sections.size > MAX_IMAGE_COUNT) break
            }
            if (sections.isEmpty()) return null

            val labels = kf8TocLabels(base, mobi, fragSection)
            return SectionLayout(
                sections = sections.mapIndexed { index, section ->
                    section.copy(tocLabel = labels[index].orEmpty())
                },
                fragSectionIndex = fragSection,
            )
        }

        private fun kf8TocLabels(base: Int, mobi: MobiHeader, fragSection: Map<Int, Int>): Map<Int, String> {
            if (mobi.indx == NONE_OFFSET) return emptyMap()
            val indxIndex = base.toLong() + mobi.indx
            if (indxIndex > Int.MAX_VALUE) return emptyMap()
            val table = runCatching { parseIndx(indxIndex.toInt()) }.getOrNull() ?: return emptyMap()
            val labels = LinkedHashMap<Int, String>()
            for (entry in table.entries) {
                val labelKey = entry.tags[3]?.firstOrNull() ?: continue
                val label = table.cncx[labelKey].orEmpty().trim()
                if (label.isBlank()) continue
                val fid = entry.tags[6]?.getOrNull(0)?.toInt() ?: continue
                val sectionIndex = fragSection[fid] ?: continue
                labels.putIfAbsent(sectionIndex, label)
            }
            return labels
        }

        private data class SkelEntry(val name: String, val numFrag: Int, val offset: Int, val length: Int)
        private data class FragEntry(val insertOffset: Int, val index: Int, val offset: Int, val length: Int)

        private fun normalizeSectionHtml(html: String, imageRels: Map<Int, String>): String {
            var text = html
            text = MBP_TAG_RE.replace(text, "")
            text = FILEPOS_ATTR_RE.replace(text) { match ->
                "<a" + match.groupValues[1] + match.groupValues[2] + ">"
            }
            text = IMG_TAG_RE.replace(text) { match ->
                val tag = match.value
                val recIndex = RECINDEX_ATTR_RE.find(tag)?.groupValues?.get(1)?.toIntOrNull()
                val embedMatch = KINDLE_EMBED_SRC_ATTR_RE.find(tag)
                val embedToken = embedMatch?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
                val embedIndex = embedToken?.let { parseBase32(it) }
                val resIdx = when {
                    recIndex != null -> recIndex - 1
                    embedIndex != null -> embedIndex - 1
                    else -> null
                }
                val rel = resIdx?.let { imageRels[it] }
                if (rel == null) "" else "<img src=\"$rel\" alt=\"\"/>"
            }
            text = KINDLE_EMBED_SRC_ATTR_RE.replace(text) { match ->
                val embedToken = match.groupValues[1].ifEmpty { match.groupValues[2] }
                val resIdx = parseBase32(embedToken)?.minus(1)
                val rel = resIdx?.let { imageRels[it] }
                if (rel == null) match.value else "src=\"$rel\""
            }
            text = HEAD_BLOCK_RE.replace(text, "")
            text = DOCUMENT_TAG_RE.replace(text, "")
            text = decodeHtmlEntities(text)
            text = escapeLooseAmpersands(text)
            text = TABLE_STRUCT_TAG_RE.replace(text, "")
            text = BLOCK_CONTAINER_OPEN_RE.replace(text, "<p>")
            text = BLOCK_CONTAINER_CLOSE_RE.replace(text, "</p>")
            text = BR_TAG_RE.replace(text, "<br/>")
            text = VOID_TAG_RE.replace(text) { match ->
                val tag = match.value.trimEnd('>').trimEnd()
                if (tag.endsWith("/")) match.value else "$tag/>"
            }
            if (!BLOCK_TAG_RE.containsMatchIn(text)) {
                val plain = text.replace("\r\n", "\n").trim()
                if (plain.isNotEmpty()) {
                    text = plain.split(BLANK_LINE_RE).joinToString("") { para ->
                        "<p>" + para.trim().replace("\n", "<br/>") + "</p>"
                    }
                }
            }
            text = balanceParagraphs(text)
            return "<html><body>$text</body></html>"
        }

        private fun decodeHtmlEntities(text: String): String {
            var out = text
            for ((entity, replacement) in NAMED_ENTITIES) {
                out = out.replace(entity, replacement, ignoreCase = true)
            }
            out = NUMERIC_ENTITY_RE.replace(out) { match ->
                val raw = match.groupValues[1]
                val code = when {
                    raw.startsWith("x") || raw.startsWith("X") -> raw.substring(1).toIntOrNull(16)
                    else -> raw.toIntOrNull()
                }
                if (code == null || code <= 0 || code > 0x10FFFF || code in ENTITY_FORBIDDEN_CODES) {
                    match.value
                } else {
                    String(Character.toChars(code))
                }
            }
            return out
        }

        private fun escapeLooseAmpersands(text: String): String =
            LOOSE_AMP_RE.replace(text, "&amp;")

        private fun balanceParagraphs(html: String): String {
            val out = StringBuilder(html.length + 16)
            var depth = 0
            var listDepth = 0
            var headingDepth = 0
            var cursor = 0
            for (match in ANY_TAG_RE.findAll(html)) {
                val between = html.substring(cursor, match.range.first)
                appendText(out, between, depth, listDepth, headingDepth)
                cursor = match.range.last + 1
                val tag = quoteTagAttributes(match.value)
                val lower = tag.lowercase()
                when {
                    lower.startsWith("<p") && !lower.startsWith("<pre") && !lower.startsWith("<param") -> {
                        if (depth == 0) {
                            out.append("<p>")
                            depth = 1
                        }
                    }
                    lower == "</p>" -> {
                        if (depth > 0) {
                            out.append("</p>")
                            depth = 0
                        }
                    }
                    HEADING_OPEN_RE.matchesAt(lower, 0) -> {
                        if (depth > 0) {
                            out.append("</p>")
                            depth = 0
                        }
                        headingDepth++
                        out.append(tag)
                    }
                    HEADING_CLOSE_RE.matchesAt(lower, 0) -> {
                        if (headingDepth > 0) headingDepth--
                        out.append(tag)
                    }
                    lower.startsWith("<ul") || lower.startsWith("<ol") -> {
                        if (depth > 0) {
                            out.append("</p>")
                            depth = 0
                        }
                        listDepth++
                        out.append(tag)
                    }
                    lower.startsWith("</ul") || lower.startsWith("</ol") -> {
                        if (listDepth > 0) listDepth--
                        out.append(tag)
                    }
                    else -> out.append(tag)
                }
            }
            appendText(out, html.substring(cursor.coerceAtMost(html.length)), depth, listDepth, headingDepth)
            if (depth > 0) out.append("</p>")
            return out.toString()
        }

        private fun appendText(out: StringBuilder, text: String, depth: Int, listDepth: Int, headingDepth: Int = 0) {
            if (text.isEmpty()) return
            if (depth > 0 || listDepth > 0 || headingDepth > 0 || text.isBlank()) {
                out.append(text)
            } else {
                out.append("<p>").append(text).append("</p>")
            }
        }

        private fun quoteTagAttributes(tag: String): String {
            if (tag.length < 3 || tag[0] != '<' || tag.startsWith("</") || tag.startsWith("<!") || tag.startsWith("<?")) {
                return tag
            }
            val out = StringBuilder(tag.length + 8)
            var i = 0
            out.append('<')
            i++
            while (i < tag.length && !tag[i].isWhitespace() && tag[i] != '/' && tag[i] != '>') {
                out.append(tag[i])
                i++
            }
            while (i < tag.length) {
                while (i < tag.length && tag[i].isWhitespace()) {
                    out.append(tag[i])
                    i++
                }
                if (i >= tag.length) break
                val ch = tag[i]
                if (ch == '>' || ch == '/') {
                    out.append(tag, i, tag.length)
                    break
                }
                val nameStart = i
                while (i < tag.length && !tag[i].isWhitespace() && tag[i] != '=' && tag[i] != '/' && tag[i] != '>') {
                    i++
                }
                out.append(tag, nameStart, i)
                var eqProbe = i
                while (eqProbe < tag.length && tag[eqProbe].isWhitespace()) eqProbe++
                if (eqProbe < tag.length && tag[eqProbe] == '=') {
                    out.append('=')
                    i = eqProbe + 1
                    while (i < tag.length && tag[i].isWhitespace()) i++
                    if (i < tag.length && (tag[i] == '"' || tag[i] == '\'')) {
                        val quote = tag[i]
                        val valStart = i
                        i++
                        while (i < tag.length && tag[i] != quote) i++
                        if (i < tag.length) i++
                        out.append(tag, valStart, i)
                    } else {
                        val valStart = i
                        while (i < tag.length &&
                            !tag[i].isWhitespace() &&
                            tag[i] != '>' &&
                            !(tag[i] == '/' && i + 1 < tag.length && tag[i + 1] == '>')
                        ) {
                            i++
                        }
                        out.append('"').append(tag, valStart, i).append('"')
                    }
                }
            }
            return out.toString()
        }

        private fun buildChapters(
            sections: List<RawSection>,
            bookTitle: String,
            charset: Charset,
            imageRels: Map<Int, String>,
        ): List<RoleAndSplit.RawChapterCandidate> {
            val chapters = mutableListOf<RoleAndSplit.RawChapterCandidate>()
            var ordinal = 0
            for ((index, section) in sections.withIndex()) {
                val withImages = normalizeSectionHtml(section.html, imageRels)
                val extraction = runCatching {
                    LocalBookInspector.extractBlocksFromXhtmlForMobi(withImages, "ch_${index + 1}.xhtml")
                }.getOrNull() ?: continue
                val rawBlocks = extraction.blocks.filter { it.kind != MarkdownBlockKind.HR }
                if (rawBlocks.isEmpty()) continue
                val idMap = LinkedHashMap<String, String>()
                val blocks = RoleAndSplit.renumberBlocks(rawBlocks) { oldId, newId -> idMap[oldId] = newId }
                val htmlIds = LinkedHashMap<String, Set<String>>()
                for ((blockIdx, ids) in extraction.blockIndexToHtmlIds) {
                    val oldId = "B" + (blockIdx + 1).toString().padStart(2, '0')
                    val newId = idMap[oldId] ?: continue
                    htmlIds[newId] = ids
                }
                val plainChars = blocks.sumOf { TextSanitizer.nonSpaceCount(it.cleanText) }
                val hasImage = blocks.any { it.kind == MarkdownBlockKind.IMAGE }
                if (plainChars == 0 && !hasImage) continue
                val heading = extraction.title?.trim().orEmpty()
                val title = heading.ifBlank {
                    section.tocLabel.ifBlank {
                        if (sections.size == 1) bookTitle else "第 ${index + 1} 节"
                    }
                }
                ordinal++
                val n = ordinal.toString().padStart(2, '0')
                val plainText = blocks.joinToString("\n\n") { it.cleanText }
                val role = RoleAndSplit.classifyChapterRole(
                    title = title,
                    body = plainText,
                    fileName = "section_$n.html",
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
                    blockIdToHtmlIds = htmlIds,
                )
            }
            return chapters
        }

        private data class IndxEntry(val name: String, val tags: Map<Int, LongArray>)
        private data class IndxTable(val entries: List<IndxEntry>, val cncx: Map<Long, String>)

        private data class PendingControl(
            val tag: Int,
            val valueCount: Int?,
            val byteLength: Long?,
            val numValues: Int,
        )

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
            val tagxLength = u32(first, tagxStart + 4)
            val numControlBytes = u32(first, tagxStart + 8).toInt()
            if (tagxLength < 12L || tagxStart + tagxLength > first.size.toLong()) return null
            if (numControlBytes <= 0 || numControlBytes > 16) return null
            val tagxCount = ((tagxLength - 12L) / 4L).toInt()
            if (tagxCount <= 0 || tagxCount > 1024) return null
            val controls = ArrayList<IntArray>(tagxCount)
            for (i in 0 until tagxCount) {
                val base = tagxStart + 12 + i * 4
                if (base + 4 > first.size) return null
                controls += intArrayOf(
                    first[base].toInt() and 0xFF,
                    first[base + 1].toInt() and 0xFF,
                    first[base + 2].toInt() and 0xFF,
                    first[base + 3].toInt() and 0xFF,
                )
            }

            val charset = if (encoding == 1252) Charset.forName("windows-1252") else Charsets.UTF_8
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
                    var endFlagIndex = 0
                    val pending = ArrayList<PendingControl>(controls.size)
                    var invalid = false
                    for (control in controls) {
                        val tag = control[0]
                        val count = control[1]
                        val mask = control[2]
                        val endFlag = control[3]
                        if ((endFlag and 1) != 0) {
                            endFlagIndex++
                            continue
                        }
                        val ctrlIndex = controlStart + endFlagIndex
                        if (ctrlIndex >= rec.size) {
                            invalid = true
                            break
                        }
                        val ctrl = rec[ctrlIndex].toInt() and mask
                        if (ctrl == mask) {
                            if (Integer.bitCount(mask) > 1) {
                                val read = readVarint(rec, valuePos)
                                if (read == null) {
                                    invalid = true
                                    break
                                }
                                valuePos += read.second
                                pending += PendingControl(tag, valueCount = null, byteLength = read.first, numValues = count)
                            } else {
                                pending += PendingControl(tag, valueCount = 1, byteLength = null, numValues = count)
                            }
                        } else {
                            val shift = Integer.numberOfTrailingZeros(mask)
                            val valueCount = ctrl ushr shift
                            pending += PendingControl(tag, valueCount = valueCount, byteLength = null, numValues = count)
                        }
                    }
                    if (invalid) continue
                    val tags = LinkedHashMap<Int, LongArray>()
                    for (item in pending) {
                        val values = ArrayList<Long>()
                        if (item.valueCount != null) {
                            val total = item.valueCount * item.numValues
                            for (vIdx in 0 until total) {
                                val read = readVarint(rec, valuePos) ?: break
                                valuePos += read.second
                                values += read.first
                            }
                        } else if (item.byteLength != null) {
                            var consumed = 0L
                            while (consumed < item.byteLength) {
                                val read = readVarint(rec, valuePos) ?: break
                                valuePos += read.second
                                values += read.first
                                consumed += read.second.toLong()
                            }
                        }
                        tags[item.tag] = values.toLongArray()
                    }
                    entries += IndxEntry(name, tags)
                }
            }
            return IndxTable(entries, cncx)
        }

        private fun readVarint(src: ByteArray, start: Int): Pair<Long, Int>? {
            if (start < 0 || start >= src.size) return null
            var value = 0L
            var length = 0
            val end = minOf(src.size, start + VARINT_MAX_BYTES)
            var pos = start
            while (pos < end) {
                val b = src[pos].toInt() and 0xFF
                value = (value shl 7) or (b and 0x7F).toLong()
                length++
                pos++
                if ((b and 0x80) != 0) return value to length
            }
            return if (length > 0) value to length else null
        }
    }

    private fun imageRel(resIdx: Int, ext: String): String = "images/mobi_$resIdx.$ext"

    private fun safeStem(title: String): String = title
        .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
        .trim('_')
        .ifBlank { "chapter" }
        .take(48)

    private fun stripTags(raw: String): String = raw.replace(Regex("<[^>]+>"), " ")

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

    private const val VARINT_MAX_BYTES = 4

    private val PAGEBREAK_RE = Regex("<\\s*(?:mbp:)?pagebreak[^>]*>", RegexOption.IGNORE_CASE)
    private val MBP_TAG_RE = Regex("</?mbp:[^>]*>", RegexOption.IGNORE_CASE)
    private val FILEPOS_ATTR_RE = Regex("<a\\b([^>]*?)\\sfilepos\\s*=\\s*[\"']?[^\"'\\s>]*[\"']?([^>]*)>", RegexOption.IGNORE_CASE)
    private val FILEPOS_NUMBER_RE = Regex("<[^<>]+filepos\\s*=\\s*[\"']?(\\d+)[^<>]*>", RegexOption.IGNORE_CASE)
    private val REFERENCE_TAG_RE = Regex("<reference\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val GUIDE_TYPE_TOC_RE = Regex("\\btype\\s*=\\s*[\"'][^\"']*toc[^\"']*[\"']", RegexOption.IGNORE_CASE)
    private val GUIDE_FILEPOS_ATTR_RE = Regex("\\bfilepos\\s*=\\s*[\"']?(\\d+)", RegexOption.IGNORE_CASE)
    private val TOC_ANCHOR_RE = Regex("<a\\b[^>]*filepos\\s*=\\s*[\"']?(\\d+)[\"']?[^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IMG_TAG_RE = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val RECINDEX_ATTR_RE = Regex("\\brecindex\\s*=\\s*[\"']?(\\d+)", RegexOption.IGNORE_CASE)
    private val KINDLE_EMBED_SRC_ATTR_RE = Regex(
        "src\\s*=\\s*(?:[\"']kindle:embed:([0-9A-Va-v]+)[^\"']*[\"']|kindle:embed:([0-9A-Va-v]+)[^\\s/>]*)",
        RegexOption.IGNORE_CASE,
    )
    private val KINDLE_EMBED_RE = Regex("kindle:embed:([0-9A-Va-v]+)", RegexOption.IGNORE_CASE)
    private val BLOCK_TAG_RE = Regex("<(?:p|h[1-6]|li|ul|ol|blockquote|pre|table|br)\\b", RegexOption.IGNORE_CASE)
    private val TABLE_STRUCT_TAG_RE = Regex("</?(?:tbody|thead|tfoot|caption|colgroup|col)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val BLOCK_CONTAINER_OPEN_RE = Regex("<(?:div|td|th|tr|table|section|article|center|body)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val BLOCK_CONTAINER_CLOSE_RE = Regex("</(?:div|td|th|tr|table|section|article|center|body)>", RegexOption.IGNORE_CASE)
    private val BR_TAG_RE = Regex("<br\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val BLANK_LINE_RE = Regex("\\n\\s*\\n")
    private val DOCUMENT_TAG_RE = Regex("</?(?:html|body)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val HEAD_BLOCK_RE = Regex("<head\\b[^>]*>.*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val VOID_TAG_RE = Regex("<(?:br|hr|img|wbr|area|base|col|embed|input|link|meta|param|source|track)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ANY_TAG_RE = Regex("<[^>]+>")
    private val HEADING_OPEN_RE = Regex("<h[1-6]\\b", RegexOption.IGNORE_CASE)
    private val HEADING_CLOSE_RE = Regex("</h[1-6]\\b", RegexOption.IGNORE_CASE)
    private val NUMERIC_ENTITY_RE = Regex("&#(x?[0-9A-Fa-f]+);")
    private val LOOSE_AMP_RE = Regex("&(?!(?:amp|lt|gt|quot|apos|#\\d+|#x[0-9A-Fa-f]+);)")
    private val H1_RE = Regex("<h1[^>]*>", RegexOption.IGNORE_CASE)
    private val H2_RE = Regex("<h2[^>]*>", RegexOption.IGNORE_CASE)
    private val CHAPTER_LINE_RE = Regex(
        "(?m)(?:^|>)\\s*((?:第[零一二三四五六七八九十百千万两0-9]{1,8}[章节回卷部篇节集话]|Chapter\\s+\\d+|Part\\s+\\d+|Prologue|Epilogue|Preface|Appendix)[^<>]{0,40})(?=<|$)",
        RegexOption.IGNORE_CASE,
    )
    private val PLAIN_TEXT_RE = Regex("[\\p{L}\\p{N}]")
    private val ENTITY_FORBIDDEN_CODES = setOf(0x26, 0x3C, 0x3E)
    private val NAMED_ENTITIES = listOf(
        "&nbsp;" to "\u00A0",
        "&mdash;" to "\u2014",
        "&ndash;" to "\u2013",
        "&ldquo;" to "\u201C",
        "&rdquo;" to "\u201D",
        "&lsquo;" to "\u2018",
        "&rsquo;" to "\u2019",
        "&hellip;" to "\u2026",
        "&copy;" to "\u00A9",
        "&reg;" to "\u00AE",
        "&trade;" to "\u2122",
        "&middot;" to "\u00B7",
        "&bull;" to "\u2022",
    )
}
