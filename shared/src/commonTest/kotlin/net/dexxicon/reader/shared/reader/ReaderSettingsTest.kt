package net.dexxicon.reader.shared.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #840 — the reader's settings panel: its height, its tabs and its sub-pages. */
class ReaderSettingsTest {
    @Test
    fun takesFortyPercentOfAPhoneHeldUpright() {
        // issue #857 — 40%, up from a third in 2.6.0.
        assertEquals(366f, ReaderSettings.heightDp(915f))
        // Boox Palma: 824 x 1648 px at 320 dpi is 412 x 824 dp.
        assertEquals(824f * 0.4f, ReaderSettings.heightDp(824f))
    }

    @Test
    fun keepsItsMinimumInLandscape() {
        assertEquals(ReaderSettings.MIN_HEIGHT_DP, ReaderSettings.heightDp(412f))
        assertEquals(ReaderSettings.MIN_HEIGHT_DP, ReaderSettings.heightDp(600f))
        // A tablet held sideways is tall enough for its 40%.
        assertEquals(288f, ReaderSettings.heightDp(720f))
    }

    @Test
    fun neverTallerThanTheWindow() {
        assertEquals(200f, ReaderSettings.heightDp(200f))
    }

    @Test
    fun epubHasThemePageAndTextAndPdfAndComicsHaveNoText() {
        assertEquals(listOf("Theme", "Page", "Text"), ReaderSettings.EPUB_TABS.map(ReaderSettings::label))
        assertEquals(listOf("Theme", "Page"), ReaderSettings.PAGE_TABS.map(ReaderSettings::label))
    }

    @Test
    fun opensOnTextTheFirstTimeOrPageWithoutText() {
        assertEquals(ReaderSettingsTab.TEXT, ReaderSettings.opening(ReaderSettings.EPUB_TABS, null))
        assertEquals(ReaderSettingsTab.PAGE, ReaderSettings.opening(ReaderSettings.PAGE_TABS, null))
    }

    @Test
    fun opensOnTheTabLastUsedWhereTheReaderHasIt() {
        assertEquals(ReaderSettingsTab.THEME, ReaderSettings.opening(ReaderSettings.EPUB_TABS, ReaderSettingsTab.THEME))
        assertEquals(ReaderSettingsTab.THEME, ReaderSettings.opening(ReaderSettings.PAGE_TABS, ReaderSettingsTab.THEME))
        // Text, last used in a book, isn't in a PDF's panel.
        assertEquals(ReaderSettingsTab.PAGE, ReaderSettings.opening(ReaderSettings.PAGE_TABS, ReaderSettingsTab.TEXT))
    }

    @Test
    fun aChosenTabIsRememberedForTheNextOpening() {
        val memory = ReaderSettingsMemory()
        ReaderSettingsNav(ReaderSettings.EPUB_TABS, memory).select(ReaderSettingsTab.PAGE)
        assertEquals(ReaderSettingsTab.PAGE, ReaderSettingsNav(ReaderSettings.EPUB_TABS, memory).tab)
        assertEquals(ReaderSettingsTab.PAGE, ReaderSettingsNav(ReaderSettings.PAGE_TABS, memory).tab)
    }

    @Test
    fun aSubPageOpensInPlaceOfTheTabsAndBackReturnsToTheTab() {
        val nav = ReaderSettingsNav(ReaderSettings.EPUB_TABS, ReaderSettingsMemory())
        nav.select(ReaderSettingsTab.PAGE)
        nav.open(ReaderSettingsSubPage.CUSTOM_MARGINS)
        assertEquals(ReaderSettingsSubPage.CUSTOM_MARGINS, nav.subPage)
        assertTrue(nav.back())
        assertNull(nav.subPage)
        assertEquals(ReaderSettingsTab.PAGE, nav.tab)
        // Back on a tab closes the panel.
        assertFalse(nav.back())
    }

    @Test
    fun choosingATabLeavesASubPage() {
        val nav = ReaderSettingsNav(ReaderSettings.EPUB_TABS, ReaderSettingsMemory())
        nav.open(ReaderSettingsSubPage.BARS)
        nav.select(ReaderSettingsTab.TEXT)
        assertNull(nav.subPage)
        assertEquals(ReaderSettingsTab.TEXT, nav.tab)
    }

    @Test
    fun aTabTheReaderHasNotIsIgnored() {
        val memory = ReaderSettingsMemory()
        val nav = ReaderSettingsNav(ReaderSettings.PAGE_TABS, memory)
        nav.select(ReaderSettingsTab.TEXT)
        assertEquals(ReaderSettingsTab.PAGE, nav.tab)
        assertNull(memory.last)
    }

    @Test
    fun subPageTitles() {
        assertEquals("Custom margins", ReaderSettings.title(ReaderSettingsSubPage.CUSTOM_MARGINS))
        assertEquals("Header and footer bars", ReaderSettings.title(ReaderSettingsSubPage.BARS))
        assertEquals("Picture", ReaderSettings.title(ReaderSettingsSubPage.PICTURE))
    }

    @Test
    fun themeListOpensWithTheCurrentThemeNearTheMiddle() {
        assertEquals(0, ReaderSettings.themeScrollIndex(0))
        assertEquals(0, ReaderSettings.themeScrollIndex(2))
        // Nord is the tenth theme: Black and Midnight show above it.
        assertEquals(7, ReaderSettings.themeScrollIndex(9))
    }
}
