package net.dexxicon.reader.feature.reader.epub

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.datastore.EpubMarginPreset
import net.dexxicon.reader.core.datastore.EpubMargins
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFitMode
import net.dexxicon.reader.core.datastore.ReaderPageLayout
import net.dexxicon.reader.core.datastore.ReaderScrollMode
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.shared.reader.epub.EpubMarginGesture
import net.dexxicon.reader.shared.reader.epub.classifyMarginGesture
import net.dexxicon.reader.shared.reader.epub.epubMarginGeometry
import org.junit.Test

class EpubMarginGeometryTest {
    @Test
    fun `single page margins use the reading area dimensions independently`() {
        val prefs = ReaderDisplayPreferences(
            pageLayout = ReaderPageLayout.SINGLE,
            epubMarginPreset = EpubMarginPreset.CUSTOM,
            epubMarginLeft = 0,
            epubMarginRight = 25,
            epubMarginTop = 10,
            epubMarginBottom = 20,
        )
        val geometry = epubMarginGeometry(prefs, 800f, 600f, reflowable = true)
        assertThat(geometry.left).isEqualTo(0f)
        assertThat(geometry.right).isEqualTo(200f)
        assertThat(geometry.top).isEqualTo(60f)
        assertThat(geometry.bottom).isEqualTo(120f)
        assertThat(geometry.spreadPageMargin).isEqualTo(0.0)
    }

    @Test
    fun `spread averages horizontal margins per page and keeps a minimum gutter`() {
        val prefs = ReaderDisplayPreferences(
            pageLayout = ReaderPageLayout.DOUBLE,
            epubMarginPreset = EpubMarginPreset.CUSTOM,
            epubMarginLeft = 10,
            epubMarginRight = 20,
        )
        val geometry = epubMarginGeometry(prefs, 800f, 600f, reflowable = true)
        assertThat(geometry.left).isEqualTo(0f)
        assertThat(geometry.right).isEqualTo(0f)
        assertThat(geometry.spreadPageMargin).isEqualTo(60.0)
        assertThat(epubMarginGeometry(prefs.copy(epubMarginLeft = 0, epubMarginRight = 0), 800f, 600f, true)
            .spreadPageMargin).isEqualTo(12.0)
        assertThat(epubMarginGeometry(prefs, 400f, 600f, true).spreadPageMargin).isEqualTo(30.0)
        assertThat(epubMarginGeometry(prefs.copy(epubMarginLeft = 25, epubMarginRight = 25), 800f, 600f, true)
            .spreadPageMargin).isEqualTo(100.0)
    }

    @Test
    fun `scrolling and fixed layout do not use spread margins`() {
        val prefs = ReaderDisplayPreferences(pageLayout = ReaderPageLayout.DOUBLE, epubMarginPreset = EpubMarginPreset.FIT)
        val scrolling = epubMarginGeometry(prefs.copy(scrollMode = ReaderScrollMode.SCROLL), 800f, 600f, true)
        assertThat(scrolling.spread).isFalse()
        assertThat(scrolling.left).isEqualTo(40f)
        val fixed = epubMarginGeometry(prefs, 800f, 600f, false)
        assertThat(fixed.left).isEqualTo(0f)
        assertThat(fixed.top).isEqualTo(0f)
        assertThat(fixed.spreadPageMargin).isEqualTo(0.0)
        val vertical = epubMarginGeometry(prefs, 800f, 600f, true, verticalText = true)
        assertThat(vertical.spread).isFalse()
        assertThat(vertical.left).isEqualTo(40f)
    }

    @Test
    fun `automatic layout uses two pages only in landscape`() {
        val prefs = ReaderDisplayPreferences(epubMarginPreset = EpubMarginPreset.FIT)
        val narrow = epubMarginGeometry(prefs, 800f, 1200f, true)
        val wide = epubMarginGeometry(prefs, 720f, 600f, true)
        assertThat(narrow.spread).isFalse()
        assertThat(narrow.left).isWithin(0.01f).of(40f)
        assertThat(narrow.top).isEqualTo(60f)
        assertThat(narrow.bottom).isEqualTo(60f)
        assertThat(wide.spread).isTrue()
        assertThat(wide.spreadPageMargin).isEqualTo(18.0)
    }

    @Test
    fun `automatic layout follows the window, not the page between the controls`() {
        // issue #693 — a nearly square screen, 820 by 900: the controls take 100 of its height.
        val prefs = ReaderDisplayPreferences()
        val controlsShown = epubMarginGeometry(prefs, 820f, 800f, true, landscape = false)
        val controlsHidden = epubMarginGeometry(prefs, 820f, 900f, true, landscape = false)
        assertThat(controlsShown.spread).isFalse()
        assertThat(controlsHidden.spread).isFalse()
        val twoPage = prefs.copy(pageLayout = ReaderPageLayout.DOUBLE)
        assertThat(epubMarginGeometry(twoPage, 820f, 900f, true, landscape = false).spread).isTrue()
    }

    @Test
    fun `presets set the margins in effect and Custom uses the reader's own values`() {
        val custom = EpubMargins(top = 1, bottom = 2, left = 3, right = 4)
        val prefs = ReaderDisplayPreferences().withCustomEpubMargins(custom)
        assertThat(ReaderDisplayPreferences().epubMarginPreset).isEqualTo(EpubMarginPreset.DEFAULT)
        assertThat(prefs.epubMargins).isEqualTo(EpubMargins(5, 5, 8, 8))
        assertThat(prefs.copy(epubMarginPreset = EpubMarginPreset.WIDTH).epubMargins).isEqualTo(EpubMargins(5, 5, 2, 2))
        assertThat(prefs.copy(epubMarginPreset = EpubMarginPreset.HEIGHT).epubMargins).isEqualTo(EpubMargins(2, 2, 5, 5))
        assertThat(prefs.copy(epubMarginPreset = EpubMarginPreset.FIT).epubMargins).isEqualTo(EpubMargins(5, 5, 5, 5))
        assertThat(prefs.copy(epubMarginPreset = EpubMarginPreset.CUSTOM).epubMargins).isEqualTo(custom)

        // The Default preset on a phone: 8% of 400 each side, 5% of 800 top and bottom.
        val phone = epubMarginGeometry(ReaderDisplayPreferences(), 400f, 800f, true)
        assertThat(phone.left).isWithin(0.01f).of(32f)
        assertThat(phone.right).isWithin(0.01f).of(32f)
        assertThat(phone.top).isWithin(0.01f).of(40f)
    }

    @Test
    fun `under E-ink Default is narrow, and a reader's own margins stay`() {
        val eink = ReaderDisplayPreferences(theme = ReaderTheme.EINK)
        assertThat(eink.defaultEpubMargins).isEqualTo(EpubMargins(5, 5, 2, 2))
        assertThat(eink.epubMargins).isEqualTo(EpubMargins(5, 5, 2, 2))
        // On a 412dp phone that's about the footer's own 8dp from the edge.
        assertThat(epubMarginGeometry(eink, 412f, 824f, true).left).isWithin(0.01f).of(8.24f)

        assertThat(eink.copy(epubMarginPreset = EpubMarginPreset.FIT).epubMargins).isEqualTo(EpubMargins(5, 5, 5, 5))
        val custom = eink.withCustomEpubMargins(EpubMargins(1, 1, 9, 9)).copy(epubMarginPreset = EpubMarginPreset.CUSTOM)
        assertThat(custom.epubMargins).isEqualTo(EpubMargins(1, 1, 9, 9))

        // Choosing Custom the first time under E-ink starts from E-ink's Default.
        assertThat(eink.withEpubMarginPreset(EpubMarginPreset.CUSTOM).epubMargins).isEqualTo(EpubMargins(5, 5, 2, 2))

        // Every other theme keeps the usual Default.
        for (theme in ReaderTheme.entries - ReaderTheme.EINK) {
            assertThat(ReaderDisplayPreferences(theme = theme).epubMargins).isEqualTo(EpubMargins(5, 5, 8, 8))
        }
    }

    @Test
    fun `choosing Custom the first time starts from the margins in effect, then keeps them`() {
        val width = ReaderDisplayPreferences(epubMarginPreset = EpubMarginPreset.WIDTH)
        val custom = width.withEpubMarginPreset(EpubMarginPreset.CUSTOM)
        assertThat(custom.epubCustomMarginsSet).isTrue()
        assertThat(custom.epubMargins).isEqualTo(EpubMargins(5, 5, 2, 2))

        val tuned = custom.withCustomEpubMargins(EpubMargins(10, 12, 3, 3))
        val back = tuned.withEpubMarginPreset(EpubMarginPreset.HEIGHT).withEpubMarginPreset(EpubMarginPreset.CUSTOM)
        assertThat(back.epubMargins).isEqualTo(EpubMargins(10, 12, 3, 3))

        val reset = back.withCustomEpubMargins(EpubMarginPreset.DEFAULT.margins!!)
        assertThat(reset.epubMarginPreset).isEqualTo(EpubMarginPreset.CUSTOM)
        assertThat(reset.epubMargins).isEqualTo(EpubMargins(5, 5, 8, 8))
    }

    @Test
    fun `old EPUB page-fit choices map to the matching preset`() {
        assertThat(EpubMarginPreset.fromLegacyFitMode(ReaderFitMode.PAGE_FIT)).isEqualTo(EpubMarginPreset.FIT)
        assertThat(EpubMarginPreset.fromLegacyFitMode(ReaderFitMode.PAGE_WIDTH)).isEqualTo(EpubMarginPreset.WIDTH)
        assertThat(EpubMarginPreset.fromLegacyFitMode(ReaderFitMode.PAGE_HEIGHT)).isEqualTo(EpubMarginPreset.HEIGHT)
        assertThat(EpubMarginPreset.fromLegacyFitMode(ReaderFitMode.ACTUAL_SIZE)).isEqualTo(EpubMarginPreset.DEFAULT)
        assertThat(EpubMarginPreset.fromLegacyFitMode(null)).isEqualTo(EpubMarginPreset.DEFAULT)
    }

    @Test
    fun `margin gestures distinguish taps from horizontal and vertical drags`() {
        fun classify(dx: Float, dy: Float, distance: Float) =
            classifyMarginGesture(dx, dy, distance, touchSlop = 8f, viewportWidth = 1000f)

        assertThat(classify(3f, 4f, 5f)).isEqualTo(EpubMarginGesture.TAP)
        assertThat(classify(-180f, 30f, 183f)).isEqualTo(EpubMarginGesture.FORWARD)
        assertThat(classify(180f, 30f, 183f)).isEqualTo(EpubMarginGesture.BACKWARD)
        assertThat(classify(30f, -300f, 302f)).isEqualTo(EpubMarginGesture.NONE)
        assertThat(classify(179f, 0f, 179f)).isEqualTo(EpubMarginGesture.NONE)
        assertThat(classify(0f, 0f, 200f)).isEqualTo(EpubMarginGesture.NONE)
    }
}
