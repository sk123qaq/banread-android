package app.banread.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import app.banread.model.ChapterOrdinal
import app.banread.model.NormalizedRect
import app.banread.model.ReadingAnchor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PdfiumPageAdapterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()


    @Test
    fun `invert colors toggle is reflected in the viewport state`() {
        val adapter = PdfiumPageAdapter()

        assertFalse(adapter.viewportState.value.invertColors)
        adapter.setInvertColors(true)
        assertTrue(adapter.viewportState.value.invertColors)
        adapter.setInvertColors(false)
        assertFalse(adapter.viewportState.value.invertColors)
    }

    @Test
    fun `render pixels are clamped to the safe width range and the ten megapixel budget`() {
        val normal = PdfiumPageAdapter.clampedRenderPixels(1080, 1.414f)
        assertEquals(1080, normal.first)
        assertTrue(normal.second > 0)
        assertTrue(normal.first.toLong() * normal.second.toLong() <= 10_000_000L)

        val tooWide = PdfiumPageAdapter.clampedRenderPixels(5000, 1.4f)
        assertTrue(tooWide.first in 2000..2880)
        assertTrue(tooWide.first.toLong() * tooWide.second.toLong() <= 10_000_000L)

        val tiny = PdfiumPageAdapter.clampedRenderPixels(1, 1f)
        assertEquals(64, tiny.first)
        assertEquals(64, tiny.second)

        val banner = PdfiumPageAdapter.clampedRenderPixels(2880, 120f)
        assertTrue(banner.first >= 64)
        assertTrue(banner.second >= 64)
        assertTrue(banner.first.toLong() * banner.second.toLong() <= 10_000_000L)
    }

    @Test
    fun `content bounding box samples rows without allocating a full frame buffer`() {
        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        val black = IntArray(41 * 51) { Color.BLACK }
        bitmap.setPixels(black, 0, 41, 20, 30, 41, 51)

        val box = PdfiumPageAdapter.detectContentBoundingBox(bitmap)

        assertEquals(0.18f, box.left, 0.02f)
        assertEquals(0.28f, box.top, 0.02f)
        assertEquals(0.63f, box.right, 0.02f)
        assertEquals(0.83f, box.bottom, 0.02f)

        bitmap.eraseColor(Color.WHITE)
        assertEquals(NormalizedRect(0f, 0f, 1f, 1f), PdfiumPageAdapter.detectContentBoundingBox(bitmap))
    }

    @Test
    fun `renderer construction failure closes the opened file descriptor`() {
        val file = tempFolder.newFile("broken.pdf").apply { writeBytes("%PDF-1.4 broken".toByteArray()) }
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        assertNotNull(descriptor.fileDescriptor)
        assertTrue(descriptor.fileDescriptor.valid())

        assertThrows(IllegalStateException::class.java) {
            descriptor.closingOnFailure<Unit> { throw IllegalStateException("PdfRenderer rejected the file") }
        }

        assertFalse("file descriptor must be closed when PdfRenderer construction fails", descriptor.fileDescriptor.valid())
    }

    @Test
    fun `renderer construction success keeps the file descriptor open`() {
        val file = tempFolder.newFile("ok.pdf").apply { writeBytes("%PDF-1.4 ok".toByteArray()) }
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)

        val kept = descriptor.closingOnFailure { it }

        assertTrue(kept.fileDescriptor.valid())
        kept.close()
    }

    @Test
    fun `navigate next and prev share one lock without self deadlock`() = runBlocking {
        val adapter = PdfiumPageAdapter()
        withTimeout(10_000) {
            val jobs = (0 until 24).map { index ->
                async {
                    adapter.navigate(ReadingAnchor.PdfPage(ChapterOrdinal(index + 1), index, emptyList()))
                    adapter.nextPage()
                    adapter.prevPage()
                }
            }
            jobs.awaitAll()
            adapter.close()
            adapter.close()
        }
    }

    @Test
    fun `renderDecorations updates overlaysByPage and increments overlayRevision`() = runBlocking {
        val adapter = PdfiumPageAdapter()
        assertEquals(0L, adapter.overlayRevision.value)

        val entry = app.banread.model.NoteLogEntry(
            noteId = "pdf_overlay_1",
            workId = app.banread.model.WorkId("W1"),
            deviceId = app.banread.model.DeviceId("dev1"),
            anchor = ReadingAnchor.PdfPage(ChapterOrdinal(2), pageIndex = 1, normalizedBoxes = listOf(NormalizedRect(0.1f, 0.2f, 0.5f, 0.4f))),
            colorToken = "YELLOW",
            comment = "PDF 高亮",
            updatedAtEpochMs = 1_000L,
        )
        adapter.renderDecorations(listOf(entry))

        assertEquals(1L, adapter.overlayRevision.value)
        assertEquals(1, adapter.annotationsForPage(1).size)
        assertEquals("PDF 高亮", adapter.annotationsForPage(1).single().comment)

        adapter.renderDecorations(emptyList())
        assertEquals(2L, adapter.overlayRevision.value)
        assertTrue(adapter.annotationsForPage(1).isEmpty())
    }
}
