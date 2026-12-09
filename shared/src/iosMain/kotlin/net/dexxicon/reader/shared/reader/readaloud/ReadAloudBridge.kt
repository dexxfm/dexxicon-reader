package net.dexxicon.reader.shared.reader.readaloud

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.shared.appContainer

/**
 * issue #611 — read aloud on iOS. Swift speaks the book (Readium's `PublicationSpeechSynthesizer`,
 * the phone's voices) and marks the sentence on the page; the bar, the time left, the options,
 * the voice picks and the sleep timer are the same [ReadAloudController] Android uses. Swift calls
 * these functions (`ReadAloudBridgeKt`), as it does read-along's.
 */

/** The sentence on the page, for Swift: a Readium locator's JSON. */
class ReadAloudSwiftPage(
    /** Marks a sentence, shaded or underlined; null clears it. */
    val show: (locatorJson: String?, underline: Boolean) -> Unit,
    /** Turns to a sentence's page. */
    val follow: (locatorJson: String) -> Unit,
)

/** What the reader's chrome (or the car) shows while a book can be read aloud. */
class ReadAloudIosSession internal constructor(
    val controller: ReadAloudController,
    val serverId: String,
    val bookId: String,
    val coverUrl: String?,
    val title: String,
    /** Opened by the reader (its bar shows there); false for the car's. */
    val inReader: Boolean,
    internal val scope: CoroutineScope,
)

private val session = MutableStateFlow<ReadAloudIosSession?>(null)
private val finished = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
private val pending = MutableStateFlow<PendingListen?>(null)

/** The book that can be read aloud, for the reader's chrome; null when none is open. */
val readAloudSession: StateFlow<ReadAloudIosSession?> = session.asStateFlow()

/** The end of the book was read aloud in the reader: on to the end-of-book page. */
val readAloudFinished: SharedFlow<Unit> = finished.asSharedFlow()

/** "Read from here" in a narrated book, waiting for "Read along" or "Read aloud". */
val readAloudPendingListen: StateFlow<PendingListen?> = pending.asStateFlow()

/**
 * Sets up read aloud for the book being opened, with Swift's [engine]. [page] is the reader's
 * page; the car has none ([inReader] false), and then the place is saved as the voice moves on.
 * [onState] tells Swift what the lock screen shows: whether a book is being read (or paused
 * mid-book), whether it's playing, and the chapter.
 */
fun readAloudOpen(
    serverId: String,
    bookId: String,
    title: String,
    language: String?,
    chapterHrefs: List<String>,
    chapterTitles: List<String>,
    engine: ReadAloudEngine,
    page: ReadAloudSwiftPage?,
    inReader: Boolean,
    onState: (active: Boolean, playing: Boolean, chapter: String?) -> Unit,
) {
    readAloudClose()
    val scope = MainScope()
    val container = appContainer
    val controller = ReadAloudController(
        book = ReadAloudBook(language = language, chapters = chapterHrefs.zip(chapterTitles)),
        engine = engine,
        scope = scope,
        preferences = container.playerPreferences.readAloud,
        updatePreferences = container.playerPreferences::updateReadAloud,
        onFinished = { if (inReader) finished.tryEmit(Unit) },
        now = ::currentTimeMillis,
    )
    if (page != null) {
        controller.attachPage(
            ReadAloudPage(
                showSentence = { json, style ->
                    page.show(json?.takeIf { style != ReadAlongSentence.HIDDEN }, style == ReadAlongSentence.UNDERLINED)
                },
                followSentence = { json -> page.follow(json) },
            ),
        )
    }
    val opened = ReadAloudIosSession(controller, serverId, bookId, null, title, inReader, scope)
    session.value = opened
    scope.launch {
        controller.state
            .map { Triple(it.active, it.playing, it.chapter) }
            .distinctUntilChanged()
            .collect { (active, playing, chapter) -> onState(active, playing, chapter) }
    }
    scope.launch {
        val progress = container.progressRepository.get(serverId, bookId)
        val cover = progress?.coverUrl
        if (cover != null && session.value === opened) {
            session.value = ReadAloudIosSession(controller, serverId, bookId, cover, title.ifBlank { progress.title.orEmpty() }, inReader, scope)
        }
    }
}

/** The reader is closing (or the car stops): reading aloud stops. */
fun readAloudClose() {
    val current = session.value ?: return
    session.value = null
    pending.value = null
    current.controller.release()
    current.scope.cancel()
}

/** The car's book: closes only that one, not one the reader has open. */
fun readAloudCloseCar() {
    if (session.value?.inReader == false) readAloudClose()
}

/** Whether the open book is being read aloud, playing or paused mid-book (the bar is up). */
fun readAloudActive(): Boolean = session.value?.controller?.state?.value?.active == true

// ---- from Swift's voice ----

fun readAloudVoices(voices: List<ReadAloudVoice>) {
    session.value?.controller?.onVoices(voices)
}

fun readAloudPositions(hrefs: List<String>) {
    session.value?.controller?.onPositions(hrefs)
}

private var lastSave = 0L

/** The voice reached the sentence at [locatorJson]; [progression] is through its file, negative when unknown. */
fun readAloudUtterance(locatorJson: String, href: String, progression: Double) {
    val current = session.value ?: return
    current.controller.onUtterance(locatorJson, href, progression.takeIf { it >= 0.0 })
    // The car has no page turns to save the place: it's saved as the voice moves on.
    if (!current.inReader) {
        val now = currentTimeMillis()
        if (now - lastSave < SAVE_EVERY_MS) return
        lastSave = now
        val percent = current.controller.state.value.progress.toDouble()
        current.scope.launch {
            appContainer.progressRepository.save(
                ReadingProgress(
                    serverId = current.serverId,
                    bookId = current.bookId,
                    percent = percent,
                    locator = ReadAloudScripts.withTotalProgression(locatorJson, percent),
                    format = ContentFormat.EPUB,
                ),
            )
        }
    }
}

private const val SAVE_EVERY_MS = 15_000L

fun readAloudPlayback(playing: Boolean) {
    session.value?.controller?.onPlayback(playing = playing, loading = false)
}

fun readAloudEnded() {
    session.value?.controller?.onEnded()
}

fun readAloudFailed(message: String) {
    session.value?.controller?.onError(message)
}

// ---- from the reader, the lock screen and the car ----

fun readAloudStartHere() {
    session.value?.controller?.startHere()
}

fun readAloudStartAt(locatorJson: String) {
    session.value?.controller?.startAt(locatorJson)
}

fun readAloudTogglePlay() {
    session.value?.controller?.togglePlay()
}

fun readAloudPlay() {
    session.value?.controller?.play()
}

fun readAloudPause() {
    session.value?.controller?.pause()
}

fun readAloudNext() {
    session.value?.controller?.next()
}

fun readAloudPrevious() {
    session.value?.controller?.previous()
}

/** An audiobook is starting (or the notification said stop): reading aloud stops. */
fun readAloudStop() {
    session.value?.controller?.stop()
}

/** "Read from here" with the selected paragraph added to the selection's locator. */
fun readAloudSelectionLocator(locatorJson: String, cssSelector: String?): String =
    ReadAloudScripts.withCssSelector(locatorJson, cssSelector)

/** The script that finds the selected paragraph's CSS selector. */
fun readAloudSelectionScript(): String = ReadAloudScripts.SELECTION_BLOCK

/** "Read from here" in a narrated book with neither playing: the reader asks which. */
fun readAloudAsk(readAlong: () -> Unit, readAloud: () -> Unit) {
    pending.value = PendingListen(readAlong, readAloud)
}

fun readAloudAskHandled() {
    pending.value = null
}

/** The reader's "Read along" from the page on screen, for the Listen button's menu; null when closed. */
internal var readAlongHereHook: (() -> Unit)? = null
    private set

fun readAloudSetReadAlongHere(start: (() -> Unit)?) {
    readAlongHereHook = start
}

/** The reader is closing: its book stops being read aloud (the car's carries on). */
fun readAloudCloseReader() {
    if (session.value?.inReader == true) readAloudClose()
}
