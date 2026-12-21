package net.dexxicon.reader.shared.reader.readalong.ai

import io.ktor.http.Url
import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.shared.appContainer
import net.dexxicon.reader.shared.reader.epub.hrefAndProgressionFromLocatorJson
import net.dexxicon.reader.shared.reader.epub.progressionFromLocatorJson
import net.dexxicon.reader.shared.reader.readalong.ReadAlongAudio
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudPage
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudSwiftPage
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithBytes
import platform.posix.memcpy

/**
 * issue #870, part 2 — Read Along (AI) on iOS. Swift has whisper.cpp ([ReadAlongWhisper]), decodes
 * the audiobook's sound, finds the book's sentences with Readium and marks them on the page; the
 * matching, the schedule, the bar and the saved timings are the same [AiReadAlongController]
 * Android uses. Swift calls these functions (`ReadAlongAiBridgeKt`), as it does read-along's.
 */

/** Swift's whisper.cpp (core/llama's `dx_whisper.h`): the sound goes over as 32-bit floats. */
interface ReadAlongWhisper {
    fun load(path: String): Boolean

    /** [pcm]: 16 kHz mono samples, -1..1, as 32-bit floats; one word a line as "start_ms\tend_ms\tword". */
    fun transcribe(pcm: NSData, languageCode: String?): String?

    fun cancel()

    fun unload()
}

/** Swift hands over whisper.cpp as the app starts. */
fun readAlongAiSetWhisper(whisper: ReadAlongWhisper) {
    ReadAlongAi.setSpeech(SwiftSpeech(whisper))
}

private class SwiftSpeech(private val whisper: ReadAlongWhisper) : ReadAlongSpeech {
    override fun load(path: String): Boolean = whisper.load(path)

    override fun transcribe(pcm: FloatArray, language: String?): String? = whisper.transcribe(pcm.toNSData(), language)

    override fun cancel() = whisper.cancel()

    override fun unload() = whisper.unload()
}

/** One sentence of the book, as Swift finds it with Readium's tokenizer. */
class ReadAlongAiSentenceOut(
    val text: String,
    /** A Readium locator's JSON, with only a little of the text around the sentence. */
    val locatorJson: String,
    val href: String,
    /** How far through its file the sentence starts (0–1). */
    val progression: Double,
)

/** What Swift does for the open book's Read Along (AI). */
class ReadAlongAiSwift(
    /**
     * The sound of audio file [url] (a server's, with [authHeader], or a `file://` one) from
     * [fromSeconds] to [toSeconds], as 16 kHz mono 32-bit floats; null when it can't be read.
     * Answers on any thread.
     */
    val pcm: (url: String, authHeader: String?, fromSeconds: Double, toSeconds: Double, done: (NSData?) -> Unit) -> Unit,
    /** The book's sentences, in order; null when they can't be read. Answers on any thread. */
    val sentences: (done: (List<ReadAlongAiSentenceOut>?) -> Unit) -> Unit,
    /** A player for the audiobook's files, which need [authHeader] (null for files on the phone). */
    val audio: (authHeader: String?) -> ReadAlongAudio,
    /** Marks and follows the sentence being read (a Readium locator's JSON). */
    val page: ReadAloudSwiftPage,
    /** The first element showing on the page, as a locator's JSON; null when unknown. Answers on the main thread. */
    val here: (done: (String?) -> Unit) -> Unit,
)

private class AiSession(val controller: AiReadAlongController, val swift: ReadAlongAiSwift, val readingOrder: List<String>, val scope: CoroutineScope)

private var session: AiSession? = null
private var openScope: CoroutineScope? = null
private val controllerFlow = MutableStateFlow<AiReadAlongController?>(null)
private val offeredFlow = MutableStateFlow(false)

/** The open book's Read Along (AI), for the reader's chrome; null when it has none. */
val readAlongAiController: StateFlow<AiReadAlongController?> = controllerFlow.asStateFlow()

/** Read Along (AI) is in the Listen menu (greyed out while [readAlongAiController] is null: no paired audiobook). */
val readAlongAiOffered: StateFlow<Boolean> = offeredFlow.asStateFlow()

/** whisper.cpp's calls block for a long time: one thread of their own. */
@OptIn(ExperimentalCoroutinesApi::class)
private val whisperThread = Dispatchers.IO.limitedParallelism(1)

/**
 * Sets up Read Along (AI) for the book that just opened: a book whose text flows (Swift doesn't
 * call this for a fixed-layout one) and that has no narration of its own. Offered when it's on in
 * Settings, and set up once the book's paired audiobook is found.
 */
fun readAlongAiOpen(
    serverId: String,
    bookId: String,
    language: String?,
    readingOrder: List<String>,
    identifier: String?,
    swift: ReadAlongAiSwift,
) {
    readAlongAiClose()
    val scope = MainScope()
    openScope = scope
    scope.launch {
        val container = appContainer
        val books = container.readAlongAi
        val engine = ReadAlongAi.speech
        if (engine == null || !books.enabled.first()) return@launch
        val detail = (container.catalogRepository.detail(serverId, bookId) as? Outcome.Success)?.value ?: return@launch
        // A book with its own narration reads along with that.
        if (detail.readAlong != null) return@launch
        offeredFlow.value = true
        val found = try {
            books.audiobookFor(detail)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Couldn't find this book's audiobook: ${e.message}")
            null
        } ?: return@launch
        // Files on the phone play and decode from their file:// address.
        val audiobook = found.copy(tracks = found.tracks.map { it.copy(url = playable(it.url)) })
        val remote = audiobook.tracks.firstOrNull { it.url.startsWith("http") }?.url
        val authHeader = remote?.let { runCatching { container.authHeaderProvider.awaitAuthHeader(Url(it), "GET") }.getOrNull() }
        val key = "$serverId::$bookId"
        val order = readingOrder.map(NarrationPlaylist::normalizeHref)
        val controller = AiReadAlongController(
            bookKey = key,
            bookLanguage = language,
            audiobook = audiobook,
            loadSentences = { sentences(books.store, key, readingOrder, order, identifier, swift) },
            audio = swift.audio(authHeader),
            scope = scope,
            preferences = container.playerPreferences.readAlong,
            updatePreferences = container.playerPreferences::updateReadAlong,
            model = books.model,
            speech = engine,
            pcm = SwiftPcm(audiobook.tracks, swift, authHeader),
            store = books.store,
            worker = whisperThread,
            now = ::currentTimeMillis,
        )
        controller.attachPage(
            ReadAloudPage(
                showSentence = { json, style ->
                    swift.page.show(json?.takeIf { style != ReadAlongSentence.HIDDEN }, style == ReadAlongSentence.UNDERLINED)
                },
                followSentence = { json -> swift.page.follow(json) },
            ),
        )
        session = AiSession(controller, swift, readingOrder, scope)
        controllerFlow.value = controller
    }
}

/** The reader is closing: Read Along (AI) stops and its player goes. */
fun readAlongAiClose() {
    val current = session
    session = null
    controllerFlow.value = null
    offeredFlow.value = false
    current?.controller?.release()
    openScope?.cancel()
    openScope = null
}

/** Listen › Read Along (AI): the audiobook from the page on screen. */
fun readAlongAiStartHere() {
    val current = session ?: return
    current.swift.here { json ->
        if (session !== current) return@here
        current.controller.startHere(json?.let { placeOf(it, current.readingOrder) })
    }
}

/** Whether Read Along (AI) is playing or paused mid-book (the bar is up). */
fun readAlongAiActive(): Boolean = session?.controller?.state?.value?.active == true

// ---- from Swift's player ----

fun readAlongAiProgress(audioIndex: Int, seconds: Double, playing: Boolean, buffering: Boolean) {
    session?.controller?.onAudioProgress(audioIndex, seconds, playing, buffering)
}

fun readAlongAiEnded() {
    session?.controller?.onAudioEnded()
}

fun readAlongAiFailed(message: String) {
    session?.controller?.onAudioError(message)
}

/** For a narration or read aloud starting: Read Along (AI) stops. */
fun readAlongAiStop() {
    session?.controller?.stop()
}

// ---- inside ----

private const val TAG = "ReadAlongAi"

private fun placeOf(locatorJson: String, readingOrder: List<String>): AiPagePlace {
    val (href, progression) = hrefAndProgressionFromLocatorJson(locatorJson)
    val target = href?.let(NarrationPlaylist::normalizeHref)
    val spine = readingOrder.indexOfFirst { NarrationPlaylist.normalizeHref(it) == target }.coerceAtLeast(0)
    return AiPagePlace(spine, progression ?: 0.0, locatorJson, progressionFromLocatorJson(locatorJson))
}

private suspend fun sentences(
    store: ReadAlongTimingsStore,
    key: String,
    readingOrder: List<String>,
    order: List<String>,
    identifier: String?,
    swift: ReadAlongAiSwift,
): List<BookSentence> {
    // "ios1": Readium Swift's sentences, which may differ a little from Readium Kotlin's.
    val signature = "ios1:${readingOrder.size}:${readingOrder.joinToString("|").hashCode()}:${identifier.orEmpty()}"
    store.sentences(key, signature)?.let { return it }
    val out = suspendCancellableCoroutine<List<ReadAlongAiSentenceOut>?> { done -> swift.sentences { done.resume(it) } } ?: return emptyList()
    val spines = HashMap<String, Int>()
    order.forEachIndexed { i, href -> spines.getOrPut(href) { i } }
    val found = out.map {
        BookSentence(it.text, it.locatorJson, spines[NarrationPlaylist.normalizeHref(it.href)] ?: 0, it.progression)
    }
    if (found.isNotEmpty()) store.saveSentences(key, signature, found)
    return found
}

/** A file on the phone as a `file://` address (the player and the decoder want one); others as they are. */
private fun playable(url: String): String =
    if (url.startsWith("/")) NSURL.fileURLWithPath(url).absoluteString ?: url else url

private class SwiftPcm(
    private val tracks: List<AiTrack>,
    private val swift: ReadAlongAiSwift,
    private val authHeader: String?,
) : ReadAlongPcm {
    override suspend fun read(track: Int, fromSeconds: Double, toSeconds: Double): FloatArray? {
        val url = tracks.getOrNull(track)?.url ?: return null
        val header = if (url.startsWith("http")) authHeader else null
        val data = suspendCancellableCoroutine<NSData?> { done ->
            swift.pcm(url, header, fromSeconds, toSeconds) { done.resume(it) }
        } ?: return null
        return data.toFloatArray()
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toFloatArray(): FloatArray {
    val count = (length / 4u).toInt()
    val out = FloatArray(count)
    val source = bytes
    if (count > 0 && source != null) out.usePinned { memcpy(it.addressOf(0), source, (count * 4).toULong()) }
    return out
}

@OptIn(ExperimentalForeignApi::class)
private fun FloatArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { NSData.dataWithBytes(it.addressOf(0), (size * 4).toULong()) }
}
