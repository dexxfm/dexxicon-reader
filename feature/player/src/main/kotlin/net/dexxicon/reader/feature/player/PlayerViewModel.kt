package net.dexxicon.reader.feature.player

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.di.ApplicationScope
import net.dexxicon.reader.core.common.trace.OpenBookTrace
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.LateServerPlace
import net.dexxicon.reader.core.data.OPEN_SYNC_TIMEOUT_MS
import net.dexxicon.reader.core.data.PendingAudiobookStart
import net.dexxicon.reader.core.data.PendingBookDetail
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.canonicalBookFileUrl
import net.dexxicon.reader.core.data.detailForReader
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.data.downloadedAudiobook
import net.dexxicon.reader.core.data.lateServerPlace
import net.dexxicon.reader.core.data.listeningProgress
import net.dexxicon.reader.core.data.startDownloadedAudiobook
import net.dexxicon.reader.core.datastore.PlayerPreferencesStore
import net.dexxicon.reader.core.media.AudiobookPlayer
import net.dexxicon.reader.core.media.PlayerUiState
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.Audiobook
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.RESUME_CONFLICT_TOLERANCE_MS
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ResumeConflict
import net.dexxicon.reader.core.model.audiobookStartMsFromPercent
import net.dexxicon.reader.feature.player.navigation.PlayerRoute
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import kotlin.math.abs

data class PlayerScreenState(
    val loading: Boolean = true,
    val error: String? = null,
    val resumeConflict: ResumeConflict? = null,
)

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val progressRepository: ReadingProgressRepository,
    private val downloadRepository: DownloadRepository,
    private val playerPreferences: PlayerPreferencesStore,
    val player: AudiobookPlayer,
    @ApplicationScope private val appScope: CoroutineScope,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<PlayerRoute>()

    private val _screen = MutableStateFlow(PlayerScreenState())
    val screen: StateFlow<PlayerScreenState> = _screen.asStateFlow()

    val playback: StateFlow<PlayerUiState> = player.state

    /** False once the screen is closed: a question can't be asked then. */
    private var screenOpen = true

    init {
        viewModelScope.launch { load() }
        // issue #707 — an audiobook counts as open once it plays.
        viewModelScope.launch {
            playback.first { it.isPlaying }
            OpenBookTrace.firstPage()
        }
    }

    private suspend fun load() {
        val key = "${route.serverId}::${route.bookId}"
        // issue #617 — opened from its paired book, at the place carried over from it.
        val carried = PendingAudiobookStart.take(route.serverId, route.bookId)
        if (carried != null && player.isLoaded(key)) {
            player.seekAndPlay(carried)
            saveCarried(carried, player.state.value.durationMs)
            _screen.value = _screen.value.copy(loading = false)
            return
        }
        if (player.isLoaded(key)) {
            // issue #216 — this is exactly the scenario the bug lived in: a session already
            // sitting in the background, never re-checked against the server just because
            // the reader screen was reopened. Only worth checking while paused — interrupting
            // audio that's actively playing to ask about a conflict would be its own bug.
            if (!player.state.value.isPlaying) {
                checkForConflictOnAlreadyLoaded()
            }
            _screen.value = _screen.value.copy(loading = false)
            return
        }

        // Prefer a downloaded copy — this is also what makes playback work offline (issue #246).
        val localFile = downloadRepository.localFile(route.serverId, route.bookId)?.let(::File)
        // issue #674 — or a downloaded copy kept as several files.
        val localTracks = downloadRepository.localTracks(route.serverId, route.bookId)
        if (localFile != null || localTracks != null) {
            val fileUrl = localFile?.let { Uri.fromFile(it).toString() }.orEmpty()
            // Not the screen's own scope: the book carries on if the screen is closed meanwhile.
            appScope.launch(Dispatchers.Main.immediate) { playDownloaded(fileUrl, localTracks.orEmpty(), carried) }
            return
        }

        val detail = catalogRepository.detailForReader(route.serverId, route.bookId, downloaded = false)
        if (detail == null) {
            _screen.value = PlayerScreenState(loading = false, error = "Couldn't load this audiobook")
            return
        }
        val acquisition = detail.acquisitions.firstOrNull { it.format == ContentFormat.AUDIOBOOK }
            ?: detail.primaryAcquisition
        if (acquisition == null) {
            _screen.value = PlayerScreenState(loading = false, error = "This book has no audio to play")
            return
        }

        val durationMs = detail.audio?.durationMs ?: 0L
        val audiobook = Audiobook(
            serverId = route.serverId,
            bookId = route.bookId,
            title = detail.summary.title,
            author = detail.summary.authorLine,
            coverUrl = detail.summary.coverUrl,
            streamUrl = acquisition.href,
            durationMs = durationMs,
            narrator = detail.narratorLine.takeIf { it.isNotBlank() },
            chapters = detail.audio?.chapters.orEmpty(),
            tracks = detail.audio?.tracks.orEmpty(),
        )
        saveBook(audiobook, acquisition.href)
        if (carried != null) {
            player.play(audiobook, carried)
            saveCarried(carried, durationMs)
            _screen.value = PlayerScreenState(loading = false)
            return
        }
        val localMs = placeOnDevice(progressRepository.get(route.serverId, route.bookId))
        val serverMs = serverPlace(acquisition.href, durationMs)
        val conflict = conflictBetween(serverMs, localMs, durationMs)
        if (conflict != null) player.prepare(audiobook, localMs) else player.play(audiobook, serverMs ?: localMs)
        _screen.value = PlayerScreenState(loading = false, resumeConflict = conflict)
    }

    /**
     * issue #738 — plays the downloaded copy without waiting for the server: from what the
     * download remembers and this device's place. The book's details are filled in when they
     * come. A server that answers at once still decides the place, as for any other book.
     */
    private suspend fun playDownloaded(fileUrl: String, tracks: List<AudioTrack>, carried: Long?) {
        val download = downloadRepository.get(route.serverId, route.bookId)
        val href = canonicalBookFileUrl(download?.sourceUrl)
        val detail = PendingBookDetail.take(route.serverId, route.bookId)?.detail
        val book = downloadedAudiobook(route.serverId, route.bookId, download, fileUrl, tracks, detail)
        val progress = progressRepository.get(route.serverId, route.bookId)
        saveBook(book, href)

        val asked = if (detail != null) CompletableDeferred(detail) else appScope.async { serverDetail() }
        appScope.launch(Dispatchers.Main.immediate) {
            val found = asked.await()?.takeIf { detail == null } ?: return@launch
            val full = downloadedAudiobook(route.serverId, route.bookId, download, fileUrl, tracks, found)
            saveBook(full, href)
            player.updateDetails(full)
        }

        if (carried != null) {
            player.play(book, carried)
            saveCarried(carried, book.durationMs)
            _screen.value = PlayerScreenState(loading = false)
            return
        }
        val localMs = placeOnDevice(progress)
        player.prepare(book, audiobookStartMsFromPercent(localMs, progress?.percent))
        startDownloadedAudiobook(
            askServer = {
                // An older download may not know the book's length, which a percentage needs.
                val length = book.durationMs.takeIf { it > 0L }
                    ?: withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS) { asked.await() }?.audio?.durationMs ?: 0L
                serverPlace(href ?: progress?.digestUrl, length)
            },
            inTime = { serverMs ->
                val conflict = conflictBetween(serverMs, localMs, player.state.value.durationMs)
                if (conflict == null) player.resume()
                _screen.value = PlayerScreenState(loading = false, resumeConflict = conflict)
            },
            start = {
                progressRepository.holdPlace(route.serverId, route.bookId)
                player.resume()
                _screen.value = PlayerScreenState(loading = false)
            },
            late = { serverMs -> serverAnsweredLate(serverMs, localMs) },
        )
    }

    /** [serverMs], the server's place, came while the book was already playing, from [localMs]. */
    private suspend fun serverAnsweredLate(serverMs: Long?, localMs: Long) {
        val loaded = player.isLoaded("${route.serverId}::${route.bookId}")
        val durationMs = player.state.value.durationMs
        when (lateServerPlace(serverMs, localMs, durationMs, canAsk = screenOpen && loaded)) {
            LateServerPlace.CARRY_ON -> progressRepository.releasePlace(route.serverId, route.bookId, save = true)
            LateServerPlace.GO_THERE -> {
                progressRepository.releasePlace(route.serverId, route.bookId, save = false)
                if (loaded) player.seekTo(serverMs!!)
            }
            // The place stays held until it's answered, or the screen is closed.
            LateServerPlace.ASK -> {
                player.pause()
                _screen.value = PlayerScreenState(
                    loading = false,
                    resumeConflict = ResumeConflict(serverMs!!, player.state.value.positionMs, durationMs),
                )
            }
        }
    }

    /**
     * issue #216 — the raw server position, unblended, so a genuine conflict (the server was reset
     * elsewhere) is asked about instead of "furthest wins" silently keeping whichever side happens
     * to have the bigger number.
     */
    private fun conflictBetween(serverMs: Long?, localMs: Long, durationMs: Long): ResumeConflict? =
        serverMs?.takeIf { abs(it - localMs) > RESUME_CONFLICT_TOLERANCE_MS }?.let { ResumeConflict(it, localMs, durationMs) }

    private suspend fun serverDetail(): BookDetail? =
        (catalogRepository.detail(route.serverId, route.bookId) as? Outcome.Success)?.value

    private suspend fun serverPlace(href: String?, durationMs: Long): Long? =
        progressRepository.serverAudiobookPositionMs(route.serverId, route.bookId, href, durationMs)

    /** The time (ms) this device saved. */
    private fun placeOnDevice(progress: ReadingProgress?): Long = progress?.locator
        ?.let { runCatching { JSONObject(it).optLong("position", 0L) }.getOrDefault(0L) }
        ?: 0L

    /** Records the book, without a place: the player's saves carry none of this. */
    private suspend fun saveBook(audiobook: Audiobook, href: String?) = progressRepository.save(
        ReadingProgress(
            serverId = route.serverId,
            bookId = route.bookId,
            title = audiobook.title,
            author = audiobook.author,
            coverUrl = audiobook.coverUrl,
            format = ContentFormat.AUDIOBOOK,
            digestUrl = href,
        ),
    )

    override fun onCleared() {
        screenOpen = false
        // Closed without an answer: what played before the question was asked isn't kept.
        if (_screen.value.resumeConflict != null) {
            appScope.launch { progressRepository.releasePlace(route.serverId, route.bookId, save = false) }
        }
    }

    /** issue #617 — the carried-over place is the audiobook's new one: saved, and so sent to the server. */
    private suspend fun saveCarried(positionMs: Long, durationMs: Long) {
        // issue #617 — as the player itself saves a place, so the server gets it.
        progressRepository.save(listeningProgress(route.serverId, route.bookId, positionMs, durationMs, null, null, null, null))
    }

    /** issue #216 — for a book that's already loaded (paused) in the background player: no
     *  fresh [Audiobook]/acquisition to fetch, just compare positions and, on a conflict,
     *  surface the same dialog without touching playback until the user decides. */
    private suspend fun checkForConflictOnAlreadyLoaded() {
        val loaded = player.state.value.audiobook ?: return
        val localMs = player.state.value.positionMs
        val remoteMs = progressRepository.nativeAudiobookPositionMs(
            serverId = route.serverId,
            bookId = route.bookId,
            digestUrl = loaded.streamUrl,
            durationMs = loaded.durationMs,
        ) ?: return
        if (abs(remoteMs - localMs) > RESUME_CONFLICT_TOLERANCE_MS) {
            _screen.value = _screen.value.copy(resumeConflict = ResumeConflict(remoteMs, localMs, loaded.durationMs))
        }
    }

    /** issue #216 — [useServerPosition] true seeks to the server's position and plays;
     *  false keeps wherever the player already is, plays, and pushes that position to the
     *  server so it becomes authoritative (the dirty-flag path from #214) instead of leaving
     *  the stale conflict to resurface on the next sync. */
    fun resolveResumeConflict(useServerPosition: Boolean) {
        val conflict = _screen.value.resumeConflict ?: return
        _screen.value = _screen.value.copy(resumeConflict = null)
        appScope.launch(Dispatchers.Main.immediate) {
            // issue #738 — the place to keep is known now: from here on it's saved as usual.
            progressRepository.releasePlace(route.serverId, route.bookId, save = false)
            if (useServerPosition) {
                player.seekAndPlay(conflict.serverPositionMs)
            } else {
                player.resume()
                progressRepository.save(
                    ReadingProgress(
                        serverId = route.serverId,
                        bookId = route.bookId,
                        percent = conflict.durationMs.takeIf { it > 0L }
                            ?.let { (conflict.localPositionMs.toDouble() / it).coerceIn(0.0, 1.0) },
                        locator = "{\"position\":${conflict.localPositionMs}}",
                    ),
                )
            }
        }
    }

    fun playPause() = player.playPause()
    fun skipForward() = player.skipForward()
    fun skipBack() = player.skipBack()
    fun nextChapter() = player.nextChapter()
    fun previousChapter() = player.previousChapter()
    fun seekTo(ms: Long) = player.seekTo(ms)
    fun seekToChapter(index: Int) = player.seekToChapter(index)
    fun setSpeed(speed: Float) = player.setSpeed(speed)
    fun setAudioOutput(deviceId: Int?) = player.setAudioOutput(deviceId)
    fun setSleepTimer(durationMs: Long?) = player.setSleepTimer(durationMs)
    fun setSleepTimerEndOfChapter() = player.setSleepTimerEndOfChapter()

    fun setSkipSilence(enabled: Boolean) =
        viewModelScope.launch { playerPreferences.setSkipSilence(enabled) }

    fun setSkipForwardSeconds(seconds: Int) =
        viewModelScope.launch { playerPreferences.setSkipForwardSeconds(seconds) }

    fun setSkipBackSeconds(seconds: Int) =
        viewModelScope.launch { playerPreferences.setSkipBackSeconds(seconds) }

    fun setSmartRewindSeconds(seconds: Int) =
        viewModelScope.launch { playerPreferences.setSmartRewindSeconds(seconds) }
}
