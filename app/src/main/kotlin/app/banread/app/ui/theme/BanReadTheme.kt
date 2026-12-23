package app.banread.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.Window
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.banread.model.ReaderTheme

enum class BanReadMotion {
    /** Fade only — ink-dry, page-turn feel. */
    FADE,

    /** Fade with a short horizontal drift — unfurling scroll. */
    SLIDE_FADE,

    /** Fade with a gentle scale — lamplight bloom. */
    FADE_SCALE,
}

@Immutable
data class BanReadPalette(
    val readerTheme: ReaderTheme,
    val labelZh: String,
    val paper: Color,
    val paperReading: Color,
    val paperDeep: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val line: Color,
    val lineStrong: Color,
    val cinnabar: Color,
    val cinnabarSoft: Color,
    val pine: Color,
    val pineSoft: Color,
    val amber: Color,
    val amberSoft: Color,
    val indigo: Color,
    val danger: Color,
    val dangerSoft: Color,
    val onAccent: Color,
    val onPine: Color,
    val onDanger: Color,
    val onIndigo: Color,
    val isDark: Boolean,
    val isEink: Boolean,
    val animationDurationMs: Int,
    val borderWidth: Dp,
    val cardElevation: Dp,
    val shapeXs: Dp = 6.dp,
    val shapeSm: Dp = 8.dp,
    val shapeMd: Dp = 14.dp,
    val shapeLg: Dp = 16.dp,
    val cornerCard: Dp = 12.dp,
    val cornerButton: Dp = 8.dp,
    val cornerChip: Dp = 999.dp,
    val buttonHeight: Dp = 40.dp,
    val motion: BanReadMotion = BanReadMotion.FADE,
    val floatingStyle: Boolean = false,
) {
    /**
     * Single selected-state vocabulary for tabs/chips/segmented controls.
     * Opaque soft tint + contrast-adjusted accent ink guarantees WCAG AA (>= 4.5:1)
     * regardless of whether the control sits on `paper`, `surface`, or `surfaceSubtle`.
     */
    val selectedContainer: Color
        get() = when {
            isEink -> surfaceSubtle
            floatingStyle -> surface
            else -> lerp(surface, cinnabar, if (isDark) 0.18f else 0.11f)
        }
    val selectedContent: Color
        get() = when {
            isEink -> ink
            floatingStyle -> ink
            else -> lerp(cinnabar, if (isDark) Color.White else Color.Black, if (isDark) 0.25f else 0.18f)
        }

    /**
     * Disabled foreground: clearly dimmer than active `ink3` metadata while staying
     * far more legible (~3.0-3.8:1) than alpha-faded 1.75:1 labels.
     */
    val disabledContent: Color
        get() = if (isEink) Color(0xFF555555) else lerp(surface, ink3, 0.74f)

    /** Sheet/modal elevation derived from cardElevation; flat themes stay flat. */
    val sheetElevation: Dp get() = if (isEink) 0.dp else (cardElevation * 4f).coerceAtMost(8.dp)

    /** HUD chrome elevation derived from cardElevation. */
    val hudElevation: Dp get() = if (isEink) 0.dp else (cardElevation * 2f).coerceAtMost(4.dp)

    fun <T> tweenSpec(): FiniteAnimationSpec<T> = tween(durationMillis = animationDurationMs)

    fun routeEnter(): EnterTransition = when (motion) {
        BanReadMotion.FADE -> fadeIn(animationSpec = tweenSpec())
        BanReadMotion.SLIDE_FADE -> fadeIn(animationSpec = tweenSpec()) +
            slideInHorizontally(animationSpec = tweenSpec(), initialOffsetX = { it / 8 })
        BanReadMotion.FADE_SCALE -> fadeIn(animationSpec = tweenSpec()) +
            scaleIn(animationSpec = tweenSpec(), initialScale = 0.96f)
    }

    fun routeExit(): ExitTransition = when (motion) {
        BanReadMotion.FADE -> fadeOut(animationSpec = tweenSpec())
        BanReadMotion.SLIDE_FADE -> fadeOut(animationSpec = tweenSpec()) +
            slideOutHorizontally(animationSpec = tweenSpec(), targetOffsetX = { -it / 12 })
        BanReadMotion.FADE_SCALE -> fadeOut(animationSpec = tweenSpec()) +
            scaleOut(animationSpec = tweenSpec(), targetScale = 0.97f)
    }
}

object BanReadPalettes {
    val PAPER_LIGHT = BanReadPalette(
        readerTheme = ReaderTheme.PAPER_LIGHT,
        labelZh = "素白",
        paper = Color(0xFFF7F4ED),
        paperReading = Color(0xFFFBF9F5),
        paperDeep = Color(0xFFEFEAE0),
        surface = Color(0xFFFDFBF7),
        surfaceSubtle = Color(0xFFF2EFE7),
        ink = Color(0xFF1E1E1E),
        ink2 = Color(0xFF4A4D52),
        ink3 = Color(0xFF666A70),
        line = Color(0xFFDCD9D0),
        lineStrong = Color(0xFFC2BEB2),
        cinnabar = Color(0xFFA8442F),
        cinnabarSoft = Color(0x1CA8442F),
        pine = Color(0xFF2F6A52),
        pineSoft = Color(0x1C2F6A52),
        amber = Color(0xFF87500E),
        amberSoft = Color(0x2487500E),
        indigo = Color(0xFF2C4056),
        danger = Color(0xFFB42318),
        dangerSoft = Color(0x1CB42318),
        onAccent = Color.White,
        onPine = Color.White,
        onDanger = Color.White,
        onIndigo = Color.White,
        isDark = false,
        isEink = false,
        animationDurationMs = 180,
        borderWidth = 1.dp,
        cardElevation = 1.dp,
    )

    val SEPIA_WARM = BanReadPalette(
        readerTheme = ReaderTheme.SEPIA_WARM,
        labelZh = "暖纸",
        paper = Color(0xFFF4F1E8),
        paperReading = Color(0xFFF4ECD8),
        paperDeep = Color(0xFFEAE4D6),
        surface = Color(0xFFFCF9F2),
        surfaceSubtle = Color(0xFFEFEAE0),
        ink = Color(0xFF181817),
        ink2 = Color(0xFF4E4A42),
        ink3 = Color(0xFF686258),
        line = Color(0xFFD8D1C2),
        lineStrong = Color(0xFFBEB6A4),
        cinnabar = Color(0xFFA8442F),
        cinnabarSoft = Color(0x1CA8442F),
        pine = Color(0xFF2F6A52),
        pineSoft = Color(0x1C2F6A52),
        amber = Color(0xFF87500E),
        amberSoft = Color(0x2487500E),
        indigo = Color(0xFF2C4056),
        danger = Color(0xFFB42318),
        dangerSoft = Color(0x1CB42318),
        onAccent = Color.White,
        onPine = Color.White,
        onDanger = Color.White,
        onIndigo = Color.White,
        isDark = false,
        isEink = false,
        animationDurationMs = 180,
        borderWidth = 1.dp,
        cardElevation = 1.dp,
    )

    val INK_WASH = BanReadPalette(
        readerTheme = ReaderTheme.INK_WASH,
        labelZh = "水墨留白",
        paper = Color(0xFFF6F1E7),
        paperReading = Color(0xFFFAF6EE),
        paperDeep = Color(0xFFEBE4D4),
        surface = Color(0xFFFDFBF6),
        surfaceSubtle = Color(0xFFEFE9DB),
        ink = Color(0xFF191919),
        ink2 = Color(0xFF4B4A45),
        ink3 = Color(0xFF655F53),
        line = Color(0xFFDDD6C6),
        lineStrong = Color(0xFFB9B09C),
        cinnabar = Color(0xFFB3402A),
        cinnabarSoft = Color(0x1CB3402A),
        pine = Color(0xFF46584C),
        pineSoft = Color(0x1C46584C),
        amber = Color(0xFF7A6A4F),
        amberSoft = Color(0x247A6A4F),
        indigo = Color(0xFF3B4653),
        danger = Color(0xFFA93226),
        dangerSoft = Color(0x1CA93226),
        onAccent = Color.White,
        onPine = Color.White,
        onDanger = Color.White,
        onIndigo = Color.White,
        isDark = false,
        isEink = false,
        animationDurationMs = 160,
        borderWidth = 1.dp,
        cardElevation = 3.dp,
        shapeXs = 6.dp,
        shapeSm = 10.dp,
        shapeMd = 16.dp,
        shapeLg = 24.dp,
        cornerCard = 18.dp,
        cornerButton = 999.dp,
        cornerChip = 999.dp,
        buttonHeight = 40.dp,
        motion = BanReadMotion.FADE,
        floatingStyle = true,
    )

    val MINERAL_LANDSCAPE = BanReadPalette(
        readerTheme = ReaderTheme.MINERAL_LANDSCAPE,
        labelZh = "青绿千里",
        paper = Color(0xFFF1EAD8),
        paperReading = Color(0xFFF6F0DF),
        paperDeep = Color(0xFFE4D9BC),
        surface = Color(0xFFFAF5E8),
        surfaceSubtle = Color(0xFFEAE0C6),
        ink = Color(0xFF173A36),
        ink2 = Color(0xFF41584F),
        ink3 = Color(0xFF4E6455),
        line = Color(0xFFD5C9A8),
        lineStrong = Color(0xFFB3A37E),
        cinnabar = Color(0xFFB23B26),
        cinnabarSoft = Color(0x1CB23B26),
        pine = Color(0xFF2F7050),
        pineSoft = Color(0x1C2F7050),
        amber = Color(0xFF8F6A1D),
        amberSoft = Color(0x248F6A1D),
        indigo = Color(0xFF256B74),
        danger = Color(0xFFA93226),
        dangerSoft = Color(0x1CA93226),
        onAccent = Color.White,
        onPine = Color.White,
        onDanger = Color.White,
        onIndigo = Color.White,
        isDark = false,
        isEink = false,
        animationDurationMs = 280,
        borderWidth = 1.dp,
        cardElevation = 2.dp,
        shapeXs = 10.dp,
        shapeSm = 16.dp,
        shapeMd = 20.dp,
        shapeLg = 24.dp,
        cornerCard = 20.dp,
        cornerButton = 999.dp,
        cornerChip = 999.dp,
        buttonHeight = 44.dp,
        motion = BanReadMotion.SLIDE_FADE,
    )

    val SLATE_NIGHT = BanReadPalette(
        readerTheme = ReaderTheme.SLATE_NIGHT,
        labelZh = "夜墨",
        paper = Color(0xFF131720),
        paperReading = Color(0xFF1A1F29),
        paperDeep = Color(0xFF10141C),
        surface = Color(0xFF232A37),
        surfaceSubtle = Color(0xFF2B3343),
        ink = Color(0xFFD8DEE9),
        ink2 = Color(0xFFB0B9C8),
        // Lightened from #8590A3: ink3 on surface (#232A37) was 4.47:1, below AA.
        ink3 = Color(0xFF93A2BC),
        line = Color(0xFF313A4B),
        lineStrong = Color(0xFF465268),
        cinnabar = Color(0xFFDF745D),
        cinnabarSoft = Color(0x2EDF745D),
        pine = Color(0xFF6CB8A6),
        pineSoft = Color(0x296CB8A6),
        amber = Color(0xFFE4A84E),
        amberSoft = Color(0x29E4A84E),
        indigo = Color(0xFF7EA5CE),
        danger = Color(0xFFF07167),
        dangerSoft = Color(0x2EF07167),
        onAccent = Color(0xFF10141C),
        onPine = Color(0xFF10141C),
        onDanger = Color(0xFF10141C),
        onIndigo = Color(0xFF10141C),
        isDark = true,
        isEink = false,
        animationDurationMs = 180,
        borderWidth = 1.dp,
        cardElevation = 2.dp,
    )

    val INDIGO_NIGHT = BanReadPalette(
        readerTheme = ReaderTheme.INDIGO_NIGHT,
        labelZh = "群青夜读",
        paper = Color(0xFF141A26),
        paperReading = Color(0xFF1B2333),
        paperDeep = Color(0xFF0E1219),
        surface = Color(0xFF202938),
        surfaceSubtle = Color(0xFF28344A),
        ink = Color(0xFFDEE4EE),
        ink2 = Color(0xFFAEBAD0),
        // Lightened from #8494B0: ink3 on surfaceSubtle (#28344A) was 4.07:1, below AA.
        ink3 = Color(0xFF93A6C4),
        line = Color(0xFF2C3A54),
        lineStrong = Color(0xFF44597A),
        cinnabar = Color(0xFFE8775C),
        cinnabarSoft = Color(0x2EE8775C),
        pine = Color(0xFF5FB39A),
        pineSoft = Color(0x2E5FB39A),
        amber = Color(0xFFE0A94F),
        amberSoft = Color(0x29E0A94F),
        indigo = Color(0xFF86AEDD),
        danger = Color(0xFFF07167),
        dangerSoft = Color(0x2EF07167),
        onAccent = Color(0xFF141A26),
        onPine = Color(0xFF10141C),
        onDanger = Color(0xFF10141C),
        onIndigo = Color(0xFF10141C),
        isDark = true,
        isEink = false,
        animationDurationMs = 220,
        borderWidth = 1.dp,
        cardElevation = 3.dp,
        shapeXs = 6.dp,
        shapeSm = 10.dp,
        shapeMd = 14.dp,
        shapeLg = 18.dp,
        cornerCard = 14.dp,
        cornerButton = 12.dp,
        cornerChip = 999.dp,
        buttonHeight = 40.dp,
        motion = BanReadMotion.FADE_SCALE,
    )

    val AMOLED_BLACK = BanReadPalette(
        readerTheme = ReaderTheme.AMOLED_BLACK,
        labelZh = "纯黑",
        paper = Color(0xFF000000),
        paperReading = Color(0xFF000000),
        paperDeep = Color(0xFF07080A),
        surface = Color(0xFF0D0F12),
        surfaceSubtle = Color(0xFF15181E),
        ink = Color(0xFFE5E7EB),
        ink2 = Color(0xFFB3B9C4),
        ink3 = Color(0xFF838A96),
        line = Color(0xFF22262E),
        lineStrong = Color(0xFF353B47),
        cinnabar = Color(0xFFDF745D),
        cinnabarSoft = Color(0x2EDF745D),
        pine = Color(0xFF6CB8A6),
        pineSoft = Color(0x296CB8A6),
        amber = Color(0xFFE4A84E),
        amberSoft = Color(0x29E4A84E),
        indigo = Color(0xFF7EA5CE),
        danger = Color(0xFFF07167),
        dangerSoft = Color(0x2EF07167),
        onAccent = Color(0xFF10141C),
        onPine = Color(0xFF10141C),
        onDanger = Color(0xFF10141C),
        onIndigo = Color(0xFF10141C),
        isDark = true,
        isEink = false,
        animationDurationMs = 180,
        borderWidth = 1.dp,
        cardElevation = 0.dp,
    )

    val EINK_HIGH_CONTRAST = BanReadPalette(
        readerTheme = ReaderTheme.EINK_HIGH_CONTRAST,
        labelZh = "墨水屏",
        paper = Color(0xFFFFFFFF),
        paperReading = Color(0xFFFFFFFF),
        paperDeep = Color(0xFFFFFFFF),
        surface = Color(0xFFFFFFFF),
        surfaceSubtle = Color(0xFFF2F2F2),
        ink = Color(0xFF000000),
        ink2 = Color(0xFF000000),
        ink3 = Color(0xFF222222),
        line = Color(0xFF000000),
        lineStrong = Color(0xFF000000),
        cinnabar = Color(0xFF000000),
        cinnabarSoft = Color(0x14000000),
        pine = Color(0xFF000000),
        pineSoft = Color(0x14000000),
        amber = Color(0xFF111111),
        amberSoft = Color(0x14000000),
        indigo = Color(0xFF000000),
        danger = Color(0xFF000000),
        dangerSoft = Color(0x1A000000),
        onAccent = Color.White,
        onPine = Color.White,
        onDanger = Color.White,
        onIndigo = Color.White,
        isDark = false,
        isEink = true,
        animationDurationMs = 0,
        borderWidth = 1.dp,
        cardElevation = 0.dp,
    )

    fun forTheme(theme: ReaderTheme): BanReadPalette = when (theme) {
        ReaderTheme.PAPER_LIGHT -> PAPER_LIGHT
        ReaderTheme.SEPIA_WARM -> SEPIA_WARM
        ReaderTheme.SLATE_NIGHT -> SLATE_NIGHT
        ReaderTheme.AMOLED_BLACK -> AMOLED_BLACK
        ReaderTheme.EINK_HIGH_CONTRAST -> EINK_HIGH_CONTRAST
        ReaderTheme.INK_WASH -> INK_WASH
        ReaderTheme.MINERAL_LANDSCAPE -> MINERAL_LANDSCAPE
        ReaderTheme.INDIGO_NIGHT -> INDIGO_NIGHT
    }
}

val LocalBanReadPalette = staticCompositionLocalOf { BanReadPalettes.SEPIA_WARM }


private val BanReadTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
    ),
    // Ladder above the 11sp floor for informational meta text; new code should
    // prefer these styles over ad-hoc fontSize overrides (floor: 11.sp).
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
    ),
)

@Composable
fun BanReadTheme(
    readerTheme: ReaderTheme,
    content: @Composable () -> Unit,
) {
    val palette = BanReadPalettes.forTheme(readerTheme)
    val colorScheme = if (palette.isDark) {
        darkColorScheme(
            primary = palette.cinnabar,
            onPrimary = palette.onAccent,
            secondary = palette.pine,
            onSecondary = palette.onPine,
            background = palette.paper,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.ink2,
            outline = palette.lineStrong,
            outlineVariant = palette.line,
            error = palette.danger,
            onError = palette.onDanger,
        )
    } else {
        lightColorScheme(
            primary = palette.cinnabar,
            onPrimary = palette.onAccent,
            secondary = palette.pine,
            onSecondary = palette.onPine,
            background = palette.paper,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.ink2,
            outline = palette.lineStrong,
            outlineVariant = palette.line,
            error = palette.danger,
            onError = palette.onDanger,
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            view.context.findActivityWindow()?.let { window ->
                applySystemBarAppearance(window, view, readerTheme)
            }
        }
    }

    CompositionLocalProvider(LocalBanReadPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = Shapes(
                extraSmall = RoundedCornerShape(palette.shapeXs),
                small = RoundedCornerShape(palette.shapeSm),
                medium = RoundedCornerShape(palette.shapeMd),
                large = RoundedCornerShape(palette.shapeLg),
            ),
            typography = BanReadTypography,
            content = content,
        )
    }
}

fun isLightSystemBars(theme: ReaderTheme): Boolean = !BanReadPalettes.forTheme(theme).isDark

internal fun applySystemBarAppearance(window: Window, view: View, theme: ReaderTheme) {
    val lightSystemBars = isLightSystemBars(theme)
    val controller = WindowCompat.getInsetsController(window, view)
    controller.isAppearanceLightStatusBars = lightSystemBars
    controller.isAppearanceLightNavigationBars = lightSystemBars
}

private tailrec fun Context.findActivityWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.findActivityWindow()
    else -> null
}

object BanReadTheme {
    val palette: BanReadPalette
        @Composable
        get() = LocalBanReadPalette.current
}

/**
 * Picks a legible foreground (near-black or white) for an arbitrary background color.
 */
fun contrastOnColor(background: Color): Color =
    if (background.luminance() > 0.45f) Color(0xFF10141C) else Color.White

/**
 * Parses a `#RRGGBB` or `#AARRGGBB` hex string safely, falling back to a neutral cloth color.
 */
fun parseHexColorOrFallback(hex: String?, fallback: Color = Color(0xFF2C4056)): Color {
    val raw = hex?.trim()?.removePrefix("#") ?: return fallback
    return runCatching {
        when (raw.length) {
            6 -> Color((0xFF000000L or raw.toLong(16)).toInt())
            8 -> Color(raw.toLong(16).toInt())
            else -> fallback
        }
    }.getOrDefault(fallback)
}
