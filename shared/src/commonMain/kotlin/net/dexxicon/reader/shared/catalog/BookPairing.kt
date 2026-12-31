package net.dexxicon.reader.shared.catalog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.PendingAudiobookStart
import net.dexxicon.reader.core.data.PendingReaderJump
import net.dexxicon.reader.core.data.ReaderJumpTarget
import net.dexxicon.reader.core.data.pairing.AudioPlace
import net.dexxicon.reader.core.data.pairing.NarrationAudio
import net.dexxicon.reader.core.data.pairing.PairLookup
import net.dexxicon.reader.core.data.pairing.PairedTitle
import net.dexxicon.reader.core.data.pairing.PairedTitleKey
import net.dexxicon.reader.core.data.pairing.SwitchOutcome
import net.dexxicon.reader.core.data.pairing.audioPlaceFor
import net.dexxicon.reader.core.data.pairing.audioPositionMsOf
import net.dexxicon.reader.core.data.pairing.bookPlaceFor
import net.dexxicon.reader.core.data.pairing.bookPlaceOf
import net.dexxicon.reader.core.data.pairing.chapterAt
import net.dexxicon.reader.core.data.pairing.listenedPlaceMs
import net.dexxicon.reader.core.data.pairing.searchTitleOf
import net.dexxicon.reader.core.data.pairing.switchOutcome
import net.dexxicon.reader.core.datastore.PairDownload
import net.dexxicon.reader.core.datastore.PairSwitch
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.shared.OnOpenReader
import net.dexxicon.reader.shared.detailForOpening
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.openReader

/**
 * issue #617 — the switch question: the chapter you're on in the one you're leaving, or the
 * other one's own place further on. The answer is kept as the setting (owner, 2026-12-08).
 */
data class PairSwitchQuestion(
    /** True going from the book to its audiobook. */
    val toAudio: Boolean,
    /** What's listened to: "audiobook", or the book's "narration". */
    val audioNoun: String = "audiobook",
    /** "Chapter 3, where you are in the book". */
    val currentLabel: String,
    val currentHint: String,
    /** "Chapter 7, where you stopped listening". */
    val furtherLabel: String,
    val furtherHint: String,
    internal val carry: () -> Unit,
    internal val keep: () -> Unit,
)

/**
 * issue #617 — book details' side of a book and its audiobook: finding the other half, Listen
 * and "Read the book" with the place carried over, pairing by hand, and downloading both.
 * Owned by [BookDetailState]; [load] runs once the page has its book.
 */
class BookPairing(
    private val container: AppContainer,
    private val scope: CoroutineScope,
    /** A one-line notice for the page's snackbar. */
    private val onMessage: (String) -> Unit = {},
) {
    /** What was found; null while looking, and for a book that can't have a pair (a comic). */
    var lookup by mutableStateOf<PairLookup?>(null)
        private set

    /** The paired other half's details (its chapters, length, file). */
    var other by mutableStateOf<BookDetail?>(null)
        private set

    /** Where the other half was left on this device. */
    var otherProgress by mutableStateOf<ReadingProgress?>(null)
        private set

    var question by mutableStateOf<PairSwitchQuestion?>(null)
        private set

    /** "Download both together?" is showing. */
    var askingDownload by mutableStateOf(false)
        private set

    /** The pair sheet's search results; null shows what [lookup] found. */
    var searchResults by mutableStateOf<List<PairedTitle>?>(null)
        private set
    var searching by mutableStateOf(false)
        private set

    private var own by mutableStateOf<BookDetail?>(null)
    private var job: Job? = null
    private var searchJob: Job? = null

    /** Listen opens the narration's audiobook while it loads; a second tap waits for it. */
    private var opening = false

    /**
     * Whether book details shows Listen (decision 4): with a paired audiobook, or with a read-along
     * whose narration can play on its own. The audiobook comes first.
     */
    val canListen: Boolean
        get() = pairedAudiobook != null || own?.let(NarrationAudio::canListen) == true

    /** The audiobook to play from book details: a paired one (it comes before a read-along). */
    val pairedAudiobook: BookDetail?
        get() = other?.takeIf { own?.summary?.format == ContentFormat.EPUB && it.summary.format == ContentFormat.AUDIOBOOK }

    /** The book to read from an audiobook's details. */
    val pairedBook: BookDetail?
        get() = other?.takeIf { own?.summary?.format == ContentFormat.AUDIOBOOK && it.summary.format == ContentFormat.EPUB }

    fun load(detail: BookDetail) {
        own = detail
        val format = detail.summary.format
        job?.cancel()
        if (format != ContentFormat.EPUB && format != ContentFormat.AUDIOBOOK) {
            // issue #932 — the page may have changed from the book's EPUB, whose pair doesn't fit this format.
            lookup = null
            other = null
            otherProgress = null
            return
        }
        val narrated = NarrationAudio.bookIdOf(detail.summary.id)
        if (narrated != null) {
            // A book's narration, playing on its own: its book is the one to read.
            job = scope.launch {
                val book = container.detailForOpening(detail.summary.serverId, narrated).detail ?: return@launch
                lookup = PairLookup(
                    PairedTitle(
                        book.summary.serverId, "", narrated, book.summary.title, book.summary.authorLine,
                        book.summary.coverUrl, ContentFormat.EPUB, null,
                    ),
                    byHand = false,
                    found = emptyList(),
                )
                other = book
                container.progressRepository.observe(book.summary.serverId, narrated).collect { otherProgress = it }
            }
            return
        }
        job = scope.launch {
            val found = runCatching {
                if (format == ContentFormat.EPUB) container.audiobookPairs.audiobookFor(detail)
                else container.audiobookPairs.bookFor(detail)
            }.getOrDefault(PairLookup.None)
            lookup = found
            val paired = found.paired
            if (paired == null) {
                other = null
                otherProgress = null
                return@launch
            }
            other = container.detailForOpening(paired.serverId, paired.bookId).detail
            // Kept up to date: the other half moves on while this page waits underneath.
            container.progressRepository.observe(paired.serverId, paired.bookId).collect { otherProgress = it }
        }
    }

    /** Listen, from a book: its audiobook at the book's chapter, or its own place. */
    fun listen(bookProgress: ReadingProgress?, onOpenReader: OnOpenReader) {
        listen(bookProgress) { audio -> scope.launch { container.openReader(audio, audio.summary.serverId, audio.summary.id, onOpenReader) } }
    }

    fun listen(bookProgress: ReadingProgress?, onOpen: (BookDetail) -> Unit) {
        pairedAudiobook?.let { audio ->
            listenTo(audio, otherProgress, bookProgress, "audiobook", onOpen)
            return
        }
        // decision 4 — no paired audiobook: the book's own narration, without the text.
        val book = own?.takeIf(NarrationAudio::canListen) ?: return
        if (opening) return
        opening = true
        scope.launch {
            val serverId = book.summary.serverId
            val id = NarrationAudio.idOf(book.summary.id)
            // Narration inside the EPUB plays from the kept copy: the audio player can't stream it.
            if (container.narrationAudiobooks.needsDownload(book)) {
                opening = false
                onMessage(NEEDS_DOWNLOAD)
                return@launch
            }
            val narration = container.detailForOpening(serverId, id).detail
            opening = false
            if (narration == null) {
                onMessage("Couldn't load the book's narration")
                return@launch
            }
            listenTo(narration, container.progressRepository.get(serverId, id), bookProgress, "narration", onOpen)
        }
    }

    /** Listen to [audio] (an audiobook, or the book's narration — [noun]) from the book's chapter, or its own place. */
    private fun listenTo(
        audio: BookDetail,
        audioProgress: ReadingProgress?,
        bookProgress: ReadingProgress?,
        noun: String,
        onOpen: (BookDetail) -> Unit,
    ) {
        val info = audio.audio
        val chapters = info?.chapters.orEmpty()
        val duration = info?.durationMs ?: 0L
        val bookPlace = bookPlaceOf(bookProgress?.locator, bookProgress?.percent)
        val carried = audioPlaceFor(bookPlace, chapters, duration)
        // Played to its end, it starts over: the book's chapter is the place to go.
        val ownMs = listenedPlaceMs(audioPositionMsOf(audioProgress?.locator, audioProgress?.percent, duration), duration)
        val open = { onOpen(audio) }
        val carry = {
            if (carried != null) PendingAudiobookStart.set(audio.summary.serverId, audio.summary.id, carried.positionMs)
            open()
        }
        decide(
            carriedMs = carried?.positionMs ?: 0L,
            ownMs = ownMs,
            chapters = chapters,
            carry = carry,
            keep = { open() },
            ask = {
                PairSwitchQuestion(
                    toAudio = true,
                    audioNoun = noun,
                    currentLabel = "${placeName(bookPlace.chapterTitle, carried, chapters)}, where you are in the book",
                    currentHint = carried?.let { "About ${durationLabel(it.positionMs)} into the $noun" } ?: "",
                    furtherLabel = "${audioChapterName(ownMs, chapters)}, where you stopped listening",
                    furtherHint = ownMs?.let { "${durationLabel(it)} into the $noun" } ?: "",
                    carry = carry,
                    keep = { open() },
                )
            },
        )
    }

    /** "Read the book", from an audiobook: the book at the audiobook's chapter, or its own place. */
    fun readBook(audioProgress: ReadingProgress?, audioDetail: BookDetail, onOpenReader: OnOpenReader) {
        val duration = audioDetail.audio?.durationMs ?: 0L
        readBook(audioPositionMsOf(audioProgress?.locator, audioProgress?.percent, duration), audioDetail) { book ->
            scope.launch { container.openReader(book, book.summary.serverId, book.summary.id, onOpenReader) }
        }
    }

    /** [listenedMs]: where the audiobook is (the player's own position, when it's playing). */
    fun readBook(listenedMs: Long?, audioDetail: BookDetail, onOpen: (BookDetail) -> Unit) {
        val book = pairedBook ?: return
        val noun = if (NarrationAudio.isNarration(audioDetail.summary.id)) "narration" else "audiobook"
        val info = audioDetail.audio
        val chapters = info?.chapters.orEmpty()
        val duration = info?.durationMs ?: 0L
        @Suppress("NAME_SHADOWING")
        val listenedMs = listenedMs ?: 0L
        val target = bookPlaceFor(listenedMs, chapters, duration)
        // Both on the audiobook's timeline: the chapter you're on, and where the book was left.
        val carriedMs = chapterAt(chapters, listenedMs)?.let { chapters[it].startMs } ?: listenedMs
        val bookPlace = bookPlaceOf(otherProgress?.locator, otherProgress?.percent)
        val ownMs = audioPlaceFor(bookPlace, chapters, duration)?.positionMs?.takeIf { !bookPlace.isStart }
        val open = { onOpen(book) }
        val carry = {
            if (listenedMs > 0L) {
                PendingReaderJump.set(
                    book.summary.serverId,
                    book.summary.id,
                    ReaderJumpTarget(
                        locatorJson = null,
                        cfi = null,
                        progression = target.fraction,
                        chapterTitle = target.chapterTitle,
                        keepPlace = true,
                    ),
                )
            }
            open()
        }
        decide(
            carriedMs = carriedMs,
            ownMs = ownMs,
            chapters = chapters,
            carry = carry,
            keep = { open() },
            ask = {
                PairSwitchQuestion(
                    toAudio = false,
                    audioNoun = noun,
                    currentLabel = "${target.chapterTitle ?: durationLabel(carriedMs)}, where you are in the $noun",
                    currentHint = target.fraction?.let { "About ${percentLabel(it)} into the book" } ?: "",
                    furtherLabel = "${bookPlace.chapterTitle ?: audioChapterName(ownMs, chapters)}, where you stopped reading",
                    furtherHint = bookPlace.fraction?.let { "${percentLabel(it)} into the book" } ?: "",
                    carry = carry,
                    keep = { open() },
                )
            },
        )
    }

    internal companion object {
        /** Listen, for narration inside a book's EPUB that isn't kept on the device. */
        const val NEEDS_DOWNLOAD = "To listen, download the book with its narration first"
    }

    private fun decide(
        carriedMs: Long,
        ownMs: Long?,
        chapters: List<Chapter>,
        carry: () -> Unit,
        keep: () -> Unit,
        ask: () -> PairSwitchQuestion,
    ) {
        val ownStart = ownMs?.let { ms -> chapterAt(chapters, ms)?.let { chapters[it].startMs } }
        when (switchOutcome(carriedMs, ownMs, ownStart, container.pairingSettings.value.onSwitch)) {
            SwitchOutcome.CARRY -> carry()
            SwitchOutcome.OWN -> keep()
            SwitchOutcome.ASK -> question = ask()
        }
    }

    /** The switch question's answer, kept as the setting. */
    fun answer(current: Boolean) {
        val asked = question ?: return
        question = null
        scope.launch { container.pairingStore.setOnSwitch(if (current) PairSwitch.CURRENT else PairSwitch.FURTHER) }
        if (current) asked.carry() else asked.keep()
    }

    fun dismissQuestion() {
        question = null
    }

    /**
     * Download, for a book with a paired audiobook, or (issue #931) an audiobook with a paired
     * book: both, or only this one, as the setting says; asked the first time ([askingDownload]),
     * and the answer kept.
     */
    fun download(downloadThis: () -> Unit) {
        when (pairDownloadStep(otherToDownload != null, container.pairingSettings.value.download)) {
            PairDownloadStep.THIS_ONE -> downloadThis()
            PairDownloadStep.BOTH -> {
                downloadThis()
                downloadOther()
            }
            PairDownloadStep.ASK -> askingDownload = true
        }
    }

    fun answerDownload(both: Boolean, downloadThis: () -> Unit) {
        askingDownload = false
        scope.launch { container.pairingStore.setDownload(if (both) PairDownload.BOTH else PairDownload.ONE_ONLY) }
        downloadThis()
        if (both) downloadOther()
    }

    fun dismissDownload() {
        askingDownload = false
    }

    /**
     * The other half, when it's a download of its own. A book's narration isn't one: it's kept
     * with its book.
     */
    private val otherToDownload: BookDetail?
        get() = pairedAudiobook ?: pairedBook?.takeUnless { own?.summary?.id?.let(NarrationAudio::isNarration) == true }

    private fun downloadOther() {
        // The audiobook is kept beside it, so a book with narration is kept without its audio.
        val other = otherToDownload?.withoutNarration() ?: return
        // issue #674 — one of several files is kept file by file, like one of a single file.
        if (other.primaryAcquisition == null && other.audio?.tracks.isNullOrEmpty()) return
        scope.launch {
            // Already kept, or on its way: downloading it again would start it over.
            val held = container.downloadRepository.get(other.summary.serverId, other.summary.id)
            if (held == null || held.status == DownloadStatus.FAILED) container.downloadRepository.enqueue(other)
        }
    }

    /** Searches the servers for another audiobook (or book) to pair by hand. */
    fun search(query: String) {
        val detail = own ?: return
        val wanted = if (detail.summary.format == ContentFormat.EPUB) ContentFormat.AUDIOBOOK else ContentFormat.EPUB
        // One still running would put its results back over a cleared or newer search.
        searchJob?.cancel()
        if (query.isBlank()) {
            searchResults = null
            searching = false
            return
        }
        searching = true
        searchJob = scope.launch {
            val found = runCatching { container.audiobookPairs.search(query, wanted, detail) }.getOrDefault(emptyList())
            ensureActive()
            searchResults = found
            searching = false
        }
    }

    /** What the pair sheet's search starts with: the title without its subtitle. */
    val searchStart: String get() = own?.summary?.title?.let(::searchTitleOf).orEmpty()

    /** Pairs this book with [title] by hand; null unpairs it. From an audiobook's page, [title] is the book. */
    fun pairByHand(title: PairedTitle?) {
        val detail = own ?: return
        scope.launch {
            if (detail.summary.format == ContentFormat.EPUB) {
                container.audiobookPairs.pairByHand(PairedTitleKey(detail.summary.serverId, detail.summary.id), title)
            } else {
                val paired = lookup?.paired
                when {
                    title != null -> container.audiobookPairs.pairByHand(
                        PairedTitleKey(title.serverId, title.bookId),
                        PairedTitle(detail.summary.serverId, "", detail.summary.id, "", "", null, ContentFormat.AUDIOBOOK, null),
                    )
                    paired != null -> container.audiobookPairs.pairByHand(PairedTitleKey(paired.serverId, paired.bookId), null)
                }
            }
            searchResults = null
            load(detail)
        }
    }

    /** Back to automatic pairing for this book. */
    fun pairAutomatically() {
        val detail = own ?: return
        val bookKey = if (detail.summary.format == ContentFormat.EPUB) {
            PairedTitleKey(detail.summary.serverId, detail.summary.id)
        } else {
            lookup?.paired?.let { PairedTitleKey(it.serverId, it.bookId) } ?: return
        }
        scope.launch {
            container.audiobookPairs.forgetByHand(bookKey)
            load(detail)
        }
    }

    private fun placeName(chapterTitle: String?, place: AudioPlace?, chapters: List<Chapter>): String =
        chapterTitle ?: place?.chapterIndex?.let { chapters.getOrNull(it)?.title } ?: "The same place"

    private fun audioChapterName(positionMs: Long?, chapters: List<Chapter>): String =
        positionMs?.let { ms -> chapterAt(chapters, ms)?.let { chapters[it].title } ?: durationLabel(ms) } ?: "The start"
}

/** What a tap on "Make available offline" does for a book or an audiobook. */
internal enum class PairDownloadStep { THIS_ONE, BOTH, ASK }

/** issue #931 — the same from either half's page; [paired] is whether there's another half to keep. */
internal fun pairDownloadStep(paired: Boolean, setting: PairDownload): PairDownloadStep = when {
    !paired -> PairDownloadStep.THIS_ONE
    setting == PairDownload.BOTH -> PairDownloadStep.BOTH
    setting == PairDownload.ONE_ONLY -> PairDownloadStep.THIS_ONE
    else -> PairDownloadStep.ASK
}

/** "2 h 10 m", "54 m". */
internal fun durationLabel(ms: Long): String {
    val minutes = ms / 60_000L
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} m" else "$minutes m"
}

private fun percentLabel(fraction: Double): String = "${(fraction * 100).toInt()}%"

/** "8 h 40 m · 27 chapters". */
internal fun audiobookFacts(detail: BookDetail): String =
    listOfNotNull(
        detail.audio?.durationMs?.takeIf { it > 0L }?.let(::durationLabel),
        detail.audio?.chapters?.size?.takeIf { it > 1 }?.let { "$it chapters" },
    ).joinToString(" · ")

/** "Listened to Chapter 3 · the book is at Chapter 7", for the card under Read and Listen. */
internal fun pairedPlacesLine(bookProgress: ReadingProgress?, audio: BookDetail, audioProgress: ReadingProgress?): String? {
    val chapters = audio.audio?.chapters.orEmpty()
    val duration = audio.audio?.durationMs ?: 0L
    val listened = audioPositionMsOf(audioProgress?.locator, audioProgress?.percent, duration)?.takeIf { it > 0L }
        ?.let { ms -> "Listened to " + (chapterAt(chapters, ms)?.let { chapters[it].title } ?: durationLabel(ms)) }
    val place = bookPlaceOf(bookProgress?.locator, bookProgress?.percent)
    val read = place.takeUnless { it.isStart }?.let { p -> "the book is at " + (p.chapterTitle ?: p.fraction?.let(::percentLabel) ?: "the start") }
    return when {
        listened != null && read != null -> "$listened · $read"
        listened != null -> listened
        read != null -> read.replaceFirstChar { it.uppercase() }
        else -> null
    }
}

/** The same line, for an audiobook's page: where its book was read to. */
internal fun pairedBookLine(bookProgress: ReadingProgress?): String? {
    val place = bookPlaceOf(bookProgress?.locator, bookProgress?.percent)
    if (place.isStart) return null
    return "Read to " + (place.chapterTitle ?: place.fraction?.let(::percentLabel) ?: "the start")
}
