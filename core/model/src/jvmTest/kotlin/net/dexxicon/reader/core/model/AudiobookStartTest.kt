package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AudiobookStartTest {

    @Test
    fun `an unfinished book resumes where it was left`() {
        assertThat(audiobookStartMs(0, 300_000)).isEqualTo(0)
        assertThat(audiobookStartMs(120_000, 300_000)).isEqualTo(120_000)
        assertThat(audiobookStartMs(294_999, 300_000)).isEqualTo(294_999)
    }

    @Test
    fun `a finished book starts over`() {
        assertThat(audiobookStartMs(295_000, 300_000)).isEqualTo(0)
        assertThat(audiobookStartMs(300_000, 300_000)).isEqualTo(0)
        // The file can run a little past the length the server reports.
        assertThat(audiobookStartMs(301_200, 300_000)).isEqualTo(0)
    }

    @Test
    fun `an unknown length changes nothing`() {
        assertThat(audiobookStartMs(120_000, 0)).isEqualTo(120_000)
    }

    @Test
    fun `offline, the saved percentage tells whether the book was finished`() {
        assertThat(audiobookStartMsFromPercent(300_000, 1.0)).isEqualTo(0)
        assertThat(audiobookStartMsFromPercent(297_000, 0.99)).isEqualTo(0)
        assertThat(audiobookStartMsFromPercent(120_000, 0.4)).isEqualTo(120_000)
    }

    @Test
    fun `offline, no percentage changes nothing`() {
        assertThat(audiobookStartMsFromPercent(120_000, null)).isEqualTo(120_000)
        assertThat(audiobookStartMsFromPercent(120_000, 0.0)).isEqualTo(120_000)
        assertThat(audiobookStartMsFromPercent(0, 0.5)).isEqualTo(0)
    }
}
