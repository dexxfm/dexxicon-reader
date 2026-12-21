package net.dexxicon.reader.shared.reader

import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.data.pairing.keepsPlaceOnDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.data.LateServerPlace
import net.dexxicon.reader.core.data.PendingAudiobookStart
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.lateServerPlace
import net.dexxicon.reader.core.data.listeningProgress
import net.dexxicon.reader.core.data.startDownloadedAudiobook
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.audiobookStartMs
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.progress.NativeProgressApi

/**
 * Audiobook position sync for iOS's native player — issue #114.
 *
 * - **Saving** goes to `:core:data`'s [ReadingProgressRepository], which stores the position and
 *   sends it to the server.
 * - **Resuming** has its own rule ([resolveResumeMs]), with its own reads of each server's
 *   audiobook progress against [NativeProgressApi].
 *
 * Exposes plain, non-`suspend` functions with a completion closure — not `suspend fun` — so
 * Swift can call this directly with the exact same closure-based interop already proven safe
 * by [net.dexxicon.reader.shared.OnOpenReader] (a Kotlin function type Swift implements),
 * rather than depending on Kotlin/Native's `suspend`-function-to-Swift export (untested in
 * this project, and a real per-Kotlin-version risk not worth taking on for this one feature).
 * Both entry points hop onto [Dispatchers.Main] before calling back into Swift — the
 * `AudiobookPlayerViewController` on the other end touches `AVPlayer`/`MPNowPlayingInfoCenter`,
 * which (like any UIKit-adjacent API) expects to be driven from the main thread, and this way
 * it never has to think about which thread a callback fires on.
 *
 * [scope] should be the container's process-lifetime scope (same reasoning as
 * `ReadingStatusActions`) — a position saved right before the user backgrounds the app or closes
 * the reader should still be written.
 */
class AudiobookProgressSync(
    private val api: NativeProgressApi,
    private val bookOrbitBrowseApi: BookOrbitBrowseApi,
    private val serverRepository: ServerRepository,
    private val progressRepository: ReadingProgressRepository,
    private val scope: CoroutineScope,
) {
    /**
     * Resolves the position (ms) playback should resume at — the furthest of the locally
     * stored position and whatever the server has, same "never rewinds" rule as the native
     * app's `ReadingProgressRepository.audiobookResumeMs` — and reports it via [onResolved].
     * Always calls back, even on a network failure (falls back to the local position, or 0).
     * A finished book resolves to 0, so playing it again starts over (issue #394).
     *
     * Issue #337 — and promptly: playback waits for this, so an unreachable server used to
     * hold a downloaded book silent through every network timeout in the chain. The server
     * gets [REMOTE_RESUME_PATIENCE_MS]; after that the local position wins.
     *
     * issue #738 — a [downloaded] book doesn't wait even that long: it resumes at the local
     * position unless the server answers at once, and [onServerAhead] gets the server's position
     * if that turns out to be further on. Until then nothing it plays is saved.
     */
    fun resolveResumeMs(
        serverId: String,
        bookId: String,
        durationMs: Long,
        downloaded: Boolean,
        onResolved: (Long) -> Unit,
        onServerAhead: (Long) -> Unit,
    ) {
        scope.launch {
            // issue #617 — opened from its paired book, at the place carried over from it.
            PendingAudiobookStart.take(serverId, bookId)?.let { carried ->
                saveCarried(serverId, bookId, carried, durationMs)
                withContext(Dispatchers.Main) { onResolved(carried) }
                return@launch
            }
            val localMs = localPositionMs(serverId, bookId)
            val furthest: suspend () -> Long? = {
                runCatching {
                    withTimeoutOrNull(REMOTE_RESUME_PATIENCE_MS) { remoteResumeMs(serverId, bookId, durationMs, localMs) }
                }.getOrNull()
            }
            val resumeAt: suspend (Long?) -> Unit = {
                withContext(Dispatchers.Main) { onResolved(audiobookStartMs(it ?: localMs, durationMs)) }
            }
            if (!downloaded) {
                resumeAt(furthest())
                return@launch
            }
            startDownloadedAudiobook(
                askServer = furthest,
                inTime = resumeAt,
                start = {
                    progressRepository.holdPlace(serverId, bookId)
                    resumeAt(null)
                },
                late = { serverMs ->
                    val ahead = serverMs?.takeIf {
                        lateServerPlace(it, localMs, durationMs, canAsk = false) == LateServerPlace.GO_THERE
                    }
                    progressRepository.releasePlace(serverId, bookId, save = ahead == null)
                    if (ahead != null) withContext(Dispatchers.Main) { onServerAhead(ahead) }
                },
            )
        }
    }

    /**
     * issue #617 — a player already playing this audiobook, opened again from its paired book:
     * the place carried over from the book, if there is one (then saved, so the server has it).
     * Calls [onCarried] with -1 when there's none.
     */
    fun takeCarriedStartMs(serverId: String, bookId: String, durationMs: Long, onCarried: (Long) -> Unit) {
        val carried = PendingAudiobookStart.take(serverId, bookId)
        if (carried != null) scope.launch { saveCarried(serverId, bookId, carried, durationMs) }
        onCarried(carried ?: -1L)
    }

    private suspend fun saveCarried(serverId: String, bookId: String, positionMs: Long, durationMs: Long) {
        // issue #617 — as the player itself saves a place, so the server gets it.
        progressRepository.save(listeningProgress(serverId, bookId, positionMs, durationMs, null, null, null, null))
    }

    /**
     * Saves the current position locally and pushes it to the server. Fire-and-forget from
     * the caller's side (the native player calls this periodically as it plays, same cadence
     * as Android's `ServicePositionWriter`).
     *
     * issue #414 — this goes through [ReadingProgressRepository.save], as Android's player does,
     * so a position the server didn't receive stays marked unsynced and a later sync sends it.
     * Pauses and seeks save at once (issue #392): the repository keeps them in the order made and
     * drops a push that a newer one has overtaken. Call from one thread (the player's).
     *
     * [title]/[author]/[coverUrl] are a metadata snapshot so this book can show up on a
     * "Continue listening" shelf without a catalog round-trip; a null leaves the stored value
     * alone. [digestUrl] is the book's stream URL, which a pre-2.10 BookOrbit server's save
     * call needs (issue #192).
     */
    fun notePosition(
        serverId: String,
        bookId: String,
        title: String?,
        author: String?,
        coverUrl: String?,
        digestUrl: String?,
        positionMs: Long,
        durationMs: Long,
    ) {
        val progress = listeningProgress(
            serverId, bookId, positionMs, durationMs, title, author, coverUrl, digestUrl,
        )
        // Undispatched, so that calls queue to be saved in the order they were made.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { progressRepository.save(progress) }
    }

    // ---- local ----

    private suspend fun localPositionMs(serverId: String, bookId: String): Long {
        val locator = progressRepository.get(serverId, bookId)?.locator ?: return 0L
        return runCatching { Json.decodeFromString<AudiobookLocator>(locator).position }.getOrDefault(0L)
    }

    private companion object {
        const val REMOTE_RESUME_PATIENCE_MS = 5_000L
    }

    // ---- remote ----

    private suspend fun remoteResumeMs(
        serverId: String,
        bookId: String,
        durationMs: Long,
        localMs: Long,
    ): Long {
        // issue #617 — a book's narration is kept on this device only (issue #755 — so is an
        // audiobook half, except on BookOrbit and Audiobookshelf).
        if (durationMs <= 0L) return localMs
        val server = serverRepository.get(serverId) ?: return localMs
        if (keepsPlaceOnDevice(bookId, server.type)) return localMs
        val remoteMs = pull(server, bookId, durationMs) ?: return localMs
        return maxOf(localMs, remoteMs)
    }

    private suspend fun pull(server: Server, bookId: String, durationMs: Long): Long? = when (server.type) {
        ServerType.BOOKORBIT -> {
            // issue #755 — a merged book's audiobook half is the book, on the server.
            val serverBookId = AudiobookHalf.serverBookId(bookId)
            val manifest = bookOrbitBrowseApi.audiobookManifestOrNull(server.resolve("/api/v1/audiobooks/$serverBookId/manifest"))
            if (manifest != null) {
                val dto = api.bookOrbitPlaybackState(server.resolve("/api/v1/audiobooks/$serverBookId/playback-state"))
                    .takeIf { it.isSuccessful }?.body()
                // issue #640 — the server's place is within one file; this is the whole book's.
                dto?.positionMs?.let { manifest.bookPositionMs(dto.assetId, it) }
                    ?: dto?.percentage?.let { (it / 100.0).coerceIn(0.0, 1.0) * durationMs }?.toLong()
            } else {
                // <=2.9 — see NativeProgressApi's doc comment.
                val dto = api.bookOrbitAudioProgress(server.resolve("/api/v1/books/$serverBookId/audio-progress"))
                    .takeIf { it.isSuccessful }?.body()
                dto?.positionSeconds?.let { (it * 1000).toLong() }
                    ?: dto?.percentage?.let { (it / 100.0).coerceIn(0.0, 1.0) * durationMs }?.toLong()
            }
        }
        ServerType.GRIMMORY -> {
            // issue #335 — the book itself carries the current user's progress.
            val dto = api.grimmoryProgress(server.resolve("/api/v1/books/$bookId"))
                .takeIf { it.isSuccessful }?.body()
            val audio = dto?.audiobookProgress
            audio?.positionMs
                ?: audio?.percentage?.let { (it / 100.0).coerceIn(0.0, 1.0) * durationMs }?.toLong()
        }
        ServerType.AUDIOBOOKSHELF -> {
            // issue #873 — an item's audiobook half is the item, on the server.
            val saved = api.audiobookshelfProgress(server.resolve("/api/me/progress/${AudiobookHalf.serverBookId(bookId)}"))
                .takeIf { it.isSuccessful }?.body()
            // A finished book starts again from the top (issue #352).
            saved?.takeUnless { it.isFinished }?.currentTime?.let { (it * 1000).toLong() }
        }
        // issue #680 — every other server with built-in sync (WebDAV, Stump, Codex, Storyteller,
        // ...), asked the way Android's player asks it.
        else -> progressRepository.nativeAudiobookPositionMs(
            serverId = server.id,
            bookId = bookId,
            digestUrl = progressRepository.get(server.id, bookId)?.digestUrl,
            durationMs = durationMs,
        )
    }
}

/** The audiobook-specific shape of a progress row's locator — `{"position":<ms>}`,
 *  the exact same field name the native app's `ReadingProgressRepository.positionMsOf` reads
 *  via `org.json.JSONObject` (JVM-only, unavailable on Kotlin/Native — `:shared` already
 *  depends on kotlinx.serialization for its server DTOs, so this reuses that instead of
 *  hand-rolling JSON string parsing). Each platform's Room database is its own separate file
 *  regardless, so nothing actually reads this cross-platform — matching the field name is
 *  just hygiene, not a real compatibility requirement. */
@Serializable
private data class AudiobookLocator(val position: Long)
