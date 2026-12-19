package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerSliderTest {

    /** Three chapters: 0 to 60 s, 60 s to 150 s, 150 s to the end at 200 s. */
    private val starts = listOf(0L, 60_000L, 150_000L)
    private val book = 200_000L

    @Test
    fun `the swap button changes the setting to the other one`() {
        assertThat(PlayerSlider.BOOK.swapped()).isEqualTo(PlayerSlider.CHAPTER)
        assertThat(PlayerSlider.CHAPTER.swapped()).isEqualTo(PlayerSlider.BOOK)
        assertThat(PlayerSlider.BOOK.swapped().swapped()).isEqualTo(PlayerSlider.BOOK)
    }

    @Test
    fun `a chapter runs to the next chapter's start`() {
        assertThat(chapterSpanAt(starts, book, 75_000L)).isEqualTo(PlaybackSpan(60_000L, 150_000L))
        assertThat(chapterSpanAt(starts, book, 60_000L)).isEqualTo(PlaybackSpan(60_000L, 150_000L))
        assertThat(chapterSpanAt(starts, book, 59_999L)).isEqualTo(PlaybackSpan(0L, 60_000L))
    }

    @Test
    fun `the last chapter runs to the book's end`() {
        assertThat(chapterSpanAt(starts, book, 199_000L)).isEqualTo(PlaybackSpan(150_000L, 200_000L))
    }

    @Test
    fun `the last chapter has no span while the book's length is unknown`() {
        assertThat(chapterSpanAt(starts, 0L, 160_000L)).isNull()
        // Earlier chapters end where the next starts, so they don't need it.
        assertThat(chapterSpanAt(starts, 0L, 70_000L)).isEqualTo(PlaybackSpan(60_000L, 150_000L))
    }

    @Test
    fun `time before the first chapter marker belongs to the first chapter`() {
        val late = listOf(5_000L, 60_000L)
        assertThat(chapterSpanAt(late, book, 2_000L)).isEqualTo(PlaybackSpan(0L, 60_000L))
    }

    @Test
    fun `position and duration in a chapter`() {
        val span = chapterSpanAt(starts, book, 100_000L)!!
        assertThat(span.durationMs).isEqualTo(90_000L)
        assertThat(span.positionOf(100_000L)).isEqualTo(40_000L)
        assertThat(span.remainingAt(100_000L)).isEqualTo(50_000L)
        assertThat(span.fractionOf(105_000L)).isWithin(0.0001f).of(0.5f)
    }

    @Test
    fun `positions outside a chapter are held at its ends`() {
        val span = PlaybackSpan(60_000L, 150_000L)
        assertThat(span.positionOf(10_000L)).isEqualTo(0L)
        assertThat(span.positionOf(400_000L)).isEqualTo(90_000L)
        assertThat(span.fractionOf(400_000L)).isEqualTo(1f)
    }

    @Test
    fun `a seek in a chapter maps to the book`() {
        val span = PlaybackSpan(60_000L, 150_000L)
        assertThat(span.bookPositionOf(30_000L)).isEqualTo(90_000L)
    }

    @Test
    fun `a seek to the chapter's start lands on its first millisecond`() {
        val span = PlaybackSpan(60_000L, 150_000L)
        assertThat(span.bookPositionOf(0L)).isEqualTo(60_000L)
        assertThat(span.bookPositionOf(-5_000L)).isEqualTo(60_000L)
    }

    @Test
    fun `a seek to the chapter's end stays inside the chapter`() {
        val span = PlaybackSpan(60_000L, 150_000L)
        assertThat(span.bookPositionOf(90_000L)).isEqualTo(149_999L)
        assertThat(span.bookPositionOf(500_000L)).isEqualTo(149_999L)
        assertThat(chapterIndexAt(starts, span.bookPositionOf(90_000L))).isEqualTo(1)
    }

    @Test
    fun `a book without chapters has no chapter span`() {
        assertThat(hasChapterSpans(emptyList())).isFalse()
        assertThat(chapterSpanAt(emptyList(), book, 50_000L)).isNull()
    }

    @Test
    fun `a book with one chapter has no chapter span`() {
        assertThat(hasChapterSpans(listOf(0L))).isFalse()
        assertThat(chapterSpanAt(listOf(0L), book, 50_000L)).isNull()
    }

    @Test
    fun `chapter mode without chapters moves through the whole book`() {
        assertThat(sliderSpanAt(PlayerSlider.CHAPTER, emptyList(), book, 50_000L)).isEqualTo(PlaybackSpan(0L, book))
    }

    @Test
    fun `whole book mode covers the whole book`() {
        assertThat(sliderSpanAt(PlayerSlider.BOOK, starts, book, 100_000L)).isEqualTo(PlaybackSpan(0L, book))
    }

    @Test
    fun `chapter mode covers the chapter playing`() {
        assertThat(sliderSpanAt(PlayerSlider.CHAPTER, starts, book, 100_000L)).isEqualTo(PlaybackSpan(60_000L, 150_000L))
    }

    @Test
    fun `an unknown length gives an empty whole book span`() {
        val span = sliderSpanAt(PlayerSlider.BOOK, emptyList(), 0L, 50_000L)
        assertThat(span.durationMs).isEqualTo(0L)
        assertThat(span.fractionOf(50_000L)).isEqualTo(0f)
    }
}
