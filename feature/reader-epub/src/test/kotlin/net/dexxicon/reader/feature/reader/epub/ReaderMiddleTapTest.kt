package net.dexxicon.reader.feature.reader.epub

import android.app.Activity
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.datastore.EpubMarginPreset
import net.dexxicon.reader.core.datastore.ReaderBarItem
import net.dexxicon.reader.core.datastore.ReaderBarLocation
import net.dexxicon.reader.core.datastore.ReaderBarSelection
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.designsystem.theme.ReaderSystemBars
import net.dexxicon.reader.shared.reader.ReaderBarValues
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
import org.robolectric.annotation.GraphicsMode

/**
 * issue #686 — a tap in the middle of the page hides the controls, the system bars and the
 * header and footer (unless "Always show header/footer" is on); there's no fullscreen button.
 * Formerly ReaderFullscreenTest (#362).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h800dp")
class ReaderMiddleTapTest {
    @get:Rule
    val compose = createComposeRule()

    /** Reader [index] (0 EPUB, 1 PDF, 2 comic) on page 3 of 12, with [content] as its page. */
    @Composable
    private fun Reader(
        index: Int,
        preferences: ReaderDisplayPreferences,
        chromeVisible: Boolean,
        content: @Composable () -> Unit = {},
    ) {
        val values = ReaderBarValues(bookPage = 3, bookPages = 12)
        when (index) {
            0 -> EpubReaderScreen(
                state = EpubReaderUiState.Ready("Book", emptyList()),
                onBack = {},
                preferences = preferences.copy(
                    epubMarginPreset = EpubMarginPreset.CUSTOM,
                    epubMarginTop = 0,
                    epubMarginBottom = 0,
                    epubMarginLeft = 0,
                    epubMarginRight = 0,
                ),
                chromeVisible = chromeVisible,
                barValues = values,
                readerContent = { _, _ -> content() },
            )
            1 -> PdfReaderScreen(
                state = PdfReaderUiState.Ready("Book", emptyList(), 12),
                onBack = {},
                preferences = preferences,
                currentPage = 3,
                chromeVisible = chromeVisible,
                readerContent = content,
            )
            else -> ComicReaderScreen(
                state = ComicReaderUiState.Ready("Book", 12),
                onBack = {},
                preferences = preferences,
                currentPage = 3,
                chromeVisible = chromeVisible,
                readerContent = content,
            )
        }
    }

    /** The settings button, one of each reader's controls. */
    private fun settings(index: Int) = if (index == 2) "Reading settings" else "Display settings"

    private fun bars(location: ReaderBarLocation) =
        ReaderDisplayPreferences(barItems = listOf(ReaderBarSelection(ReaderBarItem.BOOK_PAGE, location)))

    @Test
    fun `no reader has a fullscreen button`() {
        var reader by mutableIntStateOf(0)
        compose.setContent { MaterialTheme { Reader(reader, ReaderDisplayPreferences(), chromeVisible = true) } }
        repeat(3) { index ->
            compose.runOnIdle { reader = index }
            compose.onNodeWithContentDescription(settings(index)).assertIsDisplayed()
            compose.onNodeWithContentDescription("Enter fullscreen").assertDoesNotExist()
            compose.onNodeWithContentDescription("Exit fullscreen").assertDoesNotExist()
        }
    }

    @Test
    fun `two finger drags on the left change brightness and leaving restores it`() {
        var reader by mutableIntStateOf(0)
        var shown by mutableStateOf(false)
        var taps by mutableIntStateOf(0)
        lateinit var activity: Activity
        compose.setContent {
            activity = LocalView.current.context as Activity
            MaterialTheme {
                if (shown) Reader(reader, ReaderDisplayPreferences(barItems = emptyList()), false) {
                    Box(Modifier.fillMaxSize().testTag("brightness-page").clickable { taps++ })
                }
            }
        }
        repeat(3) { index ->
            compose.runOnIdle {
                reader = index
                activity.window.attributes = activity.window.attributes.apply { screenBrightness = 0.5f }
                shown = true
            }
            compose.onNodeWithTag("brightness-page").performTouchInput {
                dragTwoFingers(from = height * 0.7f, to = height * 0.4f)
            }
            compose.runOnIdle {
                assertThat(activity.window.attributes.screenBrightness).isWithin(0.02f).of(0.8f)
            }
            compose.onNodeWithTag("brightness-page").performTouchInput {
                dragTwoFingers(from = height * 0.4f, to = height * 0.6f)
            }
            compose.runOnIdle {
                assertThat(activity.window.attributes.screenBrightness).isWithin(0.02f).of(0.6f)
            }
            compose.onNodeWithTag("brightness-page").performTouchInput {
                down(Offset(8f, height * 0.5f))
                up()
            }
            compose.runOnIdle {
                assertThat(taps).isEqualTo(index + 1)
                shown = false
            }
            compose.runOnIdle {
                assertThat(activity.window.attributes.screenBrightness).isEqualTo(0.5f)
            }
        }
    }

    @Test
    fun `native page receives taps and horizontal gestures but not brightness drags`() {
        var shown by mutableStateOf(false)
        lateinit var activity: Activity
        val events = mutableListOf<Int>()
        compose.setContent {
            activity = LocalView.current.context as Activity
            MaterialTheme {
                if (shown) Reader(0, ReaderDisplayPreferences(barItems = emptyList()), false) {
                    AndroidView(
                        factory = { context ->
                            View(context).apply {
                                setOnTouchListener { _, event -> events.add(event.actionMasked); true }
                            }
                        },
                        modifier = Modifier.fillMaxSize().testTag("native-page"),
                    )
                }
            }
        }
        compose.runOnIdle {
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = 0.5f }
            shown = true
        }
        compose.onNodeWithTag("native-page").performTouchInput {
            down(Offset(8f, height * 0.5f))
            up()
        }
        compose.runOnIdle {
            assertThat(events).containsExactly(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).inOrder()
            events.clear()
        }
        compose.onNodeWithTag("native-page").performTouchInput {
            down(Offset(8f, height * 0.5f))
            moveTo(Offset(100f, height * 0.5f))
            up()
        }
        compose.runOnIdle {
            assertThat(events).contains(MotionEvent.ACTION_UP)
            assertThat(activity.window.attributes.screenBrightness).isEqualTo(0.5f)
            events.clear()
        }
        compose.onNodeWithTag("native-page").performTouchInput {
            down(Offset(width * 0.5f, height * 0.7f))
            moveTo(Offset(width * 0.5f, height * 0.4f))
            up()
        }
        compose.runOnIdle {
            assertThat(events).contains(MotionEvent.ACTION_UP)
            assertThat(activity.window.attributes.screenBrightness).isEqualTo(0.5f)
            events.clear()
        }
        // One finger down the edge is the page's: it scrolls, or selects text.
        compose.onNodeWithTag("native-page").performTouchInput {
            down(Offset(8f, height * 0.7f))
            moveTo(Offset(8f, height * 0.4f))
            up()
        }
        compose.runOnIdle {
            assertThat(events).contains(MotionEvent.ACTION_UP)
            assertThat(activity.window.attributes.screenBrightness).isEqualTo(0.5f)
            events.clear()
        }
        compose.onNodeWithTag("native-page").performTouchInput {
            dragTwoFingers(from = height * 0.7f, to = height * 0.4f)
        }
        compose.runOnIdle {
            assertThat(events).contains(MotionEvent.ACTION_CANCEL)
            assertThat(events).doesNotContain(MotionEvent.ACTION_UP)
            assertThat(activity.window.attributes.screenBrightness).isGreaterThan(0.5f)
        }
    }

    @Test
    fun `leaving restores inherited window brightness`() {
        var shown by mutableStateOf(false)
        lateinit var activity: Activity
        compose.setContent {
            activity = LocalView.current.context as Activity
            MaterialTheme {
                if (shown) Reader(2, ReaderDisplayPreferences(barItems = emptyList()), false) {
                    Box(Modifier.fillMaxSize().testTag("brightness-page"))
                }
            }
        }
        compose.runOnIdle {
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = -1f }
            shown = true
        }
        compose.onNodeWithTag("brightness-page").performTouchInput {
            dragTwoFingers(from = height * 0.7f, to = height * 0.4f)
        }
        compose.runOnIdle {
            assertThat(activity.window.attributes.screenBrightness).isAtLeast(0.01f)
            shown = false
        }
        compose.runOnIdle {
            assertThat(activity.window.attributes.screenBrightness).isEqualTo(-1f)
        }
    }

    @Test
    fun `the bars hide with the controls unless always shown`() {
        var reader by mutableIntStateOf(0)
        var chromeVisible by mutableStateOf(true)
        var alwaysShow by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Reader(reader, bars(ReaderBarLocation.BOTTOM_RIGHT).copy(alwaysShowBars = alwaysShow), chromeVisible)
            }
        }
        repeat(3) { index ->
            for (always in listOf(false, true)) {
                compose.runOnIdle {
                    reader = index
                    alwaysShow = always
                    chromeVisible = true
                }
                compose.onNodeWithText("Page: 3 / 12").assertIsDisplayed()
                compose.onNodeWithContentDescription(settings(index)).assertIsDisplayed()

                compose.runOnIdle { chromeVisible = false }
                compose.onNodeWithContentDescription(settings(index)).assertDoesNotExist()
                if (always) {
                    compose.onNodeWithText("Page: 3 / 12").assertIsDisplayed()
                } else {
                    compose.onNodeWithText("Page: 3 / 12").assertDoesNotExist()
                }
            }
        }
    }

    @Test
    fun `reader viewport stays outside cutouts with and without controls`() {
        var reader by mutableIntStateOf(0)
        var chromeVisible by mutableStateOf(false)
        lateinit var composeView: View
        compose.setContent {
            composeView = LocalView.current
            MaterialTheme {
                Box(Modifier.fillMaxSize().testTag("root")) {
                    // issue #687 — the footer shows by default; this is about cutouts, so no bars.
                    Reader(reader, ReaderDisplayPreferences(barItems = emptyList()), chromeVisible) {
                        Box(Modifier.fillMaxSize().testTag("viewport"))
                    }
                }
            }
        }

        val cutout = Insets.of(20, 50, 30, 40)
        compose.runOnIdle {
            ViewCompat.dispatchApplyWindowInsets(
                composeView,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), cutout)
                    .build(),
            )
        }
        repeat(3) { index ->
            for (visible in listOf(false, true)) {
                compose.runOnIdle {
                    reader = index
                    chromeVisible = visible
                }
                val root = compose.onNodeWithTag("root").fetchSemanticsNode().boundsInRoot
                val viewport = compose.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
                assertThat(viewport.left).isWithin(0.5f).of(root.left + cutout.left)
                assertThat(viewport.top).isAtLeast(root.top + cutout.top)
                assertThat(viewport.right).isWithin(0.5f).of(root.right - cutout.right)
                assertThat(viewport.bottom).isAtMost(root.bottom - cutout.bottom)
                if (!visible) {
                    assertThat(viewport.top).isWithin(0.5f).of(root.top + cutout.top)
                    assertThat(viewport.bottom).isWithin(0.5f).of(root.bottom - cutout.bottom)
                }
            }
        }
        compose.runOnIdle {
            reader = 0
            chromeVisible = false
            ViewCompat.dispatchApplyWindowInsets(composeView, WindowInsetsCompat.Builder().build())
        }
        val root = compose.onNodeWithTag("root").fetchSemanticsNode().boundsInRoot
        val viewport = compose.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
        assertThat(viewport).isEqualTo(root)
    }

    @Test
    fun `the book page keeps its size and place when the controls hide`() {
        // issue #699 — a page that changed height was split up again, and a middle tap landed the
        // reader on other text, as if the page had turned.
        var chromeVisible by mutableStateOf(true)
        var alwaysShow by mutableStateOf(false)
        var location by mutableStateOf(ReaderBarLocation.BOTTOM_RIGHT)
        lateinit var composeView: View
        compose.setContent {
            composeView = LocalView.current
            MaterialTheme {
                Reader(0, bars(location).copy(alwaysShowBars = alwaysShow), chromeVisible) {
                    Box(Modifier.fillMaxSize().testTag("viewport"))
                }
            }
        }
        val statusBar = WindowInsetsCompat.Type.statusBars()
        fun systemBars(shown: Boolean) = compose.runOnIdle {
            ViewCompat.dispatchApplyWindowInsets(
                composeView,
                WindowInsetsCompat.Builder()
                    .setInsets(statusBar, if (shown) Insets.of(0, 60, 0, 0) else Insets.NONE)
                    .setInsetsIgnoringVisibility(statusBar, Insets.of(0, 60, 0, 0))
                    .setVisible(statusBar, shown)
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, 50, 0, 0))
                    .build(),
            )
        }
        for (always in listOf(false, true)) {
            for (place in listOf(ReaderBarLocation.BOTTOM_RIGHT, ReaderBarLocation.TOP_LEFT)) {
                compose.runOnIdle {
                    alwaysShow = always
                    location = place
                    chromeVisible = true
                }
                systemBars(shown = true)
                val before = compose.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
                compose.runOnIdle { chromeVisible = false }
                systemBars(shown = false)
                val after = compose.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
                assertThat(after).isEqualTo(before)
            }
        }
    }

    @Test
    fun `always-shown book bars rest at the screen's edge and move clear of the system bars`() {
        // issue #940 — the footer stood a navigation bar's height above the edge, hidden or not.
        var chromeVisible by mutableStateOf(false)
        var location by mutableStateOf(ReaderBarLocation.BOTTOM_RIGHT)
        lateinit var composeView: View
        compose.setContent {
            composeView = LocalView.current
            MaterialTheme {
                Box(Modifier.fillMaxSize().testTag("root")) {
                    Reader(0, bars(location).copy(alwaysShowBars = true), chromeVisible) {
                        Box(Modifier.fillMaxSize().testTag("viewport"))
                    }
                }
            }
        }
        val status = WindowInsetsCompat.Type.statusBars()
        val navigation = WindowInsetsCompat.Type.navigationBars()
        fun systemBars(shown: Boolean) {
            compose.runOnIdle {
                chromeVisible = shown
                ViewCompat.dispatchApplyWindowInsets(
                    composeView,
                    WindowInsetsCompat.Builder()
                        .setInsets(status, if (shown) Insets.of(0, 60, 0, 0) else Insets.NONE)
                        .setInsetsIgnoringVisibility(status, Insets.of(0, 60, 0, 0))
                        .setVisible(status, shown)
                        .setInsets(navigation, if (shown) Insets.of(0, 0, 0, 80) else Insets.NONE)
                        .setInsetsIgnoringVisibility(navigation, Insets.of(0, 0, 0, 80))
                        .setVisible(navigation, shown)
                        .build(),
                )
            }
        }
        fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        fun bar() = compose.onNodeWithText("Page: 3 / 12").fetchSemanticsNode().boundsInRoot

        systemBars(shown = false)
        val root = bounds("root")
        val footer = bar()
        val page = bounds("viewport")
        // Its own 4dp padding, nothing more.
        assertThat(footer.bottom).isAtLeast(root.bottom - 6)
        assertThat(page.bottom).isAtMost(footer.top)

        systemBars(shown = true)
        assertThat(bar().bottom).isWithin(0.5f).of(footer.bottom - 80)
        assertThat(bounds("viewport")).isEqualTo(page)

        compose.runOnIdle { location = ReaderBarLocation.TOP_LEFT }
        systemBars(shown = false)
        val header = bar()
        assertThat(header.top).isAtMost(root.top + 6)
        systemBars(shown = true)
        assertThat(bar().top).isWithin(0.5f).of(header.top + 60)
        // The toolbar starts under the moved header.
        val toolbar = compose.onNodeWithContentDescription(settings(0)).fetchSemanticsNode().boundsInRoot
        assertThat(toolbar.top).isAtLeast(bar().bottom)
    }

    @Test
    fun `taps between the controls reach the page and taps on them do not`() {
        var taps = 0
        compose.setContent {
            MaterialTheme {
                Reader(0, bars(ReaderBarLocation.BOTTOM_RIGHT), chromeVisible = true) {
                    Box(Modifier.fillMaxSize().testTag("viewport").pointerInput(Unit) { detectTapGestures { taps++ } })
                }
            }
        }
        compose.onNodeWithTag("viewport").performTouchInput { click(center) }
        compose.runOnIdle { assertThat(taps).isEqualTo(1) }
        compose.onNodeWithText("Page: 3 / 12").performTouchInput { click(center) }
        compose.runOnIdle { assertThat(taps).isEqualTo(1) }
    }

    @Test
    fun `an always-shown header sits clear of the cutout with no gap under it`() {
        // A hidden status bar leaves the cutout (an iPhone's Dynamic Island keeps its safe area
        // the same way). The header used to sit under it, and the page a cutout's height below.
        var reader by mutableIntStateOf(0)
        lateinit var composeView: View
        compose.setContent {
            composeView = LocalView.current
            MaterialTheme {
                Box(Modifier.fillMaxSize().testTag("root")) {
                    Reader(reader, bars(ReaderBarLocation.TOP_LEFT).copy(alwaysShowBars = true), chromeVisible = false) {
                        Box(Modifier.fillMaxSize().testTag("viewport"))
                    }
                }
            }
        }
        compose.runOnIdle {
            ViewCompat.dispatchApplyWindowInsets(
                composeView,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, 50, 0, 0))
                    .build(),
            )
        }
        repeat(3) { index ->
            compose.runOnIdle { reader = index }
            val root = compose.onNodeWithTag("root").fetchSemanticsNode().boundsInRoot
            val header = compose.onNodeWithText("Page: 3 / 12").fetchSemanticsNode().boundsInRoot
            val viewport = compose.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
            assertThat(header.top).isAtLeast(root.top + 50)
            // Below the header: its 4dp padding and the hairline divider, nothing more.
            assertThat(viewport.top).isAtLeast(header.bottom)
            assertThat(viewport.top).isAtMost(header.bottom + 6)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `cutout area follows epub page background changes`() {
        var background by mutableStateOf(Color(0xFF123456))
        lateinit var composeView: View
        compose.setContent {
            composeView = LocalView.current
            MaterialTheme {
                Box(Modifier.fillMaxSize().testTag("root")) {
                    EpubReaderScreen(
                        state = EpubReaderUiState.Ready("Book", emptyList()),
                        onBack = {},
                        chromeVisible = false,
                        pageBackground = background,
                    )
                }
            }
        }
        compose.runOnIdle {
            ViewCompat.dispatchApplyWindowInsets(
                composeView,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(20, 50, 0, 0))
                    .build(),
            )
        }

        assertThat(compose.onNodeWithTag("root").captureToImage().toPixelMap()[5, 5])
            .isEqualTo(Color(0xFF123456))
        compose.runOnIdle { background = Color(0xFF654321) }
        assertThat(compose.onNodeWithTag("root").captureToImage().toPixelMap()[5, 5])
            .isEqualTo(Color(0xFF654321))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `comic cutout area matches native page background override`() {
        lateinit var composeView: View
        compose.setContent {
            composeView = LocalView.current
            MaterialTheme {
                Box(Modifier.fillMaxSize().testTag("root")) {
                    ComicReaderScreen(
                        state = ComicReaderUiState.Ready("Book", 1),
                        onBack = {},
                        chromeVisible = false,
                        pageBackground = Color.Black,
                        readerContent = { Box(Modifier.fillMaxSize().background(Color.Black)) },
                    )
                }
            }
        }
        compose.runOnIdle {
            ViewCompat.dispatchApplyWindowInsets(
                composeView,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(20, 50, 0, 0))
                    .build(),
            )
        }

        val pixels = compose.onNodeWithTag("root").captureToImage().toPixelMap()
        assertThat(pixels[5, 5]).isEqualTo(Color.Black)
        assertThat(pixels[5, 5]).isEqualTo(pixels[30, 60])
    }

    @Suppress("DEPRECATION")
    @Config(sdk = [29])
    @Test
    fun `system bars hide with the controls and come back on leaving the reader`() {
        var mounted by mutableStateOf(true)
        var hidden by mutableStateOf(false)
        lateinit var decor: View
        compose.setContent {
            decor = LocalView.current.rootView
            if (mounted) ReaderSystemBars(hidden)
        }

        val bars = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        compose.runOnIdle { assertThat(decor.systemUiVisibility and bars).isEqualTo(0) }
        compose.runOnIdle { hidden = true }
        compose.runOnIdle { assertThat(decor.systemUiVisibility and bars).isEqualTo(bars) }
        compose.runOnIdle { hidden = false }
        compose.runOnIdle { assertThat(decor.systemUiVisibility and bars).isEqualTo(0) }
        compose.runOnIdle { hidden = true }
        compose.runOnIdle { mounted = false }
        compose.runOnIdle { assertThat(decor.systemUiVisibility and bars).isEqualTo(0) }
    }
}

/** Both fingers on the left half of the page, moving together. */
private fun TouchInjectionScope.dragTwoFingers(from: Float, to: Float) {
    down(0, Offset(width * 0.1f, from))
    down(1, Offset(width * 0.3f, from))
    updatePointerTo(0, Offset(width * 0.1f, to))
    updatePointerTo(1, Offset(width * 0.3f, to))
    move()
    up(0)
    up(1)
}
