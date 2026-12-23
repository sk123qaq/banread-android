package app.banread.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.theme.BanReadMotion
import app.banread.app.ui.theme.BanReadPalette
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.BlockId
import app.banread.model.ChapterOrdinal
import app.banread.model.ReadProfileId
import app.banread.model.ReaderTheme
import app.banread.model.registry.ReadProfile

enum class MainTab {
    BOOKSHELF,
    SETTINGS,
}

val LITERATURE_SUB_KINDS: List<Pair<String, String>> = listOf(
    "fiction" to "小说 (fiction)",
    "drama" to "戏剧 (drama)",
    "poetry" to "诗歌 (poetry)",
    "essay" to "散文随笔 (essay)",
)

fun formatProfileBadge(
    profileName: String,
    profileId: ReadProfileId,
    literatureSubKind: String?,
): String {
    if (profileId.raw == "literature" && !literatureSubKind.isNullOrBlank()) {
        val label = when (literatureSubKind.lowercase()) {
            "fiction" -> "小说"
            "drama" -> "戏剧"
            "poetry" -> "诗歌"
            "essay" -> "散文随笔"
            else -> literatureSubKind
        }
        return "$profileName · $label"
    }
    return profileName
}

/**
 * Caps page content at a comfortable measure on tablets and landscape phones.
 *
 * The parent container must center its children (for example
 * `Column(horizontalAlignment = Alignment.CenterHorizontally)`).
 */
fun Modifier.banReadCenteredContent(maxWidth: Dp = 640.dp): Modifier =
    this.widthIn(max = maxWidth).fillMaxWidth()

/**
 * A [LazyColumn] whose viewport still spans the full width (so the side margins
 * stay scrollable) while every item is centered inside a [maxWidth] column.
 */
@Composable
fun BanReadCenteredLazyColumn(
    modifier: Modifier = Modifier,
    maxWidth: Dp = 640.dp,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val extraSide = ((this.maxWidth - maxWidth) / 2).coerceAtLeast(0.dp)
        val layoutDirection = LocalLayoutDirection.current
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection) + extraSide,
                end = contentPadding.calculateEndPadding(layoutDirection) + extraSide,
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding(),
            ),
            verticalArrangement = verticalArrangement,
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

@Composable
fun BanReadSeal(
    size: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(palette.cinnabar),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "伴",
            color = palette.onAccent,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.56f).sp,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private val WarmShadowAmbient = Color(0x28262012)
private val WarmShadowSpot = Color(0x3D262012)

internal fun Modifier.banReadFloatingShadow(
    elevation: Dp,
    shape: Shape,
    palette: BanReadPalette,
): Modifier = if (palette.isEink || elevation <= 0.dp) {
    this
} else if (palette.floatingStyle) {
    this.shadow(
        elevation = elevation,
        shape = shape,
        clip = false,
        ambientColor = WarmShadowAmbient,
        spotColor = WarmShadowSpot,
    )
} else {
    this.shadow(elevation = elevation, shape = shape, clip = false)
}

@Composable
internal fun BanReadSealDot(
    color: Color,
    size: Dp = 7.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(2.dp))
            .background(color),
    )
}

@Composable
fun BanReadTopBar(
    title: String,
    modifier: Modifier = Modifier,
    showSeal: Boolean = false,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val palette = BanReadTheme.palette
    val isFloating = palette.floatingStyle
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = if (isFloating) palette.paper else palette.surface,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                        if (isFloating) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .banReadFloatingShadow(4.dp, androidx.compose.foundation.shape.CircleShape, palette)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(palette.surface),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "返回",
                                    tint = palette.ink2,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回",
                                tint = palette.ink,
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                } else if (showSeal) {
                    BanReadSeal(size = 24.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = title,
                    color = palette.ink,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
            if (!isFloating) {
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            }
        }
    }
}

@Composable
fun BanReadBottomNav(
    activeTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface,
        shadowElevation = 0.dp,
    ) {
        Column {
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BottomNavItem(
                    label = "书架",
                    glyph = "书",
                    selected = activeTab == MainTab.BOOKSHELF,
                    onClick = { onSelectTab(MainTab.BOOKSHELF) },
                    modifier = Modifier.weight(1f),
                )
                BottomNavItem(
                    label = "设置",
                    glyph = null,
                    selected = activeTab == MainTab.SETTINGS,
                    onClick = { onSelectTab(MainTab.SETTINGS) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    label: String,
    glyph: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    val tint = when {
        selected && palette.floatingStyle -> palette.ink
        selected -> palette.cinnabar
        else -> palette.ink3
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(palette.cornerButton))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (glyph != null) BanReadIcons.Bookshelf else Icons.Filled.Settings,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
        if (palette.floatingStyle) {
            Spacer(Modifier.height(2.dp))
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(if (selected) palette.cinnabar else Color.Transparent),
            )
        }
    }
}

@Composable
fun BanReadSurfaceCard(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    padding: PaddingValues = PaddingValues(12.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = BanReadTheme.palette
    val shape = RoundedCornerShape(palette.cornerCard)
    val useFloating = palette.floatingStyle
    val border = when {
        palette.isEink -> BorderStroke(palette.borderWidth, Color.Black)
        useFloating && !highlighted -> null
        highlighted -> BorderStroke(1.5.dp, palette.cinnabar)
        else -> BorderStroke(palette.borderWidth, palette.line)
    }
    val elevation = when {
        palette.isEink -> 0.dp
        useFloating && highlighted -> 6.dp
        useFloating -> palette.cardElevation
        else -> palette.cardElevation
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (useFloating) Modifier.banReadFloatingShadow(elevation, shape, palette) else Modifier)
            .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier),
        color = palette.surface,
        shape = shape,
        border = border,
        shadowElevation = if (useFloating) 0.dp else elevation,
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

/** Paper-ink switch colors; replaces default Material unchecked lavender-grey. */
@Composable
fun banReadSwitchColors(): SwitchColors {
    val palette = BanReadTheme.palette
    return if (palette.floatingStyle) {
        SwitchDefaults.colors(
            checkedThumbColor = palette.surface,
            checkedTrackColor = palette.ink,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = palette.surface,
            uncheckedTrackColor = Color(0xFFE0D6BE),
            uncheckedBorderColor = Color.Transparent,
            disabledCheckedThumbColor = palette.surface.copy(alpha = 0.7f),
            disabledCheckedTrackColor = palette.ink.copy(alpha = 0.35f),
            disabledCheckedBorderColor = Color.Transparent,
            disabledUncheckedThumbColor = palette.surface.copy(alpha = 0.7f),
            disabledUncheckedTrackColor = Color(0xFFEAE3D2),
            disabledUncheckedBorderColor = Color.Transparent,
        )
    } else {
        SwitchDefaults.colors(
            checkedThumbColor = palette.onAccent,
            checkedTrackColor = palette.cinnabar,
            checkedBorderColor = palette.cinnabar,
            uncheckedThumbColor = palette.ink2,
            uncheckedTrackColor = palette.surfaceSubtle,
            uncheckedBorderColor = palette.lineStrong,
            disabledCheckedThumbColor = palette.onAccent.copy(alpha = 0.6f),
            disabledCheckedTrackColor = palette.cinnabar.copy(alpha = 0.4f),
            disabledCheckedBorderColor = palette.cinnabar.copy(alpha = 0.4f),
            disabledUncheckedThumbColor = palette.disabledContent.copy(alpha = 0.5f),
            disabledUncheckedTrackColor = palette.surfaceSubtle,
            disabledUncheckedBorderColor = palette.line,
        )
    }
}

/** Compact non-interactive tag (badges like EPUB / 在读). No touch target. */
@Composable
fun BanReadTag(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    contentColor: Color? = null,
    borderColor: Color? = null,
    leadingIcon: ImageVector? = null,
) {
    val palette = BanReadTheme.palette
    val useFloating = palette.floatingStyle
    val bg = if (useFloating && containerColor == null) palette.surfaceSubtle else (containerColor ?: palette.surfaceSubtle)
    val fg = contentColor ?: palette.ink2
    val border = borderColor ?: palette.line
    val shape = RoundedCornerShape(palette.cornerChip)
    Surface(
        modifier = modifier,
        color = bg,
        shape = shape,
        border = if (useFloating) null else BorderStroke(if (palette.isEink) 1.dp else 0.75.dp, border),
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(13.dp),
                )
            }
            PillLabel(text = text, color = fg)
        }
    }
}

/**
 * Interactive chip: compact visual pill centered in a 44dp touch region, so
 * rows stay dense while the hit area meets the minimum touch target.
 */
@Composable
fun BanReadChip(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    contentColor: Color? = null,
    borderColor: Color? = null,
    onClick: () -> Unit,
    selected: Boolean? = null,
    role: Role = Role.Button,
    leadingIcon: ImageVector? = null,
    fillWidth: Boolean = false,
    onCard: Boolean = false,
) {
    val palette = BanReadTheme.palette
    val useFloating = palette.floatingStyle
    val isSelected = selected == true
    val bg = if (useFloating) {
        if (onCard && !isSelected) palette.paper else palette.surface
    } else {
        containerColor ?: palette.surfaceSubtle
    }
    val fg = if (useFloating) {
        if (isSelected) palette.ink else (contentColor ?: palette.ink2)
    } else {
        contentColor ?: palette.ink2
    }
    val border = borderColor ?: palette.line
    val shape = RoundedCornerShape(palette.cornerChip)
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(shape)
            .clickable(role = role, onClick = onClick)
            .then(
                if (selected != null) {
                    Modifier.semantics {
                        this.role = role
                        this.selected = selected
                    }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val floatingElevation = when {
            isSelected -> 6.dp
            onCard -> 0.dp
            else -> 2.dp
        }
        Surface(
            modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier).then(
                if (useFloating && floatingElevation > 0.dp) {
                    Modifier.banReadFloatingShadow(floatingElevation, shape, palette)
                } else {
                    Modifier
                },
            ),
            color = bg,
            shape = shape,
            border = if (useFloating) null else BorderStroke(if (palette.isEink) 1.dp else 0.75.dp, border),
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier)
                    .padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            ) {
                if (useFloating && isSelected) {
                    BanReadSealDot(color = palette.cinnabar, size = 6.5.dp)
                } else if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(13.dp),
                    )
                }
                PillLabel(text = text, color = fg, bold = useFloating && isSelected)
            }
        }
    }
}

@Composable
private fun PillLabel(text: String, color: Color, bold: Boolean = false) {
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (bold) FontWeight.SemiBold else MaterialTheme.typography.labelSmall.fontWeight,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Uniform 4x2 theme selector grid shared by the reader theme sheet and Settings main page.
 * Guarantees all 8 theme cards have identical width, height, and swatch alignment.
 */
@Composable
fun BanReadThemeGrid(
    selectedTheme: ReaderTheme,
    onSelectTheme: (ReaderTheme) -> Unit,
    modifier: Modifier = Modifier,
    onCard: Boolean = false,
) {
    val palette = BanReadTheme.palette
    val useFloating = palette.floatingStyle
    val tileShape = RoundedCornerShape(if (useFloating) 12.dp else palette.cornerButton)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        ReaderTheme.entries.chunked(4).forEach { rowThemes ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowThemes.forEach { option ->
                    val pal = BanReadPalettes.forTheme(option)
                    val selected = selectedTheme == option
                    val bg = when {
                        useFloating && onCard && !selected -> palette.paper
                        useFloating -> palette.surface
                        selected -> palette.selectedContainer
                        else -> palette.surfaceSubtle
                    }
                    val border = when {
                        useFloating -> null
                        selected -> BorderStroke(1.5.dp, palette.cinnabar)
                        else -> BorderStroke(1.dp, palette.lineStrong)
                    }
                    val floatingElevation = when {
                        selected -> 6.dp
                        onCard -> 0.dp
                        else -> 2.dp
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(58.dp)
                            .then(
                                if (useFloating && floatingElevation > 0.dp) {
                                    Modifier.banReadFloatingShadow(floatingElevation, tileShape, palette)
                                } else {
                                    Modifier
                                },
                            )
                            .clip(tileShape)
                            .selectable(selected = selected, role = Role.RadioButton) {
                                onSelectTheme(option)
                            },
                        color = bg,
                        shape = tileShape,
                        border = border,
                        shadowElevation = 0.dp,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 2.dp, vertical = 7.dp),
                        ) {
                            if (useFloating && selected) {
                                BanReadSealDot(
                                    color = palette.cinnabar,
                                    size = 5.dp,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(end = 3.dp),
                                )
                            }
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(androidx.compose.foundation.shape.CircleShape)
                                            .background(pal.paperReading)
                                            .border(0.75.dp, pal.ink.copy(alpha = 0.45f), androidx.compose.foundation.shape.CircleShape),
                                    )
                                    Text(
                                        text = pal.labelZh,
                                        color = if (selected) {
                                            if (useFloating) palette.ink else palette.selectedContent
                                        } else {
                                            palette.ink2
                                        },
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BanReadThemeDots(
                                    paperReading = pal.paperReading,
                                    paper = pal.paper,
                                    ink = pal.ink,
                                    cinnabar = pal.cinnabar,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Four-dot theme thumbnail shared by the settings grid and the reader theme sheet. */
@Composable
fun BanReadThemeDots(
    paperReading: Color,
    paper: Color,
    ink: Color,
    cinnabar: Color,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        listOf(paperReading, paper, ink, cinnabar).forEach { dot ->
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(dot)
                    .border(0.5.dp, palette.line, androidx.compose.foundation.shape.CircleShape),
            )
        }
    }
}

/**
 * Compatibility entry point: clickable calls render as [BanReadChip]
 * (44dp touch region), non-clickable calls render as compact [BanReadTag].
 */
@Composable
fun SingleLinePill(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    contentColor: Color? = null,
    borderColor: Color? = null,
    onClick: (() -> Unit)? = null,
    selected: Boolean? = null,
    role: Role = Role.Button,
    leadingIcon: ImageVector? = null,
    fillWidth: Boolean = false,
    onCard: Boolean = false,
) {
    if (onClick != null) {
        BanReadChip(
            text = text,
            modifier = modifier,
            containerColor = containerColor,
            contentColor = contentColor,
            borderColor = borderColor,
            onClick = onClick,
            selected = selected,
            role = role,
            leadingIcon = leadingIcon,
            fillWidth = fillWidth,
            onCard = onCard,
        )
    } else {
        BanReadTag(
            text = text,
            modifier = modifier,
            containerColor = containerColor,
            contentColor = contentColor,
            borderColor = borderColor,
            leadingIcon = leadingIcon,
        )
    }
}

@Composable
fun PerspectivePickerDialog(
    profiles: List<ReadProfile>,
    currentProfileId: ReadProfileId,
    currentSubKind: String?,
    literatureSubKindHints: Map<String, String>,
    onSelect: (ReadProfileId, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink2,
        title = {
            Text(
                text = "切换伴读阅读视角（6+1）",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                profiles.forEach { profile ->
                    val isSelected = profile.readType == currentProfileId
                    val isLit = profile.readType.raw == "literature"
                    BanReadSurfaceCard(
                        highlighted = isSelected,
                        padding = PaddingValues(10.dp),
                        onClick = {
                            val nextSub = if (isLit) {
                                currentSubKind?.takeIf { it.isNotBlank() } ?: "fiction"
                            } else {
                                null
                            }
                            onSelect(profile.readType, nextSub)
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = profile.adlerCategory.ifBlank { profile.name },
                                color = palette.ink,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                modifier = Modifier.weight(1f),
                            )
                            if (isSelected) {
                                SingleLinePill(
                                    text = "当前",
                                    containerColor = palette.cinnabarSoft,
                                    contentColor = palette.cinnabar,
                                    borderColor = palette.cinnabar,
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = profile.goal,
                            color = palette.ink2,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                        if (isLit) {
                            Spacer(Modifier.height(8.dp))
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LITERATURE_SUB_KINDS.forEach { (key, label) ->
                                    val subSel = isSelected && (currentSubKind ?: "fiction") == key
                                    SingleLinePill(
                                        text = label,
                                        containerColor = if (subSel) palette.cinnabar else palette.surfaceSubtle,
                                        contentColor = if (subSel) palette.onAccent else palette.ink,
                                        borderColor = if (subSel) palette.cinnabar else palette.lineStrong,
                                        onClick = { onSelect(profile.readType, key) },
                                    )
                                }
                            }
                            val activeHint = literatureSubKindHints[currentSubKind ?: "fiction"]
                            if (!activeHint.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = activeHint,
                                    color = palette.ink3,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = palette.ink2)
            }
        },
    )
}

private val BLOCK_CHIP_REGEX = Regex("""`?\[(B\d+)\]`?""")
private val HEADING_PREFIX = Regex("^#{1,6} ")
private val TAG_REGEX = Regex("""\[(原文|补充|举例)]""")
private val DIVIDER_LINE = Regex("^(?:-{3,}|\\*{3,}|_{3,})$")
private val INLINE_MARKDOWN_REGEX = Regex(
    """\*\*([^*]+)\*\*|`([^`]+)`|(?<!\*)\*(?!\s)([^*]+?)(?<!\s)\*(?!\*)|${TAG_REGEX.pattern}""",
)

internal fun inlineMarkdownAnnotatedString(
    text: String,
    tagColor: (String) -> Color,
    codeBackground: Color,
): AnnotatedString = buildAnnotatedString {
    var index = 0
    for (match in INLINE_MARKDOWN_REGEX.findAll(text)) {
        if (match.range.first > index) append(text.substring(index, match.range.first))
        when {
            match.groupValues[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                append(match.groupValues[1])
            }
            match.groupValues[2].isNotEmpty() -> withStyle(
                SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground),
            ) {
                append(match.groupValues[2])
            }
            match.groupValues[3].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append(match.groupValues[3])
            }
            else -> {
                val tag = match.groupValues[4]
                withStyle(SpanStyle(color = tagColor(tag), fontWeight = FontWeight.Bold)) {
                    append("[$tag]")
                }
            }
        }
        index = match.range.last + 1
    }
    if (index < text.length) append(text.substring(index))
}

internal fun markdownHeadingText(line: String): String? =
    if (HEADING_PREFIX.containsMatchIn(line)) HEADING_PREFIX.replace(line, "") else null

internal fun isMarkdownDivider(line: String): Boolean = DIVIDER_LINE.matches(line)

/**
 * Renders prose with `[原文]` / `[补充]` provenance coloring and clickable `[Bxx]` block chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClickableBlockMarkdownText(
    markdown: String,
    onBlockJump: (BlockId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    val lines = markdown.replace("\r\n", "\n").split('\n')

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        lines.forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            if (isMarkdownDivider(line)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(palette.line)
                )
                return@forEach
            }

            val headingText = markdownHeadingText(line)
            val isHeading = headingText != null
            val cleanLine = when {
                headingText != null -> headingText
                line.startsWith("- ") -> "• " + line.removePrefix("- ")
                line.startsWith("* ") -> "• " + line.removePrefix("* ")
                else -> line
            }

            val blockRefs = BLOCK_CHIP_REGEX.findAll(cleanLine)
                .mapNotNull { m -> runCatching { BlockId(m.groupValues[1]) }.getOrNull() }
                .distinctBy { it.value }
                .toList()

            val annotated = inlineMarkdownAnnotatedString(
                text = cleanLine,
                tagColor = { tag -> if (tag == "原文") palette.pine else palette.amber },
                codeBackground = palette.paperDeep,
            )

            Text(
                text = annotated,
                color = palette.ink,
                fontSize = if (isHeading) 14.sp else 13.sp,
                fontWeight = if (isHeading) FontWeight.Bold else FontWeight.Normal,
                fontFamily = if (isHeading) FontFamily.Serif else FontFamily.Default,
                lineHeight = 20.sp,
            )

            if (blockRefs.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    blockRefs.forEach { bid ->
                        SingleLinePill(
                            text = bid.value,
                            leadingIcon = BanReadIcons.LinkArrow,
                            containerColor = palette.cinnabarSoft,
                            contentColor = palette.cinnabar,
                            borderColor = palette.cinnabar,
                            onClick = { onBlockJump(bid) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CompactActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    danger: Boolean = false,
) {
    val palette = BanReadTheme.palette
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if ((palette.floatingStyle || palette.motion == BanReadMotion.FADE_SCALE) && pressed && enabled) 0.97f else 1f,
        animationSpec = palette.tweenSpec(),
        label = "compactButtonPress",
    )
    val buttonModifier = modifier
        .defaultMinSize(minHeight = palette.buttonHeight)
        .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
    if (palette.floatingStyle) {
        val shape = RoundedCornerShape(999.dp)
        val elevation = when {
            !enabled -> 0.dp
            primary -> 7.dp
            danger -> 4.dp
            else -> 3.dp
        }
        val bg = if (enabled) palette.surface else palette.ink.copy(alpha = 0.05f)
        val fg = when {
            !enabled -> palette.disabledContent
            danger -> palette.danger
            else -> palette.ink
        }
        Surface(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = buttonModifier
                .defaultMinSize(minHeight = 40.dp)
                .banReadFloatingShadow(elevation, shape, palette),
            shape = shape,
            color = bg,
            contentColor = fg,
            shadowElevation = 0.dp,
            border = null,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if ((primary || danger) && enabled) {
                    BanReadSealDot(
                        color = if (danger) palette.danger else palette.cinnabar,
                        size = 7.5.dp,
                    )
                    Spacer(Modifier.width(7.dp))
                }
                Text(
                    text = label,
                    fontSize = 12.5.sp,
                    fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else if (primary) {
        Button(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = buttonModifier,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(palette.cornerButton),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (danger) palette.danger else palette.cinnabar,
                contentColor = if (danger) palette.onDanger else palette.onAccent,
            ),
        ) {
            Text(text = label, fontSize = 12.sp, maxLines = 1, softWrap = false)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = buttonModifier,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(palette.cornerButton),
            border = BorderStroke(1.dp, if (danger) palette.danger else palette.lineStrong),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = palette.surface,
                contentColor = if (danger) palette.danger else palette.ink,
            ),
        ) {
            Text(text = label, fontSize = 12.sp, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
fun SmallIconPillButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    val useFloating = palette.floatingStyle
    val shape = RoundedCornerShape(palette.cornerButton)
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = if (useFloating) Modifier.banReadFloatingShadow(3.dp, shape, palette) else Modifier,
            color = palette.surface,
            shape = shape,
            border = if (useFloating) null else BorderStroke(1.dp, palette.lineStrong),
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = palette.ink,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = label,
                    color = palette.ink,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

internal val IconAdd = Icons.Filled.Add
internal val IconCheck = Icons.Filled.Check
internal val IconClose = Icons.Filled.Close
internal val IconLock = Icons.Filled.Lock

@Composable
fun RemoteCursorBannerCard(
    message: String,
    onJump: () -> Unit,
    onIgnore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(palette.borderWidth, palette.pine),
        shadowElevation = palette.cardElevation,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = message,
                color = palette.ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SingleLinePill(
                text = "跳转",
                containerColor = palette.cinnabar,
                contentColor = palette.onAccent,
                borderColor = palette.cinnabar,
                onClick = onJump,
            )
            SingleLinePill(
                text = "忽略",
                containerColor = palette.surfaceSubtle,
                contentColor = palette.ink2,
                borderColor = palette.lineStrong,
                onClick = onIgnore,
            )
        }
    }
}
