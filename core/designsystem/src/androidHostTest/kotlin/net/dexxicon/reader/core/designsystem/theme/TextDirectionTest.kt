package net.dexxicon.reader.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

/** issue #895 */
class TextDirectionTest {
    @Test
    fun textGoesTheWayOfItsOwnLettersUnlessThePhoneRunsFromTheRight() {
        val style = TextStyle(fontSize = 14.sp)
        assertEquals(style.copy(textDirection = TextDirection.Content, textAlign = TextAlign.Left), style.followingItsLetters(LayoutDirection.Ltr))
        assertEquals(style, style.followingItsLetters(LayoutDirection.Rtl))
    }

    @Test
    fun aPassageStartsOnTheSideItsLanguageDoes() {
        val passage = TextStyle().followingItsLetters(LayoutDirection.Ltr).passage()
        assertEquals(TextAlign.Start, passage.textAlign)
        assertEquals(TextDirection.Content, passage.textDirection)
    }

    @Test
    fun everyStyleIsChanged() {
        val t = Typography().eachStyle { it.copy(textDirection = TextDirection.Content) }
        val all = listOf(
            t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium, t.headlineSmall,
            t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium, t.bodySmall,
            t.labelLarge, t.labelMedium, t.labelSmall,
        )
        assertEquals(List(15) { TextDirection.Content }, all.map { it.textDirection })
        // Each keeps its own size.
        assertEquals(Typography().labelSmall.fontSize, t.labelSmall.fontSize)
        assertEquals(Typography().displayLarge.fontSize, t.displayLarge.fontSize)
    }
}
