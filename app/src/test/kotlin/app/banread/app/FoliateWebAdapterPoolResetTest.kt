package app.banread.app

import android.app.Activity
import android.content.ContextWrapper
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import app.banread.reader.FoliateWebAdapter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FoliateWebAdapterPoolResetTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `detachWebView releases the destroyed activity context`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val adapter = FoliateWebAdapter(activity, tempFolder.newFolder("detach_context"))
        val webView = adapter.acquireWebView(activity)
        assertSame(activity, (webView.context as ContextWrapper).baseContext)

        adapter.detachWebView()

        assertSame(activity.applicationContext, (webView.context as ContextWrapper).baseContext)
    }

    @Test
    fun `deferred pool retire is dropped when the webview is acquired again first`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val adapter = FoliateWebAdapter(activity, tempFolder.newFolder("pool_reset"))
        val webView = adapter.acquireWebView(activity)
        container.addView(webView, FrameLayout.LayoutParams(1080, 2000))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val touchListener = View.OnTouchListener { _, _ -> false }
        webView.setOnTouchListener(touchListener)

        // Released from a worker thread: the reset/remove runnable is only queued.
        val releaser = Thread { adapter.releaseToPool(webView) }
        releaser.start()
        releaser.join()

        // The pool hands the same instance to a new screen before the queue drains.
        val nextActivity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val reAcquired = adapter.acquireWebView(nextActivity)
        assertSame(webView, reAcquired)
        val newListener = View.OnTouchListener { _, _ -> false }
        reAcquired.setOnTouchListener(newListener)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertSame(newListener, Shadows.shadowOf(reAcquired).onTouchListener)
        // The stale retire must not clear the new screen's Activity context either.
        assertSame(nextActivity, (reAcquired.context as ContextWrapper).baseContext)
        // acquireWebView pulls the instance out of the old hierarchy; nothing may retire it afterwards.
        assertNull(reAcquired.parent)
    }

    @Test
    fun `releaseToPool on the main thread detaches the view and resets the context`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val container = FrameLayout(activity)
        activity.setContentView(container)
        val adapter = FoliateWebAdapter(activity, tempFolder.newFolder("pool_main"))
        val webView = adapter.acquireWebView(activity)
        container.addView(webView, FrameLayout.LayoutParams(1080, 2000))

        adapter.releaseToPool(webView)

        assertFalse(webView.isAttachedToWindow)
        assertSame(activity.applicationContext, (webView.context as ContextWrapper).baseContext)
        assertTrue(container.childCount == 0)
    }
}
