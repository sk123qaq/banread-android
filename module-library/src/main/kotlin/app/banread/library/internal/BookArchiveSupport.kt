package app.banread.library.internal

import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

internal object BookArchiveSupport {

    const val MAX_ZIP_ENTRIES = 10_000
    const val MAX_ZIP_UNCOMPRESSED_BYTES = 256L * 1024L * 1024L
    const val MAX_ZIP_SINGLE_ENTRY_BYTES = 64L * 1024L * 1024L
    const val MAX_EPUB_METADATA_BYTES = 4L * 1024L * 1024L
    const val MAX_EPUB_CHAPTER_BYTES = 16L * 1024L * 1024L
    const val MAX_EPUB_SINGLE_IMAGE_BYTES = 16L * 1024L * 1024L
    const val MAX_EPUB_TOTAL_IMAGE_BYTES = 64L * 1024L * 1024L
    const val MAX_EPUB_IMAGE_COUNT = 2_000

    fun safeUnpackZip(
        zipFile: File,
        destRoot: File,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxTotalUncompressedBytes: Long = MAX_ZIP_UNCOMPRESSED_BYTES,
        maxSingleEntryBytes: Long = MAX_ZIP_SINGLE_ENTRY_BYTES,
    ) {
        destRoot.mkdirs()
        val destCanonical = destRoot.canonicalFile.toPath()
        var entryCount = 0
        var totalBytes = 0L
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                val entryName = entry.name
                if (++entryCount > maxEntries) {
                    throw archiveLimitFailure("entry count exceeds $maxEntries")
                }
                if (entryName.startsWith("/") || entryName.startsWith("\\") || entryName.contains("..")) {
                    val candidate = File(destRoot, entryName).canonicalFile.toPath()
                    if (!candidate.startsWith(destCanonical) || candidate == destCanonical) {
                        throw AppFailureException(
                            AppFailure.UnsupportedDrmOrFormat("Unsafe archive path (Zip Slip): $entryName"),
                        )
                    }
                }
                val targetFile = File(destRoot, entryName)
                val targetCanonical = targetFile.canonicalFile.toPath()
                if (!targetCanonical.startsWith(destCanonical) || (targetCanonical == destCanonical && !entry.isDirectory)) {
                    throw AppFailureException(
                        AppFailure.UnsupportedDrmOrFormat("Unsafe archive path (Zip Slip): $entryName"),
                    )
                }
                if (entry.isDirectory) {
                    targetFile.mkdirs()
                } else {
                    targetFile.parentFile?.mkdirs()
                    var entryBytes = 0L
                    try {
                        targetFile.outputStream().buffered().use { out ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                entryBytes += read
                                totalBytes += read
                                if (entryBytes > maxSingleEntryBytes) {
                                    throw archiveLimitFailure("entry size exceeds $maxSingleEntryBytes bytes ($entryName)")
                                }
                                if (totalBytes > maxTotalUncompressedBytes) {
                                    throw archiveLimitFailure("total size exceeds $maxTotalUncompressedBytes bytes")
                                }
                                out.write(buffer, 0, read)
                            }
                        }
                    } catch (ex: Throwable) {
                        targetFile.delete()
                        throw ex
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    fun newSafeXmlParser(): XmlPullParser {
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        }
        return factory.newPullParser().apply {
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        }
    }

    fun newSafeXmlParser(input: InputStream): XmlPullParser =
        newSafeXmlParser().apply {
            setInput(input, "UTF-8")
        }

    fun readBoundedBytes(input: InputStream, maxBytes: Long): ByteArray? {
        return input.use { stream ->
            val buf = ByteArray(8192)
            val out = ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        }
    }

    fun resolveSafeCoverZipPath(baseDir: String, rawHref: String): String? {
        val rawNoFrag = rawHref.substringBefore('#').substringBefore('?').trim()
        if (rawNoFrag.isEmpty()) return null
        val decodedHref = decodeUriPath(rawNoFrag) ?: return null
        if (decodedHref.isEmpty() ||
            decodedHref.startsWith("/") ||
            decodedHref.startsWith("\\") ||
            '\\' in decodedHref ||
            "://" in decodedHref ||
            '\u0000' in decodedHref
        ) {
            return null
        }

        val resolvedParts = mutableListOf<String>()
        if (baseDir.isNotBlank()) {
            for (seg in baseDir.split('/')) {
                when (seg) {
                    "", "." -> Unit
                    ".." -> return null
                    else -> resolvedParts += seg
                }
            }
        }
        for (seg in decodedHref.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> {
                    if (resolvedParts.isEmpty()) return null
                    resolvedParts.removeAt(resolvedParts.lastIndex)
                }
                else -> resolvedParts += seg
            }
        }
        return resolvedParts.joinToString("/").takeIf { it.isNotEmpty() }
    }

    fun resolveRelativePath(baseDir: String, rel: String): String {
        val rawNoFrag = rel.substringBefore('#').substringBefore('?').trim()
        val cleanRel = decodeUriPath(rawNoFrag) ?: rawNoFrag
        val combined = if (baseDir.isEmpty()) cleanRel else "$baseDir/$cleanRel"
        val parts = mutableListOf<String>()
        for (seg in combined.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += seg
            }
        }
        return parts.joinToString("/")
    }

    fun decodeUriPath(raw: String): String? {
        if ('%' !in raw) return raw
        return runCatching {
            URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8.name())
        }.getOrNull()
    }

    fun readTextSafe(parser: XmlPullParser): String {
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.append(parser.text)
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return sb.toString()
    }

    fun isImagePath(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in setOf("png", "jpg", "jpeg", "gif", "webp", "svg")
    }

    fun archiveLimitFailure(detail: String): AppFailureException =
        AppFailureException(AppFailure.UnsupportedDrmOrFormat("Archive exceeds safety limits ($detail)"))
}
