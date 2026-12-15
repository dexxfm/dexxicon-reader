package net.dexxicon.reader.feature.reader.epub

import android.app.Application
import android.content.ComponentName
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.datastore.PlayerPreferencesStore
import net.dexxicon.reader.core.media.PlaybackService
import net.dexxicon.reader.core.media.ReadAloudPlayerHost
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.reader.PublicationStreamer
import net.dexxicon.reader.core.reader.ReaderLocatorStore
import net.dexxicon.reader.core.reader.RemoteBookCache
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudBook
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudController
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positions
import org.readium.r2.shared.util.mediatype.MediaType

/**
 * issue #611 — the one book being read aloud, app-wide. Whoever reads (the open reader, or the car)
 * lends its voice's player here, and the playback service puts it on the media session in the
 * audiobook player's place ([ReadAloudPlayerHost.player]); only one voice reads at a time.
 *
 * The car can also start a book itself ([startFromLibrary]): the book opens with no reader, from
 * its reading position, and the position moves on as it's read.
 */
@Singleton
class ReadAloudSession @Inject internal constructor(
    private val application: Application,
    private val catalogRepository: CatalogRepository,
    private val downloadRepository: DownloadRepository,
    private val streamer: PublicationStreamer,
    private val remoteBookCache: RemoteBookCache,
    private val locatorStore: ReaderLocatorStore,
    private val playerPreferences: PlayerPreferencesStore,
) : ReadAloudPlayerHost {

    private val _player = MutableStateFlow<Player?>(null)
    override val player: StateFlow<Player?> = _player.asStateFlow()

    private var owner: ReadAloudPlayer? = null
    private var carBook: CarBook? = null
    private var service: ListenableFuture<MediaController>? = null

    internal val voices = object : VoiceSession {
        override fun lend(reader: ReadAloudPlayer, voice: Player) = this@ReadAloudSession.lend(reader, voice)
        override fun giveBack(reader: ReadAloudPlayer) = this@ReadAloudSession.giveBack(reader)
    }

    /** [reader] starts reading: its [voice] takes the session, and any other voice stops. */
    private fun lend(reader: ReadAloudPlayer, voice: Player) {
        val previous = owner
        if (previous != null && previous !== reader) {
            owner = null
            previous.stopForSession()
        }
        owner = reader
        _player.value = voice
        keepServiceUp()
    }

    /** [reader] stopped reading; the session goes back to audiobooks. */
    private fun giveBack(reader: ReadAloudPlayer) {
        if (owner !== reader) return
        owner = null
        _player.value = null
        letServiceGo()
        val car = carBook
        if (car != null && car.player === reader) {
            carBook = null
            car.close()
        }
    }

    override fun stop() {
        owner?.stopForSession()
    }

    override suspend fun startFromLibrary(bookKey: String): Boolean {
        val (serverId, bookId) = bookKey.split("::", limit = 2).takeIf { it.size == 2 } ?: return false
        stop()
        val publication = open(serverId, bookId) ?: return false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val positions = runCatching { publication.positions() }.getOrDefault(emptyList())
        val start = locatorStore.initialLocator(serverId, bookId)
        var lastSave = 0L
        val reader = ReadAloudPlayer(
            application = application,
            publication = publication,
            session = voices,
            scope = scope,
            locateHere = { start },
            onSentence = { sentence ->
                // No page turns to save the place here: it's saved as the voice moves on.
                val now = currentTimeMillis()
                if (now - lastSave >= SAVE_EVERY_MS) {
                    lastSave = now
                    val placed = withTotalProgression(sentence, positions)
                    scope.launch { locatorStore.save(serverId, bookId, placed) }
                }
            },
        )
        val controller = ReadAloudController(
            book = ReadAloudBook(
                language = publication.metadata.language?.code,
                chapters = flattenToc(publication),
            ),
            engine = reader.engine,
            scope = scope,
            preferences = playerPreferences.readAloud,
            updatePreferences = playerPreferences::updateReadAloud,
            // No questions in a car: the phone's own voice until it's been answered in the reader.
            canAsk = false,
            now = ::currentTimeMillis,
        )
        reader.controller = controller
        controller.onPositions(positions.map { it.href.toString() })
        carBook = CarBook(reader, controller, publication, scope)
        controller.startHere()
        // Answer once the voice has taken the session (or hasn't managed to).
        val lent = withTimeoutOrNull(START_TIMEOUT_MS) {
            while (owner !== reader) delay(50)
            true
        } == true
        if (!lent) {
            Logger.w("ReadAloud", "The car's book couldn't be read aloud")
            carBook?.takeIf { it.player === reader }?.let {
                carBook = null
                it.close()
            }
        }
        return lent
    }

    /** The book from its downloaded copy, else from its server. */
    private suspend fun open(serverId: String, bookId: String): Publication? {
        downloadRepository.localFile(serverId, bookId)?.let { path ->
            val download = downloadRepository.get(serverId, bookId)
            if (download == null || download.format == ContentFormat.EPUB) {
                return (streamer.open(File(path), MediaType.EPUB) as? Outcome.Success)?.value
            }
        }
        val detail = (catalogRepository.detail(serverId, bookId) as? Outcome.Success)?.value ?: return null
        val acquisition = detail.acquisitions.firstOrNull { it.format == ContentFormat.EPUB } ?: return null
        val opened = if (acquisition.relation == AcquisitionRelation.OPEN_ACCESS) {
            val file = runCatching { remoteBookCache.fetch(acquisition.href, "epub") }.getOrNull() ?: return null
            streamer.open(file, MediaType.EPUB)
        } else {
            streamer.open(acquisition.href, MediaType.EPUB)
        }
        return (opened as? Outcome.Success)?.value
    }

    /** Holds a connection to the playback service, so it's running to show the voice's controls. */
    private fun keepServiceUp() {
        if (service != null) return
        val token = SessionToken(application, ComponentName(application, PlaybackService::class.java))
        service = MediaController.Builder(application, token).buildAsync()
    }

    private fun letServiceGo() {
        val future = service ?: return
        service = null
        future.addListener({ runCatching { future.get().release() } }, MoreExecutors.directExecutor())
    }

    private class CarBook(
        val player: ReadAloudPlayer,
        val controller: ReadAloudController,
        val publication: Publication,
        val scope: CoroutineScope,
    ) {
        fun close() {
            controller.release()
            runCatching { publication.close() }
            scope.cancel()
        }
    }

    private companion object {
        const val SAVE_EVERY_MS = 15_000L
        const val START_TIMEOUT_MS = 20_000L
    }
}

/** The contents, flattened: each entry's file and title, in order. */
internal fun flattenToc(publication: Publication): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    fun walk(links: List<org.readium.r2.shared.publication.Link>) {
        for (link in links) {
            link.title?.takeIf { it.isNotBlank() }?.let { out += link.url().toString() to it }
            walk(link.children)
        }
    }
    walk(publication.tableOfContents)
    return out
}

/**
 * A sentence's place through the whole book, which Readium's sentence locators leave out: from
 * the positions, the sentence's file and how far through it it is.
 */
internal fun withTotalProgression(locator: Locator, positions: List<Locator>): Locator {
    if (locator.locations.totalProgression != null || positions.isEmpty()) return locator
    val href = locator.href.toString().substringBefore('#')
    val first = positions.indexOfFirst { it.href.toString().substringBefore('#') == href }
    if (first < 0) return locator
    val inFile = positions.drop(first).takeWhile { it.href.toString().substringBefore('#') == href }.size
    val here = first + inFile * (locator.locations.progression ?: 0.0)
    return locator.copy(locations = locator.locations.copy(totalProgression = (here / positions.size).coerceIn(0.0, 1.0)))
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class ReadAloudModule {
    @Binds
    abstract fun bindReadAloudPlayerHost(session: ReadAloudSession): ReadAloudPlayerHost
}
