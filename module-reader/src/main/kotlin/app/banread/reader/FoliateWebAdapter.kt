package app.banread.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.net.Uri
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import app.banread.model.observability.BanReadLog
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import app.banread.model.BookRendererPort
import app.banread.model.BookSearchHit
import app.banread.model.NoteLogEntry
import app.banread.model.ReaderTheme
import app.banread.model.ReadingAnchor
import app.banread.model.observability.logFailure
import app.banread.reader.internal.JsAnchorPayload
import app.banread.reader.internal.JsAnnotationClickPayload
import app.banread.reader.internal.JsAnnotationPayload
import app.banread.reader.internal.JsFootnoteClickPayload
import app.banread.reader.internal.JsRelocatePayload
import app.banread.reader.internal.JsCompanionPinClickPayload
import app.banread.reader.internal.JsSearchResultsPayload
import app.banread.reader.internal.JsSelectionPayload
import app.banread.reader.internal.JsTapZonePayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * WebView-backed [BookRendererPort] driving the offline es2020-transpiled `foliate-js` bundle
 * via `WebViewAssetLoader` on `https://appassets.androidplatform.net/`.
 */
class FoliateWebAdapter(
    context: Context,
    private val filesRoot: File,
) : BookRendererPort {

    private val appContext = context.applicationContext ?: context
    private val contextWrapper = MutableContextWrapper(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _locationEvents = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 32)
    override val locationEvents: Flow<ReadingAnchor> = _locationEvents.asSharedFlow()

    private val _footnoteEvents = MutableSharedFlow<FootnoteClickEvent>(extraBufferCapacity = 16)
    val footnoteEvents: Flow<FootnoteClickEvent> = _footnoteEvents.asSharedFlow()

    private val _selectionEvents = MutableSharedFlow<TextSelectionEvent>(extraBufferCapacity = 16)
    val selectionEvents: Flow<TextSelectionEvent> = _selectionEvents.asSharedFlow()

    private val _companionPinEvents = MutableSharedFlow<CompanionPinClickEvent>(extraBufferCapacity = 16)
    val companionPinEvents: Flow<CompanionPinClickEvent> = _companionPinEvents.asSharedFlow()

    private val _tapZoneEvents = MutableSharedFlow<ReaderTapZone>(extraBufferCapacity = 16)
    val tapZoneEvents: Flow<ReaderTapZone> = _tapZoneEvents.asSharedFlow()

    private val _annotationClickEvents = MutableSharedFlow<AnnotationClickEvent>(extraBufferCapacity = 16)
    val annotationClickEvents: Flow<AnnotationClickEvent> = _annotationClickEvents.asSharedFlow()

    private val pendingSearches = ConcurrentHashMap<String, CompletableDeferred<JsSearchResultsPayload?>>()
    private val searchSeq = AtomicLong(0L)

    private val stateLock = Any()

    private data class StyleDispatchKey(
        val cssPayload: String,
        val effectiveMode: PaginationMode,
        val horizontalMarginDp: Float,
    )

    private sealed interface RendererState {
        val pendingScripts: List<String>

        data class Detached(
            override val pendingScripts: List<String> = emptyList(),
        ) : RendererState

        data class Attached(
            val webView: WebView,
            val bridgeReady: Boolean = false,
            override val pendingScripts: List<String> = emptyList(),
        ) : RendererState
    }

    private var rendererState: RendererState = RendererState.Detached()

    // Bumped on every acquire; a queued pool reset only applies while the epoch it captured still holds.
    private var attachmentEpoch = 0L

    @Volatile
    private var pooledWebView: WebView? = null

    @Volatile
    private var pooledBridgeReady: Boolean = false

    @Volatile
    private var requestedPaginationMode = PaginationMode.SLIDE

    @Volatile
    private var activeTheme = ReaderTheme.PAPER_LIGHT

    @Volatile
    private var lastCssPayload = ""

    @Volatile
    private var horizontalMarginDp = 20f

    @Volatile
    private var lastDispatchedStyleKey: StyleDispatchKey? = null

    private val assetLoader: WebViewAssetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
        .addPathHandler("/user-fonts/", CanonicalDirPathHandler(listOf(File(filesRoot, "fonts"))))
        .addPathHandler(
            "/books/",
            CanonicalDirPathHandler(listOf(File(filesRoot, "compiled"), File(filesRoot, "books"))),
        )
        .build()

    fun checkWebViewPackage(): WebViewPackageStatus {
        val pkg = runCatching { WebViewCompat.getCurrentWebViewPackage(appContext) }.getOrNull()
        return WebViewPackageStatus(
            packageName = pkg?.packageName,
            versionName = pkg?.versionName,
            isAvailable = pkg != null,
        )
    }

    fun prewarm(context: Context) {
        if (pooledWebView != null) return
        val runnable = {
            if (pooledWebView == null) {
                acquireWebView(context.applicationContext ?: appContext)
                contextWrapper.baseContext = appContext
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable()
        } else {
            mainHandler.post(runnable)
        }
    }

    fun acquireWebView(context: Context): WebView {
        contextWrapper.baseContext = context
        val existing = pooledWebView
        if (existing != null) {
            (existing.parent as? ViewGroup)?.removeView(existing)
            val queued = synchronized(stateLock) {
                attachmentEpoch += 1
                val pending = rendererState.pendingScripts
                val ready = pooledBridgeReady
                rendererState = RendererState.Attached(
                    webView = existing,
                    bridgeReady = ready,
                    pendingScripts = if (ready) emptyList() else pending,
                )
                if (ready) pending else emptyList()
            }
            if (queued.isNotEmpty()) {
                runOnMain {
                    for (next in queued) {
                        if (!isLive(existing)) return@runOnMain
                        existing.evaluateJavascript(next, null)
                    }
                }
            }
            return existing
        }

        val created = WebView(contextWrapper).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }
        synchronized(stateLock) { attachmentEpoch += 1 }
        pooledWebView = created
        pooledBridgeReady = false
        attachWebView(created)
        return created
    }

    fun releaseToPool(webView: WebView) {
        cancelPendingSearches()
        val resetScript =
            "window.BanReadBridge && window.BanReadBridge.resetTransientState && window.BanReadBridge.resetTransientState();"
        val detachEpoch: Long
        val shouldReset: Boolean
        synchronized(stateLock) {
            shouldReset = (rendererState as? RendererState.Attached)?.webView === webView && pooledBridgeReady
            if ((rendererState as? RendererState.Attached)?.webView === webView) {
                rendererState = RendererState.Detached()
            }
            detachEpoch = attachmentEpoch
        }
        // Reset and detach must happen in that order on the main thread, and only while the view is
        // still unused: if the pool handed it out again, the new screen owns its page state and its
        // Activity context, so neither the page nor baseContext may be touched.
        val retire = Runnable {
            val stillPooled = synchronized(stateLock) {
                pooledWebView === webView &&
                    rendererState is RendererState.Detached &&
                    attachmentEpoch == detachEpoch
            }
            if (stillPooled) {
                try {
                    webView.setOnTouchListener(null)
                    if (shouldReset) {
                        webView.evaluateJavascript(resetScript, null)
                    }
                    (webView.parent as? ViewGroup)?.removeView(webView)
                } finally {
                    contextWrapper.baseContext = appContext
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            retire.run()
        } else {
            mainHandler.post(retire)
        }
    }

    fun destroyPooledWebView() {
        mainHandler.removeCallbacksAndMessages(null)
        val existing = pooledWebView
        pooledWebView = null
        pooledBridgeReady = false
        lastDispatchedStyleKey = null
        if (existing != null) {
            synchronized(stateLock) {
                if ((rendererState as? RendererState.Attached)?.webView === existing) {
                    rendererState = RendererState.Detached()
                }
            }
            (existing.parent as? ViewGroup)?.removeView(existing)
            runCatching {
                existing.removeJavascriptInterface("BanReadNative")
                existing.stopLoading()
                existing.destroy()
            }.logFailure(TAG, "destroyPooledWebView")
        }
        contextWrapper.baseContext = appContext
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun attachWebView(webView: WebView) {
        lastDispatchedStyleKey = null
        synchronized(stateLock) {
            rendererState = RendererState.Attached(
                webView = webView,
                pendingScripts = rendererState.pendingScripts,
            )
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
        }

        webView.addJavascriptInterface(NativeJsBridge(webView), "BanReadNative")
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val req = request ?: return true
                val url = req.url ?: return true
                if (isAllowedAppAssetUrl(url)) return false
                if (!req.isForMainFrame && isAllowedAppSubframeBlobUrl(url)) return false
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val url = request?.url ?: return forbiddenResponse()
                return when {
                    isAllowedAppAssetUrl(url) ->
                        assetLoader.shouldInterceptRequest(url) ?: forbiddenResponse()
                    url.scheme.equals("blob", ignoreCase = true) ||
                        url.scheme.equals("data", ignoreCase = true) -> null
                    else -> forbiddenResponse()
                }
            }
        }
        webView.loadUrl(HOST_PAGE_URL)
    }

    private fun isAllowedAppAssetUrl(url: Uri): Boolean =
        url.scheme.equals("https", ignoreCase = true) &&
            url.host.equals(WebViewAssetLoader.DEFAULT_DOMAIN, ignoreCase = true) &&
            (url.port == -1 || url.port == 443)

    private fun isAllowedAppSubframeBlobUrl(url: Uri): Boolean {
        if (!url.scheme.equals("blob", ignoreCase = true)) return false
        val inner = url.schemeSpecificPart
            ?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?.let(Uri::parse)
            ?: return false
        return isAllowedAppAssetUrl(inner)
    }

    private fun forbiddenResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        403,
        "Forbidden",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

    fun detachWebView() {
        cancelPendingSearches()
        val webView: WebView?
        synchronized(stateLock) {
            webView = (rendererState as? RendererState.Attached)?.webView
            rendererState = RendererState.Detached()
        }
        mainHandler.removeCallbacksAndMessages(null)
        if (webView !== pooledWebView) {
            lastDispatchedStyleKey = null
            webView?.removeJavascriptInterface("BanReadNative")
        }
        // Detached readers must not keep the destroyed Activity alive through the context wrapper.
        contextWrapper.baseContext = appContext
    }

    fun setPaginationMode(mode: PaginationMode) {
        requestedPaginationMode = mode
        val effective = ThemePalette.effectivePaginationMode(activeTheme, mode)
        if (lastCssPayload.isNotEmpty()) {
            val key = StyleDispatchKey(lastCssPayload, effective, horizontalMarginDp)
            if (key == lastDispatchedStyleKey) return
            lastDispatchedStyleKey = key
            evaluateBridge(
                "window.BanReadBridge && window.BanReadBridge.updateStyles(${JSONObject.quote(lastCssPayload)}, ${JSONObject.quote(effective.name)}, $horizontalMarginDp);",
            )
        }
    }

    internal fun setPaginationModeContext(mode: PaginationMode) {
        requestedPaginationMode = mode
    }

    internal fun setThemeContext(theme: ReaderTheme) {
        activeTheme = theme
    }

    internal fun setHorizontalMarginDp(marginDp: Float) {
        horizontalMarginDp = marginDp.coerceAtLeast(0f)
    }

    fun prevPage() {
        evaluateBridge("window.BanReadBridge && window.BanReadBridge.prevPage();")
    }

    fun nextPage() {
        evaluateBridge("window.BanReadBridge && window.BanReadBridge.nextPage();")
    }

    fun setActiveBlock(blockId: String?) {
        val clean = blockId?.trim()?.takeIf { it.isNotEmpty() }
        val arg = clean?.let { JSONObject.quote(it) } ?: "null"
        evaluateBridge("window.BanReadBridge && window.BanReadBridge.setActiveBlock($arg);")
    }

    fun clearActiveBlock() {
        evaluateBridge("window.BanReadBridge && window.BanReadBridge.clearActiveBlock();")
    }

    fun setCompanionPins(pinsJson: String) {
        evaluateBridge("window.BanReadBridge && window.BanReadBridge.setCompanionPins(${JSONObject.quote(pinsJson)});")
    }

    override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) {
        val anchorArg = initialAnchor?.let {
            JSONObject.quote(json.encodeToString(JsAnchorPayload.serializer(), JsAnchorPayload.fromDomain(it)))
        } ?: "null"
        evaluateBridge(
            "window.BanReadBridge && window.BanReadBridge.openBook(${JSONObject.quote(compiledAssetRoot)}, $anchorArg);",
        )
    }

    override suspend fun navigate(anchor: ReadingAnchor) {
        navigateWithPulse(anchor, highlightPulseMs = 0L)
    }

    fun navigateWithPulse(anchor: ReadingAnchor, highlightPulseMs: Long) {
        val anchorJson = json.encodeToString(JsAnchorPayload.serializer(), JsAnchorPayload.fromDomain(anchor))
        evaluateBridge(
            "window.BanReadBridge && window.BanReadBridge.goToAnchor(${JSONObject.quote(anchorJson)}, $highlightPulseMs);",
        )
    }

    override suspend fun updateStyles(cssPayload: String) {
        lastCssPayload = cssPayload
        val effectiveMode = ThemePalette.effectivePaginationMode(activeTheme, requestedPaginationMode)
        val key = StyleDispatchKey(cssPayload, effectiveMode, horizontalMarginDp)
        if (key == lastDispatchedStyleKey) return
        lastDispatchedStyleKey = key
        evaluateBridge(
            "window.BanReadBridge && window.BanReadBridge.updateStyles(${JSONObject.quote(cssPayload)}, ${JSONObject.quote(effectiveMode.name)}, $horizontalMarginDp);",
        )
    }

    override suspend fun renderDecorations(annotations: List<NoteLogEntry>) {
        val payload = annotations.map { JsAnnotationPayload.fromDomain(it) }
        val encoded = json.encodeToString(ListSerializer(JsAnnotationPayload.serializer()), payload)
        evaluateBridge(
            "window.BanReadBridge && window.BanReadBridge.renderDecorations(${JSONObject.quote(encoded)});",
        )
    }

    suspend fun searchInBook(query: String, maxResults: Int = 100): List<BookSearchHit>? {
        val clean = query.trim()
        if (clean.isEmpty() || !isAttached()) return null
        val requestId = "req_${searchSeq.incrementAndGet()}"
        val deferred = CompletableDeferred<JsSearchResultsPayload?>()
        pendingSearches[requestId] = deferred
        try {
            evaluateBridge(
                "window.BanReadBridge && window.BanReadBridge.searchInBook(" +
                    "${JSONObject.quote(clean)}, ${JSONObject.quote(requestId)}, $maxResults);",
            )
            val payload = withTimeoutOrNull(SEARCH_TIMEOUT_MS) { deferred.await() }
            if (payload == null || !payload.supported) return null
            return payload.results.map { it.toDomain() }
        } finally {
            pendingSearches.remove(requestId)
        }
    }

    fun clearSearch() {
        cancelPendingSearches()
        evaluateBridge("window.BanReadBridge && window.BanReadBridge.clearSearch();")
    }

    private fun cancelPendingSearches() {
        if (pendingSearches.isEmpty()) return
        val pending = pendingSearches.values.toList()
        pendingSearches.clear()
        pending.forEach { it.complete(null) }
    }

    private fun evaluateBridge(script: String) {
        val webViewToRun: WebView? = synchronized(stateLock) {
            when (val state = rendererState) {
                is RendererState.Detached -> {
                    rendererState = state.copy(pendingScripts = state.pendingScripts + script)
                    null
                }
                is RendererState.Attached -> {
                    if (state.bridgeReady) {
                        state.webView
                    } else {
                        rendererState = state.copy(pendingScripts = state.pendingScripts + script)
                        null
                    }
                }
            }
        }
        if (webViewToRun != null) {
            runOnMain {
                if (!isLive(webViewToRun)) return@runOnMain
                webViewToRun.evaluateJavascript(script, null)
            }
        }
    }

    private fun flushPendingScriptsOnMain(webView: WebView) {
        if (webView === pooledWebView) {
            pooledBridgeReady = true
        }
        val queued = synchronized(stateLock) {
            val state = rendererState as? RendererState.Attached ?: return
            if (state.webView !== webView) return
            rendererState = state.copy(bridgeReady = true, pendingScripts = emptyList())
            state.pendingScripts
        }
        for (next in queued) {
            if (!isLive(webView)) return
            webView.evaluateJavascript(next, null)
        }
    }

    private fun isLive(webView: WebView): Boolean = synchronized(stateLock) {
        (rendererState as? RendererState.Attached)?.webView === webView
    }

    private fun isAttached(): Boolean = synchronized(stateLock) {
        rendererState is RendererState.Attached
    }

    private fun runOnMain(block: () -> Unit) {
        if (!isAttached()) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post {
                if (!isAttached()) return@post
                block()
            }
        }
    }

    private inner class NativeJsBridge(
        private val webView: WebView,
    ) {
        @JavascriptInterface
        fun onBridgeReady(unused: String) {
            mainHandler.post {
                flushPendingScriptsOnMain(webView)
            }
        }

        @JavascriptInterface
        fun onRelocated(payloadJson: String) {
            if (!isLive(webView)) return
            runCatching {
                val parsed = json.decodeFromString(JsRelocatePayload.serializer(), payloadJson)
                _locationEvents.tryEmit(parsed.toDomain())
            }.logFailure(TAG, "parse onRelocated payload")
        }

        @JavascriptInterface
        fun onFootnoteClicked(payloadJson: String) {
            if (!isLive(webView)) return
            runCatching {
                val parsed = json.decodeFromString(JsFootnoteClickPayload.serializer(), payloadJson)
                _footnoteEvents.tryEmit(parsed.toDomain())
            }.logFailure(TAG, "parse onFootnoteClicked payload")
        }

        @JavascriptInterface
        fun onSelectionChanged(payloadJson: String) {
            if (!isLive(webView)) return
            runCatching {
                val parsed = json.decodeFromString(JsSelectionPayload.serializer(), payloadJson)
                _selectionEvents.tryEmit(parsed.toDomain())
            }.logFailure(TAG, "parse onSelectionChanged payload")
        }

        @JavascriptInterface
        fun onCompanionPinClicked(payloadJson: String) {
            if (!isLive(webView)) return
            runCatching {
                val dto = json.decodeFromString(JsCompanionPinClickPayload.serializer(), payloadJson)
                if (Regex("^B\\d+$").matches(dto.blockId)) {
                    _companionPinEvents.tryEmit(
                        CompanionPinClickEvent(
                            ordinal = app.banread.model.ChapterOrdinal(maxOf(1, dto.ordinal)),
                            blockId = app.banread.model.BlockId(dto.blockId),
                            toolId = dto.toolId?.takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }.onFailure { err ->
                BanReadLog.w(TAG, "Failed to parse companion pin payload", err)
            }
        }

        @JavascriptInterface
        fun onTapZone(payloadJson: String) {
            if (!isLive(webView)) return
            val zone = runCatching {
                json.decodeFromString(JsTapZonePayload.serializer(), payloadJson).toDomain()
            }.logFailure(TAG, "parse onTapZone payload").getOrNull() ?: return
            _tapZoneEvents.tryEmit(zone)
        }

        @JavascriptInterface
        fun onAnnotationClicked(payloadJson: String) {
            if (!isLive(webView)) return
            val payload = runCatching {
                json.decodeFromString(JsAnnotationClickPayload.serializer(), payloadJson)
            }.logFailure(TAG, "parse onAnnotationClicked payload").getOrNull() ?: return
            val noteId = payload.noteId.trim()
            if (noteId.isEmpty()) return
            _annotationClickEvents.tryEmit(AnnotationClickEvent(noteId = noteId))
        }

        @JavascriptInterface
        fun onSearchResults(payloadJson: String) {
            if (!isLive(webView)) return
            val payload = runCatching {
                json.decodeFromString(JsSearchResultsPayload.serializer(), payloadJson)
            }.logFailure(TAG, "parse onSearchResults payload").getOrNull() ?: return
            pendingSearches[payload.requestId]?.complete(payload)
        }

        @JavascriptInterface
        fun onError(message: String) {
            if (!isLive(webView)) return
            BanReadLog.e(TAG, "JS error: $message")
        }
    }

    private class CanonicalDirPathHandler(
        private val roots: List<File>,
    ) : WebViewAssetLoader.PathHandler {

        override fun handle(path: String): WebResourceResponse? {
            val cleanRel = path.trimStart('/')
            if (cleanRel.isEmpty() || cleanRel.contains("..")) return null

            for (root in roots) {
                val rootCanonical = runCatching { root.canonicalFile.toPath() }.getOrNull() ?: continue
                val candidate = File(root, cleanRel)
                val candCanonical = runCatching { candidate.canonicalFile.toPath() }.getOrNull() ?: continue
                if (!candCanonical.startsWith(rootCanonical) || !candidate.isFile) continue
                val mime = guessMimeType(candidate.name)
                return WebResourceResponse(mime, "UTF-8", FileInputStream(candidate))
            }
            return null
        }

        private fun guessMimeType(name: String): String = when (name.substringAfterLast('.').lowercase()) {
            "xhtml" -> "application/xhtml+xml"
            "html", "htm" -> "text/html"
            "js", "mjs" -> "application/javascript"
            "css" -> "text/css"
            "opf", "xml", "ncx" -> "application/xml"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "ttc" -> "font/collection"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "epub" -> "application/epub+zip"
            else -> "application/octet-stream"
        }
    }

    companion object {
        private const val TAG = "BanReadReader"
        private const val SEARCH_TIMEOUT_MS = 2500L
        const val HOST_PAGE_URL = "https://appassets.androidplatform.net/assets/reader/reader_host.html"
    }
}
