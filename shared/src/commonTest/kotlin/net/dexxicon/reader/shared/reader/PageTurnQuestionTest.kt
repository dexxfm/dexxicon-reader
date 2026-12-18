package net.dexxicon.reader.shared.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderPageTurn
import net.dexxicon.reader.core.datastore.ReaderTheme

/** issue #817 — who is asked "Choose how pages turn", and what each answer does. */
class PageTurnQuestionTest {
    private val updatedWithSlide = ReaderDisplayPreferences(theme = ReaderTheme.SEPIA, pageTurn = ReaderPageTurn.SLIDE)

    private fun asks(prefs: ReaderDisplayPreferences, turnsPages: Boolean = true, reduceMotion: Boolean = false) =
        PageTurnQuestion.asks(prefs, turnsPages, reduceMotion)

    @Test
    fun aReaderWhoUpdatedWithSlideIsAskedInABookReadInPages() {
        assertTrue(asks(updatedWithSlide))
    }

    @Test
    fun aFreshInstallIsNeverAsked() {
        // Nothing saved: the default, Curl.
        assertFalse(asks(ReaderDisplayPreferences()))
        // Picking Slide afterwards in the settings is a choice.
        val pickedSlide = PageTurnQuestion.picked(ReaderDisplayPreferences(), ReaderPageTurn.SLIDE)
        assertEquals(ReaderPageTurn.SLIDE, pickedSlide.pageTurn)
        assertFalse(asks(pickedSlide))
    }

    @Test
    fun curlOrInstantSavedIsNotAsked() {
        assertFalse(asks(updatedWithSlide.copy(pageTurn = ReaderPageTurn.CURL)))
        assertFalse(asks(updatedWithSlide.copy(pageTurn = ReaderPageTurn.INSTANT)))
    }

    @Test
    fun skippedWithoutCountingAsAsked() {
        // E-ink theme (the page theme, or the app-wide choice), reduce motion, a scrolled book.
        assertFalse(asks(updatedWithSlide.copy(theme = ReaderTheme.EINK)))
        assertFalse(asks(updatedWithSlide.withAppEink()))
        assertFalse(asks(updatedWithSlide, reduceMotion = true))
        assertFalse(asks(updatedWithSlide, turnsPages = false))
        // None of them answered it: the next book read in pages asks.
        assertTrue(asks(updatedWithSlide.withAppEink().withoutAppEink()))
        assertFalse(updatedWithSlide.copy(theme = ReaderTheme.EINK).pageTurnAsked)
    }

    @Test
    fun useCurlSwitchesToCurlForGood() {
        val answered = PageTurnQuestion.answer(updatedWithSlide, useCurl = true)
        assertEquals(ReaderPageTurn.CURL, answered.pageTurn)
        assertTrue(answered.pageTurnAsked)
        assertTrue(answered.curls(reduceMotion = false))
        assertFalse(asks(answered))
    }

    @Test
    fun keepSlideKeepsSlideAndIsNeverAskedAgain() {
        val answered = PageTurnQuestion.answer(updatedWithSlide, useCurl = false)
        assertEquals(ReaderPageTurn.SLIDE, answered.pageTurn)
        assertTrue(answered.pageTurnAsked)
        assertFalse(asks(answered))
        // Still answered after a trip through the E-ink theme.
        assertFalse(asks(answered.withAppEink().withoutAppEink()))
    }

    @Test
    fun aPageTurnPickedInTheSettingsAnswersIt() {
        for (turn in ReaderPageTurn.entries) {
            val picked = PageTurnQuestion.picked(updatedWithSlide, turn)
            assertEquals(turn, picked.pageTurn)
            assertFalse(asks(picked))
        }
    }
}
