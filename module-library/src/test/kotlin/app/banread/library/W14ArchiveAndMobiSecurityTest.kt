package app.banread.library

import app.banread.library.internal.LocalBookInspector
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W14ArchiveAndMobiSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `safe unpack rejects archives with too many entries`() {
        val zip = zipFile("many.zip") { out ->
            repeat(4) { idx ->
                out.putNextEntry(ZipEntry("f$idx.txt"))
                out.write("payload".toByteArray())
                out.closeEntry()
            }
        }
        val dest = tempFolder.newFolder("dest_many")
        val error = runCatching { LocalBookInspector.safeUnpackZip(zip, dest, maxEntries = 2) }.exceptionOrNull()
        assertTrue("expected failure, got $error", error is AppFailureException)
        assertTrue((error as AppFailureException).failure is AppFailure.UnsupportedDrmOrFormat)
    }

    @Test
    fun `safe unpack aborts a compression bomb before writing it all to disk`() {
        val zip = zipFile("bomb.zip") { out ->
            out.putNextEntry(ZipEntry("zeros.bin"))
            val chunk = ByteArray(64 * 1024)
            repeat(64) { out.write(chunk) }
            out.closeEntry()
        }
        assertTrue(zip.length() < 1L * 1024L * 1024L)
        val dest = tempFolder.newFolder("dest_bomb")
        val error = runCatching {
            LocalBookInspector.safeUnpackZip(zip, dest, maxTotalUncompressedBytes = 1L * 1024L * 1024L)
        }.exceptionOrNull()
        assertTrue("expected failure, got $error", error is AppFailureException)
        assertTrue((error as AppFailureException).failure is AppFailure.UnsupportedDrmOrFormat)
        val residual = File(dest, "zeros.bin")
        assertFalse("partial file should be removed", residual.exists())
        assertFalse("no partial bytes should remain", residual.length() > 1L * 1024L * 1024L)
    }

    @Test
    fun `epub parsing caps single image size`() {
        val epub = sampleEpub(imageBytes = ByteArray(4 * 1024) { 1 })
        val error = runCatching { LocalBookInspector.parseEpub(epub, maxImageBytes = 1_024) }.exceptionOrNull()
        assertTrue("expected failure, got $error", error is AppFailureException)
        assertTrue((error as AppFailureException).failure is AppFailure.UnsupportedDrmOrFormat)
    }

    @Test
    fun `epub parsing caps total image bytes`() {
        val epub = sampleEpub(imageBytes = ByteArray(2 * 1024) { 1 })
        val error = runCatching {
            LocalBookInspector.parseEpub(epub, maxImageBytes = 8 * 1024, maxTotalImageBytes = 1_024)
        }.exceptionOrNull()
        assertTrue("expected failure, got $error", error is AppFailureException)
        assertTrue((error as AppFailureException).failure is AppFailure.UnsupportedDrmOrFormat)
    }

    @Test
    fun `epub parsing with sane limits still parses a small book`() {
        val epub = sampleEpub(imageBytes = ByteArray(256) { 1 })
        val parsed = LocalBookInspector.parseEpub(epub)
        assertTrue(parsed.chapters.isNotEmpty())
        assertTrue(parsed.title.isNotBlank())
    }

    @Test
    fun `mobi header integer overflow values do not crash the parser`() {
        val cases = listOf(
            mobi(fullNameOffset = Int.MAX_VALUE, fullNameLen = Int.MAX_VALUE),
            mobi(mobiHeaderLen = Int.MAX_VALUE, exthFlags = 0x40),
            mobi(mobiHeaderLen = -100, exthFlags = 0x40),
            mobi(mobiHeaderLen = Int.MIN_VALUE, exthFlags = 0x40),
            mobi(mobiHeaderLen = 100, exthFlags = 0x40, exthCount = 1, recLen = Int.MAX_VALUE),
            mobi(mobiHeaderLen = Int.MAX_VALUE, exthFlags = 0x40, exthCount = Int.MAX_VALUE, recLen = Int.MAX_VALUE),
        )
        cases.forEachIndexed { index, file ->
            val result = runCatching { LocalBookInspector.inspectAndParseMobi(file) }
            val error = result.exceptionOrNull()
            assertTrue(
                "case $index threw unexpected $error",
                error == null || error is AppFailureException,
            )
            result.getOrNull()?.let { parsed ->
                assertTrue(parsed.chapters.isNotEmpty())
                assertTrue(parsed.title.length >= 0)
            }
        }
    }

    private fun zipFile(name: String, fill: (ZipOutputStream) -> Unit): File {
        val file = File(tempFolder.newFolder("zip_${System.nanoTime()}"), name)
        ZipOutputStream(file.outputStream().buffered()).use(fill)
        return file
    }

    private fun sampleEpub(imageBytes: ByteArray): File {
        val dir = tempFolder.newFolder("epub_${System.nanoTime()}")
        val file = File(dir, "book.epub")
        ZipOutputStream(file.outputStream().buffered()).use { out ->
            out.putNextEntry(ZipEntry("mimetype"))
            out.write("application/epub+zip".toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("META-INF/container.xml"))
            out.write(
                """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent().toByteArray(),
            )
            out.closeEntry()
            out.putNextEntry(ZipEntry("content.opf"))
            out.write(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Security Fixture</dc:title>
                  </metadata>
                  <manifest>
                    <item id="img1" href="img.png" media-type="image/png"/>
                    <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="c1"/></spine>
                </package>
                """.trimIndent().toByteArray(),
            )
            out.closeEntry()
            out.putNextEntry(ZipEntry("ch1.xhtml"))
            out.write(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml"><body><p>Hello secure world.</p></body></html>
                """.trimIndent().toByteArray(),
            )
            out.closeEntry()
            out.putNextEntry(ZipEntry("img.png"))
            out.write(imageBytes)
            out.closeEntry()
        }
        return file
    }

    private fun mobi(
        mobiHeaderLen: Int = 116,
        fullNameOffset: Int = 0,
        fullNameLen: Int = 0,
        exthFlags: Int = 0,
        exthCount: Int = 0,
        recLen: Int = 0,
    ): File {
        val r0Size = 256
        val r0 = ByteArray(r0Size)
        val buf = ByteBuffer.wrap(r0).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(0, 1)
        buf.putShort(2, 0)
        buf.putShort(8, 0)
        buf.putShort(12, 0)
        r0[16] = 'M'.code.toByte()
        r0[17] = 'O'.code.toByte()
        r0[18] = 'B'.code.toByte()
        r0[19] = 'I'.code.toByte()
        buf.putInt(20, mobiHeaderLen)
        buf.putInt(28, 65001)
        buf.putInt(36, 6)
        buf.putInt(84, fullNameOffset)
        buf.putInt(88, fullNameLen)
        buf.putInt(128, exthFlags)
        val exthStartL = 16L + mobiHeaderLen
        if (exthCount > 0 && exthStartL + 12L < r0Size) {
            val exthStart = exthStartL.toInt()
            "EXTH".toByteArray(Charsets.US_ASCII).copyInto(r0, exthStart)
            buf.putInt(exthStart + 8, exthCount)
            val recordStart = exthStart + 12
            if (recordStart + 8 <= r0Size) {
                buf.putInt(recordStart, 503)
                buf.putInt(recordStart + 4, recLen)
            }
        }
        val header = ByteArray(86)
        val hbuf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        "malicious".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        hbuf.putShort(76, 1)
        hbuf.putInt(78, 86)
        val bytes = header + r0
        val file = File(tempFolder.newFolder("mobi_${System.nanoTime()}"), "book.mobi")
        file.writeBytes(bytes)
        return file
    }
}
