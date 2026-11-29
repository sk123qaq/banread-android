package app.banread.app

import android.graphics.Bitmap
import android.graphics.Color
import app.banread.app.ui.bookshelf.CoverMemoryCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookshelfCoverCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `cover LruCache hits on repeated reads and invalidates when file lastModified changes`() {
        val coverFile = tempFolder.newFile("cover.png")
        writePng(coverFile, Color.RED)
        coverFile.setLastModified(1_000_000L)

        var decodeCount = 0
        val cache = CoverMemoryCache()
        val decoder: (java.io.File) -> Bitmap? = { f ->
            decodeCount++
            Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888).apply {
                eraseColor(if (f.lastModified() == 1_000_000L) Color.RED else Color.BLUE)
            }
        }

        val first = cache.getOrDecode(coverFile.absolutePath, decoder)
        assertNotNull(first)
        assertEquals(1, decodeCount)
        assertSame(first, cache.peek(coverFile.absolutePath))

        val second = cache.getOrDecode(coverFile.absolutePath, decoder)
        assertSame(first, second)
        assertEquals("Repeated read with unchanged lastModified must hit cache", 1, decodeCount)

        // Updating file timestamp must invalidate the cached entry and re-decode.
        coverFile.setLastModified(2_000_000L)
        val refreshed = cache.getOrDecode(coverFile.absolutePath, decoder)
        assertNotNull(refreshed)
        assertNotSame(first, refreshed)
        assertEquals("Changed lastModified must trigger fresh decode", 2, decodeCount)

        // Deleted file removes stale entry and returns null.
        assertTrue(coverFile.delete())
        assertNull(cache.getOrDecode(coverFile.absolutePath, decoder))
        assertNull(cache.peek(coverFile.absolutePath))
    }

    private fun writePng(dest: java.io.File, color: Int) {
        val bmp = Bitmap.createBitmap(16, 24, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(dest).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun assertTrue(condition: Boolean) {
        org.junit.Assert.assertTrue(condition)
    }
}
