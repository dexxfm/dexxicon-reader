package net.dexxicon.reader.shared.reader

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.data.PeekBooks
import net.dexxicon.reader.core.model.ReadingProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #822 — the reader's Track button: when it asks, what it says, and what each answer saves. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderPeekTest {

    private fun page(page: Int, percent: Double, chapter: String? = null) = ReadingProgress(
        "s", "b",
        percent = percent,
        locator = """{"href":"c.xhtml","locations":{"position":$page,"totalProgression":$percent}${chapter?.let { ",\"title\":\"$it\"" } ?: ""}}""",
    )

    private fun audio(ms: Long, percent: Double) = ReadingProgress("s", "b", percent = percent, locator = """{"position":$ms}""")

    @Test
    fun aPlaceIsItsPageItsTimeOrHowFarIn() {
        assertEquals(PeekPlace(page = 112, percent = 0.42, chapter = "Chapter 3"), PeekRules.placeOf(page(112, 0.42, "Chapter 3"), audiobook = false))
        assertEquals("page 112", PeekRules.placeOf(page(112, 0.42), audiobook = false)?.label)
        assertEquals("1:02:03", PeekRules.placeOf(audio(3_723_000, 0.3), audiobook = true)?.label)
        assertEquals("42%", PeekRules.placeOf(ReadingProgress("s", "b", percent = 0.42), audiobook = false)?.label)
        assertNull(PeekRules.placeOf(ReadingProgress("s", "b"), audiobook = false))
    }

    @Test
    fun aBookNeverStartedTracksWithoutAsking() {
        assertNull(PeekRules.question(null, page(112, 0.42), audiobook = false))
        assertNull(PeekRules.question(ReadingProgress("s", "b", percent = 0.0), page(112, 0.42), audiobook = false))
        assertFalse(PeekRules.started(audio(0, 0.0), audiobook = true))
        assertTrue(PeekRules.started(audio(5_000, 0.01), audiobook = true))
    }

    @Test
    fun nothingReadWhilePeekingTracksWithoutAsking() {
        assertNull(PeekRules.question(page(40, 0.15), null, audiobook = false))
        assertNull(PeekRules.question(page(40, 0.15), page(40, 0.15), audiobook = false))
    }

    @Test
    fun theQuestionNamesBothPlaces() {
        val asked = PeekRules.question(page(40, 0.15, "Chapter 1"), page(112, 0.42), audiobook = false)!!
        assertEquals(
            "You're on page 112. Your saved place is page 40, in Chapter 1. From now on your place is saved and synced again.",
            asked.message,
        )
        assertEquals("Track from page 112", asked.trackLabel)
        assertEquals("Go back to page 40", asked.backLabel)

        val listening = PeekRules.question(audio(600_000, 0.1), audio(4_329_000, 0.6), audiobook = true)!!
        assertEquals("You're at 1:12:09. Your saved place is at 10:00. From now on your place is saved and synced again.", listening.message)
        assertEquals("Track from 1:12:09", listening.trackLabel)
    }

    private class Setup(scope: TestScope, peeking: Boolean, val saved: ReadingProgress?) {
        val chosen = MutableStateFlow(if (peeking) setOf("s::b") else emptySet())
        val books = PeekBooks(chosen) { keys, peek -> chosen.value = if (peek) chosen.value + keys else chosen.value - keys.toSet() }
        val saves = mutableListOf<ReadingProgress>()
        val peek = ReaderPeek("s", "b", audiobook = false, books = books, savedPlace = { saved }, save = { saves += it }, scope = scope.backgroundScope)
    }

    @Test
    fun trackFromHereSavesThePlaceReadWhilePeeking() = runTest {
        val setup = Setup(this, peeking = true, saved = page(40, 0.15, "Chapter 1"))
        setup.books.keepsBack(page(112, 0.42))
        setup.peek.track()
        runCurrent()
        assertEquals("Track from page 112", setup.peek.question.value?.trackLabel)
        assertTrue(setup.saves.isEmpty())

        setup.peek.trackFromHere()
        runCurrent()
        assertNull(setup.peek.question.value)
        assertEquals(0.42, setup.saves.single().percent)
        assertFalse(setup.books.isPeeking("s", "b"))
    }

    @Test
    fun goBackSavesNothingAndHandsBackTheSavedPlace() = runTest {
        val saved = page(40, 0.15, "Chapter 1")
        val setup = Setup(this, peeking = true, saved = saved)
        setup.books.keepsBack(page(112, 0.42))
        setup.peek.track()
        runCurrent()
        assertEquals(saved, setup.peek.goBack())
        runCurrent()
        assertTrue(setup.saves.isEmpty())
        assertFalse(setup.books.isPeeking("s", "b"))
        assertNull(setup.books.kept("s", "b"))
    }

    @Test
    fun keepPeekingChangesNothing() = runTest {
        val setup = Setup(this, peeking = true, saved = page(40, 0.15))
        setup.books.keepsBack(page(112, 0.42))
        setup.peek.track()
        runCurrent()
        setup.peek.keepPeeking()
        runCurrent()
        assertNull(setup.peek.question.value)
        assertTrue(setup.saves.isEmpty())
        assertTrue(setup.books.isPeeking("s", "b"))
    }

    @Test
    fun aBookNeverStartedTracksFromHereAtOnce() = runTest {
        val setup = Setup(this, peeking = true, saved = null)
        setup.books.keepsBack(page(12, 0.04))
        setup.peek.track()
        runCurrent()
        assertNull(setup.peek.question.value)
        assertEquals(0.04, setup.saves.single().percent)
        assertFalse(setup.books.isPeeking("s", "b"))
    }
}
