package net.dexxicon.reader.shared.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderScreenRefresh
import net.dexxicon.reader.core.datastore.ReaderPageColors
import net.dexxicon.reader.core.datastore.ReaderPageTurn
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.shared.reader.ScreenRefreshCounter
import net.dexxicon.reader.shared.reader.label

/** issue #613 — the E-ink theme, page turns, ghosting flash and e-ink device list. */
class EinkThemeTest {
    @Test
    fun einkSitsJustBeforeCustomOne() {
        val order = ReaderTheme.entries
        assertEquals(order.indexOf(ReaderTheme.CUSTOM_1) - 1, order.indexOf(ReaderTheme.EINK))
        assertEquals("E-ink", ReaderTheme.EINK.label())
    }

    @Test
    fun einkPaintsBlackOnWhite() {
        val colors = ReaderDisplayPreferences(theme = ReaderTheme.EINK).paintedColors
        assertEquals(ReaderPageColors(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), colors)
    }

    @Test
    fun appThemeLabels() {
        assertEquals(listOf("System", "Light", "Dark", "E-ink"), AppTheme.entries.map { it.label })
    }

    @Test
    fun ghostingFlashesOnItsCount() {
        assertEquals(listOf(5, 10, 15), (1..15).filter { ReaderScreenRefresh.EVERY_5_PAGES.flashesOn(it) })
        assertEquals((1..4).toList(), (1..4).filter { ReaderScreenRefresh.EVERY_PAGE.flashesOn(it) })
        assertTrue((0..20).none { ReaderScreenRefresh.NEVER.flashesOn(it) })
        assertFalse(ReaderScreenRefresh.EVERY_PAGE.flashesOn(0))
    }

    @Test
    fun ghostingDefaultsToEveryFivePagesAndTurnsCurl() {
        val defaults = ReaderDisplayPreferences()
        assertEquals(ReaderScreenRefresh.EVERY_5_PAGES, defaults.screenRefresh)
        assertEquals(ReaderPageTurn.CURL, defaults.pageTurn)
        assertFalse(defaults.turnsInstantly)
    }

    @Test
    fun counterFollowsTheChoiceAsItChanges() {
        var ghosting = ReaderScreenRefresh.EVERY_5_PAGES
        val counter = ScreenRefreshCounter { ghosting }
        val flashes = (1..10).map { counter.turned() }
        assertEquals(listOf(false, false, false, false, true, false, false, false, false, true), flashes)
        ghosting = ReaderScreenRefresh.EVERY_PAGE
        assertTrue(counter.turned())
        ghosting = ReaderScreenRefresh.NEVER
        assertFalse(counter.turned())
    }

    @Test
    fun appEinkSwitchesTheReaderAndLeavingPutsItBack() {
        val before = ReaderDisplayPreferences(theme = ReaderTheme.SEPIA, pageTurn = ReaderPageTurn.SLIDE)
        val eink = before.withAppEink()
        assertEquals(ReaderTheme.EINK, eink.theme)
        assertEquals(ReaderPageTurn.INSTANT, eink.pageTurn)
        assertTrue(eink.turnsInstantly)
        // Choosing it again doesn't forget what was there.
        assertEquals(eink, eink.withAppEink())

        val after = eink.withoutAppEink()
        assertEquals(ReaderTheme.SEPIA, after.theme)
        assertEquals(ReaderPageTurn.SLIDE, after.pageTurn)
        assertNull(after.themeBeforeEink)
        assertNull(after.pageTurnBeforeEink)
    }

    @Test
    fun leavingAppEinkKeepsAThemeTheReaderPickedSince() {
        val eink = ReaderDisplayPreferences(theme = ReaderTheme.NORD).withAppEink()
        val picked = eink.copy(theme = ReaderTheme.DARK).withoutAppEink()
        assertEquals(ReaderTheme.DARK, picked.theme)
        assertNull(picked.themeBeforeEink)
    }

    @Test
    fun aReaderAlreadyOnEinkStaysOnItAfterward() {
        val mine = ReaderDisplayPreferences(theme = ReaderTheme.EINK)
        assertEquals(ReaderTheme.EINK, mine.withAppEink().withoutAppEink().theme)
    }

    @Test
    fun leavingWithoutHavingChosenItChangesNothing() {
        val prefs = ReaderDisplayPreferences(theme = ReaderTheme.MIDNIGHT, pageTurn = ReaderPageTurn.INSTANT)
        assertEquals(prefs, prefs.withoutAppEink())
    }

    @Test
    fun knownEinkMakersMatch() {
        assertTrue(EinkDevices.matches("ONYX", "Onyx", "NoteAir3C"))
        assertTrue(EinkDevices.matches("Onyx International", "BOOX", "Palma"))
        assertTrue(EinkDevices.matches("PocketBook", "PocketBook", "PB743K3"))
        assertTrue(EinkDevices.matches("Bigme", "Bigme", "HiBreak Pro"))
        assertTrue(EinkDevices.matches("Meebook", "Meebook", "M7"))
        assertTrue(EinkDevices.matches("Boyue", "Likebook", "P78"))
        assertTrue(EinkDevices.matches("Moaan", "Moaan", "inkPalm 5"))
        assertTrue(EinkDevices.matches("Ratta", "Supernote", "A5 X2"))
    }

    @Test
    fun phonesAndTabletsDoNotMatch() {
        assertFalse(EinkDevices.matches("Google", "google", "Pixel 9"))
        assertFalse(EinkDevices.matches("samsung", "samsung", "SM-X910"))
        assertFalse(EinkDevices.matches("Hisense", "Hisense", "HLTE556N"))
        assertFalse(EinkDevices.matches("Xiaomi", "Redmi", "onyx-like-name"))
        assertFalse(EinkDevices.matches(null, null, null))
    }

    @Test
    fun inkPalmMatchesByModelUnderAnyMaker() {
        assertTrue(EinkDevices.matches("Xiaomi", "Xiaomi", "InkPalm Plus"))
    }

    // issue #805 — Curl, and how E-ink and reduce motion change it.

    @Test
    fun curlIsAPageTurn() {
        val curl = ReaderDisplayPreferences(pageTurn = ReaderPageTurn.CURL)
        assertEquals(ReaderPageTurn.CURL, curl.effectivePageTurn)
        assertFalse(curl.turnsInstantly)
        assertTrue(curl.curls(reduceMotion = false))
    }

    @Test
    fun reduceMotionTurnsCurlIntoSlide() {
        val curl = ReaderDisplayPreferences(pageTurn = ReaderPageTurn.CURL)
        assertFalse(curl.curls(reduceMotion = true))
        // Still not instant: the readers slide instead.
        assertFalse(curl.turnsInstantly)
    }

    @Test
    fun theEinkThemeTurnsCurlIntoInstantAndKeepsTheChoice() {
        val eink = ReaderDisplayPreferences(theme = ReaderTheme.EINK, pageTurn = ReaderPageTurn.CURL)
        assertEquals(ReaderPageTurn.INSTANT, eink.effectivePageTurn)
        assertTrue(eink.turnsInstantly)
        assertFalse(eink.curls(reduceMotion = false))
        // Leaving E-ink, Curl is back.
        val after = eink.copy(theme = ReaderTheme.SEPIA)
        assertEquals(ReaderPageTurn.CURL, after.effectivePageTurn)
        assertTrue(after.curls(reduceMotion = false))
    }

    // issue #814 — Curl is the default, listed first, and E-ink still starts on Instant.

    @Test
    fun pageTurnsAreListedCurlSlideInstant() {
        assertEquals(listOf("Curl", "Slide", "Instant"), ReaderPageTurn.entries.map { it.label })
    }

    @Test
    fun curlIsTheDefaultPageTurn() {
        val defaults = ReaderDisplayPreferences()
        assertEquals(ReaderPageTurn.CURL, ReaderDisplayPreferences.DEFAULT_PAGE_TURN)
        assertEquals(ReaderPageTurn.CURL, defaults.effectivePageTurn)
        assertTrue(defaults.curls(reduceMotion = false))
        // Reduce motion still slides.
        assertFalse(defaults.curls(reduceMotion = true))
        assertFalse(defaults.turnsInstantly)
    }

    @Test
    fun aNewReaderWhoseFirstThemeIsAppEinkTurnsInstantlyAndGetsCurlBack() {
        val eink = ReaderDisplayPreferences().withAppEink()
        assertEquals(ReaderPageTurn.INSTANT, eink.pageTurn)
        assertEquals(ReaderPageTurn.INSTANT, eink.effectivePageTurn)
        assertEquals(ReaderPageTurn.CURL, eink.pageTurnBeforeEink)
        val after = eink.withoutAppEink()
        assertEquals(ReaderPageTurn.CURL, after.pageTurn)
        assertTrue(after.curls(reduceMotion = false))
    }

    @Test
    fun aNewReaderChoosingTheEinkPageThemeTurnsInstantlyAndGetsCurlBack() {
        val eink = ReaderDisplayPreferences().copy(theme = ReaderTheme.EINK)
        assertEquals(ReaderPageTurn.INSTANT, eink.effectivePageTurn)
        assertTrue(eink.turnsInstantly)
        assertEquals(ReaderPageTurn.CURL, eink.copy(theme = ReaderTheme.SEPIA).effectivePageTurn)
    }

    @Test
    fun leavingAppEinkPutsBackAPickedSlideOrInstant() {
        for (picked in listOf(ReaderPageTurn.SLIDE, ReaderPageTurn.INSTANT)) {
            val prefs = ReaderDisplayPreferences(theme = ReaderTheme.SEPIA, pageTurn = picked)
            assertEquals(picked, prefs.withAppEink().withoutAppEink().pageTurn)
        }
    }

    @Test
    fun appWideEinkPutsCurlBackWhenItEnds() {
        val curl = ReaderDisplayPreferences(theme = ReaderTheme.SEPIA, pageTurn = ReaderPageTurn.CURL)
        val eink = curl.withAppEink()
        assertTrue(eink.turnsInstantly)
        assertEquals(ReaderPageTurn.CURL, eink.withoutAppEink().pageTurn)
    }
}
