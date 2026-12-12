package net.dexxicon.reader.shared.reader.readalong

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.PendingBookDetail
import net.dexxicon.reader.core.data.PendingReadAlong
import net.dexxicon.reader.core.data.canonicalBookFileUrl
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.serverapi.epub.MediaOverlays
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import net.dexxicon.reader.shared.appContainer

/**
 * issue #495 — read-along on iOS. Swift plays the audio (AVPlayer) and marks the sentence on
 * Readium's page; everything else — the playlist, which sentence is where, the bar, saving the
 * narration position — is the same [ReadAlongController] Android uses. Swift calls these
 * functions (`ReadAlongBridgeKt`), the same convention as the EPUB reader's other bridges.
 */

/** The sentence on the page, for Swift: plain strings, so it needs none of the model types. */
class ReadAlongSwiftPage(
    /** Marks a sentence: its document, its element id, and whether to underline rather than shade. Null [href] clears it. */
    val show: (href: String?, fragment: String?, underline: Boolean) -> Unit,
    /** Turns to a sentence's page unless it's on screen. */
    val follow: (href: String, fragment: String?) -> Unit,
)

/** What the iOS reader's chrome shows while a book with narration is open. */
class ReadAlongSession internal constructor(
    val controller: ReadAlongController,
    val coverUrl: String?,
    val title: String,
    internal val scope: CoroutineScope,
)

private val session = MutableStateFlow<ReadAlongSession?>(null)

/** The open book's narration, for the reader's chrome; null when it has none. */
val readAlongSession: StateFlow<ReadAlongSession?> = session.asStateFlow()

/**
 * Sets up narration for the book being opened, when it has some and [sourceUrl] (what the
 * reader opens: a server URL or a kept copy's `file://`) is the EPUB it belongs to.
 * [onReady] answers on the main thread: whether there is narration, and whether "Read along"
 * asked for it to start once the page shows.
 */
fun readAlongOpen(
    serverId: String,
    bookId: String,
    sourceUrl: String?,
    audio: ReadAlongAudio,
    page: ReadAlongSwiftPage,
    /**
     * issue #529 — reads a text file of the open book by its path from the EPUB's root (answer
     * null when it isn't there), for a book that carries its own narration. The book may still
     * be opening: Swift answers once it has.
     */
    readEntry: (path: String, done: (String?) -> Unit) -> Unit,
    /**
     * The book's contents: chapter titles by document path, to name the narration's chapters.
     * Asked after the book's files are read, so after it has opened.
     */
    labels: () -> Map<String, String>,
    onReady: (available: Boolean, autoStart: Boolean) -> Unit,
) {
    readAlongClose()
    val scope = MainScope()
    scope.launch {
        val autoStart = PendingReadAlong.take(serverId, bookId)
        val container = appContainer
        // issue #707 — the answer the book was opened with, when there was one.
        val detail = PendingBookDetail.take(serverId, bookId)?.detail
            ?: (container.catalogRepository.detail(serverId, bookId) as? Outcome.Success)?.value
        val info = detail?.readAlong
        val source = if (sourceUrl?.startsWith("file:") == true) {
            container.downloadRepository.get(serverId, bookId)?.sourceUrl
        } else {
            sourceUrl
        }
        if (info == null || canonicalBookFileUrl(source) != info.href) {
            onReady(false, false)
            scope.cancel()
            return@launch
        }
        val repository = container.readAlongRepository
        val playlist = if (info.embedded) {
            MediaOverlays.playlist(
                read = { path -> suspendCancellableCoroutine { done -> readEntry(path) { done.resume(it) } } },
                labels = { labels() },
            )
        } else {
            repository.playlist(serverId, bookId, info.fileId)
        }
        val urls = if (info.embedded) {
            playlist?.audioHrefs?.map(::embeddedAudioUrl)
        } else {
            playlist?.audioHrefs?.map { repository.audioUrl(serverId, bookId, info.fileId, it) }
        }
        if (playlist == null || urls == null || urls.any { it == null }) {
            onReady(false, false)
            scope.cancel()
            return@launch
        }
        val controller = ReadAlongController(
            playlist = playlist,
            audioUrls = urls.filterNotNull(),
            audio = audio,
            page = ReadAlongPage(
                showSentence = { clip, style ->
                    if (clip == null || style == ReadAlongSentence.HIDDEN) {
                        page.show(null, null, false)
                    } else {
                        page.show(clip.textHref, clip.fragment, style == ReadAlongSentence.UNDERLINED)
                    }
                },
                followSentence = { clip -> page.follow(clip.textHref, clip.fragment) },
            ),
            scope = scope,
            preferences = container.playerPreferences.readAlong,
            updatePreferences = container.playerPreferences::updateReadAlong,
            // A book's own narration keeps its place through the text position, which follows it.
            save = { position, clip ->
                if (!info.embedded) repository.saveNarration(serverId, info.fileId, position, clip)
            },
            now = ::currentTimeMillis,
        )
        session.value = ReadAlongSession(controller, detail.summary.coverUrl, detail.summary.title, scope)
        onReady(true, autoStart)
    }
}

/**
 * issue #529 — the player's address for audio file [path] inside the open book: Swift copies it
 * out of the EPUB when narration reaches it (`epub-audio://book/` + the path, escaped).
 */
internal fun embeddedAudioUrl(path: String): String =
    "$EMBEDDED_AUDIO_SCHEME://book/" + path.split('/').joinToString("/") { segment ->
        buildString {
            for (byte in segment.encodeToByteArray()) {
                val c = byte.toInt() and 0xFF
                val ch = c.toChar()
                if (c < 0x80 && (ch.isLetterOrDigit() || ch in "-._~")) append(ch) else {
                    append('%')
                    append("0123456789ABCDEF"[c shr 4])
                    append("0123456789ABCDEF"[c and 0xF])
                }
            }
        }
    }

/** For Swift: the scheme of [embeddedAudioUrl]'s addresses. */
const val EMBEDDED_AUDIO_SCHEME = "epub-audio"

/** The reader is closing: narration stops and the audio player goes. */
fun readAlongClose() {
    val current = session.value ?: return
    session.value = null
    current.controller.release()
    current.scope.cancel()
}

/** AVPlayer's periodic report: which audio file, where in it, and whether it's playing. */
fun readAlongProgress(audioIndex: Int, seconds: Double, playing: Boolean, buffering: Boolean) {
    session.value?.controller?.onAudioProgress(audioIndex, seconds, playing, buffering)
}

fun readAlongEnded() {
    session.value?.controller?.onAudioEnded()
}

fun readAlongFailed(message: String) {
    session.value?.controller?.onAudioError(message)
}

/** Which reading-order item (by its href, in order) holds [href]; -1 for none. */
fun readAlongDocumentIndex(href: String, readingOrder: List<String>): Int {
    val target = NarrationPlaylist.normalizeHref(href)
    return readingOrder.indexOfFirst { NarrationPlaylist.normalizeHref(it) == target }
}

/** The script that finds the first narrated sentence on screen in document [href]; null when it has none. */
fun readAlongFirstVisibleScript(href: String): String? {
    val ids = session.value?.controller?.playlist?.fragmentsIn(href)?.takeIf { it.isNotEmpty() } ?: return null
    return ReadAlongScripts.firstVisible(ids)
}

/** The script that finds the sentence a selection in document [href] starts in; null when it has none. */
fun readAlongSelectionScript(href: String): String? {
    val ids = session.value?.controller?.playlist?.fragmentsIn(href)?.takeIf { it.isNotEmpty() } ?: return null
    return ReadAlongScripts.atSelection(ids)
}

/** The script that says whether element [id] shows on screen. */
fun readAlongVisibleScript(id: String): String = ReadAlongScripts.isVisible(id)

/** Whether a [readAlongVisibleScript] answer says yes. */
fun readAlongIsTrue(raw: String?): Boolean = ReadAlongScripts.isTrue(raw)

/** "Read from here": plays from sentence [fragment] of document [href]. */
fun readAlongPlayFrom(href: String, fragment: String?) {
    session.value?.controller?.playFrom(href, ReadAlongScripts.result(fragment))
}

/**
 * "Read along" from the page on screen: [visibleId] (a [readAlongFirstVisibleScript] answer)
 * in document [href], or, on a page with no narration, the next document in [readingOrder]
 * that has some.
 */
fun readAlongStartHere(href: String, visibleId: String?, readingOrder: List<String>) {
    val controller = session.value?.controller ?: return
    val playlist = controller.playlist
    if (playlist.fragmentsIn(href).isNotEmpty()) {
        controller.playFrom(href, ReadAlongScripts.result(visibleId))
        return
    }
    val from = readAlongDocumentIndex(href, readingOrder).coerceAtLeast(0)
    val next = readingOrder.drop(from).firstNotNullOfOrNull { playlist.clipFor(it) }
    controller.playFrom(next ?: 0)
}

/** Whether narration is playing or paused mid-book (the bar is up). */
fun readAlongActive(): Boolean = session.value?.controller?.state?.value?.active == true
