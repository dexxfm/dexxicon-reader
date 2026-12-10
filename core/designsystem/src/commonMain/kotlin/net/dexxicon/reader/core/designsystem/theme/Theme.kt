package net.dexxicon.reader.core.designsystem.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.border
import net.dexxicon.reader.core.designsystem.component.CoverBadges
import net.dexxicon.reader.core.designsystem.component.LocalCoverBadges

// issue #395 — the "cinema" look: near-black or near-white grounds that let covers carry the
// colour, one teal family for the app's own controls (the floating menu above all), and
// neutral chips. A book's own screens are re-coloured from its cover by [CoverTheme].
internal val LightColors = lightColorScheme(
    primary = Teal700,
    onPrimary = Color.White,
    primaryContainer = Mint,
    onPrimaryContainer = Teal900,
    secondary = Paper600,
    onSecondary = Color.White,
    secondaryContainer = Paper300,
    onSecondaryContainer = Ink900,
    tertiary = Teal900,
    onTertiary = Color.White,
    background = Paper50,
    onBackground = Ink900,
    surface = Paper50,
    onSurface = Ink900,
    surfaceVariant = Paper300,
    onSurfaceVariant = Paper600,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Paper100,
    surfaceContainer = Paper200,
    surfaceContainerHigh = Paper300,
    surfaceContainerHighest = Paper400,
    outline = Paper500,
    outlineVariant = Paper400,
    error = ErrorRed,
    onError = Color.White,
)

internal val DarkColors = darkColorScheme(
    primary = Mint,
    onPrimary = Teal900,
    primaryContainer = Teal800,
    onPrimaryContainer = MintPale,
    secondary = Ink200,
    onSecondary = Ink900,
    secondaryContainer = Ink600,
    onSecondaryContainer = Ink50,
    tertiary = MintPale,
    onTertiary = Teal900,
    background = Ink950,
    onBackground = Ink50,
    surface = Ink950,
    onSurface = Ink50,
    surfaceVariant = Ink600,
    onSurfaceVariant = Ink200,
    surfaceContainerLowest = Ink950,
    surfaceContainerLow = Ink900,
    surfaceContainer = Ink800,
    surfaceContainerHigh = Ink700,
    surfaceContainerHighest = Ink600,
    outline = Ink400,
    outlineVariant = Ink600,
    error = ErrorRedDark,
    onError = Ink950,
)

/**
 * issue #613 — the E-ink look: pure black on white, no tints, no dimming behind sheets. The
 * selected thing is filled black with white on it; everything else is black on white, so an
 * e-ink panel shows it at full contrast. One light grey is kept for the raised
 * container levels and the unfilled part of a slider.
 */
internal val EinkColors = lightColorScheme(
    primary = Color.Black,
    onPrimary = Color.White,
    primaryContainer = Color.White,
    onPrimaryContainer = Color.Black,
    inversePrimary = Color.White,
    secondary = Color.Black,
    onSecondary = Color.White,
    // Grey, not black: Material's sliders draw their unfilled track in this colour.
    secondaryContainer = EinkGrey,
    onSecondaryContainer = Color.Black,
    tertiary = Color.Black,
    onTertiary = Color.White,
    tertiaryContainer = Color.White,
    onTertiaryContainer = Color.Black,
    background = Color.White,
    onBackground = Color.Black,
    surface = Color.White,
    onSurface = Color.Black,
    surfaceVariant = Color.White,
    onSurfaceVariant = Color.Black,
    surfaceTint = Color.White,
    inverseSurface = Color.Black,
    inverseOnSurface = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = EinkGrey,
    surfaceContainerHighest = EinkGrey,
    outline = Color.Black,
    outlineVariant = Color.Black,
    scrim = Color.Transparent,
    error = Color.Black,
    onError = Color.White,
    errorContainer = Color.White,
    onErrorContainer = Color.Black,
)

/**
 * Phase 4 restructure (issue #126) — the one `DexxiconTheme`, used by native `:app` and
 * `:shared` alike (previously two near-identical copies: this module's own, with dynamic
 * color, and a narrower one in shared/theme/Theme.kt with no dynamic color and no manual
 * light/dark/system override). [dynamicColor] only ever does anything on Android 12+
 * ([resolveDynamicColorScheme]'s androidMain actual) — its iosMain actual always returns
 * null, so passing `true` on iOS is a harmless no-op rather than a platform check every
 * call site would otherwise need.
 */
@Composable
fun DexxiconTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    /** issue #613 — the E-ink look ([EinkColors]); wins over [darkTheme] and [dynamicColor]. */
    eink: Boolean = false,
    dynamicColor: Boolean = false,
    /** The user's cover-overlay settings (issue #252) — see [CoverBadges]. */
    coverBadges: CoverBadges = CoverBadges(),
    content: @Composable () -> Unit,
) {
    val dark = darkTheme && !eink
    val dynamicScheme = if (dynamicColor && !eink) resolveDynamicColorScheme(dark) else null
    val colorScheme = when {
        eink -> EinkColors
        dynamicScheme != null -> dynamicScheme
        dark -> DarkColors
        else -> LightColors
    }
    SystemBarsAppearance(dark)

    CompositionLocalProvider(
        LocalCoverBadges provides coverBadges,
        LocalDarkTheme provides dark,
        LocalEink provides eink,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = dexxiconTypography(),
            shapes = DexxiconShapes,
            content = content,
        )
    }
}

/**
 * issue #308 — whether [DexxiconTheme] is drawing dark: the in-app Light/Dark/System setting,
 * resolved. Read this rather than `isSystemInDarkTheme()`, which is the phone's setting and
 * disagrees whenever the app's theme is set to Light or Dark explicitly.
 */
val LocalDarkTheme = staticCompositionLocalOf { false }

/**
 * issue #613 — whether [DexxiconTheme] is drawing the E-ink look. Where something casts a
 * shadow or animates, it checks this to draw a black outline instead, or to skip the motion.
 */
val LocalEink = staticCompositionLocalOf { false }

/** issue #613 — [elevation], or none under E-ink (shadows smear on an e-ink panel). */
@Composable
fun einkShadow(elevation: Dp): Dp = if (LocalEink.current) 0.dp else elevation

/** issue #613 — a black outline in place of a shadow, under E-ink only. */
@Composable
fun Modifier.einkOutline(shape: Shape): Modifier =
    if (LocalEink.current) border(EinkOutlineWidth, Color.Black, shape) else this

/**
 * issue #638 — the ground of a control that sits on the page in a light grey (a search field, a
 * filter chip): white under E-ink, where [einkControlBorder] outlines it in black instead.
 */
fun controlContainer(scheme: ColorScheme, eink: Boolean): Color =
    if (eink) scheme.surface else scheme.surfaceContainerHigh

/** issue #638 — the black outline of such a control under E-ink, unless it's [filled] black already. */
fun einkControlBorder(eink: Boolean, filled: Boolean = false): BorderStroke? =
    if (eink && !filled) BorderStroke(EinkOutlineWidth, Color.Black) else null

/** issue #613 — a black border for a Surface that would otherwise cast a shadow, under E-ink only. */
@Composable
fun einkBorder(): BorderStroke? = if (LocalEink.current) BorderStroke(EinkOutlineWidth, Color.Black) else null

/**
 * issue #613 — a bottom sheet's scrim: none under E-ink. Material's default is the scheme's
 * scrim colour at 32%, which would still dim the page even with a transparent scrim colour.
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun einkSheetScrim(): Color = if (LocalEink.current) Color.Transparent else BottomSheetDefaults.ScrimColor

/**
 * issue #613 — a bottom sheet's drag handle. Under E-ink, where nothing dims the page behind the
 * sheet, it also draws the sheet's rounded top edge in black so the sheet stands off the page.
 * (A border on the sheet itself is drawn where the sheet sits before it slides up.)
 */
@OptIn(ExperimentalMaterial3Api::class)
val EinkAwareSheetHandle: @Composable () -> Unit = {
    if (LocalEink.current) {
        Box(
            Modifier.fillMaxWidth().drawBehind {
                val stroke = EinkOutlineWidth.toPx()
                val corner = SheetCorner.toPx()
                // The top edge and its rounded corners only: clipped above the straight sides.
                clipRect(bottom = corner) {
                    drawRoundRect(
                        color = Color.Black,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, corner * 4),
                        cornerRadius = CornerRadius(corner - stroke / 2),
                        style = Stroke(stroke),
                    )
                }
            },
            contentAlignment = Alignment.Center,
        ) { BottomSheetDefaults.DragHandle() }
    } else {
        BottomSheetDefaults.DragHandle()
    }
}

/** Material's bottom-sheet corner (its ExpandedShape). */
private val SheetCorner = 28.dp

/** How thick an E-ink outline is drawn. */
val EinkOutlineWidth = 1.5.dp

/** Android 12+ wallpaper-seeded color scheme — genuinely platform-specific (no iOS
 * equivalent), so this is the one thing behind an expect/actual rather than a runtime check
 * every caller would otherwise need. Null means "not available/not requested"; the caller
 * falls back to [LightColors]/[DarkColors]. */
@Composable
internal expect fun resolveDynamicColorScheme(darkTheme: Boolean): ColorScheme?

/** issue #306 — light or dark system-bar icons to match [darkTheme]. A no-op on iOS. */
@Composable
internal expect fun SystemBarsAppearance(darkTheme: Boolean)
