package net.dexxicon.reader.core.designsystem.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class CoverColorsTest {

    private fun pixels(vararg colors: Pair<Long, Int>): IntArray =
        colors.flatMap { (argb, count) -> List(count) { argb.toInt() } }.toIntArray()

    private fun contrast(a: Color, b: Color): Float {
        val high = maxOf(a.luminance(), b.luminance())
        val low = minOf(a.luminance(), b.luminance())
        return (high + 0.05f) / (low + 0.05f)
    }

    @Test
    fun `the most colourful hue wins over a larger dull area`() {
        val tint = coverTintOf(pixels(0xFF101010 to 300, 0xFFE8E4DC to 150, 0xFF8A1428 to 126))
        assertThat(tint.hue).isWithin(3f).of(350f)
        assertThat(tint.saturation).isGreaterThan(0.6f)
    }

    @Test
    fun `hues either side of red average to red`() {
        val tint = coverTintOf(pixels(0xFFC01020 to 100, 0xFFC02010 to 100))
        assertThat(minOf(tint.hue, 360f - tint.hue)).isLessThan(6f)
    }

    @Test
    fun `a black and white cover has no colour`() {
        assertThat(coverTintOf(pixels(0xFF000000 to 200, 0xFFFFFFFF to 200, 0xFF808080 to 176)))
            .isEqualTo(CoverTint(0f, 0f))
        assertThat(coverTintOf(IntArray(0))).isEqualTo(CoverTint(0f, 0f))
    }

    @Test
    fun `text stays readable whatever the cover`() {
        for (hue in 0 until 360 step 10) {
            for (saturation in listOf(0f, 0.25f, 0.6f, 1f)) {
                for (dark in listOf(true, false)) {
                    val base = if (dark) darkColorScheme() else lightColorScheme()
                    val s = coverColorScheme(CoverTint(hue.toFloat(), saturation), dark, base)
                    val pairs = listOf(
                        "text" to (s.onBackground to s.background),
                        "secondary text" to (s.onSurfaceVariant to s.surfaceVariant),
                        "secondary text on the ground" to (s.onSurfaceVariant to s.background),
                        "main button" to (s.onPrimary to s.primary),
                        "coloured text on the ground" to (s.primary to s.background),
                        "tonal button" to (s.onSecondaryContainer to s.secondaryContainer),
                        "container" to (s.onPrimaryContainer to s.primaryContainer),
                    )
                    for ((name, colors) in pairs) {
                        assertWithMessage("$name, hue $hue, saturation $saturation, dark $dark")
                            .that(contrast(colors.first, colors.second))
                            .isAtLeast(4.5f)
                    }
                    assertWithMessage("white on the artwork field, hue $hue, saturation $saturation")
                        .that(contrast(Color.White, CoverTint(hue.toFloat(), saturation).field))
                        .isAtLeast(4.5f)
                }
            }
        }
    }
}
