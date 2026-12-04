package app.banread.app.ui.pdf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.reader.computeNormalizedCropRect
import app.banread.app.reader.cropBitmapRegionToPng
import app.banread.app.ui.components.ClickableBlockMarkdownText
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.AppFailure
import app.banread.model.NormalizedRect
import app.banread.model.ReaderTheme
import app.banread.reader.PdfAnnotationOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val BookmarkGlyph: ImageVector by lazy {
    ImageVector.Builder(
        name = "BookmarkGlyph",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).path(fill = SolidColor(Color.Black)) {
        moveTo(6f, 3f)
        horizontalLineTo(18f)
        curveTo(18.55f, 3f, 19f, 3.45f, 19f, 4f)
        verticalLineTo(21f)
        lineTo(12f, 17.3f)
        lineTo(5f, 21f)
        verticalLineTo(4f)
        curveTo(5f, 3.45f, 5.45f, 3f, 6f, 3f)
        close()
    }.build()
}

private val BookmarkOutlineGlyph: ImageVector by lazy {
    ImageVector.Builder(
        name = "BookmarkOutlineGlyph",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
    ) {
        moveTo(6f, 3f)
        horizontalLineTo(18f)
        curveTo(18.55f, 3f, 19f, 3.45f, 19f, 4f)
        verticalLineTo(21f)
        lineTo(12f, 17.3f)
        lineTo(5f, 21f)
        verticalLineTo(4f)
        curveTo(5f, 3.45f, 5.45f, 3f, 6f, 3f)
        close()
    }.build()
}

private fun vlmTranscriptText(turns: List<PdfVlmMessage>, fallback: String): String {
    val completed = turns.filter { it.answer.isNotBlank() || it.thinking.isNotBlank() }
    if (completed.size <= 1) {
        return completed.firstOrNull()?.answer?.ifBlank { fallback } ?: fallback
    }
    return completed.joinToString(separator = "\n\n") { turn ->
        val answer = turn.answer.ifBlank { turn.thinking }
        "问：${turn.question}\n答：$answer"
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PdfReaderScreen(
    viewModel: PdfReaderViewModel,
    onBack: () -> Unit,
    onSwitchedToReflow: () -> Unit,
    onOpenSettingsForVision: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val palette = BanReadTheme.palette
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.shouldSwitchToReflowScreen) {
        if (state.shouldSwitchToReflowScreen) {
            viewModel.consumeSwitchToReflowScreen()
            onSwitchedToReflow()
        }
    }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusBanner()
    }

    DisposableEffect(viewModel) {
        viewModel.onSurfaceAttached()
        onDispose { viewModel.onSurfaceDetached() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.paperDeep)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
    ) {
        val errorMessage = state.renderErrorMessage
        if (errorMessage != null) {
            PdfRenderErrorCard(
                message = errorMessage,
                onRetry = viewModel::retryLoadOrRender,
                onBack = onBack,
            )
        } else {
            val rendered = state.renderedPage
            if (rendered != null) {
                PdfPageStage(state = state, viewModel = viewModel)
            } else if (state.isLoading) {
                CircularProgressIndicator(
                    color = palette.cinnabar,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        if (errorMessage == null) {
            val remoteBanner = state.remoteCursorBanner
            if (remoteBanner != null) {
                app.banread.app.ui.components.RemoteCursorBannerCard(
                    message = remoteBanner.message,
                    onJump = viewModel::jumpToRemoteCursor,
                    onIgnore = viewModel::dismissRemoteCursorBanner,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 58.dp),
                )
            }
            if (state.hudVisible) {
                PdfHud(
                    state = state,
                    onBack = onBack,
                    viewModel = viewModel,
                )
            } else {
                PdfMiniChrome(state = state, viewModel = viewModel)
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
        )
    }

    if (state.showPageJumpDialog) {
        PdfPageJumpDialog(
            pageCount = state.viewportState.pageCount,
            currentPage = state.viewportState.pageIndex,
            onConfirm = { target ->
                viewModel.dismissPageJumpDialog()
                viewModel.jumpToPage(target - 1)
            },
            onDismiss = viewModel::dismissPageJumpDialog,
        )
    }

    if (state.showThemeSheet) {
        PdfThemeSheet(
            currentTheme = state.currentTheme,
            onSelect = { theme ->
                viewModel.applyTheme(theme)
                viewModel.dismissThemeSheet()
            },
            onDismiss = viewModel::dismissThemeSheet,
        )
    }

    if (state.showVlmPromptDialog) {
        ScannedCropPromptDialog(
            pageIndex = state.viewportState.pageIndex,
            onSubmit = { q -> viewModel.submitScannedRegionQuestion(q) },
            onDismiss = viewModel::clearCropSelection,
        )
    }

    if (state.showVlmResultSheet) {
        PdfVlmResultSheet(
            state = state,
            viewModel = viewModel,
            onOpenSettingsForVision = onOpenSettingsForVision,
        )
    }
}

@Composable
private fun PdfPageStage(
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

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawAnnotationOverlay(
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

@Composable
private fun PdfMiniChrome(
    state: PdfReaderUiState,
    viewModel: PdfReaderViewModel,
) {
    val palette = BanReadTheme.palette
    val pageCount = state.viewportState.pageCount
    val pageLabel = buildString {
        append("${state.viewportState.pageIndex + 1} / $pageCount")
        if (state.viewportState.autoCropEnabled) append(" · 已裁白边")
    }
    Box(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(0.75.dp, palette.lineStrong),
                shadowElevation = 0.dp,
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Text(
                    text = state.title.ifBlank { "PDF 伴读" },
                    color = palette.ink,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(0.75.dp, palette.lineStrong),
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = pageLabel,
                        color = palette.ink2,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (state.isCurrentPageBookmarked) {
                        Icon(
                            imageVector = BookmarkGlyph,
                            contentDescription = "当前页已加书签",
                            tint = palette.cinnabar,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SingleLinePill(
                text = if (state.cropModeEnabled) "退出框选" else "框选图问",
                containerColor = if (state.cropModeEnabled) palette.cinnabar else palette.surface,
                contentColor = if (state.cropModeEnabled) MaterialTheme.colorScheme.onPrimary else palette.cinnabar,
                borderColor = palette.cinnabar,
                leadingIcon = if (state.cropModeEnabled) null else BanReadIcons.Sparkles,
                selected = state.cropModeEnabled,
                onClick = viewModel::toggleCropMode,
            )
            val zoom = state.viewportState.zoomScale
            when {
                zoom > 1.05f -> SingleLinePill(
                    text = "重置缩放 (${"%.1f".format(zoom)}x)",
                    onClick = { viewModel.setZoomAndPan(1f, 0f, 0f) },
                )
                state.canReflow -> SingleLinePill(
                    text = "切换流式",
                    containerColor = palette.surface,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                    onClick = viewModel::switchToTextReflowMode,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PdfHud(
    state: PdfReaderUiState,
    onBack: () -> Unit,
    viewModel: PdfReaderViewModel,
) {
    val palette = BanReadTheme.palette
    val pageCount = max(1, state.viewportState.pageCount)
    val currentPage = state.viewportState.pageIndex.coerceIn(0, pageCount - 1)

    Box(modifier = Modifier.fillMaxSize()) {
    Surface(
        color = palette.paper.copy(alpha = 0.97f),
        shadowElevation = 0.dp,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = palette.ink,
                )
            }
            Text(
                text = state.title.ifBlank { "PDF 伴读" },
                color = palette.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .height(48.dp)
                    .clickable(onClick = viewModel::openPageJumpDialog)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = palette.cinnabarSoft,
                    shape = RoundedCornerShape(999.dp),
                    shadowElevation = 0.dp,
                ) {
                    Text(
                        text = "${state.viewportState.pageIndex + 1} / ${state.viewportState.pageCount} ▾",
                        color = palette.cinnabar,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            IconButton(
                onClick = viewModel::toggleCurrentPageBookmark,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = if (state.isCurrentPageBookmarked) BookmarkGlyph else BookmarkOutlineGlyph,
                    contentDescription = if (state.isCurrentPageBookmarked) "取消本页书签" else "添加本页书签",
                    tint = if (state.isCurrentPageBookmarked) palette.cinnabar else palette.ink2,
                )
            }
        }
    }

    Surface(
        color = palette.paper.copy(alpha = 0.97f),
        shadowElevation = 0.dp,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .navigationBarsPadding(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            var sliderValue by remember { mutableFloatStateOf((currentPage + 1).toFloat()) }
            var sliderDragging by remember { mutableStateOf(false) }
            LaunchedEffect(currentPage, pageCount, sliderDragging) {
                if (!sliderDragging) sliderValue = (currentPage + 1).toFloat()
            }
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = viewModel::prevPage,
                        enabled = state.viewportState.pageIndex > 0,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowLeft,
                            contentDescription = "上一页",
                            tint = if (state.viewportState.pageIndex > 0) palette.ink else palette.ink3,
                        )
                    }
                    Slider(
                        value = sliderValue,
                        onValueChange = {
                            sliderDragging = true
                            sliderValue = it
                        },
                        onValueChangeFinished = {
                            sliderDragging = false
                            viewModel.jumpToPage(sliderValue.roundToInt() - 1)
                        },
                        valueRange = 1f..pageCount.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = palette.cinnabar,
                            activeTrackColor = palette.cinnabar,
                            inactiveTrackColor = palette.line,
                            activeTickColor = Color.Transparent,
                            inactiveTickColor = Color.Transparent,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = viewModel::nextPage,
                        enabled = state.viewportState.pageIndex + 1 < state.viewportState.pageCount,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = "下一页",
                            tint = if (state.viewportState.pageIndex + 1 < state.viewportState.pageCount) {
                                palette.ink
                            } else {
                                palette.ink3
                            },
                        )
                    }
                }
                if (sliderDragging) {
                    Surface(
                        color = palette.ink,
                        shape = RoundedCornerShape(6.dp),
                        shadowElevation = 0.dp,
                        modifier = Modifier.align(Alignment.TopCenter),
                    ) {
                        Text(
                            text = "第 ${sliderValue.roundToInt()} 页",
                            color = palette.paper,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SingleLinePill(
                    text = "自动裁白边",
                    containerColor = if (state.viewportState.autoCropEnabled) palette.pineSoft else palette.surface,
                    contentColor = if (state.viewportState.autoCropEnabled) palette.pine else palette.ink2,
                    borderColor = if (state.viewportState.autoCropEnabled) palette.pine else palette.lineStrong,
                    leadingIcon = if (state.viewportState.autoCropEnabled) Icons.Filled.Check else null,
                    selected = state.viewportState.autoCropEnabled,
                    onClick = viewModel::toggleAutoCrop,
                )
                SingleLinePill(
                    text = "夜间反色",
                    containerColor = if (state.viewportState.invertColors) palette.cinnabar else palette.surface,
                    contentColor = if (state.viewportState.invertColors) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        palette.ink2
                    },
                    borderColor = if (state.viewportState.invertColors) palette.cinnabar else palette.lineStrong,
                    selected = state.viewportState.invertColors,
                    onClick = viewModel::toggleInvertColors,
                )
                SingleLinePill(
                    text = "主题",
                    containerColor = palette.surface,
                    contentColor = palette.ink2,
                    borderColor = palette.lineStrong,
                    onClick = viewModel::openThemeSheet,
                )
                SingleLinePill(
                    text = "框选图问",
                    containerColor = palette.surface,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                    leadingIcon = BanReadIcons.Sparkles,
                    selected = false,
                    onClick = viewModel::toggleCropMode,
                )
                if (state.viewportState.zoomScale > 1.05f) {
                    SingleLinePill(
                        text = "重置缩放 (${"%.1f".format(state.viewportState.zoomScale)}x)",
                        onClick = { viewModel.setZoomAndPan(1f, 0f, 0f) },
                    )
                }
                if (state.canReflow) {
                    SingleLinePill(
                        text = "切换流式重排",
                        containerColor = palette.surface,
                        contentColor = palette.cinnabar,
                        borderColor = palette.cinnabar,
                        onClick = viewModel::switchToTextReflowMode,
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun PdfRenderErrorCard(
    message: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(palette.borderWidth, palette.lineStrong),
            shadowElevation = 0.dp,
            modifier = Modifier.padding(28.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "PDF 页面渲染失败",
                    color = palette.danger,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = message,
                    color = palette.ink2,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.cinnabar,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Text("重试渲染")
                }
                TextButton(onClick = onBack) {
                    Text("返回详情", color = palette.ink2)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfPageJumpDialog(
    pageCount: Int,
    currentPage: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var input by remember { mutableStateOf((currentPage + 1).toString()) }
    val target = input.toIntOrNull()
    val valid = target != null && pageCount > 0 && target in 1..pageCount
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = {
            Text(
                text = "跳转到指定页",
                color = palette.ink,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier.imePadding(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { value -> input = value.filter { it.isDigit() }.take(6) },
                    label = { Text("页码") },
                    singleLine = true,
                    isError = input.isNotEmpty() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "可输入范围：1..${max(1, pageCount)}",
                    color = palette.ink2,
                    fontSize = 11.5.sp,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (valid) onConfirm(target) },
                enabled = valid,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.cinnabar,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Text("跳转")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = palette.ink2)
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfThemeSheet(
    currentTheme: ReaderTheme,
    onSelect: (ReaderTheme) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val themes = listOf(
        ReaderTheme.PAPER_LIGHT,
        ReaderTheme.SEPIA_WARM,
        ReaderTheme.SLATE_NIGHT,
        ReaderTheme.AMOLED_BLACK,
        ReaderTheme.EINK_HIGH_CONTRAST,
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.paper,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "阅读主题",
                color = palette.ink,
                style = MaterialTheme.typography.titleMedium,
            )
            themes.forEach { theme ->
                val spec = BanReadPalettes.forTheme(theme)
                val selected = theme == currentTheme
                Surface(
                    color = if (selected) palette.surfaceSubtle else palette.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        if (selected) 1.5.dp else palette.borderWidth,
                        if (selected) palette.cinnabar else palette.line,
                    ),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clickable { onSelect(theme) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .background(spec.paperReading, RoundedCornerShape(6.dp))
                                .border(1.dp, spec.lineStrong, RoundedCornerShape(6.dp)),
                        )
                        Text(
                            text = spec.labelZh,
                            color = palette.ink,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Text("当前", color = palette.cinnabar, fontSize = 11.5.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun PdfVlmResultSheet(
    state: PdfReaderUiState,
    viewModel: PdfReaderViewModel,
    onOpenSettingsForVision: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(
        onDismissRequest = viewModel::dismissVlmResultSheet,
        containerColor = palette.paper,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "VLM 框选图问 · 第 ${state.viewportState.pageIndex + 1} 页",
                    color = palette.ink,
                    style = MaterialTheme.typography.titleMedium,
                )
                IconButton(onClick = viewModel::dismissVlmResultSheet, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", tint = palette.ink2)
                }
            }

            state.vlmTurns.forEach { turn ->
                Surface(
                    color = palette.cinnabarSoft,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 32.dp),
                ) {
                    Text(
                        text = "问：${turn.question}",
                        color = palette.ink,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
                Surface(
                    color = palette.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(palette.borderWidth, palette.line),
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ClickableBlockMarkdownText(
                        markdown = turn.answer,
                        onBlockJump = {},
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            if (state.isVlmStreaming) {
                Surface(
                    color = palette.cinnabarSoft,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 32.dp),
                ) {
                    Text(
                        text = "问：${state.activeVlmQuestion}",
                        color = palette.ink,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = palette.cinnabar,
                    )
                    Text("正在调用视觉模型解析框选区域…", color = palette.ink2, fontSize = 12.5.sp)
                }
                if (state.vlmThinkingText.isNotBlank()) {
                    Surface(
                        color = palette.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(palette.borderWidth, palette.line),
                        shadowElevation = 0.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "思考过程",
                                color = palette.ink3,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = state.vlmThinkingText,
                                color = palette.ink2,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }
                if (state.vlmAnswerMarkdown.isNotBlank()) {
                    Surface(
                        color = palette.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(palette.borderWidth, palette.line),
                        shadowElevation = 0.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ClickableBlockMarkdownText(
                            markdown = state.vlmAnswerMarkdown,
                            onBlockJump = {},
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }

            val vlmErr = state.vlmFailure
            if (vlmErr != null) {
                Surface(
                    color = palette.dangerSoft,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        val isVisionMissing = vlmErr is AppFailure.ProviderAuthOrQuota &&
                            (vlmErr.message.contains("vision", ignoreCase = true) ||
                                vlmErr.message.contains("No active LLM provider", ignoreCase = true))
                        Text(
                            text = if (isVisionMissing) "尚未配置支持视觉 (Vision) 的默认模型" else "图问请求失败",
                            color = palette.danger,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isVisionMissing) {
                                "请在「设置中心」添加或将支持 Vision 的模型设为默认伴读模型后重试。"
                            } else {
                                userFacingVlmError(vlmErr)
                            },
                            color = palette.ink2,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                        )
                        if (isVisionMissing) {
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    viewModel.dismissVlmResultSheet()
                                    onOpenSettingsForVision()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.cinnabar,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                            ) {
                                Text("前往设置配置 Vision 模型")
                            }
                        }
                    }
                }
            }

            if (!state.isVlmStreaming && state.vlmTurns.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = {
                            clipboard.setText(
                                AnnotatedString(vlmTranscriptText(state.vlmTurns, state.vlmAnswerMarkdown)),
                            )
                            viewModel.notifyCopiedVlmAnswer()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.surfaceSubtle,
                            contentColor = palette.ink,
                        ),
                    ) {
                        Text("复制")
                    }
                    Button(
                        onClick = viewModel::saveVlmAnswerAsBookNote,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.cinnabar,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text("存为本书笔记")
                    }
                }
            }

            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = state.vlmFollowUpInput,
                    onValueChange = viewModel::updateVlmFollowUpInput,
                    label = { Text("基于该框选截图继续追问…") },
                    minLines = 1,
                    maxLines = 4,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { viewModel.submitVlmFollowUp() },
                    enabled = state.vlmFollowUpInput.isNotBlank() && !state.isVlmStreaming,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.Filled.Send,
                        contentDescription = "发送追问",
                        tint = if (state.vlmFollowUpInput.isNotBlank() && !state.isVlmStreaming) {
                            palette.cinnabar
                        } else {
                            palette.ink3
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private fun userFacingVlmError(error: AppFailure): String = when (error) {
    is AppFailure.ProviderAuthOrQuota -> "视觉模型鉴权失败或配额不足，请检查设置后重试。"
    is AppFailure.NetworkOrSyncConflict -> "网络异常，暂时无法完成图问。"
    is AppFailure.CapacityPreflightBlocked -> "当前模型上下文容量不足，请缩小框选区域后重试。"
    is AppFailure.DesktopConnectionRequired -> "该能力需要在桌面端运行。"
    is AppFailure.ScannedPdfNeedsOcr -> "该 PDF 为扫描版，暂无文字层。"
    is AppFailure.UnsupportedDrmOrFormat -> "文件格式不支持或已损坏。"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScannedCropPromptDialog(
    pageIndex: Int,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var question by remember { mutableStateOf("请识别并解释框选区域中的核心内容与公式推导") }
    val quickPrompts = listOf(
        "识别并转写这段文字",
        "解释框选图表的证明/原理",
        "翻译为通顺中文并标注术语",
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = {
            Text(
                text = "第 ${pageIndex + 1} 页框选图问 (VLM)",
                color = palette.ink,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    quickPrompts.forEach { preset ->
                        SingleLinePill(
                            text = preset,
                            containerColor = palette.surfaceSubtle,
                            contentColor = palette.ink,
                            borderColor = palette.lineStrong,
                            onClick = { question = preset },
                        )
                    }
                }
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    label = { Text("提问内容") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(question) },
                enabled = question.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.cinnabar,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Icon(
                    imageVector = BanReadIcons.Sparkles,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("发送图问")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("重选", color = palette.ink2)
            }
        },
    )
}
