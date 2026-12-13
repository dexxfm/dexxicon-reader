package net.dexxicon.reader.feature.reader.epub

import android.app.Application
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudController
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudEngine
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudVoice
import org.json.JSONObject
import org.readium.navigator.media.common.MediaNavigator
import org.readium.navigator.media.tts.AndroidTtsNavigator
import org.readium.navigator.media.tts.TtsNavigatorFactory
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.android.AndroidTtsEngine
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Language
import java.util.Locale

/** Where a voice's player goes while it reads: the app's media session ([ReadAloudSession.voices]). */
internal interface VoiceSession {
    fun lend(reader: ReadAloudPlayer, voice: Player)
    fun giveBack(reader: ReadAloudPlayer)
}

/**
 * issue #611 — read aloud on Android: Readium's text-to-speech navigator over the open book, the
 * phone's own engine speaking it. It reports each sentence to the [ReadAloudController] (which
 * marks and follows it on the page) and, while it reads, lends its player to the playback service
 * ([ReadAloudSession]) for the notification, the lock screen and the car.
 *
 * It lives with the reader, as read-along's player does (#495): closing the book stops it. The
 * car's own reading ([ReadAloudSession.startFromLibrary]) makes one with no reader.
 */
@OptIn(ExperimentalReadiumApi::class)
internal class ReadAloudPlayer(
    private val application: Application,
    private val publication: Publication,
    private val session: VoiceSession,
    private val scope: CoroutineScope,
    /** Where "from the page on screen" is: the first thing showing, else the page's own place. */
    private val locateHere: suspend () -> Locator?,
    /** Each sentence as it's reached, for a reader with no page to follow it (the car). */
    private val onSentence: (Locator) -> Unit = {},
) {
    lateinit var controller: ReadAloudController

    private var navigator: AndroidTtsNavigator? = null
    private var watching: Job? = null
    private var creating = false
    private var preferences = AndroidTtsPreferences()
    private var released = false
    private var lent = false

    val engine = ReadAloudEngine(
        start = { json -> scope.launch { start(json) } },
        play = { navigator?.play() },
        pause = { navigator?.pause() },
        next = { navigator?.skipToNextUtterance() },
        previous = { navigator?.skipToPreviousUtterance() },
        setSpeed = { speed ->
            preferences = preferences.copy(speed = speed.toDouble())
            navigator?.submitPreferences(preferences)
        },
        setVoices = { language, picks ->
            preferences = preferences.copy(
                language = language?.let(::Language),
                voices = picks.map { (code, id) -> Language(code) to AndroidTtsEngine.Voice.Id(id) }.toMap(),
            )
            navigator?.submitPreferences(preferences)
        },
        release = { release() },
        getMoreVoices = { AndroidTtsEngine.requestInstallVoice(application) },
    )

    /** The voice's player, while it's lent to the media session. */
    val player: Player? get() = navigator?.asMedia3Player()

    private suspend fun start(json: String?) {
        if (released) return
        val locator = json?.let { runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull() } ?: locateHere()
        if (creating) return
        creating = true
        // issue #730 — a new voice for every start. Readium's `go` moves the one there is, but
        // doesn't say where to: the page and the saved place stay on the old sentence until the
        // next one.
        val previous = navigator
        watching?.cancel()
        previous?.pause()
        val nav = try {
            create(locator)
        } finally {
            creating = false
        }
        if (nav == null) {
            previous?.let(::watch)
            return
        }
        if (released) {
            nav.close()
            return
        }
        navigator = nav
        controller.onVoices(nav.voices.map(::voiceOf))
        // Stopped or paused while the voice was getting ready: it waits.
        val state = controller.state.value
        if (state.active) lend() else giveBack()
        if (state.playing) nav.play()
        watch(nav)
        previous?.close()
    }

    private suspend fun create(locator: Locator?): AndroidTtsNavigator? {
        val factory = TtsNavigatorFactory(application, publication)
        if (factory == null) {
            controller.onError("This book has no text to read aloud")
            return null
        }
        val listener = object : TtsNavigator.Listener {
            // The notification was swiped away or a car said stop.
            override fun onStopRequested() {
                controller.stop()
            }
        }
        return factory.createNavigator(listener, locator, preferences).fold(
            onSuccess = { it },
            onFailure = { error ->
                Logger.w("ReadAloud", "Couldn't start text to speech: ${error.message}")
                controller.onError(
                    when (error) {
                        is TtsNavigatorFactory.Error.EngineInitialization -> "Your phone's text-to-speech engine didn't start"
                        else -> "This book has no text to read aloud"
                    },
                )
                null
            },
        )
    }

    private fun watch(nav: AndroidTtsNavigator) {
        watching = scope.launch { watchVoice(nav) }
    }

    private fun CoroutineScope.watchVoice(nav: AndroidTtsNavigator) {
        launch {
            nav.location.collectLatest { location ->
                val utterance = location.utteranceLocator
                controller.onUtterance(
                    locatorJson = utterance.toJSON().toString(),
                    href = location.href.toString(),
                    progression = utterance.locations.progression,
                )
                onSentence(utterance)
            }
        }
        launch {
            nav.playback
                .map { it.state to it.playWhenReady }
                .distinctUntilChanged()
                .collectLatest { (state, playWhenReady) ->
                    when (state) {
                        is MediaNavigator.State.Ended -> controller.onEnded()
                        is TtsNavigator.State.Failure -> controller.onError(errorText(state.error))
                        else -> controller.onPlayback(playing = playWhenReady, loading = false)
                    }
                }
        }
        // Stopped (the Listen button, or the notification): the session goes back to audiobooks.
        launch {
            controller.state.map { it.active }.distinctUntilChanged().collectLatest { active ->
                if (!active) giveBack()
            }
        }
    }

    private fun lend() {
        val p = player ?: return
        lent = true
        session.lend(this, p)
    }

    private fun giveBack() {
        if (!lent) return
        lent = false
        session.giveBack(this)
    }

    /** The session wants its player back (an audiobook is starting): the voice stops. */
    fun stopForSession() {
        if (::controller.isInitialized) controller.stop()
        navigator?.pause()
        giveBack()
    }

    fun release() {
        if (released) return
        released = true
        giveBack()
        navigator?.close()
        navigator = null
    }

    private fun errorText(error: TtsNavigator.Error): String {
        val cause = (error as? TtsNavigator.Error.EngineError<*>)?.cause
        return when (cause) {
            is AndroidTtsEngine.Error.LanguageMissingData -> "Your phone has no voice for this book's language yet"
            AndroidTtsEngine.Error.Network, AndroidTtsEngine.Error.NetworkTimeout -> "This voice needs internet"
            null -> "Couldn't read this part of the book"
            else -> "Your phone's voice stopped"
        }
    }

    private companion object {
        fun voiceOf(voice: AndroidTtsEngine.Voice): ReadAloudVoice {
            val locale = voice.language.locale
            return ReadAloudVoice(
                id = voice.id.value,
                language = voice.language.code,
                languageName = locale.getDisplayName(Locale.getDefault()).ifBlank { voice.language.code },
                quality = "Higher quality".takeIf {
                    voice.quality >= AndroidTtsEngine.Voice.Quality.High
                },
                rank = voice.quality.ordinal,
                needsInternet = voice.requiresNetwork,
            )
        }
    }
}
