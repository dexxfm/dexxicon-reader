package net.dexxicon.reader.core.data.readwise

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.io.IOException
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseApiException
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseAuthException
import net.dexxicon.reader.core.serverapi.readwise.RwHighlight
import org.junit.Test

/** issue #796 — what goes to Readwise, worked out without a network. */
class ReadwisePlanTest {

    private fun h(
        id: String,
        text: String = "Text of $id",
        page: Int? = null,
        progression: Double = 0.0,
        note: String? = null,
        color: HighlightColor = HighlightColor.YELLOW,
        createdAt: Long = 0L,
    ) = Highlight(
        id = id,
        serverId = "s",
        bookId = "b",
        locatorJson = page?.let { """{"href":"c1.xhtml","locations":{"position":$it,"progression":0.5}}""" } ?: "{}",
        progression = progression,
        text = text,
        note = note,
        color = color,
        createdAt = createdAt,
    )

    private val book = ReadwiseBookInfo("The Salt Road", "Elena Marsh", null)

    @Test
    fun pagesWhenEveryHighlightHasOneOtherwiseTheOrderInTheBook() {
        val paged = ReadwisePlan.locations(listOf(h("a", page = 12), h("b", page = 88)))
        assertEquals(ReadwiseLocation(12, "page"), paged["a"])
        assertEquals(ReadwiseLocation(88, "page"), paged["b"])

        val mixed = ReadwisePlan.locations(listOf(h("a", page = 12, progression = 0.5), h("b", progression = 0.1), h("c", progression = 0.9)))
        assertEquals(ReadwiseLocation(1, "order"), mixed["b"])
        assertEquals(ReadwiseLocation(2, "order"), mixed["a"])
        assertEquals(ReadwiseLocation(3, "order"), mixed["c"])
    }

    @Test
    fun aServersOwnPageNumberCountsAsAPage() {
        val kosync = h("a").copy(pageNumber = 40)
        assertEquals(ReadwiseLocation(40, "page"), ReadwisePlan.locations(listOf(kosync))["a"])
    }

    @Test
    fun everyColourBecomesOneOfReadwisesSix() {
        HighlightColor.entries.forEach { assertTrue(ReadwisePlan.color(it) in setOf("yellow", "blue", "pink", "orange", "green", "purple")) }
        assertEquals("green", ReadwisePlan.color(HighlightColor.BOOKORBIT_GREEN))
        assertEquals("pink", ReadwisePlan.color(HighlightColor.RED))
        assertEquals("purple", ReadwisePlan.color(HighlightColor.PURPLE))
    }

    @Test
    fun aNewHighlightCarriesTheBookItsPlaceItsNoteAndItsOwnLink() {
        val n = ReadwisePlan.toNew(h("h1", page = 91, note = "  The title, maybe? .themes ", createdAt = 1_772_532_000_000), book, ReadwiseLocation(91, "page"))
        assertEquals("The Salt Road", n.title)
        assertEquals("Elena Marsh", n.author)
        assertEquals("books", n.category)
        assertEquals("dexxicon_reader", n.sourceType)
        assertEquals("The title, maybe? .themes", n.note)
        assertEquals(91, n.location)
        assertEquals("page", n.locationType)
        assertEquals("dexxicon://highlight/h1", n.highlightUrl)
        assertEquals("2026-03-03T10:00:00Z", n.highlightedAt)
    }

    @Test
    fun aHighlightWithNoDateOrNoteLeavesThemOut() {
        val n = ReadwisePlan.toNew(h("h1", note = "   "), book, null)
        assertNull(n.note)
        assertNull(n.highlightedAt)
        assertNull(n.location)
    }

    @Test
    fun longTextIsCutToReadwisesLimit() {
        val n = ReadwisePlan.toNew(h("h1", text = "x".repeat(9000)), book, null)
        assertEquals(8191, n.text.length)
    }

    @Test
    fun theFirstSendMakesEveryHighlight() {
        val c = ReadwisePlan.changes(listOf(h("a"), h("b"), h("blank", text = "  ")), null, ReadwiseMode.ALL, editsOn = true)
        assertEquals(listOf("a", "b"), c.create.map { it.id })
        assertTrue(c.update.isEmpty() && c.delete.isEmpty() && c.forget.isEmpty())
    }

    private fun sentAs(vararg highlights: Pair<Highlight, Long>): ReadwiseBook {
        val list = highlights.map { it.first }
        val places = ReadwisePlan.locations(list)
        return ReadwiseBook(
            readwiseId = 111,
            title = "The Salt Road",
            highlights = highlights.associate { (h, id) -> h.id to ReadwiseSent(id, ReadwisePlan.signature(h, places[h.id])) },
        )
    }

    @Test
    fun sendingAgainOnlySendsWhatsNewOrChanged() {
        val a = h("a", page = 1)
        val b = h("b", page = 2)
        val sent = sentAs(a to 1L, b to 2L)
        val c = ReadwisePlan.changes(listOf(a, b.copy(note = "new note"), h("c", page = 3)), sent, ReadwiseMode.ALL, editsOn = true)
        assertEquals(listOf("c"), c.create.map { it.id })
        assertEquals(listOf("b" to 2L), c.update.map { it.first.id to it.second })
        assertTrue(c.delete.isEmpty())
    }

    @Test
    fun aDeletedHighlightIsDeletedInReadwiseWithEditsOnAndForgottenWithThemOff() {
        val a = h("a", page = 1)
        val sent = sentAs(a to 1L, h("gone", page = 2) to 2L)
        assertEquals(listOf("gone" to 2L), ReadwisePlan.changes(listOf(a), sent, ReadwiseMode.ALL, editsOn = true).delete)
        val off = ReadwisePlan.changes(listOf(a), sent, ReadwiseMode.ALL, editsOn = false)
        assertTrue(off.delete.isEmpty())
        assertEquals(listOf("gone"), off.forget)
    }

    @Test
    fun withEditsOffAChangedHighlightStaysAsFirstSent() {
        val a = h("a", page = 1)
        val c = ReadwisePlan.changes(listOf(a.copy(color = HighlightColor.PINK)), sentAs(a to 1L), ReadwiseMode.ALL, editsOn = false)
        assertTrue(c.isEmpty)
    }

    @Test
    fun anEditOnlySendMakesNothingNew() {
        val a = h("a", page = 1)
        val c = ReadwisePlan.changes(listOf(a.copy(note = "x"), h("new", page = 2)), sentAs(a to 1L), ReadwiseMode.EDITS, editsOn = true)
        assertTrue(c.create.isEmpty())
        assertEquals(listOf("a"), c.update.map { it.first.id })
    }

    @Test
    fun readwisesIdsArePairedByLinkThenTextThenOrder() {
        val a = h("a", text = "First  passage")
        val b = h("b", text = "Second passage")
        val byLink = ReadwisePlan.pairIds(
            listOf(a, b),
            listOf(RwHighlight(7, "whatever", url = "dexxicon://highlight/b"), RwHighlight(6, "First passage")),
            emptyList(),
        )
        assertEquals(mapOf("b" to 7L, "a" to 6L), byLink)
        assertEquals(mapOf("a" to 10L, "b" to 11L), ReadwisePlan.pairIds(listOf(a, b), emptyList(), listOf(10, 11)))
        assertEquals(emptyMap(), ReadwisePlan.pairIds(listOf(a, b), emptyList(), listOf(10)))
    }

    @Test
    fun theSignatureIsTheSameEverywhereAndFollowsTheNote() {
        assertEquals("af63dc4c8601ec8c", ReadwisePlan.fnv1a("a"))
        val a = h("a")
        assertTrue(ReadwisePlan.signature(a, null) != ReadwisePlan.signature(a.copy(note = "n"), null))
        assertEquals(ReadwisePlan.signature(a, null), ReadwisePlan.signature(a.copy(updatedAt = 99), null))
    }

    @Test
    fun retriesWaitForRetryAfterAndBackOffWhenOffline() {
        assertEquals(37_000L, ReadwiseRetry.after(ReadwiseApiException(429, "busy", 37), 0))
        assertEquals(60_000L, ReadwiseRetry.after(ReadwiseApiException(429, "busy"), 0))
        assertEquals(30_000L, ReadwiseRetry.after(IOException("offline"), 0))
        assertEquals(120_000L, ReadwiseRetry.after(IOException("offline"), 1))
        assertEquals(3_600_000L, ReadwiseRetry.after(IOException("offline"), 40))
        assertEquals(30_000L, ReadwiseRetry.after(ReadwiseApiException(503, "down"), 0))
        assertNull(ReadwiseRetry.after(ReadwiseAuthException("no"), 0))
        assertNull(ReadwiseRetry.after(ReadwiseApiException(400, "bad"), 0))
        assertTrue(ReadwiseRetry.stopsAll(ReadwiseAuthException("no")))
        assertTrue(ReadwiseRetry.stopsAll(IOException("offline")))
        assertTrue(!ReadwiseRetry.stopsAll(ReadwiseApiException(400, "bad")))
        assertTrue(!ReadwiseRetry.stopsAll(ReadwiseBookUnknownException()))
    }
}
