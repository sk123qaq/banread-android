package app.banread.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import app.banread.model.BookRendererPort
import app.banread.model.ChapterOrdinal
import app.banread.model.NormalizedRect
import app.banread.model.NoteLogEntry
import app.banread.model.ReadingAnchor
import app.banread.model.observability.logFailure
import app.banread.model.observability.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.sqrt
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * 构造 [PdfRenderer] 失败时必须关闭已打开的 [ParcelFileDescriptor]，否则每次加载都会泄漏一个文件描述符。
 */
internal fun <T> ParcelFileDescriptor.closingOnFailure(block: (ParcelFileDescriptor) -> T): T =
    try {
        block(this)
    } catch (e: Throwable) {
        runCatching { close() }
        throw e
    }

/**
 * Native fixed-layout PDF [BookRendererPort] backed by Android's built-in [PdfRenderer].
 * Provides auto-margin content bbox detection, zoom/pan viewport state, and normalized
 * `0f..1f` annotation overlay mapping without third-party native `.so` binaries.
 */
class PdfiumPageAdapter : BookRendererPort, Closeable {

    private val mutex = Mutex()
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null

    private val _locationEvents = MutableSharedFlow<ReadingAnchor>(extraBufferCapacity = 32)
    override val locationEvents: Flow<ReadingAnchor> = _locationEvents.asSharedFlow()

    private val _viewportState = MutableStateFlow(PdfViewportState())
    val viewportState: StateFlow<PdfViewportState> = _viewportState.asStateFlow()

    private val overlaySeq = AtomicLong(0L)
    private val _overlayRevision = MutableStateFlow(0L)
    val overlayRevision: StateFlow<Long> = _overlayRevision.asStateFlow()

    @Volatile
    private var overlaysByPage: Map<Int, List<PdfAnnotationOverlay>> = emptyMap()

    override suspend fun load(compiledAssetRoot: String, initialAnchor: ReadingAnchor?) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                closeLocked()
                val pdfFile = File(compiledAssetRoot)
                if (pdfFile.isFile) {
                    runCatchingCancellable {
                        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
                        val renderer = pfd.closingOnFailure { PdfRenderer(it) }
                        fileDescriptor = pfd
                        pdfRenderer = renderer
                    }.logFailure("PdfiumPageAdapter", "open PDF file=${pdfFile.name}")
                }
                val count = pdfRenderer?.pageCount ?: 0
                val initialPage = when (initialAnchor) {
                    is ReadingAnchor.PdfPage -> initialAnchor.pageIndex
                    else -> ((initialAnchor?.ordinal?.value ?: 1) - 1)
                }.coerceIn(0, maxOf(0, count - 1))

                _viewportState.value = _viewportState.value.copy(
                    pageIndex = initialPage,
                    pageCount = count,
                    zoomScale = 1f,
                    panX = 0f,
                    panY = 0f,
                )
            }
        }
    }

    override suspend fun navigate(anchor: ReadingAnchor) {
        mutex.withLock {
            navigateLocked(anchor)
        }
    }

    private fun navigateLocked(anchor: ReadingAnchor) {
        val targetPage = when (anchor) {
            is ReadingAnchor.PdfPage -> anchor.pageIndex
            else -> (anchor.ordinal.value - 1).coerceAtLeast(0)
        }
        val pageCount = _viewportState.value.pageCount
        val clamped = if (pageCount > 0) targetPage.coerceIn(0, pageCount - 1) else targetPage
        _viewportState.value = _viewportState.value.copy(pageIndex = clamped)
        _locationEvents.tryEmit(
            ReadingAnchor.PdfPage(
                ordinal = ChapterOrdinal(clamped + 1),
                pageIndex = clamped,
                normalizedBoxes = emptyList(),
            ),
        )
    }

    override suspend fun updateStyles(cssPayload: String) {
        val isDark = cssPayload.contains("color-scheme: dark")
        _viewportState.value = _viewportState.value.copy(invertColors = isDark)
    }

    override suspend fun renderDecorations(annotations: List<NoteLogEntry>) {
        val grouped = annotations
            .asSequence()
            .filter { it.deletedAtEpochMs == null }
            .mapNotNull { entry ->
                val pdfAnchor = entry.anchor as? ReadingAnchor.PdfPage ?: return@mapNotNull null
                val clampedBoxes = pdfAnchor.normalizedBoxes.map { box ->
                    NormalizedRect(
                        left = box.left.coerceIn(0f, 1f),
                        top = box.top.coerceIn(0f, 1f),
                        right = box.right.coerceIn(0f, 1f),
                        bottom = box.bottom.coerceIn(0f, 1f),
                    )
                }
                pdfAnchor.pageIndex to PdfAnnotationOverlay(
                    noteId = entry.noteId,
                    colorToken = entry.colorToken,
                    comment = entry.comment,
                    normalizedBoxes = clampedBoxes,
                )
            }
            .groupBy(keySelector = { it.first }, valueTransform = { it.second })

        overlaysByPage = grouped
        _overlayRevision.value = overlaySeq.incrementAndGet()
    }

    fun annotationsForPage(pageIndex: Int): List<PdfAnnotationOverlay> =
        overlaysByPage[pageIndex].orEmpty()

    fun setZoomAndPan(scale: Float, panX: Float, panY: Float) {
        _viewportState.value = _viewportState.value.copy(
            zoomScale = scale.coerceIn(1f, 5f),
            panX = panX,
            panY = panY,
        )
    }

    fun setAutoCrop(enabled: Boolean) {
        _viewportState.value = _viewportState.value.copy(autoCropEnabled = enabled)
    }

    fun setInvertColors(enabled: Boolean) {
        _viewportState.value = _viewportState.value.copy(invertColors = enabled)
    }

    suspend fun nextPage() {
        mutex.withLock {
            val current = _viewportState.value
            val maxPage = maxOf(0, current.pageCount - 1)
            if (current.pageIndex < maxPage) {
                val next = current.pageIndex + 1
                navigateLocked(ReadingAnchor.PdfPage(ChapterOrdinal(next + 1), next, emptyList()))
            }
        }
    }

    suspend fun prevPage() {
        mutex.withLock {
            val current = _viewportState.value
            if (current.pageIndex > 0) {
                val prev = current.pageIndex - 1
                navigateLocked(ReadingAnchor.PdfPage(ChapterOrdinal(prev + 1), prev, emptyList()))
            }
        }
    }

    suspend fun renderCurrentPage(targetWidthPx: Int): RenderedPdfPage? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val renderer = pdfRenderer ?: return@withLock null
            if (renderer.pageCount <= 0) return@withLock null
            val pageIdx = _viewportState.value.pageIndex.coerceIn(0, renderer.pageCount - 1)
            val clampedWidth = targetWidthPx.coerceIn(64, 2880)

            renderer.openPage(pageIdx).use { page ->
                val aspect = page.height.toFloat() / maxOf(1, page.width).toFloat()
                val (safeWidth, outHeight) = clampedRenderPixels(clampedWidth, aspect)
                val bitmap = Bitmap.createBitmap(safeWidth, outHeight, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                val contentBox = if (_viewportState.value.autoCropEnabled) {
                    detectContentBoundingBox(bitmap)
                } else {
                    NormalizedRect(0f, 0f, 1f, 1f)
                }
                _viewportState.value = _viewportState.value.copy(contentBox = contentBox)

                RenderedPdfPage(
                    pageIndex = pageIdx,
                    bitmap = bitmap,
                    contentBox = contentBox,
                    overlays = overlaysByPage[pageIdx].orEmpty(),
                )
            }
        }
    }

    override fun close() {
        runBlocking {
            mutex.withLock { closeLocked() }
        }
    }

    private fun closeLocked() {
        runCatching { pdfRenderer?.close() }
        runCatching { fileDescriptor?.close() }
        pdfRenderer = null
        fileDescriptor = null
    }

    companion object {
        private const val MAX_RENDER_PIXELS = 10_000_000L

        fun clampedRenderPixels(targetWidthPx: Int, pageAspect: Float): Pair<Int, Int> {
            val safeWidth = targetWidthPx.coerceIn(64, 2880)
            var outWidth = safeWidth
            var outHeight = maxOf(64, (safeWidth * pageAspect).toInt())
            val totalPixels = outWidth.toLong() * outHeight.toLong()
            if (totalPixels > MAX_RENDER_PIXELS) {
                val shrink = sqrt(MAX_RENDER_PIXELS.toDouble() / totalPixels.toDouble())
                outWidth = maxOf(64, (outWidth * shrink).toInt())
                outHeight = maxOf(64, (outHeight * shrink).toInt())
            }
            return outWidth to outHeight
        }

        fun detectContentBoundingBox(
            bitmap: Bitmap,
            backgroundLumaThreshold: Int = 245,
            paddingRatio: Float = 0.02f,
        ): NormalizedRect {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return NormalizedRect(0f, 0f, 1f, 1f)

            val step = maxOf(1, minOf(w, h) / 256)
            var minX = w
            var minY = h
            var maxX = -1
            var maxY = -1

            val rowPixels = IntArray(w)

            var y = 0
            while (y < h) {
                bitmap.getPixels(rowPixels, 0, w, 0, y, w, 1)
                var x = 0
                while (x < w) {
                    val px = rowPixels[x]
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    val luma = (r * 299 + g * 587 + b * 114) / 1000
                    if (luma < backgroundLumaThreshold) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                    x += step
                }
                y += step
            }

            if (maxX < minX || maxY < minY) {
                return NormalizedRect(0f, 0f, 1f, 1f)
            }

            val left = (minX.toFloat() / w.toFloat() - paddingRatio).coerceIn(0f, 1f)
            val top = (minY.toFloat() / h.toFloat() - paddingRatio).coerceIn(0f, 1f)
            val right = ((maxX + step).toFloat() / w.toFloat() + paddingRatio).coerceIn(0f, 1f)
            val bottom = ((maxY + step).toFloat() / h.toFloat() + paddingRatio).coerceIn(0f, 1f)

            return if (right > left && bottom > top) {
                NormalizedRect(left, top, right, bottom)
            } else {
                NormalizedRect(0f, 0f, 1f, 1f)
            }
        }
    }
}
