package net.dexxicon.reader.shared.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.dexxicon.reader.core.model.PlaybackSpan
import net.dexxicon.reader.core.model.PlayerSlider

class ListeningTimeTest {
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val second = 1_000L

    @Test
    fun lengthInHoursAndMinutes() {
        assertEquals("11h 42m", audiobookLength(11 * hour + 42 * minute + 30 * second))
        assertEquals("1h 0m", audiobookLength(hour))
    }

    @Test
    fun lengthUnderAnHourShowsMinutesOnly() {
        assertEquals("42m", audiobookLength(42 * minute + 59 * second))
        assertEquals("59m", audiobookLength(hour - 1))
    }

    @Test
    fun lengthUnderAMinuteIsOneMinute() {
        assertEquals("1m", audiobookLength(20 * second))
    }

    @Test
    fun unknownLengthIsHidden() {
        assertNull(audiobookLength(null))
        assertNull(audiobookLength(0))
        assertNull(audiobookLength(-5))
    }

    @Test
    fun timeLeftReadsLikeTheLength() {
        assertEquals("7h 30m left", timeLeft(4 * hour, 11 * hour + 30 * minute))
        assertEquals("12m left", timeLeft(0, 12 * minute))
    }

    @Test
    fun clockTimeShowsHoursOnlyWhenThereAreSome() {
        assertEquals("4:12:09", clockTime(4 * hour + 12 * minute + 9 * second))
        assertEquals("8:14", clockTime(8 * minute + 14 * second))
        assertEquals("0:00", clockTime(-3))
    }

    // issue #821 — three chapters: 0 to 10 min, 10 to 30 min, 30 to 60 min.
    private val starts = listOf(0L, 10 * minute, 30 * minute)
    private val book = hour

    @Test
    fun wholeBookSliderShowsTheChapterInTheThinBar() {
        val view = sliderView(PlayerSlider.BOOK, starts, book, 20 * minute)
        assertEquals(PlaybackSpan(0, book), view.span)
        assertEquals("Whole book", view.chip)
        assertEquals("Switch the slider to Chapter 2", view.chipAction)
        assertEquals("Chapter 2 of 3", view.bar?.start)
        assertEquals("10:00 left in chapter", view.bar?.end)
        assertEquals(0.5f, view.bar?.progress)
    }

    @Test
    fun chapterSliderShowsTheBookInTheThinBar() {
        val view = sliderView(PlayerSlider.CHAPTER, starts, book, 45 * minute)
        assertEquals(PlaybackSpan(30 * minute, book), view.span)
        assertEquals("Chapter 3", view.chip)
        assertEquals("Switch the slider to the whole book", view.chipAction)
        assertEquals("Whole book · 75%", view.bar?.start)
        assertEquals("15m left", view.bar?.end)
        assertEquals(0.75f, view.bar?.progress)
    }

    @Test
    fun chapterSliderUnderAMinuteFromTheEndShowsSeconds() {
        val view = sliderView(PlayerSlider.CHAPTER, starts, book, book - 42 * second)
        assertEquals("0:42 left", view.bar?.end)
    }

    @Test
    fun noChaptersMeansNoChipAndNoThinBar() {
        val view = sliderView(PlayerSlider.CHAPTER, emptyList(), book, 20 * minute)
        assertEquals(PlaybackSpan(0, book), view.span)
        assertEquals(PlayerSlider.BOOK, view.slider)
        assertNull(view.chip)
        assertNull(view.chipAction)
        assertNull(view.bar)
    }

    @Test
    fun oneChapterMeansNoChipAndNoThinBar() {
        val view = sliderView(PlayerSlider.BOOK, listOf(0L), book, 20 * minute)
        assertNull(view.chip)
        assertNull(view.bar)
    }

    @Test
    fun chapterSliderSeeksStayInTheChapter() {
        val span = sliderView(PlayerSlider.CHAPTER, starts, book, 15 * minute).span
        assertEquals(10 * minute, span.bookPositionOf(0))
        assertEquals(30 * minute - 1, span.bookPositionOf(span.durationMs))
        assertEquals(15 * minute, span.bookPositionOf(5 * minute))
    }
}
