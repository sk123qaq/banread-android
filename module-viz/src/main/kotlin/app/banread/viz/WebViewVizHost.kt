package app.banread.viz

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import app.banread.model.AuditedArtifact
import app.banread.model.ReaderTheme
import app.banread.model.VizHost
import app.banread.model.VizHostEvent
import app.banread.model.observability.logFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** 导出位图的最大高度，超出部分裁切以避免 OOM。 */
internal const val MAX_EXPORT_HEIGHT_PX = 4096

/** 导出位图尺寸（物理像素）与 CSS 滚动上限。 */
internal data class VizExportSizing(
    val widthPx: Int,
    val heightPx: Int,
    val scale: Float,
    val maxCssScroll: Int,
)

/** CSS 像素到物理像素的换算：WebView.draw 与位图都用物理像素。 */
internal fun computeVizExportSizing(
    viewWidthPx: Int,
    viewHeightPx: Int,
    cssClientWidth: Int,
    cssClientHeight: Int,
    cssScrollHeight: Int,
    maxHeightPx: Int = MAX_EXPORT_HEIGHT_PX,
): VizExportSizing? {
    if (viewWidthPx <= 0 || viewHeightPx <= 0 || cssClientWidth <= 0 || cssClientHeight <= 0) return null
    val scale = viewWidthPx.toFloat() / cssClientWidth.toFloat()
    val heightPx = (cssScrollHeight.coerceAtLeast(cssClientHeight) * scale)
        .roundToInt()
        .coerceAtLeast(viewHeightPx)
        .coerceAtMost(maxHeightPx)
    return VizExportSizing(
        widthPx = viewWidthPx,
        heightPx = heightPx,
        scale = scale,
        maxCssScroll = (cssScrollHeight - cssClientHeight).coerceAtLeast(0),
    )
}

/** 当前切片在目标位图中的顶部；末片按底端对齐钳位。 */
internal fun computeTileDestTopPx(
    actualCssY: Int,
    scale: Float,
    viewHeightPx: Int,
    targetHeightPx: Int,
): Int = (actualCssY * scale)
    .roundToInt()
    .coerceIn(0, (targetHeightPx - viewHeightPx).coerceAtLeast(0))

/**
 * Production [VizHost] backed by a single pooled offline [WebView] in [VizWebViewPool].
 * Queues the latest [renderArtifact] until `host_ready` arrives and supports live theme-only updates.
 */
class WebViewVizHost(
    private val webViewPool: VizWebViewPool,
    private val mainPoster: ((() -> Unit) -> Unit)? = null,
) : VizHost {

    constructor(context: Context) : this(VizWebViewPool(context))

    private data class PendingRender(
        val artifact: AuditedArtifact,
        val theme: ReaderTheme,
    )

    private val lock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var hostCallback: ((VizHostEvent) -> Unit)? = null

    @Volatile
    private var hostReady: Boolean = false

    private var pendingRender: PendingRender? = null
    private var lastRenderedArtifact: AuditedArtifact? = null
    private var lastRenderedTheme: ReaderTheme? = null
    private var viewportMode: VizViewportMode = VizViewportMode.COMPACT

    internal fun currentViewportMode(): VizViewportMode = synchronized(lock) { viewportMode }

    override fun attachWebView(hostCallback: (VizHostEvent) -> Unit) {
        this.hostCallback = hostCallback
        webViewPool.setMessageHandler(::onRawBridgeMessage)
        postToMain {
            webViewPool.ensureInitialized()
        }
    }

    fun acquireWebView(context: Context): WebView {
        webViewPool.setMessageHandler(::onRawBridgeMessage)
        return webViewPool.acquireWebView(context)
    }

    fun detachWebView() {
        webViewPool.detachWebView()
    }

    fun setFullscreenMode(enabled: Boolean) {
        val nextMode = if (enabled) VizViewportMode.FULLSCREEN else VizViewportMode.COMPACT
        val shouldDispatch: Boolean
        synchronized(lock) {
            viewportMode = nextMode
            shouldDispatch = hostReady
        }
        if (shouldDispatch) {
            dispatchViewportMode(nextMode)
        }
    }

    override suspend fun renderArtifact(artifact: AuditedArtifact, theme: ReaderTheme) {
        val action: DispatchAction
        synchronized(lock) {
            if (!hostReady) {
                pendingRender = PendingRender(artifact, theme)
                action = DispatchAction.None
            } else if (lastRenderedArtifact == artifact) {
                if (lastRenderedTheme != theme) {
                    lastRenderedTheme = theme
                    action = DispatchAction.ThemeOnly(theme)
                } else {
                    action = DispatchAction.None
                }
            } else {
                lastRenderedArtifact = artifact
                lastRenderedTheme = theme
                action = DispatchAction.FullRender(artifact, theme)
            }
        }
        executeAction(action)
    }

    suspend fun updateTheme(theme: ReaderTheme) {
        val action: DispatchAction
        synchronized(lock) {
            if (!hostReady) {
                pendingRender = pendingRender?.copy(theme = theme)
                lastRenderedTheme = theme
                action = DispatchAction.None
            } else {
                lastRenderedTheme = theme
                action = DispatchAction.ThemeOnly(theme)
            }
        }
        executeAction(action)
    }

    /**
     * 导出当前图谱为 PNG：主线程原生 `WebView.draw` 分页拼接，背景使用主题纸张色，
     * 导出期间隐藏缩放/检视浮层，结束后恢复缩放与滚动位置。
     */
    suspend fun captureDiagramPng(theme: ReaderTheme): ByteArray? {
        val webView = webViewPool.currentWebViewOrNull() ?: return null
        val backgroundColor = runCatching {
            Color.parseColor(VizThemeTokens.resolve(theme).cssVariables["--paper-reading"] ?: "#FFFFFF")
        }.getOrDefault(Color.WHITE)

        val bitmap = withContext(Dispatchers.Main) {
            try {
                val frame = withTimeoutOrNull(EXPORT_TIMEOUT_MS) {
                    evaluateJson(webView, "JSON.stringify(window.BanReadVizHost.beginExportCapture())")
                } ?: return@withContext null
                val cssClientHeight = frame.optInt("clientHeight", 0)
                val sizing = computeVizExportSizing(
                    viewWidthPx = webView.width,
                    viewHeightPx = webView.height,
                    cssClientWidth = frame.optInt("clientWidth", 0),
                    cssClientHeight = cssClientHeight,
                    cssScrollHeight = frame.optInt("scrollHeight", 0),
                ) ?: return@withContext null

                val output = Bitmap.createBitmap(sizing.widthPx, sizing.heightPx, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(output)
                    canvas.drawColor(backgroundColor)

                    var nextCssY = 0
                    var lastActualCssY = -1
                    while (true) {
                        val clampedCssY = nextCssY.coerceAtMost(sizing.maxCssScroll)
                        val actualCssY = evaluateInt(
                            webView,
                            "window.BanReadVizHost && window.BanReadVizHost.setExportScrollTop($clampedCssY);",
                        ) ?: clampedCssY
                        webView.invalidate()
                        withTimeoutOrNull(EXPORT_TIMEOUT_MS) { awaitNextFrame(webView) }

                        val destTopPx = computeTileDestTopPx(
                            actualCssY = actualCssY,
                            scale = sizing.scale,
                            viewHeightPx = webView.height,
                            targetHeightPx = sizing.heightPx,
                        )
                        canvas.save()
                        canvas.clipRect(0, destTopPx, sizing.widthPx, minOf(destTopPx + webView.height, sizing.heightPx))
                        canvas.translate(0f, destTopPx.toFloat())
                        webView.draw(canvas)
                        canvas.restore()

                        if (clampedCssY >= sizing.maxCssScroll ||
                            actualCssY <= lastActualCssY ||
                            destTopPx + webView.height >= sizing.heightPx
                        ) {
                            break
                        }
                        lastActualCssY = actualCssY
                        nextCssY = actualCssY + cssClientHeight
                    }
                    output
                } catch (t: Throwable) {
                    output.recycle()
                    throw t
                }
            } finally {
                withTimeoutOrNull(EXPORT_TIMEOUT_MS) {
                    evaluateJson(webView, "window.BanReadVizHost && window.BanReadVizHost.endExportCapture();")
                }
            }
        } ?: return null

        return withContext(Dispatchers.Default) {
            val bytes = ByteArrayOutputStream()
            val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
            bitmap.recycle()
            if (ok) bytes.toByteArray() else null
        }
    }

    private suspend fun evaluateInt(webView: WebView, script: String): Int? =
        withTimeoutOrNull(EXPORT_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                postToMain {
                    webView.evaluateJavascript(script) { raw ->
                        val decoded = runCatching { JSONTokener(raw).nextValue() }
                            .logFailure("WebViewVizHost", "evaluateInt parse")
                            .getOrNull()
                        val value = when (decoded) {
                            is Number -> decoded.toInt()
                            is String -> decoded.trim().toDoubleOrNull()?.roundToInt()
                            else -> null
                        }
                        if (continuation.isActive) continuation.resume(value)
                    }
                }
            }
        }

    private suspend fun evaluateJson(webView: WebView, script: String): JSONObject? =
        suspendCancellableCoroutine { continuation ->
            postToMain {
                webView.evaluateJavascript(script) { raw ->
                    val parsed = runCatching {
                        val decoded = JSONTokener(raw).nextValue()
                        when (decoded) {
                            is String -> JSONObject(decoded)
                            is JSONObject -> decoded
                            else -> null
                        }
                    }.logFailure("WebViewVizHost", "evaluateJson parse").getOrNull()
                    if (continuation.isActive) continuation.resume(parsed)
                }
            }
        }

    private suspend fun awaitNextFrame(webView: WebView) =
        suspendCancellableCoroutine { continuation ->
            postToMain {
                webView.postOnAnimation {
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
        }

    fun release() {
        synchronized(lock) {
            hostReady = false
            pendingRender = null
            lastRenderedArtifact = null
            lastRenderedTheme = null
            viewportMode = VizViewportMode.COMPACT
        }
        hostCallback = null
        webViewPool.setMessageHandler(null)
        postToMain {
            webViewPool.release()
        }
    }

    internal fun handleBridgeSignalForTest(rawJson: String) {
        onRawBridgeMessage(rawJson)
    }

    private fun onRawBridgeMessage(rawJson: String) {
        when (val signal = VizBridgeMessageParser.parse(rawJson)) {
            VizBridgeSignal.HostReady -> flushOnHostReady()
            is VizBridgeSignal.RenderReady -> dispatchHostEvent(
                VizHostEvent.Rendered(widthDp = signal.width, heightDp = signal.height),
            )
            is VizBridgeSignal.Event -> {
                if (signal.hostEvent is VizHostEvent.Error) {
                    synchronized(lock) {
                        lastRenderedArtifact = null
                    }
                }
                dispatchHostEvent(signal.hostEvent)
            }
            is VizBridgeSignal.Ignored -> Unit
        }
    }

    private fun flushOnHostReady() {
        val pending: PendingRender?
        val modeToApply: VizViewportMode
        val themeOnlyToApply: ReaderTheme?
        synchronized(lock) {
            hostReady = true
            pending = pendingRender
            pendingRender = null
            modeToApply = viewportMode
            if (pending != null) {
                lastRenderedArtifact = pending.artifact
                lastRenderedTheme = pending.theme
                themeOnlyToApply = null
            } else {
                themeOnlyToApply = lastRenderedTheme
            }
        }

        if (modeToApply != VizViewportMode.COMPACT) {
            dispatchViewportMode(modeToApply)
        }
        if (pending != null) {
            dispatchFullRender(pending.artifact, pending.theme)
        } else if (themeOnlyToApply != null) {
            dispatchThemeOnly(themeOnlyToApply)
        }
    }

    private fun executeAction(action: DispatchAction) {
        when (action) {
            DispatchAction.None -> Unit
            is DispatchAction.ThemeOnly -> dispatchThemeOnly(action.theme)
            is DispatchAction.FullRender -> dispatchFullRender(action.artifact, action.theme)
        }
    }

    private fun dispatchFullRender(artifact: AuditedArtifact, theme: ReaderTheme) {
        val artifactJson = VizPayloadSerializer.serializeArtifact(artifact)
        val themeJson = VizThemeTokens.toJson(theme)
        val script =
            "window.BanReadVizHost && window.BanReadVizHost.renderArtifact(" +
                "${JSONObject.quote(artifactJson)}, ${JSONObject.quote(themeJson)});"
        postToMain {
            webViewPool.evaluateJavascript(script)
        }
    }

    private fun dispatchThemeOnly(theme: ReaderTheme) {
        val themeJson = VizThemeTokens.toJson(theme)
        val script =
            "window.BanReadVizHost && window.BanReadVizHost.applyTheme(${JSONObject.quote(themeJson)});"
        postToMain {
            webViewPool.evaluateJavascript(script)
        }
    }

    private fun dispatchViewportMode(mode: VizViewportMode) {
        val script =
            "window.BanReadVizHost && window.BanReadVizHost.setViewportMode(${JSONObject.quote(mode.wireValue)});"
        postToMain {
            webViewPool.evaluateJavascript(script)
        }
    }

    private fun dispatchHostEvent(event: VizHostEvent) {
        val cb = hostCallback ?: return
        postToMain {
            cb.invoke(event)
        }
    }

    private fun postToMain(block: () -> Unit) {
        val customPoster = mainPoster
        if (customPoster != null) {
            customPoster(block)
            return
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private companion object {
        private const val EXPORT_TIMEOUT_MS = 2_000L
    }

    private sealed interface DispatchAction {
        data object None : DispatchAction
        data class ThemeOnly(val theme: ReaderTheme) : DispatchAction
        data class FullRender(val artifact: AuditedArtifact, val theme: ReaderTheme) : DispatchAction
    }
}
