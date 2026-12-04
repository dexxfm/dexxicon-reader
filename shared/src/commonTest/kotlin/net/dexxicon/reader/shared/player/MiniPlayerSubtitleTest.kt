package net.dexxicon.reader.shared.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MiniPlayerSubtitleTest {
    private val hour = 3_600_000L
    private val minute = 60_000L

    @Test
    fun chapterAndTimeLeft() {
        assertEquals(
            "Chapter 12 · 4h 51m left",
            miniPlayerSubtitle("Chapter 12", positionMs = hour, durationMs = 5 * hour + 51 * minute),
        )
    }

    @Test
    fun underAnHourShowsMinutesOnly() {
        assertEquals("12m left", timeLeft(positionMs = 0, durationMs = 12 * minute + 30_000))
    }

    @Test
    fun noChapterShowsTheTimeLeftAlone() {
        assertEquals("1h 0m left", miniPlayerSubtitle(null, positionMs = 0, durationMs = hour))
        assertEquals("1h 0m left", miniPlayerSubtitle(" ", positionMs = 0, durationMs = hour))
    }

    @Test
    fun noDurationShowsTheChapterAlone() {
        assertEquals("Prologue", miniPlayerSubtitle("Prologue", positionMs = 5_000, durationMs = 0))
    }

    @Test
    fun nothingLeftAndNoChapterIsNoSubtitle() {
        assertNull(miniPlayerSubtitle(null, positionMs = hour, durationMs = hour))
        assertNull(timeLeft(positionMs = 2 * hour, durationMs = hour))
    }
}
