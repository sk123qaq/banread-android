package app.banread.viz

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebViewVizHostViewportModeTest {

    private fun newHost(): WebViewVizHost =
        WebViewVizHost(ApplicationProvider.getApplicationContext())

    @Test
    fun `fullscreen switch updates viewport mode and release resets it to compact`() {
        val host = newHost()
        assertEquals(VizViewportMode.COMPACT, host.currentViewportMode())

        host.setFullscreenMode(true)
        assertEquals(VizViewportMode.FULLSCREEN, host.currentViewportMode())

        host.release()
        assertEquals(VizViewportMode.COMPACT, host.currentViewportMode())
    }

    @Test
    fun `leaving fullscreen restores compact mode`() {
        val host = newHost()
        host.setFullscreenMode(true)
        host.setFullscreenMode(false)
        assertEquals(VizViewportMode.COMPACT, host.currentViewportMode())
    }

    @Test
    fun `host can be reattached after release without keeping the old viewport mode`() {
        val host = newHost()
        host.attachWebView { }
        host.setFullscreenMode(true)
        host.release()

        host.attachWebView { }
        assertEquals(VizViewportMode.COMPACT, host.currentViewportMode())
        host.release()
    }
}
