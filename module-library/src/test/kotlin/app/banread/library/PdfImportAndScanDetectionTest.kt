package app.banread.library

import app.banread.library.internal.LocalBookInspector
import app.banread.library.internal.cleanImportedPdfTitle
import app.banread.library.internal.decodePercentOnly
import app.banread.library.internal.resolveImportedPdfTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater

class PdfImportAndScanDetectionTest {

    @get:Rule
    val temp = TemporaryFolder()

    private var counter = 0

    @Test
    fun `pdf with flate compressed text operators is not scanned`() {
        val content = "BT /F1 12 Tf 72 720 Td (Hello Reader) Tj ET"
        val compressed = deflate(content)
        val file = writePdf(
            "%PDF-1.7\n1 0 obj << /Subtype /Image /Width 10 /Height 10 >> stream\nbin\nendstream\n".toByteArray(Charsets.ISO_8859_1),
            "/Font /FontDescriptor /ToUnicode".toByteArray(Charsets.ISO_8859_1),
            ("4 0 obj << /Length ${compressed.size} /Filter /FlateDecode >>\nstream\n").toByteArray(Charsets.ISO_8859_1),
            compressed,
            "\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1),
        )

        assertFalse(LocalBookInspector.probeIsScannedPdf(file))
    }

    @Test
    fun `text operators stored after the first two megabytes are still detected`() {
        val padding = ByteArray(2 * 1024 * 1024 + 64 * 1024) { 'A'.code.toByte() }
        val file = writePdf(
            "%PDF-1.7\n1 0 obj << /Subtype /Image >> stream\n".toByteArray(Charsets.ISO_8859_1),
            padding,
            "\nendstream\n2 0 obj << /Font /ToUnicode >> endobj\nBT /F1 11 Tf (正文) Tj ET\n".toByteArray(Charsets.ISO_8859_1),
        )

        assertFalse(LocalBookInspector.probeIsScannedPdf(file))
    }

    @Test
    fun `image only pdf without fonts is treated as scanned`() {
        val file = writePdf(
            "%PDF-1.7\n1 0 obj << /Subtype /Image /Width 2480 /Height 3508 >> stream\n".toByteArray(Charsets.ISO_8859_1),
            ByteArray(4096) { 0x7F },
            "\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1),
        )

        assertTrue(LocalBookInspector.probeIsScannedPdf(file))
    }

    @Test
    fun `page stream that only draws images with an orphan font is scanned`() {
        val pageContent = deflate("q 595 0 0 842 0 0 cm /Im0 Do Q")
        val file = writePdf(
            "%PDF-1.7\n1 0 obj << /Subtype /Image >> stream\nraw\nendstream\n".toByteArray(Charsets.ISO_8859_1),
            "/Font /F1".toByteArray(Charsets.ISO_8859_1),
            ("5 0 obj << /Length ${pageContent.size} /Filter /FlateDecode >>\nstream\n").toByteArray(Charsets.ISO_8859_1),
            pageContent,
            "\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1),
        )

        assertTrue(LocalBookInspector.probeIsScannedPdf(file))
    }

    @Test
    fun `font metadata without text operators stays conservative`() {
        val pageContent = deflate("q 0 0 0 rg 0 0 100 100 re f Q")
        val file = writePdf(
            "%PDF-1.7\n1 0 obj << /Subtype /Image >> stream\nraw\nendstream\n".toByteArray(Charsets.ISO_8859_1),
            "/Font /FontDescriptor".toByteArray(Charsets.ISO_8859_1),
            ("6 0 obj << /Length ${pageContent.size} /Filter /FlateDecode >>\nstream\n").toByteArray(Charsets.ISO_8859_1),
            pageContent,
            "\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1),
        )

        assertFalse(LocalBookInspector.probeIsScannedPdf(file))
    }

    @Test
    fun `pdf without any image layer is never scanned`() {
        val file = writePdf(
            "%PDF-1.7\nBT /F1 10 Tf (纯文字) Tj ET\n".toByteArray(Charsets.ISO_8859_1),
        )

        assertFalse(LocalBookInspector.probeIsScannedPdf(file))
    }

    @Test
    fun `imported pdf title prefers display name and cleans the file suffix`() {
        assertEquals("我的 书", resolveImportedPdfTitle("content://docs/opaque", "docs/我的 书.PDF", null, "Info", "local_1"))
        assertEquals("resolver-name", resolveImportedPdfTitle("content://docs/opaque", null, "resolver-name.pdf", "Info", "local_1"))
        assertEquals("Path Name", resolveImportedPdfTitle("content://docs/Path%20Name.pdf", null, null, null, "local_1"))
    }

    @Test
    fun `opaque saf document ids fall through to the pdf info title`() {
        assertEquals(
            "真实的书名",
            resolveImportedPdfTitle(
                sourceUri = "content://com.android.providers.downloads.documents/document/msf%3A1000000042",
                displayName = null,
                contentResolverName = null,
                pdfInfoTitle = "真实的书名",
                fallbackWorkId = "local_1",
            ),
        )
        assertEquals(
            "numeric info",
            resolveImportedPdfTitle("content://docs/1234567", null, null, "numeric info", "local_1"),
        )
        assertEquals("local_1", resolveImportedPdfTitle("content://docs/raw%3A99", null, null, null, "local_1"))
    }

    @Test
    fun `clean title returns null for blank or empty values`() {
        assertNull(cleanImportedPdfTitle(null))
        assertNull(cleanImportedPdfTitle("   "))
        assertNull(cleanImportedPdfTitle("folder/.pdf"))
        assertEquals("book", cleanImportedPdfTitle("folder/book.pdf"))
        assertNull(cleanImportedPdfTitle("raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2F"))
        assertEquals(
            "w23-verify-sample",
            cleanImportedPdfTitle("raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2Fw23-verify-sample.pdf"),
        )
        assertNull(cleanImportedPdfTitle("msf%3A42"))
        assertEquals("1234567", cleanImportedPdfTitle("1234567"))
    }

    @Test
    fun `pdf info title decodes literal and utf16 hex strings`() {
        val literal = writePdf(
            "%PDF-1.7\n1 0 obj << /Title (Sample Reader Title) /Author (nobody) >> endobj\n".toByteArray(Charsets.ISO_8859_1),
        )
        assertEquals("Sample Reader Title", LocalBookInspector.extractPdfInfoTitle(literal))

        val hex = writePdf(
            "%PDF-1.7\n1 0 obj << /Title <FEFF4E2D6587> >> endobj\n".toByteArray(Charsets.ISO_8859_1),
        )
        assertEquals("中文", LocalBookInspector.extractPdfInfoTitle(hex))

        val missing = writePdf("%PDF-1.7\n1 0 obj << /Author (nobody) >> endobj\n".toByteArray(Charsets.ISO_8859_1))
        assertNull(LocalBookInspector.extractPdfInfoTitle(missing))
    }

    @Test
    fun `plus signs in plain file names survive cleaning`() {
        assertEquals("C++ Primer", cleanImportedPdfTitle("C++ Primer.pdf"))
        assertEquals(
            "C++ Primer",
            resolveImportedPdfTitle("content://docs/opaque", "C++ Primer.pdf", null, null, "local_1"),
        )
        assertEquals("C++ Primer", decodePercentOnly("C%2B%2B%20Primer").let { cleanImportedPdfTitle("$it.pdf") })
    }

    @Test
    fun `numeric book titles are preserved from names and pdf info titles`() {
        assertEquals("1984", cleanImportedPdfTitle("1984.pdf"))
        assertEquals(
            "1984",
            resolveImportedPdfTitle("content://docs/opaque", "1984.pdf", null, "Info", "local_1"),
        )
        val file = writePdf(
            "%PDF-1.7\n1 0 obj << /Title (1984) /Author (nobody) >> endobj\n".toByteArray(Charsets.ISO_8859_1),
        )
        assertEquals("1984", LocalBookInspector.extractPdfInfoTitle(file))
    }

    @Test
    fun `raw saf uri segment restores the file name when display name is missing`() {
        val sourceUri = "content://com.android.providers.downloads.documents/document/" +
            "raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2Fw23-verify-sample.pdf"

        assertEquals(
            "w23-verify-sample",
            resolveImportedPdfTitle(sourceUri, null, null, null, "local_1"),
        )
        assertEquals("w23-verify-sample", decodePercentOnly("w23-verify-sample.pdf").removeSuffix(".pdf"))
    }

    @Test
    fun `image stream dictionary after flate filter is skipped and its fake text bytes ignored`() {
        val imageStream = "BT /F1 12 Tf (fake scan text) Tj ET".toByteArray(Charsets.ISO_8859_1)
        val pageContent = deflate("q 595 0 0 842 0 0 cm /Im0 Do Q")
        val file = writePdf(
            "%PDF-1.7\n1 0 obj << /Length ${imageStream.size} /Filter /FlateDecode /Subtype /Image >>\nstream\n"
                .toByteArray(Charsets.ISO_8859_1),
            imageStream,
            "\nendstream\nendobj\n2 0 obj << /Font /F1 >> endobj\n".toByteArray(Charsets.ISO_8859_1),
            ("3 0 obj << /Length ${pageContent.size} /Filter /FlateDecode >>\nstream\n")
                .toByteArray(Charsets.ISO_8859_1),
            pageContent,
            "\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1),
        )

        assertTrue(LocalBookInspector.probeIsScannedPdf(file))
    }

    private fun deflate(text: String): ByteArray {
        val deflater = Deflater()
        try {
            deflater.setInput(text.toByteArray(Charsets.ISO_8859_1))
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!deflater.finished()) {
                val written = deflater.deflate(buffer)
                out.write(buffer, 0, written)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun writePdf(vararg parts: ByteArray): File {
        val file = temp.newFile("sample-${counter++}.pdf")
        file.outputStream().use { out ->
            parts.forEach { out.write(it) }
            out.write("\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
        }
        return file
    }
}
