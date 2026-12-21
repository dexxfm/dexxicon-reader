package net.dexxicon.reader.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.DefaultMediaItemConverter
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.android.gms.cast.framework.CastContext
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import dagger.hilt.android.AndroidEntryPoint
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.datastore.PlayerPreferencesStore
import net.dexxicon.reader.core.media.relay.CastRelay
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.network.DexxiconHttpClient
import net.dexxicon.reader.core.network.LocalNetworkAccess
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Background audiobook playback **and browsing**. A [MediaLibraryService] so Android Auto
 * (and any `MediaBrowser`) can browse the library; Media3 also drives the media
 * notification, lock-screen controls and audio focus. Streams and cover art are fetched
 * through the shared authenticated OkHttp client so range requests carry the bearer token.
 *
 * The browse tree and media-id resolution live in [AutoLibraryCallback], backed by
 * [MediaLibraryContentSource]. Audio options that aren't on the
 * [androidx.media3.common.Player] surface (skip silence) come in as a custom session command
 * from [AudiobookPlayer].
 */
@AndroidEntryPoint
class PlaybackService : MediaLibraryService() {

    @Inject
    @DexxiconHttpClient
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var progressSink: PlaybackProgressSink

    @Inject
    lateinit var contentSource: MediaLibraryContentSource

    /** issue #611 — a book read aloud by the device's voice takes the session while it reads. */
    @Inject
    lateinit var readAloudHost: ReadAloudPlayerHost

    /** issue #821 — Settings › Audiobooks › "Player slider", which the session's progress follows. */
    @Inject
    lateinit var playerPreferences: PlayerPreferencesStore

    /** issue #821 — the session's book player, for the app's own player screen. */
    @Inject
    lateinit var bookOnSession: BookOnSession

    private var mediaSession: MediaLibrarySession? = null
    private var exoPlayer: ExoPlayer? = null
    private var castPlayer: CastPlayer? = null

    /** issue #614 — [castPlayer] as the session has it: a book of several files is one item. */
    private var castOnSession: CastBookPlayer? = null

    /** issue #821 — the phone's and the Cast player as the session has them: a chapter's progress in Chapter mode. */
    private var exoOnSession: ChapterScopedPlayer? = null
    private var castScoped: ChapterScopedPlayer? = null
    private var castContext: CastContext? = null
    private var castRelay: CastRelay? = null
    private var castHandover: Job? = null
    private var positionWriter: ServicePositionWriter? = null
    private var chapterUpdater: ChapterMetadataUpdater? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()

        // https streams go through the authed client; a downloaded book plays from its
        // `file://` copy — DefaultDataSource routes each to the right source.
        val httpDataSource = OkHttpDataSource.Factory(okHttpClient)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpDataSource)
        // issue #434 — casting reads a book the same way, and passes it to the receiver.
        castRelay = CastRelay(this, dataSourceFactory)
        val player = ExoPlayer.Builder(this)
            // issue #872 — with an MP4 reader that copes with a very long single-file audiobook.
            .setMediaSourceFactory(
                AudiobookMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory, AudiobookExtractorsFactory())),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekForwardIncrementMs(SkipSteps.PHONE_FORWARD_MS)
            .setSeekBackIncrementMs(SkipSteps.PHONE_BACK_MS)
            .build()
        exoPlayer = player
        // issue #821 — the session shows a chapter's progress in Chapter mode (Settings › Audiobooks).
        val onSession = ChapterScopedPlayer(player, ::fromThisApp)
        exoOnSession = onSession
        bookOnSession.player = onSession

        // Now-playing / lock-screen / notification art is loaded here through the authed
        // client and handed to the session as a bitmap. (Browse-grid art is different: the
        // car fetches that itself, so those items get a `content://` [ArtworkProvider] URI.)
        val bitmapLoader = CacheBitmapLoader(
            DataSourceBitmapLoader(
                MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor()),
                dataSourceFactory,
            ),
        )

        // Opening the app: notification tap, and the "sign in" button the car shows when a
        // server rejects us.
        val openAppIntent = packageManager.getLaunchIntentForPackage(packageName)?.let {
            android.app.PendingIntent.getActivity(
                this,
                0,
                it,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        mediaSession = MediaLibrarySession.Builder(
            this,
            onSession,
            AutoLibraryCallback(
                player,
                contentSource,
                serviceScope,
                openAppIntent,
                audioManager = getSystemService(AudioManager::class.java),
                browseArtworkUri = { src -> ArtworkProvider.uriFor(this, src) },
                loadArtwork = ::fetchArtworkBytes,
                leaveCast = ::leaveCast,
                relay = ::relayed,
                readAloud = readAloudHost,
                stopReadAloud = ::stopReadAloud,
                lendReadAloud = { swapReadAloud(readAloudHost.player.value) },
            ),
        )
            .setBitmapLoader(bitmapLoader)
            // An audiobook is one long track: rewind and fast-forward in the previous / next slots.
            .setMediaButtonPreferences(SkipSteps.buttonsFor(player))
            .apply { openAppIntent?.let { setSessionActivity(it) } }
            .build()

        positionWriter = ServicePositionWriter(player, progressSink, serviceScope).apply { attach() }
        chapterUpdater = ChapterMetadataUpdater(player, serviceScope).apply { attach() }

        initCast()
        serviceScope.launch { readAloudHost.player.collect(::swapReadAloud) }
        serviceScope.launch {
            playerPreferences.preferences.map { it.playerSlider }.distinctUntilChanged().collect { slider ->
                exoOnSession?.slider = slider
                castScoped?.slider = slider
            }
        }
    }

    /**
     * issue #821 — whether the request the session is carrying out comes from this app's own
     * player screen, which works in the whole book, rather than from the notification, the lock
     * screen or the car. A call from inside the service has no request: it's the app's too.
     */
    private fun fromThisApp(): Boolean {
        val session = mediaSession ?: return true
        val controller = session.controllerForCurrentRequest ?: return true
        return controller.packageName == packageName && !session.isMediaNotificationController(controller)
    }

    /** The player the session had before reading aloud took it, to hand back. */
    private var beforeReadAloud: Player? = null

    /** The voice as the session has it: its seek back / forward made previous / next sentence. */
    private var readAloudOnSession: Player? = null

    /** While a book is read aloud: previous and next sentence in those slots. */
    private val sentenceButtons = listOf(
        CommandButton.Builder(CommandButton.ICON_PREVIOUS)
            .setPlayerCommand(Player.COMMAND_SEEK_BACK)
            .setSlots(CommandButton.SLOT_BACK)
            .setDisplayName("Previous sentence")
            .build(),
        CommandButton.Builder(CommandButton.ICON_NEXT)
            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
            .setSlots(CommandButton.SLOT_FORWARD)
            .setDisplayName("Next sentence")
            .build(),
    )

    /**
     * issue #611 — the device's voice takes the session while it reads a book aloud (or is paused
     * mid-book), so the notification, lock screen and car control it; then the audiobook player
     * (or the Cast player) has it back.
     */
    private fun swapReadAloud(voice: Player?) {
        val session = mediaSession ?: return
        if (voice != null) {
            val wrapped = readAloudOnSession
            if (wrapped != null && session.player === wrapped && (wrapped as SentenceSkips).voice === voice) return
            val current = session.player
            if (beforeReadAloud == null) beforeReadAloud = current
            current.pause()
            val onSession = SentenceSkips(voice)
            readAloudOnSession = onSession
            session.player = onSession
            session.setMediaButtonPreferences(sentenceButtons)
        } else {
            readAloudOnSession = null
            val back = beforeReadAloud ?: exoOnSession ?: return
            beforeReadAloud = null
            if (session.player !== back) session.player = back
            session.setMediaButtonPreferences(SkipSteps.buttonsFor(back))
        }
    }

    /** An audiobook is starting: reading aloud stops, and the audiobook player has the session back. */
    private fun stopReadAloud() {
        if (readAloudHost.player.value == null) return
        readAloudHost.stop()
        swapReadAloud(null)
    }

    /**
     * Hands playback to a [CastPlayer] whenever a Cast session is live, and back to the
     * local [ExoPlayer] when it ends. No-op if Google Play services / Cast is unavailable.
     */
    private fun initCast() {
        val mainExecutor = androidx.core.content.ContextCompat.getMainExecutor(this)
        runCatching { CastContext.getSharedInstance(this, mainExecutor) }
            .getOrNull()
            ?.addOnSuccessListener(mainExecutor) { castContext ->
                this.castContext = castContext
                // issue #637 — 5 s back and 15 s on while casting; the buttons follow (see handOver).
                val cast = CastPlayer(castContext, DefaultMediaItemConverter(), SkipSteps.CAST_BACK_MS, SkipSteps.CAST_FORWARD_MS)
                castPlayer = cast
                val castBook = CastBookPlayer(cast)
                castOnSession = castBook
                castScoped = ChapterScopedPlayer(castBook, ::fromThisApp).apply { slider = exoOnSession?.slider ?: slider }
                cast.setSessionAvailabilityListener(object : SessionAvailabilityListener {
                    override fun onCastSessionAvailable() {
                        android.util.Log.i("PlaybackService", "onCastSessionAvailable")
                        swapPlayer(toCast = true)
                    }
                    override fun onCastSessionUnavailable() {
                        android.util.Log.i("PlaybackService", "onCastSessionUnavailable")
                        swapPlayer(toCast = false)
                    }
                })
                // Belt-and-suspenders: the CastPlayer's own listener can miss a session that
                // was already connecting; watch the SessionManager directly too.
                castContext.sessionManager.addSessionManagerListener(
                    object : com.google.android.gms.cast.framework.SessionManagerListener<com.google.android.gms.cast.framework.CastSession> {
                        override fun onSessionStarted(s: com.google.android.gms.cast.framework.CastSession, id: String) {
                            android.util.Log.i("PlaybackService", "SessionManager onSessionStarted")
                            swapPlayer(toCast = true)
                        }
                        override fun onSessionResumed(s: com.google.android.gms.cast.framework.CastSession, wasSuspended: Boolean) = swapPlayer(toCast = true)
                        override fun onSessionEnded(s: com.google.android.gms.cast.framework.CastSession, error: Int) = swapPlayer(toCast = false)
                        override fun onSessionStarting(s: com.google.android.gms.cast.framework.CastSession) {}
                        override fun onSessionStartFailed(s: com.google.android.gms.cast.framework.CastSession, error: Int) {}
                        override fun onSessionEnding(s: com.google.android.gms.cast.framework.CastSession) {}
                        override fun onSessionResuming(s: com.google.android.gms.cast.framework.CastSession, id: String) {}
                        override fun onSessionResumeFailed(s: com.google.android.gms.cast.framework.CastSession, error: Int) {}
                        override fun onSessionSuspended(s: com.google.android.gms.cast.framework.CastSession, reason: Int) {}
                    },
                    com.google.android.gms.cast.framework.CastSession::class.java,
                )
                if (cast.isCastSessionAvailable) swapPlayer(toCast = true)
            }
    }

    private fun swapPlayer(toCast: Boolean) {
        castHandover?.cancel()
        // issue #611 — the device's voice can't be cast; the session stays with it while it reads.
        if (toCast && readAloudHost.player.value != null) return
        val session = mediaSession ?: return
        val exo = exoPlayer ?: return
        val castSession = castPlayer ?: return
        val cast = castOnSession ?: return
        if (!toCast) {
            handOver(exo, toCast = false, resolved = null)
            castRelay?.stop()
            return
        }
        if (session.player.wholeBook() === cast) return
        // issue #434 — a new session is reported twice (CastPlayer's listener and the
        // SessionManager's): the handover already under way carries on.
        if (castHandover?.isActive == true) return
        // issue #423 — look the book up before leaving the phone's player: it may not be castable.
        castHandover = serviceScope.launch {
            val mediaId = session.player.currentMediaItem?.mediaId
            val playable = mediaId?.let { lookUpForCast { contentSource.resolve(it) } }
            // A session that ended meanwhile leaves nothing to cast to.
            if (!castSession.isCastSessionAvailable) return@launch
            val refusal = when {
                mediaId == null -> null
                playable == null -> CastBlock.UNAVAILABLE
                else -> playable.streamFor(casting = true, ::relayed).leaveCast
            }
            if (refusal != null) leaveCast(refusal) else handOver(cast, toCast = true, resolved = playable)
        }
    }

    /** Moves the session, with its book and position, to [to]. */
    private fun handOver(to: Player, toCast: Boolean, resolved: PlayableAudiobook?) {
        val session = mediaSession ?: return
        val from = session.player.wholeBook()
        if (from === to) return

        val mediaId = from.currentMediaItem?.mediaId
        val positionMs = from.currentPosition.coerceAtLeast(0L)
        val wasPlaying = from.playWhenReady
        android.util.Log.i(
            "PlaybackService",
            "swapPlayer toCast=$toCast mediaId=$mediaId pos=$positionMs playing=$wasPlaying",
        )
        from.pause()

        // issue #821 — the session has [to] as it shows a chapter's progress.
        val onSession: Player = when {
            to === exoOnSession?.book -> exoOnSession
            to === castScoped?.book -> castScoped
            else -> null
        } ?: to
        session.player = onSession
        bookOnSession.player = onSession as? ChapterScopedPlayer
        // issue #637 — the rewind and fast-forward buttons show this player's own steps.
        if (readAloudOnSession == null) session.setMediaButtonPreferences(SkipSteps.buttonsFor(to))
        positionWriter?.detach()
        positionWriter = ServicePositionWriter(to, progressSink, serviceScope).apply { attach() }
        chapterUpdater?.detach()
        // issues #441, #442 — only on the phone: a Cast player reloads the book from the start
        // for each swapped item, and can't take back one the receiver sent without an address.
        // While casting, the title keeps the chapter the book was handed over at.
        chapterUpdater = if (toCast) null else ChapterMetadataUpdater(to, serviceScope).apply { attach() }

        if (mediaId == null) return
        serviceScope.launch {
            val playable = resolved?.takeIf { it.mediaId == mediaId }
                ?: lookUpForCast { contentSource.resolve(mediaId) }
                ?: return@launch
            // Swapped away meanwhile: asking the relay now would start it with no session.
            if (session.player !== onSession) return@launch
            val stream = playable.streamFor(toCast, ::relayed)
            stream.leaveCast?.let(::leaveCast)
            // A Cast address is a secret, so it isn't logged.
            android.util.Log.i("PlaybackService", "swapPlayer -> mime=${stream.mimeType}")
            val chapterIndex = playable.chapters.indexOfLast { it.startMs <= positionMs }.coerceAtLeast(0)
            val item = MediaItem.Builder()
                .setUri(stream.uri)
                .setMediaId(mediaId)
                .apply { stream.mimeType?.let(::setMimeType) }
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(playable.title)
                        .setArtist(
                            playable.chapters.getOrNull(chapterIndex)
                                ?.let { chapterLabel(chapterIndex, it.title) }
                                ?: playable.author,
                        )
                        .setSubtitle(playable.author)
                        .setArtworkUri(
                            if (toCast) {
                                playable.artworkUri?.let(::castArtworkUri)
                            } else {
                                playable.artworkUri?.let(Uri::parse)
                            },
                        )
                        .setIsPlayable(true)
                        .apply {
                            setExtras(
                                Bundle().putChapters(playable.chapters)
                                    .putTracks(stream.tracks)
                                    .putTrackTypes(stream.trackTypes),
                            )
                        }
                        .build(),
                )
                .build()
            to.setMediaItem(item, positionMs)
            to.prepare()
            to.playWhenReady = wasPlaying
        }
    }

    /** issue #423 — ends a Cast session the current book can't use, and says why. */
    private fun leaveCast(why: CastBlock) {
        android.widget.Toast.makeText(this, castRefusalMessage(why), android.widget.Toast.LENGTH_LONG).show()
        castContext?.sessionManager?.endCurrentSession(true)
    }

    /** issue #434 — serves [uri] from this phone, for the Cast device of the current session. */
    private fun relayed(uri: String, mimeType: String?): Relayed {
        // Android 17 blocks connections from the local network too until the user allows them.
        if (LocalNetworkAccess.isMissing(this)) return Relayed.No(CastBlock.NO_PERMISSION)
        val device = castContext?.sessionManager?.currentCastSession?.castDevice?.inetAddress
        val url = castRelay?.urlFor(uri, mimeType, device) ?: return Relayed.No(CastBlock.NO_NETWORK)
        return Relayed.At(url)
    }

    /** The cover for the receiver, which can't sign in to fetch it either. */
    private fun castArtworkUri(url: String): Uri? =
        (relayed(url, mimeType = null) as? Relayed.At)?.url?.let(Uri::parse)

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaSession

    /**
     * Cover art for the now-playing item, downloaded through the authed client and embedded
     * as bytes in the [MediaMetadata]. The full-screen now-playing template loads
     * `artworkUri` itself via the session's BitmapLoader, but the collapsed side/rail
     * mini-player on a head unit doesn't — so without embedded bytes it shows a placeholder.
     * Downscaled to keep the parcel well under the Binder transaction limit. Never throws.
     */
    private suspend fun fetchArtworkBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            okHttpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                downscaleToJpeg(resp.body.bytes())
            }
        }.getOrNull()
    }

    private fun downscaleToJpeg(raw: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = if (longest > ARTWORK_MAX_PX) {
                Integer.highestOneBit(longest / ARTWORK_MAX_PX).coerceAtLeast(1)
            } else {
                1
            }
        }
        val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return raw
        return try {
            ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                out.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        val player = mediaSession?.player ?: return
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        val wasRelaying = castRelay?.isRunning == true
        positionWriter?.detach()
        positionWriter = null
        chapterUpdater?.detach()
        chapterUpdater = null
        serviceScope.cancel()
        castPlayer?.setSessionAvailabilityListener(null)
        mediaSession?.release()
        // A session doesn't release its player; release both (one may be the active one).
        exoPlayer?.release()
        // Releases the Cast player it wraps.
        castOnSession?.release()
        mediaSession = null
        exoPlayer = null
        castPlayer = null
        castOnSession = null
        exoOnSession?.detach()
        castScoped?.detach()
        exoOnSession = null
        castScoped = null
        bookOnSession.player = null
        // The receiver reads the book from this service, so its session can't outlive it.
        if (wasRelaying) castContext?.sessionManager?.endCurrentSession(true)
        castRelay?.stop()
        castRelay = null
        super.onDestroy()
    }

    private companion object {

        /** Longest edge of the embedded now-playing cover, in px. */
        const val ARTWORK_MAX_PX = 1024
    }
}

/**
 * The audiobook browse tree for Android Auto / Automotive, plus resolution of a browsed
 * `"serverId::bookId"` id into a playable stream (or a downloaded file) at the right
 * resume position.
 */
private class AutoLibraryCallback(
    private val player: ExoPlayer?,
    private val content: MediaLibraryContentSource,
    private val scope: CoroutineScope,
    private val openAppIntent: android.app.PendingIntent?,
    private val audioManager: AudioManager?,
    /** Ends a Cast session a newly chosen book can't use (issue #423). */
    private val leaveCast: (CastBlock) -> Unit,
    /** Serves a book or cover from the phone for the Cast receiver (issue #434). */
    private val relay: (String, String?) -> Relayed,
    /** issue #611 — books read aloud by the device's voice. */
    private val readAloud: ReadAloudPlayerHost,
    private val stopReadAloud: () -> Unit,
    /** Puts the voice that has just started on the session. */
    private val lendReadAloud: () -> Unit,
    /**
     * Wraps a remote cover URL as a `content://` URI the car can load without our auth
     * headers — used for browse-grid items (which the car fetches itself) and as the
     * now-playing fallback.
     */
    private val browseArtworkUri: (String) -> Uri,
    /** Fetches + downscales the now-playing cover to embed as [MediaMetadata] bytes. */
    private val loadArtwork: suspend (String) -> ByteArray?,
) : MediaLibrarySession.Callback {

    /** url -> embedded cover bytes (empty = fetch failed, don't retry this session). */
    private val artworkBytes = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    private val skipSilence = SessionCommand(PlaybackCommands.SET_SKIP_SILENCE, Bundle.EMPTY)
    private val setAudioOutput = SessionCommand(PlaybackCommands.SET_AUDIO_OUTPUT, Bundle.EMPTY)

    /** Last search served, so `onGetSearchResult` doesn't re-query what `onSearch` fetched. */
    @Volatile
    private var cachedSearch: Pair<String, List<AudiobookCard>>? = null

    private val rootParams = LibraryParams.Builder()
        .setExtras(
            Bundle().apply {
                putInt(
                    MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
                    MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                )
                putInt(
                    MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
                    MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                )
            },
        )
        .build()

    private val browseRoot = folder(ROOT_ID, "Audiobooks")
    private val recentRoot = folder(RECENT_ROOT_ID, "Audiobooks")

    // ---- session plumbing ----

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): MediaSession.ConnectionResult {
        val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
            .buildUpon()
            .add(skipSilence)
            .add(setAudioOutput)
            .build()
        // An audiobook is one long track: hide "skip to previous/next track" so the car and
        // the media notification surface rewind / fast-forward instead (15 s / 30 s on the
        // phone, 5 s / 15 s while casting: issue #637).
        val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
            .buildUpon()
            .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
            .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .remove(Player.COMMAND_SEEK_TO_NEXT)
            .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(sessionCommands)
            .setAvailablePlayerCommands(playerCommands)
            .build()
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        if (customCommand.customAction == PlaybackCommands.SET_SKIP_SILENCE) {
            player?.skipSilenceEnabled = args.getBoolean(PlaybackCommands.ARG_ENABLED, false)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        if (customCommand.customAction == PlaybackCommands.SET_AUDIO_OUTPUT) {
            val id = args.getInt(PlaybackCommands.ARG_DEVICE_ID, -1)
            val device = id.takeIf { it >= 0 }?.let { wanted ->
                audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    ?.firstOrNull { it.id == wanted }
            }
            android.util.Log.i(
                "PlaybackService",
                "SET_AUDIO_OUTPUT id=$id resolved=${device?.type}/${device?.productName}",
            )
            player?.let { p ->
                // Clearing first forces the AudioTrack to be rebuilt; without it a switch off
                // the built-in speaker sometimes doesn't take.
                p.setPreferredAudioDevice(null)
                if (device != null) p.setPreferredAudioDevice(device)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
    }

    // ---- browse tree ----

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> =
        if (params?.isRecent == true) {
            Futures.immediateFuture(LibraryResult.ofItem(recentRoot, params))
        } else {
            Futures.immediateFuture(LibraryResult.ofItem(browseRoot, rootParams))
        }

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        // The car's resumption row: the single last-played book.
        if (parentId == RECENT_ROOT_ID) {
            val item = content.lastPlayed()?.let(::bookItem)
            return@future LibraryResult.ofItemList(
                ImmutableList.copyOf(listOfNotNull(item)),
                params,
            )
        }

        // Nodes that need a server — surface a "sign in" resolution when the session is dead.
        if (parentId == LIBRARY_ID || parentId.startsWith(LIB_PREFIX)) {
            val serverId = when {
                parentId.startsWith(LIB_PREFIX) -> parentId.removePrefix(LIB_PREFIX)
                else -> {
                    val libs = content.libraries()
                    when {
                        libs.isEmpty() -> return@future LibraryResult.ofError(
                            LibraryResult.RESULT_ERROR_SESSION_SETUP_REQUIRED,
                            errorParams("Open app"),
                        )
                        libs.size > 1 -> return@future LibraryResult.ofItemList(
                            ImmutableList.copyOf(libs.map { folder(it.id, it.title) }),
                            params,
                        )
                        else -> libs.first().serverId()
                    }
                }
            }
            val pageResult = content.audiobooks(serverId, page, pageSize)
            return@future if (pageResult.authExpired) {
                LibraryResult.ofError(
                    LibraryResult.RESULT_ERROR_SESSION_AUTHENTICATION_EXPIRED,
                    errorParams("Sign in"),
                )
            } else {
                LibraryResult.ofItemList(
                    ImmutableList.copyOf(pageResult.items.map(::bookItem)),
                    params,
                )
            }
        }

        val items: List<MediaItem> = when (parentId) {
            ROOT_ID -> listOf(
                folder(CONTINUE_ID, "Continue listening"),
                folder(DOWNLOADED_ID, "Downloaded"),
                folder(LIBRARY_ID, "All audiobooks"),
                // issue #611 — EPUBs, read aloud by the phone's voice.
                folder(READ_ALOUD_ID, "Read aloud"),
            )
            READ_ALOUD_ID -> content.readAloudBooks().map(::readAloudItem)
            CONTINUE_ID -> content.continueListening().map(::bookItem)
            DOWNLOADED_ID -> content.downloaded().map(::bookItem)
            else -> emptyList()
        }
        LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> = future {
        when (mediaId) {
            ROOT_ID -> LibraryResult.ofItem(browseRoot, rootParams)
            RECENT_ROOT_ID -> LibraryResult.ofItem(recentRoot, null)
            CONTINUE_ID -> LibraryResult.ofItem(folder(CONTINUE_ID, "Continue listening"), null)
            DOWNLOADED_ID -> LibraryResult.ofItem(folder(DOWNLOADED_ID, "Downloaded"), null)
            LIBRARY_ID -> LibraryResult.ofItem(folder(LIBRARY_ID, "All audiobooks"), null)
            READ_ALOUD_ID -> LibraryResult.ofItem(folder(READ_ALOUD_ID, "Read aloud"), null)
            else -> if (mediaId.startsWith(READ_ALOUD_MEDIA_PREFIX)) {
                content.readAloudBooks().firstOrNull { it.mediaId == mediaId.removePrefix(READ_ALOUD_MEDIA_PREFIX) }
                    ?.let { LibraryResult.ofItem(readAloudItem(it), null) }
                    ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
            } else content.resolve(mediaId)
                ?.let { LibraryResult.ofItem(playableItem(it), null) }
                ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }
    }

    // ---- search ----

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> = future {
        val results = content.search(query)
        cachedSearch = query to results
        session.notifySearchResultChanged(browser, query, results.size, params)
        LibraryResult.ofVoid()
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        val cached = cachedSearch
        val results = if (cached?.first == query) cached.second else content.search(query)
        val from = page * pageSize
        val window = results.drop(from).take(pageSize)
        LibraryResult.ofItemList(ImmutableList.copyOf(window.map(::bookItem)), params)
    }

    // ---- playback resumption (car resume, BT play button with nothing loaded) ----

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
        val playable = content.lastPlayed()?.mediaId?.let { content.resolve(it) }
            ?: throw IllegalStateException("nothing to resume")
        MediaSession.MediaItemsWithStartPosition(
            listOf(playableItem(playable, mediaSession.isCasting())),
            0,
            playable.startPositionMs,
        )
    }

    // ---- media-id -> playable ----

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> = future {
        readAloudFirst(mediaItems.firstOrNull())?.let { return@future mediaItems }
        mediaItems.mapNotNull { resolveOrPassThrough(it, mediaSession.isCasting()) }.toMutableList()
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
        if (readAloudFirst(mediaItems.firstOrNull()) == true) {
            return@future MediaSession.MediaItemsWithStartPosition(mediaItems, 0, C.TIME_UNSET)
        }
        // issue #738 — the app's own player has a downloaded book's file and place already.
        val ready = mediaItems.singleOrNull()?.takeIf {
            !mediaSession.isCasting() && startPositionMs != C.TIME_UNSET &&
                controller.packageName == mediaSession.token.packageName && it.isOnThisDevice()
        }
        if (ready != null) {
            fillIn(ready)
            return@future MediaSession.MediaItemsWithStartPosition(mediaItems, 0, startPositionMs)
        }
        val resolved = mediaItems.map { content.resolve(it.mediaId) }
        val items = resolved.mapIndexedNotNull { i, p ->
            p?.let { playableItem(it, mediaSession.isCasting()) }
                ?: mediaItems.getOrNull(i)?.passedThrough(mediaSession.isCasting())
        }
        // issue #397 — a position the caller asked for stands: the in-app player has already
        // chosen one, and may be holding it while it asks about a resume conflict. Only a
        // request without one (the car) gets the saved position.
        val start = startPositionMs.takeIf { it != C.TIME_UNSET }
            ?: resolved.firstOrNull { it != null }?.startPositionMs
            ?: C.TIME_UNSET
        MediaSession.MediaItemsWithStartPosition(
            items,
            startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
            start,
        )
    }

    private fun MediaItem.isOnThisDevice(): Boolean = localConfiguration?.uri?.scheme == "file"

    private var fillingIn: Job? = null

    /**
     * issue #738 — [started] plays as the app handed it over; its cover, for the car, and the
     * server's chapters are looked up meanwhile and put in without interrupting it.
     */
    private fun fillIn(started: MediaItem) {
        fillingIn?.cancel()
        fillingIn = scope.launch {
            val playable = content.resolve(started.mediaId) ?: return@launch
            val phone = player ?: return@launch
            // Nothing slow to look up: the player may not have been given the book yet.
            if (phone.currentMediaItem?.mediaId != started.mediaId) delay(FILL_IN_RETRY_MS)
            // The chapter shown is the one playing now, not the one the book was left in.
            val full = playableItem(playable.copy(startPositionMs = phone.currentPosition.coerceAtLeast(0L)))
            val now = phone.currentMediaItem ?: return@launch
            val uri = now.localConfiguration?.uri ?: return@launch
            if (now.mediaId != started.mediaId || uri != full.localConfiguration?.uri) return@launch
            phone.replaceMediaItem(phone.currentMediaItemIndex, full)
        }
    }

    /**
     * issue #611 — a book picked to be read aloud starts reading (true, or false when it can't);
     * anything else to play stops a book being read aloud first (null: carry on as normal).
     */
    private suspend fun readAloudFirst(item: MediaItem?): Boolean? {
        val id = item?.mediaId ?: return null
        if (!id.startsWith(READ_ALOUD_MEDIA_PREFIX)) {
            stopReadAloud()
            return null
        }
        val started = readAloud.startFromLibrary(id.removePrefix(READ_ALOUD_MEDIA_PREFIX))
        if (started) lendReadAloud()
        return started
    }

    private fun readAloudItem(card: AudiobookCard): MediaItem = MediaItem.Builder()
        .setMediaId(READ_ALOUD_MEDIA_PREFIX + card.mediaId)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                .setTitle(card.title)
                .setArtist(card.author)
                .setSubtitle(card.progress?.takeIf { it > 0.0 }?.let { "${(it.coerceIn(0.0, 1.0) * 100).toInt()}% read" })
                .setArtworkUri(card.artworkUri?.let(browseArtworkUri))
                .build(),
        )
        .build()

    private suspend fun resolveOrPassThrough(item: MediaItem, casting: Boolean): MediaItem? =
        content.resolve(item.mediaId)?.let { playableItem(it, casting) }
            ?: item.passedThrough(casting)

    private fun MediaSession.isCasting(): Boolean = player.wholeBook() is CastBookPlayer

    /** An item that couldn't be looked up, kept if it says what to play. */
    private fun MediaItem.passedThrough(casting: Boolean): MediaItem? {
        val local = localConfiguration ?: return null
        if (!casting) return this
        val type = local.mimeType ?: FALLBACK_CAST_MIME_TYPE
        // Another app can name any address in an item, so only a web one is served from here.
        val tracks = mediaMetadata.extras.getTracks()
        if (tracks.size > 1) return passedThroughFiles(tracks, type)
        val served = when {
            !isWeb(local.uri.toString()) -> Relayed.No(CastBlock.UNAVAILABLE)
            else -> relay(local.uri.toString(), type)
        }
        return when (served) {
            is Relayed.At -> buildUpon().setUri(served.url).setMimeType(type).build()
            is Relayed.No -> {
                leaveCast(served.why)
                buildUpon().setMimeType(type).build()
            }
        }
    }

    private fun isWeb(uri: String): Boolean = Uri.parse(uri).scheme?.lowercase() in WEB_SCHEMES

    /** issue #614 — a book of several files that couldn't be looked up, each file served from here. */
    private fun MediaItem.passedThroughFiles(tracks: List<AudioTrack>, type: String): MediaItem {
        val types = mediaMetadata.extras.getTrackTypes().takeIf { it.size == tracks.size } ?: tracks.map { type }
        val served = if (tracks.all { isWeb(it.url) }) {
            relayFiles(tracks, types, relay)
        } else {
            RelayedFiles.No(CastBlock.UNAVAILABLE)
        }
        return when (served) {
            is RelayedFiles.At -> {
                val extras = Bundle(mediaMetadata.extras ?: Bundle.EMPTY).putTracks(served.tracks).putTrackTypes(types)
                buildUpon()
                    .setUri(served.tracks.first().url)
                    .setMimeType(types.first())
                    .setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build())
                    .build()
            }
            is RelayedFiles.No -> {
                leaveCast(served.why)
                buildUpon().setMimeType(type).build()
            }
        }
    }

    // ---- builders ----

    private fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .setTitle(title)
                .build(),
        )
        .build()

    private fun bookItem(card: AudiobookCard): MediaItem = MediaItem.Builder()
        .setMediaId(card.mediaId)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                .setTitle(card.title)
                .setArtist(card.author)
                // issue #118: the completion extras below already draw a progress bar under
                // the tile, but a text line reads at a glance without parsing a thin bar —
                // only Continue listening/Downloaded cards carry a known progress today, so
                // the plain library grid stays title+author.
                .setSubtitle(card.progress?.takeIf { it > 0.0 }?.let(::listenedLabel))
                .setArtworkUri(card.artworkUri?.let(browseArtworkUri))
                .setExtras(completionExtras(card.progress))
                .build(),
        )
        .build()

    private fun listenedLabel(progress: Double): String =
        "${(progress.coerceIn(0.0, 1.0) * 100).toInt()}% listened"

    private suspend fun playableItem(p: PlayableAudiobook, casting: Boolean = false): MediaItem {
        // issue #423 — a book chosen while casting needs the address the receiver can fetch.
        val stream = p.streamFor(casting, relay)
        stream.leaveCast?.let(leaveCast)
        // The receiver fetches the cover itself; the car and the notification get it from here.
        val castArt = if (casting && stream.leaveCast == null) {
            p.artworkUri?.let { (relay(it, null) as? Relayed.At)?.url?.let(Uri::parse) }
        } else {
            null
        }
        val art = p.artworkUri?.let { url -> artworkFor(url) }
        // Chapter matching the resume position, so the car shows the right chapter from the
        // moment playback starts rather than waiting for the first position tick.
        val chapterIndex = p.chapters.indexOfLast { it.startMs <= p.startPositionMs }.coerceAtLeast(0)
        val chapterTitle = p.chapters.getOrNull(chapterIndex)
        return MediaItem.Builder()
            .setMediaId(p.mediaId)
            .setUri(stream.uri)
            .apply { stream.mimeType?.let(::setMimeType) }
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                    .setTitle(p.title)
                    // Android Auto/Automotive's now-playing template renders the legacy
                    // MediaDescription's subtitle from ARTIST, not from MediaMetadata's own
                    // `subtitle` field — so the chapter (when there is one) has to go here to
                    // actually show up in the car. The author moves to `subtitle` instead,
                    // which non-legacy Media3 surfaces (and our own in-app player) can still
                    // read directly.
                    .setArtist(chapterTitle?.let { chapterLabel(chapterIndex, it.title) } ?: p.author)
                    .setSubtitle(p.author)
                    .apply {
                        if (art != null) setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                        // Fallback for any surface that fetches the URI itself.
                        setArtworkUri(castArt ?: p.artworkUri?.let(browseArtworkUri))
                        setExtras(Bundle().putChapters(p.chapters).putTracks(stream.tracks).putTrackTypes(stream.trackTypes))
                    }
                    .build(),
            )
            .build()
    }

    /** Cached, never-throwing cover-bytes lookup. */
    private suspend fun artworkFor(url: String): ByteArray? {
        artworkBytes[url]?.let { return it.takeIf(ByteArray::isNotEmpty) }
        val bytes = runCatching { loadArtwork(url) }.getOrNull() ?: ByteArray(0)
        artworkBytes[url] = bytes
        android.util.Log.i(TAG, "now-playing cover: ${bytes.size} bytes embedded from $url")
        return bytes.takeIf(ByteArray::isNotEmpty)
    }

    /** `LibraryParams` that make the car show a "sign in" button wired to the app. */
    private fun errorParams(label: String): LibraryParams = LibraryParams.Builder()
        .setExtras(
            Bundle().apply {
                putString(MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_LABEL_COMPAT, label)
                openAppIntent?.let {
                    putParcelable(MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_INTENT_COMPAT, it)
                }
            },
        )
        .build()

    private fun completionExtras(progress: Double?): Bundle = Bundle().apply {
        if (progress == null) return@apply
        val status = when {
            progress >= 0.985 -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED
            progress > 0.0 -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED
            else -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED
        }
        putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, status)
        putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, progress.coerceIn(0.0, 1.0))
    }

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val f = SettableFuture.create<T>()
        scope.launch {
            runCatching { block() }
                .onSuccess { f.set(it) }
                .onFailure { f.setException(it) }
        }
        return f
    }

    private fun LibraryNode.serverId(): String = id.removePrefix(LIB_PREFIX)

    private companion object {
        /** issue #738 — how long a book just handed over gets to be on the player. */
        const val FILL_IN_RETRY_MS = 1_000L

        const val TAG = "PlaybackService"
        const val ROOT_ID = "root"
        const val RECENT_ROOT_ID = "root_recent"
        const val CONTINUE_ID = "continue"
        const val DOWNLOADED_ID = "downloaded"
        const val LIBRARY_ID = "library"
        const val READ_ALOUD_ID = "readaloud"
        const val LIB_PREFIX = "lib:"
        val WEB_SCHEMES = setOf("http", "https")
    }
}

/**
 * issue #611 — the device's voice on the media session. Readium's player skips a sentence on
 * seek back / forward but doesn't offer those commands; offered here, the notification's, the
 * lock screen's and the car's previous / next buttons go a sentence back or on.
 */
private class SentenceSkips(val voice: Player) : androidx.media3.common.ForwardingPlayer(voice) {
    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon()
            .add(Player.COMMAND_SEEK_BACK)
            .add(Player.COMMAND_SEEK_FORWARD)
            .build()

    override fun isCommandAvailable(command: Int): Boolean =
        command == Player.COMMAND_SEEK_BACK || command == Player.COMMAND_SEEK_FORWARD || super.isCommandAvailable(command)
}
