package net.dexxicon.reader.shared.tour

import net.dexxicon.reader.core.datastore.TourPrefs
import net.dexxicon.reader.shared.servers.ServerKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #557 — the welcome's steps, who sees it, and when the tour's tips show. */
class TourLogicTest {

    @Test
    fun theWelcomeGoesFromWhatTheAppIsToStart() {
        val order = generateSequence(OnboardingStep.WELCOME) { it.next.takeIf { n -> n != it } }.toList()

        assertEquals(OnboardingStep.entries, order)
        assertEquals(OnboardingStep.DONE, OnboardingStep.DONE.next)
    }

    /** issue #937 */
    @Test
    fun theProfileIsMadeRightAfterTheIntroductionAndCantBeSkipped() {
        assertEquals(OnboardingStep.PROFILE, OnboardingStep.WELCOME.next)
        assertEquals(OnboardingStep.ADD, OnboardingStep.PROFILE.next)
        assertFalse(OnboardingStep.PROFILE.canSkip)
        assertEquals(OnboardingStep.WELCOME, OnboardingStep.PROFILE.back)
    }

    @Test
    fun skippingTheAddStillShowsHomeLibraryAndStats() {
        assertTrue(OnboardingStep.ADD.canSkip)
        assertTrue(OnboardingStep.FORM.canSkip)
        assertFalse(OnboardingStep.WELCOME.canSkip)
        // Skip and a saved server both go on to Home's page, which Next follows to Library and Stats.
        assertEquals(OnboardingStep.HOME, OnboardingStep.FORM.next)
        assertEquals(OnboardingStep.LIBRARY, OnboardingStep.HOME.next)
        assertEquals(OnboardingStep.STATS, OnboardingStep.LIBRARY.next)
    }

    @Test
    fun backLeavesOutTheFormAndThePagesThatAnswerThemselves() {
        assertNull(OnboardingStep.WELCOME.back)
        assertNull(OnboardingStep.TOUR.back)
        assertNull(OnboardingStep.DONE.back)
        assertEquals(OnboardingStep.ADD, OnboardingStep.FORM.back)
        assertEquals(OnboardingStep.PROFILE, OnboardingStep.ADD.back)
        assertEquals(OnboardingStep.ADD, OnboardingStep.HOME.back)
        assertEquals(OnboardingStep.HOME, OnboardingStep.LIBRARY.back)
    }

    @Test
    fun eachStepSaysWhereYouAreAndWhatNextDoes() {
        assertEquals("Get started", OnboardingStep.WELCOME.nextLabel)
        assertEquals("Start", OnboardingStep.DONE.nextLabel)
        assertNull(OnboardingStep.TOUR.nextLabel)
        assertEquals("Your first server", OnboardingStep.ADD.label)
        assertEquals("Almost done", OnboardingStep.TOUR.label)
    }

    @Test
    fun aNewUserGetsTheWelcomeAndSomeoneUpdatingIsOfferedTheTour() {
        assertEquals(FirstOpen.WELCOME, firstOpen(welcomeDone = null, hasServers = false))
        assertEquals(FirstOpen.TOUR_OFFER, firstOpen(welcomeDone = null, hasServers = true))
        assertEquals(FirstOpen.NONE, firstOpen(welcomeDone = true, hasServers = true))
        assertEquals(FirstOpen.NONE, firstOpen(welcomeDone = true, hasServers = false))
    }

    @Test
    fun aTipShowsOnceWhileTheTourIsOn() {
        val on = TourPrefs(welcomeDone = true, tourOn = true)

        assertTrue(on.tipDue(TourStop.HOME))
        assertFalse(on.copy(tourSeen = setOf("home")).tipDue(TourStop.HOME))
        assertTrue(on.copy(tourSeen = setOf("home")).tipDue(TourStop.STATS))
        assertFalse(on.copy(tourOn = false).tipDue(TourStop.LIBRARY))
        // Not while the welcome itself is still to come.
        assertFalse(on.copy(welcomeDone = null).tipDue(TourStop.HOME))
    }

    @Test
    fun libraryTipsFollowTheControlsOnScreen() {
        val all = libraryTips(LibraryTip.entries.toSet())
        val oneLibrary = libraryTips(LibraryTip.entries.toSet() - LibraryTip.LIBRARY)

        assertEquals(
            listOf(LibraryTip.SEARCH, LibraryTip.VIEW, LibraryTip.TYPE, LibraryTip.SORT, LibraryTip.LIBRARY, LibraryTip.LAYOUT),
            all,
        )
        assertEquals(5, oneLibrary.size)
        assertEquals("2 OF 5", tipCount(1, oneLibrary.size))
    }

    @Test
    fun theShortKindListOpensTheFormWithAKindPicked() {
        assertEquals(8, onboardingKinds.size)
        // issue #668 — WebDAV folders are offered and named on the welcome.
        assertEquals(ServerKind.WEBDAV, onboardingKinds[onboardingKinds.size - 2].kind)
        assertTrue("WebDAV folders" in welcomeServers)
        assertEquals(ServerKind.NATIVE, onboardingKinds.first().kind)
        assertEquals(ServerKind.OPDS, onboardingKinds.last().kind)
        assertEquals(onboardingKinds.size, onboardingKinds.map { it.kind }.distinct().size)
    }
}
