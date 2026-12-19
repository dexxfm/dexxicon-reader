package net.dexxicon.reader.shared.reader.xray

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.FileSystem

/** issue #811 — reading a book in chunks: the reader's page first, then the rest; kept and resumed. */
class XRayEngineTest {
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "xray-test-${Random.nextLong().toULong()}"

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    private fun paragraph(i: Int) = "<p>On day $i Mara walked with Tobin toward Kesh, and later Mara rested.</p>"

    private val chapter = "<html><body>" + (1..30).joinToString("") { paragraph(it) } + "</body></html>"

    private val cast = "<html><body><h1>Cast of characters</h1>" +
        "<p>Mara — the guide's daughter.</p><p>Tobin — a caravan hand.</p><p>Captain Orrin — leads the caravan.</p></body></html>"

    private val book = FakeBook(
        mapOf("cast.xhtml" to cast, "ch1.xhtml" to chapter, "ch2.xhtml" to chapter, "ch3.xhtml" to chapter),
        listOf("Cast of characters" to "cast.xhtml", "One" to "ch1.xhtml", "Two" to "ch2.xhtml", "Three" to "ch3.xhtml"),
    )

    private fun store() = XRayStore(dir.toString(), Dispatchers.Unconfined)

    private fun engine(brain: XRayBrain, wait: suspend (Long) -> Unit = {}) =
        XRayEngine(brain, book, store(), "s", "b", work = Dispatchers.Unconfined, now = { 0L }, wait = wait)

    @Test
    fun theReadersPageIsReadFirstThenTheBookInOrder() = runTest {
        val brain = CountingBrain()
        val place = XRayPlace("ch2.xhtml", progression = 0.0, page = 40, locatorJson = null)
        engine(brain).run({ place }, MutableStateFlow(true))
        assertEquals(2, brain.chunks.first().chapter)
        val rest = brain.chunks.drop(1).map { it.chapter }
        assertEquals(rest.sorted(), rest)
        // The cast list is read as a list, not for names.
        assertFalse(0 in brain.chunks.map { it.chapter })
    }

    @Test
    fun aReadBookIsFinishedWithNamesMentionsAndTheCastList() = runTest {
        val engine = engine(CountingBrain())
        engine.run({ null }, MutableStateFlow(true))
        val saved = assertNotNull(engine.saved.value)
        assertTrue(saved.finished)
        assertTrue(engine.progress.value.done)
        assertEquals(1f, engine.progress.value.fraction)
        val names = saved.names.map { it.name }
        assertTrue("Mara" in names && "Tobin" in names && "Kesh" in names && "Captain Orrin" in names)
        assertEquals(XRayKind.PERSON, saved.names.first { it.name == "Mara" }.kind)
        assertEquals("the guide's daughter.", saved.fromBook.first { it.name == "Mara" }.text)
        // Every Mara in all three chapters, even those read before she was known.
        val mara = saved.names.indexOfFirst { it.name == "Mara" }
        assertEquals(30 * 2 * 3, saved.mentions.count { it.name == mara })
    }

    @Test
    fun readingStopsWhenCancelledAndCarriesOnWhereItStopped() = runTest {
        val first = CountingBrain(stopAfter = 2)
        val job = launch { engine(first).run({ null }, MutableStateFlow(true)) }
        testScheduler.advanceUntilIdle()
        job.cancel()
        job.join()
        assertEquals(2, first.chunks.size)

        val second = CountingBrain()
        val engine = engine(second)
        engine.run({ null }, MutableStateFlow(true))
        assertTrue(engine.saved.value?.finished == true)
        val again = second.chunks.map { it.chapter to it.index }.toSet()
        // The two chunks already read aren't read again.
        first.chunks.forEach { assertFalse((it.chapter to it.index) in again) }
    }

    @Test
    fun aFinishedBookIsNotReadAgain() = runTest {
        engine(CountingBrain()).run({ null }, MutableStateFlow(true))
        val again = CountingBrain()
        val engine = engine(again)
        engine.run({ null }, MutableStateFlow(true))
        assertTrue(again.chunks.isEmpty())
        assertTrue(engine.progress.value.done)
    }

    @Test
    fun anotherBrainStartsOverButKeepsTheReadersNotes() = runTest {
        val engine = engine(CountingBrain())
        engine.run({ null }, MutableStateFlow(true))
        engine.setNote("Mara", "Brave")
        val other = CountingBrain(id = "other")
        val next = engine(other)
        next.run({ null }, MutableStateFlow(true))
        assertTrue(other.chunks.isNotEmpty())
        assertEquals("Brave", next.saved.value?.yourNotes?.get("Mara"))
    }

    @Test
    fun nothingIsReadWhileTheAppIsInTheBackground() = runTest {
        val brain = CountingBrain()
        val foreground = MutableStateFlow(false)
        val job = launch { engine(brain).run({ null }, foreground) }
        testScheduler.advanceUntilIdle()
        assertTrue(brain.chunks.isEmpty())
        foreground.value = true
        job.join()
        assertTrue(brain.chunks.isNotEmpty())
    }

    @Test
    fun aModelOutOfItsAllowanceStopsTheReadingUntilTheBookOpensAgain() = runTest {
        val first = PausingBrain(pauseAt = 2, reason = XRayModelError.QUOTA)
        val engine = engine(first)
        engine.run({ null }, MutableStateFlow(true))
        assertEquals(2, first.chunks.size)
        assertFalse(engine.saved.value?.finished == true)
        assertFalse(engine.progress.value.reading)
        assertFalse(engine.progress.value.done)

        val second = CountingBrain()
        val next = engine(second)
        next.run({ null }, MutableStateFlow(true))
        assertTrue(next.saved.value?.finished == true)
        val again = second.chunks.map { it.chapter to it.index }.toSet()
        first.chunks.forEach { assertFalse((it.chapter to it.index) in again) }
    }

    @Test
    fun aModelRefusingTheBackgroundIsAskedAgainAfterAWait() = runTest {
        val waits = mutableListOf<Long>()
        val brain = PausingBrain(pauseAt = 1, reason = XRayModelError.BACKGROUND, pauses = 2)
        val engine = engine(brain) { waits += it }
        engine.run({ null }, MutableStateFlow(true))
        assertTrue(engine.saved.value?.finished == true)
        assertEquals(listOf(5_000L, 10_000L), waits)
        // The piece it stopped at is read once, after the waits.
        val keys = brain.chunks.map { it.chapter to it.index }
        assertEquals(keys.distinct(), keys)
    }

    @Test
    fun aStoredFileNameDoesNotShowTheBook() {
        val name = XRayStore.fileName("server", "book 1")
        assertTrue(name.endsWith(".json"))
        assertFalse("book" in name)
        assertEquals(name, XRayStore.fileName("server", "book 1"))
    }

    @Test
    fun aLongBooksFileIsKeptWhole() = runTest {
        val store = store()
        val mentions = (0 until 20_000).map { i ->
            XRayMention(name = i % 3, chapter = i / 100, chunk = 0, offset = i, page = i / 10, before = "b$i", after = "a$i", sentence = "Mara said \"$i\".")
        }
        val saved = XRaySaved(brain = "plain-1", names = listOf(XRayName("Mara", XRayKind.PERSON)), mentions = mentions, finished = true)
        store.save("s", "b", saved)
        assertEquals(saved, store.load("s", "b"))
    }

    private class CountingBrain(override val id: String = "test", private val stopAfter: Int = Int.MAX_VALUE) : XRayBrain {
        val chunks = mutableListOf<XRayChunk>()
        override val chunkChars = 1_000
        override val summaries = false

        override suspend fun read(chunk: XRayChunk, known: List<XRayKnown>): XRayRead {
            if (chunks.size >= stopAfter) awaitCancellation()
            chunks += chunk
            return XRayRead(XRayNameFinder.find(chunk.text))
        }

        override suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary? = null
    }

    /** Reads like [CountingBrain], but pauses [pauses] times at its [pauseAt]th piece. */
    private class PausingBrain(private val pauseAt: Int, private val reason: XRayModelError, private var pauses: Int = 1) : XRayBrain {
        val chunks = mutableListOf<XRayChunk>()
        override val id = "test"
        override val chunkChars = 1_000
        override val summaries = false

        override suspend fun read(chunk: XRayChunk, known: List<XRayKnown>): XRayRead {
            if (chunks.size == pauseAt && pauses > 0) {
                pauses--
                throw XRayBrainPaused(reason)
            }
            chunks += chunk
            return XRayRead(XRayNameFinder.find(chunk.text))
        }

        override suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary? = null
    }

    private class FakeBook(private val files: Map<String, String>, private val toc: List<Pair<String, String>>) : XRayBookText {
        override suspend fun files(): List<XRayFile> {
            var page = 1
            return files.keys.map { href ->
                XRayFile(href, "application/xhtml+xml", page, 10).also { page += 10 }
            }
        }

        override suspend fun contents(): List<XRayContentsEntry> = toc.map { (title, href) -> XRayContentsEntry(title, href) }

        override suspend fun html(href: String): String? = files[href]
    }
}

