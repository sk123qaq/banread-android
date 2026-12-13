package app.banread.library.internal

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.DataFormatException
import java.util.zip.Inflater

internal object PdfMetadataProbe {

    private const val PDF_SCAN_HEAD_BYTES = 2 * 1024 * 1024
    private const val PDF_SCAN_TAIL_BYTES = 2 * 1024 * 1024
    private const val PDF_SCAN_MIDDLE_BYTES = 1024 * 1024
    private const val PDF_SMALL_FILE_BYTES = 5L * 1024 * 1024
    private const val MAX_FLATE_STREAMS = 48
    private const val MAX_DECODED_STREAM_BYTES = 64 * 1024
    private const val PDF_TITLE_WINDOW_BYTES = 512 * 1024
    private const val MAX_TITLE_MATCHES = 8
    private const val MAX_TITLE_CHARS = 300

    fun probeIsScannedPdf(pdfFile: File): Boolean {
        val windows = samplePdfWindows(pdfFile)
        if (windows.isEmpty()) return false

        val rawText = windows.joinToString("\n") { String(it, Charsets.ISO_8859_1) }
        val decodedStreams = mutableListOf<String>()
        var graphicsStreamsWithImageDo = 0
        for (window in windows) {
            val remaining = MAX_FLATE_STREAMS - decodedStreams.size
            if (remaining <= 0) break
            val ascii = String(window, Charsets.ISO_8859_1)
            for (decoded in decodeFlateStreams(ascii, remaining)) {
                decodedStreams.add(decoded)
                if (drawsImage(decoded)) graphicsStreamsWithImageDo++
            }
        }

        val structureText = stripBinaryStreamBodies(rawText)
        val hasImages = "/Subtype /Image" in structureText ||
            "/Subtype/Image" in structureText ||
            decodedStreams.any { "/Subtype /Image" in it || "/Subtype/Image" in it }
        if (!hasImages) return false
        val safeText = buildString {
            append(structureText)
            decodedStreams.forEach { stream ->
                append('\n')
                append(stream)
            }
        }
        if (containsTextShowingOperators(safeText)) return false
        val hasToUnicode = "/ToUnicode" in safeText
        val hasFont = "/Font" in safeText || "/FontDescriptor" in safeText || hasToUnicode
        if (!hasFont) return true
        return graphicsStreamsWithImageDo > 0 && !hasToUnicode
    }

    fun extractPdfInfoTitle(pdfFile: File): String? {
        val length = pdfFile.length()
        if (length <= 0L) return null
        val windowBytes = PDF_TITLE_WINDOW_BYTES
        val windows = mutableListOf<ByteArray>()
        windows.add(readRange(pdfFile, 0L, minOf(length, windowBytes.toLong()).toInt()))
        if (length > windowBytes) {
            val start = length - windowBytes
            windows.add(readRange(pdfFile, start, (length - start).toInt()))
        }
        for (window in windows) {
            val text = String(window, Charsets.ISO_8859_1)
            var from = 0
            var matches = 0
            while (matches < MAX_TITLE_MATCHES) {
                val index = text.indexOf("/Title", from)
                if (index < 0) break
                from = index + 6
                matches++
                parsePdfTitleValue(text, from)?.let { return it }
            }
        }
        return null
    }

    private fun parsePdfTitleValue(text: String, afterKey: Int): String? {
        var index = afterKey
        while (index < text.length && text[index].isWhitespace()) index++
        if (index >= text.length) return null
        val bytes = when (text[index]) {
            '(' -> decodePdfLiteralString(text, index + 1)
            '<' -> {
                if (index + 1 < text.length && text[index + 1] == '<') return null
                decodePdfHexString(text, index + 1)
            }
            else -> return null
        } ?: return null
        val title = decodePdfTextBytes(bytes).trim()
        return title.takeIf { it.isNotEmpty() && it.length <= MAX_TITLE_CHARS && it.any { ch -> ch.isLetterOrDigit() } }
    }

    private fun decodePdfLiteralString(text: String, start: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        var depth = 1
        var index = start
        while (index < text.length) {
            val ch = text[index]
            when {
                ch == '\\' -> {
                    index++
                    if (index >= text.length) return null
                    when (val esc = text[index]) {
                        'n' -> out.write('\n'.code)
                        'r' -> out.write('\r'.code)
                        't' -> out.write('\t'.code)
                        'b' -> out.write('\b'.code)
                        'f' -> out.write(0x0C)
                        '(', ')', '\\' -> out.write(esc.code)
                        '\r' -> if (index + 1 < text.length && text[index + 1] == '\n') index++
                        '\n' -> Unit
                        in '0'..'7' -> {
                            var value = esc - '0'
                            var digits = 1
                            while (digits < 3 && index + 1 < text.length && text[index + 1] in '0'..'7') {
                                index++
                                value = value * 8 + (text[index] - '0')
                                digits++
                            }
                            out.write(value and 0xFF)
                        }
                        else -> out.write(esc.code)
                    }
                }
                ch == '(' -> {
                    depth++
                    out.write(ch.code)
                }
                ch == ')' -> {
                    depth--
                    if (depth == 0) return out.toByteArray()
                    out.write(ch.code)
                }
                else -> out.write(ch.code)
            }
            index++
        }
        return null
    }

    private fun decodePdfHexString(text: String, start: Int): ByteArray? {
        val digits = StringBuilder()
        var index = start
        while (index < text.length) {
            val ch = text[index]
            if (ch == '>') {
                if (digits.length % 2 == 1) digits.append('0')
                val bytes = ByteArray(digits.length / 2)
                for (i in bytes.indices) {
                    val high = Character.digit(digits[i * 2], 16)
                    val low = Character.digit(digits[i * 2 + 1], 16)
                    if (high < 0 || low < 0) return null
                    bytes[i] = ((high shl 4) or low).toByte()
                }
                return bytes
            }
            if (!ch.isWhitespace()) {
                if (Character.digit(ch, 16) < 0) return null
                digits.append(ch)
                if (digits.length > MAX_TITLE_CHARS * 4) return null
            }
            index++
        }
        return null
    }

    private fun decodePdfTextBytes(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        return String(bytes, Charsets.ISO_8859_1)
    }

    private fun samplePdfWindows(pdfFile: File): List<ByteArray> {
        val length = pdfFile.length()
        if (length <= 0L) return emptyList()
        if (length <= PDF_SMALL_FILE_BYTES) {
            return listOf(readRange(pdfFile, 0L, length.toInt()))
        }
        val headLength = minOf(length, PDF_SCAN_HEAD_BYTES.toLong()).toInt()
        val tailStart = length - PDF_SCAN_TAIL_BYTES
        val tailLength = (length - tailStart).toInt()
        val middleLength = minOf(length, PDF_SCAN_MIDDLE_BYTES.toLong()).toInt()
        val middleStart = maxOf(0L, length / 2 - middleLength / 2)
        val actualMiddleLength = minOf(length - middleStart, middleLength.toLong()).toInt()
        return listOf(
            readRange(pdfFile, 0L, headLength),
            readRange(pdfFile, middleStart, actualMiddleLength),
            readRange(pdfFile, tailStart, tailLength),
        )
    }

    private fun readRange(file: File, start: Long, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val buffer = ByteArray(length)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            var offset = 0
            while (offset < length) {
                val read = raf.read(buffer, offset, length - offset)
                if (read <= 0) break
                offset += read
            }
            if (offset < length) return buffer.copyOf(offset)
        }
        return buffer
    }

    private fun decodeFlateStreams(text: String, maxStreams: Int): List<String> {
        val decoded = mutableListOf<String>()
        var searchFrom = 0
        while (decoded.size < maxStreams) {
            val flateIndex = text.indexOf("/FlateDecode", searchFrom)
            if (flateIndex < 0) break
            searchFrom = flateIndex + 12
            val streamIndex = text.indexOf("stream", flateIndex)
            if (streamIndex < 0) break
            if (streamIndex > 0 && text[streamIndex - 1].isLetterOrDigit()) {
                searchFrom = streamIndex + 6
                continue
            }
            val objectIndex = text.lastIndexOf(" obj", flateIndex)
            val dictionaryStart = if (objectIndex >= 0 && objectIndex < streamIndex) {
                objectIndex
            } else {
                maxOf(0, flateIndex - 512)
            }
            val dictionary = text.substring(dictionaryStart, streamIndex)
            if ("/Image" in dictionary) {
                val skippedEnd = text.indexOf("endstream", streamIndex)
                searchFrom = if (skippedEnd >= 0) skippedEnd + 9 else streamIndex + 6
                continue
            }
            var dataStart = streamIndex + 6
            if (dataStart < text.length && text[dataStart] == '\r') dataStart++
            if (dataStart < text.length && text[dataStart] == '\n') dataStart++
            val endIndex = text.indexOf("endstream", dataStart)
            if (endIndex < 0) break
            var dataEnd = endIndex
            while (dataEnd > dataStart && (text[dataEnd - 1] == '\n' || text[dataEnd - 1] == '\r')) dataEnd--
            inflateBounded(text, dataStart, dataEnd)?.let { decoded.add(it) }
            searchFrom = endIndex + 9
        }
        return decoded
    }

    private fun inflateBounded(text: String, start: Int, end: Int): String? {
        if (end <= start) return null
        val input = ByteArray(end - start)
        for (i in input.indices) input[i] = text[start + i].code.toByte()
        val inflater = Inflater()
        try {
            inflater.setInput(input)
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (!inflater.finished() && total < MAX_DECODED_STREAM_BYTES) {
                val read = inflater.inflate(buffer)
                if (read <= 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                    break
                }
                val take = minOf(read, MAX_DECODED_STREAM_BYTES - total)
                output.write(buffer, 0, take)
                total += take
            }
            if (total == 0 && !inflater.finished()) return null
            return String(output.toByteArray(), Charsets.ISO_8859_1)
        } catch (e: DataFormatException) {
            return null
        } finally {
            inflater.end()
        }
    }

    private fun drawsImage(text: String): Boolean {
        var from = 0
        while (true) {
            val index = text.indexOf("Do", from)
            if (index < 0) return false
            val before = if (index == 0) ' ' else text[index - 1]
            if (before == ' ' || before == '\n' || before == '\r' || before == '\t') {
                var cursor = index - 1
                while (cursor >= 0 && (text[cursor] == ' ' || text[cursor] == '\t')) cursor--
                if (cursor >= 0 && (text[cursor].isLetterOrDigit() || text[cursor] == ']' || text[cursor] == '>')) {
                    return true
                }
            }
            from = index + 2
        }
    }

    private fun stripBinaryStreamBodies(text: String): String {
        val out = StringBuilder(text.length)
        var from = 0
        while (true) {
            val streamIndex = text.indexOf("stream", from)
            if (streamIndex < 0) break
            if (streamIndex > 0 && text[streamIndex - 1].isLetterOrDigit()) {
                out.append(text, from, streamIndex + 6)
                from = streamIndex + 6
                continue
            }
            val objectIndex = text.lastIndexOf(" obj", streamIndex)
            val dictionaryStart = if (objectIndex >= 0 && objectIndex > from) {
                objectIndex
            } else {
                maxOf(from, streamIndex - 512)
            }
            val dictionary = text.substring(dictionaryStart, streamIndex)
            val isBinary = "/Filter" in dictionary || "/Image" in dictionary
            val endIndex = text.indexOf("endstream", streamIndex)
            if (!isBinary || endIndex < 0) {
                out.append(text, from, streamIndex + 6)
                from = streamIndex + 6
                continue
            }
            out.append(text, from, streamIndex + 6)
            out.append(' ')
            from = endIndex
        }
        if (from < text.length) out.append(text, from, text.length)
        return out.toString()
    }

    private fun containsTextShowingOperators(text: String): Boolean {
        var from = 0
        while (true) {
            val bt = text.indexOf("BT", from)
            if (bt < 0) return false
            from = bt + 2
            if (!isPdfToken(text, bt, 2)) continue
            val windowEnd = minOf(text.length, bt + 4096)
            val etIndex = text.indexOf("ET", bt + 2).let { if (it < 0 || it > windowEnd) windowEnd else it }
            if (hasTextShowingOperator(text.substring(bt + 2, etIndex))) return true
        }
    }

    private fun isPdfToken(text: String, index: Int, length: Int): Boolean {
        val beforeOk = index == 0 || !text[index - 1].isLetterOrDigit()
        val afterIndex = index + length
        val afterOk = afterIndex >= text.length || !text[afterIndex].isLetterOrDigit()
        return beforeOk && afterOk
    }

    private fun hasTextShowingOperator(region: String): Boolean {
        var index = 0
        while (index < region.length) {
            val ch = region[index]
            if (ch == 'T' && index + 1 < region.length &&
                (region[index + 1] == 'j' || region[index + 1] == 'J')
            ) {
                val beforeOk = index == 0 || !region[index - 1].isLetterOrDigit()
                val afterIndex = index + 2
                val afterOk = afterIndex >= region.length || !region[afterIndex].isLetterOrDigit()
                if (beforeOk && afterOk) return true
            } else if (ch == '\'' || ch == '"') {
                var cursor = index - 1
                while (cursor >= 0 && region[cursor].isWhitespace()) cursor--
                if (cursor >= 0 && (region[cursor] == ')' || region[cursor] == ']')) return true
            }
            index++
        }
        return false
    }

    fun containsBytes(haystack: ByteArray, needle: ByteArray, maxOffset: Int): Boolean {
        val limit = minOf(haystack.size, maxOffset) - needle.size
        if (limit < 0) return false
        for (i in 0..limit) {
            var match = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return true
        }
        return false
    }
}
