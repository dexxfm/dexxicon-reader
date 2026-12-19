package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.dexxicon.reader.core.model.ReadingProgress
import org.junit.Test

/** issue #822 — Peek: which books are on it, and the place a reader keeps back while peeking. */
class PeekBooksTest {

    private val chosen = MutableStateFlow(emptySet<String>())
    private val books = PeekBooks(chosen) { keys, peek ->
        chosen.value = if (peek) chosen.value + keys else chosen.value - keys.toSet()
    }

    private fun place(percent: Double?, locator: String? = null, title: String? = null, cfi: String? = null) =
        ReadingProgress("s", "b", percent = percent, locator = locator, title = title, epubCfi = cfi)

    @Test
    fun `new books are on Track, and the choice covers every copy`() = runBlocking {
        assertThat(books.isPeeking("s", "b")).isFalse()
        books.choose(listOf("s" to "b", "t" to "c"), peek = true)
        assertThat(books.isPeeking("s", "b")).isTrue()
        assertThat(books.isPeeking("t::c")).isTrue()
        assertThat(books.observe("s", "b").first()).isTrue()
        books.choose(listOf("s" to "b"), peek = false)
        assertThat(books.isPeeking("s", "b")).isFalse()
        assertThat(books.isPeeking("t", "c")).isTrue()
    }

    @Test
    fun `a book on Track saves as usual`() = runBlocking {
        assertThat(books.keepsBack(place(0.3))).isFalse()
        assertThat(books.kept("s", "b")).isNull()
    }

    @Test
    fun `a book on Peek keeps its latest place back`() = runBlocking {
        books.choose(listOf("s" to "b"), peek = true)
        assertThat(books.keepsBack(place(0.3, "{\"p\":1}", title = "The Salt Road"))).isTrue()
        assertThat(books.keepsBack(place(0.4, "{\"p\":2}"))).isTrue()
        val kept = books.kept("s", "b")!!
        assertThat(kept.percent).isEqualTo(0.4)
        assertThat(kept.locator).isEqualTo("{\"p\":2}")
        // A field the newer save leaves out is kept from before.
        assertThat(kept.title).isEqualTo("The Salt Road")
    }

    @Test
    fun `Track hands back the kept place once and ends the peek`() = runBlocking {
        books.choose(listOf("s" to "b"), peek = true)
        books.keepsBack(place(0.4))
        assertThat(books.track("s", "b")?.percent).isEqualTo(0.4)
        assertThat(books.isPeeking("s", "b")).isFalse()
        assertThat(books.kept("s", "b")).isNull()
        assertThat(books.track("s", "b")).isNull()
    }

    @Test
    fun `switching back to Track on the book's page drops what was read while peeking`() = runBlocking {
        books.choose(listOf("s" to "b"), peek = true)
        books.keepsBack(place(0.4))
        books.choose(listOf("s" to "b"), peek = false)
        assertThat(books.kept("s", "b")).isNull()
    }

    @Test
    fun `a newer position brings its own CFI, a save without one keeps the older`() {
        val older = place(0.3, "{\"p\":1}", cfi = "/6/4")
        assertThat(keptMerge(older, place(0.4, "{\"p\":2}")).epubCfi).isNull()
        assertThat(keptMerge(older, place(null, title = "T")).epubCfi).isEqualTo("/6/4")
        assertThat(keptMerge(null, place(0.5)).percent).isEqualTo(0.5)
    }
}
