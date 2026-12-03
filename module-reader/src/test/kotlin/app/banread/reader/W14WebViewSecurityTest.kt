package app.banread.reader

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W14WebViewSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun attach(): WebView {
        val adapter = FoliateWebAdapter(context, tempFolder.newFolder("reader_root"))
        val webView = WebView(context)
        adapter.attachWebView(webView)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        return webView
    }

    private fun request(url: String): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    @Test
    fun `attach hardens web settings against file and mixed content access`() {
        val webView = attach()
        val settings = webView.settings
        assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, settings.mixedContentMode)
        assertFalse(settings.allowFileAccess)
        assertFalse(settings.allowContentAccess)
        @Suppress("DEPRECATION")
        assertFalse(settings.allowFileAccessFromFileURLs)
        @Suppress("DEPRECATION")
        assertFalse(settings.allowUniversalAccessFromFileURLs)
        assertNotNull(Shadows.shadowOf(webView).webViewClient)
    }

    @Test
    fun `external navigations are blocked and only the asset host is allowed`() {
        val client = Shadows.shadowOf(attach()).webViewClient
        val blocked = listOf(
            "https://evil.example.com/steal",
            "http://example.com/",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "intent://scan/#Intent;scheme=zxing;end",
            "content://com.android.providers.media/track",
            "data:text/html,<script>alert(1)</script>",
            "mailto:someone@example.com",
            "tel:+10000000000",
        )
        blocked.forEach { url ->
            assertTrue("expected $url to be blocked", client.shouldOverrideUrlLoading(null, request(url)))
        }
        assertFalse(
            client.shouldOverrideUrlLoading(
                null,
                request("https://appassets.androidplatform.net/assets/reader/reader_host.html"),
            ),
        )
    }

    @Test
    fun `subresource requests from hostile origins are rejected with 403`() {
        val client = Shadows.shadowOf(attach()).webViewClient
        assertEquals(403, client.shouldInterceptRequest(null, request("https://tracker.evil.com/pixel.png"))?.statusCode)
        assertEquals(403, client.shouldInterceptRequest(null, request("http://192.168.1.1/admin"))?.statusCode)
        assertEquals(403, client.shouldInterceptRequest(null, request("file:///etc/passwd"))?.statusCode)
        assertNull(client.shouldInterceptRequest(null, request("blob:https://appassets.androidplatform.net/abc")))
        assertNull(client.shouldInterceptRequest(null, request("data:image/png;base64,AAAA")))
    }

    @Test
    fun `reader host csp forbids inline script but keeps inline styles for foliate`() {
        val html = assetFile("reader/reader_host.html").readText()
        val csp = Regex("""Content-Security-Policy"\s+content="([^"]+)"""")
            .find(html)?.groupValues?.get(1)
        assertNotNull(csp)
        val scriptSrc = csp!!.split(';').first { it.trim().startsWith("script-src") }
        assertFalse(scriptSrc, scriptSrc.contains("'unsafe-inline'"))
        val styleSrc = csp.split(';').first { it.trim().startsWith("style-src") }
        assertTrue(styleSrc, styleSrc.contains("'unsafe-inline'"))
        assertTrue(csp.contains("object-src 'none'"))
        assertTrue(csp.contains("base-uri 'self'"))
    }

    @Test
    fun `go to anchor escapes css selector injection through the public bridge`() {
        val script = tempFolder.newFile("bridge_escape_check.js")
        script.writeText(
            """
            const fs = require('fs');
            const vm = require('vm');
            const source = fs.readFileSync(process.argv[2], 'utf8');
            const payload = 'B01"], body[x="1';

            function makeSandbox(useCssEscape) {
              const seen = { selectors: [], escapeArgs: [] };
              const doc = {
                querySelector(sel) { seen.selectors.push(sel); return null; },
                getElementById() { return null; },
                querySelectorAll() { return []; },
                addEventListener() {},
                createElement() { return { style: {}, setAttribute() {}, appendChild() {}, addEventListener() {} }; },
                body: { appendChild() {}, getAttribute() { return null; }, style: {} },
                documentElement: { style: { setProperty() {} } },
              };
              const renderer = {
                setStyles() {},
                setAttribute() {},
                addEventListener() {},
                removeEventListener() {},
                getContents() { return [{ index: 0, doc }]; },
                goTo(opts) {
                  if (opts && typeof opts.anchor === 'function') opts.anchor(doc);
                  return Promise.resolve();
                },
              };
              class FakeView {
                constructor() {
                  this.listeners = {};
                  this.book = { sections: [{ id: 'OEBPS/ch_01.xhtml' }] };
                  this.renderer = renderer;
                  this.style = { setProperty() {} };
                }
                addEventListener(type, fn) { (this.listeners[type] = this.listeners[type] || []).push(fn); }
                appendChild() {}
                setAttribute() {}
                remove() {}
                open() { return Promise.resolve(); }
                init() { return Promise.resolve(); }
                close() {}
                resolveNavigation() { return null; }
              }
              const sandbox = {
                console,
                setTimeout: (fn) => setTimeout(fn, 0),
                clearTimeout,
                requestAnimationFrame: (fn) => setTimeout(fn, 0),
                Map, Set, Promise, JSON, Math, RegExp, Date, Number, String, Object, Array,
                document: {
                  getElementById: () => ({ appendChild() {} }),
                  createElement: () => new FakeView(),
                  addEventListener() {},
                  body: doc.body,
                  documentElement: doc.documentElement,
                },
                BanReadNative: new Proxy({}, { get: () => () => {} }),
                Foliate: { EPUB: class { init() { return Promise.resolve({ sections: [{ id: 'OEBPS/ch_01.xhtml' }] }); } } },
              };
              sandbox.window = sandbox;
              sandbox.innerWidth = 800;
              sandbox.innerHeight = 600;
              sandbox.devicePixelRatio = 1;
              sandbox.navigator = { userAgent: 'w14-test' };
              sandbox.globalThis = sandbox;
              if (useCssEscape) {
                sandbox.CSS = {
                  escape(str) {
                    seen.escapeArgs.push(String(str));
                    return 'ESC(' + String(str).replace(/[^A-Za-z0-9_-]/g, '_') + ')';
                  },
                };
              }
              vm.createContext(sandbox);
              vm.runInContext(source, sandbox, { filename: 'reader_bridge.js' });
              return { bridge: sandbox.BanReadBridge, seen };
            }

            (async () => {
              const withCss = makeSandbox(true);
              await withCss.bridge.openBook('https://appassets.androidplatform.net/books/B_W14/');
              await withCss.bridge.goToAnchor(JSON.stringify({ ordinal: 1, blockId: payload }), 0);
              if (withCss.seen.escapeArgs.length === 0) { console.error('CSS.escape was not used'); process.exit(3); }
              if (withCss.seen.escapeArgs[0] !== payload) { console.error('CSS.escape got: ' + withCss.seen.escapeArgs[0]); process.exit(4); }
              const escapedSelector = withCss.seen.selectors[0] || '';
              if (escapedSelector.indexOf('ESC(') < 0) { console.error('selector was not escaped: ' + escapedSelector); process.exit(5); }
              if (escapedSelector.indexOf('body[x=') >= 0) { console.error('injected attribute survived: ' + escapedSelector); process.exit(6); }

              const plain = makeSandbox(false);
              await plain.bridge.openBook('https://appassets.androidplatform.net/books/B_W14/');
              await plain.bridge.goToAnchor(JSON.stringify({ ordinal: 1, blockId: payload }), 0);
              const rawSelector = plain.seen.selectors[0] || '';
              if (!/\\"/.test(rawSelector)) { console.error('quote was not escaped: ' + rawSelector); process.exit(7); }
              const expected = '[data-block-id="B01\\"\\], body\\[x=\\"1"]';
              if (rawSelector !== expected) { console.error('unexpected escaping: ' + rawSelector); process.exit(8); }
              if (rawSelector.indexOf('body[x="1') >= 0) { console.error('injected attribute present: ' + rawSelector); process.exit(9); }
              console.log('ok');
            })().catch((err) => { console.error(err && err.stack ? err.stack : err); process.exit(10); });
            """.trimIndent(),
        )
        val process = ProcessBuilder(
            "node",
            script.absolutePath,
            assetFile("reader/reader_bridge.js").absolutePath,
        ).redirectErrorStream(true).start()
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        assertEquals(output, 0, process.waitFor())
        assertTrue(output, output.contains("ok"))
    }

    @Test
    fun `app asset host with a non standard port is blocked`() {
        val webView = attach()
        val client = Shadows.shadowOf(webView).webViewClient

        assertTrue(client.shouldOverrideUrlLoading(webView, request("https://appassets.androidplatform.net:8443/reader/reader_host.html")))
        val response = client.shouldInterceptRequest(webView, request("https://appassets.androidplatform.net:8443/reader/reader_host.html"))
        assertNotNull(response)
        assertEquals(403, response!!.statusCode)
    }

    private fun assetFile(relative: String): File {
        val fromRepo = File("src/main/assets/$relative")
        if (fromRepo.exists()) return fromRepo
        return File("module-reader/src/main/assets/$relative")
    }
}
