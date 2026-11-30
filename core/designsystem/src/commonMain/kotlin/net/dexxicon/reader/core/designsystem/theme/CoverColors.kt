package net.dexxicon.reader.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * issue #395 — the colour a book's cover lends its screens: a [hue] in degrees and how strongly
 * it is [saturation]ed (0 for a black-and-white cover). Lightness is chosen per role, never
 * taken from the cover, so text stays readable whatever the cover looks like.
 */
data class CoverTint(val hue: Float, val saturation: Float) {
    /** The field a cover's artwork stands on; dark in both themes, with white text over it. */
    val field: Color get() = hsl(hue, saturation.coerceAtMost(0.7f), 0.22f)
}

private const val HUE_BUCKETS = 12

/** Below this average colourfulness a cover counts as black-and-white. */
private const val GREY_COVER = 0.06f

/**
 * The tint of a cover from [pixels] sampled across it (ARGB). The most colourful hue wins,
 * weighted away from near-black and near-white, which say little about a cover's colour.
 */
fun coverTintOf(pixels: IntArray): CoverTint {
    val weight = FloatArray(HUE_BUCKETS)
    val x = FloatArray(HUE_BUCKETS)
    val y = FloatArray(HUE_BUCKETS)
    val saturation = FloatArray(HUE_BUCKETS)
    var counted = 0
    for (argb in pixels) {
        if ((argb ushr 24) < 128) continue
        counted++
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val chroma = max - min
        val lightness = (max + min) / 2f
        if (chroma < 0.08f || lightness < 0.08f || lightness > 0.92f) continue
        val s = (chroma / (1f - abs(2f * lightness - 1f))).coerceIn(0f, 1f)
        val hue = 60f * when (max) {
            r -> ((g - b) / chroma).mod(6f)
            g -> (b - r) / chroma + 2f
            else -> (r - g) / chroma + 4f
        }
        val bucket = (hue / (360f / HUE_BUCKETS)).toInt().coerceIn(0, HUE_BUCKETS - 1)
        val w = chroma
        val radians = hue * PI.toFloat() / 180f
        weight[bucket] += w
        x[bucket] += w * cos(radians)
        y[bucket] += w * sin(radians)
        saturation[bucket] += w * s
    }
    val best = weight.indices.maxByOrNull { weight[it] } ?: 0
    if (counted == 0 || weight.sum() / counted < GREY_COVER) return CoverTint(0f, 0f)
    val hue = (atan2(y[best], x[best]) * 180f / PI.toFloat()).mod(360f)
    return CoverTint(hue, (saturation[best] / weight[best]).coerceIn(0f, 1f))
}

/** [base] re-coloured by a cover: the scheme a book's own screens are drawn in. */
fun coverColorScheme(tint: CoverTint, dark: Boolean, base: ColorScheme): ColorScheme {
    val h = tint.hue
    val s = tint.saturation
    fun tone(saturationCap: Float, lightness: Float) = hsl(h, s.coerceAtMost(saturationCap), lightness)
    return if (dark) {
        val ground = tone(0.65f, 0.12f)
        base.copy(
            primary = tone(0.30f, 0.95f),
            onPrimary = ground,
            primaryContainer = tone(0.50f, 0.28f),
            onPrimaryContainer = tone(0.40f, 0.94f),
            secondary = tone(0.35f, 0.82f),
            onSecondary = ground,
            secondaryContainer = tone(0.40f, 0.22f),
            onSecondaryContainer = tone(0.30f, 0.95f),
            tertiary = tone(0.80f, 0.80f),
            onTertiary = ground,
            background = ground,
            onBackground = tone(0.30f, 0.97f),
            surface = ground,
            onSurface = tone(0.30f, 0.97f),
            surfaceVariant = tone(0.40f, 0.20f),
            onSurfaceVariant = tone(0.40f, 0.82f),
            surfaceContainerLowest = tone(0.65f, 0.09f),
            surfaceContainerLow = tone(0.55f, 0.14f),
            surfaceContainer = tone(0.50f, 0.16f),
            surfaceContainerHigh = tone(0.45f, 0.19f),
            surfaceContainerHighest = tone(0.40f, 0.22f),
            outline = tone(0.30f, 0.55f),
            outlineVariant = tone(0.35f, 0.28f),
        )
    } else {
        val ground = tone(0.70f, 0.955f)
        val strong = if (s == 0f) 0f else s.coerceIn(0.45f, 0.75f)
        base.copy(
            primary = darkEnough(h, strong, against = ground),
            onPrimary = Color.White,
            primaryContainer = tone(0.65f, 0.86f),
            onPrimaryContainer = tone(0.60f, 0.15f),
            secondary = tone(0.35f, 0.32f),
            onSecondary = Color.White,
            secondaryContainer = tone(0.60f, 0.89f),
            onSecondaryContainer = tone(0.60f, 0.15f),
            tertiary = tone(0.75f, 0.28f),
            onTertiary = Color.White,
            background = ground,
            onBackground = tone(0.45f, 0.10f),
            surface = ground,
            onSurface = tone(0.45f, 0.10f),
            surfaceVariant = tone(0.55f, 0.90f),
            onSurfaceVariant = tone(0.30f, 0.30f),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = tone(0.65f, 0.935f),
            surfaceContainer = tone(0.60f, 0.92f),
            surfaceContainerHigh = tone(0.55f, 0.90f),
            surfaceContainerHighest = tone(0.50f, 0.88f),
            outline = tone(0.25f, 0.48f),
            outlineVariant = tone(0.35f, 0.80f),
        )
    }
}

/**
 * The lightest shade of this hue, from a deep one down, that reads on [against] (and so under
 * white, which is lighter still). Yellows and greens need to be darker than reds and blues.
 */
private fun darkEnough(hue: Float, saturation: Float, against: Color): Color {
    var lightness = 0.30f
    var shade = hsl(hue, saturation, lightness)
    while (lightness > 0.05f && (against.luminance() + 0.05f) / (shade.luminance() + 0.05f) < 4.6f) {
        lightness -= 0.01f
        shade = hsl(hue, saturation, lightness)
    }
    return shade
}

/** Hue in degrees, saturation and lightness from 0 to 1. */
internal fun hsl(hue: Float, saturation: Float, lightness: Float): Color {
    val chroma = (1f - abs(2f * lightness - 1f)) * saturation
    val section = hue.mod(360f) / 60f
    val second = chroma * (1f - abs(section.mod(2f) - 1f))
    val (r, g, b) = when (section.toInt()) {
        0 -> Triple(chroma, second, 0f)
        1 -> Triple(second, chroma, 0f)
        2 -> Triple(0f, chroma, second)
        3 -> Triple(0f, second, chroma)
        4 -> Triple(second, 0f, chroma)
        else -> Triple(chroma, 0f, second)
    }
    val m = lightness - chroma / 2f
    return Color((r + m).coerceIn(0f, 1f), (g + m).coerceIn(0f, 1f), (b + m).coerceIn(0f, 1f))
}
