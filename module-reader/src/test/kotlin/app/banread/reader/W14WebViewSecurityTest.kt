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
    fun `go to anchor escapes css selector injection in block ids`() {
        val node = File("/home/shike/.local/share/pi-node/current/bin/node")
        assertTrue("node binary is required at $node", node.canExecute())
        val script = tempFolder.newFile("bridge_escape_check.js")
        script.writeText(
            """
            const fs = require('fs');
            const vm = require('vm');
            const source = fs.readFileSync(process.argv[2], 'utf8');
            const startMarker = 'function escapeCssValue(raw)';
            const start = source.indexOf(startMarker);
            if (start < 0) { console.error('escapeCssValue missing'); process.exit(2); }
            let depth = 0, end = -1;
            for (let i = start; i < source.length; i++) {
                const ch = source[i];
                if (ch === '{') depth++;
                else if (ch === '}' && --depth === 0) { end = i + 1; break; }
            }
            const fnText = source.slice(start, end);
            const payload = 'B01"], body[x="1';
            const plain = vm.runInNewContext('(function(){' + fnText + '; return escapeCssValue;})()', {});
            const escaped = plain(payload);
            if (escaped === payload) { console.error('unescaped: ' + escaped); process.exit(3); }
            if (!escaped.includes('\\')) { console.error('no backslash escape: ' + escaped); process.exit(4); }
            const withCss = vm.runInNewContext('(function(){' + fnText + '; return escapeCssValue;})()',
                { CSS: { escape: (s) => 'CSS_ESCAPED(' + s + ')' } });
            if (withCss(payload) !== 'CSS_ESCAPED(' + payload + ')') { console.error('CSS.escape not used'); process.exit(5); }
            if (!source.includes("escapeCssValue(anchor.blockId)")) { console.error('goToAnchor not escaped'); process.exit(6); }
            console.log('ok');
            """.trimIndent(),
        )
        val process = ProcessBuilder(
            node.absolutePath,
            script.absolutePath,
            assetFile("reader/reader_bridge.js").absolutePath,
        ).redirectErrorStream(true).start()
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        assertEquals(output, 0, process.waitFor())
        assertTrue(output, output.contains("ok"))
    }

    private fun assetFile(relative: String): File {
        val fromRepo = File("src/main/assets/$relative")
        if (fromRepo.exists()) return fromRepo
        return File("module-reader/src/main/assets/$relative")
    }
}
