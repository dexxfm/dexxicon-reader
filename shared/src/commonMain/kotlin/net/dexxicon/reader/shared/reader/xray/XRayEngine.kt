package net.dexxicon.reader.shared.reader.xray

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.currentTimeMillis

/** How far X-Ray has read: [pageReady] once the reader's page is done, [done] once the whole book is. */
data class XRayProgress(
    val reading: Boolean = false,
    val fraction: Float = 0f,
    val pageReady: Boolean = false,
    val done: Boolean = false,
) {
    val percent: Int get() = (fraction * 100).toInt().coerceIn(0, 100)
}

/**
 * issue #811 — reads a book for X-Ray: the reader's page first, then the rest of the book in order,
 * one chunk at a time through the [brain]. Everything found is kept with the book ([XRayStore]),
 * so reading carries on where it stopped the next time, and a book read once is instant after.
 *
 * [run] reads while its coroutine lives (the reader cancels it when the book closes or X-Ray goes
 * off) and only while [foreground] says the app is on screen.
 */
class XRayEngine(
    private val brain: XRayBrain,
    private val text: XRayBookText,
    private val store: XRayStore,
    private val serverId: String,
    private val bookId: String,
    private val work: CoroutineDispatcher = Dispatchers.Default,
    private val now: () -> Long = ::currentTimeMillis,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val _saved = MutableStateFlow<XRaySaved?>(null)

    /** What's known so far; null until [load]. */
    val saved: StateFlow<XRaySaved?> = _saved.asStateFlow()

    private val _book = MutableStateFlow<XRayBook?>(null)
    val book: StateFlow<XRayBook?> = _book.asStateFlow()

    private val _progress = MutableStateFlow(XRayProgress())
    val progress: StateFlow<XRayProgress> = _progress.asStateFlow()

    private val loading = Mutex()
    private val texts = LinkedHashMap<Int, String>()
    private val ranges = mutableMapOf<Int, List<IntRange>>()
    private var lastSave = 0L

    /** Reads the book's files and what was found before, if anything. */
    suspend fun load() {
        loading.withLock {
            if (_book.value != null) return
            val book = XRayBook(text.files(), text.contents())
            val saved = store.load(serverId, bookId)
            _book.value = book
            _saved.value = saved
            if (saved != null && fits(saved, book)) _progress.value = progressOf(saved, book, null)
        }
    }

    /** Reads until the whole book is done, or the coroutine is cancelled. [place] is where the reader is now. */
    suspend fun run(place: () -> XRayPlace?, foreground: StateFlow<Boolean>) {
        load()
        val book = _book.value ?: return
        var s = _saved.value?.takeIf { fits(it, book) }
            ?: XRaySaved(brain = brain.id, chunkChars = brain.chunkChars, book = book.signature, yourNotes = _saved.value?.yourNotes.orEmpty())
        if (s.finished) {
            _saved.value = s
            _progress.value = XRayProgress(reading = false, fraction = 1f, pageReady = true, done = true)
            return
        }
        _progress.update { it.copy(reading = true) }
        try {
            if (!s.sectionsScanned) s = scanSections(s, book)
            publish(s, book, place())
            var backgroundWaits = 0
            while (true) {
                foreground.first { it }
                val here = place()
                val target = placeTarget(s, book, here) ?: nextTarget(s, book)
                if (target == null) break
                s = target.second
                val (file, k) = target.first
                val chapter = textOf(file)
                val range = chapter?.let { rangesOf(file, it).getOrNull(k) }
                if (chapter == null || range == null) {
                    // Gone since it was counted: nothing to read there.
                    s = s.copy(done = s.done + XRaySaved.chunkKey(file, k))
                    continue
                }
                val first = book.pageAt(file, range.first, chapter.length)
                val last = book.pageAt(file, range.last, chapter.length)
                XRayScripts.hasCapitals(chapter)?.let { s = s.copy(noCapitals = !it) }
                val known = s.names.map { XRayKnown(it.name, it.kind) }
                val read = try {
                    withContext(work) { brain.read(XRayChunk(file, k, chapter.substring(range.first, range.last + 1), first, last), known) }
                } catch (e: XRayBrainPaused) {
                    if (e.reason != XRayModelError.BACKGROUND) {
                        // Out of the day's allowance, or the AI went away: carried on next time the book opens.
                        Logger.i(TAG, "X-Ray paused: ${e.reason}")
                        publish(s, book, here)
                        save(merged(s))
                        return
                    }
                    // The phone thinks the app isn't in front (a window over it): the same piece again, a little later.
                    wait(minOf(BACKGROUND_WAIT_MS shl minOf(backgroundWaits, 4), MAX_BACKGROUND_WAIT_MS))
                    backgroundWaits++
                    continue
                }
                backgroundWaits = 0
                s = XRayLearning.learn(s, read, first, last)
                s = s.copy(done = s.done + XRaySaved.chunkKey(file, k))
                s = search(s, book, file, k)
                // The file on screen gets the names found since it was read, for its underlines.
                book.fileOf(here?.href.orEmpty())?.let { s = catchUp(s, book, it) }
                publish(s, book, here)
                saveSoon(s)
                yield()
            }
            // Names found late are looked for in the chunks read before they were.
            for (file in s.chunkCounts.keys.sorted()) {
                foreground.first { it }
                s = catchUp(s, book, file)
                yield()
            }
            s = s.copy(finished = true)
            publish(s, book, place())
            save(s)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { save(merged(s)) }
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "X-Ray stopped reading: ${e.message}")
            withContext(NonCancellable) { save(merged(s)) }
        } finally {
            _progress.update { it.copy(reading = false) }
        }
    }

    /** Sets (or with null or blank, clears) the reader's own note on [name], and keeps it. */
    suspend fun setNote(name: String, note: String?) {
        val updated = _saved.updateAndGet { saved ->
            val current = saved ?: XRaySaved()
            val notes = if (note.isNullOrBlank()) current.yourNotes - name else current.yourNotes + (name to note.trim())
            current.copy(yourNotes = notes)
        } ?: return
        save(updated)
    }

    /** Summaries written while the book is open, by name and the notes they were written from. */
    private val summaries = mutableMapOf<Pair<Int, Int>, String>()

    /**
     * issue #852 — what the card can show for [name] at [page] without asking the brain: a summary
     * written earlier from the same notes, or [XRaySummaryProblem.NOT_ENOUGH] when there are no notes
     * to write one from. Null when the brain has to be asked ([summary]), or doesn't write summaries.
     */
    fun summaryNow(name: Int, page: Int): XRaySummary? {
        if (!brain.summaries) return null
        val notes = notesFor(name, page) ?: return XRaySummary.Failed(XRaySummaryProblem.NOT_ENOUGH)
        return summaries[name to notes.size]?.let { XRaySummary.Text(it) }
    }

    /**
     * The brain's summary of [name] from its notes up to [page], or why there isn't one; null when
     * the brain doesn't write summaries. Only a written summary is kept: a failed one is asked for again.
     */
    suspend fun summary(name: Int, page: Int): XRaySummary? {
        if (!brain.summaries) return null
        summaryNow(name, page)?.let { return it }
        val notes = notesFor(name, page) ?: return XRaySummary.Failed(XRaySummaryProblem.NOT_ENOUGH)
        val n = _saved.value?.names?.getOrNull(name) ?: return XRaySummary.Failed(XRaySummaryProblem.NOT_ENOUGH)
        val summary = withContext(work) { brain.summary(n.name, n.kind, notes) }
        if (summary is XRaySummary.Text) summaries[name to notes.size] = summary.text
        return summary
    }

    /** [name]'s notes before [page]; null when there are none (or no such name). */
    private fun notesFor(name: Int, page: Int): List<XRayNote>? {
        val saved = _saved.value ?: return null
        if (saved.names.getOrNull(name) == null) return null
        return XRaySpoilers.notesBefore(saved.notes, name, page, _book.value?.exactPages == true).takeIf { it.isNotEmpty() }
    }

    /**
     * Whether what was found fits this brain and this edition of the book. Another brain reads the
     * book again (a book read without AI is read again once the phone has it), except that a whole
     * book read by the AI is kept when the AI isn't there now (turned off for a while).
     */
    private fun fits(saved: XRaySaved, book: XRayBook): Boolean = XRayBrains.fits(saved, brain, book.signature)

    /** The book's own cast list and glossary: their entries are names, and their files aren't read for names. */
    private suspend fun scanSections(saved: XRaySaved, book: XRayBook): XRaySaved {
        var s = saved
        for (entry in book.contents) {
            val kind = XRayCastList.sectionKind(entry.title) ?: continue
            val file = book.fileOf(entry.href) ?: continue
            if (file in s.sections) continue
            val html = text.html(book.files[file].href) ?: continue
            // A PDF's pages: read for their page starts, so an entry's page is exact.
            textOf(file)
            val plain = withContext(work) { XRayHtml.text(html) }
            val parsed = withContext(work) { XRayCastList.entries(XRayHtml.blocks(html), kind) }
            // One or two lines that look like entries aren't a list.
            if (parsed.size < MIN_ENTRIES) continue
            val names = s.names.toMutableList()
            val entries = parsed.map { (block, pair) ->
                val (name, description) = pair
                val at = plain.indexOf(name, block.offset).takeIf { it >= 0 && it - block.offset < 8 } ?: block.offset
                if (names.none { it.name == name }) {
                    names += XRayName(name, kind, caseless = !name.first().isUpperCase())
                }
                XRayBookEntry(
                    name = name,
                    text = description,
                    section = entry.title.trim(),
                    chapter = file,
                    offset = at,
                    page = book.pageAt(file, at, plain.length),
                    before = plain.substring(maxOf(0, at - XRayMentions.CONTEXT), at),
                    after = plain.substring(minOf(plain.length, at + name.length), minOf(plain.length, at + name.length + XRayMentions.CONTEXT)),
                    kind = kind,
                )
            }
            s = s.copy(
                names = names,
                fromBook = s.fromBook + entries,
                sections = s.sections + file,
                lengths = s.lengths + (file to plain.length),
                chunkCounts = s.chunkCounts + (file to 0),
            )
        }
        return s.copy(sectionsScanned = true)
    }

    /** The chunk the reader's page is in, when it hasn't been read yet. */
    private suspend fun placeTarget(s: XRaySaved, book: XRayBook, place: XRayPlace?): Pair<Pair<Int, Int>, XRaySaved>? {
        val file = place?.let { book.fileOf(it.href) } ?: return null
        if (file in s.sections || !readable(book, file)) return null
        val chapter = textOf(file) ?: return null
        val list = rangesOf(file, chapter)
        if (list.isEmpty()) return null
        val k = XRayChunks.at(list, offsetOf(book, file, place, chapter.length))
        if (XRaySaved.chunkKey(file, k) in s.done) return null
        return (file to k) to counted(s, file, chapter, list)
    }

    /** The first chunk not read yet, in book order. */
    private suspend fun nextTarget(s: XRaySaved, book: XRayBook): Pair<Pair<Int, Int>, XRaySaved>? {
        var out = s
        for (file in book.files.indices) {
            if (file in out.sections || !readable(book, file)) continue
            val count = out.chunkCounts[file] ?: run {
                val chapter = textOf(file)
                val list = chapter?.let { rangesOf(file, it) }.orEmpty()
                out = counted(out, file, chapter.orEmpty(), list)
                list.size
            }
            for (k in 0 until count) {
                if (XRaySaved.chunkKey(file, k) !in out.done) return (file to k) to out
            }
        }
        return null
    }

    private fun counted(s: XRaySaved, file: Int, chapter: String, list: List<IntRange>): XRaySaved =
        if (s.chunkCounts[file] == list.size && s.lengths[file] == chapter.length) s
        else s.copy(chunkCounts = s.chunkCounts + (file to list.size), lengths = s.lengths + (file to chapter.length))

    private fun readable(book: XRayBook, file: Int): Boolean {
        val type = book.files.getOrNull(file)?.type?.lowercase() ?: return false
        return "html" in type || "xml" in type || "pdf" in type || type.isEmpty()
    }

    /** Where the reader's page is in [file]'s text: where the page starts, when pages are known exactly. */
    private fun offsetOf(book: XRayBook, file: Int, place: XRayPlace, length: Int): Int =
        book.offsetOfPage(file, place.page) ?: (place.progression.coerceIn(0.0, 1.0) * length).toInt()

    /** [s] with the mentions of every name in chunk [k] of [file] found again. */
    private suspend fun search(s: XRaySaved, book: XRayBook, file: Int, k: Int): XRaySaved {
        val chapter = textOf(file) ?: return s
        val range = rangesOf(file, chapter).getOrNull(k) ?: return s
        val found = withContext(work) { XRayMentions.find(chapter, range, s.names, book, file, k) }
        return s.copy(
            mentions = s.mentions.filterNot { it.chapter == file && it.chunk == k } + found,
            searched = s.searched + (XRaySaved.chunkKey(file, k) to s.names.size),
        )
    }

    /** [s] with the chunks of [file] read before names were found looked at again for them. */
    private suspend fun catchUp(s: XRaySaved, book: XRayBook, file: Int): XRaySaved {
        var out = s
        val count = out.chunkCounts[file] ?: return out
        for (k in 0 until count) {
            val key = XRaySaved.chunkKey(file, k)
            if (key in out.done && (out.searched[key] ?: 0) < out.names.size) out = search(out, book, file, k)
        }
        return out
    }

    private suspend fun textOf(file: Int): String? {
        texts[file]?.let { return it }
        val book = _book.value ?: return null
        val href = book.files.getOrNull(file)?.href ?: return null
        // Part 4: a PDF's pages come as text, with where each page starts.
        val pages = text.pages(href)
        val plain = if (pages != null) {
            book.setPageStarts(file, pages.starts)
            pages.text
        } else {
            val html = text.html(href) ?: return null
            withContext(work) { XRayHtml.text(html) }
        }
        texts[file] = plain
        while (texts.size > CACHED_FILES) texts.remove(texts.keys.first())
        return plain
    }

    private fun rangesOf(file: Int, chapter: String): List<IntRange> =
        ranges.getOrPut(file) { XRayChunks.split(chapter, brain.chunkChars) }

    private fun merged(s: XRaySaved): XRaySaved = s.copy(yourNotes = _saved.value?.yourNotes ?: s.yourNotes)

    private fun publish(s: XRaySaved, book: XRayBook, place: XRayPlace?) {
        _saved.value = merged(s)
        _progress.value = progressOf(s, book, place).copy(reading = !s.finished)
    }

    /** How far through the book, by pages: a file counts in proportion to its chunks read. */
    private fun progressOf(s: XRaySaved, book: XRayBook, place: XRayPlace?): XRayProgress {
        if (s.finished) return XRayProgress(fraction = 1f, pageReady = true, done = true)
        var total = 0.0
        var done = 0.0
        book.files.forEachIndexed { file, f ->
            if (file in s.sections || !readable(book, file)) return@forEachIndexed
            val weight = maxOf(1, f.pages).toDouble()
            total += weight
            val count = s.chunkCounts[file] ?: return@forEachIndexed
            done += if (count == 0) weight else weight * (0 until count).count { XRaySaved.chunkKey(file, it) in s.done } / count
        }
        return XRayProgress(fraction = if (total > 0) (done / total).toFloat() else 1f, pageReady = pageReady(s, book, place))
    }

    private fun pageReady(s: XRaySaved, book: XRayBook, place: XRayPlace?): Boolean {
        val file = place?.let { book.fileOf(it.href) } ?: return true
        if (file in s.sections) return true
        val list = ranges[file] ?: return false
        val length = s.lengths[file] ?: return false
        return list.isEmpty() || XRaySaved.chunkKey(file, XRayChunks.at(list, offsetOf(book, file, place, length))) in s.done
    }

    private suspend fun saveSoon(s: XRaySaved) {
        val time = now()
        if (time - lastSave < SAVE_EVERY_MS) return
        save(merged(s))
    }

    private suspend fun save(s: XRaySaved) {
        lastSave = now()
        store.save(serverId, bookId, s)
    }

    private companion object {
        const val TAG = "XRay"
        const val MIN_ENTRIES = 3
        const val CACHED_FILES = 4
        const val SAVE_EVERY_MS = 3_000L
        const val BACKGROUND_WAIT_MS = 5_000L
        const val MAX_BACKGROUND_WAIT_MS = 60_000L
    }
}
