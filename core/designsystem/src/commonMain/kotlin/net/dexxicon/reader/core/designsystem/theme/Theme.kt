package net.dexxicon.reader.core.designsystem.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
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
    dynamicColor: Boolean = false,
    /** The user's cover-overlay settings (issue #252) — see [CoverBadges]. */
    coverBadges: CoverBadges = CoverBadges(),
    content: @Composable () -> Unit,
) {
    val dynamicScheme = if (dynamicColor) resolveDynamicColorScheme(darkTheme) else null
    val colorScheme = dynamicScheme ?: if (darkTheme) DarkColors else LightColors
    SystemBarsAppearance(darkTheme)

    CompositionLocalProvider(LocalCoverBadges provides coverBadges, LocalDarkTheme provides darkTheme) {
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

/** Android 12+ wallpaper-seeded color scheme — genuinely platform-specific (no iOS
 * equivalent), so this is the one thing behind an expect/actual rather than a runtime check
 * every caller would otherwise need. Null means "not available/not requested"; the caller
 * falls back to [LightColors]/[DarkColors]. */
@Composable
internal expect fun resolveDynamicColorScheme(darkTheme: Boolean): ColorScheme?

/** issue #306 — light or dark system-bar icons to match [darkTheme]. A no-op on iOS. */
@Composable
internal expect fun SystemBarsAppearance(darkTheme: Boolean)
