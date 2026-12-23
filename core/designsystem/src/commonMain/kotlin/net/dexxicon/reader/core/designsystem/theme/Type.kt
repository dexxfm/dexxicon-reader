package net.dexxicon.reader.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.designsystem.generated.resources.Res
import net.dexxicon.reader.core.designsystem.generated.resources.figtree_bold
import net.dexxicon.reader.core.designsystem.generated.resources.figtree_extrabold
import net.dexxicon.reader.core.designsystem.generated.resources.figtree_medium
import net.dexxicon.reader.core.designsystem.generated.resources.figtree_regular
import net.dexxicon.reader.core.designsystem.generated.resources.figtree_semibold
import org.jetbrains.compose.resources.Font

// issue #402 — Figtree, the face the app's design (#395) was drawn in, bundled as static
// weights rather than Android's Downloadable Fonts API: DLF needs Google Play Services and a
// certificate-fingerprint provider config that doesn't otherwise exist in this project, and
// iOS has no access to it at all — a bundled file works identically on both. Files + OFL
// license text: docs/licenses/FIGTREE_OFL.txt.
//
// issue #899 — the files also hold Manrope's Cyrillic, Greek and Vietnamese letters, which Figtree
// doesn't have (docs/licenses/MANROPE_OFL.txt). tools/fonts/build_app_font.py makes them.
//
// Phase 4 restructure (issue #126) — this used to be two copies (this module's own
// R.font.*-based version, and an identical one in shared/theme/Type.kt using Compose
// Multiplatform resources). Now that this module is KMP, there's one copy, loaded via Compose
// Multiplatform resources (`org.jetbrains.compose.resources.Font`) everywhere — that loader is
// `@Composable`, unlike Android's plain resource-id `Font(R.font.*)`, so [dexxiconTypography]
// is a function rather than a top-level `val`; [DexxiconTheme] calls it from within its own
// composition.
@Composable
private fun figtree(): FontFamily = FontFamily(
    Font(Res.font.figtree_regular, FontWeight.Normal),
    Font(Res.font.figtree_medium, FontWeight.Medium),
    Font(Res.font.figtree_semibold, FontWeight.SemiBold),
    Font(Res.font.figtree_bold, FontWeight.Bold),
    Font(Res.font.figtree_extrabold, FontWeight.ExtraBold),
)

/** Changes every M3 type-scale slot in the same way: one face, and one rule for its direction,
 * for headings and body alike (issue #402, issue #895). */
internal fun Typography.eachStyle(change: (TextStyle) -> TextStyle): Typography = copy(
    displayLarge = change(displayLarge),
    displayMedium = change(displayMedium),
    displaySmall = change(displaySmall),
    headlineLarge = change(headlineLarge),
    headlineMedium = change(headlineMedium),
    headlineSmall = change(headlineSmall),
    titleLarge = change(titleLarge),
    titleMedium = change(titleMedium),
    titleSmall = change(titleSmall),
    bodyLarge = change(bodyLarge),
    bodyMedium = change(bodyMedium),
    bodySmall = change(bodySmall),
    labelLarge = change(labelLarge),
    labelMedium = change(labelMedium),
    labelSmall = change(labelSmall),
)

/**
 * issue #895 — Arabic and Hebrew text runs from the right, with its brackets, numbers and full stop
 * where they belong: a text goes the way its own first letters do. Titles and labels stay on the
 * left all the same, under their covers and beside their icons; a longer [passage] starts on the
 * right too. On a phone that is itself in Arabic or Hebrew everything already runs from the right,
 * and stays so.
 */
internal fun TextStyle.followingItsLetters(layout: LayoutDirection): TextStyle =
    if (layout == LayoutDirection.Ltr) copy(textDirection = TextDirection.Content, textAlign = TextAlign.Left) else this

/** issue #895 — this style for a description, a review or a quote: each starts on the side its language does. */
fun TextStyle.passage(): TextStyle = copy(textAlign = TextAlign.Start)

@Composable
internal fun dexxiconTypography(): Typography {
    val family = figtree()
    val layout = LocalLayoutDirection.current
    // Each slot keeps its own weight, size and spacing. Weights the family doesn't declare fall
    // back to Compose's normal nearest match.
    return Typography().eachStyle { it.copy(fontFamily = family).followingItsLetters(layout) }.withAppWeights()
}

private fun Typography.withAppWeights(): Typography = copy(
    // issue #395 — big titles are heavy and set close.
    headlineLarge = headlineLarge.merge(TextStyle(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp)),
    headlineMedium = headlineMedium.merge(TextStyle(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.4).sp)),
    titleLarge = titleLarge.merge(TextStyle(fontWeight = FontWeight.ExtraBold)),
    titleMedium = titleMedium.merge(TextStyle(fontWeight = FontWeight.SemiBold)),
    labelLarge = labelLarge.merge(TextStyle(letterSpacing = 0.1.sp)),
)
