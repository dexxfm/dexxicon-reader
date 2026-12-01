package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReviewPromptTest {

    private val day = 24L * 60 * 60 * 1000
    private val start = 1_000 * day

    @Test
    fun `due after five books and a week`() {
        assertThat(isReviewDue(5, start, 0, start + 7 * day)).isTrue()
        assertThat(isReviewDue(9, start, 0, start + 30 * day)).isTrue()
    }

    @Test
    fun `too few books or too soon is not due`() {
        assertThat(isReviewDue(4, start, 0, start + 30 * day)).isFalse()
        assertThat(isReviewDue(5, start, 0, start + 7 * day - 1)).isFalse()
        assertThat(isReviewDue(5, 0, 0, start)).isFalse()
    }

    @Test
    fun `once asked it waits four months`() {
        val asked = start + 10 * day
        assertThat(isReviewDue(5, start, asked, asked + 119 * day)).isFalse()
        assertThat(isReviewDue(5, start, asked, asked + 120 * day)).isTrue()
    }

    @Test
    fun `a clock set back does not ask`() {
        assertThat(isReviewDue(5, start, 0, start - day)).isFalse()
        assertThat(isReviewDue(5, start, start + 30 * day, start + 20 * day)).isFalse()
    }
}
