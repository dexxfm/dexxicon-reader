package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import net.dexxicon.reader.core.model.PlayerSlider
import okio.Path.Companion.toPath

/** The speeds offered anywhere playback speed is picked — the player's own sheet and Settings. */
val PLAYBACK_SPEEDS = listOf(0.8f, 1.0f, 1.2f, 1.5f, 1.75f, 2.0f, 3.0f)

/** Audiobook playback options, persisted across sessions. */
data class PlayerPreferences(
    /** Trim long silences from speech (ExoPlayer skip-silence). */
    val skipSilence: Boolean = false,
    /** Starting speed for every audiobook you open; changing it anywhere updates this too. */
    val defaultSpeed: Float = 1f,
    /** Seconds the "skip forward" control jumps. */
    val skipForwardSeconds: Int = 30,
    /** Seconds the "skip back" control jumps. */
    val skipBackSeconds: Int = 15,
    /** On resume, rewind this many seconds to recover context (0 = off). */
    val smartRewindSeconds: Int = 0,
    /** issue #821 — what the player's slider moves through; the swap button changes it too. */
    val playerSlider: PlayerSlider = PlayerSlider.BOOK,
)

/** issue #821 — a stored "Player slider" name back to its value: the whole book if unknown. */
internal fun playerSliderOf(stored: String?): PlayerSlider =
    PlayerSlider.entries.firstOrNull { it.name == stored } ?: PlayerSlider.BOOK

/** issue #495 — the read-along speeds, from the mockups: 0.75× to 2×. */
val READ_ALONG_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

/** issue #495 — how the sentence being read is shown. */
enum class ReadAlongSentence { SHADED, UNDERLINED, HIDDEN }

/** issue #495 — the read-along options sheet's choices, kept across books. */
data class ReadAlongPreferences(
    val speed: Float = 1f,
    val sentence: ReadAlongSentence = ReadAlongSentence.SHADED,
    /** Turn the page as the voice moves on ("Follow the voice"), or leave it ("Stay where I am"). */
    val followVoice: Boolean = true,
    /** Keep the screen on while narration plays in the book. */
    val keepScreenOn: Boolean = true,
)

/**
 * issue #611 — read aloud's choices: the same options as read-along's sheet (kept apart from
 * them, since a device voice and a recorded narrator often want different speeds), and the voice
 * picked for each language, by its base code ("en") to the voice's id. issue #764 — on Android
 * the code goes after the speech engine the voice belongs to ("com.samsung.SMT/en").
 */
data class ReadAloudPreferences(
    val options: ReadAlongPreferences = ReadAlongPreferences(),
    val voices: Map<String, String> = emptyMap(),
    /**
     * issue #764 — the language and country to read aloud in, "en-US", whatever the book's own
     * language. Null until one is chosen: the phone's language.
     */
    val language: String? = null,
    /**
     * issue #758 — for a language with no voice picked: the best online voice (true) or the best
     * one on the phone (false). Null until it's been asked.
     */
    val onlineVoices: Boolean? = null,
)

/** issue #611 — the voices map as one stored string: a line per language, "en<tab>voice id". */
fun encodeReadAloudVoices(voices: Map<String, String>): String =
    voices.entries
        .filter { (language, id) ->
            language.isNotBlank() && id.isNotBlank() && '\t' !in language && '\n' !in language && '\n' !in id
        }
        .sortedBy { it.key }
        .joinToString("\n") { (language, id) -> "$language\t$id" }

fun decodeReadAloudVoices(stored: String?): Map<String, String> =
    stored.orEmpty().lineSequence()
        .mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0 || tab == line.lastIndex) null else line.substring(0, tab) to line.substring(tab + 1)
        }
        .toMap()

/**
 * Phase 4 Stage H (issue #145) — moved to commonMain following [AppPreferencesStore]'s
 * precedent: `@Inject`/`@Singleton` dropped (an explicit `@Provides` in `:app`'s `DataModule`
 * now supplies it to Hilt), the old Android-only `Context.preferencesDataStore` delegate
 * replaced with [playerPreferencesFilePath] (expect, one `actual` per platform) plus the same
 * [dataStoreFor] memoization [SyncStateStore]/[AppPreferencesStore] use.
 */
class PlayerPreferencesStore(
    context: PlatformStorageContext,
    /** The rewind on resume until one is chosen: iOS has always rewound 5s (issue #425). */
    private val defaultSmartRewindSeconds: Int = 0,
) : BackupPrefsSection {
    private val dataStore: DataStore<Preferences> = dataStoreFor(playerPreferencesFilePath(context))

    /** issue #628 — this file's part of a backup. */
    override val backupName: String = "player"

    private fun deviceOnly(name: String): Boolean = name == "read_aloud_voices"

    override suspend fun exportForBackup(): Map<String, PrefValue> = dataStore.exportPrefs(::deviceOnly)

    override suspend fun importFromBackup(values: Map<String, PrefValue>, replace: Boolean) =
        dataStore.importPrefs(values, replace, ::deviceOnly)

    private object Keys {
        val SKIP_SILENCE = booleanPreferencesKey("skip_silence")
        val DEFAULT_SPEED = floatPreferencesKey("default_speed")
        val SKIP_FWD = intPreferencesKey("skip_forward_s")
        val SKIP_BACK = intPreferencesKey("skip_back_s")
        val SMART_REWIND = intPreferencesKey("smart_rewind_s")
        val PLAYER_SLIDER = stringPreferencesKey("player_slider")
        val READ_ALONG_SPEED = floatPreferencesKey("read_along_speed")
        val READ_ALONG_SENTENCE = stringPreferencesKey("read_along_sentence")
        val READ_ALONG_FOLLOW = booleanPreferencesKey("read_along_follow")
        val READ_ALONG_SCREEN_ON = booleanPreferencesKey("read_along_screen_on")
        val READ_ALOUD_SPEED = floatPreferencesKey("read_aloud_speed")
        val READ_ALOUD_SENTENCE = stringPreferencesKey("read_aloud_sentence")
        val READ_ALOUD_FOLLOW = booleanPreferencesKey("read_aloud_follow")
        val READ_ALOUD_SCREEN_ON = booleanPreferencesKey("read_aloud_screen_on")
        val READ_ALOUD_VOICES = stringPreferencesKey("read_aloud_voices")
        val READ_ALOUD_ONLINE = booleanPreferencesKey("read_aloud_online")
        val READ_ALOUD_LANGUAGE = stringPreferencesKey("read_aloud_language")
    }

    val preferences: Flow<PlayerPreferences> = dataStore.data.map { p ->
        PlayerPreferences(
            skipSilence = p[Keys.SKIP_SILENCE] ?: false,
            defaultSpeed = p[Keys.DEFAULT_SPEED] ?: 1f,
            skipForwardSeconds = p[Keys.SKIP_FWD] ?: 30,
            skipBackSeconds = p[Keys.SKIP_BACK] ?: 15,
            smartRewindSeconds = p[Keys.SMART_REWIND] ?: defaultSmartRewindSeconds,
            playerSlider = playerSliderOf(p[Keys.PLAYER_SLIDER]),
        )
    }

    /** issue #495 */
    val readAlong: Flow<ReadAlongPreferences> = dataStore.data.map { p ->
        ReadAlongPreferences(
            speed = p[Keys.READ_ALONG_SPEED]?.takeIf { it in READ_ALONG_SPEEDS } ?: 1f,
            sentence = p[Keys.READ_ALONG_SENTENCE]
                ?.let { name -> ReadAlongSentence.entries.firstOrNull { it.name == name } }
                ?: ReadAlongSentence.SHADED,
            followVoice = p[Keys.READ_ALONG_FOLLOW] ?: true,
            keepScreenOn = p[Keys.READ_ALONG_SCREEN_ON] ?: true,
        )
    }

    suspend fun updateReadAlong(transform: (ReadAlongPreferences) -> ReadAlongPreferences) {
        dataStore.edit { p ->
            val current = ReadAlongPreferences(
                speed = p[Keys.READ_ALONG_SPEED] ?: 1f,
                sentence = p[Keys.READ_ALONG_SENTENCE]
                    ?.let { name -> ReadAlongSentence.entries.firstOrNull { it.name == name } }
                    ?: ReadAlongSentence.SHADED,
                followVoice = p[Keys.READ_ALONG_FOLLOW] ?: true,
                keepScreenOn = p[Keys.READ_ALONG_SCREEN_ON] ?: true,
            )
            val next = transform(current)
            p[Keys.READ_ALONG_SPEED] = next.speed
            p[Keys.READ_ALONG_SENTENCE] = next.sentence.name
            p[Keys.READ_ALONG_FOLLOW] = next.followVoice
            p[Keys.READ_ALONG_SCREEN_ON] = next.keepScreenOn
        }
    }

    /** issue #611 */
    val readAloud: Flow<ReadAloudPreferences> = dataStore.data.map { p -> readAloudOf(p) }

    suspend fun updateReadAloud(transform: (ReadAloudPreferences) -> ReadAloudPreferences) {
        dataStore.edit { p ->
            val next = transform(readAloudOf(p))
            p[Keys.READ_ALOUD_SPEED] = next.options.speed
            p[Keys.READ_ALOUD_SENTENCE] = next.options.sentence.name
            p[Keys.READ_ALOUD_FOLLOW] = next.options.followVoice
            p[Keys.READ_ALOUD_SCREEN_ON] = next.options.keepScreenOn
            p[Keys.READ_ALOUD_VOICES] = encodeReadAloudVoices(next.voices)
            next.onlineVoices?.let { p[Keys.READ_ALOUD_ONLINE] = it }
            val language = next.language?.takeIf { it.isNotBlank() }
            if (language != null) p[Keys.READ_ALOUD_LANGUAGE] = language else p.remove(Keys.READ_ALOUD_LANGUAGE)
        }
    }

    private fun readAloudOf(p: Preferences) = ReadAloudPreferences(
        options = ReadAlongPreferences(
            speed = p[Keys.READ_ALOUD_SPEED]?.takeIf { it in READ_ALONG_SPEEDS } ?: 1f,
            sentence = p[Keys.READ_ALOUD_SENTENCE]
                ?.let { name -> ReadAlongSentence.entries.firstOrNull { it.name == name } }
                ?: ReadAlongSentence.SHADED,
            followVoice = p[Keys.READ_ALOUD_FOLLOW] ?: true,
            keepScreenOn = p[Keys.READ_ALOUD_SCREEN_ON] ?: true,
        ),
        voices = decodeReadAloudVoices(p[Keys.READ_ALOUD_VOICES]),
        onlineVoices = p[Keys.READ_ALOUD_ONLINE],
        language = p[Keys.READ_ALOUD_LANGUAGE]?.takeIf { it.isNotBlank() },
    )

    suspend fun setSkipSilence(enabled: Boolean) {
        dataStore.edit { it[Keys.SKIP_SILENCE] = enabled }
    }

    suspend fun setDefaultSpeed(speed: Float) {
        dataStore.edit { it[Keys.DEFAULT_SPEED] = speed }
    }

    suspend fun setSkipForwardSeconds(seconds: Int) {
        dataStore.edit { it[Keys.SKIP_FWD] = seconds }
    }

    suspend fun setSkipBackSeconds(seconds: Int) {
        dataStore.edit { it[Keys.SKIP_BACK] = seconds }
    }

    suspend fun setSmartRewindSeconds(seconds: Int) {
        dataStore.edit { it[Keys.SMART_REWIND] = seconds }
    }

    /** issue #821 — Settings › Audiobooks › "Player slider". */
    suspend fun setPlayerSlider(slider: PlayerSlider) {
        dataStore.edit { it[Keys.PLAYER_SLIDER] = slider.name }
    }

    /** issue #821 — the player's swap button: the other one, read and written in one step. */
    suspend fun swapPlayerSlider() {
        dataStore.edit { it[Keys.PLAYER_SLIDER] = playerSliderOf(it[Keys.PLAYER_SLIDER]).swapped().name }
    }

    private companion object {
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** Opaque per-platform handle [playerPreferencesFilePath] needs to locate the preferences
 * file — see [PlatformStorageContext] (shared with [SyncStateStore]/[AppPreferencesStore]). */
expect fun playerPreferencesFilePath(context: PlatformStorageContext): String
