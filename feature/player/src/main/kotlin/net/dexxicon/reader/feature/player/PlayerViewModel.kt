package net.dexxicon.reader.feature.player

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.trace.OpenBookTrace
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.detailForReader
import net.dexxicon.reader.core.data.PendingAudiobookStart
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.listeningProgress
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.datastore.PlayerPreferencesStore
import net.dexxicon.reader.core.media.AudiobookPlayer
import net.dexxicon.reader.core.media.PlayerUiState
import net.dexxicon.reader.core.model.Audiobook
import net.dexxicon.reader.core.model.ContentFormat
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

/** issue #216 — below this, a discrepancy is normal drift (save-interval granularity, a
 *  seek that landed a beat before the last periodic save), not a real conflict worth
 *  interrupting playback to ask about. */
private const val RESUME_CONFLICT_TOLERANCE_MS = 5_000L

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val progressRepository: ReadingProgressRepository,
    private val downloadRepository: DownloadRepository,
    private val playerPreferences: PlayerPreferencesStore,
    val player: AudiobookPlayer,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<PlayerRoute>()

    private val _screen = MutableStateFlow(PlayerScreenState())
    val screen: StateFlow<PlayerScreenState> = _screen.asStateFlow()

    val playback: StateFlow<PlayerUiState> = player.state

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

        // Prefer a downloaded copy — this is also what makes playback work offline, so
        // don't gate it on the (network) catalog detail call. Mirrors the same pattern
        // already used by EpubReaderViewModel/PdfReaderViewModel/ComicReaderViewModel and
        // MediaLibraryContentSourceImpl's (Android Auto) resolve()/resolveFromLocal() —
        // issue #246: this ViewModel was the one place that never checked for a local file
        // at all, so a downloaded audiobook still tried (and failed) to stream in airplane
        // mode, surfacing a raw "Unable to resolve host" exception message.
        val localFile = downloadRepository.localFile(route.serverId, route.bookId)?.let(::File)
        // issue #674 — or a downloaded copy kept as several files.
        val localTracks = downloadRepository.localTracks(route.serverId, route.bookId)
        val download = if (localTracks != null) downloadRepository.get(route.serverId, route.bookId) else null
        val downloaded = localFile != null || localTracks != null
        val detail = catalogRepository.detailForReader(route.serverId, route.bookId, downloaded)

        if (!downloaded && detail == null) {
            _screen.value = PlayerScreenState(loading = false, error = "Couldn't load this audiobook")
            return
        }

        val acquisition = detail?.acquisitions?.firstOrNull { it.format == ContentFormat.AUDIOBOOK }
            ?: detail?.primaryAcquisition
        if (!downloaded && acquisition == null) {
            _screen.value = PlayerScreenState(loading = false, error = "This book has no audio to play")
            return
        }

        if (detail == null) {
            // Fully offline open (no cached BookDetail either) — resume from the last known
            // local position, same degraded metadata shape resolveFromLocal() already uses
            // for Android Auto. Chapters/exact duration aren't known without a server round
            // trip; the player's own onEvents callback backfills the real duration once
            // ExoPlayer has prepared the local file.
            val download = download ?: downloadRepository.get(route.serverId, route.bookId)
            val progress = progressRepository.get(route.serverId, route.bookId)
            val localMs = progress?.locator
                ?.let { runCatching { JSONObject(it).optLong("position", 0L) }.getOrDefault(0L) }
                ?: 0L
            val audiobook = Audiobook(
                serverId = route.serverId,
                bookId = route.bookId,
                title = download?.title ?: "Audiobook",
                author = download?.authorLine.orEmpty(),
                coverUrl = download?.coverUrl,
                streamUrl = localTracks?.first()?.url ?: Uri.fromFile(localFile).toString(),
                // issue #674 — a book of several files keeps its files' lengths and chapters.
                durationMs = if (localTracks != null) localTracks.sumOf { it.durationMs } else 0L,
                chapters = download?.chapters.orEmpty().takeIf { localTracks != null }.orEmpty(),
                tracks = localTracks.orEmpty(),
            )
            player.play(audiobook, carried ?: audiobookStartMsFromPercent(localMs, progress?.percent))
            _screen.value = PlayerScreenState(loading = false)
            return
        }

        val durationMs = detail.audio?.durationMs ?: 0L
        val audiobook = Audiobook(
            serverId = route.serverId,
            bookId = route.bookId,
            title = detail.summary.title,
            author = detail.summary.authorLine,
            coverUrl = detail.summary.coverUrl,
            // A downloaded copy plays from disk even when the server is reachable — no
            // reason to burn data/battery re-streaming a book already sitting locally.
            streamUrl = localTracks?.first()?.url ?: localFile?.let { Uri.fromFile(it).toString() } ?: acquisition!!.href,
            durationMs = durationMs,
            narrator = detail.narratorLine.takeIf { it.isNotBlank() },
            // issue #674 — a copy of several files plays with the chapters saved alongside it,
            // which match its files even if the server's book has changed since.
            chapters = download?.chapters?.takeIf { it.isNotEmpty() } ?: detail.audio?.chapters.orEmpty(),
            // issue #352 — a downloaded copy of one file plays alone.
            tracks = localTracks ?: if (localFile != null) emptyList() else detail.audio?.tracks.orEmpty(),
        )
        val href = acquisition?.href ?: download?.sourceUrl ?: audiobook.streamUrl
        progressRepository.save(
            ReadingProgress(
                serverId = route.serverId,
                bookId = route.bookId,
                title = detail.summary.title,
                author = detail.summary.authorLine,
                coverUrl = detail.summary.coverUrl,
                format = ContentFormat.AUDIOBOOK,
                digestUrl = href,
            ),
        )
        if (carried != null) {
            player.play(audiobook, carried)
            saveCarried(carried, durationMs)
            _screen.value = PlayerScreenState(loading = false)
            return
        }
        val localMs = progressRepository.get(route.serverId, route.bookId)
            ?.locator
            ?.let { runCatching { JSONObject(it).optLong("position", 0L) }.getOrDefault(0L) }
            ?: 0L
        // issue #216 — the raw server position, unblended, so a genuine conflict (the
        // server was reset elsewhere) can be surfaced instead of "furthest wins"
        // silently keeping whichever side happens to have the bigger number.
        val remoteMs = progressRepository.nativeAudiobookPositionMs(
            serverId = route.serverId,
            bookId = route.bookId,
            digestUrl = href,
            durationMs = durationMs,
        )
        if (remoteMs != null && abs(remoteMs - localMs) > RESUME_CONFLICT_TOLERANCE_MS) {
            player.prepare(audiobook, localMs)
            _screen.value = PlayerScreenState(
                loading = false,
                resumeConflict = ResumeConflict(remoteMs, localMs, durationMs),
            )
        } else {
            // remoteMs is already the answer for a native server (just pulled above,
            // agrees with local within tolerance) — only re-resolve when it's null
            // (a kosync server, never pulled above, or the native pull itself failed).
            val startMs = remoteMs ?: progressRepository.audiobookResumeMs(
                serverId = route.serverId,
                bookId = route.bookId,
                digestUrl = href,
                durationMs = durationMs,
                localMs = localMs,
            )
            player.play(audiobook, startMs)
            _screen.value = PlayerScreenState(loading = false)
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
        if (useServerPosition) {
            player.seekAndPlay(conflict.serverPositionMs)
        } else {
            player.resume()
            viewModelScope.launch {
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
