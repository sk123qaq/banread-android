package app.banread.app.ui.pdf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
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

@Composable
internal fun PdfMiniChrome(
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
                containerColor = if (state.cropModeEnabled) palette.selectedContainer else palette.surface,
                contentColor = if (state.cropModeEnabled) palette.selectedContent else palette.cinnabar,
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
internal fun PdfHud(
    state: PdfReaderUiState,
    onBack: () -> Unit,
    onOpenArchive: () -> Unit = {},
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
                IconButton(
                    onClick = onOpenArchive,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = BanReadIcons.BookArchive,
                        contentDescription = "读书档案",
                        tint = palette.ink2,
                        modifier = Modifier.size(20.dp),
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
                        containerColor = if (state.viewportState.autoCropEnabled) palette.selectedContainer else palette.surface,
                        contentColor = if (state.viewportState.autoCropEnabled) palette.selectedContent else palette.ink2,
                        borderColor = if (state.viewportState.autoCropEnabled) palette.cinnabar else palette.lineStrong,
                        leadingIcon = if (state.viewportState.autoCropEnabled) Icons.Filled.Check else null,
                        selected = state.viewportState.autoCropEnabled,
                        onClick = viewModel::toggleAutoCrop,
                    )
                    SingleLinePill(
                        text = "夜间反色",
                        containerColor = if (state.viewportState.invertColors) palette.selectedContainer else palette.surface,
                        contentColor = if (state.viewportState.invertColors) {
                            palette.selectedContent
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
