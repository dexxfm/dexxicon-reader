package net.dexxicon.reader.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** issue #475 — the app's greys are graphite, not the violet-tinted greys they replaced. */
class GraphiteNeutralsTest {
    private val schemes = mapOf("light" to LightColors, "dark" to DarkColors)

    private fun ColorScheme.neutrals() = mapOf(
        "background" to background,
        "surface" to surface,
        "surfaceVariant" to surfaceVariant,
        "surfaceContainerLow" to surfaceContainerLow,
        "surfaceContainer" to surfaceContainer,
        "surfaceContainerHigh" to surfaceContainerHigh,
        "surfaceContainerHighest" to surfaceContainerHighest,
        "secondaryContainer" to secondaryContainer,
        "onSurface" to onSurface,
        "onSurfaceVariant" to onSurfaceVariant,
        "outline" to outline,
        "outlineVariant" to outlineVariant,
    )

    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun noGreyLeansViolet() {
        schemes.forEach { (name, scheme) ->
            scheme.neutrals().forEach { (role, color) ->
                // Violet is blue above both red and green; graphite keeps blue at or below green.
                assertWithMessage("$name $role").that(color.blue).isAtMost(color.green)
            }
        }
    }

    @Test
    fun secondaryTextAndOutlinesStayReadable() {
        schemes.forEach { (name, scheme) ->
            assertWithMessage("$name muted text").that(contrast(scheme.onSurfaceVariant, scheme.surface)).isAtLeast(4.5f)
            assertWithMessage("$name muted text on a chip")
                .that(contrast(scheme.onSurfaceVariant, scheme.surfaceVariant)).isAtLeast(4.5f)
            assertWithMessage("$name outline").that(contrast(scheme.outline, scheme.surface)).isAtLeast(3f)
        }
    }
}
