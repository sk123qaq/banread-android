package app.banread.app.ui.reader

import android.app.Activity
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import app.banread.app.FakeLibraryVault
import app.banread.app.FakeReaderEngine
import app.banread.app.FakeReflowSurfaceController
import app.banread.app.MainDispatcherRule
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.model.WorkId
import app.banread.reader.FoliateWebAdapter
import app.banread.reader.PaginationMode
import app.banread.reader.ReaderTapZone
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1080dp-h2316dp-mdpi")
class ReflowTapZoneAndPoolTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val mainRule = MainDispatcherRule()

    @Test
    fun `pooled WebView is reused across release and acquire without a native touch listener`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val filesRoot = tempFolder.newFolder("tap_pool_files")
        val adapter = FoliateWebAdapter(activity, filesRoot)

        val firstWebView = adapter.acquireWebView(activity)
        container.addView(firstWebView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("acquisition must not install a native tap listener", firstWebView.listenerForTest() == null)

        adapter.releaseToPool(firstWebView)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("release must drop the touch listener", firstWebView.listenerForTest() == null)

        val reusedWebView = adapter.acquireWebView(activity)
        assertSame("the pool must hand back the same WebView", firstWebView, reusedWebView)
        container.addView(reusedWebView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, container.childCount)
        assertTrue("acquisition must not reinstall a native tap listener", reusedWebView.listenerForTest() == null)

        adapter.destroyPooledWebView()
    }

    private fun android.webkit.WebView.listenerForTest(): View.OnTouchListener? =
        Shadows.shadowOf(this).onTouchListener

    @Test
    fun `page turn taps arrive through surface events with zero native delay`() = runTest {
        val workId = WorkId("w_tap_zone")
        val vault = FakeLibraryVault()
        val engine = FakeReaderEngine()
        val surface = FakeReflowSurfaceController()
        val vm = ReflowReaderViewModel(
            workId,
            vault,
            engine,
            surface,
            null,
            InMemoryAppPreferencesStore(),
        )

        surface.emitTapZone(ReaderTapZone.NEXT)
        assertEquals("a NEXT zone must turn the page immediately", 1, surface.nextCount)
        assertEquals(0, surface.prevCount)

        surface.emitTapZone(ReaderTapZone.PREV)
        assertEquals(1, surface.prevCount)

        surface.emitTapZone(ReaderTapZone.CENTER)
        assertTrue("a CENTER zone opens the HUD", vm.uiState.value.hudVisible)

        surface.emitTapZone(ReaderTapZone.CENTER)
        assertFalse("a second CENTER zone closes the HUD", vm.uiState.value.hudVisible)
    }

    @Test
    fun `vertical scroll mode refuses edge page turns but still toggles the HUD`() = runTest {
        val workId = WorkId("w_tap_zone_scroll")
        val vault = FakeLibraryVault()
        val engine = FakeReaderEngine()
        val surface = FakeReflowSurfaceController()
        val vm = ReflowReaderViewModel(
            workId,
            vault,
            engine,
            surface,
            null,
            InMemoryAppPreferencesStore(),
        )
        vm.setPaginationMode(PaginationMode.VERTICAL_SCROLL)

        surface.emitTapZone(ReaderTapZone.NEXT)
        surface.emitTapZone(ReaderTapZone.PREV)
        assertEquals(0, surface.nextCount)
        assertEquals(0, surface.prevCount)

        surface.emitTapZone(ReaderTapZone.CENTER)
        assertTrue(vm.uiState.value.hudVisible)
    }

    @Test
    fun `tap while the HUD is open only collapses HUD instead of turning pages`() = runTest {
        val workId = WorkId("w_tap_zone_hud")
        val vault = FakeLibraryVault()
        val engine = FakeReaderEngine()
        val surface = FakeReflowSurfaceController()
        val vm = ReflowReaderViewModel(
            workId,
            vault,
            engine,
            surface,
            null,
            InMemoryAppPreferencesStore(),
        )

        vm.onTapCenterZone()
        assertTrue(vm.uiState.value.hudVisible)

        surface.emitTapZone(ReaderTapZone.NEXT)
        assertFalse("tapping with HUD open must close the HUD", vm.uiState.value.hudVisible)
        assertEquals(0, surface.nextCount)
        assertEquals(0, surface.prevCount)
    }

    @Test
    fun `reader graphics ship the unified zero delay arbiter and drop the old guard window`() {
        val screen = locateSource("app/src/main/kotlin/app/banread/app/ui/reader/ReflowReaderScreen.kt")
        val bridge = locateSource("module-reader/src/main/assets/reader/reader_bridge.js")
        assertFalse(
            "the 120ms overlay guard must be gone from the screen",
            screen.readText().contains("overlayGuardMs"),
        )
        assertFalse(
            "the native postDelayed page turn must be gone",
            screen.readText().contains("postDelayed"),
        )
        val js = bridge.readText()
        assertTrue("the JS arbiter must exist", js.contains("attachUnifiedTapArbiter"))
        assertTrue("tap zones must be reported synchronously", js.contains("onTapZone"))
        assertTrue("annotation taps must be reported synchronously", js.contains("onAnnotationClicked"))
    }

    private fun locateSource(relative: String): File {
        val direct = File(relative)
        if (direct.isFile) return direct
        val fromRoot = File("..", relative)
        if (fromRoot.isFile) return fromRoot
        return File("../..", relative)
    }
}
