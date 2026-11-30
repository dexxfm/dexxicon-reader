package net.dexxicon.reader.core.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Issue #404 — merely loading an audiobook must not save a position. */
class PlayedBookTest {

    private val played = PlayedBook()

    @Test
    fun `a book that was only loaded is not saved`() {
        played.onCurrentItem("s::a")

        assertThat(played.shouldSave("s::a")).isFalse()
    }

    @Test
    fun `once played or skipped through it is saved, a new chapter title included`() {
        played.onCurrentItem("s::a")
        played.onPlayedOrSought("s::a")
        played.onCurrentItem("s::a")

        assertThat(played.shouldSave("s::a")).isTrue()
    }

    @Test
    fun `another book taking over has to be played itself, and so does the first one again`() {
        played.onPlayedOrSought("s::a")
        played.onCurrentItem("s::b")
        assertThat(played.shouldSave("s::b")).isFalse()

        played.onCurrentItem("s::a")
        assertThat(played.shouldSave("s::a")).isFalse()
    }

    @Test
    fun `closing playback forgets the book`() {
        played.onPlayedOrSought("s::a")
        played.onCurrentItem(null)

        assertThat(played.shouldSave("s::a")).isFalse()
    }
}
