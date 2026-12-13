package app.banread.app.ui.pdf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.banread.app.reader.computeNormalizedCropRect
import app.banread.app.reader.cropBitmapRegionToPng
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.NormalizedRect
import app.banread.model.ReaderTheme
import app.banread.reader.PdfAnnotationOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
internal fun PdfPageStage(
    state: PdfReaderUiState,
    viewModel: PdfReaderViewModel,
) {
    val rendered = state.renderedPage ?: return
    val palette = BanReadTheme.palette
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val imageBitmap = remember(rendered.bitmap) { rendered.bitmap.asImageBitmap() }
    val bmp = rendered.bitmap
    val contentBox = effectiveContentBox(rendered.contentBox, state.viewportState.autoCropEnabled)
    val srcLeft = (contentBox.left * bmp.width).roundToInt().coerceIn(0, max(0, bmp.width - 1))
    val srcTop = (contentBox.top * bmp.height).roundToInt().coerceIn(0, max(0, bmp.height - 1))
    val srcWidth = ((contentBox.right - contentBox.left) * bmp.width).roundToInt()
        .coerceIn(1, max(1, bmp.width - srcLeft))
    val srcHeight = ((contentBox.bottom - contentBox.top) * bmp.height).roundToInt()
        .coerceIn(1, max(1, bmp.height - srcTop))
    val displayAspect = srcWidth.toFloat() / max(1, srcHeight).toFloat()
    val nightFilter = if (state.viewportState.invertColors) {
        ColorFilter.colorMatrix(pdfNightInvertColorMatrix(palette.readerTheme == ReaderTheme.AMOLED_BLACK))
    } else {
        null
    }
    val latestViewport by rememberUpdatedState(state.viewportState)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .testTag("pdf_page_stage")
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        val (fitWidth, fitHeight) = computeFittedPageSize(
            containerWidth = maxWidth.value,
            containerHeight = maxHeight.value,
            pageAspect = displayAspect,
        )
        val pageWidth = if (fitWidth.isFinite() && fitWidth > 0f) fitWidth else maxWidth.value
        val pageHeight = if (fitHeight.isFinite() && fitHeight > 0f) fitHeight else maxHeight.value
        val pageWidthPx = with(density) { pageWidth.dp.toPx() }
        val pageHeightPx = with(density) { pageHeight.dp.toPx() }
        var stageSize by remember { mutableStateOf(IntSize.Zero) }
        var sheetSize by remember { mutableStateOf(IntSize.Zero) }

        val latestHudVisible by rememberUpdatedState(state.hudVisible)
        val latestPageWidthPx by rememberUpdatedState(pageWidthPx)
        val latestPageHeightPx by rememberUpdatedState(pageHeightPx)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged {
                    stageSize = it
                    if (it.width > 0) viewModel.onRenderViewportWidth(it.width)
                }
                .then(
                    if (state.cropModeEnabled) {
                        Modifier
                    } else {
                        Modifier
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = { offset ->
                                        when (
                                            classifyPdfTapAction(
                                                tapX = offset.x,
                                                containerWidth = stageSize.width.toFloat(),
                                                hudVisible = latestHudVisible,
                                                zoomScale = latestViewport.zoomScale,
                                            )
                                        ) {
                                            PdfTapAction.HIDE_HUD -> viewModel.setHudVisible(false)
                                            PdfTapAction.TOGGLE_HUD -> viewModel.toggleHud()
                                            PdfTapAction.PREV_PAGE -> viewModel.prevPage()
                                            PdfTapAction.NEXT_PAGE -> viewModel.nextPage()
                                        }
                                    },
                                    onDoubleTap = {
                                        if (latestViewport.zoomScale > 1.02f) {
                                            viewModel.setZoomAndPan(1f, 0f, 0f)
                                        } else {
                                            viewModel.setZoomAndPan(2.2f, 0f, 0f)
                                        }
                                    },
                                )
                            }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    var dragX = 0f
                                    var dragY = 0f
                                    var multiTouch = false
                                    var transformed = latestViewport.zoomScale > 1.02f
                                    var moved = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val pressedCount = event.changes.count { it.pressed }
                                        if (pressedCount > 1) multiTouch = true
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        if (multiTouch || zoomChange != 1f || transformed) {
                                            transformed = true
                                            val vp = latestViewport
                                            val nextScale = (vp.zoomScale * zoomChange).coerceIn(1f, 5f)
                                            val (clampedX, clampedY) = clampPdfPan(
                                                panX = if (nextScale > 1.02f) vp.panX + panChange.x else 0f,
                                                panY = if (nextScale > 1.02f) vp.panY + panChange.y else 0f,
                                                scale = nextScale,
                                                pageWidth = latestPageWidthPx,
                                                pageHeight = latestPageHeightPx,
                                                containerWidth = stageSize.width.toFloat(),
                                                containerHeight = stageSize.height.toFloat(),
                                            )
                                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                                viewModel.setZoomAndPan(nextScale, clampedX, clampedY)
                                            }
                                            event.changes.forEach { if (it.pressed) it.consume() }
                                        } else {
                                            dragX += panChange.x
                                            dragY += panChange.y
                                            if (!moved && (abs(dragX) > viewConfiguration.touchSlop || abs(dragY) > viewConfiguration.touchSlop)) {
                                                moved = true
                                            }
                                            if (moved) event.changes.forEach { if (it.pressed) it.consume() }
                                        }
                                        if (pressedCount == 0) break
                                    }
                                    if (!transformed) {
                                        val action = classifyPdfSwipeAction(
                                            deltaX = dragX,
                                            deltaY = dragY,
                                            thresholdPx = with(density) { 72.dp.toPx() },
                                            zoomScale = latestViewport.zoomScale,
                                        )
                                        when (action) {
                                            PdfSwipeAction.NEXT_PAGE -> viewModel.nextPage()
                                            PdfSwipeAction.PREV_PAGE -> viewModel.prevPage()
                                            PdfSwipeAction.NONE -> Unit
                                        }
                                    }
                                }
                            }
                    },
                ),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(pageWidth.dp, pageHeight.dp)
                    .graphicsLayer {
                        val s = state.viewportState.zoomScale
                        scaleX = s
                        scaleY = s
                        translationX = state.viewportState.panX
                        translationY = state.viewportState.panY
                    }
                    .background(palette.paperReading)
                    .border(1.dp, palette.lineStrong, RoundedCornerShape(4.dp))
                    .onSizeChanged { sheetSize = it }
                    .then(
                        if (state.cropModeEnabled) {
                            Modifier.pointerInput(bmp, sheetSize, contentBox) {
                                var localStart = Offset.Zero
                                var latestDisplayRect: NormalizedRect? = null
                                detectDragGestures(
                                    onDragStart = { start ->
                                        localStart = start
                                        latestDisplayRect = null
                                        viewModel.setPendingCropRect(null)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val rect = computeNormalizedCropRect(
                                            startX = localStart.x,
                                            startY = localStart.y,
                                            endX = change.position.x,
                                            endY = change.position.y,
                                            canvasWidth = sheetSize.width.toFloat(),
                                            canvasHeight = sheetSize.height.toFloat(),
                                        )
                                        latestDisplayRect = rect
                                        viewModel.setPendingCropRect(
                                            rect?.let { mapVisibleRectToFullPage(it, contentBox) },
                                        )
                                    },
                                    onDragCancel = {
                                        latestDisplayRect = null
                                        viewModel.setPendingCropRect(null)
                                    },
                                    onDragEnd = {
                                        val displayRect = latestDisplayRect
                                        if (displayRect != null) {
                                            val fullPageRect = mapVisibleRectToFullPage(displayRect, contentBox)
                                            scope.launch {
                                                val pngBytes = withContext(Dispatchers.Default) {
                                                    cropBitmapRegionToPng(bmp, fullPageRect)
                                                }
                                                viewModel.onCropRegionPngReady(pngBytes)
                                            }
                                        }
                                    },
                                )
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawImage(
                        image = imageBitmap,
                        srcOffset = IntOffset(srcLeft, srcTop),
                        srcSize = IntSize(srcWidth, srcHeight),
                        dstOffset = IntOffset(0, 0),
                        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        colorFilter = nightFilter,
                    )
                    rendered.overlays.forEach { overlay ->
                        drawAnnotationOverlay(overlay, contentBox)
                    }
                }

                val pendingRect = state.pendingCropRect
                if (state.cropModeEnabled && pendingRect != null) {
                    val visibleRect = mapFullPageRectToVisible(pendingRect, contentBox)
                    if (visibleRect != null) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val left = visibleRect.left * size.width
                            val top = visibleRect.top * size.height
                            val w = (visibleRect.right - visibleRect.left) * size.width
                            val h = (visibleRect.bottom - visibleRect.top) * size.height
                            drawRect(
                                color = Color(0x28A8442F),
                                topLeft = Offset(left, top),
                                size = Size(w, h),
                            )
                            drawRect(
                                color = Color(0xFFA8442F),
                                topLeft = Offset(left, top),
                                size = Size(w, h),
                                style = Stroke(
                                    width = 2.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f), 0f),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawAnnotationOverlay(
    overlay: PdfAnnotationOverlay,
    contentBox: NormalizedRect,
) {
    if (overlay.colorToken.equals("BOOKMARK", ignoreCase = true)) return
    val fill = when (overlay.colorToken.uppercase()) {
        "YELLOW" -> Color(0x66F2C94C)
        "GREEN" -> Color(0x6627AE60)
        "BLUE" -> Color(0x662D9CDB)
        "PINK" -> Color(0x66EB5757)
        "PURPLE" -> Color(0x669B51E0)
        else -> Color(0x554A90D9)
    }
    val strokeColor = when (overlay.colorToken.uppercase()) {
        "YELLOW" -> Color(0xFFE0B341)
        "GREEN" -> Color(0xFF27AE60)
        "BLUE" -> Color(0xFF2D9CDB)
        "PINK" -> Color(0xFFEB5757)
        "PURPLE" -> Color(0xFF9B51E0)
        else -> Color(0xFF4A90D9)
    }
    overlay.normalizedBoxes.forEach { box ->
        val visible = mapFullPageRectToVisible(box, contentBox) ?: return@forEach
        val left = visible.left * size.width
        val top = visible.top * size.height
        val width = (visible.right - visible.left) * size.width
        val height = (visible.bottom - visible.top) * size.height
        drawRect(color = fill, topLeft = Offset(left, top), size = Size(width, height))
        drawRect(
            color = strokeColor,
            topLeft = Offset(left, top),
            size = Size(width, height),
            style = Stroke(width = 1.2.dp.toPx()),
        )
        if (overlay.comment.isNotBlank()) {
            drawCircle(
                color = strokeColor,
                radius = 3.dp.toPx(),
                center = Offset(left + width - 4.dp.toPx(), top + 4.dp.toPx()),
            )
        }
    }
}
