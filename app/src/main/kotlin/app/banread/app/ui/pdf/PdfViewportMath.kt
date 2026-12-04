package app.banread.app.ui.pdf

import androidx.compose.ui.graphics.ColorMatrix
import app.banread.model.NormalizedRect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val FULL_PAGE_RECT = NormalizedRect(0f, 0f, 1f, 1f)

fun effectiveContentBox(contentBox: NormalizedRect, autoCropEnabled: Boolean): NormalizedRect {
    if (!autoCropEnabled || contentBox.right <= contentBox.left || contentBox.bottom <= contentBox.top) {
        return FULL_PAGE_RECT
    }
    val left = contentBox.left.coerceIn(0f, 1f)
    val top = contentBox.top.coerceIn(0f, 1f)
    val right = contentBox.right.coerceIn(0f, 1f)
    val bottom = contentBox.bottom.coerceIn(0f, 1f)
    if (right <= left || bottom <= top) return FULL_PAGE_RECT
    return NormalizedRect(left, top, right, bottom)
}

fun mapFullPageRectToVisible(fullRect: NormalizedRect, contentBox: NormalizedRect): NormalizedRect? {
    val boxWidth = contentBox.right - contentBox.left
    val boxHeight = contentBox.bottom - contentBox.top
    if (boxWidth <= 0f || boxHeight <= 0f) return null
    val left = max(fullRect.left, contentBox.left)
    val top = max(fullRect.top, contentBox.top)
    val right = min(fullRect.right, contentBox.right)
    val bottom = min(fullRect.bottom, contentBox.bottom)
    if (right - left <= 0f || bottom - top <= 0f) return null
    return NormalizedRect(
        left = ((left - contentBox.left) / boxWidth).coerceIn(0f, 1f),
        top = ((top - contentBox.top) / boxHeight).coerceIn(0f, 1f),
        right = ((right - contentBox.left) / boxWidth).coerceIn(0f, 1f),
        bottom = ((bottom - contentBox.top) / boxHeight).coerceIn(0f, 1f),
    )
}

fun mapVisibleRectToFullPage(visibleRect: NormalizedRect, contentBox: NormalizedRect): NormalizedRect {
    val boxWidth = contentBox.right - contentBox.left
    val boxHeight = contentBox.bottom - contentBox.top
    if (boxWidth <= 0f || boxHeight <= 0f) return visibleRect
    return NormalizedRect(
        left = (contentBox.left + visibleRect.left * boxWidth).coerceIn(0f, 1f),
        top = (contentBox.top + visibleRect.top * boxHeight).coerceIn(0f, 1f),
        right = (contentBox.left + visibleRect.right * boxWidth).coerceIn(0f, 1f),
        bottom = (contentBox.top + visibleRect.bottom * boxHeight).coerceIn(0f, 1f),
    )
}

fun computeFittedPageSize(
    containerWidth: Float,
    containerHeight: Float,
    pageAspect: Float,
): Pair<Float, Float> {
    if (containerWidth <= 0f || containerHeight <= 0f) return 0f to 0f
    val aspect = if (pageAspect.isFinite() && pageAspect > 0f) pageAspect else 1f
    val widthFromHeight = containerHeight * aspect
    return if (widthFromHeight <= containerWidth) {
        widthFromHeight to containerHeight
    } else {
        containerWidth to (containerWidth / aspect)
    }
}

fun clampPdfPan(
    panX: Float,
    panY: Float,
    scale: Float,
    pageWidth: Float,
    pageHeight: Float,
    containerWidth: Float,
    containerHeight: Float,
): Pair<Float, Float> {
    if (scale <= 1.02f) return 0f to 0f
    val maxX = max(0f, (pageWidth * scale - containerWidth) / 2f)
    val maxY = max(0f, (pageHeight * scale - containerHeight) / 2f)
    return panX.coerceIn(-maxX, maxX) to panY.coerceIn(-maxY, maxY)
}

fun computeRenderTargetWidthPx(
    viewportWidthPx: Int,
    zoomScale: Float,
    contentBox: NormalizedRect,
    maxBitmapWidthPx: Int = 2880,
): Int {
    val boxWidth = (contentBox.right - contentBox.left).coerceAtLeast(0.2f)
    return (viewportWidthPx * zoomScale.coerceIn(1f, 5f) / boxWidth)
        .roundToInt()
        .coerceIn(320, maxBitmapWidthPx)
}

fun pdfNightInvertColorMatrix(isAmoled: Boolean): ColorMatrix {
    val darkLevel = if (isAmoled) 0f else 20f / 255f
    val lightLevel = 234f / 255f
    val slope = darkLevel - lightLevel
    val offset = lightLevel * 255f
    val hueRows = arrayOf(
        floatArrayOf(-0.574f, 1.430f, 0.144f),
        floatArrayOf(0.426f, 0.430f, 0.144f),
        floatArrayOf(0.426f, 1.430f, -0.856f),
    )
    val values = FloatArray(20)
    for (row in 0 until 3) {
        for (col in 0 until 3) {
            values[row * 5 + col] = slope * hueRows[row][col]
        }
        values[row * 5 + 3] = 0f
        values[row * 5 + 4] = offset
    }
    values[15] = 0f
    values[16] = 0f
    values[17] = 0f
    values[18] = 1f
    values[19] = 0f
    return ColorMatrix(values)
}

enum class PdfTapAction { TOGGLE_HUD, HIDE_HUD, PREV_PAGE, NEXT_PAGE }

enum class PdfSwipeAction { NONE, PREV_PAGE, NEXT_PAGE }

fun classifyPdfTapAction(
    tapX: Float,
    containerWidth: Float,
    hudVisible: Boolean,
    zoomScale: Float,
): PdfTapAction {
    if (containerWidth <= 0f) return PdfTapAction.TOGGLE_HUD
    if (hudVisible) return PdfTapAction.HIDE_HUD
    if (zoomScale > 1.05f) return PdfTapAction.TOGGLE_HUD
    return when {
        tapX < containerWidth * 0.25f -> PdfTapAction.PREV_PAGE
        tapX > containerWidth * 0.75f -> PdfTapAction.NEXT_PAGE
        else -> PdfTapAction.TOGGLE_HUD
    }
}

fun classifyPdfSwipeAction(
    deltaX: Float,
    deltaY: Float,
    thresholdPx: Float,
    zoomScale: Float,
): PdfSwipeAction {
    if (zoomScale > 1.02f) return PdfSwipeAction.NONE
    if (abs(deltaX) < thresholdPx) return PdfSwipeAction.NONE
    if (abs(deltaX) <= abs(deltaY) * 1.2f) return PdfSwipeAction.NONE
    return if (deltaX < 0f) PdfSwipeAction.NEXT_PAGE else PdfSwipeAction.PREV_PAGE
}
