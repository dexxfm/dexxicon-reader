package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookGroupPage
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import org.junit.Test

class AggregateMergeTest {

    private fun server(id: String, name: String) =
        Server(id = id, displayName = name, baseUrl = "https://$id", type = ServerType.BOOKORBIT)

    private fun book(id: String, title: String, author: String, format: ContentFormat, cover: String? = null) =
        BookSummary(id = id, serverId = "", title = title, authors = listOf(author), coverUrl = cover, format = format)

    private fun page(vararg books: BookSummary, hasMore: Boolean = false) =
        BookPage(books = books.toList(), page = 0, hasMore = hasMore)

    @Test
    fun `normalizeKeyPart strips case punctuation and whitespace`() {
        assertThat(normalizeKeyPart("  The  Hobbit!! ")).isEqualTo("the hobbit")
        assertThat(normalizeKeyPart("Dune (Special Ed.)")).isEqualTo("dune special ed")
    }

    @Test
    fun `normalizeKeyPart keeps the letters of every script`() {
        assertThat(normalizeKeyPart("万历十五年（经典版）")).isEqualTo("万历十五年 经典版")
        assertThat(normalizeKeyPart("Война и мир!")).isEqualTo("война и мир")
        assertThat(normalizeKeyPart("गोदान")).isEqualTo("गोदान")
        assertThat(normalizeKeyPart("𠮷野家")).isEqualTo("𠮷野家")
        assertThat(normalizeKeyPart("Les Misérables")).isEqualTo("les misérables")
    }

    /** issue #888 — nine books, all with Chinese titles or authors, came out as three. */
    @Test
    fun `books with Chinese titles on one server all stay`() {
        val books = listOf(
            "万历十五年（经典版）" to "黄仁宇", "三体" to "刘慈欣", "活着" to "余华", "围城" to "钱钟书",
            "平凡的世界" to "路遥", "红楼梦" to "曹雪芹", "明朝那些事儿 1" to "当年明月", "明朝那些事儿 2" to "当年明月", "???" to "佚名",
        ).mapIndexed { i, (title, author) -> book("$i", title, author, ContentFormat.EPUB) }
        val merged = mergeAggregated(listOf(server("gr", "Grimmory") to page(*books.toTypedArray())), BookSort.RECENT)
        assertThat(merged.books.map { it.title }).isEqualTo(books.map { it.title })
    }

    @Test
    fun `a Chinese book on two servers is one book with two copies`() {
        val merged = mergeAggregated(
            listOf(
                server("bo", "BookOrbit") to page(book("1", "三体", "刘慈欣", ContentFormat.EPUB), book("2", "活着", "余华", ContentFormat.EPUB)),
                server("gr", "Grimmory") to page(book("9", "三体 - 刘慈欣", "刘慈欣", ContentFormat.EPUB)),
            ),
            BookSort.RECENT,
        )
        assertThat(merged.books.map { it.title }).containsExactly("三体", "活着").inOrder()
        assertThat(merged.books.first().copies.map { it.serverId }).containsExactly("bo", "gr").inOrder()
    }

    @Test
    fun `aggregateKey differs by format but not by punctuation`() {
        val a = aggregateKey("Dune", "Frank Herbert", ContentFormat.EPUB)
        val b = aggregateKey("dune!", "frank  herbert", ContentFormat.EPUB)
        val c = aggregateKey("Dune", "Frank Herbert", ContentFormat.AUDIOBOOK)
        assertThat(a).isEqualTo(b)
        assertThat(a).isNotEqualTo(c)
    }

    @Test
    fun `same title-author-format on two servers merges into one book with two copies`() {
        val bookOrbit = server("bo", "BookOrbit")
        val grimmory = server("gr", "Grimmory")
        val merged = mergeAggregated(
            listOf(
                bookOrbit to page(book("1", "Dune", "Frank Herbert", ContentFormat.EPUB, cover = null)),
                grimmory to page(book("42", "dune", "frank herbert", ContentFormat.EPUB, cover = "c.jpg")),
            ),
            BookSort.RECENT,
        )
        assertThat(merged.books).hasSize(1)
        val entry = merged.books.single()
        assertThat(entry.copies.map { it.serverId }).containsExactly("bo", "gr")
        assertThat(entry.copies.map { it.serverName }).containsExactly("BookOrbit", "Grimmory")
        assertThat(entry.coverUrl).isEqualTo("c.jpg") // first non-null wins
    }

    @Test
    fun `a BookLore "Title - Author" suffix matches the plain title on another server`() {
        val bo = server("bo", "BookOrbit")
        val gr = server("gr", "Grimmory")
        val merged = mergeAggregated(
            listOf(
                bo to page(book("1", "Gantz Omnibus Volume 7", "Hiroya Oku", ContentFormat.COMIC)),
                gr to page(book("9", "Gantz Omnibus Volume 7 - Hiroya Oku", "Hiroya Oku", ContentFormat.COMIC)),
            ),
            BookSort.RECENT,
        )
        assertThat(merged.books).hasSize(1)
        assertThat(merged.books.single().copies).hasSize(2)
        assertThat(merged.books.single().title).isEqualTo("Gantz Omnibus Volume 7") // shorter wins
    }

    @Test
    fun `different formats of one work stay separate`() {
        val s = server("bo", "BookOrbit")
        val merged = mergeAggregated(
            listOf(
                s to page(
                    book("1", "Dune", "Frank Herbert", ContentFormat.EPUB),
                    book("2", "Dune", "Frank Herbert", ContentFormat.AUDIOBOOK),
                ),
            ),
            BookSort.RECENT,
        )
        assertThat(merged.books).hasSize(2)
    }

    @Test
    fun `hasMore is true when any source has more`() {
        val a = server("a", "A")
        val b = server("b", "B")
        val merged = mergeAggregated(
            listOf(
                a to page(book("1", "X", "Y", ContentFormat.EPUB), hasMore = false),
                b to page(book("2", "Z", "W", ContentFormat.EPUB), hasMore = true),
            ),
            BookSort.TITLE,
        )
        assertThat(merged.hasMore).isTrue()
        assertThat(merged.books.map { it.title }).containsExactly("X", "Z").inOrder()
    }

    /** issue #900 */
    @Test
    fun `by title, accented letters stand with their plain ones`() {
        val books = listOf("Zola", "Émile", "Emma", "Dune").mapIndexed { i, title -> book("$i", title, "A", ContentFormat.EPUB) }
        val merged = mergeAggregated(listOf(server("a", "A") to page(*books.toTypedArray())), BookSort.TITLE)
        assertThat(merged.books.map { it.title }).containsExactly("Dune", "Émile", "Emma", "Zola").inOrder()
    }

    /** issue #900 */
    @Test
    fun `by title, a server's own order can stay as it is`() {
        val books = listOf("Heidi", "The Hobbit", "Holes").mapIndexed { i, title -> book("$i", title, "A", ContentFormat.EPUB) }
        val merged = mergeAggregated(listOf(server("a", "A") to page(*books.toTypedArray())), BookSort.TITLE, serverOrder = true)
        assertThat(merged.books.map { it.title }).containsExactly("Heidi", "The Hobbit", "Holes").inOrder()
    }

    @Test
    fun `total is available only for a single source`() {
        val first = server("a", "A") to BookPage(emptyList(), page = 0, hasMore = true, total = 123)
        val second = server("b", "B") to BookPage(emptyList(), page = 0, hasMore = false, total = 7)
        assertThat(mergeAggregated(listOf(first), BookSort.RECENT).total).isEqualTo(123)
        assertThat(mergeAggregated(listOf(first, second), BookSort.RECENT).total).isNull()
        assertThat(mergeAggregated(listOf(first.first to first.second.copy(total = null)), BookSort.RECENT).total).isNull()
    }

    private fun series(serverId: String, id: String, name: String, author: String, cover: String? = null) =
        BookGroup(serverId, BookGroupKind.SERIES, id, name, bookCount = 2, coverUrl = cover, authors = listOf(author))

    @Test
    fun `mergeSeries joins same-named series across servers and sorts by name`() {
        val merged = mergeSeries(
            listOf(
                BookGroupPage(listOf(series("bo", "7", "Mistborn", "B. S."), series("bo", "8", "Dune", "F. H.")), hasMore = false),
                BookGroupPage(listOf(series("gr", "mistborn ", "mistborn ", "Brandon Sanderson", cover = "c")), hasMore = true),
            ),
        )
        assertThat(merged.series.map { it.name }).containsExactly("Dune", "Mistborn").inOrder()
        val mistborn = merged.series.last()
        assertThat(mistborn.groups.map { it.serverId }).containsExactly("bo", "gr").inOrder()
        assertThat(mistborn.authors).containsExactly("B. S.", "Brandon Sanderson").inOrder()
        assertThat(mistborn.coverUrl).isEqualTo("c")
        assertThat(mistborn.bookCount).isEqualTo(4)
        assertThat(merged.hasMore).isTrue()
    }
}
