package net.dexxicon.reader.shared.player

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #821 — the lock screen's and CarPlay's progress on iOS. */
class NowPlayingProgressTest {
    // Three chapters: 0 to 60 s, 60 s to 150 s, 150 s to the end at 200 s.
    private val starts = listOf(0L, 60_000L, 150_000L)
    private val book = 200_000L

    @Test
    fun wholeBookShowsTheBook() {
        val progress = nowPlayingProgress(false, starts, book, 100_000L)
        assertEquals(100_000L, progress.elapsedMs)
        assertEquals(book, progress.durationMs)
    }

    @Test
    fun chapterModeShowsTheChapter() {
        val progress = nowPlayingProgress(true, starts, book, 100_000L)
        assertEquals(40_000L, progress.elapsedMs)
        assertEquals(90_000L, progress.durationMs)
    }

    @Test
    fun chapterModeWithoutChaptersShowsTheBook() {
        val progress = nowPlayingProgress(true, emptyList(), book, 100_000L)
        assertEquals(100_000L, progress.elapsedMs)
        assertEquals(book, progress.durationMs)
    }

    @Test
    fun chapterModeSeeksStayInTheChapter() {
        assertEquals(70_000L, nowPlayingSeekMs(true, starts, book, 100_000L, 10_000L))
        assertEquals(60_000L, nowPlayingSeekMs(true, starts, book, 100_000L, 0L))
        assertEquals(149_999L, nowPlayingSeekMs(true, starts, book, 100_000L, 90_000L))
        assertEquals(149_999L, nowPlayingSeekMs(true, starts, book, 100_000L, 400_000L))
    }

    @Test
    fun wholeBookSeeksPassThrough() {
        assertEquals(10_000L, nowPlayingSeekMs(false, starts, book, 100_000L, 10_000L))
        assertEquals(10_000L, nowPlayingSeekMs(true, emptyList(), book, 100_000L, 10_000L))
    }
}
