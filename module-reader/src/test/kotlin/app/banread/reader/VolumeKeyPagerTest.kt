package app.banread.reader

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VolumeKeyPagerTest {

    private val pages = mutableListOf<String>()

    private fun activePager(): VolumeKeyPager =
        VolumeKeyPager(onPrevPage = { pages += "prev" }, onNextPage = { pages += "next" }).apply {
            isReaderActive = true
            isEnabled = true
        }

    @Test
    fun `volume keys turn pages while the reader is active and enabled`() {
        val pager = activePager()

        assertTrue(pager.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertTrue(pager.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(listOf("next", "prev"), pages)
    }

    @Test
    fun `long press repeat events are consumed without extra page turns`() {
        val pager = activePager()

        assertTrue(pager.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, repeatCount = 0))
        repeat(4) { assertTrue(pager.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, repeatCount = it + 1)) }

        assertEquals(listOf("next"), pages)
    }

    @Test
    fun `key up is consumed but never turns a page`() {
        val pager = activePager()

        assertTrue(pager.onKeyUp(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertTrue(pager.onKeyUp(KeyEvent.KEYCODE_VOLUME_UP))
        assertTrue(pages.isEmpty())
    }

    @Test
    fun `non volume keys are ignored`() {
        val pager = activePager()

        assertFalse(pager.onKeyDown(KeyEvent.KEYCODE_BACK))
        assertFalse(pager.onKeyUp(KeyEvent.KEYCODE_BACK))
        assertTrue(pages.isEmpty())
    }

    @Test
    fun `inactive reader or disabled setting ignores volume keys`() {
        val inactive = VolumeKeyPager(onPrevPage = { pages += "prev" }, onNextPage = { pages += "next" })
        val disabled = activePager().apply { isEnabled = false }

        assertFalse(inactive.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertFalse(inactive.onKeyUp(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertFalse(disabled.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertFalse(disabled.onKeyUp(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertTrue(pages.isEmpty())
    }
}
