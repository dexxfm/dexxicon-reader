package net.dexxicon.reader.shared.reader

import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import net.dexxicon.reader.core.data.PeekBooks
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.keptMerge
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.shared.player.clockTime

/**
 * issue #822 — a place in a book, as the "Track from here?" question names it: a page (an EPUB's
 * page is its reader position, as the footer counts it), a time in an audiobook, or, when the
 * saved place has neither (a percentage synced from a server), how far in.
 */
data class PeekPlace(
    val page: Int? = null,
    val ms: Long? = null,
    val percent: Double? = null,
    val chapter: String? = null,
) {
    /** "page 112", "4:12:09" or "42%". */
    val label: String
        get() = when {
            ms != null -> clockTime(ms)
            page != null -> "page $page"
            else -> "${((percent ?: 0.0) * 100).roundToInt()}%"
        }

    /** "on page 112", "at 4:12:09", "at 42%". */
    val where: String get() = if (ms == null && page != null) "on $label" else "at $label"
}

/** issue #822 — "Track from here?", with the place on screen and the saved one it would replace. */
data class TrackQuestion(val here: PeekPlace, val saved: PeekPlace, val hereProgress: ReadingProgress, val savedProgress: ReadingProgress) {
    val message: String
        get() {
            val savedWhere = if (saved.ms == null && saved.page != null) saved.label else saved.where
            val chapter = saved.chapter?.takeIf { it.isNotBlank() }?.let { ", in $it" }.orEmpty()
            return "You're ${here.where}. Your saved place is $savedWhere$chapter. From now on your place is saved and synced again."
        }
    val trackLabel: String get() = "Track from ${here.label}"
    val backLabel: String get() = "Go back to ${saved.label}"
}

/** issue #822 — the rules behind the reader's Track button. Pure, so they're tested on their own. */
object PeekRules {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Where [progress] is, or null when it holds no place. An audiobook's locator is its time; any
     * other book's is a Readium locator, whose position is the page and whose title the chapter.
     */
    fun placeOf(progress: ReadingProgress?, audiobook: Boolean): PeekPlace? {
        progress ?: return null
        val locator = progress.locator?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
        if (audiobook) {
            val ms = locator?.get("position")?.jsonPrimitive?.longOrNull?.takeIf { it >= 0 }
            return when {
                ms != null -> PeekPlace(ms = ms)
                progress.percent != null -> PeekPlace(percent = progress.percent)
                else -> null
            }
        }
        val locations = locator?.get("locations")?.let { runCatching { it.jsonObject }.getOrNull() }
        val page = locations?.get("position")?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
        val percent = progress.percent ?: locations?.get("totalProgression")?.jsonPrimitive?.doubleOrNull
        val chapter = locator?.get("title")?.jsonPrimitive?.contentOrNull
        return when {
            page != null -> PeekPlace(page = page, percent = percent, chapter = chapter)
            percent != null -> PeekPlace(percent = percent, chapter = chapter)
            else -> null
        }
    }

    /** A book is started once its saved place is past the very start. */
    fun started(saved: ReadingProgress?, audiobook: Boolean): Boolean {
        val place = placeOf(saved, audiobook) ?: return false
        return (place.percent ?: 0.0) > 0.0 || (place.ms ?: 0L) > 0L
    }

    /**
     * What the Track button does: null to track from here at once (a book never started, nothing
     * read while peeking, or still at the saved place), else the question to ask.
     */
    fun question(saved: ReadingProgress?, here: ReadingProgress?, audiobook: Boolean): TrackQuestion? {
        if (saved == null || !started(saved, audiobook)) return null
        val herePlace = placeOf(here, audiobook) ?: return null
        val savedPlace = placeOf(saved, audiobook) ?: return null
        if (herePlace.label == savedPlace.label) return null
        return TrackQuestion(herePlace, savedPlace, here!!, saved)
    }
}

/**
 * issue #822 — Peek in one open reader or the player: whether the book is on Peek, and its Track
 * button. [savedPlace] reads the book's saved place; [save] saves one (the reader's own save path,
 * so a place saved after Track goes where every other one does).
 */
class ReaderPeek(
    val serverId: String,
    val bookId: String,
    private val audiobook: Boolean,
    private val books: PeekBooks,
    private val savedPlace: suspend () -> ReadingProgress?,
    private val save: suspend (ReadingProgress) -> Unit,
    private val scope: CoroutineScope,
) {
    val peeking: StateFlow<Boolean> = books.observe(serverId, bookId).stateIn(scope, SharingStarted.Eagerly, false)

    private val _question = MutableStateFlow<TrackQuestion?>(null)

    /** "Track from here?", while it's asked. */
    val question: StateFlow<TrackQuestion?> = _question.asStateFlow()

    /**
     * The Track side of the switch. [here] is the place on screen when the caller knows it better
     * than the last one the reader saved (the player's time); [chapterAt] names a place's chapter
     * when its locator doesn't.
     */
    fun track(here: ReadingProgress? = null, chapterAt: (PeekPlace) -> String? = { null }) {
        scope.launch {
            val kept = books.kept(serverId, bookId)
            val current = if (kept != null && here != null) keptMerge(kept, here) else here ?: kept
            val asked = PeekRules.question(savedPlace(), current, audiobook)
            if (asked == null) {
                trackFrom(current)
            } else {
                _question.value = asked.copy(saved = asked.saved.copy(chapter = asked.saved.chapter ?: chapterAt(asked.saved)))
            }
        }
    }

    /** Track from page N: the book's place is now the one on screen. */
    fun trackFromHere() {
        val here = _question.value?.hereProgress
        _question.value = null
        scope.launch { trackFrom(here) }
    }

    /**
     * Go back to page M: the book tracks again from its saved place. Returns that place, for the
     * reader to go to.
     */
    fun goBack(): ReadingProgress? {
        val saved = _question.value?.savedProgress
        _question.value = null
        scope.launch { books.track(serverId, bookId) }
        return saved
    }

    /** Keep peeking: nothing changes. */
    fun keepPeeking() {
        _question.value = null
    }

    companion object {
        /** Peek for [serverId]/[bookId], saving through [progress] (the reader's own repository). */
        fun of(
            serverId: String,
            bookId: String,
            audiobook: Boolean,
            books: PeekBooks,
            progress: ReadingProgressRepository,
            scope: CoroutineScope,
        ) = ReaderPeek(
            serverId = serverId,
            bookId = bookId,
            audiobook = audiobook,
            books = books,
            savedPlace = { progress.get(serverId, bookId) },
            save = { progress.save(it) },
            scope = scope,
        )
    }

    private suspend fun trackFrom(here: ReadingProgress?) {
        val kept = books.track(serverId, bookId)
        val place = when {
            kept != null && here != null -> keptMerge(kept, here)
            else -> here ?: kept
        }
        place?.let { save(it) }
    }
}
