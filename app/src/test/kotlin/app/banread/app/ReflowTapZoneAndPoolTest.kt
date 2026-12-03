package app.banread.app.ui.reader

import android.app.Activity
import android.os.Looper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView
import android.widget.FrameLayout
import app.banread.reader.FoliateWebAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowWebView

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1080dp-h2316dp-mdpi")
class ReflowTapZoneAndPoolTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `pooled WebView rebinds tap zones across releaseToPool and acquireWebView without breaking noteref taps`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val filesRoot = tempFolder.newFolder("tap_pool_files")
        val adapter = FoliateWebAdapter(activity, filesRoot)
        val tapSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()

        var nowMs = 1_000L
        var prevCount = 0
        var nextCount = 0
        var centerCount = 0

        fun newListener(): ReaderTapZoneTouchListener = ReaderTapZoneTouchListener(
            tapSlopPx = tapSlop,
            hasOverlayActive = { false },
            onPrevPage = { prevCount++ },
            onNextPage = { nextCount++ },
            onTapCenterZone = { centerCount++ },
            clockMs = { nowMs },
        )

        val firstWebView = adapter.acquireWebView(activity)
        container.addView(firstWebView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        firstWebView.left = 0
        firstWebView.top = 0
        firstWebView.right = 1080
        firstWebView.bottom = 2000
        firstWebView.setOnTouchListener(newListener())
        assertNotNull(Shadows.shadowOf(firstWebView).onTouchListener)

        // Release clears old listener so ViewModel is not leaked; re-acquire returns same WebView and rebinds.
        adapter.releaseToPool(firstWebView)
        assertNull(Shadows.shadowOf(firstWebView).onTouchListener)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val reusedWebView = adapter.acquireWebView(activity)
        assertSame(firstWebView, reusedWebView)
        container.addView(reusedWebView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        reusedWebView.left = 0
        reusedWebView.top = 0
        reusedWebView.right = 1080
        reusedWebView.bottom = 2000
        assertEquals(1080, reusedWebView.width)
        assertEquals(2000, reusedWebView.height)
        reusedWebView.setOnTouchListener(newListener())
        assertNotNull(Shadows.shadowOf(reusedWebView).onTouchListener)

        fun tap(x: Float, y: Float, durationMs: Long = 60L) {
            val down = MotionEvent.obtain(nowMs, nowMs, MotionEvent.ACTION_DOWN, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            reusedWebView.dispatchTouchEvent(down)
            down.recycle()
            nowMs += durationMs
            val up = MotionEvent.obtain(nowMs - durationMs, nowMs, MotionEvent.ACTION_UP, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            reusedWebView.dispatchTouchEvent(up)
            up.recycle()
            // 翻页动作要等浮层守卫窗口过期才执行，所以这里顺便把延时任务跑完。
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300L))
        }

        // Left edge -> prevPage
        Shadows.shadowOf(reusedWebView).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.UNKNOWN_TYPE, null),
        )
        tap(150f, 1200f)
        assertEquals(1, prevCount)
        assertEquals(0, centerCount)
        assertEquals(0, nextCount)

        // Center -> HUD toggle
        tap(540f, 1200f)
        assertEquals(1, centerCount)

        // Right zone (x=820 and x=950 on 1080px viewport) -> nextPage
        tap(820f, 1200f)
        tap(950f, 1200f)
        assertEquals(2, nextCount)

        // Tapping a noteref anchor on right edge must NOT trigger page turn
        Shadows.shadowOf(reusedWebView).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.SRC_ANCHOR_TYPE, "ch_09.xhtml#B01"),
        )
        tap(900f, 1200f)
        assertEquals(2, nextCount)
        assertEquals(1, prevCount)
        assertEquals(1, centerCount)

        // Swiping from right to left must NOT fire tap-turn
        Shadows.shadowOf(reusedWebView).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.UNKNOWN_TYPE, null),
        )
        val downSwipe = MotionEvent.obtain(nowMs, nowMs, MotionEvent.ACTION_DOWN, 850f, 1200f, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        reusedWebView.dispatchTouchEvent(downSwipe)
        downSwipe.recycle()
        nowMs += 90L
        val upSwipe = MotionEvent.obtain(nowMs - 90L, nowMs, MotionEvent.ACTION_UP, 200f, 1200f, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        reusedWebView.dispatchTouchEvent(upSwipe)
        upSwipe.recycle()
        assertEquals(2, nextCount)
        assertEquals(1, prevCount)

        adapter.destroyPooledWebView()
    }

    @Test
    fun `tap that starts on a reader overlay chip does not turn the page`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val filesRoot = tempFolder.newFolder("overlay_tap_files")
        val adapter = FoliateWebAdapter(activity, filesRoot)
        val tapSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()

        var nowMs = 1_000L
        var prevCount = 0
        var nextCount = 0
        var centerCount = 0
        // 模拟 JS 在 touchstart 上报“这次触摸落在钉住 chip 上”：记录那一次的手势起点时刻。
        var overlayGestureStartMs = -1L

        val webView = adapter.acquireWebView(activity)
        container.addView(webView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        webView.left = 0
        webView.top = 0
        webView.right = 1080
        webView.bottom = 2000
        webView.setOnTouchListener(
            ReaderTapZoneTouchListener(
                tapSlopPx = tapSlop,
                hasOverlayActive = { false },
                onPrevPage = { prevCount++ },
                onNextPage = { nextCount++ },
                onTapCenterZone = { centerCount++ },
                overlayTouchedSince = { since -> since == overlayGestureStartMs },
                clockMs = { nowMs },
            ),
        )
        Shadows.shadowOf(webView).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.UNKNOWN_TYPE, null),
        )

        // 翻页动作要等浮层守卫窗口过期才会真正执行。
        fun settle() {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300L))
        }

        fun tap(x: Float, y: Float) {
            val down = MotionEvent.obtain(nowMs, nowMs, MotionEvent.ACTION_DOWN, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            webView.dispatchTouchEvent(down)
            down.recycle()
            nowMs += 60L
            val up = MotionEvent.obtain(nowMs - 60L, nowMs, MotionEvent.ACTION_UP, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            webView.dispatchTouchEvent(up)
            up.recycle()
            settle()
        }

        // 左边缘普通点击：照旧翻上一页
        tap(150f, 1200f)
        assertEquals(1, prevCount)

        // 同一位置，但 JS 在 ACTION_UP 之前就报了“落在钉住 chip 上”：不能再翻页
        overlayGestureStartMs = nowMs
        tap(150f, 1200f)
        assertEquals("overlay tap must not page-turn", 1, prevCount)
        assertEquals(0, centerCount)
        assertEquals(0, nextCount)

        // 后续普通点击恢复翻页
        overlayGestureStartMs = -1L
        tap(150f, 1200f)
        assertEquals(2, prevCount)

        adapter.destroyPooledWebView()
    }

    @Test
    fun `page turn waits out the overlay guard so a late chip report still cancels it`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val filesRoot = tempFolder.newFolder("overlay_race_files")
        val adapter = FoliateWebAdapter(activity, filesRoot)
        val tapSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()

        var nowMs = 1_000L
        var prevCount = 0
        var reportedGestureStartMs = -1L

        val webView = adapter.acquireWebView(activity)
        container.addView(webView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        webView.left = 0
        webView.top = 0
        webView.right = 1080
        webView.bottom = 2000
        webView.setOnTouchListener(
            ReaderTapZoneTouchListener(
                tapSlopPx = tapSlop,
                hasOverlayActive = { false },
                onPrevPage = { prevCount++ },
                onNextPage = {},
                onTapCenterZone = {},
                overlayTouchedSince = { since -> since == reportedGestureStartMs },
                clockMs = { nowMs },
            ),
        )
        Shadows.shadowOf(webView).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.UNKNOWN_TYPE, null),
        )

        val downAt = nowMs
        val down = MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, 150f, 1200f, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.dispatchTouchEvent(down)
        down.recycle()
        nowMs += 60L
        val up = MotionEvent.obtain(downAt, nowMs, MotionEvent.ACTION_UP, 150f, 1200f, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.dispatchTouchEvent(up)
        up.recycle()

        // 桥线程慢一步：ACTION_UP 之后才上报这次触摸落在 chip 上。
        reportedGestureStartMs = downAt
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300L))
        assertEquals("a late overlay report must still cancel the page turn", 0, prevCount)

        adapter.destroyPooledWebView()
    }

    @Test
    fun `a second ACTION_DOWN inside the guard window must not corrupt cancellation`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val filesRoot = tempFolder.newFolder("overlay_race_second_down_files")
        val adapter = FoliateWebAdapter(activity, filesRoot)
        val tapSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()

        var nowMs = 1_000L
        var prevCount = 0
        var reportedGestureStartMs = -1L

        val webView = adapter.acquireWebView(activity)
        container.addView(webView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        webView.left = 0
        webView.top = 0
        webView.right = 1080
        webView.bottom = 2000
        webView.setOnTouchListener(
            ReaderTapZoneTouchListener(
                tapSlopPx = tapSlop,
                hasOverlayActive = { false },
                onPrevPage = { prevCount++ },
                onNextPage = {},
                onTapCenterZone = {},
                overlayTouchedSince = { since -> since == reportedGestureStartMs },
                clockMs = { nowMs },
            ),
        )
        Shadows.shadowOf(webView).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.UNKNOWN_TYPE, null),
        )

        fun touch(action: Int, atMs: Long, x: Float, y: Float) {
            val event = MotionEvent.obtain(atMs, atMs, action, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            webView.dispatchTouchEvent(event)
            event.recycle()
        }

        // 第一次轻点左缘排定翻页；JS 报告这次触摸落在浮层上。
        val downAt = nowMs
        touch(MotionEvent.ACTION_DOWN, downAt, 150f, 1200f)
        nowMs += 60L
        touch(MotionEvent.ACTION_UP, nowMs, 150f, 1200f)
        reportedGestureStartMs = downAt

        // 守卫窗口内开始第二次触摸，不应污染第一次的取消判定。
        nowMs += 30L
        touch(MotionEvent.ACTION_DOWN, nowMs, 500f, 1000f)

        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300L))
        assertEquals("a later ACTION_DOWN must not corrupt cancellation", 0, prevCount)

        adapter.destroyPooledWebView()
    }

    @Test
    fun `releaseToPool inside guard window cancels pending page turn`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val filesRoot = tempFolder.newFolder("release_during_guard_files")
        val adapter = FoliateWebAdapter(activity, filesRoot)
        val tapSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()

        var nowMs = 1_000L
        var prevCount = 0
        var nextCount = 0

        val webView = adapter.acquireWebView(activity)
        container.addView(webView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        webView.left = 0
        webView.top = 0
        webView.right = 1080
        webView.bottom = 2000
        webView.setOnTouchListener(
            ReaderTapZoneTouchListener(
                tapSlopPx = tapSlop,
                hasOverlayActive = { false },
                onPrevPage = { prevCount++ },
                onNextPage = { nextCount++ },
                onTapCenterZone = {},
                clockMs = { nowMs },
            ),
        )
        Shadows.shadowOf(webView).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.UNKNOWN_TYPE, null),
        )

        fun tap(x: Float, y: Float) {
            val downAt = nowMs
            val down = MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            webView.dispatchTouchEvent(down)
            down.recycle()
            nowMs += 60L
            val up = MotionEvent.obtain(downAt, nowMs, MotionEvent.ACTION_UP, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            webView.dispatchTouchEvent(up)
            up.recycle()
        }

        // Tap left edge, then detach via releaseToPool before 120ms elapses.
        tap(150f, 1200f)
        adapter.releaseToPool(webView)
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300L))
        assertEquals("releaseToPool inside guard window must cancel prev page turn", 0, prevCount)

        // Re-attach, tap right edge, then detach via releaseToPool before 120ms elapses.
        val reacquired = adapter.acquireWebView(activity)
        container.addView(reacquired, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        reacquired.left = 0
        reacquired.top = 0
        reacquired.right = 1080
        reacquired.bottom = 2000
        reacquired.setOnTouchListener(
            ReaderTapZoneTouchListener(
                tapSlopPx = tapSlop,
                hasOverlayActive = { false },
                onPrevPage = { prevCount++ },
                onNextPage = { nextCount++ },
                onTapCenterZone = {},
                clockMs = { nowMs },
            ),
        )
        Shadows.shadowOf(reacquired).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.UNKNOWN_TYPE, null),
        )
        tap(950f, 1200f)
        adapter.releaseToPool(reacquired)
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300L))
        assertEquals("releaseToPool inside guard window must cancel next page turn", 0, nextCount)

        adapter.destroyPooledWebView()
    }

    @Test
    fun `hasOverlayActive becoming true inside guard window cancels pending page turn`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val filesRoot = tempFolder.newFolder("overlay_active_during_guard_files")
        val adapter = FoliateWebAdapter(activity, filesRoot)
        val tapSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()

        var nowMs = 1_000L
        var prevCount = 0
        var overlayActive = false

        val webView = adapter.acquireWebView(activity)
        container.addView(webView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        webView.left = 0
        webView.top = 0
        webView.right = 1080
        webView.bottom = 2000
        webView.setOnTouchListener(
            ReaderTapZoneTouchListener(
                tapSlopPx = tapSlop,
                hasOverlayActive = { overlayActive },
                onPrevPage = { prevCount++ },
                onNextPage = {},
                onTapCenterZone = {},
                clockMs = { nowMs },
            ),
        )
        Shadows.shadowOf(webView).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.UNKNOWN_TYPE, null),
        )

        val downAt = nowMs
        val down = MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, 150f, 1200f, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.dispatchTouchEvent(down)
        down.recycle()
        nowMs += 60L
        val up = MotionEvent.obtain(downAt, nowMs, MotionEvent.ACTION_UP, 150f, 1200f, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.dispatchTouchEvent(up)
        up.recycle()

        // Overlay opens (e.g. footnote popover, selection menu, or sheet) inside the 120ms guard window.
        overlayActive = true
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300L))
        assertEquals("hasOverlayActive becoming true inside guard window must cancel page turn", 0, prevCount)

        adapter.destroyPooledWebView()
    }

    @Test
    fun `cancelPendingPageTurns with immediate pool reacquire within guard window cancels stale page turn`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val filesRoot = tempFolder.newFolder("cancel_and_reacquire_files")
        val adapter = FoliateWebAdapter(activity, filesRoot)
        val tapSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()

        var nowMs = 1_000L
        var oldPrevCount = 0

        val webView = adapter.acquireWebView(activity)
        container.addView(webView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        webView.left = 0
        webView.top = 0
        webView.right = 1080
        webView.bottom = 2000
        val oldListener = ReaderTapZoneTouchListener(
            tapSlopPx = tapSlop,
            hasOverlayActive = { false },
            onPrevPage = { oldPrevCount++ },
            onNextPage = {},
            onTapCenterZone = {},
            clockMs = { nowMs },
        )
        webView.setOnTouchListener(oldListener)
        Shadows.shadowOf(webView).setHitTestResult(
            ShadowWebView.createHitTestResult(WebView.HitTestResult.UNKNOWN_TYPE, null),
        )

        val downAt = nowMs
        val down = MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, 150f, 1200f, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.dispatchTouchEvent(down)
        down.recycle()
        nowMs += 60L
        val up = MotionEvent.obtain(downAt, nowMs, MotionEvent.ACTION_UP, 150f, 1200f, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.dispatchTouchEvent(up)
        up.recycle()

        // Cancel pending turns, release to pool, and immediately re-acquire & re-attach within 120ms.
        oldListener.cancelPendingPageTurns(webView)
        adapter.releaseToPool(webView)
        val reacquired = adapter.acquireWebView(activity)
        assertSame(webView, reacquired)
        container.addView(reacquired, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300L))
        assertEquals("stale page turn from old listener must stay cancelled after immediate re-attach", 0, oldPrevCount)

        adapter.destroyPooledWebView()
    }
}
