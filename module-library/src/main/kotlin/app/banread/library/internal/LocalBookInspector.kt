package app.banread.library.internal

import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal enum class DetectedFormat {
    EPUB,
    MOBI,
    AZW3,
    PDF,
    TXT,
    MD,
    KFX_DRM,
    UNKNOWN,
}

internal object LocalBookInspector {

    private val OPAQUE_SAF_IDENTIFIER = Regex(
        "^(?:msf|raw|document|primary|home):.*$",
        RegexOption.IGNORE_CASE,
    )
    private val TEXT_EXTENSIONS = setOf("txt", "text", "md", "markdown")
    private val KFX_MAGIC = byteArrayOf(
        0xEA.toByte(),
        'D'.code.toByte(),
        'R'.code.toByte(),
        'M'.code.toByte(),
        'I'.code.toByte(),
        'O'.code.toByte(),
        'N'.code.toByte(),
        0xEE.toByte(),
    )
    private val PDF_MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)

    data class ExtractedEpubCover(
        val formatExt: String,
        val bytes: ByteArray,
        val width: Int,
        val height: Int,
    )

    data class ParsedEpubBook(
        val title: String,
        val author: String,
        val subjects: List<String>,
        val chapters: List<RoleAndSplit.RawChapterCandidate>,
        val blockIdToHtmlIds: Map<Int, Map<String, Set<String>>>,
        val images: Map<String, ByteArray>,
        val cover: ExtractedEpubCover? = null,
    )

    internal data class XhtmlExtractionResult(
        val title: String,
        val hasBodyHeading: Boolean,
        val blocks: List<ParsedBlock>,
        val blockIndexToHtmlIds: Map<Int, Set<String>>,
    )

    data class ParsedMobiResult(
        val formatName: String,
        val title: String,
        val author: String,
        val subjects: List<String>,
        val chapters: List<RoleAndSplit.RawChapterCandidate>,
        val images: Map<String, ByteArray> = emptyMap(),
        val cover: MobiBookParser.ExtractedCover? = null,
    )

    fun safeUnpackZip(
        zipFile: File,
        destRoot: File,
        maxEntries: Int = BookArchiveSupport.MAX_ZIP_ENTRIES,
        maxTotalUncompressedBytes: Long = BookArchiveSupport.MAX_ZIP_UNCOMPRESSED_BYTES,
        maxSingleEntryBytes: Long = BookArchiveSupport.MAX_ZIP_SINGLE_ENTRY_BYTES,
    ) = BookArchiveSupport.safeUnpackZip(
        zipFile = zipFile,
        destRoot = destRoot,
        maxEntries = maxEntries,
        maxTotalUncompressedBytes = maxTotalUncompressedBytes,
        maxSingleEntryBytes = maxSingleEntryBytes,
    )

    fun sniffFormat(file: File, displayName: String? = null, sourceUri: String? = null): DetectedFormat {
        val header = ByteArray(1024)
        val read = file.inputStream().use { it.read(header) }
        if (read <= 0) return DetectedFormat.UNKNOWN
        val slice = header.copyOf(read)
        val truncated = file.length() > slice.size.toLong()

        if (PdfMetadataProbe.containsBytes(slice, KFX_MAGIC, maxOffset = 64) ||
            (slice.size >= 4 && slice[0] == 'C'.code.toByte() && slice[1] == 'O'.code.toByte() && slice[2] == 'N'.code.toByte() && slice[3] == 'T'.code.toByte())
        ) {
            return DetectedFormat.KFX_DRM
        }

        if (PdfMetadataProbe.containsBytes(slice, PDF_MAGIC, maxOffset = 1024)) {
            return DetectedFormat.PDF
        }

        if (slice.size >= 4 && slice[0] == 'P'.code.toByte() && slice[1] == 'K'.code.toByte() &&
            ((slice[2] == 0x03.toByte() && slice[3] == 0x04.toByte()) || (slice[2] == 0x05.toByte() && slice[3] == 0x06.toByte()))
        ) {
            return DetectedFormat.EPUB
        }

        // PalmDB MOBI/AZW3: bytes 60..67 are type+creator ("BOOKMOBI" or "TEXtREAd")
        if (slice.size >= 68) {
            val pdbIdent = String(slice, 60, 8, Charsets.US_ASCII)
            if (pdbIdent == "BOOKMOBI" || pdbIdent == "TEXtREAd") {
                return DetectedFormat.MOBI
            }
        }

        // Opaque SAF URIs (content://.../msf%3A123) carry no usable extension in the path, so check
        // each candidate source independently and pick the first known text/markdown extension.
        val extension = sequenceOf(displayName, sourceUri, file.name)
            .mapNotNull { extensionOf(it) }
            .firstOrNull { it in TEXT_EXTENSIONS }
        val textual = extension != null
        if (textual) {
            if (file.length() <= 0L) return DetectedFormat.UNKNOWN
            if (file.length() > TextBookParser.MAX_TEXT_BOOK_BYTES) return DetectedFormat.UNKNOWN
            val bom = hasTextBom(slice)
            if (!bom && slice.any { it == 0.toByte() }) return DetectedFormat.UNKNOWN
            return if (extension == "md" || extension == "markdown") DetectedFormat.MD else DetectedFormat.TXT
        }

        if (file.length() in 1..TextBookParser.MAX_TEXT_BOOK_BYTES &&
            (hasTextBom(slice) || looksLikeUtf8Text(slice, truncated))
        ) {
            return DetectedFormat.TXT
        }

        return DetectedFormat.UNKNOWN
    }

    private fun looksLikeUtf8Text(slice: ByteArray, truncated: Boolean = false): Boolean {
        if (slice.any { it == 0.toByte() }) return false
        val effectiveEnd = if (truncated) trimTrailingIncompleteUtf8(slice) else slice.size
        if (effectiveEnd <= 0) return false
        val text = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(slice, 0, effectiveEnd))
                .toString()
        }.getOrNull() ?: return false
        return text.none { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' }
    }

    private fun trimTrailingIncompleteUtf8(slice: ByteArray): Int {
        var contCount = 0
        var idx = slice.size - 1
        while (idx >= 0 && contCount < 3 && (slice[idx].toInt() and 0xC0) == 0x80) {
            contCount++
            idx--
        }
        if (idx < 0) return slice.size
        val lead = slice[idx].toInt() and 0xFF
        val expectedLen = when {
            (lead and 0x80) == 0 -> 1
            (lead and 0xE0) == 0xC0 -> 2
            (lead and 0xF0) == 0xE0 -> 3
            (lead and 0xF8) == 0xF0 -> 4
            else -> return slice.size
        }
        val actualLen = contCount + 1
        return if (actualLen < expectedLen) idx else slice.size
    }

    fun cleanImportedBookTitle(raw: String?, fallback: String): String {
        val value = raw.orEmpty().trim()
        if (value.isEmpty()) return fallback
        val withoutQuery = value.substringBefore('?').substringBefore('#')
        var candidate = decodePercentOnly(withoutQuery).trim()
        if (candidate.contains("://") || candidate.contains('/') || candidate.contains('\\')) {
            candidate = candidate.substringAfterLast('/').substringAfterLast('\\')
        }
        if (OPAQUE_SAF_IDENTIFIER.matches(candidate)) return fallback
        val stripped = candidate
            .replace(Regex("(?i)\\.(epub|mobi|azw3|azw|pdf|txt|md|markdown|bcbook|zip)$"), "")
            .trim()
        if (stripped.isEmpty()) return fallback
        return stripped.ifBlank { fallback }
    }

    private fun extensionOf(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val decoded = decodePercentOnly(value.substringBefore('?').substringBefore('#'))
        val segment = decoded.substringAfterLast('/').substringAfterLast('\\')
        val dot = segment.lastIndexOf('.')
        if (dot < 0 || dot == segment.length - 1) return null
        val extension = segment.substring(dot + 1).lowercase()
        if (extension.length > 10 || extension.any { !it.isLetterOrDigit() }) return null
        return extension
    }

    private fun hasTextBom(slice: ByteArray): Boolean =
        slice.size >= 3 && slice[0] == 0xEF.toByte() && slice[1] == 0xBB.toByte() && slice[2] == 0xBF.toByte() ||
            slice.size >= 2 && (slice[0] == 0xFF.toByte() && slice[1] == 0xFE.toByte() ||
                slice[0] == 0xFE.toByte() && slice[1] == 0xFF.toByte())

    fun parseEpub(
        epubFile: File,
        maxImageBytes: Long = BookArchiveSupport.MAX_EPUB_SINGLE_IMAGE_BYTES,
        maxTotalImageBytes: Long = BookArchiveSupport.MAX_EPUB_TOTAL_IMAGE_BYTES,
        maxImageCount: Int = BookArchiveSupport.MAX_EPUB_IMAGE_COUNT,
    ): ParsedEpubBook = EpubBookParser.parseEpub(
        epubFile = epubFile,
        maxImageBytes = maxImageBytes,
        maxTotalImageBytes = maxTotalImageBytes,
        maxImageCount = maxImageCount,
    )

    internal fun resolveSafeCoverZipPath(baseDir: String, rawHref: String): String? =
        BookArchiveSupport.resolveSafeCoverZipPath(baseDir, rawHref)

    internal fun extractBlocksFromXhtmlForMobi(xhtml: String, chapterPath: String): XhtmlExtractionResult =
        EpubBookParser.extractBlocksFromXhtmlForMobi(xhtml, chapterPath)

    fun inspectAndParseMobi(file: File): ParsedMobiResult {
        val parsed = MobiBookParser.parse(file)
        return ParsedMobiResult(
            formatName = parsed.formatName,
            title = parsed.title.ifBlank { cleanImportedBookTitle(file.nameWithoutExtension, "未命名图书") },
            author = parsed.author,
            subjects = parsed.subjects,
            chapters = parsed.chapters,
            images = parsed.images,
            cover = parsed.cover,
        )
    }

    fun inspectAndParseTextOrMarkdown(
        file: File,
        format: DetectedFormat,
        displayName: String,
    ): TextBookParser.ParsedTextBook = TextBookParser.parse(file, format, displayName)

    fun probeIsScannedPdf(pdfFile: File): Boolean = PdfMetadataProbe.probeIsScannedPdf(pdfFile)

    internal fun extractPdfInfoTitle(pdfFile: File): String? = PdfMetadataProbe.extractPdfInfoTitle(pdfFile)

    internal fun newSafeXmlParser(input: InputStream): XmlPullParser =
        BookArchiveSupport.newSafeXmlParser(input)
}
