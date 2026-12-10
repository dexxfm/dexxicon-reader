package net.dexxicon.reader.feature.reader.epub

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import net.dexxicon.reader.shared.reader.comic.ComicReaderScreen
import net.dexxicon.reader.shared.reader.comic.ComicReaderUiState
import net.dexxicon.reader.shared.reader.epub.EpubReaderScreen
import net.dexxicon.reader.shared.reader.epub.EpubReaderUiState
import net.dexxicon.reader.shared.reader.pdf.PdfReaderScreen
import net.dexxicon.reader.shared.reader.pdf.PdfReaderUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** issue #687 — the page slider stays, its "Page X of Y" text goes, and the default footer shows the page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class ReaderPageRowTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `each reader keeps the slider without the page text and shows the page in the footer`() {
        var reader by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                when (reader) {
                    0 -> EpubReaderScreen(
                        state = EpubReaderUiState.Ready("Book", emptyList()),
                        onBack = {},
                        position = 3,
                        positionCount = 12,
                    )
                    1 -> PdfReaderScreen(
                        state = PdfReaderUiState.Ready("Book", emptyList(), 12),
                        onBack = {},
                        currentPage = 3,
                    )
                    else -> ComicReaderScreen(
                        state = ComicReaderUiState.Ready("Book", 12),
                        onBack = {},
                        currentPage = 3,
                    )
                }
            }
        }

        repeat(3) { index ->
            compose.runOnIdle { reader = index }
            compose.onNodeWithContentDescription("Page slider").assertIsDisplayed()
            compose.onNodeWithText("Page 3 of 12").assertDoesNotExist()
            if (index > 0) {
                // The PDF and comic screens know the page themselves; the EPUB's comes from its platform.
                compose.onNodeWithText("Page: 3 / 12 | 25%").assertIsDisplayed()
            }
        }
    }
}
