package app.banread.reader

import android.os.ParcelFileDescriptor
import app.banread.model.ChapterOrdinal
import app.banread.model.ReadingAnchor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
}
